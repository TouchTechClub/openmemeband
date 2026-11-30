package club.touchtech.openmemeband.protocol.activity

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import kotlin.math.exp
import kotlin.math.ln
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** RR intervals from the all-day sleep file and nightly RMSSD (spec-hrv-vo2-load.md §2.1, §8.3), on synthetic data. */
class NightlyHrvTest {
    private fun hex(s: String) = s.split(" ").filter { it.isNotEmpty() }.map { it.toInt(16).toByte() }.toByteArray()

    private fun ByteArrayOutputStream.le(v: Long, n: Int) = repeat(n) { write((v shr (8 * it)).toInt() and 0xFF) }

    private fun ByteArrayOutputStream.packet(type: Int, ts: Long, payload: ByteArray) {
        write(hex("FB FA FC FF 11")); le(ts, 8); write(0); write(type); write(payload.size shr 8); write(payload.size and 0xFF)
        write(payload)
    }

    /** A v4 all-day sleep file: header, one HR series of 3, then [packets]. */
    private fun allDay(packets: ByteArrayOutputStream.() -> Unit): ActivityFile {
        val body = ByteArrayOutputStream().apply {
            write(0b1111_0000)
            write(1)
            le(BED, 4); le(BED + 8 * 3600, 4); write(80)
            le(60, 2); le(3, 2); le(BED, 4); write(60); write(58); write(0)
            packets()
        }.toByteArray()
        return file("38 C5 00 6B 04 04 20 00", body)
    }

    private fun file(id: String, body: ByteArray): ActivityFile {
        val raw = hex(id) + body
        val crc = CRC32().apply { update(raw) }.value
        return ActivityFile.parse(raw + byteArrayOf(crc.toByte(), (crc shr 8).toByte(), (crc shr 16).toByte(), (crc shr 24).toByte()))
    }

    private fun units(vararg tens: Int) = ByteArray(tens.size) { tens[it].toByte() }

    // --- RR intervals from the sleep file ---

    @Test
    fun `rr packets give beats in ms with times from the nanosecond header`() {
        val file = allDay {
            packet(0x01, BED * 1_000_000_000L, units(100, 104, 98))
            packet(0x0A, BED * 1_000_000_000L, ByteArray(4))
            // 10 s of header jitter: the running clock carries on.
            packet(0x01, (BED + 13) * 1_000_000_000L, units(250, 255))
            packet(0x11, BED, hex("10 1E 20 3C"))
        }
        val rr = assertNotNull(SleepParsers.rrIntervals(file))
        assertContentEquals(intArrayOf(1000, 1040, 980, 2500, 2550), rr.intervalsMs)
        val t0 = BED * 1000
        assertContentEquals(longArrayOf(t0 + 1000, t0 + 2040, t0 + 3020, t0 + 5520, t0 + 8070), rr.timesMs)
        // The parser still finds the stages next to the RR packets.
        assertEquals(1, SleepParsers.parse(file)!!.value.size)
    }

    @Test
    fun `rr clock resyncs to the header after a long gap and drops beats it can't place`() {
        val file = allDay {
            packet(0x01, 0, units(100, 100)) // no usable time yet
            packet(0x01, BED * 1_000_000_000L, units(80))
            packet(0x01, (BED + 600) * 1_000_000_000L, units(90))
        }
        val rr = assertNotNull(SleepParsers.rrIntervals(file))
        assertContentEquals(intArrayOf(800, 900), rr.intervalsMs)
        assertContentEquals(longArrayOf(BED * 1000 + 800, (BED + 600) * 1000 + 900), rr.timesMs)
    }

    @Test
    fun `packet time unit is picked by size`() {
        assertEquals(BED * 1000, SleepParsers.epochMillis(BED * 1_000_000_000L))
        assertEquals(BED * 1000, SleepParsers.epochMillis(BED * 1_000_000L))
        assertEquals(BED * 1000, SleepParsers.epochMillis(BED * 1000L))
        assertEquals(BED * 1000, SleepParsers.epochMillis(BED))
        assertNull(SleepParsers.epochMillis(0))
    }

    @Test
    fun `rr intervals only come from all-day sleep files`() {
        val night = file("38 C5 00 6B 04 01 0C 00", ByteArray(40))
        assertEquals(SleepParsers.SUB_NIGHT, night.id.subtype)
        assertNull(SleepParsers.rrIntervals(night))
    }

    // --- RMSSD ---

    /** Contiguous beats from [startMs], each interval following on from the last. */
    private fun series(startMs: Long, intervals: List<Int>): RrIntervals {
        var t = startMs
        val times = LongArray(intervals.size) { i -> t += intervals[i]; t }
        return RrIntervals(times, intervals.toIntArray())
    }

    /** Beats alternating [a] and [b] ms for [seconds]: successive differences are all |a − b|. */
    private fun alternating(a: Int, b: Int, seconds: Int): List<Int> {
        val out = ArrayList<Int>()
        var total = 0
        while (total < seconds * 1000) {
            val v = if (out.size % 2 == 0) a else b
            out += v
            total += v
        }
        return out
    }

