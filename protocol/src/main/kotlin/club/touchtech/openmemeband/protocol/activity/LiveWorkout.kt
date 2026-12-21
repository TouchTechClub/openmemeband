package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter

/** Active workout snapshot reported by the band in 8/29 (Health.24) or inside 8/26 replies (Health.21 field 3). */
public data class ActiveSport(
    val sport: Int,
    val startTime: Long? = null,
    val tzQuarterHours: Int? = null,
    val tzName: String? = null,
    val durationSec: Int? = null,
    val paused: Boolean = false,
    val standalone: Boolean = false,
    val version: Int? = null,
    val appLaunched: Boolean = false,
    val additionalSport: Int? = null,
    val extraEnum: Int? = null,
) {
    /** True when the band reports an active workout (non-zero sport code). */
    public val active: Boolean get() = sport != 0
}

/** Messages about a live workout on the band (phone-assisted GPS and remote workout control). */
public sealed interface WorkoutMessage {
    /** 8/30 (Health.25): the band wants the phone's location for an outdoor workout. */
    public data class Open(val sport: Int, val versions: List<Int>, val mainSport: Int?) : WorkoutMessage

    /** 8/30 (Health.26): the band's answer to a phone-initiated pre-check. */
    public data class PreResponse(val code: Int, val selectedVersion: Int?, val accuracy: Int?) : WorkoutMessage

    /** 8/26 (Health.20): 0 started, 1 paused, 2 resumed, 3 finished. [fileIds] come with "finished". */
    public data class Status(val time: Long?, val sport: Int?, val status: Int?, val fileIds: List<ActivityFileId>) : WorkoutMessage {
        public val started: Boolean get() = status == LiveWorkout.STATE_START
        public val finished: Boolean get() = status == LiveWorkout.STATE_FINISH
    }

    /** 8/26 or 8/111 (Health.21): the band's answer to a phone workout control or secondary-display request. */
    public data class ControlResponse(
        val subtype: Int,
        val code: Int,
        val fileIds: List<ActivityFileId> = emptyList(),
        val currentSport: ActiveSport? = null,
        val accuracy: Int? = null,
        val selectedVersion: Int? = null,
        val wearMode: Int? = null,
        val hasExtra: Boolean = false,
    ) : WorkoutMessage

    /** 8/29 (Health.24): current workout state on the band. */
    public data class ActiveStatus(val sport: ActiveSport) : WorkoutMessage

    /** 8/50 (Health.42): live stats, about once a second while a workout runs. */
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

/** Phone-computed live stats for 8/49 (Health.41). */
public data class PhoneStats(
    val durationSec: Int,
    val heartRate: Int = LiveWorkout.UNKNOWN_HEART_RATE,
    val calories: Int = 0,
    val distanceM: Int = 0,
    val paceSecPerKm: Int = 0,
    val avgPaceSecPerKm: Int = 0,
    val steps: Int = 0,
    val strideCm: Int = 0,
    val cadence: Int = 0,
)

public object LiveWorkout {
    public const val SUB_STATUS: Int = 26
    public const val SUB_QUERY: Int = 29
    public const val SUB_OPEN: Int = 30
    public const val SUB_LOCATION: Int = 48
    public const val SUB_PHONE_STATS: Int = 49
    public const val SUB_STATS: Int = 50
    public const val SUB_SECONDARY_DISPLAY: Int = 111

    public const val STATE_START: Int = 0
    public const val STATE_PAUSE: Int = 1
    public const val STATE_RESUME: Int = 2
    public const val STATE_FINISH: Int = 3

    public const val CODE_OK: Int = 0
    public const val CODE_BUSY: Int = 1
    public const val CODE_STATE_MISMATCH: Int = 2
    public const val CODE_NO_PERMISSION: Int = 3
    public const val CODE_UNSUPPORTED_SPORT: Int = 4
    public const val CODE_LOW_ACCURACY: Int = 5
    public const val CODE_CHARGING: Int = 6
    public const val CODE_LOW_BATTERY: Int = 7
    public const val CODE_UNSUPPORTED_VERSION: Int = 8
    public const val CODE_WEAR_MODE_MISMATCH: Int = 9
    public const val CODE_FAILURE: Int = 10
    public const val CODE_UNKNOWN: Int = 11

