package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter

/** Messages about a workout running on the band, for phone-assisted GPS (spec-activity-sleep-workouts.md §7). */
public sealed interface WorkoutMessage {
    /** 8/30: the band wants the phone's location for an outdoor workout. */
    public data class Open(val sport: Int, val versions: List<Int>, val mainSport: Int?) : WorkoutMessage

    /** 8/26: 0 started, 1 paused, 2 resumed, 3 finished. [fileIds] come with "finished". */
    public data class Status(val time: Long?, val sport: Int?, val status: Int?, val fileIds: List<ActivityFileId>) : WorkoutMessage {
        val started: Boolean get() = status == 0
        val finished: Boolean get() = status == 3
    }

    /** 8/50: live stats, about once a second while a workout runs. */
    public data class Stats(val heartRate: Int?, val calories: Int?, val steps: Int?, val distanceM: Int?) : WorkoutMessage
}

/** One phone fix for 8/48. Leave out what the phone doesn't know. */
public data class PhoneFix(
    val time: Long,
    val lat: Double,
    val lon: Double,
    val altitudeM: Double? = null,
    val speedMs: Float? = null,
    val bearing: Float? = null,
    val accuracyM: Float? = null,
    val verticalAccuracyM: Float? = null,
)

public object LiveWorkout {
    public const val SUB_STATUS: Int = 26
    public const val SUB_OPEN: Int = 30
    public const val SUB_LOCATION: Int = 48
    public const val SUB_STATS: Int = 50

    public const val CODE_OK: Int = 0
    public const val CODE_BUSY: Int = 1
    public const val CODE_NO_PERMISSION: Int = 3
    public const val CODE_LOW_ACCURACY: Int = 5

    public const val ACCURACY_LOW: Int = 0
    public const val ACCURACY_MEDIUM: Int = 1
    public const val ACCURACY_HIGH: Int = 2
    public const val ACCURACY_UNKNOWN: Int = 10

    /** The protocol version we pick from the band's offer: 2 when offered, else the highest. */
    public fun pickVersion(offered: List<Int>): Int = if (offered.isEmpty() || 2 in offered) 2 else offered.max()

    /** 8/30 answer. */
    public fun openReply(code: Int, version: Int, accuracy: Int): ByteArray = health(
        SUB_OPEN,
        ProtoWriter().message(26, ProtoWriter().uint(1, code).uint(2, version).uint(3, accuracy)),
    )

    /** 8/48: one location fix. */
    public fun location(fix: PhoneFix, accuracyLevel: Int = ACCURACY_HIGH): ByteArray {
        val w = ProtoWriter().uint(1, accuracyLevel).uint(2, fix.time).double(3, fix.lon).double(4, fix.lat)
        fix.altitudeM?.let { w.double(5, it) }
        fix.speedMs?.let { w.float(6, it) }
        fix.bearing?.let { w.float(7, it) }
        fix.accuracyM?.let { w.float(8, it) }
        fix.verticalAccuracyM?.let { w.float(9, it) }
        return health(SUB_LOCATION, ProtoWriter().message(40, w))
    }

    private fun health(subtype: Int, body: ProtoWriter) =
        ProtoWriter().uint(1, ActivitySync.TYPE).uint(2, subtype).message(ActivitySync.F_HEALTH, body).toByteArray()

    internal fun parse(subtype: Int, cmd: ProtoMessage): WorkoutMessage? {
        val h = cmd.message(ActivitySync.F_HEALTH) ?: return null
        return when (subtype) {
            SUB_OPEN -> h.message(25)?.let { WorkoutMessage.Open(sport = it.int(1) ?: 0, versions = it.ints(2), mainSport = it.int(3)) }
            SUB_STATUS -> h.message(20)?.let { s ->
                val ids = s.bytes(5)?.takeIf { it.size % ActivityFileId.SIZE == 0 }?.let(ActivityFileId::parseList).orEmpty()
                WorkoutMessage.Status(time = s.uint(1), sport = s.int(3), status = s.int(4), fileIds = ids)
            }
            SUB_STATS -> h.message(42)?.let {
                WorkoutMessage.Stats(heartRate = it.int(1)?.takeIf { hr -> hr in 25..250 }, calories = it.int(2), steps = it.int(3), distanceM = it.int(4))
            }
            else -> null
        }
    }
}
