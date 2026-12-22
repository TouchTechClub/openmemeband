package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.health.FitnessStateCalc.WorkoutInput
import club.touchtech.openmemeband.protocol.activity.FitnessState
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FitnessStateCalcTest {
    private val zone = ZoneOffset.UTC
    private val today = LocalDate.of(2026, 12, 22)

    private fun weekEnding(end: LocalDate): List<LocalDate> = (6L downTo 0L).map { end.minusDays(it) }

    private fun epoch(date: LocalDate, hour: Int = 8): Long = date.atTime(hour, 0).toEpochSecond(ZoneOffset.UTC)

    @Test
    fun returnsNullWithoutBandLoadsOrWorkouts() {
        assertNull(FitnessStateCalc.evaluate(weekEnding(today), emptyMap(), emptyList(), zone, today = today))
    }

    @Test
    fun usesBandLoadsWhenAvailable() {
        val bandLoads = (27L downTo 0L).associate { today.minusDays(it) to 30 }
        val snap = assertNotNull(FitnessStateCalc.evaluate(weekEnding(today), bandLoads, emptyList(), zone, today = today))
        assertFalse(snap.estimated)
        assertEquals(today, snap.date)
        assertEquals(FitnessState.State.MAINTAINING, snap.result.state)
        assertEquals(210, snap.result.acuteLoad)
        assertEquals(840, snap.result.chronicTotal)
    }

    @Test
    fun countsRestDaysOnlyFromFirstPositiveLoad() {
        // Older 0-load days before training started should not make history look settled early.
        val bandLoads = ((40L downTo 10L).associate { today.minusDays(it) to 0 }) +
            ((9L downTo 0L).associate { today.minusDays(it) to 45 })
        val snap = assertNotNull(FitnessStateCalc.evaluate(weekEnding(today), bandLoads, emptyList(), zone, today = today))
        assertFalse(snap.result.hasEnoughHistory)
        assertEquals(10, snap.result.historyDays)
        assertNull(snap.result.state)
    }

    @Test
    fun ignoresFutureLoadsWhenViewingAnEarlierWeek() {
        val pastEnd = today.minusDays(14)
        // Steady 30/day up through pastEnd, then a big spike after pastEnd.
        val bandLoads = (41L downTo 14L).associate { today.minusDays(it) to 30 } +
            (13L downTo 0L).associate { today.minusDays(it) to 120 }
        val snap = assertNotNull(FitnessStateCalc.evaluate(weekEnding(pastEnd), bandLoads, emptyList(), zone, today = today))
        assertEquals(pastEnd, snap.date)
        assertEquals(FitnessState.State.MAINTAINING, snap.result.state)
        assertEquals(210, snap.result.acuteLoad)
    }

    @Test
    fun fallsBackToEstimatedWorkoutLoadsWhenBandReportsNoLoad() {
        // 3 workouts/week of 30 min for 3 weeks, then 3 workouts of 40 min in week 4.
        val earlierDays = listOf(27L, 25L, 23L, 20L, 18L, 16L, 13L, 11L, 9L)
        val recentDays = listOf(6L, 4L, 2L)
        val workouts = earlierDays.map { back ->
            val start = epoch(today.minusDays(back))
            WorkoutInput(start = start, end = start + 1800, durationS = 1800, avgHr = 145)
        } + recentDays.map { back ->
            val start = epoch(today.minusDays(back))
            WorkoutInput(start = start, end = start + 2400, durationS = 2400, avgHr = 145)
        }
        val snap = assertNotNull(
            FitnessStateCalc.evaluate(
                days = weekEnding(today),
                bandLoads = emptyMap(),
                workouts = workouts,
                zone = zone,
                restingHr = 60,
                maxHr = 190,
                today = today,
            ),
        )
        assertTrue(snap.estimated)
        assertTrue(snap.result.hasEnoughHistory)
        assertEquals(28, snap.result.historyDays)
        assertEquals(FitnessState.State.PRODUCTIVE, snap.result.state)
    }

    @Test
    fun neverMixesBandLoadsWithEstimatedWorkoutLoads() {
        // Band reported load on day -2 only; earlier workouts without band load must not mix scales.
        val bandLoads = mapOf(today.minusDays(2) to 60)
        val workouts = (30L downTo 0L).map { back ->
            val start = epoch(today.minusDays(back))
            WorkoutInput(start = start, end = start + 2400, durationS = 2400, avgHr = 150)
        }
        val snap = assertNotNull(FitnessStateCalc.evaluate(weekEnding(today), bandLoads, workouts, zone, today = today))
        assertFalse(snap.estimated)
        assertEquals(3, snap.result.historyDays)
        assertEquals(60, snap.result.acuteLoad)
        assertNull(snap.result.state)
    }

    @Test
    fun sumsMultipleEstimatedWorkoutsOnTheSameDay() {
        val day = today
        val morning = WorkoutInput(epoch(day, 7), epoch(day, 7) + 1800, 1800, avgHr = null)
        val evening = WorkoutInput(epoch(day, 18), epoch(day, 18) + 1200, 1200, avgHr = null)
        val daily = FitnessStateCalc.estimatedDailyLoads(listOf(morning, evening), zone, restingHr = null, maxHr = null, female = false)
        assertEquals(50, daily[day])
    }
}
