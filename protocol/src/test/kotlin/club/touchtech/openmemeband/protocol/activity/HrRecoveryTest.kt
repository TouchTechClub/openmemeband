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

    private val lastReading = listOf(end - 2 to 160)

    /** All-day minutes after the workout: minute number to heart rate. */
    private fun minutes(vararg rates: Pair<Int, Int>, steps: Int = 0) =
        rates.map { (minute, bpm) -> HrRecovery.Minute(end + minute * 60, bpm, steps) }

    /** A minute-by-minute hour that falls fast, then slowly. */
    private val hour = (0..59).map { HrRecovery.Minute(end + it * 60, 85 + 70 / (it + 1), 0) }

    private fun points(r: HrRecovery?) = r?.points?.map { it.minutes to it.bpm }

    private fun moments(r: HrRecovery?) = r?.points?.map { it.minutes }

    @Test
    fun `a full hour gives the end and three moments`() {
        val r = HrRecovery.of(end, null, lastReading, hour)!!
        assertEquals(160, r.endHr)
        assertEquals(listOf(5, 10, 30), moments(r))
        assertEquals(5, r.main.minutes)
        assertEquals(160 - r.main.bpm, r.drop)
        assertNull(r.note)
    }

    @Test
    fun `the hour fills in for a missing moment`() {
        assertEquals(listOf(5, 10, 60), moments(HrRecovery.of(end, null, lastReading, hour.filter { it.time < end + 1500 || it.time >= end + 2700 })))
        assertEquals(listOf(30, 60), moments(HrRecovery.of(end, null, lastReading, hour.filter { it.time < end + 240 || it.time >= end + 1200 })))
    }

    @Test
    fun `sparse readings only give the moments they are close to`() {
        val r = HrRecovery.of(end, null, lastReading, minutes(9 to 110, 19 to 98, 29 to 92))!!
        assertEquals(listOf(10 to 110, 30 to 92), points(r))
        assertEquals(50, r.drop)
        assertEquals(listOf(5, 10), moments(HrRecovery.of(end, null, lastReading, hour.take(12))))
    }

    @Test
    fun `a heart rate that was higher after five minutes has no drop`() {
        // A made-up walk that went on after its end, with no readings from 13 to 50 minutes after it.
        val early = listOf(118, 117, 119, 122, 133, 126, 118, 110, 99, 97, 96, 98, 95)
        val late = listOf(98, 96, 97, 99, 95, 96, 97, 94, 96, 95)
        val walk = early.mapIndexed { i, bpm -> HrRecovery.Minute(end + i * 60, bpm, if (i < 8) 80 else 0) } +
            late.mapIndexed { i, bpm -> HrRecovery.Minute(end + (50 + i) * 60, bpm, 0) }
        val r = HrRecovery.of(end, null, listOf(end to 120), walk, restingHr = 60)!!
        assertEquals(120, r.endHr)
        assertEquals(listOf(5 to 133, 10 to 97, 60 to 95), points(r))
        assertNull(r.drop)
        assertEquals(HrRecovery.Note.KEPT_MOVING, r.note)
    }

    @Test
    fun `no samples is no result`() {
        assertNull(HrRecovery.of(end, null, emptyList(), emptyList()))
        assertNull(HrRecovery.of(end, null, lastReading, emptyList()))
        assertNull(HrRecovery.of(end, null, lastReading, listOf(HrRecovery.Minute(end + 300, null, 20))))
        // Nothing at the end, or only something from long before it.
        assertNull(HrRecovery.of(end, null, emptyList(), hour))
        assertNull(HrRecovery.of(end, null, listOf(end - 200 to 150), hour))
        // Far from every moment, or past the hour.
        assertNull(HrRecovery.of(end, null, lastReading, minutes(2 to 120, 20 to 95)))
        assertNull(HrRecovery.of(end, null, lastReading, minutes(61 to 80)))
    }

    @Test
    fun `without the workout's own readings the last minute stands in`() {
        assertEquals(150, HrRecovery.of(end, null, emptyList(), listOf(HrRecovery.Minute(end - 60, 150, 0)) + hour)?.endHr)
    }

    @Test
    fun `a heart rate that rises again and stays up is noted`() {
        fun note(vararg rates: Pair<Int, Int>) = HrRecovery.of(end, null, lastReading, minutes(*rates))!!.note
        assertEquals(HrRecovery.Note.ROSE_AGAIN, note(4 to 110, 5 to 100, 6 to 101, 7 to 125, 8 to 128, 9 to 127))
        // One high reading is not a rise.
        assertNull(note(4 to 110, 5 to 100, 6 to 135, 7 to 99, 9 to 98))
        // Nor does one after the last value shown matter.
        assertNull(note(4 to 110, 9 to 100, 14 to 100, 15 to 130, 16 to 130, 17 to 130))
    }

    @Test
    fun `a cool-down before the end is noted`() {
        val workout = listOf(end - 280 to 172, end - 120 to 140, end - 2 to 128)
        assertEquals(HrRecovery.Note.COOLED_DOWN, HrRecovery.of(end, null, workout, hour)?.note)
        assertNull(HrRecovery.of(end, null, listOf(end - 900 to 172, end - 60 to 140, end to 128), hour)?.note)
    }

    @Test
    fun `walking on is noted before anything else`() {
        val walked = hour.mapIndexed { i, m -> if (i < 3) m.copy(steps = 90) else m }
        assertEquals(HrRecovery.Note.KEPT_MOVING, HrRecovery.of(end, null, listOf(end - 200 to 190, end to 160), walked)?.note)
        assertNull(HrRecovery.of(end, null, lastReading, hour.mapIndexed { i, m -> if (i < 2) m.copy(steps = 90) else m })?.note)
    }

    @Test
    fun `the next workout ends the recovery`() {
        val r = HrRecovery.of(end, end + 420, lastReading, hour)!!
        assertEquals(listOf(5), moments(r))
        assertEquals(HrRecovery.Note.NEXT_WORKOUT, r.note)
        // Nothing is missing when it started after the last moment.
        assertNull(HrRecovery.of(end, end + 2400, lastReading, hour)?.note)
        assertNull(HrRecovery.of(end, end + 200, lastReading, hour))
    }

    @Test
    fun `an easy finish needs the resting heart rate`() {
        fun note(restingHr: Int?) = HrRecovery.of(end, null, listOf(end to 100), minutes(4 to 90, 9 to 85, 29 to 80), restingHr = restingHr)?.note
        assertEquals(HrRecovery.Note.EASY_FINISH, note(75))
        assertNull(note(70))
        assertNull(note(null))
    }

    @Test
    fun `the band's recording gives the end, and the minutes carry on after it`() {
        val rates = (0..330).map { 160 - it / 4 }
        val (recording, notes) = HrRecoveryParser.parse(file(rates.size, rates))!!
        assertEquals(emptyList(), notes)
        assertEquals(end to 160, recording.first())
        val r = HrRecovery.of(end, null, listOf(end to 155), hour, recording)!!
        assertEquals(160, r.endHr)
        assertEquals(5 to 85, points(r)?.first())
        assertEquals(listOf(5, 10, 30), moments(r))
        // A recording from another time isn't this workout's.
        assertEquals(155, HrRecovery.of(end, null, listOf(end to 155), hour, recording.map { (t, bpm) -> t - 600 to bpm })?.endHr)
    }

    @Test
    fun `lost seconds are skipped`() {
        val lost = HrRecoveryParser.parse(file(71, (0..70).map { if (it in 58..61) 0 else 150 }))!!.value
        assertEquals(67, lost.size)
        assertEquals(end + 62 to 150, lost[58])
    }

    @Test
    fun `a cut file is noted, other versions stay raw`() {
        val (readings, notes) = HrRecoveryParser.parse(file(120, List(10) { 140 }))!!
        assertEquals(10, readings.size)
        assertEquals(1, notes.size)
        assertNull(HrRecoveryParser.parse(file(0, emptyList(), version = 2)))
    }
}
