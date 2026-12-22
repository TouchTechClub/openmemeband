package club.touchtech.openmemeband.protocol.activity

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Weekly and monthly sleep insights worked out from a period's nights: averages over scored nights
 * (falling back to all main nights when a band records no scores/stages), bedtime and wake-up
 * regularity using circular clock statistics, the best-scored night, and period-over-period deltas.
 *
 * Short sleeps under 3 hours are treated as naps (see [SleepDays.isNap]) and excluded from nightly
 * insights.
 */
public object SleepInsights {
    /** Minimum nights in a period needed to judge bedtime and wake-up regularity. */
    public const val MIN_REGULARITY_NIGHTS: Int = 3

    /** Bedtime standard deviation (minutes) at or below which a schedule is considered steady. */
    public const val STEADY_MAX_SD_MIN: Int = 30

    /** Bedtime standard deviation (minutes) at or below which a schedule is considered moderate. */
    public const val MODERATE_MAX_SD_MIN: Int = 60

    private const val MINUTES_PER_DAY = 24 * 60
    private const val HALF_DAY = 12 * 60

    public enum class Regularity { STEADY, MODERATE, VARIABLE }

    /**
     * One main night sleep (at least 3 hours asleep, non-nap) for period insights.
     */
    public data class Night(
        val wakeDate: LocalDate,
        /** Bedtime, Unix seconds. */
        val bedtime: Long,
        /** Wake-up time, Unix seconds. */
        val wakeTime: Long,
        /** Time asleep in minutes (deep + light + REM, or total span when unstaged). */
        val asleepMin: Int,
        val deepMin: Int? = null,
        val remMin: Int? = null,
        /** Sleep score (0–100), or null when the night has no score. */
        val score: Int? = null,
        val avgHr: Int? = null,
        val avgSpo2: Int? = null,
        val hrvMs: Int? = null,
    )

    /**
     * Aggregated sleep insights for a week or month.
     *
     * Averages are computed over [scoredNights] whenever at least one night in the period is scored;
     * otherwise they fall back to all [totalNights] so bands without stages still show trends.
     */
    public data class Summary(
        val totalNights: Int = 0,
        val scoredNights: Int = 0,
        val averagedOverScored: Boolean = false,
        val averagedNights: Int = 0,
        val avgAsleepMin: Int? = null,
        val avgScore: Int? = null,
        val avgDeepMin: Int? = null,
        val avgRemMin: Int? = null,
        val avgHr: Int? = null,
        val avgSpo2: Int? = null,
        val avgHrvMs: Int? = null,
        /** When the averaged nights began and ended. */
        val bedtimes: ClockRange? = null,
        val wakeUps: ClockRange? = null,
        /** Highest-scored night (null when fewer than 2 scored nights). */
        val bestScoredNight: Night? = null,
    ) {
        /** Circular average local bedtime, minute of day (0..1439). */
        public val avgBedtimeMin: Int? get() = bedtimes?.avgMin

        /** Circular average local wake-up time, minute of day (0..1439). */
        public val avgWakeMin: Int? get() = wakeUps?.avgMin

        /** Population standard deviation of local bedtimes (minutes), when >= [MIN_REGULARITY_NIGHTS]. */
        public val bedtimeSpreadMin: Int? get() = bedtimes?.spreadMin

        /** Bedtime regularity classification, when >= [MIN_REGULARITY_NIGHTS]. */
        public val regularity: Regularity? get() = bedtimeSpreadMin?.let(::classifyRegularity)
    }

    /**
     * How a period's bedtimes (or wake-up times) lie around their average. Times are local minutes
     * of the day (0..1439); [fraction] places them on a scale from the earliest to the latest.
     */
    public data class ClockRange(
        val avgMin: Int,
        /** Earliest and latest time, relative to [avgMin] on the clock. */
        val earliestMin: Int,
        val latestMin: Int,
        /** Population standard deviation (minutes), when there are >= [MIN_REGULARITY_NIGHTS] times. */
        val spreadMin: Int?,
        /** Every time, in the order it was given. */
        val timesMin: List<Int>,
    ) {
        /** True when there is more than one distinct time, so a scale has two ends. */
        public val hasRange: Boolean get() = earliestMin != latestMin

        /** Where the clock time [minute] sits from the earliest (0) to the latest (1); 0.5 without a range. */
        public fun fraction(minute: Int): Float = position(signedMinuteDiff(minute, avgMin))

        /** The stretch within [spreadMin] of the average, 0..1 at either end; null without a spread or range. */
        public val usual: Pair<Float, Float>? get() = spreadMin?.takeIf { hasRange }?.let { position(-it) to position(it) }

        private fun position(offsetMin: Int): Float {
            if (!hasRange) return 0.5f
            val from = signedMinuteDiff(earliestMin, avgMin)
            val to = signedMinuteDiff(latestMin, avgMin)
            return ((offsetMin - from).toFloat() / (to - from)).coerceIn(0f, 1f)
        }
    }

    /** Differences between the current period and the immediately preceding period. */
    public data class Delta(val asleepMinDelta: Int?, val scoreDelta: Int?) {
        public val isEmpty: Boolean get() = asleepMinDelta == null && scoreDelta == null
    }

