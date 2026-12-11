package club.touchtech.openmemeband.protocol.activity

/**
 * Reconciles a day's per-minute activity sums, the band's daily summary, and live counters.
 *
 * Normally the band's daily summary and live counters are preferred for active calories because
 * per-minute `active_kcal` is rounded to an integer each minute (drifting high when summed). When
 * the band resets mid-day, its counters restart from zero while earlier minutes remain stored:
 *
 * 1. [mergeSummary] preserves pre-reset totals in the summary row by accumulating offsets across
 *    resets on the same day.
 * 2. [resolve] detects when a stored summary is incomplete relative to the day's stored minutes
 *    (e.g. a reset that happened before offsets existed, before any summary synced, or after a
 *    re-parse of raw files) and falls back to the per-minute sum so pre-reset calories are kept.
 * 3. [DailyActivity.withLive] applies live counters without letting a post-reset band counter
 *    overwrite earlier calories or steps, while still ticking live above the stored totals.
 */
public object DailyTotals {
    /** Minimum step deficit (alongside a >33% shortfall) to treat a summary/live counter as incomplete. */
    private const val STEP_DEFICIT_MIN = 200

    /** Minimum kcal deficit below the per-minute floor (alongside a >33% shortfall) to treat a counter as incomplete. */
    private const val KCAL_FLOOR_DEFICIT_MIN = 50

    /** Minimum per-minute kcal to treat a zero summary/live calorie counter as incomplete. */
    private const val ZERO_KCAL_MIN = 20

    /** Minimum drop when detecting a mid-day band reset (requires >=25% drop if the other counter didn't grow, or >50% alone). */
    private const val MAJOR_KCAL_DROP = 20
    private const val MAJOR_STEPS_DROP = 50

    /** Summary counters stored for a day, including any pre-reset session offsets. */
    public data class SummaryCounters(
        val steps: Int?,
        val activeKcal: Int?,
        val stepsOffset: Int = 0,
        val stepsBand: Int? = null,
        val kcalOffset: Int = 0,
        val kcalBand: Int? = null,
    )

    /** Result of folding a newly synced daily summary into an existing band-sourced day row. */
    public data class MergedCounters(
        val steps: Int?,
        val activeKcal: Int?,
        val stepsOffset: Int,
        val stepsBand: Int?,
        val kcalOffset: Int,
        val kcalBand: Int?,
        val reset: Boolean,
    )

    /** Resolved day totals for steps and active calories, plus the context needed for live updates. */
    public data class DailyActivity(
        val steps: Int?,
        val activeKcal: Int?,
        /** True when [activeKcal] came from the coarse per-minute sum instead of a complete summary. */
        val activeKcalEstimated: Boolean = false,
        val minuteSteps: Int? = null,
        val minuteKcalFloor: Int? = null,
        val stepsOffset: Int = 0,
        val stepsBand: Int? = null,
        val kcalOffset: Int = 0,
        val kcalBand: Int? = null,
    ) {
        /** Overlays live counters for today without letting a post-reset watch counter drop totals. */
        public fun withLive(live: RealtimeStats?): DailyActivity {
            if (live == null) return this
            val liveReset = isReset(stepsBand, kcalBand, live.steps, live.calories)
            val liveSteps = live.steps?.let { ls ->
                if (liveReset) (stepsOffset + (stepsBand ?: 0)) + ls else stepsOffset + ls
            }
            val liveKcal = live.calories?.let { lk ->
                if (liveReset) (kcalOffset + (kcalBand ?: 0)) + lk else kcalOffset + lk
            }
            val liveIncomplete = isIncomplete(
                steps = liveSteps,
                activeKcal = liveKcal,
                minuteSteps = minuteSteps,
                minuteKcal = activeKcal.takeIf { activeKcalEstimated },
                minuteKcalFloor = minuteKcalFloor,
            )
            val mergedSteps = when {
                liveSteps == null -> steps
                liveIncomplete && steps != null && stepsBand != null -> {
                    val delta = (live.steps - stepsBand).coerceAtLeast(0)
                    maxOf(steps + delta, liveSteps)
                }
                else -> listOfNotNull(steps, liveSteps).maxOrNull()
            }
            val mergedKcal = when {
                liveKcal == null -> activeKcal
                activeKcal == null -> liveKcal
                activeKcalEstimated && !liveIncomplete -> liveKcal
                liveIncomplete && kcalBand != null -> {
                    val delta = (live.calories - kcalBand).coerceAtLeast(0)
                    maxOf(activeKcal + delta, liveKcal)
                }
                else -> maxOf(activeKcal, liveKcal)
            }
            val estimated = when {
                liveKcal == null -> activeKcalEstimated
                activeKcal == null || (activeKcalEstimated && !liveIncomplete) -> false
                else -> activeKcalEstimated
            }
            return copy(
                steps = mergedSteps,
                activeKcal = mergedKcal,
                activeKcalEstimated = estimated,
            )
        }

        public companion object {
            public val EMPTY: DailyActivity = DailyActivity(null, null)
        }
    }

    /**
     * Lower bound on true active calories from a list of per-minute `active_kcal` readings: even
     * if every active minute was rounded up by almost 1 kcal, true kcal is at least `sum(max(0, k - 1))`.
     */
    public fun kcalFloor(minuteKcals: Iterable<Int?>): Int? {
        var count = 0
        var floor = 0
        for (k in minuteKcals) {
            if (k != null) {
                count++
                if (k > 1) floor += k - 1
            }
        }
        return if (count > 0) floor else null
    }

