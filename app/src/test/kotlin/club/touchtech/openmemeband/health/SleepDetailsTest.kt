package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.NightlyHrv
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SleepDetailsTest {
    private val start = 1_795_212_600L
    private val end = start + 7 * 3600L + 30 * 60L // 7h 30m

    private fun baseSleep(
        nap: Boolean = false,
        source: Int = 8,
        efficiencyPct: Int? = null,
        fallAsleepSec: Int? = null,
        inBedSec: Int? = null,
        bedTime: Long? = null,
        outOfBedTime: Long? = null,
        bandHrvAvg: Int? = null,
        bandHrvMedian: Int? = null,
        bandHrvMin: Int? = null,
        bandHrvMax: Int? = null,
        bandHrvBaselineMin: Int? = null,
        bandHrvBaselineMax: Int? = null,
    ) = HealthStore.Sleep(
        start = start,
        end = end,
        tz = 3600,
        deepMin = 95,
        lightMin = 265,
        remMin = 75,
        awakeMin = 15,
        score = 84,
        avgHr = 58,
        avgSpo2 = 97,
        nap = nap,
        source = source,
        efficiencyPct = efficiencyPct,
        fallAsleepSec = fallAsleepSec,
        inBedSec = inBedSec,
        bedTime = bedTime,
        outOfBedTime = outOfBedTime,
        bandHrvAvg = bandHrvAvg,
        bandHrvMedian = bandHrvMedian,
        bandHrvMin = bandHrvMin,
        bandHrvMax = bandHrvMax,
        bandHrvBaselineMin = bandHrvBaselineMin,
        bandHrvBaselineMax = bandHrvBaselineMax,
    )

    @Test
    fun `older bands without v5 or v6 fields resolve cleanly to empty details`() {
        val d = SleepDetails.resolve(baseSleep(source = 3), asleepMin = 435)
        assertFalse(d.hasTimingOrEfficiency)
        assertFalse(d.hasDedicatedBedWindow)
        assertNull(d.efficiencyPct)
        assertNull(d.fallAsleepSec)
        assertNull(d.inBedSec)
        assertNull(d.bedTime)
        assertNull(d.outOfBedTime)
        assertNull(d.bandHrv)
    }

    @Test
    fun `full v5 and v6 sleep resolves every field and band HRV baseline position`() {
        val s = baseSleep(
            efficiencyPct = 91,
            fallAsleepSec = 720,
            inBedSec = 28_800,
            bedTime = start - 900,
            outOfBedTime = end + 900,
            bandHrvAvg = 45,
            bandHrvMedian = 44,
            bandHrvMin = 24,
            bandHrvMax = 78,
            bandHrvBaselineMin = 35,
            bandHrvBaselineMax = 55,
        )
        val d = SleepDetails.resolve(s, asleepMin = 435)
        assertTrue(d.hasTimingOrEfficiency)
        assertTrue(d.hasDedicatedBedWindow)
        assertEquals(91, d.efficiencyPct)
        assertEquals(720, d.fallAsleepSec)
        assertEquals(28_800, d.inBedSec)
        assertEquals(start - 900, d.bedTime)
        assertEquals(end + 900, d.outOfBedTime)

        val hrv = assertNotNull(d.bandHrv)
        assertEquals(45, hrv.value)
        assertEquals(24, hrv.min)
        assertEquals(78, hrv.max)
        assertEquals(35, hrv.baselineMin)
        assertEquals(55, hrv.baselineMax)
        assertEquals(NightlyHrv.Position.WITHIN, hrv.position)
        assertTrue(hrv.hasBaseline)
        assertTrue(hrv.hasRange)
    }

    @Test
    fun `partial v5 bed times derive time in bed and efficiency`() {
        // 8 hours in bed, 7 hours asleep -> 88% efficiency.
        val s = baseSleep(bedTime = start - 1200, outOfBedTime = start - 1200 + 8 * 3600)
        val d = SleepDetails.resolve(s, asleepMin = 420)
        assertEquals(8 * 3600, d.inBedSec)
        assertEquals(88, d.efficiencyPct)
        assertTrue(d.hasTimingOrEfficiency)
        assertTrue(d.hasDedicatedBedWindow)
    }

    @Test
    fun `explicit band efficiency overrides derived value and single bed time does not derive in-bed duration`() {
        val explicit = SleepDetails.resolve(baseSleep(efficiencyPct = 95, inBedSec = 8 * 3600), asleepMin = 420)
        assertEquals(95, explicit.efficiencyPct)

        val bedOnly = SleepDetails.resolve(baseSleep(bedTime = start - 600), asleepMin = 420)
        assertEquals(start - 600, bedOnly.bedTime)
        assertNull(bedOnly.outOfBedTime)
        assertNull(bedOnly.inBedSec)
        assertNull(bedOnly.efficiencyPct)
        assertTrue(bedOnly.hasDedicatedBedWindow)
    }

    @Test
    fun `implausible or backwards bed times are dropped gracefully`() {
        val farOff = SleepDetails.resolve(
            baseSleep(bedTime = 0xFFFF_FFFFL, outOfBedTime = 1_000L, fallAsleepSec = 0),
            asleepMin = 420,
        )
        assertNull(farOff.bedTime)
        assertNull(farOff.outOfBedTime)
        assertNull(farOff.inBedSec)
        assertEquals(0, farOff.fallAsleepSec)
        assertTrue(farOff.hasTimingOrEfficiency)
        assertFalse(farOff.hasDedicatedBedWindow)

        val swapped = SleepDetails.resolve(
            baseSleep(bedTime = end + 600, outOfBedTime = start - 600),
            asleepMin = 420,
        )
        assertNull(swapped.bedTime)
        assertNull(swapped.outOfBedTime)
        assertNull(swapped.inBedSec)
    }

    @Test
    fun `band HRV falls back to median, handles below and above baseline, and drops bad bounds`() {
        val below = SleepDetails.resolve(
            baseSleep(bandHrvMedian = 28, bandHrvBaselineMin = 35, bandHrvBaselineMax = 55),
            asleepMin = 420,
        ).bandHrv!!
        assertEquals(28, below.value)
        assertEquals(NightlyHrv.Position.BELOW, below.position)

        val above = SleepDetails.resolve(
            baseSleep(bandHrvAvg = 62, bandHrvBaselineMin = 35, bandHrvBaselineMax = 55),
            asleepMin = 420,
        ).bandHrv!!
        assertEquals(NightlyHrv.Position.ABOVE, above.position)

        // Exact boundaries count as within baseline.
        assertEquals(
            NightlyHrv.Position.WITHIN,
            SleepDetails.resolve(baseSleep(bandHrvAvg = 35, bandHrvBaselineMin = 35, bandHrvBaselineMax = 55), 420).bandHrv!!.position,
        )
        assertEquals(
            NightlyHrv.Position.WITHIN,
            SleepDetails.resolve(baseSleep(bandHrvAvg = 55, bandHrvBaselineMin = 35, bandHrvBaselineMax = 55), 420).bandHrv!!.position,
        )

        // Contradictory min > max and baselineMin > baselineMax are discarded while keeping valid average.
        val badBounds = SleepDetails.resolve(
            baseSleep(bandHrvAvg = 45, bandHrvMin = 80, bandHrvMax = 20, bandHrvBaselineMin = 60, bandHrvBaselineMax = 40),
            asleepMin = 420,
        ).bandHrv!!
        assertEquals(45, badBounds.value)
        assertFalse(badBounds.hasRange)
        assertFalse(badBounds.hasBaseline)
        assertNull(badBounds.position)

        // Naps never surface nightly band HRV.
        assertNull(
            SleepDetails.resolve(baseSleep(nap = true, bandHrvAvg = 45, bandHrvBaselineMin = 35, bandHrvBaselineMax = 55), 45).bandHrv,
        )
    }

    @Test
    fun `mergeDetails fills missing fields without overwriting existing ones`() {
        val night = baseSleep(source = 3, efficiencyPct = 90)
        val allDay = baseSleep(
            source = 8,
            efficiencyPct = 85,
            fallAsleepSec = 600,
            inBedSec = 28_000,
            bedTime = start - 600,
            outOfBedTime = end + 300,
            bandHrvAvg = 48,
            bandHrvBaselineMin = 38,
            bandHrvBaselineMax = 54,
        )
        val merged = SleepDetails.mergeDetails(night, allDay)
        assertEquals(90, merged.efficiencyPct)
        assertEquals(600, merged.fallAsleepSec)
        assertEquals(28_000, merged.inBedSec)
        assertEquals(start - 600, merged.bedTime)
        assertEquals(end + 300, merged.outOfBedTime)
        assertEquals(48, merged.bandHrvAvg)
        assertEquals(38, merged.bandHrvBaselineMin)
        assertEquals(54, merged.bandHrvBaselineMax)
        assertTrue(SleepDetails.hasAnyDetails(merged))
        assertFalse(SleepDetails.hasAnyDetails(baseSleep()))
    }

    @Test
    fun `baselineBarPositions keeps band and marker ordered and inside unit range`() {
        val within = assertNotNull(SleepDetails.baselineBarPositions(45, 35, 55))
        assertTrue(within.bandStart > 0f && within.bandEnd < 1f)
        assertTrue(within.marker in within.bandStart..within.bandEnd)

        val below = assertNotNull(SleepDetails.baselineBarPositions(20, 35, 55))
        assertTrue(below.marker < below.bandStart)
        assertTrue(below.marker > 0f)

        val above = assertNotNull(SleepDetails.baselineBarPositions(80, 35, 55))
        assertTrue(above.marker > above.bandEnd)
        assertTrue(above.marker < 1f)

        val point = assertNotNull(SleepDetails.baselineBarPositions(45, 45, 45))
        assertEquals(point.bandStart, point.bandEnd, 1e-6f)
        assertEquals(point.bandStart, point.marker, 1e-6f)

        assertNull(SleepDetails.baselineBarPositions(0, 35, 55))
        assertNull(SleepDetails.baselineBarPositions(45, 60, 40))
    }

    @Test
    fun `inBedMinutes rounds to whole minutes with a 1 minute floor`() {
        assertEquals(1, SleepDetails.inBedMinutes(10))
        assertEquals(1, SleepDetails.inBedMinutes(59))
        assertEquals(2, SleepDetails.inBedMinutes(90))
        assertEquals(480, SleepDetails.inBedMinutes(8 * 3600))
    }
}
