package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.Readiness.Factor
import club.touchtech.openmemeband.protocol.activity.Readiness.Inputs
import club.touchtech.openmemeband.protocol.activity.Readiness.Level
import club.touchtech.openmemeband.protocol.activity.Readiness.RestingBaseline
import kotlin.math.abs
import kotlin.math.exp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReadinessTest {
    /** Usual 50 ms with an SD of 0.2 on the log scale. */
    private val hrvBase = NightlyHrv.Baseline(50.0, 50 * exp(-0.2), 50 * exp(0.2), 30)
    private val rhrBase = RestingBaseline(mean = 55.0, sd = 2.0, days = 30)

    /** RMSSD [z] log-SDs from the usual. */
    private fun hrvAt(z: Double) = 50 * exp(0.2 * z)

    // --- parts ---

    @Test
    fun hrvPartIs75AtUsualAnd25PerSd() {
        assertEquals(75, Readiness.hrvPart(50.0, hrvBase))
        assertEquals(50, Readiness.hrvPart(hrvBase.low, hrvBase))
        assertEquals(100, Readiness.hrvPart(hrvBase.high, hrvBase))
        assertEquals(25, Readiness.hrvPart(hrvAt(-2.0), hrvBase))
        assertEquals(0, Readiness.hrvPart(hrvAt(-3.0), hrvBase))
    }

    @Test
    fun hrvPartClamps() {
        assertEquals(0, Readiness.hrvPart(5.0, hrvBase))
        assertEquals(100, Readiness.hrvPart(500.0, hrvBase))
    }

    @Test
    fun flatBaselineUsesTheSdFloor() {
        val flat = NightlyHrv.Baseline(50.0, 50.0, 50.0, 20)
        val z = Readiness.hrvZ(50 * exp(-Readiness.MIN_LOG_SD), flat)
        assertTrue(abs(z + 1) < 1e-9, "one floor-SD under is z = -1, got $z")
        assertEquals(50, Readiness.hrvPart(50 * exp(-Readiness.MIN_LOG_SD), flat))
    }

    @Test
    fun higherRestingHrIsWorse() {
        assertEquals(75, Readiness.restingPart(55, rhrBase))
        assertEquals(50, Readiness.restingPart(57, rhrBase))
        assertEquals(100, Readiness.restingPart(53, rhrBase))
        assertEquals(0, Readiness.restingPart(70, rhrBase))
        // A spread under 1 bpm counts as 1.
        assertEquals(50, Readiness.restingPart(56, RestingBaseline(55.0, 0.0, 20)))
    }

    @Test
    fun sleepPartIsTheScore() {
        assertEquals(82, Readiness.sleepPart(82))
        assertEquals(100, Readiness.sleepPart(120))
        assertEquals(0, Readiness.sleepPart(-3))
    }

    @Test
    fun formPartForgivesModerateNegative() {
        assertEquals(100, Readiness.formPart(0.25))
        assertEquals(100, Readiness.formPart(0.0))
        assertEquals(100, Readiness.formPart(-0.10))
        assertEquals(85, Readiness.formPart(-0.20))
        assertEquals(70, Readiness.formPart(-0.30))
        assertEquals(35, Readiness.formPart(-0.45))
        assertEquals(0, Readiness.formPart(-0.60))
        assertEquals(0, Readiness.formPart(-1.5))
    }

    @Test
    fun recoveryPartFallsOverThreeDays() {
        assertEquals(100, Readiness.recoveryPart(0.0))
        assertEquals(100, Readiness.recoveryPart(-4.0))
        assertEquals(50, Readiness.recoveryPart(36.0))
        assertEquals(0, Readiness.recoveryPart(96.0))
    }

    // --- weighting ---

    @Test
    fun weightsAllFourInputs() {
        val s = assertNotNull(
            Readiness.score(Inputs(hrvAt(0.0), hrvBase, sleepScore = 60, restingHr = 57, restingBaseline = rhrBase, formShare = -0.20)),
        )
        // (75·40 + 60·25 + 50·15 + 85·20) / 100 = 69.5 → 70
        assertEquals(70, s.value)
        assertEquals(Level.READY, s.level)
        assertEquals(listOf(Factor.HRV, Factor.SLEEP, Factor.RESTING_HR, Factor.LOAD), s.parts.map { it.factor })
        assertEquals(listOf(40, 25, 15, 20), s.parts.map { it.weight })
    }

    @Test
    fun missingInputsRenormalise() {
        // HRV 75 and sleep 40 only: (75·40 + 40·25) / 65 = 61.5 → 62.
        val s = assertNotNull(Readiness.score(Inputs(hrvAt(0.0), hrvBase, sleepScore = 40)))
        assertEquals(62, s.value)
        assertEquals(Level.STEADY, s.level)
        assertEquals(2, s.parts.size)
    }

    @Test
    fun hrvAloneIsEnough() {
        val s = assertNotNull(Readiness.score(Inputs(hrvAt(-2.0), hrvBase)))
        assertEquals(25, s.value)
        assertEquals(Level.TAKE_IT_EASY, s.level)
    }

    @Test
    fun noHrvOrBaselineMeansNoScore() {
        assertNull(Readiness.score(Inputs(null, hrvBase, sleepScore = 90)))
        assertNull(Readiness.score(Inputs(50.0, null, sleepScore = 90)))
        assertNull(Readiness.score(Inputs(0.0, hrvBase, sleepScore = 90)))
    }

    @Test
    fun restingHrNeedsItsBaseline() {
        val s = assertNotNull(Readiness.score(Inputs(hrvAt(0.0), hrvBase, restingHr = 80)))
        assertEquals(listOf(Factor.HRV), s.parts.map { it.factor })
    }

    @Test
    fun formBeatsRecoveryHours() {
        val withForm = assertNotNull(Readiness.score(Inputs(hrvAt(0.0), hrvBase, formShare = 0.0, recoveryHours = 72.0)))
        assertEquals(100, withForm.parts.single { it.factor == Factor.LOAD }.score)
        val withoutForm = assertNotNull(Readiness.score(Inputs(hrvAt(0.0), hrvBase, recoveryHours = 72.0)))
        assertEquals(0, withoutForm.parts.single { it.factor == Factor.LOAD }.score)
    }

    @Test
    fun levels() {
        assertEquals(Level.READY, Readiness.level(100))
        assertEquals(Level.READY, Readiness.level(70))
        assertEquals(Level.STEADY, Readiness.level(69))
        assertEquals(Level.STEADY, Readiness.level(50))
        assertEquals(Level.TAKE_IT_EASY, Readiness.level(49))
        assertEquals(Level.TAKE_IT_EASY, Readiness.level(0))
    }

    // --- reason ---

    @Test
    fun noReasonWhenEverythingIsFine() {
        val s = assertNotNull(Readiness.score(Inputs(hrvAt(0.5), hrvBase, sleepScore = 80, restingHr = 55, restingBaseline = rhrBase, formShare = 0.0)))
        assertNull(s.reason)
    }

    @Test
    fun reasonIsThePartThatCostTheMostPoints() {
        // HRV 50 costs 50·40 = 2000; sleep 15 costs 85·25 = 2125.
        val s = assertNotNull(Readiness.score(Inputs(hrvAt(-1.0), hrvBase, sleepScore = 15)))
        assertEquals(Factor.SLEEP, s.reason)
        // Sleep 55 costs only 45·25 = 1125 but HRV 25 costs 75·40 = 3000.
        val t = assertNotNull(Readiness.score(Inputs(hrvAt(-2.0), hrvBase, sleepScore = 55)))
        assertEquals(Factor.HRV, t.reason)
    }

    @Test
    fun reasonCanBeRestingHrOrLoad() {
        val rhr = assertNotNull(Readiness.score(Inputs(hrvAt(0.0), hrvBase, sleepScore = 80, restingHr = 62, restingBaseline = rhrBase)))
        assertEquals(Factor.RESTING_HR, rhr.reason)
        val load = assertNotNull(Readiness.score(Inputs(hrvAt(0.0), hrvBase, sleepScore = 80, formShare = -0.5)))
        assertEquals(Factor.LOAD, load.reason)
    }

    @Test
    fun aMildlyLowPartIsNotAReason() {
        // HRV at 60 costs the most, but 60 isn't low enough to name.
        val s = assertNotNull(Readiness.score(Inputs(hrvAt(-0.6), hrvBase, sleepScore = 90)))
        assertEquals(60, s.parts.first().score)
        assertNull(s.reason)
    }

    // --- resting baseline ---

    @Test
    fun restingBaselineNeedsFourteenDays() {
        assertNull(Readiness.restingBaseline(List(13) { 55 }))
        val b = assertNotNull(Readiness.restingBaseline(List(7) { 54 } + List(7) { 56 }))
        assertEquals(14, b.days)
        assertTrue(abs(b.mean - 55.0) < 1e-9)
        assertTrue(abs(b.sd - 1.0377) < 1e-3, "sample SD, got ${b.sd}")
    }

    @Test
    fun restingBaselineSkipsZeros() {
        assertNull(Readiness.restingBaseline(List(13) { 55 } + 0))
    }
}