    public const val ACCURACY_LOW: Int = 0
    public const val ACCURACY_MEDIUM: Int = 1
    public const val ACCURACY_HIGH: Int = 2
    public const val ACCURACY_UNKNOWN: Int = 10

    public const val DEFAULT_VERSION: Int = 3
    public const val UNKNOWN_HEART_RATE: Int = 255

    /** Short name for a workout response code (Health.21 / Health.26 field 1). */
    public fun codeName(code: Int): String = when (code) {
        CODE_OK -> "ok"
        CODE_BUSY -> "busy"
        CODE_STATE_MISMATCH -> "state_mismatch"
        CODE_NO_PERMISSION -> "no_permission"
        CODE_UNSUPPORTED_SPORT -> "unsupported_sport"
        CODE_LOW_ACCURACY -> "low_accuracy"
        CODE_CHARGING -> "charging"
        CODE_LOW_BATTERY -> "low_battery"
        CODE_UNSUPPORTED_VERSION -> "unsupported_version"
        CODE_WEAR_MODE_MISMATCH -> "wear_mode_mismatch"
        CODE_FAILURE -> "failure"
        CODE_UNKNOWN -> "unknown"
        else -> "code_$code"
    }

    /** Short name for a workout control state (Health.20 field 4). */
    public fun stateName(state: Int): String = when (state) {
        STATE_START -> "start"
        STATE_PAUSE -> "pause"
        STATE_RESUME -> "resume"
        STATE_FINISH -> "finish"
        else -> "state_$state"
    }

    /** The protocol version we pick from the band's offer: 2 when offered, else the highest. */
    public fun pickVersion(offered: List<Int>): Int = if (offered.isEmpty() || 2 in offered) 2 else offered.max()

    /** 8/29: query the workout currently active on the band. */
    public fun queryStatus(): ByteArray = health(SUB_QUERY, ProtoWriter())

    /** 8/30 (Health.25): ask the band whether it can start [sport] and negotiate the protocol version. */
    public fun preRequest(sport: Int, supportedVersion: Int = DEFAULT_VERSION, mainSport: Int? = null): ByteArray {
        val w = ProtoWriter().uint(1, sport).uint(2, supportedVersion)
        mainSport?.takeIf { it != 0 }?.let { w.uint(3, it) }
        return health(SUB_OPEN, ProtoWriter().message(25, w))
    }

    /** 8/30 (Health.26): answer to the band's open request. */
    public fun openReply(code: Int, version: Int, accuracy: Int): ByteArray = health(
        SUB_OPEN,
        ProtoWriter().message(26, ProtoWriter().uint(1, code).uint(2, version).uint(3, accuracy)),
    )

    /**
     * 8/26 (Health.20): start, pause, resume or finish a workout on the band.
     * [state] is always serialized explicitly (including 0 for start).
     */
    public fun control(
        sport: Int,
        state: Int,
        timestampSec: Long,
        tzQuarterHours: Int,
        supportedVersion: Int = DEFAULT_VERSION,
    ): ByteArray {
        val tz = ProtoWriter().sint(1, tzQuarterHours)
        val body = ProtoWriter()
            .uint(1, timestampSec)
            .message(2, tz)
            .uint(3, sport)
            .uint(4, state)
        if (supportedVersion != 0) body.uint(6, supportedVersion)
        return health(SUB_STATUS, ProtoWriter().message(20, body))
    }

    /** 8/48 (Health.40): one phone location fix. */
    public fun location(fix: PhoneFix, accuracyLevel: Int = ACCURACY_HIGH): ByteArray {
        val w = ProtoWriter().uint(1, accuracyLevel).uint(2, fix.time).double(3, fix.lon).double(4, fix.lat)
        fix.altitudeM?.let { w.double(5, it) }
        fix.speedMs?.let { w.float(6, it) }
        fix.bearing?.let { w.float(7, it) }
        fix.accuracyM?.let { w.float(8, it) }
        fix.verticalAccuracyM?.let { w.float(9, it) }
        return health(SUB_LOCATION, ProtoWriter().message(40, w))
    }

