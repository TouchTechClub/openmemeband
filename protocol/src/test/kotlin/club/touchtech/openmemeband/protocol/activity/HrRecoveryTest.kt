package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HrRecoveryTest {
    private val end = 1_795_161_600L

    private fun file(count: Int, rates: List<Int>, version: Int = 1): ActivityFile {
        val id = ActivityFileId(end - 1800, 4, version, 1, 22, 3)
        val start = (0..3).map { (end shr (8 * it)).toByte() }.toByteArray()
        val body = start + byteArrayOf(30, 12, count.toByte(), (count shr 8).toByte()) + rates.map { it.toByte() }.toByteArray()
        return ActivityFile(id, id.toBytes() + byteArrayOf(0) + body + ByteArray(4))
    }

    @Test
    fun `the band's recording is one reading a second`() {
        val rates = (0..120).map { 160 - it / 2 }
        val (readings, notes) = HrRecoveryParser.parse(file(rates.size, rates))!!
        assertEquals(emptyList(), notes)
        assertEquals(end to 160, readings.first())
        val r = HrRecovery.fromRecording(readings)!!
        assertEquals(HrRecovery(160, 130, 100, exact = true), r)
        assertEquals(30, r.drop1Min)
        assertEquals(60, r.drop2Min)
    }

    @Test
    fun `lost readings are skipped and a short recording gives nothing`() {
        val rates = (0..70).map { if (it in 58..61) 0 else 150 }
        assertEquals(150, HrRecovery.fromRecording(HrRecoveryParser.parse(file(rates.size, rates))!!.value)?.after1Min)
        assertNull(HrRecovery.fromRecording(HrRecoveryParser.parse(file(30, List(30) { 150 }))!!.value))
        assertNull(HrRecovery.fromRecording(emptyList()))
    }

    @Test
    fun `a cut file is noted, other versions stay raw`() {
        val (readings, notes) = HrRecoveryParser.parse(file(120, List(10) { 140 }))!!
        assertEquals(10, readings.size)
        assertEquals(1, notes.size)
        assertNull(HrRecoveryParser.parse(file(0, emptyList(), version = 2)))
    }

    @Test
    fun `falls back to the workout's end and the minutes after it`() {
        val workout = listOf(end - 90 to 120, end - 2 to 155)
        val minutes = listOf(end - 60 to 150, end + 20 to 127, end + 80 to 112)
        assertEquals(HrRecovery(155, 127, 112, exact = false), HrRecovery.fromReadings(end, null, workout, minutes))
        // Without the workout's own samples (an import), the last all-day minute stands in.
        assertEquals(150, HrRecovery.fromReadings(end, null, emptyList(), minutes)?.endHr)
    }

    @Test
    fun `nothing measured at the right moments is no result`() {
        val workout = listOf(end - 2 to 155)
        assertNull(HrRecovery.fromReadings(end, null, workout, emptyList()))
        assertNull(HrRecovery.fromReadings(end, null, workout, listOf(end + 600 to 90)))
        assertNull(HrRecovery.fromReadings(end, null, emptyList(), listOf(end + 30 to 120)))
        // A stale reading from early in the workout isn't its end.
        assertNull(HrRecovery.fromReadings(end, null, listOf(end - 600 to 150), listOf(end + 30 to 120)))
    }

    @Test
    fun `one of the two is enough, and a rise is a negative drop`() {
        val r = HrRecovery.fromReadings(end, null, listOf(end to 100), listOf(end + 90 to 104))!!
        assertNull(r.drop1Min)
        assertEquals(-4, r.drop2Min)
    }

    @Test
    fun `the next workout ends the recovery`() {
        val minutes = listOf(end + 30 to 120, end + 90 to 140)
        assertEquals(HrRecovery(150, 120, null, exact = false), HrRecovery.fromReadings(end, end + 80, listOf(end to 150), minutes))
        assertNull(HrRecovery.fromReadings(end, end + 20, listOf(end to 150), minutes))
    }
}
