package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DailyTotalsTest {
    @Test
    fun normalDayPrefersSummaryAndLiveOverInflatedMinuteSum() {
        val summary = DailyTotals.SummaryCounters(steps = 8_000, activeKcal = 618, stepsBand = 8_000, kcalBand = 618)
        val resolved = DailyTotals.resolve(minuteSteps = 8_000, minuteKcal = 734, minuteKcalFloor = 514, summary = summary)
        assertEquals(8_000, resolved.steps)
        assertEquals(618, resolved.activeKcal)
        assertFalse(resolved.activeKcalEstimated)

        val withLive = resolved.withLive(RealtimeStats(steps = 8_025, calories = 620, heartRate = 72, standingHours = 10))
        assertEquals(8_025, withLive.steps)
        assertEquals(620, withLive.activeKcal)
        assertFalse(withLive.activeKcalEstimated)
    }

    @Test
    fun normalDayWithoutSummaryUsesLiveOverCoarseMinutes() {
        val resolved = DailyTotals.resolve(minuteSteps = 8_000, minuteKcal = 734, minuteKcalFloor = 514, summary = null)
        assertEquals(734, resolved.activeKcal)
        assertTrue(resolved.activeKcalEstimated)

        val withLive = resolved.withLive(RealtimeStats(steps = 8_025, calories = 618, heartRate = null, standingHours = null))
        assertEquals(8_025, withLive.steps)
        assertEquals(618, withLive.activeKcal)
        assertFalse(withLive.activeKcalEstimated)
    }

    @Test
    fun alreadyOverwrittenSummaryAfterMidDayResetRecoversFromMinutes() {
        // Watch reset mid-day before offset tracking existed: summary was overwritten to 15 kcal / 200 steps,
        // while minutes still holds pre-reset + post-reset activity.
        val summary = DailyTotals.SummaryCounters(steps = 200, activeKcal = 15)
        val resolved = DailyTotals.resolve(minuteSteps = 5_200, minuteKcal = 468, minuteKcalFloor = 268, summary = summary)
        assertEquals(5_200, resolved.steps)
        assertEquals(468, resolved.activeKcal)
        assertTrue(resolved.activeKcalEstimated)

        // Live stats from the reset watch must NOT drop calories back to 15, and should tick up by unsynced delta.
        val withLive = resolved.withLive(RealtimeStats(steps = 220, calories = 17, heartRate = 75, standingHours = 1))
        assertEquals(5_220, withLive.steps)
        assertEquals(470, withLive.activeKcal)
    }

    @Test
    fun resetBeforeAnySummarySyncedDoesNotDropToPostResetLive() {
        val resolved = DailyTotals.resolve(minuteSteps = 5_000, minuteKcal = 450, minuteKcalFloor = 260, summary = null)
        val withLive = resolved.withLive(RealtimeStats(steps = 200, calories = 15, heartRate = null, standingHours = null))
        assertEquals(5_000, withLive.steps)
        assertEquals(450, withLive.activeKcal)
    }

    @Test
    fun steplessWorkoutResetDetectedByCalorieFloor() {
        // Stationary bike before reset (370 kcal over 45 min -> floor 325, almost no steps),
        // then watch reset to 15 kcal / 50 steps.
        val summary = DailyTotals.SummaryCounters(steps = 50, activeKcal = 15)
        val resolved = DailyTotals.resolve(minuteSteps = 100, minuteKcal = 385, minuteKcalFloor = 325, summary = summary)
        assertEquals(385, resolved.activeKcal)

        val withLive = resolved.withLive(RealtimeStats(steps = 50, calories = 15, heartRate = null, standingHours = null))
        assertEquals(385, withLive.activeKcal)
    }

    @Test
    fun mergeSummaryAccumulatesAcrossOneAndTwoResetsWithoutDoubleCounting() {
        val before = DailyTotals.SummaryCounters(steps = 5_000, activeKcal = 420, stepsBand = 5_000, kcalBand = 420)

        // First sync after reset: watch reports 200 steps, 15 kcal.
        val afterReset = DailyTotals.mergeSummary(before, newSteps = 200, newKcal = 15)
        assertTrue(afterReset.reset)
        assertEquals(5_000, afterReset.stepsOffset)
        assertEquals(200, afterReset.stepsBand)
        assertEquals(5_200, afterReset.steps)
        assertEquals(420, afterReset.kcalOffset)
        assertEquals(15, afterReset.kcalBand)
        assertEquals(435, afterReset.activeKcal)

        // Subsequent sync in the same post-reset session: watch reports 600 steps, 50 kcal.
        val next = DailyTotals.mergeSummary(
            DailyTotals.SummaryCounters(
                steps = afterReset.steps,
                activeKcal = afterReset.activeKcal,
                stepsOffset = afterReset.stepsOffset,
                stepsBand = afterReset.stepsBand,
                kcalOffset = afterReset.kcalOffset,
                kcalBand = afterReset.kcalBand,
            ),
            newSteps = 600,
            newKcal = 50,
        )
        assertFalse(next.reset)
        assertEquals(5_000, next.stepsOffset)
        assertEquals(600, next.stepsBand)
        assertEquals(5_600, next.steps)
        assertEquals(420, next.kcalOffset)
        assertEquals(50, next.kcalBand)
        assertEquals(470, next.activeKcal)

        // Live stats during the post-reset session tick smoothly on top of the offset.
        val summary = DailyTotals.SummaryCounters(
            steps = next.steps,
            activeKcal = next.activeKcal,
            stepsOffset = next.stepsOffset,
            stepsBand = next.stepsBand,
            kcalOffset = next.kcalOffset,
            kcalBand = next.kcalBand,
        )
        val resolved = DailyTotals.resolve(minuteSteps = 5_600, minuteKcal = 540, minuteKcalFloor = 330, summary = summary)
        assertEquals(470, resolved.activeKcal)
        assertFalse(resolved.activeKcalEstimated)

        val live = resolved.withLive(RealtimeStats(steps = 640, calories = 55, heartRate = 80, standingHours = 2))
        assertEquals(5_640, live.steps)
        assertEquals(475, live.activeKcal)

        // A second reset on the same day accumulates again.
        val secondReset = DailyTotals.mergeSummary(summary, newSteps = 30, newKcal = 3)
        assertTrue(secondReset.reset)
        assertEquals(5_600, secondReset.stepsOffset)
        assertEquals(5_630, secondReset.steps)
        assertEquals(470, secondReset.kcalOffset)
        assertEquals(473, secondReset.activeKcal)
    }

    @Test
    fun liveAfterResetBeforeSyncAddsPostResetCounterOnTopOfStoredSummary() {
        val summary = DailyTotals.SummaryCounters(steps = 5_000, activeKcal = 420, stepsBand = 5_000, kcalBand = 420)
        val resolved = DailyTotals.resolve(minuteSteps = 5_000, minuteKcal = 490, minuteKcalFloor = 300, summary = summary)

        // Watch just reset and streamed live stats before the post-reset sync completes.
        val live = resolved.withLive(RealtimeStats(steps = 200, calories = 15, heartRate = 70, standingHours = 1))
        assertEquals(5_200, live.steps)
        assertEquals(435, live.activeKcal)
        assertFalse(live.activeKcalEstimated)
    }

    @Test
    fun minorCalorieWobbleWhileStepsGrowIsNotTreatedAsReset() {
        val prev = DailyTotals.SummaryCounters(steps = 1_000, activeKcal = 80, stepsBand = 1_000, kcalBand = 80)
        val merged = DailyTotals.mergeSummary(prev, newSteps = 1_200, newKcal = 79)
        assertFalse(merged.reset)
        assertEquals(0, merged.kcalOffset)
        assertEquals(80, merged.activeKcal)
        assertEquals(1_200, merged.steps)
    }

    @Test
    fun smallSyncOrderStepLeadDoesNotInvalidateSummary() {
        // User walked 25 steps during sync between summary and details fetch.
        val summary = DailyTotals.SummaryCounters(steps = 8_000, activeKcal = 618, stepsBand = 8_000, kcalBand = 618)
        val resolved = DailyTotals.resolve(minuteSteps = 8_025, minuteKcal = 736, minuteKcalFloor = 515, summary = summary)
        assertEquals(8_025, resolved.steps)
        assertEquals(618, resolved.activeKcal)
        assertFalse(resolved.activeKcalEstimated)
    }
}