    /** 8/49 (Health.41): phone-computed live workout stats. */
    public fun phoneStats(stats: PhoneStats): ByteArray {
        val w = ProtoWriter()
            .uint(1, stats.durationSec.coerceAtLeast(0))
            .uint(2, stats.heartRate.coerceAtLeast(0))
            .uint(3, stats.calories.coerceAtLeast(0))
        if (stats.distanceM > 0) w.uint(4, stats.distanceM)
        if (stats.paceSecPerKm > 0) w.uint(5, stats.paceSecPerKm)
        if (stats.avgPaceSecPerKm > 0) w.uint(6, stats.avgPaceSecPerKm)
        if (stats.steps > 0) w.uint(7, stats.steps)
        if (stats.strideCm > 0) w.uint(8, stats.strideCm)
        if (stats.cadence > 0) w.uint(9, stats.cadence)
        return health(SUB_PHONE_STATS, ProtoWriter().message(41, w))
    }

    /** 8/111 (Health.87): toggle secondary-display mode for a sport (e.g. outdoor cycling). */
    public fun secondaryDisplay(enabled: Boolean, sport: Int): ByteArray {
        val w = ProtoWriter().bool(1, enabled).uint(2, sport)
        return health(SUB_SECONDARY_DISPLAY, ProtoWriter().message(87, w))
    }

    private fun health(subtype: Int, body: ProtoWriter) =
        ProtoWriter().uint(1, ActivitySync.TYPE).uint(2, subtype).message(ActivitySync.F_HEALTH, body).toByteArray()

    internal fun parse(subtype: Int, cmd: ProtoMessage): WorkoutMessage? {
        val h = cmd.message(ActivitySync.F_HEALTH) ?: return null
        return when (subtype) {
            SUB_OPEN -> h.message(25)?.let {
                WorkoutMessage.Open(sport = it.int(1) ?: 0, versions = it.ints(2), mainSport = it.int(3))
            } ?: h.message(26)?.let {
                WorkoutMessage.PreResponse(code = it.int(1) ?: 0, selectedVersion = it.int(2), accuracy = it.int(3))
            }
            SUB_STATUS -> h.message(20)?.let { s ->
                val ids = s.bytes(5)?.takeIf { it.size % ActivityFileId.SIZE == 0 }?.let(ActivityFileId::parseList).orEmpty()
                WorkoutMessage.Status(time = s.uint(1), sport = s.int(3), status = s.int(4), fileIds = ids)
            } ?: h.message(21)?.let { parseControlResponse(SUB_STATUS, it) }
            SUB_QUERY -> h.message(24)?.let { WorkoutMessage.ActiveStatus(parseActiveSport(it)) }
            SUB_STATS -> h.message(42)?.let {
                WorkoutMessage.Stats(heartRate = it.int(1)?.takeIf { hr -> hr in 25..250 }, calories = it.int(2), steps = it.int(3), distanceM = it.int(4))
            }
            SUB_SECONDARY_DISPLAY -> h.message(21)?.let { parseControlResponse(SUB_SECONDARY_DISPLAY, it) }
            else -> null
        }
    }

    private fun parseControlResponse(subtype: Int, r: ProtoMessage): WorkoutMessage.ControlResponse {
        val ids = r.bytes(2)?.takeIf { it.size % ActivityFileId.SIZE == 0 }?.let(ActivityFileId::parseList).orEmpty()
        return WorkoutMessage.ControlResponse(
            subtype = subtype,
            code = r.int(1) ?: 0,
            fileIds = ids,
            currentSport = r.message(3)?.let(::parseActiveSport),
            accuracy = r.int(4),
            selectedVersion = r.int(5),
            wearMode = r.int(6),
            hasExtra = r.has(7),
        )
    }

    private fun parseActiveSport(s: ProtoMessage): ActiveSport {
        val tz = s.message(3)
        val tzOffset = tz?.let { (it.sint(1) ?: 0) + (it.sint(2) ?: 0) }
        val tzName = tz?.string(3)?.takeIf { it.isNotBlank() }
        return ActiveSport(
            sport = s.int(1) ?: 0,
            startTime = s.uint(2),
            tzQuarterHours = tzOffset,
            tzName = tzName,
            durationSec = s.int(4),
            paused = s.bool(5) ?: false,
            standalone = s.bool(6) ?: false,
            version = s.int(7),
            appLaunched = s.bool(8) ?: false,
            additionalSport = s.int(11),
            extraEnum = s.int(12),
        )
    }
}
