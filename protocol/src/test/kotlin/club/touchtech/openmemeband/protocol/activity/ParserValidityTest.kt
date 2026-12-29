package club.touchtech.openmemeband.protocol.activity

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Validity bits, record layouts and short files, on synthetic files built from the layouts in
 * docs/protocol/spec-activity-sleep-workouts.md.
 */
class ParserValidityTest {
    private fun hex(s: String) = s.split(" ").filter { it.isNotEmpty() }.map { it.toInt(16).toByte() }.toByteArray()

    /** A whole file: ID (ts 1795212600, tz +4), [version], [flags], mode byte, [body], CRC. */
    private fun file(version: Int, flags: Int, body: ByteArray): ActivityFile {
        val raw = hex("38 C5 00 6B 04") + byteArrayOf(version.toByte(), flags.toByte(), 0) + body
        val crc = CRC32().apply { update(raw) }.value
        return ActivityFile.parse(raw + byteArrayOf(crc.toByte(), (crc shr 8).toByte(), (crc shr 16).toByte(), (crc shr 24).toByte()))
    }

    private fun body(block: ByteArrayOutputStream.() -> Unit) = ByteArrayOutputStream().apply(block).toByteArray()

    private fun ByteArrayOutputStream.le(v: Long, n: Int) = repeat(n) { write((v shr (8 * it)).toInt() and 0xFF) }

    private fun ByteArrayOutputStream.packet(type: Int, ts: Long, payload: ByteArray) {
        write(hex("FB FA FC FF 11")); le(ts, 8); write(0); write(type); write(payload.size shr 8); write(payload.size and 0xFF)
        write(payload)
    }

    private val bed = 1795212600L
    private val wake = 1795239000L

    // --- all-day sleep v6: bed and wake-up time validity (§2.4) ---

    /** v6 with [validity], finished, bed and wake-up time, the other header fields zero, no series. */
    private fun allDayV6(validity: String, packets: ByteArrayOutputStream.() -> Unit = {}) = file(
        6, 0x20,
        body {
            write(hex(validity))
            write(1)
            le(bed, 4); le(wake, 4)
            write(ByteArray(1 + 17 + 24))
            packets()
        },
    )

    @Test
    fun `all-day sleep v6 makes no night from invalid times`() {
        val none = allDayV6("00 00 00")
        assertEquals(54, none.payload.size)
        assertEquals(emptyList(), SleepParsers.parse(none)!!.value)
        // Each time alone is not enough: both bits have to be set.
        assertEquals(emptyList(), SleepParsers.parse(allDayV6("80 00 00"))!!.value)
        assertEquals(emptyList(), SleepParsers.parse(allDayV6("40 00 00"))!!.value)
        val both = SleepParsers.parse(allDayV6("C0 00 00"))!!.value.single()
        assertEquals(bed, both.start)
        assertEquals(wake, both.end)
        assertEquals(false, both.nap)
    }

    @Test
    fun `all-day sleep stage packets count without valid times`() {
        val parsed = SleepParsers.parse(allDayV6("00 00 00") { packet(0x11, bed, hex("10 1E 20 3C")) })!!
        val s = parsed.value.single()
        assertEquals(bed, s.start)
        assertEquals(bed + 90 * 60, s.end)
        // 90 min asleep at 23:10 local is still under 3 hours, so it is treated as a nap.
        assertTrue(s.nap)
    }

    @Test
    fun `all-day sleep classifies under 3 hours as nap regardless of time of day`() {
        // 179 min asleep (light 119 + deep 60) at 23:10 local -> nap; 180 min (light 120 + deep 60) at 13:10 local -> night.
        val shortNight = SleepParsers.parse(allDayV6("00 00 00") { packet(0x11, bed, hex("10 77 20 3C")) })!!.value.single()
        assertTrue(shortNight.nap)
        val daytimeThreeHours = SleepParsers.parse(allDayV6("00 00 00") { packet(0x11, bed - 10 * 3600L, hex("10 78 20 3C")) })!!.value.single()
        assertFalse(daytimeThreeHours.nap)
        // Fallback bed-wake window under 3 hours (2h 30m) without stage packets is also a nap.
        val shortWindow = file(
            6, 0x20,
            body {
                write(hex("C0 00 00"))
                write(1)
                le(bed, 4); le(bed + 150 * 60L, 4)
                write(ByteArray(1 + 17 + 24))
            },
        )
        assertTrue(SleepParsers.parse(shortWindow)!!.value.single().nap)
    }

