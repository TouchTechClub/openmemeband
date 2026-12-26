package club.touchtech.openmemeband.protocol.activity

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * One night's HRV. [rmssdMs] is null when too few windows were clean. The counts are safe to log;
 * the value is not.
 */
public data class HrvNight(
    val rmssdMs: Double?,
    /** 5-minute windows of asleep time that hold any beats. */
    val windows: Int,
    /** Windows clean enough to count. */
    val used: Int,
    /** Beats during asleep time, and how many of them passed the filters. */
    val beats: Int,
    val clean: Int,
    /** How the windows' RMSSD spread; null whenever [rmssdMs] is. */
    val spread: HrvSpread? = null,
)

/** The clean windows' RMSSD in ms: mean, sample standard deviation and quartiles. */
public data class HrvSpread(val mean: Double, val sd: Double, val lower: Double, val upper: Double)

/**
 * Nightly RMSSD from the band's sleep RR intervals (spec-hrv-vo2-load.md §8.3). Written from the
 * published method, not from any other app's code.
 *
 * RMSSD, the root mean square of successive differences between normal beat-to-beat intervals, is
 * defined in the Task Force of the ESC and NASPE (1996), "Heart rate variability: standards of
 * measurement…", Circulation 93:1043, with 5-minute recordings as the standard short-term length.
 * Like common nightly HRV apps, we take that 5-minute RMSSD over many windows of the night and
 * summarise them into one number.
 *
 * Steps:
 * 1. Keep intervals within [MIN_RR_MS]–[MAX_RR_MS] (30–200 bpm); anything else is a missed or
 *    split beat.
 * 2. Drop a beat that differs from the beat before it by more than [MAX_CHANGE] of that beat (the
 *    usual 20 % rule for ectopic beats and artefacts). Only beats that follow on directly are
 *    compared; after a gap the first beat is judged on its range alone.
 * 3. Only beats during asleep stages count (light, deep, REM or plain "asleep"); with no stages
 *    the whole session counts. Awake time therefore just lowers a window's coverage.
 * 4. Cut the session into 5-minute windows from its start. A window counts when its clean beats
 *    span at least [MIN_COVERAGE] of it and give at least [MIN_DIFFS] successive differences; its
 *    RMSSD uses only pairs of adjacent clean beats.
 * 5. The night's value is the **median** of the window values, given at least [MIN_WINDOWS] windows
 *    (an hour of clean data). The median, not the mean: without the band's per-window signal
 *    quality we can't spot every noisy stretch (movement, loose strap), RMSSD across windows is
 *    right-skewed, and a few bad windows move a mean far more than a median.
 *
 * This is wrist pulse-rate variability (PPG), not ECG HRV, at the band's 10 ms resolution: fine for
 * a nightly figure and its trend, not for a single short reading.
 */
public object NightlyHrv {
    public const val WINDOW_S: Long = 300
    public const val MIN_RR_MS: Int = 300
    public const val MAX_RR_MS: Int = 2000
    public const val MAX_CHANGE: Double = 0.20
    public const val MIN_COVERAGE: Double = 0.60
    public const val MIN_DIFFS: Int = 50
    public const val MIN_WINDOWS: Int = 12

    /** Beats this far off their interval from the beat before are not "directly after" it. */
    private const val ADJACENT_SLACK_MS = 100

    private val ASLEEP = setOf(SleepStage.LIGHT, SleepStage.DEEP, SleepStage.REM, SleepStage.SLEEPING)