    @Test
    fun `steady alternation gives its difference as rmssd`() {
        val rr = series(BED * 1000, alternating(1000, 1040, 2 * 3600))
        val night = NightlyHrv.compute(rr, BED, BED + 2 * 3600, emptyList())
        assertEquals(40.0, night.rmssdMs!!, 1e-9)
        assertEquals(24, night.windows)
        assertEquals(24, night.used)
        assertEquals(night.beats, night.clean)
    }

    @Test
    fun `out-of-range and ectopic beats are dropped without touching the value`() {
        val beats = alternating(1000, 1040, 2 * 3600).toMutableList()
        // Every 50th beat: a missed beat (too long), a split one (too short), or a 30 % jump (ectopic).
        for (i in 50 until beats.size step 50) beats[i] = listOf(2400, 250, 1350)[(i / 50) % 3]
        val night = NightlyHrv.compute(series(BED * 1000, beats), BED, BED + 2 * 3600, emptyList())
        assertEquals(40.0, night.rmssdMs!!, 1e-9)
        assertTrue(night.clean < night.beats)
    }

    @Test
    fun `only asleep stages count`() {
        // First hour awake and very variable, then two hours asleep and steady.
        val beats = alternating(1000, 1150, 3600) + alternating(1000, 1040, 2 * 3600)
        val rr = series(BED * 1000, beats)
        val end = BED + 3 * 3600
        val segments = listOf(
            SleepSegment(BED, BED + 3600, SleepStage.AWAKE),
            SleepSegment(BED + 3600, BED + 7200, SleepStage.LIGHT),
            SleepSegment(BED + 7200, end, SleepStage.DEEP),
        )
        val staged = NightlyHrv.compute(rr, BED, end, segments)
        assertEquals(40.0, staged.rmssdMs!!, 1.0)
        assertEquals(24, staged.used)
        // Without stages, the awake hour joins in (a third of the windows, so the median holds).
        val whole = NightlyHrv.compute(rr, BED, end, emptyList())
        assertTrue(whole.used > staged.used)
    }

    @Test
    fun `windows with too little coverage don't count`() {
        // Two minutes of beats in every five: 40 % coverage.
        val times = ArrayList<Long>()
        val intervals = ArrayList<Int>()
        for (w in 0 until 24) {
            var t = (BED + w * 300L) * 1000
            alternating(1000, 1040, 120).forEach { t += it; times += t; intervals += it }
        }
        val night = NightlyHrv.compute(RrIntervals(times.toLongArray(), intervals.toIntArray()), BED, BED + 2 * 3600, emptyList())
        assertEquals(24, night.windows)
        assertEquals(0, night.used)
        assertNull(night.rmssdMs)
    }

    @Test
    fun `too few clean windows give no value`() {
        val rr = series(BED * 1000, alternating(1000, 1040, 50 * 60))
        val night = NightlyHrv.compute(rr, BED, BED + 8 * 3600, emptyList())
        assertEquals(10, night.used)
        assertNull(night.rmssdMs)
    }

    @Test
    fun `the night is the median of its windows`() {
        // 8 windows at 20 ms, 7 at 60 ms: the median is 20, a mean would say about 39.
        val beats = alternating(1000, 1020, 8 * 300) + alternating(1000, 1060, 7 * 300)
        val night = NightlyHrv.compute(series(BED * 1000, beats), BED, BED + 15 * 300, emptyList())
        assertEquals(15, night.used)
        assertEquals(20.0, night.rmssdMs!!, 1.0)
    }

    @Test
    fun `beats outside the session are ignored`() {
        val rr = series((BED - 3600) * 1000, alternating(1000, 1040, 3500))
        val night = NightlyHrv.compute(rr, BED, BED + 3600, emptyList())
        assertEquals(0, night.beats)
        assertEquals(0, night.windows)
        assertNull(night.rmssdMs)
    }

    // --- baseline ---

    @Test
    fun `baseline needs 14 nights and is taken on the log scale`() {
        assertNull(NightlyHrv.baseline(List(13) { 40.0 }))
        val nights = List(7) { 30.0 } + List(7) { 60.0 }
        val b = assertNotNull(NightlyHrv.baseline(nights))
        val logs = nights.map { ln(it) }
        val mean = logs.average()
        val sd = kotlin.math.sqrt(logs.sumOf { (it - mean) * (it - mean) } / (logs.size - 1))
        assertEquals(exp(mean), b.typical, 1e-9)
        assertEquals(exp(mean - sd), b.low, 1e-9)
        assertEquals(exp(mean + sd), b.high, 1e-9)
        assertEquals(14, b.nights)
        assertEquals(NightlyHrv.Position.WITHIN, NightlyHrv.position(42.0, b))
        assertEquals(NightlyHrv.Position.BELOW, NightlyHrv.position(25.0, b))
        assertEquals(NightlyHrv.Position.ABOVE, NightlyHrv.position(70.0, b))
    }

    private companion object {
        const val BED = 1_795_212_600L
    }
}