    @Test
    fun `the header goes to no session when none overlaps its window`() {
        // v6: bed, wake, quality (80) and efficiency (91) valid. The only sleep is a 20-minute nap in
        // the afternoon, hours before the window: it must not get the night's header fields.
        val napStart = bed - 8 * 3600L
        val f = file(
            6, 0x20,
            body {
                write(hex("F0 00 00"))
                write(1)
                le(bed, 4); le(wake, 4); write(80); write(91)
                write(ByteArray(16 + 24))
                packet(0x11, napStart, hex("10 14"))
            },
        )
        val s = SleepParsers.parse(f)!!.value.single()
        assertEquals(napStart, s.start)
        assertTrue(s.nap)
        assertNull(s.breathingQuality)
        assertNull(s.efficiencyPct)
    }

    @Test
    fun `the header goes to the overlapping session, or the longest when the window is invalid`() {
        fun twoSleeps(validity: String) = file(
            6, 0x20,
            body {
                write(hex(validity))
                write(1)
                le(bed, 4); le(wake, 4); write(80); write(91)
                write(ByteArray(16 + 24))
                packet(0x11, bed - 8 * 3600L, hex("10 14 20 14")) // 40 min, before the window
                packet(0x11, bed + 3600, hex("10 1E")) // 30 min, inside it
            },
        )
        val (early, inside) = SleepParsers.parse(twoSleeps("F0 00 00"))!!.value
        assertEquals(80, inside.breathingQuality)
        assertNull(early.breathingQuality)
        // Bed and wake-up invalid: the window is unknown, so the longest sleep gets the header.
        val (early2, inside2) = SleepParsers.parse(twoSleeps("30 00 00"))!!.value
        assertEquals(80, early2.breathingQuality)
        assertNull(inside2.breathingQuality)
    }

    // --- short files ---

    @Test
    fun `truncated sleep files give a note, not an exception`() {
        val allDay = file(6, 0x20, ByteArray(20))
        val parsed = SleepParsers.parse(allDay)!!
        assertEquals(emptyList(), parsed.value)
        assertTrue(parsed.notes.single().startsWith("all-day sleep v6: 20 bytes"))
        assertNull(SleepParsers.rrIntervals(allDay))
        assertEquals(emptyList(), SleepParsers.parse(file(5, 0x20, ByteArray(3)))!!.value)
        assertEquals(emptyList(), SleepParsers.parse(file(2, 0x0C, ByteArray(10)))!!.value)
        assertEquals(emptyList(), SleepParsers.parse(file(2, 0x08, ByteArray(1)))!!.value)
        assertEquals(emptyList(), SleepParsers.parse(file(2, 0x08, ByteArray(0)))!!.value)
    }

    // --- naps (§2.3); subtype 7 stays raw ---

    @Test
    fun `nap files parse as naps`() {
        val f = file(
            2, 0x08,
            body {
                write(0x80); le(45, 2)
                le(bed, 4); write(3); le(bed + 1800, 4); write(2); le(bed + 2700, 4); write(5)
            },
        )
        assertEquals(ActivityKind.SLEEP_NAP, f.id.kind)
        val s = SleepParsers.parse(f)!!.value.single()
        assertTrue(s.nap)
        assertEquals(SleepParsers.SUB_NAP, s.source)
        assertEquals(listOf(SleepStage.LIGHT, SleepStage.DEEP), s.segments.map { it.stage })
    }

    @Test
    fun `naps and nights without length give no session`() {
        // Two stage records at the same time: a nap that starts and ends at once.
        val nap = file(2, 0x08, body { write(0x80); le(20, 2); le(bed, 4); write(3); le(bed, 4); write(5) })
        val napParsed = SleepParsers.parse(nap)!!
        assertEquals(emptyList(), napParsed.value)
        assertTrue(napParsed.notes.single().startsWith("nap without length"))
        // Night v2 with bed and wake-up time marked invalid, and both stage records at one time.
        val night = file(2, 0x0C, body { write(ByteArray(2 + 26)); le(bed, 4); write(3); le(bed, 4); write(5) })
        val nightParsed = SleepParsers.parse(night)!!
        assertEquals(emptyList(), nightParsed.value)
        assertEquals(listOf("night sleep ends at or before its start"), nightParsed.notes)
    }

