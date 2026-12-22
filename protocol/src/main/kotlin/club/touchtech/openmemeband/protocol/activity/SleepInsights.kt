package club.touchtech.openmemeband.protocol.activity

import java.time.DayOfWeek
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
 * regularity using circular clock statistics, weekend vs weekday shifts, period-over-period deltas,
 * and normalized coordinates for bedtime-to-wake schedule charts.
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

    /** Minimum weekend vs weekday shift (minutes) worth calling out as an insight. */
    public const val NOTABLE_WEEKEND_SHIFT_MIN: Int = 30

    private const val MINUTES_PER_DAY = 24 * 60
    private const val HALF_DAY = 12 * 60
    private const val MIN_SCHEDULE_SPAN_MIN = 8 * 60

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
        val lightMin: Int? = null,
        val remMin: Int? = null,
        val awakeMin: Int? = null,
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
        val avgLightMin: Int? = null,
        val avgRemMin: Int? = null,
        val avgAwakeMin: Int? = null,
        val avgHr: Int? = null,
        val avgSpo2: Int? = null,
        val avgHrvMs: Int? = null,
        /** Circular average local bedtime, minute of day (0..1439). */
        val avgBedtimeMin: Int? = null,
        /** Circular average local wake-up time, minute of day (0..1439). */
        val avgWakeMin: Int? = null,
        /** Population standard deviation of local bedtimes (minutes), when >= [MIN_REGULARITY_NIGHTS]. */
        val bedtimeSpreadMin: Int? = null,
        /** Population standard deviation of local wake-up times (minutes), when >= [MIN_REGULARITY_NIGHTS]. */
        val wakeSpreadMin: Int? = null,
        /** Bedtime regularity classification, when >= [MIN_REGULARITY_NIGHTS]. */
        val regularity: Regularity? = null,
        /** Earliest local bedtime (0..1439) relative to [avgBedtimeMin]. */
        val earliestBedtimeMin: Int? = null,
        /** Latest local bedtime (0..1439) relative to [avgBedtimeMin]. */
        val latestBedtimeMin: Int? = null,
        /** Longest night in the averaged set (null when fewer than 2 nights). */
        val longestNight: Night? = null,
        /** Shortest night in the averaged set (null when fewer than 2 nights). */
        val shortestNight: Night? = null,
        /** Highest-scored night (null when fewer than 2 scored nights). */
        val bestScoredNight: Night? = null,
        /**
         * Weekend (Sat/Sun wake-ups) minus weekday (Mon–Fri wake-ups) average bedtime in minutes;
         * positive means later bedtimes on weekends. Null when either side has no nights.
         */
        val weekendBedtimeShiftMin: Int? = null,
        /**
         * Weekend minus weekday average sleep duration in minutes; positive means longer sleep on
         * weekends. Null when either side has no nights.
         */
        val weekendDurationDeltaMin: Int? = null,
    )

    /** Differences between the current period and the immediately preceding period. */
    public data class Delta(
        val asleepMinDelta: Int?,
        val scoreDelta: Int?,
        val bedtimeSpreadDelta: Int?,
    ) {
        public val isEmpty: Boolean get() = asleepMinDelta == null && scoreDelta == null && bedtimeSpreadDelta == null
    }

    /** One night's bar positioned along a continuous vertical schedule axis. */
    public data class ScheduleBar(
        val wakeDate: LocalDate,
        /** Top of bar (bedtime), in minutes relative to [ScheduleWindow.originMin]. */
        val startOffsetMin: Int,
        /** Bottom of bar (wake-up time), in minutes relative to [ScheduleWindow.originMin]. */
        val endOffsetMin: Int,
    )

    /**
     * Vertical axis and bar coordinates for a bedtime-to-wake schedule chart.
     *
     * Every offset is in minutes measured downward from [topOffsetMin] (anchored at [originMin]).
     * Clock time at any offset `o` is `floorMod(originMin + o, 1440)`.
     */
    public data class ScheduleWindow(
        /** Reference clock minute (0..1439): the period's circular mean bedtime. */
        val originMin: Int,
        /** Top of the chart axis, relative to [originMin] (always <= every bar's start). */
        val topOffsetMin: Int,
        /** Bottom of the chart axis, relative to [originMin] (always >= every bar's end). */
        val bottomOffsetMin: Int,
        /** Position of the average bedtime guide line (0 relative to [originMin]). */
        val avgBedOffsetMin: Int,
        /** Position of the average wake-up guide line, relative to [originMin]. */
        val avgWakeOffsetMin: Int,
        /** Positioned bars keyed by wake-up date. */
        val barsByDate: Map<LocalDate, ScheduleBar>,
    ) {
        public val spanMin: Int get() = (bottomOffsetMin - topOffsetMin).coerceAtLeast(1)

        /** Wall-clock minute of day (0..1439) for an axis offset. */
        public fun clockMinuteAt(offsetMin: Int): Int = Math.floorMod(originMin + offsetMin, MINUTES_PER_DAY)

        /** Normalized 0..1 vertical position for an offset along the axis. */
        public fun fraction(offsetMin: Int): Float = ((offsetMin - topOffsetMin).toFloat() / spanMin).coerceIn(0f, 1f)
    }

    /** Computes period insights for [nights] interpreted in [zone]. */
    public fun summarize(nights: List<Night>, zone: ZoneId): Summary {
        if (nights.isEmpty()) return Summary()
        val scored = nights.filter { it.score != null }
        val averagedOverScored = scored.isNotEmpty()
        val pool = if (averagedOverScored) scored else nights

        fun List<Night>.avg(pick: (Night) -> Int?): Int? =
            mapNotNull(pick).takeIf { it.isNotEmpty() }?.average()?.roundToInt()

        val bedMinutes = pool.map { localMinuteOfDay(it.bedtime, zone) }
        val wakeMinutes = pool.map { localMinuteOfDay(it.wakeTime, zone) }
        val avgBed = circularMeanMinute(bedMinutes)
        val avgWake = circularMeanMinute(wakeMinutes)
        val bedSpread = if (avgBed != null && bedMinutes.size >= MIN_REGULARITY_NIGHTS) {
            circularSpreadMin(bedMinutes, avgBed)
        } else {
            null
        }
        val wakeSpread = if (avgWake != null && wakeMinutes.size >= MIN_REGULARITY_NIGHTS) {
            circularSpreadMin(wakeMinutes, avgWake)
        } else {
            null
        }
        val regularity = bedSpread?.let(::classifyRegularity)
        val earliestBed = avgBed?.let { ref -> bedMinutes.minByOrNull { signedMinuteDiff(it, ref) } }
        val latestBed = avgBed?.let { ref -> bedMinutes.maxByOrNull { signedMinuteDiff(it, ref) } }

        val longest = if (pool.size >= 2) pool.maxWith(compareBy<Night>({ it.asleepMin }, { it.wakeDate })) else null
        val shortest = if (pool.size >= 2) pool.minWith(compareBy<Night>({ it.asleepMin }, { it.wakeDate })) else null
        val bestScored = if (scored.size >= 2) scored.maxWith(compareBy<Night>({ it.score ?: 0 }, { it.wakeDate })) else null

        val weekend = pool.filter { it.wakeDate.dayOfWeek == DayOfWeek.SATURDAY || it.wakeDate.dayOfWeek == DayOfWeek.SUNDAY }
        val weekday = pool.filter { it.wakeDate.dayOfWeek != DayOfWeek.SATURDAY && it.wakeDate.dayOfWeek != DayOfWeek.SUNDAY }
        val weekendBedShift = if (weekend.isNotEmpty() && weekday.isNotEmpty()) {
            val wkndBed = circularMeanMinute(weekend.map { localMinuteOfDay(it.bedtime, zone) })
            val wkdyBed = circularMeanMinute(weekday.map { localMinuteOfDay(it.bedtime, zone) })
            if (wkndBed != null && wkdyBed != null) signedMinuteDiff(wkndBed, wkdyBed) else null
        } else {
            null
        }
        val weekendDurDelta = if (weekend.isNotEmpty() && weekday.isNotEmpty()) {
            (weekend.map { it.asleepMin }.average() - weekday.map { it.asleepMin }.average()).roundToInt()
        } else {
            null
        }

        return Summary(
            totalNights = nights.size,
            scoredNights = scored.size,
            averagedOverScored = averagedOverScored,
            averagedNights = pool.size,
            avgAsleepMin = pool.avg { it.asleepMin },
            avgScore = scored.avg { it.score },
            avgDeepMin = pool.avg { it.deepMin } ?: nights.avg { it.deepMin },
            avgLightMin = pool.avg { it.lightMin } ?: nights.avg { it.lightMin },
            avgRemMin = pool.avg { it.remMin } ?: nights.avg { it.remMin },
            avgAwakeMin = pool.avg { it.awakeMin } ?: nights.avg { it.awakeMin },
            avgHr = pool.avg { it.avgHr } ?: nights.avg { it.avgHr },
            avgSpo2 = pool.avg { it.avgSpo2 } ?: nights.avg { it.avgSpo2 },
            avgHrvMs = pool.avg { it.hrvMs } ?: nights.avg { it.hrvMs },
            avgBedtimeMin = avgBed,
            avgWakeMin = avgWake,
            bedtimeSpreadMin = bedSpread,
            wakeSpreadMin = wakeSpread,
            regularity = regularity,
            earliestBedtimeMin = earliestBed,
            latestBedtimeMin = latestBed,
            longestNight = longest,
            shortestNight = shortest,
            bestScoredNight = bestScored,
            weekendBedtimeShiftMin = weekendBedShift,
            weekendDurationDeltaMin = weekendDurDelta,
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
            bedtimeSpreadDelta = if (current.bedtimeSpreadMin != null && previous.bedtimeSpreadMin != null) {
                current.bedtimeSpreadMin - previous.bedtimeSpreadMin
            } else {
                null
            },
        )
        return delta.takeUnless { it.isEmpty }
    }

    /**
     * Builds normalized vertical coordinates for a bedtime-to-wake schedule chart over [nights].
     * Uses all [nights] (not only scored ones) so every recorded night appears on the timeline.
     * When [avgBedtimeMin] or [avgWakeMin] are provided (from [Summary]), the dashed guide lines
     * align with those averaged clock times.
     */
    public fun scheduleWindow(
        nights: List<Night>,
        zone: ZoneId,
        avgBedtimeMin: Int? = null,
        avgWakeMin: Int? = null,
    ): ScheduleWindow? {
        if (nights.isEmpty()) return null
        val bedMinutes = nights.map { localMinuteOfDay(it.bedtime, zone) }
        val origin = avgBedtimeMin ?: circularMeanMinute(bedMinutes) ?: return null
        val bars = linkedMapOf<LocalDate, ScheduleBar>()
        for (n in nights) {
            val bedMin = localMinuteOfDay(n.bedtime, zone)
            val startOff = signedMinuteDiff(bedMin, origin)
            val spanMin = ((n.wakeTime - n.bedtime) / 60L).toInt().coerceIn(1, MINUTES_PER_DAY)
            bars[n.wakeDate] = ScheduleBar(n.wakeDate, startOff, startOff + spanMin)
        }
        val meanWakeOff = bars.values.map { it.endOffsetMin }.average().roundToInt()
        val avgWakeOff = if (avgWakeMin != null) {
            val meanWakeClock = Math.floorMod(origin + meanWakeOff, MINUTES_PER_DAY)
            meanWakeOff + signedMinuteDiff(avgWakeMin, meanWakeClock)
        } else {
            meanWakeOff
        }
        val rawTop = minOf(bars.values.minOf { it.startOffsetMin }, 0)
        val rawBottom = maxOf(bars.values.maxOf { it.endOffsetMin }, avgWakeOff)

        // Pad by at least 30 min and snap to whole hours on the local clock.
        var topOff = snapDownToHour(origin, rawTop - 30)
        var bottomOff = snapUpToHour(origin, rawBottom + 30)
        while (bottomOff - topOff < MIN_SCHEDULE_SPAN_MIN) {
            topOff -= 60
            if (bottomOff - topOff < MIN_SCHEDULE_SPAN_MIN) bottomOff += 60
        }
        return ScheduleWindow(
            originMin = origin,
            topOffsetMin = topOff,
            bottomOffsetMin = bottomOff,
            avgBedOffsetMin = 0,
            avgWakeOffsetMin = avgWakeOff,
            barsByDate = bars,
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

    private fun snapDownToHour(originMin: Int, offsetMin: Int): Int {
        val rem = Math.floorMod(originMin + offsetMin, 60)
        return offsetMin - rem
    }

    private fun snapUpToHour(originMin: Int, offsetMin: Int): Int {
        val rem = Math.floorMod(originMin + offsetMin, 60)
        return if (rem == 0) offsetMin else offsetMin + (60 - rem)
    }
}