    /**
     * The night's RMSSD over [start, end) (Unix s) from [rr], counting only asleep [segments] when
     * there are any.
     */
    public fun compute(rr: RrIntervals, start: Long, end: Long, segments: List<SleepSegment>): HrvNight {
        val asleep = segments.filter { it.stage in ASLEEP }.map { it.start * 1000 until it.end * 1000 }
        val staged = segments.isNotEmpty()
        val startMs = start * 1000
        val endMs = end * 1000
        val count = ((end - start + WINDOW_S - 1) / WINDOW_S).toInt().coerceAtLeast(0)
        val coverage = LongArray(count)
        val sumSq = DoubleArray(count)
        val diffs = IntArray(count)
        val any = BooleanArray(count)
        var beats = 0
        var clean = 0
        val t = rr.timesMs
        val iv = rr.intervalsMs
        var prevClean = false
        for (i in 0 until rr.size) {
            val adjacent = i > 0 && t[i] > t[i - 1] && abs((t[i] - t[i - 1]) - iv[i]) <= ADJACENT_SLACK_MS
            val inRange = iv[i] in MIN_RR_MS..MAX_RR_MS
            val prevInRange = i > 0 && iv[i - 1] in MIN_RR_MS..MAX_RR_MS
            val ok = inRange && !(adjacent && prevInRange && abs(iv[i] - iv[i - 1]) > MAX_CHANGE * iv[i - 1])
            val counted = t[i] in startMs until endMs && (!staged || asleep.any { t[i] in it })
            if (counted) {
                val w = ((t[i] - startMs) / (WINDOW_S * 1000)).toInt()
                beats++
                any[w] = true
                if (ok) {
                    clean++
                    coverage[w] += iv[i].toLong()
                    val sameWindow = i > 0 && t[i - 1] >= startMs && (t[i - 1] - startMs) / (WINDOW_S * 1000) == w.toLong()
                    if (prevClean && adjacent && sameWindow) {
                        val d = (iv[i] - iv[i - 1]).toDouble()
                        sumSq[w] += d * d
                        diffs[w]++
                    }
                }
            }
            // A beat outside asleep time still links its neighbours only if it was itself clean and counted.
            prevClean = ok && counted
        }
        val values = (0 until count).filter { w ->
            coverage[w] >= MIN_COVERAGE * WINDOW_S * 1000 && diffs[w] >= MIN_DIFFS
        }.map { w -> sqrt(sumSq[w] / diffs[w]) }
        val enough = values.size >= MIN_WINDOWS
        return HrvNight(
            if (enough) median(values) else null,
            any.count { it },
            values.size,
            beats,
            clean,
            if (enough) spread(values) else null,
        )
    }

    internal fun spread(values: List<Double>): HrvSpread {
        val s = values.sorted()
        val mean = s.average()
        val sd = if (s.size < 2) 0.0 else sqrt(s.sumOf { (it - mean) * (it - mean) } / (s.size - 1))

        // Linear between the two nearest values.
        fun quantile(q: Double): Double {
            val at = q * (s.size - 1)
            val i = at.toInt()
            return if (i + 1 < s.size) s[i] + (at - i) * (s[i + 1] - s[i]) else s[i]
        }
        return HrvSpread(mean, sd, quantile(0.25), quantile(0.75))
    }

    internal fun median(values: List<Double>): Double {
        val s = values.sorted()
        val m = s.size / 2
        return if (s.size % 2 == 1) s[m] else (s[m - 1] + s[m]) / 2
    }

    // --- baseline ---

    /** The usual range, as RMSSD in ms: [low] and [high] are one SD either side of [typical]. */
    public data class Baseline(val typical: Double, val low: Double, val high: Double, val nights: Int)

    public enum class Position { BELOW, WITHIN, ABOVE }

    public const val MIN_BASELINE_NIGHTS: Int = 14

    /**
     * Mean ± 1 SD of the nights' values, taken on ln(RMSSD) and turned back into ms. RMSSD is
     * right-skewed between nights, so the log scale is the usual choice for a personal "normal
     * range" (Plews et al. 2013, Sports Med 43:773); the band in ms comes out a little lopsided.
     * Null with fewer than [MIN_BASELINE_NIGHTS] nights.
     */
    public fun baseline(nights: List<Double>): Baseline? {
        val logs = nights.filter { it > 0 }.map { ln(it) }
        if (logs.size < MIN_BASELINE_NIGHTS) return null
        val mean = logs.average()
        val sd = sqrt(logs.sumOf { (it - mean) * (it - mean) } / (logs.size - 1))
        return Baseline(exp(mean), exp(mean - sd), exp(mean + sd), logs.size)
    }

    public fun position(value: Double, baseline: Baseline): Position = when {
        value < baseline.low -> Position.BELOW
        value > baseline.high -> Position.ABOVE
        else -> Position.WITHIN
    }
}
