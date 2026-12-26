package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.activity.ActivitySync
import club.touchtech.openmemeband.protocol.wire.ProtoWriter

/** One sleep for the band's own sleep screen. A value the app doesn't know is null and goes out as 0. */
public data class BandSleepNight(
    /** Fell asleep and woke up, Unix seconds. */
    val start: Long,
    val end: Long,
    val zoneOffsetSeconds: Int,
    /** Time asleep (deep, light and REM), without the time awake. */
    val asleepSec: Int,
    /** The day's sleep score, 1–100. */
    val score: Int? = null,
    val avgHr: Int? = null,
    val avgSpo2: Int? = null,
    val inBedSec: Int? = null,
    val fallAsleepSec: Int? = null,
    val efficiencyPct: Int? = null,
) {
    // Health values stay out of logs.
    override fun toString(): String = "BandSleepNight"
}

/** One night's HRV for the band, in ms: the average and how the readings spread. */
public data class BandHrvNight(
    /** When the night's figure was worked out, Unix seconds. */
    val time: Long,
    val average: Int,
    val standardDeviation: Int,
    val median: Int,
    val upper: Int,
    val middle: Int,
    val lower: Int,
) {
    override fun toString(): String = "BandHrvNight"
}

/** Sleep results and nightly HRV sent to the band (docs/protocol/spec-sleep-to-band.md). */
public object BandSleep {
    /** 8/41: sleeps with their score. */
    public const val SUB_RESULT: Int = 41

    /** 8/113: nightly HRV. */
    public const val SUB_HRV: Int = 113

    private const val F_RESULT = 37
    private const val F_HRV = 89

    /** 8/41 with [nights], sent oldest first. */
    public fun results(nights: List<BandSleepNight>): ByteArray {
        val list = ProtoWriter()
        nights.sortedBy { it.start }.forEach { list.message(1, section(it)) }
        return health(SUB_RESULT, F_RESULT, list)
    }

    /** 8/113 with [nights], sent newest first. */
    public fun hrv(nights: List<BandHrvNight>): ByteArray {
        val list = ProtoWriter()
        nights.sortedByDescending { it.time }.forEach { list.message(1, entry(it)) }
        return health(SUB_HRV, F_HRV, list)
    }

    private fun section(n: BandSleepNight) = ProtoWriter()
        .message(1, ProtoWriter().sint(1, n.zoneOffsetSeconds / QUARTER_HOUR_S))
        .uint(2, amount(n.asleepSec))
        .uint(3, n.start)
        .uint(4, n.end)
        .uint(5, amount(n.avgHr))
        .uint(6, amount(n.avgSpo2))
        .message(
            7,
            ProtoWriter()
                .uint(1, amount(n.inBedSec))
                .uint(2, amount(n.fallAsleepSec))
                .uint(3, amount(n.score).coerceAtMost(100))
                .uint(4, amount(n.efficiencyPct).coerceAtMost(100))
                // Breathing rate: the app has none.
                .uint(5, 0),
        )

    private fun entry(n: BandHrvNight) = ProtoWriter()
        .uint(1, n.time)
        .uint(2, amount(n.average))
        .uint(3, amount(n.standardDeviation))
        .uint(4, amount(n.median))
        .uint(5, amount(n.upper))
        .uint(6, amount(n.middle))
        .uint(7, amount(n.lower))

    /** These fields are unsigned: a negative number would arrive as a huge one. */
    private fun amount(value: Int?): Int = (value ?: 0).coerceAtLeast(0)

    private fun health(subtype: Int, field: Int, body: ProtoWriter): ByteArray =
        ProtoWriter().uint(1, ActivitySync.TYPE).uint(2, subtype).message(ActivitySync.F_HEALTH, ProtoWriter().message(field, body)).toByteArray()

    private const val QUARTER_HOUR_S = 15 * 60
}