    /** Computes period insights for [nights] interpreted in [zone]. */
    public fun summarize(nights: List<Night>, zone: ZoneId): Summary {
        if (nights.isEmpty()) return Summary()
        val scored = nights.filter { it.score != null }
        val averagedOverScored = scored.isNotEmpty()
        val pool = if (averagedOverScored) scored else nights

        fun List<Night>.avg(pick: (Night) -> Int?): Int? =
            mapNotNull(pick).takeIf { it.isNotEmpty() }?.average()?.roundToInt()

        val bestScored = if (scored.size >= 2) scored.maxWith(compareBy<Night>({ it.score ?: 0 }, { it.wakeDate })) else null

        return Summary(
            totalNights = nights.size,
            scoredNights = scored.size,
            averagedOverScored = averagedOverScored,
            averagedNights = pool.size,
            avgAsleepMin = pool.avg { it.asleepMin },
            avgScore = scored.avg { it.score },
            avgDeepMin = pool.avg { it.deepMin } ?: nights.avg { it.deepMin },
            avgRemMin = pool.avg { it.remMin } ?: nights.avg { it.remMin },
            avgHr = pool.avg { it.avgHr } ?: nights.avg { it.avgHr },
            avgSpo2 = pool.avg { it.avgSpo2 } ?: nights.avg { it.avgSpo2 },
            avgHrvMs = pool.avg { it.hrvMs } ?: nights.avg { it.hrvMs },
            bedtimes = clockRange(pool.map { localMinuteOfDay(it.bedtime, zone) }),
            wakeUps = clockRange(pool.map { localMinuteOfDay(it.wakeTime, zone) }),
            bestScoredNight = bestScored,
        )
    }

    /** Compares [current] against [previous]; returns null when neither has anything to compare. */
    public fun compare(current: Summary, previous: Summary): Delta? {
        val delta = Delta(
            asleepMinDelta = if (current.avgAsleepMin != null && previous.avgAsleepMin != null) {
                current.avgAsleepMin - previous.avgAsleepMin
            } else {
                null
            },
            scoreDelta = if (current.avgScore != null && previous.avgScore != null) {
                current.avgScore - previous.avgScore
            } else {
                null
            },
        )
        return delta.takeUnless { it.isEmpty }
    }

    /** The range and spread of [minutesOfDay] on the 24-hour clock; null when there are none. */
    public fun clockRange(minutesOfDay: List<Int>): ClockRange? {
        val avg = circularMeanMinute(minutesOfDay) ?: return null
        return ClockRange(
            avgMin = avg,
            earliestMin = minutesOfDay.minBy { signedMinuteDiff(it, avg) },
            latestMin = minutesOfDay.maxBy { signedMinuteDiff(it, avg) },
            spreadMin = if (minutesOfDay.size >= MIN_REGULARITY_NIGHTS) circularSpreadMin(minutesOfDay, avg) else null,
            timesMin = minutesOfDay,
        )
    }

    public fun classifyRegularity(bedtimeSpreadMin: Int): Regularity = when {
        bedtimeSpreadMin <= STEADY_MAX_SD_MIN -> Regularity.STEADY
        bedtimeSpreadMin <= MODERATE_MAX_SD_MIN -> Regularity.MODERATE
        else -> Regularity.VARIABLE
    }

    internal fun localMinuteOfDay(epochSeconds: Long, zone: ZoneId): Int {
        val local = Instant.ofEpochSecond(epochSeconds).atZone(zone).toLocalTime()
        return local.hour * 60 + local.minute
    }

    /** Circular mean of wall-clock times (0..1439), wrapping smoothly across midnight. */
    public fun circularMeanMinute(minutesOfDay: List<Int>): Int? {
        if (minutesOfDay.isEmpty()) return null
        var sinSum = 0.0
        var cosSum = 0.0
        for (m in minutesOfDay) {
            val rad = Math.floorMod(m, MINUTES_PER_DAY) * 2.0 * PI / MINUTES_PER_DAY
            sinSum += sin(rad)
            cosSum += cos(rad)
        }
        if (hypot(sinSum, cosSum) < 1e-9) {
            // Exactly opposite times on the clock: anchor at noon so evening/morning pairs still work cleanly.
            val avg = minutesOfDay.map { m ->
                val norm = Math.floorMod(m, MINUTES_PER_DAY)
                if (norm >= HALF_DAY) norm - HALF_DAY else norm + HALF_DAY
            }.average()
            return Math.floorMod(avg.roundToInt() + HALF_DAY, MINUTES_PER_DAY)
        }
        val angle = atan2(sinSum, cosSum)
        val minutes = (angle * MINUTES_PER_DAY / (2.0 * PI)).roundToInt()
        return Math.floorMod(minutes, MINUTES_PER_DAY)
    }

    /** Shortest signed distance on the 24-hour clock from [reference] to [minute], in (-720, +720]. */
    public fun signedMinuteDiff(minute: Int, reference: Int): Int {
        var diff = Math.floorMod(minute - reference, MINUTES_PER_DAY)
        if (diff > HALF_DAY) diff -= MINUTES_PER_DAY
        return diff
    }

    /** Population standard deviation (minutes) around [meanMin] on the 24-hour clock. */
    internal fun circularSpreadMin(minutesOfDay: List<Int>, meanMin: Int): Int {
        if (minutesOfDay.size <= 1) return 0
        val sumSq = minutesOfDay.sumOf { m ->
            val d = signedMinuteDiff(m, meanMin).toDouble()
            d * d
        }
        return sqrt(sumSq / minutesOfDay.size).roundToInt()
    }
}