    @Test
    fun `subtype 7 is not read as sleep`() {
        // Laid out like all-day sleep v4, but subtype 7's layout is not known: it stays raw.
        val f = file(
            4, 0x1C,
            body {
                write(0b1100_0000); write(1); le(bed, 4); le(wake, 4); write(0)
                packet(0x11, bed, hex("10 1E 20 3C"))
            },
        )
        assertEquals(ActivityKind.OTHER, f.id.kind)
        assertNull(SleepParsers.parse(f))
        assertNull(SleepParsers.rrIntervals(f))
    }

    // --- workout details with one validity bit per field (§4.2) ---

    @Test
    fun `hiit v2 details read both bytes of every record`() {
        fun hiit(validity: Int) = file(
            2, 0xC0,
            body {
                write(validity)
                le(3, 4); le(bed, 4); write(0x7F)
                write(hex("78 01 79 01 7A 01"))
                le(2, 4); le(bed + 10, 4); write(0x7F)
                write(hex("7B 02 7C 02"))
            },
        )
        val d = WorkoutParsers.details(hiit(0xC0))!!
        assertEquals(emptyList(), d.notes)
        assertEquals(listOf(listOf(120, 121, 122), listOf(123, 124)), d.value.segments.map { seg -> seg.map { it.heartRate } })
        assertEquals(listOf(bed, bed + 1, bed + 2), d.value.segments[0].map { it.time })
        assertEquals(bed + 10, d.value.segments[1][0].time)
        // HR marked invalid: the bytes are still there, the values are not used.
        val invalid = WorkoutParsers.details(hiit(0x40))!!
        assertEquals(emptyList(), invalid.notes)
        assertEquals(listOf(listOf(null, null, null), listOf(null, null)), invalid.value.segments.map { seg -> seg.map { it.heartRate } })
    }

    @Test
    fun `hiit v1 details read the interval header and rest records`() {
        val f = file(
            1, 0xC0,
            body {
                write(0xC0)
                // A group of 5 records: 3 training records, then 2 rest records with no header of their own.
                le(3, 4); le(bed, 4); write(1); le(5, 4)
                write(hex("78 01 79 01 7A 01"))
                write(hex("64 00 65 00"))
                // A group split over two segments: 2 + 2 records, then 6 - 4 = 2 rest records.
                le(2, 4); le(bed + 100, 4); write(0); le(0, 4)
                write(hex("7B 02 7C 02"))
                le(2, 4); le(bed + 110, 4); write(1); le(6, 4)
                write(hex("7D 02 7E 02"))
                write(hex("66 00 67 00"))
            },
        )
        val d = WorkoutParsers.details(f)!!
        assertEquals(emptyList(), d.notes)
        assertEquals(
            listOf(listOf(120, 121, 122), listOf(100, 101), listOf(123, 124), listOf(125, 126), listOf(102, 103)),
            d.value.segments.map { seg -> seg.map { it.heartRate } },
        )
        assertEquals(listOf(bed + 3, bed + 4), d.value.segments[1].map { it.time })
        assertEquals(listOf(bed + 112, bed + 113), d.value.segments[4].map { it.time })
    }

    @Test
    fun `rowing v1 details read the interval header, v2 the state byte`() {
        // Groups HR, calories, stroke byte; all present and valid.
        val v1 = file(
            1, 0xB4,
            body {
                write(hex("CC C0"))
                le(2, 4); le(bed, 4); write(1); le(3, 4)
                write(hex("78 05 10 79 05 11"))
                write(hex("6E 01 00"))
            },
        )
        val d1 = WorkoutParsers.details(v1)!!
        assertEquals(emptyList(), d1.notes)
        assertEquals(listOf(listOf(120, 121), listOf(110)), d1.value.segments.map { seg -> seg.map { it.heartRate } })
        assertEquals(bed + 2, d1.value.segments[1].single().time)
        val v2 = file(2, 0xB4, body { write(hex("CC C0")); le(2, 4); le(bed, 4); write(0x7F); write(hex("78 05 10 79 05 11")) })
        val d2 = WorkoutParsers.details(v2)!!
        assertEquals(emptyList(), d2.notes)
        assertEquals(listOf(120, 121), d2.value.segments.single().map { it.heartRate })
    }

