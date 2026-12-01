package club.touchtech.openmemeband.protocol.activity

import kotlin.math.abs
import kotlin.math.exp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FitnessFatigueTest {
    private fun close(expected: Double, actual: Double, tolerance: Double = 1e-9) =
        assertTrue(abs(expected - actual) < tolerance, "expected $expected, got $actual")

    @Test
    fun firstDayMovesEachAverageByItsShare() {
        val day = FitnessFatigue.series(listOf(100)).single()
        close(100 * (1 - exp(-1.0 / 42)), day.fitness)
        close(100 * (1 - exp(-1.0 / 7)), day.fatigue)
        assertTrue(day.form < 0, "a hard first day leaves you tired")
    }

    @Test
    fun steadyLoadSettlesAtThatLoad() {
        val last = FitnessFatigue.series(List(1000) { 60 }).last()
        close(60.0, last.fitness, 1e-3)
        close(60.0, last.fatigue, 1e-3)
        close(0.0, last.form, 1e-3)
    }

    @Test
    fun restDaysClearFatigueFasterThanFitness() {
        val days = FitnessFatigue.series(List(60) { 80 } + List(7) { 0 })
        val before = days[59]
        val after = days.last()
        assertTrue(after.fatigue / before.fatigue < after.fitness / before.fitness)
        assertTrue(after.form > 0, "a rest week makes you fresh")
    }

    @Test
    fun emptyHistoryGivesNoDays() {
        assertEquals(emptyList(), FitnessFatigue.series(emptyList()))
    }

    @Test
    fun zonesFollowFormAsAShareOfFitness() {
        assertEquals(FitnessFatigue.Zone.FRESH_DETRAINING, FitnessFatigue.zone(50.0, 15.0))
        assertEquals(FitnessFatigue.Zone.FRESH, FitnessFatigue.zone(50.0, 5.0))
        assertEquals(FitnessFatigue.Zone.NEUTRAL, FitnessFatigue.zone(50.0, 0.0))
        assertEquals(FitnessFatigue.Zone.NEUTRAL, FitnessFatigue.zone(50.0, -5.0))
        assertEquals(FitnessFatigue.Zone.BUILDING, FitnessFatigue.zone(50.0, -10.0))
        assertEquals(FitnessFatigue.Zone.OVERREACHING, FitnessFatigue.zone(50.0, -20.0))
        assertNull(FitnessFatigue.zone(0.5, 0.0))
    }
}
