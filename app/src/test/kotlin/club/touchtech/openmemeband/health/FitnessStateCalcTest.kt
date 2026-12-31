package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.FitnessState
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class FitnessStateCalcTest {
    private val today = LocalDate.of(2026, 12, 22)

    private fun weekEnding(end: LocalDate): List<LocalDate> = (6L downTo 0L).map { end.minusDays(it) }

    @Test
    fun returnsNullWithoutNativeLoad() {
        assertNull(FitnessStateCalc.evaluate(weekEnding(today), emptyMap(), today = today))
        val zeros = (27L downTo 0L).associate { today.minusDays(it) to 0 }
        assertNull(FitnessStateCalc.evaluate(weekEnding(today), zeros, today = today))
    }

    @Test
    fun usesBandLoadsWhenAvailable() {
        val bandLoads = (27L downTo 0L).associate { today.minusDays(it) to 30 }
        val snap = assertNotNull(FitnessStateCalc.evaluate(weekEnding(today), bandLoads, today = today))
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
        val snap = assertNotNull(FitnessStateCalc.evaluate(weekEnding(today), bandLoads, today = today))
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
        val snap = assertNotNull(FitnessStateCalc.evaluate(weekEnding(pastEnd), bandLoads, today = today))
        assertEquals(pastEnd, snap.date)
        assertEquals(FitnessState.State.MAINTAINING, snap.result.state)
        assertEquals(210, snap.result.acuteLoad)
    }

    @Test
    fun returnsNullWhenOnlyFutureLoadsExist() {
        val pastEnd = today.minusDays(14)
        val bandLoads = (6L downTo 0L).associate { today.minusDays(it) to 60 }
        assertNull(FitnessStateCalc.evaluate(weekEnding(pastEnd), bandLoads, today = today))
    }

    // 2026-12-22 is a Tuesday: trains Tuesday, Thursday and Saturday.
    private fun threeDaysAWeek(todayLoad: Int?): Map<LocalDate, Int> =
        (1L..41L).map { today.minusDays(it) }
            .filter { it.dayOfWeek.value in setOf(2, 4, 6) }
            .associateWith { 100 } + listOfNotNull(todayLoad?.let { today to it })

    @Test
    fun trainingDayMorningIsNotDetraining() {
        listOf(null, 0, 5).forEach { sofar ->
            val snap = assertNotNull(FitnessStateCalc.evaluate(weekEnding(today), threeDaysAWeek(sofar), today = today))
            assertEquals(FitnessState.State.MAINTAINING, snap.result.state, "load so far: $sofar")
            assertEquals(today.minusDays(1), snap.date)
            assertEquals(300, snap.result.acuteLoad)
        }
    }

    @Test
    fun todayCountsOnceItsSessionIsDone() {
        val snap = assertNotNull(FitnessStateCalc.evaluate(weekEnding(today), threeDaysAWeek(250), today = today))
        assertEquals(today, snap.date)
        assertEquals(450, snap.result.acuteLoad)
        assertEquals(FitnessState.State.OVERREACHING, snap.result.state)
    }

    @Test
    fun aRealBreakStillReadsAsDetraining() {
        val loads = threeDaysAWeek(null).filterKeys { it.isBefore(today.minusDays(6)) }
        val snap = assertNotNull(FitnessStateCalc.evaluate(weekEnding(today), loads, today = today))
        assertEquals(FitnessState.State.DETRAINING, snap.result.state)
    }

    @Test
    fun aPastDayIsComplete() {
        // Looking back at a week that ended on a missed training day counts that day as it was.
        val loads = threeDaysAWeek(null)
        val later = today.plusDays(7)
        val snap = assertNotNull(FitnessStateCalc.evaluate(weekEnding(today), loads, today = later))
        assertEquals(today, snap.date)
        assertEquals(200, snap.result.acuteLoad)
    }
}