    @Test
    fun `details records without bytes give no samples`() {
        // Rowing v1 with every group absent: each header declares records that hold nothing.
        val three = file(1, 0xB4, body { write(hex("00 00")); le(3, 4); le(bed, 4); write(0); le(0, 4) })
        val d = WorkoutParsers.details(three)!!
        assertEquals(emptyList(), d.value.segments.flatten())
        assertEquals(listOf("workout details 13 v1: records without any measurement"), d.notes)
        // Fifty headers at the per-segment cap, each with as many rest records: 652 bytes, no samples.
        val fifty = file(
            1, 0xB4,
            body {
                write(hex("00 00"))
                repeat(50) { le(86_400, 4); le(bed, 4); write(1); le(172_800, 4) }
            },
        )
        assertEquals(652, fifty.payload.size)
        assertEquals(emptyList(), WorkoutParsers.details(fifty)!!.value.segments.flatten())
        // Rest records only, with no active ones.
        val restOnly = file(1, 0xB4, body { write(hex("00 00")); le(0, 4); le(bed, 4); write(1); le(86_400, 4) })
        assertEquals(emptyList(), WorkoutParsers.details(restOnly)!!.value.segments.flatten())
    }

    @Test
    fun `details counts must fit in the bytes left`() {
        // Rowing v1, three one-byte groups: 86,400 active records declared, two there.
        val active = file(1, 0xB4, body { write(hex("CC C0")); le(86_400, 4); le(bed, 4); write(0); le(0, 4); write(hex("78 05 10 79 05 11")) })
        val a = WorkoutParsers.details(active)!!
        assertEquals(emptyList(), a.value.segments.flatten())
        assertEquals(listOf("workout details 13 v1: file ends mid-record"), a.notes)
        // One active record that fits, but the group says 86,399 rest records follow it.
        val rest = file(1, 0xB4, body { write(hex("CC C0")); le(1, 4); le(bed, 4); write(1); le(86_400, 4); write(hex("78 05 10")) })
        val b = WorkoutParsers.details(rest)!!
        assertEquals(emptyList(), b.value.segments.flatten())
        assertEquals(listOf("workout details 13 v1: file ends mid-record"), b.notes)
    }

    @Test
    fun `details stop at the output budget`() {
        // HIIT v2, two bytes per record: three full-day segments, but a file gives at most two days.
        val f = file(
            2, 0xC0,
            body {
                write(0xC0)
                repeat(3) { day ->
                    le(86_400, 4); le(bed + day * 86_400L, 4); write(0x7F)
                    write(ByteArray(86_400 * 2) { if (it % 2 == 0) 0x78 else 0x01 })
                }
            },
        )
        val d = WorkoutParsers.details(f)!!
        assertEquals(listOf(86_400, 86_400), d.value.segments.map { it.size })
        assertEquals(listOf("workout details 16 v2: more than 172800 records"), d.notes)
    }

    @Test
    fun `four-bit details use distance and altitude only when their valid bits are set`() {
        // Outdoor cycling v1: groups calories, HR, altitude change, distance (m); segment: start
        // altitude, count, start, state. Record 1: up 0.5 m, 5 m; record 2: down 0.3 m, 6 m.
        fun v1(validity: String) = file(
            1, 0xDC,
            body {
                write(hex(validity))
                le(100f.toRawBits().toLong(), 4); le(2, 4); le(bed, 4); write(0x7F)
                write(hex("01 78 45 05 01 79 03 06"))
            },
        )
        val valid = WorkoutParsers.details(v1("CC BC"))!!.value.segments.single()
        assertEquals(listOf(100.5, 100.2), valid.map { it.altitudeM!! }.map { Math.round(it * 10) / 10.0 })
        assertEquals(listOf(5.0, 11.0), valid.map { it.distanceM })
        // Present but invalid: the bytes are skipped, HR still lines up, nothing is accumulated.
        val invalid = WorkoutParsers.details(v1("CC 88"))!!.value.segments.single()
        assertEquals(listOf(120, 121), invalid.map { it.heartRate })
        assertEquals(listOf(null, null), invalid.map { it.altitudeM })
        assertEquals(listOf(null, null), invalid.map { it.distanceM })
        // Altitude needs both direction (bit 1) and change (bit 0); the whole-km bit (bit 2) is not
        // enough. Without them the segment's start altitude doesn't make a flat profile.
        for (nibble in listOf("C", "9", "A")) {
            assertEquals(listOf(null, null), WorkoutParsers.details(v1("CC ${nibble}C"))!!.value.segments.single().map { it.altitudeM })
        }
    }

