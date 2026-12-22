package club.touchtech.openmemeband.protocol.activity

import kotlin.math.exp
import kotlin.math.roundToInt

/**
 * Training state from daily workout load, comparing the last [ACUTE_DAYS] (7) days against the
 * last [CHRONIC_DAYS] (28) days via the acute:chronic workload ratio (Gabbett 2016, Br J Sports
 * Med 50:273).
 *
 * The acute load is the 7-day total; the chronic weekly load is the average weekly load over the
 * 28-day window (the 28-day total divided by 4). Because the ratio divides two loads on the same
 * scale, it does not depend on the units of a band's load numbers. See
 * docs/protocol/spec-hrv-vo2-load.md §8.3.
 */
public object FitnessState {
    /** Recent (acute) window in days. */
    public const val ACUTE_DAYS: Int = 7

    /** Baseline (chronic) window in days (four weeks). */
    public const val CHRONIC_DAYS: Int = 28

    /** Days of load history needed before classifying a training state. */
    public const val MIN_HISTORY_DAYS: Int = CHRONIC_DAYS

    /**
     * Minimum 28-day total load required to classify a state (average 1 load point per day,
     * matching [FitnessFatigue.zone]'s fitness floor). Prevents tiny isolated readings from
     * producing extreme ratios.
     */
    public const val MIN_CHRONIC_TOTAL: Int = CHRONIC_DAYS

    /** Acute:chronic ratio boundaries between states. */
    public const val DETRAINING_BELOW: Double = 0.80
    public const val PRODUCTIVE_FROM: Double = 1.05
    public const val OVERREACHING_ABOVE: Double = 1.30

    /** Upper ratio mapped to the far end of the visual gauge. */
    public const val GAUGE_MAX_RATIO: Double = 1.80

    private const val DEFAULT_MAX_HR: Int = 190
    private const val DEFAULT_RESTING_HR: Int = 60

    public enum class State {
        DETRAINING,
        MAINTAINING,
        PRODUCTIVE,
        OVERREACHING,
    }

    /**
     * Evaluation at the end of the last day in the supplied load history.
     *
     * [acuteLoad] is the 7-day total load; [chronicTotal] is the 28-day total load;
     * [chronicWeeklyAvg] is [chronicTotal] / 4.0 (average weekly load over the 28-day window).
     * [ratio] and [state] are null when there are fewer than [MIN_HISTORY_DAYS] days of history
     * or when [chronicTotal] is below [MIN_CHRONIC_TOTAL].
     */
    public data class Result(
        val state: State?,
        val ratio: Double?,
        val acuteLoad: Int,
        val chronicTotal: Int,
        val chronicWeeklyAvg: Double,
        val historyDays: Int,
    ) {
        /** Whether there are enough days of history, regardless of recent load volume. */
        public val hasEnoughHistory: Boolean get() = historyDays >= MIN_HISTORY_DAYS
    }

    /**
     * Evaluates the training state from [dailyLoads], one entry per whole calendar day in
     * chronological order from the first day with load up to the target day (with 0 for rest
     * days). Negative entries are treated as 0. Returns null when [dailyLoads] is empty.
     */
    public fun evaluate(dailyLoads: List<Int>): Result? {
        if (dailyLoads.isEmpty()) return null
        val historyDays = dailyLoads.size
        val acuteLoad = dailyLoads.takeLast(ACUTE_DAYS).sumOf { it.coerceAtLeast(0) }
        val chronicTotal = dailyLoads.takeLast(CHRONIC_DAYS).sumOf { it.coerceAtLeast(0) }
        val chronicWeeklyAvg = chronicTotal / (CHRONIC_DAYS.toDouble() / ACUTE_DAYS)
        val settled = historyDays >= MIN_HISTORY_DAYS && chronicTotal >= MIN_CHRONIC_TOTAL
        val ratio = if (settled) acuteLoad / chronicWeeklyAvg else null
        val state = ratio?.let(::classify)
        return Result(
            state = state,
            ratio = ratio,
            acuteLoad = acuteLoad,
            chronicTotal = chronicTotal,
            chronicWeeklyAvg = chronicWeeklyAvg,
            historyDays = historyDays,
        )
    }

    /** Classifies an acute:chronic load ratio into one of the four training states. */
    public fun classify(ratio: Double): State = when {
        ratio < DETRAINING_BELOW -> State.DETRAINING
        ratio < PRODUCTIVE_FROM -> State.MAINTAINING
        ratio <= OVERREACHING_ABOVE -> State.PRODUCTIVE
        else -> State.OVERREACHING
    }

    /**
     * Maps [ratio] to a 0..1 position across four equal visual segments representing
     * [State.DETRAINING], [State.MAINTAINING], [State.PRODUCTIVE] and [State.OVERREACHING].
     */
    public fun gaugePosition(ratio: Double): Float {
        if (!ratio.isFinite() || ratio <= 0.0) return 0f
        val pos = when {
            ratio < DETRAINING_BELOW -> 0.25 * (ratio / DETRAINING_BELOW)
            ratio < PRODUCTIVE_FROM -> 0.25 + 0.25 * ((ratio - DETRAINING_BELOW) / (PRODUCTIVE_FROM - DETRAINING_BELOW))
            ratio <= OVERREACHING_ABOVE -> 0.50 + 0.25 * ((ratio - PRODUCTIVE_FROM) / (OVERREACHING_ABOVE - PRODUCTIVE_FROM))
            else -> 0.75 + 0.25 * ((ratio - OVERREACHING_ABOVE) / (GAUGE_MAX_RATIO - OVERREACHING_ABOVE)).coerceAtMost(1.0)
        }
        return pos.toFloat().coerceIn(0f, 1f)
    }

    /**
     * Estimates a single workout's load when a band does not report one. Uses Banister's TRIMP
     * (Banister 1991) when average heart rate is available, or duration in minutes otherwise.
     * Returns 0 for workouts shorter than one minute.
     */
    public fun estimateWorkoutLoad(
        durationSeconds: Int,
        avgHr: Int? = null,
        restingHr: Int? = null,
        maxHr: Int? = null,
        female: Boolean = false,
    ): Int {
        if (durationSeconds < 60) return 0
        val minutes = durationSeconds / 60.0
        val hr = avgHr?.takeIf { it in 40..240 }
        if (hr != null) {
            val max = (maxHr?.takeIf { it in 100..230 } ?: DEFAULT_MAX_HR).toDouble()
            val rest = (restingHr?.takeIf { it in 35..110 && it < max - 30 } ?: DEFAULT_RESTING_HR).toDouble()
            val hrr = ((hr - rest) / (max - rest)).coerceIn(0.05, 1.0)
            val a = if (female) 0.86 else 0.64
            val b = if (female) 1.67 else 1.92
            return (minutes * hrr * a * exp(b * hrr)).roundToInt().coerceAtLeast(1)
        }
        return minutes.roundToInt().coerceAtLeast(1)
    }
}
