package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HrRecoveryTest {
    private val end = 1_795_161_600L

    private fun file(count: Int, rates: List<Int>, version: Int = 1): ActivityFile {
        val id = ActivityFileId(end - 1800, 4, version, 1, 22, 3)
        val start = (0..3).map { (end shr (8 * it)).toByte() }.toByteArray()
        val body = start + byteArrayOf(30, 12, count.toByte(), (count shr 8).toByte()) + rates.map { it.toByte() }.toByteArray()
        return ActivityFile(id, id.toBytes() + byteArrayOf(0) + body + ByteArray(4))
    }

    private val lastReading = listOf(end - 2 to 160)

    /** All-day minutes after the workout: minute number to heart rate. */
    private fun minutes(vararg rates: Pair<Int, Int>, steps: Int = 0) =
        rates.map { (minute, bpm) -> HrRecovery.Minute(end + minute * 60, bpm, steps) }

    /** A minute-by-minute hour that falls fast, then slowly. */
    private val hour = (0..59).map { HrRecovery.Minute(end + it * 60, 85 + 70 / (it + 1), 0) }

    private fun points(r: HrRecovery?) = r?.points?.map { it.minutes to it.bpm }

    @Test
    fun `a full hour of minutes gives every point`() {
        val r = HrRecovery.of(end, null, lastReading, hour)!!
        assertEquals(160, r.endHr)
        assertEquals(listOf(3, 5, 10, 30, 60), r.points.map { it.minutes })
        assertEquals(5, r.main?.minutes)
        assertEquals(61, r.readings.size)
        assertEquals(59 * 60 + 30, r.lastAfterS)
        assertFalse(r.hasGaps)
        assertNull(r.droppedBefore)
        assertNull(r.roseAgainAfterS)
        assertNull(r.nextWorkoutAfterS)
        assertFalse(r.keptMoving)
        // Minute readings can't tell what happened one minute in.
        assertNull(r.drop1Min)
    }

    @Test
    fun `sparse readings only give the moments they are close to`() {
        val r = HrRecovery.of(end, null, lastReading, minutes(9 to 110, 19 to 98, 29 to 92))!!
        assertEquals(listOf(10 to 110, 30 to 92), points(r))
        assertEquals(10, r.main?.minutes)
        assertEquals(50, r.drop(r.main!!))
        assertTrue(r.hasGaps)
        // One reading far from every moment is still a reading, without a point.
        val single = HrRecovery.of(end, null, lastReading, minutes(20 to 95))!!
        assertEquals(emptyList(), single.points)
        assertNull(single.main)
        assertEquals(2, single.readings.size)
    }

    @Test
    fun `a gap is left open`() {
        val r = HrRecovery.of(end, null, lastReading, hour.filter { it.time < end + 240 || it.time >= end + 1200 })!!
        assertEquals(listOf(3, 30, 60), r.points.map { it.minutes })
        assertTrue(r.hasGaps)
    }

    @Test
    fun `readings that end early give nothing after that`() {
        val r = HrRecovery.of(end, null, lastReading, hour.take(12))!!
        assertEquals(listOf(3, 5, 10), r.points.map { it.minutes })
        assertEquals(11 * 60 + 30, r.lastAfterS)
        assertFalse(r.hasGaps)
    }

    @Test
    fun `a heart rate that rises again and stays up is noted`() {
        val r = HrRecovery.of(end, null, lastReading, minutes(0 to 130, 1 to 110, 2 to 100, 3 to 101, 4 to 125, 5 to 128, 6 to 127))!!
        assertEquals(4 * 60 + 30, r.roseAgainAfterS)
        // One high reading is not a rise.
        assertNull(HrRecovery.of(end, null, lastReading, minutes(0 to 130, 1 to 100, 2 to 135, 3 to 99))!!.roseAgainAfterS)
        // Higher than at the end of the workout: a negative drop.
        val higher = HrRecovery.of(end, null, listOf(end to 100), minutes(4 to 104))!!
        assertEquals(-4, higher.drop(higher.main!!))
    }

    @Test
    fun `no samples is no result`() {
        assertNull(HrRecovery.of(end, null, emptyList(), emptyList()))
        assertNull(HrRecovery.of(end, null, lastReading, emptyList()))
        assertNull(HrRecovery.of(end, null, lastReading, listOf(HrRecovery.Minute(end, null, 20))))
        // Nothing at the end, or only something from long before it.
        assertNull(HrRecovery.of(end, null, emptyList(), hour))
        assertNull(HrRecovery.of(end, null, listOf(end - 200 to 150), hour))
        // Past the hour.
        assertNull(HrRecovery.of(end, null, lastReading, minutes(61 to 80)))
    }

    @Test
    fun `without the workout's own readings the last minute stands in`() {
        assertEquals(150, HrRecovery.of(end, null, emptyList(), listOf(HrRecovery.Minute(end - 60, 150, 0)) + hour)?.endHr)
    }

    @Test
    fun `a cool-down before the end is noted`() {
        val workout = listOf(end - 280 to 172, end - 120 to 140, end - 2 to 128)
        assertEquals(44, HrRecovery.of(end, null, workout, hour)?.droppedBefore)
        assertNull(HrRecovery.of(end, null, listOf(end - 900 to 172, end - 60 to 140, end to 128), hour)?.droppedBefore)
    }

    @Test
    fun `walking on is noted`() {
        assertTrue(HrRecovery.of(end, null, lastReading, minutes(0 to 140, 1 to 130, 2 to 125, steps = 90))!!.keptMoving)
        assertFalse(HrRecovery.of(end, null, lastReading, minutes(0 to 140, 1 to 130, steps = 90))!!.keptMoving)
    }

    @Test
    fun `the next workout ends the recovery`() {
        val r = HrRecovery.of(end, end + 420, lastReading, hour)!!
        assertEquals(listOf(3, 5), r.points.map { it.minutes })
        assertEquals(420, r.nextWorkoutAfterS)
        assertNull(HrRecovery.of(end, end + 20, lastReading, hour))
    }

    @Test
    fun `the band's recording gives the first minute, and the minutes carry on after it`() {
        val rates = (0..180).map { 160 - it / 4 }
        val (recording, notes) = HrRecoveryParser.parse(file(rates.size, rates))!!
        assertEquals(emptyList(), notes)
        assertEquals(end to 160, recording.first())
        val r = HrRecovery.of(end, null, listOf(end to 155), hour, recording)!!
        assertEquals(160, r.endHr)
        assertEquals(15, r.drop1Min)
        assertEquals(3 to 115, points(r)?.first())
        assertEquals(listOf(3, 5, 10, 30, 60), r.points.map { it.minutes })
        assertEquals(r.readings.sortedBy { it.first }, r.readings)
    }

    @Test
    fun `lost seconds are skipped, and a short recording has no first minute`() {
        val lost = HrRecoveryParser.parse(file(71, (0..70).map { if (it in 58..61) 0 else 150 }))!!.value
        assertEquals(0, HrRecovery.of(end, null, emptyList(), emptyList(), lost)?.drop1Min)
        val short = HrRecoveryParser.parse(file(30, List(30) { 150 }))!!.value
        assertNull(HrRecovery.of(end, null, emptyList(), hour, short)?.drop1Min)
        // A recording from another time isn't this workout's.
        assertNull(HrRecovery.of(end + 600, null, emptyList(), emptyList(), lost))
    }

    @Test
    fun `a cut file is noted, other versions stay raw`() {
        val (readings, notes) = HrRecoveryParser.parse(file(120, List(10) { 140 }))!!
        assertEquals(10, readings.size)
        assertEquals(1, notes.size)
        assertNull(HrRecoveryParser.parse(file(0, emptyList(), version = 2)))
    }
}