    @Test
    fun `free training v1 and v2 details use one bit per field`() {
        // v1 has no state byte; v2 adds it.
        val v1 = file(1, 0xA0, body { write(0xC0); le(3, 4); le(bed, 4); write(hex("78 01 79 01 7A 01")) })
        val v2 = file(2, 0xA0, body { write(0xC0); le(3, 4); le(bed, 4); write(0x7F); write(hex("78 01 79 01 7A 01")) })
        for (f in listOf(v1, v2)) {
            val d = WorkoutParsers.details(f)!!
            assertEquals(emptyList(), d.notes)
            assertEquals(listOf(120, 121, 122), d.value.segments.single().map { it.heartRate })
        }
    }

    @Test
    fun `indoor cycling v1 details have HR first`() {
        val f = file(1, 0x9C, body { write(0xC0); le(3, 4); le(bed, 4); write(hex("78 01 79 01 7A 01")) })
        val d = WorkoutParsers.details(f)!!
        assertEquals(emptyList(), d.notes)
        assertEquals(listOf(120, 121, 122), d.value.segments.single().map { it.heartRate })
    }

    @Test
    fun `four-bit details use HR only when its valid bit is set`() {
        // Free training v4: groups HR, calories, SpO2, stress; segment: count, start, state, duration.
        fun v4(validity: String) = file(
            4, 0xA0,
            body {
                write(hex(validity))
                le(3, 4); le(bed, 4); write(0x7F); le(3, 4)
                write(hex("78 79 7A"))
            },
        )
        assertEquals(listOf(null, null, null), WorkoutParsers.details(v4("80 00"))!!.value.segments.single().map { it.heartRate })
        assertEquals(listOf(120, 121, 122), WorkoutParsers.details(v4("C0 00"))!!.value.segments.single().map { it.heartRate })
    }

    // --- GPS blocks (§5) ---

    @Test
    fun `skiing v3 gps reads its blocks`() {
        fun ByteArrayOutputStream.point(ts: Long, lon: Float, lat: Float) {
            le(ts, 4); le(lon.toRawBits().toLong(), 4); le(lat.toRawBits().toLong(), 4); le(4f.toRawBits().toLong(), 4)
            le((30 shl 4).toLong(), 2); le(35f.toRawBits().toLong(), 4); le(1f.toRawBits().toLong(), 4)
        }
        val f = file(
            3, 0xD6,
            body {
                write(0xFF)
                write(1); le(1, 4); point(bed, 13.405f, 52.52f) // a run
                write(2); le(2, 4); point(bed + 60, 13.41f, 52.53f); point(bed + 61, 0f, 0f) // a lift; the second point has no fix
            },
        )
        assertEquals(ActivityKind.WORKOUT_GPS, f.id.kind)
        assertEquals(21, f.id.subtype)
        val parsed = WorkoutParsers.gps(f)!!
        assertEquals(emptyList(), parsed.notes)
        assertEquals(listOf(bed, bed + 60), parsed.value.map { it.time })
        assertEquals(52.52, parsed.value[0].lat, 1e-4)
        assertEquals(13.405, parsed.value[0].lon, 1e-4)
        assertEquals(35f, parsed.value[0].altitudeM!!, 0.01f)
        // A block that claims more points than the file holds is noted, not misread.
        val cut = file(3, 0xD6, body { write(0xFF); write(1); le(5, 4); point(bed, 13.405f, 52.52f) })
        assertTrue(WorkoutParsers.gps(cut)!!.notes.single().contains("runs past the end"))
    }
}
