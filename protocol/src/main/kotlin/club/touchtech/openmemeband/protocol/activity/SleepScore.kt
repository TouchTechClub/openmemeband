package club.touchtech.openmemeband.protocol.activity

import java.time.Instant
import java.time.ZoneOffset
import kotlin.math.abs

/**
 * A 0–100 sleep score worked out on the phone, for nights the band doesn't score (the Band 10
 * sends only all-day sleep files, which carry no score). It is built to give the same score Mi
 * Fitness shows for the same night. docs/protocol/sleep-score.md has the method and every constant.
 *
 * Points for deep, light and REM shares, bedtime, wake-ups, the stage you woke from, how close
 * bedtime was to the night before and minutes awake add up to at most 100; the total is then
 * scaled down for nights shorter than 7 h or longer than 9 h.
 */
public object SleepScore {
    /** Shorter sleeps (naps, broken fragments) get no score. */
    public const val MIN_ASLEEP_MIN: Int = 180

    public data class Night(
        val deepMin: Int,
        val lightMin: Int,
        val remMin: Int,
        val awakeMin: Int,
        /** Separate times awake between falling asleep and the final wake-up. */
        val wakeCount: Int,
        /** Bedtime (session start), epoch seconds. */
        val bedtime: Long,
        val zoneOffsetSeconds: Int,
        /** The stage the night ended in (the stage you woke up from). */
        val lastStage: SleepStage?,
        /** The previous night's bedtime, for regularity; null when there was no previous night. */
        val previousBedtime: Long?,
    ) {
        val asleepMin: Int get() = deepMin + lightMin + remMin
    }

    /** The score, or null when the night is too short or has no stage breakdown. */
    public fun score(n: Night): Int? {
        val asleep = n.asleepMin
        if (asleep < MIN_ASLEEP_MIN || n.deepMin < 0 || n.lightMin < 0 || n.remMin < 0) return null
        val (deepPct, lightPct, remPct) = percentages(n.deepMin, n.lightMin, n.remMin)
        val points = deepPoints(deepPct) +
            lightPoints(lightPct) +
            remPoints(remPct) +
            bedtimePoints(n.bedtime, n.zoneOffsetSeconds) +
            wakeCountPoints(n.wakeCount) +
            lastStagePoints(n.lastStage) +
            regularityPoints(n.bedtime, n.previousBedtime) +
            awakePoints(n.awakeMin)
        // The tiny nudge keeps 0.92 × 100 at 92 despite floating-point error; the result is truncated.
        return (durationFactor(asleep) * points + 1e-9).toInt().coerceIn(0, 100)
    }

    /** 1.0 for 7–9 h asleep; less for shorter nights (linear) and for longer ones (steps). */
    internal fun durationFactor(asleepMin: Int): Double = when {
        asleepMin < 420 -> 1.0 - (420 - asleepMin) / 750.0
        asleepMin <= 540 -> 1.0
        asleepMin <= 600 -> 0.97
        asleepMin <= 720 -> 0.94
        else -> 0.91
    }

    internal fun deepPoints(pct: Int): Double = when {
        pct < 6 -> 9.0
        pct <= 10 -> 14.0
        pct <= 20 -> 19.0
        pct <= 60 -> 24.0
        else -> 19.0
    }

    internal fun lightPoints(pct: Int): Double = when {
        pct <= 55 -> 12.0
        pct <= 65 -> 9.0
        else -> 6.0
    }

    internal fun remPoints(pct: Int): Double = when {
        pct <= 10 -> 14.0
        pct <= 20 -> 19.0
        pct <= 25 -> 24.0
        pct <= 30 -> 19.0
        else -> 14.0
    }

    /** Local bedtime as hours since midnight (23:30 is 23.5); later than about 22–23 h costs points. */
    internal fun bedtimePoints(bedtime: Long, zoneOffsetSeconds: Int): Double {
        val local = Instant.ofEpochSecond(bedtime).atOffset(ZoneOffset.ofTotalSeconds(zoneOffsetSeconds.coerceIn(-18 * 3600, 18 * 3600)))
        val h = local.hour + local.minute / 60.0
        return when {
            h <= 1.0 -> 13.0
            h <= 2.0 -> 10.0
            h <= 3.0 -> 7.0
            h <= 9.0 -> 4.0
            h <= 18.0 -> 14.0
            h <= 20.0 -> 16.0
            h <= 22.0 -> 17.0
            h <= 23.0 -> 19.0
            else -> 16.0
        }
    }

    internal fun wakeCountPoints(count: Int): Double = when {
        count <= 0 -> 7.0
        count == 1 -> 4.0
        count == 2 -> 0.0
        count == 3 -> -4.0
        count == 4 -> -6.0
        count == 5 -> -8.0
        else -> -10.0
    }

    /** Waking from REM is best, from deep sleep worst. */
    internal fun lastStagePoints(stage: SleepStage?): Double = when (stage) {
        SleepStage.REM -> 4.5
        SleepStage.DEEP -> 2.5
        else -> 3.5
    }

    /** How far bedtime moved from the night before; 5.5 when there's nothing to compare with. */
    internal fun regularityPoints(bedtime: Long, previous: Long?): Double {
        if (previous == null || previous <= 0) return 5.5
        val shift = abs(bedtime - previous - 86_400)
        return when {
            shift < 26 * 60 -> 9.5
            shift < 31 * 60 -> 8.5
            shift < 36 * 60 -> 7.5
            shift < 41 * 60 -> 6.5
            shift < 46 * 60 -> 5.5
            shift < 51 * 60 -> 4.5
            shift < 56 * 60 -> 3.5
            shift < 61 * 60 -> 2.5
            else -> 1.5
        }
    }

    internal fun awakePoints(awakeMin: Int): Double = when {
        awakeMin <= 30 -> 0.0
        awakeMin <= 40 -> -4.0
        awakeMin <= 50 -> -6.0
        awakeMin <= 60 -> -8.0
        else -> -10.0
    }

    /** Whole-number shares of the time asleep that add up to 100 (largest remainders get the spare points). */
    internal fun percentages(deep: Int, light: Int, rem: Int): Triple<Int, Int, Int> {
        val total = deep + light + rem
        if (total <= 0) return Triple(0, 0, 0)
        val exact = listOf(deep, light, rem).map { it * 100.0 / total }
        val whole = exact.map { it.toInt() }.toIntArray()
        var spare = 100 - whole.sum()
        exact.indices.sortedByDescending { exact[it] - whole[it] }.forEach { i ->
            if (spare > 0) {
                whole[i]++
                spare--
            }
        }
        return Triple(whole[0], whole[1], whole[2])
    }
}
