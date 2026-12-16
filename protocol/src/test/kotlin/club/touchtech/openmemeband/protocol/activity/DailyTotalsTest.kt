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
        assertEquals(618, withLive.activeKcal)
        assertFalse(withLive.activeKcalEstimated)
    }

    @Test
    fun normalDayWithoutSummaryKeepsMinuteEstimateOverLiveCalories() {
        val resolved = DailyTotals.resolve(minuteSteps = 8_000, minuteKcal = 734, minuteKcalFloor = 514, summary = null)
        assertEquals(734, resolved.activeKcal)
        assertTrue(resolved.activeKcalEstimated)

        val withLive = resolved.withLive(RealtimeStats(steps = 8_025, calories = 618, heartRate = null, standingHours = null))
        assertEquals(8_025, withLive.steps)
        assertEquals(734, withLive.activeKcal)
        assertTrue(withLive.activeKcalEstimated)
    }

    @Test
    fun liveCaloriesAboveTheBandsOwnFigureAreIgnored() {
        // Band 10, 2026-12-16: summary and band face 453 kcal, live 8/47 stream 549 kcal at the same steps.
        val summary = DailyTotals.SummaryCounters(steps = 3_833, activeKcal = 453, stepsBand = 3_833, kcalBand = 453)
        val resolved = DailyTotals.resolve(minuteSteps = 3_833, minuteKcal = 452, minuteKcalFloor = 304, summary = summary)
        val withLive = resolved.withLive(RealtimeStats(steps = 3_833, calories = 549, heartRate = 80, standingHours = 5))
        assertEquals(453, withLive.activeKcal)
        assertFalse(withLive.activeKcalEstimated)
        assertEquals(3_833, withLive.steps)
    }

    @Test
    fun liveCaloriesStandInAsAnEstimateOnADayWithNoneStored() {
        val withLive = DailyTotals.DailyActivity.EMPTY.withLive(RealtimeStats(steps = 40, calories = 3, heartRate = null, standingHours = null))
        assertEquals(3, withLive.activeKcal)
        assertTrue(withLive.activeKcalEstimated)
        assertEquals(40, withLive.steps)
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

        // Live stats from the reset watch must NOT drop calories back to 15; steps tick up by the unsynced delta.
        val withLive = resolved.withLive(RealtimeStats(steps = 220, calories = 17, heartRate = 75, standingHours = 1))
        assertEquals(5_220, withLive.steps)
        assertEquals(468, withLive.activeKcal)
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
        assertEquals(470, live.activeKcal)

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
        assertEquals(420, live.activeKcal)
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

    @Test
    fun minorCalorieWobbleWhileStepsFlatDoesNotTriggerResetOrDoubleLive() {
        // Sitting still while band recalculates calories down by 1 kcal must not bank an offset.
        val prev = DailyTotals.SummaryCounters(steps = 1_200, activeKcal = 99, stepsBand = 1_200, kcalBand = 99)
        val merged = DailyTotals.mergeSummary(prev, newSteps = 1_200, newKcal = 98)
        assertFalse(merged.reset)
        assertEquals(0, merged.kcalOffset)
        assertEquals(0, merged.stepsOffset)
        assertEquals(99, merged.activeKcal)

        // Same for a 1 kcal rounding difference between synced summary and live 8/47 counters.
        val summary = DailyTotals.SummaryCounters(steps = 6_000, activeKcal = 524, stepsBand = 6_000, kcalBand = 524)
        val resolved = DailyTotals.resolve(minuteSteps = 6_000, minuteKcal = 622, minuteKcalFloor = 557, summary = summary)
        val withLive = resolved.withLive(RealtimeStats(steps = 6_000, calories = 523, heartRate = 72, standingHours = 8))
        assertEquals(6_000, withLive.steps)
        assertEquals(524, withLive.activeKcal)
    }

    @Test
    fun activeDayWhereMinuteKcalFloorExceedsBandSummaryStillPrefersBandSummaryAndLive() {
        // High-burn workout minutes can push even sum(max(0, k - 1)) above the band's real active kcal.
        val summary = DailyTotals.SummaryCounters(steps = 6_000, activeKcal = 523, stepsBand = 6_000, kcalBand = 523)
        val resolved = DailyTotals.resolve(minuteSteps = 6_000, minuteKcal = 622, minuteKcalFloor = 557, summary = summary)
        assertEquals(523, resolved.activeKcal)
        assertFalse(resolved.activeKcalEstimated)

        val withLive = resolved.withLive(RealtimeStats(steps = 6_010, calories = 523, heartRate = 74, standingHours = 8))
        assertEquals(523, withLive.activeKcal)
        assertFalse(withLive.activeKcalEstimated)
    }

    @Test
    fun moderateSyncLagDoesNotFallBackToInflatedMinuteCalories() {
        // Summary synced earlier (470 kcal / 5,200 steps), then minutes synced up to 6,000 steps.
        val summary = DailyTotals.SummaryCounters(steps = 5_200, activeKcal = 470, stepsBand = 5_200, kcalBand = 470)
        val resolved = DailyTotals.resolve(minuteSteps = 6_000, minuteKcal = 622, minuteKcalFloor = 557, summary = summary)
        assertEquals(470, resolved.activeKcal)
        assertFalse(resolved.activeKcalEstimated)

        // Calories stay on the synced summary (the next sync brings 523), never the inflated 622.
        val withLive = resolved.withLive(RealtimeStats(steps = 6_000, calories = 523, heartRate = 70, standingHours = 8))
        assertEquals(470, withLive.activeKcal)
    }

    @Test
    fun storedFalseOffsetIsIgnoredWhenResolvingAndWithLive() {
        // A row written before the fix: 96 kcal banked by a false reset, band now at 439 -> stored 535.
        val summary = DailyTotals.SummaryCounters(
            steps = 7_500, activeKcal = 535, stepsOffset = 1_500, stepsBand = 6_000, kcalOffset = 96, kcalBand = 439,
        )
        val resolved = DailyTotals.resolve(minuteSteps = 6_000, minuteKcal = 520, minuteKcalFloor = 400, summary = summary)
        assertEquals(6_000, resolved.steps)
        assertEquals(439, resolved.activeKcal)
        assertFalse(resolved.activeKcalEstimated)

        val withLive = resolved.withLive(RealtimeStats(steps = 6_020, calories = 441, heartRate = 70, standingHours = 6))
        assertEquals(6_020, withLive.steps)
        assertEquals(439, withLive.activeKcal)
    }

    @Test
    fun calorieOnlyZeroWhileStepsHoldIsNotAReset() {
        val prev = DailyTotals.SummaryCounters(steps = 1_500, activeKcal = 96, stepsBand = 1_500, kcalBand = 96)
        val merged = DailyTotals.mergeSummary(prev, newSteps = 1_520, newKcal = 0)
        assertFalse(merged.reset)
        assertEquals(0, merged.kcalOffset)
        assertEquals(96, merged.activeKcal)
        assertEquals(1_520, merged.steps)
    }

    @Test
    fun realResetWithFewPreResetStepsKeepsItsCaloriesWhenTheFloorShowsThem() {
        // Stationary bike before the reset: 30 steps, 300 kcal. The band restarts and counts 40 steps / 20 kcal.
        val stored = DailyTotals.SummaryCounters(
            steps = 70, activeKcal = 320, stepsOffset = 30, stepsBand = 40, kcalOffset = 300, kcalBand = 20,
        )
        val resolved = DailyTotals.resolve(minuteSteps = 70, minuteKcal = 360, minuteKcalFloor = 290, summary = stored)
        assertTrue(resolved.activeKcal!! >= 320)
    }

    private fun DailyTotals.MergedCounters.stored() =
        DailyTotals.SummaryCounters(steps, activeKcal, stepsOffset, stepsBand, kcalOffset, kcalBand)

    @Test
    fun transientZeroAfterReconnectIsIgnoredOnceBandResumesItsRealCount() {
        // Morning: 1,500 steps / 96 kcal synced. Right after a reconnect the band sends a zero summary.
        val morning = DailyTotals.SummaryCounters(steps = 1_500, activeKcal = 96, stepsBand = 1_500, kcalBand = 96)
        val zero = DailyTotals.mergeSummary(morning, newSteps = 0, newKcal = 0)
        assertTrue(zero.reset)
        assertEquals(96, zero.activeKcal)

        // In the window before the next summary, live steps resume at the real count: no doubling.
        val window = DailyTotals.resolve(minuteSteps = 1_500, minuteKcal = 100, minuteKcalFloor = 70, summary = zero.stored())
        val live = window.withLive(RealtimeStats(steps = 1_510, calories = 150, heartRate = 70, standingHours = 2))
        assertEquals(1_510, live.steps)
        assertEquals(96, live.activeKcal)

        // Next sync: the band is back on its real count, which already includes the morning. The stored
        // offsets stay, but resolving against the day's minutes sets them aside.
        val resumed = DailyTotals.mergeSummary(zero.stored(), newSteps = 6_000, newKcal = 439)
        assertFalse(resumed.reset)
        assertEquals(1_500, resumed.stepsOffset)
        val resolved = DailyTotals.resolve(minuteSteps = 5_980, minuteKcal = 445, minuteKcalFloor = 300, summary = resumed.stored())
        assertEquals(6_000, resolved.steps)
        assertEquals(439, resolved.activeKcal)
        assertFalse(resolved.activeKcalEstimated)
    }

    @Test
    fun realResetSurvivesASummaryThatArrivesBeforeItsMinutes() {
        // Morning 1,500 steps / 96 kcal, then a genuine reset (200 / 15).
        val morning = DailyTotals.SummaryCounters(steps = 1_500, activeKcal = 96, stepsBand = 1_500, kcalBand = 96)
        val afterReset = DailyTotals.mergeSummary(morning, newSteps = 200, newKcal = 15)
        assertTrue(afterReset.reset)

        // A later sync fetches the summary (4,000 / 300) before the minutes that cover it.
        val later = DailyTotals.mergeSummary(afterReset.stored(), newSteps = 4_000, newKcal = 300)
        assertEquals(1_500, later.stepsOffset)
        assertEquals(96, later.kcalOffset)

        // Once the minutes catch up they show the morning on top of the band's count: the offset is real.
        val resolved = DailyTotals.resolve(minuteSteps = 5_500, minuteKcal = 450, minuteKcalFloor = 290, summary = later.stored())
        assertEquals(5_500, resolved.steps)
        assertEquals(396, resolved.activeKcal)
    }

    @Test
    fun realResetKeepsItsOffsetsWhenMinutesHoldPreResetActivity() {
        val before = DailyTotals.SummaryCounters(steps = 5_000, activeKcal = 420, stepsBand = 5_000, kcalBand = 420)
        val afterReset = DailyTotals.mergeSummary(before, newSteps = 200, newKcal = 15)
        assertTrue(afterReset.reset)
        val later = DailyTotals.mergeSummary(afterReset.stored(), newSteps = 6_000, newKcal = 450)
        val resolved = DailyTotals.resolve(minuteSteps = 11_000, minuteKcal = 950, minuteKcalFloor = 700, summary = later.stored())
        assertEquals(11_000, resolved.steps)
        assertEquals(870, resolved.activeKcal)
    }

    @Test
    fun falseOffsetStaysIgnoredWhileMinutesRunAheadOfTheBandDuringASync() {
        // 1,500 steps / 96 kcal banked by a false reset. The wearer walks during a sync, so fresh minute
        // records run a few hundred steps ahead of the band's summary.
        val stored = DailyTotals.SummaryCounters(
            steps = 7_500, activeKcal = 538, stepsOffset = 1_500, stepsBand = 6_000, kcalOffset = 96, kcalBand = 442,
        )
        val resolved = DailyTotals.resolve(minuteSteps = 6_300, minuteKcal = 525, minuteKcalFloor = 405, summary = stored)
        assertEquals(442, resolved.activeKcal)
        assertEquals(6_300, resolved.steps)
    }

    @Test
    fun resetAfterALowStepWorkoutIsStillAResetOnceStepsRecover() {
        // Stationary bike: 100 steps / 300 kcal. Reset, then 200 steps / 20 kcal walked before the sync.
        assertTrue(DailyTotals.isReset(prevSteps = 100, prevKcal = 300, newSteps = 200, newKcal = 20))
        val prev = DailyTotals.SummaryCounters(steps = 100, activeKcal = 300, stepsBand = 100, kcalBand = 300)
        val merged = DailyTotals.mergeSummary(prev, newSteps = 200, newKcal = 20)
        val resolved = DailyTotals.resolve(minuteSteps = 300, minuteKcal = 330, minuteKcalFloor = 280, summary = merged.stored())
        assertEquals(320, resolved.activeKcal)
    }

    @Test
    fun stationaryWorkoutOffsetSurvivesALaterActiveAfternoon() {
        // Banked 30 steps / 200 kcal; the afternoon brings the band to 3,000 steps / 300 kcal.
        val stored = DailyTotals.SummaryCounters(
            steps = 3_030, activeKcal = 500, stepsOffset = 30, stepsBand = 3_000, kcalOffset = 200, kcalBand = 300,
        )
        val resolved = DailyTotals.resolve(minuteSteps = 3_030, minuteKcal = 540, minuteKcalFloor = 420, summary = stored)
        assertEquals(500, resolved.activeKcal)
    }

    @Test
    fun stepslessWorkoutOffsetSurvivesALargerPostResetWorkout() {
        // 30 steps / 300 kcal on a bike, real reset, then 40 steps / 450 kcal: minutes floor 650.
        val stored = DailyTotals.SummaryCounters(
            steps = 70, activeKcal = 750, stepsOffset = 30, stepsBand = 40, kcalOffset = 300, kcalBand = 450,
        )
        val resolved = DailyTotals.resolve(minuteSteps = 70, minuteKcal = 800, minuteKcalFloor = 650, summary = stored)
        assertEquals(750, resolved.activeKcal)
    }

    @Test
    fun bandAtZeroNeverCoversBankedOffsets() {
        // Light morning (100 steps / 25 kcal, floor 0), then the band reads 0 / 0.
        assertFalse(
            DailyTotals.offsetsAreFalse(
                stepsBand = 0, kcalBand = 0, stepsOffset = 100, kcalOffset = 25,
                minuteSteps = 100, minuteKcal = 10, minuteKcalFloor = 0,
            ),
        )
    }
}
