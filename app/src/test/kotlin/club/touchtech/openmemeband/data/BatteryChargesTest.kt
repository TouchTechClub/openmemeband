package club.touchtech.openmemeband.data

import java.time.ZoneId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BatteryChargesTest {
    /** A reading [minutes] after a made-up start. */
    private fun at(minutes: Int, level: Int, charging: Boolean? = false) = BatterySample(START + minutes * 60L, level, charging)

    private fun time(minutes: Int) = START + minutes * 60L

    @Test
    fun `a charge the band reports runs from the first charging reading to the first one after it`() {
        val samples = listOf(at(0, 20), at(5, 20, true), at(20, 45, true), at(35, 80, true), at(41, 90), at(56, 90))
        val charge = BatteryCharges.charges(samples).single()
        assertEquals(Charge(time(5), from = 20, to = 90, earliestEnd = time(35), latestEnd = time(41)), charge)
        assertFalse(charge.about)
        assertEquals(time(41), charge.end)
    }

    @Test
    fun `a rise while away counts as a charge at a rough time`() {
        val charge = BatteryCharges.charges(listOf(at(0, 30), at(15, 30), at(315, 85), at(330, 85))).single()
        assertEquals(30, charge.from)
        assertEquals(85, charge.to)
        assertTrue(charge.about)
        assertEquals(time(165), charge.end)
    }

    @Test
    fun `a band that never reports charging still shows one charge, not one per reading`() {
        val levels = listOf(40, 52, 64, 64, 76, 88, 87, 87)
        val charge = BatteryCharges.charges(levels.mapIndexed { i, l -> at(i * 15, l, null) }).single()
        assertEquals(40 to 88, charge.from to charge.to)
        assertEquals(time(0), charge.start)
        assertFalse(charge.about)
    }

    @Test
    fun `a wobble or a touch of the charger is not a charge`() {
        assertTrue(BatteryCharges.charges(listOf(at(0, 46), at(15, 47), at(30, 46), at(45, 48))).isEmpty())
        assertTrue(BatteryCharges.charges(listOf(at(0, 46), at(3, 46, true), at(4, 46))).isEmpty())
        assertEquals(1, BatteryCharges.charges(listOf(at(0, 100), at(3, 100, true), at(4, 100))).size)
    }

    @Test
    fun `a short top-up counts, and moving the band on the charger doesn't split a charge`() {
        val samples = listOf(at(0, 40), at(2, 40, true), at(10, 48), at(12, 48, true), at(20, 55), at(600, 52))
        val charge = BatteryCharges.charges(samples).single()
        assertEquals(40 to 55, charge.from to charge.to)
        assertEquals(time(2), charge.start)
        assertEquals(3, BatteryCharges.usedSince(charge, samples))
    }

    @Test
    fun `charging now shows the charge under way`() {
        val samples = listOf(at(0, 10), at(5, 10, true), at(20, 30, true))
        val charge = BatteryCharges.last(samples, bandSays = time(-5000), chargingNow = true, now = time(21))
        assertEquals(time(5), charge?.start)
        assertTrue(charge!!.ongoing)
        // The band said it is charging, but no reading has come in yet.
        assertNull(BatteryCharges.last(samples.take(1), null, chargingNow = true, now = time(1)))
    }

    @Test
    fun `readings that stop while charging leave the end open`() {
        val charge = BatteryCharges.last(listOf(at(0, 10), at(5, 10, true), at(20, 30, true)), null, chargingNow = false, now = time(500))
        assertFalse(charge!!.ongoing)
        assertTrue(charge.about)
        assertEquals(time(20), charge.end)
    }

    @Test
    fun `the band's own time fills in what the phone didn't see`() {
        val away = listOf(at(0, 30), at(300, 85))
        // No readings at all, or a rough charge: the band knows better.
        assertEquals(time(-900), BatteryCharges.last(emptyList(), time(-900), false, time(0))?.end)
        val exact = BatteryCharges.last(away, time(200), false, time(400))!!
        assertEquals(time(200), exact.end)
        assertFalse(exact.about)
        assertEquals(85, exact.to)
        // A charge during a gap that ended lower than it started leaves no rise behind.
        assertEquals(time(700), BatteryCharges.last(away + at(1500, 60), time(700), false, time(1600))?.end)
    }

    @Test
    fun `the band's own time never beats a charge that was seen, or readings that show none`() {
        val seen = listOf(at(0, 20), at(5, 20, true), at(20, 60), at(35, 60), at(50, 60))
        assertEquals(time(20), BatteryCharges.last(seen, time(12), false, time(60))?.end)
        assertEquals(time(20), BatteryCharges.last(seen, time(40), false, time(60))?.end)
        assertNull(BatteryCharges.last(listOf(at(0, 60), at(15, 60), at(30, 59)), time(20), false, time(31)))
        // Lost its clock, or ahead of the phone's.
        assertNull(BatteryCharges.last(emptyList(), 86_400, false, time(0)))
        assertNull(BatteryCharges.last(emptyList(), time(60), false, time(0)))
    }

    @Test
    fun `readings from the future are ignored`() {
        val samples = listOf(at(0, 60), at(15, 60), at(50_000, 20), at(50_015, 90))
        assertNull(BatteryCharges.last(samples, null, false, time(20)))
        assertEquals(listOf(time(0), time(15)), BatteryCharges.span(samples, time(0), time(20)).runs.flatten().map { it.at })
    }

    @Test
    fun `a graph breaks where the band wasn't connected and marks charging`() {
        val samples = listOf(at(0, 50), at(15, 50), at(30, 50), at(45, 49), at(400, 40), at(405, 40, true), at(420, 70, true), at(425, 75))
        val span = BatteryCharges.span(samples, time(0), time(430))
        assertEquals(2, span.runs.size)
        // The reading that repeats both neighbours is left out.
        assertEquals(listOf(time(0), time(30), time(45)), span.runs[0].map { it.at })
        assertEquals(listOf(time(405)..time(425)), span.charging)
        // Starts one reading early so the line reaches the edge.
        assertEquals(time(30), BatteryCharges.span(samples, time(40), time(430)).runs[0].first().at)
        assertTrue(BatteryCharges.span(samples, time(500), time(600)).runs.isEmpty())
    }

    @Test
    fun `readings are kept as lines and damaged ones are dropped`() {
        listOf(at(0, 50, true), at(1, 0, false), at(2, 100, null)).forEach {
            assertEquals(it, BatteryHistory.parse(BatteryHistory.line(it).trimEnd()))
        }
        listOf("", "123", "123,50", "x,50,1", "123,150,0", "123,,0").forEach { assertNull(BatteryHistory.parse(it)) }
    }

    @Test
    fun `earlier readings are found in the app's log`() {
        val log = """
            2026-05-04 10:00:00.120 I Battery: 41%
            2026-05-04 10:05:00.001 I Clock synced
            2026-05-04 10:15:00.300 I Battery: 42%, charging
            2026-05-04 10:30:00.300 I Battery: 55%, charging; band's last charge 2026-05-01T08:00:00Z
            2026-05-04 10:31:00.300 W Battery request failed: closed
        """.trimIndent()
        assertEquals(
            listOf(BatterySample(1_777_888_800, 41, null), BatterySample(1_777_889_700, 42, true), BatterySample(1_777_890_600, 55, true)),
            BatteryHistory.fromLog(log, ZoneId.of("UTC")),
        )
    }

    private companion object {
        const val START = 1_780_000_000L
    }
}