    /** True when the band's raw daily counters dropped materially because the band reset mid-day. */
    public fun isReset(prevSteps: Int?, prevKcal: Int?, newSteps: Int?, newKcal: Int?): Boolean {
        val stepsDidNotGrow = newSteps == null || prevSteps == null || newSteps <= prevSteps
        val kcalDidNotGrow = newKcal == null || prevKcal == null || newKcal <= prevKcal
        val materialStepsDrop = newSteps != null && prevSteps != null &&
            prevSteps - newSteps >= MAJOR_STEPS_DROP && newSteps * 4L <= prevSteps * 3L
        val materialKcalDrop = newKcal != null && prevKcal != null &&
            prevKcal - newKcal >= MAJOR_KCAL_DROP && newKcal * 4L <= prevKcal * 3L
        val majorKcalDrop = newKcal != null && prevKcal != null &&
            prevKcal - newKcal >= MAJOR_KCAL_DROP && newKcal * 2L < prevKcal
        val majorStepsDrop = newSteps != null && prevSteps != null &&
            prevSteps - newSteps >= MAJOR_STEPS_DROP && newSteps * 2L < prevSteps
        return (materialStepsDrop && kcalDidNotGrow) || (materialKcalDrop && stepsDidNotGrow) || majorKcalDrop || majorStepsDrop
    }

    /** Merges a newly arrived band summary into an existing band-sourced summary for the same day. */
    public fun mergeSummary(prev: SummaryCounters, newSteps: Int?, newKcal: Int?): MergedCounters {
        val oldBandSteps = prev.stepsBand ?: prev.steps
        val oldBandKcal = prev.kcalBand ?: prev.activeKcal
        val reset = isReset(oldBandSteps, oldBandKcal, newSteps, newKcal)
        val stepsOffset = if (reset) prev.stepsOffset + (oldBandSteps ?: 0) else prev.stepsOffset
        val kcalOffset = if (reset) prev.kcalOffset + (oldBandKcal ?: 0) else prev.kcalOffset
        val bandSteps = if (reset) newSteps else listOfNotNull(newSteps, oldBandSteps).maxOrNull()
        val bandKcal = if (reset) newKcal else listOfNotNull(newKcal, oldBandKcal).maxOrNull()
        val steps = when {
            bandSteps != null -> stepsOffset + bandSteps
            stepsOffset > 0 -> stepsOffset
            else -> prev.steps
        }
        val kcal = when {
            bandKcal != null -> kcalOffset + bandKcal
            kcalOffset > 0 -> kcalOffset
            else -> prev.activeKcal
        }
        return MergedCounters(
            steps = steps,
            activeKcal = kcal,
            stepsOffset = stepsOffset,
            stepsBand = bandSteps,
            kcalOffset = kcalOffset,
            kcalBand = bandKcal,
            reset = reset,
        )
    }

    /** True when a summary or live counter clearly misses activity already recorded in `minutes`. */
    public fun isIncomplete(
        steps: Int?,
        activeKcal: Int?,
        minuteSteps: Int?,
        minuteKcal: Int?,
        minuteKcalFloor: Int?,
    ): Boolean {
        if (minuteSteps != null && steps != null && minuteSteps > steps) {
            val deficit = minuteSteps - steps
            if (deficit >= STEP_DEFICIT_MIN && steps * 3L < minuteSteps * 2L) return true
        }
        if (minuteKcalFloor != null && activeKcal != null && minuteKcalFloor > activeKcal) {
            val deficit = minuteKcalFloor - activeKcal
            if (deficit >= KCAL_FLOOR_DEFICIT_MIN && activeKcal * 3L < minuteKcalFloor * 2L) return true
        }
        if (activeKcal == 0 && minuteKcal != null && minuteKcal >= ZERO_KCAL_MIN) {
            return true
        }
        return false
    }

    /** Resolves stored per-minute aggregates and the stored daily summary into [DailyActivity]. */
    public fun resolve(
        minuteSteps: Int?,
        minuteKcal: Int?,
        minuteKcalFloor: Int?,
        summary: SummaryCounters?,
    ): DailyActivity {
        val steps = listOfNotNull(minuteSteps, summary?.steps).maxOrNull()
        val sKcal = summary?.activeKcal
        val summaryIncomplete = summary != null && isIncomplete(
            steps = summary.steps,
            activeKcal = sKcal,
            minuteSteps = minuteSteps,
            minuteKcal = minuteKcal,
            minuteKcalFloor = minuteKcalFloor,
        )
        val useSummaryKcal = sKcal != null && !summaryIncomplete
        val activeKcal = when {
            useSummaryKcal -> sKcal
            minuteKcal != null -> listOfNotNull(sKcal, minuteKcal).maxOrNull()
            else -> sKcal
        }
        return DailyActivity(
            steps = steps,
            activeKcal = activeKcal,
            activeKcalEstimated = !useSummaryKcal && activeKcal != null && (sKcal == null || activeKcal != sKcal),
            minuteSteps = minuteSteps,
            minuteKcalFloor = minuteKcalFloor,
            stepsOffset = summary?.stepsOffset ?: 0,
            stepsBand = summary?.stepsBand ?: summary?.steps,
            kcalOffset = summary?.kcalOffset ?: 0,
            kcalBand = summary?.kcalBand ?: summary?.activeKcal,
        )
    }
}
