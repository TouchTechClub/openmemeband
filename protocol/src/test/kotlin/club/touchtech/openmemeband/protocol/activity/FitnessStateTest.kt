package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.FitnessState.State
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FitnessStateTest {
    private fun close(expected: Double, actual: Double, tolerance: Double = 1e-6) =
        assertTrue(abs(expected - actual) < tolerance, "expected $expected, got $actual")

    @Test
    fun emptyHistoryReturnsNull() {
        assertNull(FitnessState.evaluate(emptyList()))
    }

    @Test
    fun fewerThan28DaysStaysPending() {
        val result = assertNotNull(FitnessState.evaluate(List(14) { 40 }))
        assertFalse(result.hasEnoughHistory)
        assertEquals(14, result.historyDays)
        assertEquals(280, result.acuteLoad)
        assertEquals(560, result.chronicTotal)
        assertNull(result.ratio)
        assertNull(result.state)
    }

    @Test
    fun steadyLoadOver28DaysIsMaintaining() {
        val result = assertNotNull(FitnessState.evaluate(List(28) { 30 }))
        assertTrue(result.hasEnoughHistory)
        assertEquals(210, result.acuteLoad)
        assertEquals(840, result.chronicTotal)
        close(210.0, result.chronicWeeklyAvg)
        close(1.0, assertNotNull(result.ratio))
        assertEquals(State.MAINTAINING, result.state)
    }

    @Test
    fun gradualBuildIsProductive() {
        // Three weeks of 210/week, then a fourth week of 280 (+33 % weekly load).
        val loads = List(21) { 30 } + List(7) { 40 }
        val result = assertNotNull(FitnessState.evaluate(loads))
        assertEquals(280, result.acuteLoad)
        assertEquals(910, result.chronicTotal)
        close(227.5, result.chronicWeeklyAvg)
        close(280.0 / 227.5, assertNotNull(result.ratio))
        assertEquals(State.PRODUCTIVE, result.state)
    }

    @Test
    fun sharpSpikeIsOverreaching() {
        // Three weeks of 140/week, then a fourth week of 350.
        val loads = List(21) { 20 } + List(7) { 50 }
        val result = assertNotNull(FitnessState.evaluate(loads))
        assertEquals(350, result.acuteLoad)
        assertEquals(770, result.chronicTotal)
        close(192.5, result.chronicWeeklyAvg)
        close(350.0 / 192.5, assertNotNull(result.ratio))
        assertEquals(State.OVERREACHING, result.state)
    }

    @Test
    fun restWeekAfterActiveWeeksIsDetraining() {
        val loads = List(21) { 40 } + List(7) { 0 }
        val result = assertNotNull(FitnessState.evaluate(loads))
        assertEquals(0, result.acuteLoad)
        assertEquals(840, result.chronicTotal)
        close(0.0, assertNotNull(result.ratio))
        assertEquals(State.DETRAINING, result.state)
    }

    @Test
    fun onlyLast28DaysCountInChronicWindow() {
        // Earlier heavy load outside the 28-day window does not pull the state into detraining.
        val loads = List(20) { 200 } + List(28) { 30 }
        val result = assertNotNull(FitnessState.evaluate(loads))
        assertEquals(48, result.historyDays)
        assertEquals(210, result.acuteLoad)
        assertEquals(840, result.chronicTotal)
        close(1.0, assertNotNull(result.ratio))
        assertEquals(State.MAINTAINING, result.state)
    }

    @Test
    fun tinyOrZeroRecentLoadHasNoState() {
        val allZero = assertNotNull(FitnessState.evaluate(List(35) { 0 }))
        assertTrue(allZero.hasEnoughHistory)
        assertNull(allZero.ratio)
        assertNull(allZero.state)

        val tiny = assertNotNull(FitnessState.evaluate(List(27) { 0 } + listOf(10)))
        assertTrue(tiny.hasEnoughHistory)
        assertEquals(10, tiny.chronicTotal)
        assertNull(tiny.ratio)
        assertNull(tiny.state)
    }

    @Test
    fun negativeLoadsClampToZero() {
        val loads = List(21) { 40 } + List(7) { -10 }
        val result = assertNotNull(FitnessState.evaluate(loads))
        assertEquals(0, result.acuteLoad)
        assertEquals(840, result.chronicTotal)
        assertEquals(State.DETRAINING, result.state)
    }

    @Test
    fun classifyBoundariesMatchConstants() {
        assertEquals(State.DETRAINING, FitnessState.classify(0.0))
        assertEquals(State.DETRAINING, FitnessState.classify(0.799))
        assertEquals(State.MAINTAINING, FitnessState.classify(0.80))
        assertEquals(State.MAINTAINING, FitnessState.classify(1.00))
        assertEquals(State.MAINTAINING, FitnessState.classify(1.049))
        assertEquals(State.PRODUCTIVE, FitnessState.classify(1.05))
        assertEquals(State.PRODUCTIVE, FitnessState.classify(1.20))
        assertEquals(State.PRODUCTIVE, FitnessState.classify(1.30))
        assertEquals(State.OVERREACHING, FitnessState.classify(1.301))
        assertEquals(State.OVERREACHING, FitnessState.classify(2.50))
    }

    @Test
    fun gaugePositionMapsSegmentBoundariesCleanly() {
        assertEquals(0f, FitnessState.gaugePosition(-1.0))
        assertEquals(0f, FitnessState.gaugePosition(0.0))
        assertEquals(0f, FitnessState.gaugePosition(Double.NaN))
        close(0.25, FitnessState.gaugePosition(FitnessState.DETRAINING_BELOW).toDouble(), 1e-5)
        close(0.50, FitnessState.gaugePosition(FitnessState.PRODUCTIVE_FROM).toDouble(), 1e-5)
        close(0.75, FitnessState.gaugePosition(FitnessState.OVERREACHING_ABOVE).toDouble(), 1e-5)
        close(1.00, FitnessState.gaugePosition(FitnessState.GAUGE_MAX_RATIO).toDouble(), 1e-5)
        assertEquals(1f, FitnessState.gaugePosition(3.5))
    }

    @Test
    fun estimateWorkoutLoadScalesMonotonicallyWithHrAndDuration() {
        assertEquals(0, FitnessState.estimateWorkoutLoad(durationSeconds = 45, avgHr = 150))
        assertEquals(0, FitnessState.estimateWorkoutLoad(durationSeconds = 0, avgHr = 150))

        // Without heart rate, falls back to duration in minutes.
        assertEquals(30, FitnessState.estimateWorkoutLoad(durationSeconds = 1800, avgHr = null))

        // Higher average HR over the same duration produces higher TRIMP load.
        val veryEasy = FitnessState.estimateWorkoutLoad(durationSeconds = 1800, avgHr = 55, restingHr = 60, maxHr = 190)
        val easy = FitnessState.estimateWorkoutLoad(durationSeconds = 1800, avgHr = 115, restingHr = 60, maxHr = 190)
        val moderate = FitnessState.estimateWorkoutLoad(durationSeconds = 1800, avgHr = 145, restingHr = 60, maxHr = 190)
        val hard = FitnessState.estimateWorkoutLoad(durationSeconds = 1800, avgHr = 175, restingHr = 60, maxHr = 190)
        assertTrue(veryEasy in 1 until easy, "expected 1 <= $veryEasy < $easy")
        assertTrue(easy < moderate, "expected $easy < $moderate")
        assertTrue(moderate < hard, "expected $moderate < $hard")

        // Longer duration at the same HR produces higher load.
        val longer = FitnessState.estimateWorkoutLoad(durationSeconds = 3600, avgHr = 145, restingHr = 60, maxHr = 190)
        assertTrue(longer > moderate)
    }
}
