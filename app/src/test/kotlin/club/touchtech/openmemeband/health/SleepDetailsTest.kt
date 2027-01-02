package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.NightlyHrv
import club.touchtech.openmemeband.protocol.mifitness.MiFitnessExport
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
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
    fun `repeat import fills gaps once and leaves raw or unrelated sessions alone`() {
        val old = baseSleep(source = MiFitnessExport.SLEEP_SOURCE, bandHrvAvg = 45, efficiencyPct = 90)
        val incoming = old.copy(
            score = 97, deepMin = null, bandHrvAvg = 63, bandHrvMin = 23, bandHrvMax = 82,
            efficiencyPct = 95, bedTime = start - 300, outOfBedTime = end + 60, breathingRate = 14.5, breathingQuality = 92,
        )
        val merged = SleepDetails.mergeImport(old, incoming)
        assertEquals(incoming.copy(score = old.score, deepMin = old.deepMin, bandHrvAvg = 45, efficiencyPct = 90), merged)
        assertEquals(merged, SleepDetails.mergeImport(merged, incoming))
        val resolved = SleepDetails.resolve(merged, 435)
        assertEquals(45, resolved.bandHrv?.value)
        assertEquals(14.5, resolved.breathingRate)
        assertEquals(92, resolved.breathingQuality)
        assertEquals((end - start + 360).toInt(), resolved.inBedSec)
        assertEquals(old, SleepDetails.mergeImport(old, incoming.copy(start = start + 1)))
        assertEquals(baseSleep(), SleepDetails.mergeImport(baseSleep(), incoming))
        val conflict = old.copy(bandHrvMin = 55, bandHrvMax = 40, outOfBedTime = end - 1)
        assertEquals(old, SleepDetails.mergeImport(old, conflict))
    }

    @Test
    fun `older bands without v5 or v6 fields resolve cleanly to empty details`() {
        val d = SleepDetails.resolve(baseSleep(source = 3), asleepMin = 435)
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
        // Nor does a sleep under 3 hours that was stored without the nap flag.
        assertNull(SleepDetails.resolve(baseSleep(bandHrvAvg = 45), 179).bandHrv)
        assertEquals(45, SleepDetails.resolve(baseSleep(bandHrvAvg = 45), 180).bandHrv?.value)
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
    fun `hrvScale without a night range leaves room around the usual range and the value`() {
        val within = assertNotNull(SleepDetails.hrvScale(45, 35..55, null))
        val base = assertNotNull(within.baseline)
        assertTrue(base.start > 0f && base.end < 1f)
        assertTrue(assertNotNull(within.marker) in base.start..base.end)
        assertNull(within.range)

        val below = assertNotNull(SleepDetails.hrvScale(20, 35..55, null))
        assertTrue(below.marker!! > 0f && below.marker!! < below.baseline!!.start)

        val above = assertNotNull(SleepDetails.hrvScale(80, 35..55, null))
        assertTrue(above.marker!! < 1f && above.marker!! > above.baseline!!.end)

        // A usual range of a single value, matched exactly, still has a scale around it.
        val point = assertNotNull(SleepDetails.hrvScale(45, 45..45, null))
        assertEquals(0.5f, point.marker!!, 1e-6f)
        assertEquals(point.baseline!!.start, point.baseline!!.end, 1e-6f)
    }

    @Test
    fun `hrvScale with a night range runs exactly from its low to its high`() {
        val scale = assertNotNull(SleepDetails.hrvScale(48, 38..56, 28..78))
        assertEquals(HrvScale.Span(0f, 1f), scale.range)
        assertEquals(0.4f, scale.marker!!, 1e-6f)
        assertEquals(0.2f, scale.baseline!!.start, 1e-6f)
        assertEquals(0.56f, scale.baseline!!.end, 1e-6f)

        // A usual range beyond the night's own stretches the scale instead of being cut off.
        val wide = assertNotNull(SleepDetails.hrvScale(30, 40..60, 20..50))
        assertEquals(1f, wide.baseline!!.end, 1e-6f)
        assertEquals(0.75f, wide.range!!.end, 1e-6f)

        val flat = assertNotNull(SleepDetails.hrvScale(40, null, 40..40))
        assertEquals(0.5f, flat.marker!!, 1e-6f)
    }

    @Test
    fun `hrvScale needs something to compare with and ignores bad bounds`() {
        assertNull(SleepDetails.hrvScale(45, null, null))
        assertNull(SleepDetails.hrvScale(45, 60..40, 0..50))
        val noValue = assertNotNull(SleepDetails.hrvScale(null, 35..55, null))
        assertNull(noValue.marker)
        assertNotNull(noValue.baseline)
    }

    @Test
    fun `notAsleepMinutes is the rest of the time in bed, and never negative or made up`() {
        assertEquals(39, SleepDetails.notAsleepMinutes(490 * 60, 451))
        assertNull(SleepDetails.notAsleepMinutes(null, 451))
        assertNull(SleepDetails.notAsleepMinutes(451 * 60, 451))
        assertNull(SleepDetails.notAsleepMinutes(400 * 60, 451))
        assertNull(SleepDetails.notAsleepMinutes(490 * 60, 0))
    }

    @Test
    fun `stageShares splits the night by stage and needs stages to split`() {
        assertEquals(listOf(0.25f, 0.5f, 0.25f), SleepDetails.stageShares(100, 200, 100))
        assertEquals(listOf(0.5f, 0.5f, 0f), SleepDetails.stageShares(90, 90, null))
        assertNull(SleepDetails.stageShares(null, null, null))
        assertNull(SleepDetails.stageShares(0, 0, 0))
    }

    @Test
    fun `inBedMinutes rounds to whole minutes with a 1 minute floor`() {
        assertEquals(1, SleepDetails.inBedMinutes(10))
        assertEquals(1, SleepDetails.inBedMinutes(59))
        assertEquals(2, SleepDetails.inBedMinutes(90))
        assertEquals(480, SleepDetails.inBedMinutes(8 * 3600))
    }
}
