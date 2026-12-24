package club.touchtech.openmemeband.protocol.activity

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The newest workout file versions, on synthetic files built from docs/protocol/spec-activity-sleep-workouts.md §3–5. */
class NewerWorkoutFilesTest {
    private val start = 1795246200L

    private fun file(version: Int, subtype: Int, detail: Int, body: ByteArray): ActivityFile {
        val flags = 0x80 or (subtype shl 2) or detail
        val raw = ByteArrayOutputStream().apply { le(start, 4); write(4); write(version); write(flags); write(0); write(body) }.toByteArray()
        val crc = CRC32().apply { update(raw) }.value
        return ActivityFile.parse(raw + ByteArray(4) { (crc shr (8 * it)).toByte() })
    }

    private fun body(block: ByteArrayOutputStream.() -> Unit) = ByteArrayOutputStream().apply(block).toByteArray()

    private fun ByteArrayOutputStream.le(v: Long, n: Int) = repeat(n) { write((v shr (8 * it)).toInt() and 0xFF) }

    private fun ByteArrayOutputStream.f(v: Float) = le(v.toRawBits().toLong(), 4)

    private fun ByteArrayOutputStream.hex(s: String) = s.split(" ").forEach { write(it.toInt(16)) }

    // --- summaries ---

    /** Every field valid; [values] by position in the file, the rest zero. [sizes] are the field sizes in order. */
    private fun summary(version: Int, subtype: Int, validity: Int, sizes: List<Int>, values: Map<Int, Number>) = file(
        version, subtype, 1,
        body {
            write(ByteArray(validity) { 0xFF.toByte() })
            sizes.forEachIndexed { i, size ->
                when (val v = values[i]) {
                    is Float -> f(v)
                    else -> le(v?.toLong() ?: 0L, size)
                }
            }
        },
    )

    @Test
    fun `outdoor cycling summary v9 has power and drops the running fields`() {
        val sizes = listOf(2, 4, 4, 4, 4, 4, 2, 2, 4, 4, 4, 4, 1, 1, 1, 4, 4, 4, 4, 4, 4, 1, 4, 1, 4, 1, 1, 1, 1, 2, 1) +
            List(5) { 4 } + List(5) { 1 } + listOf(4, 2, 4, 4, 1) + listOf(2, 1, 1, 1, 2, 2, 1, 2, 1) +
            listOf(2, 2, 2, 1, 2, 2, 2) + List(7) { 4 }
        assertEquals(69, sizes.size)
        val f = summary(
            9, 23, 9, sizes,
            mapOf(
                0 to 6, 1 to start, 2 to start + 3600, 3 to 3600, 5 to 20_000, 12 to 140, 15 to 210.5f, 16 to 200f,
                // load, level, status, Vitality, average and top cadence
                46 to 96, 49 to 7, 50 to 82, 51 to 110,
                // power source, average, top, threshold power
                58 to 1, 59 to 185, 60 to 640, 61 to 250,
            ),
        )
        val (w, notes) = assertNotNull(WorkoutParsers.summary(f))
        assertEquals(emptyList(), notes)
        assertEquals(6, w.sport)
        assertEquals(20_000, w.distanceM)
        assertEquals(210.5f, w.ascentM)
        assertEquals(96, w.trainingLoad)
        assertEquals(7, w.vitalityGain)
        assertEquals(82, w.avgCadence)
        assertEquals(185, w.avgPowerW)
        assertEquals(640, w.maxPowerW)
        assertNull(w.floors)
    }

    @Test
    fun `treadmill summary v14 has floors and climb`() {
        val sizes = listOf(4, 4, 4, 4, 2, 4, 4, 4, 4, 2, 2, 2, 1, 1, 1, 4, 1, 1, 1, 1, 2) + List(5) { 4 } + List(5) { 1 } + List(5) { 4 } +
            listOf(2, 4, 4, 1, 4, 1, 2, 1, 1, 4, 2, 4, 4, 4, 2, 2, 4, 2, 1, 4, 1, 1, 2, 2, 2, 2, 1) +
            listOf(4, 4, 4, 1) + List(5) { 1 } + List(4) { 2 } + listOf(1, 1) + List(7) { 2 } + listOf(1, 2, 2, 2, 8, 4) +
            listOf(2, 4, 4, 4, 4)
        assertEquals(96, sizes.size)
        val f = summary(
            14, 3, 13, sizes,
            // Exact sport, then the corrected distance right after the floor goal that v14 puts in the middle.
            mapOf(0 to start, 1 to start + 600, 42 to 301, 51 to 50, 52 to 1234, 53 to 40, 91 to 41, 92 to 123.4f, 93 to 100f),
        )
        val (w, notes) = assertNotNull(WorkoutParsers.summary(f))
        assertEquals(emptyList(), notes)
        assertEquals(301, w.sport)
        assertEquals(1234, w.distanceM)
        assertEquals(40, w.trainingLoad)
        assertEquals(41, w.floors)
        assertEquals(123.4f, w.ascentM)
        assertEquals(100f, w.descentM)
    }

    @Test
    fun `every summary version has as many validity bytes as its fields need`() {
        // Blank files: the parser throws when the field count and the validity size disagree.
        for ((subtype, newest) in mapOf(3 to 14, 8 to 14, 9 to 8, 10 to 8, 22 to 9, 23 to 9, 7 to 10, 11 to 7, 13 to 8)) {
            assertTrue(WorkoutParsers.supportsSummary(subtype, newest))
            for (v in 1..newest) assertNotNull(WorkoutParsers.summary(file(v, subtype, 1, ByteArray(400))), "summary $subtype v$v")
        }
    }

    // --- details ---

    @Test
    fun `outdoor cycling details v7 have real heights, wide distance and power`() {
        fun f(validity: String) = file(
            7, 23, 0,
            body {
                hex(validity)
                f(35f); le(2, 4); le(start, 4); write(0x21 or 0x80); le(21, 4); le(2, 4); le(250, 2)
                // calories, HR, height 123.4 m, kilometre mark + 10 m, 25.2 km/h, 85 rpm, 210 W
                write(0x10); write(140); le(1234, 4); le(0x8000L or 10, 2); le(252, 2); write(85); le(210, 2)
                write(0x10); write(141); le(-12, 4); le(11, 2); le(270, 2); write(86); le(220, 2)
            },
        )
        val d = WorkoutParsers.details(f("CC CE CC C0"))!!
        assertEquals(emptyList(), d.notes)
        val s = d.value.segments.single()
        assertEquals(listOf(140, 141), s.map { it.heartRate })
        assertEquals(listOf(123.4, -1.2), s.map { it.altitudeM })
        assertEquals(listOf(10.0, 21.0), s.map { it.distanceM })
        assertEquals(7.0, s[0].speed!!, 1e-6)
        assertEquals(listOf(85, 86), s.map { it.cadence })
        assertEquals(listOf(210, 220), s.map { it.powerW })
        assertEquals(WorkoutSegment(start, start + 2, type = 33, endsLap = true, distanceM = 21), d.value.headers.single())
        // Height, distance and power there but not valid: skipped, the rest still lines up.
        val invalid = WorkoutParsers.details(f("CC 8C CC 80"))!!.value.segments.single()
        assertEquals(listOf(141, null, null, null, 86), invalid[1].let { listOf(it.heartRate, it.altitudeM, it.distanceM, it.powerW, it.cadence) })
    }

    @Test
    fun `the height value for unknown is left out`() {
        // Outdoor on foot v9 with only heart rate and height; 655350 is the band's "no value".
        val f = file(
            9, 22, 0,
            body {
                hex("0C C0 00 00 00 00 00")
                f(0f); le(2, 4); le(start, 4); write(0x7F); le(0, 4); le(2, 4); le(0, 4); le(0, 2)
                write(120); le(655_350, 4)
                write(121); le(505, 4)
            },
        )
        val d = WorkoutParsers.details(f)!!
        assertEquals(emptyList(), d.notes)
        assertEquals(listOf(null, 50.5), d.value.segments.single().map { it.altitudeM })
        assertEquals(WorkoutSegment(start, start + 2, type = 127, endsLap = false), d.value.headers.single())
    }

    @Test
    fun `treadmill details v10 have floors per segment and heights at the end`() {
        val f = file(
            10, 3, 0,
            body {
                // HR and height only: the first and the last of twelve groups in use.
                hex("0C 00 00 00 00 0C")
                le(1, 4); le(start, 4); write(0xA0); le(300, 4); le(1, 4); le(400, 2); le(5, 2); le(152, 4)
                write(130); le(152, 4)
            },
        )
        val d = WorkoutParsers.details(f)!!
        assertEquals(emptyList(), d.notes)
        assertEquals(15.2, d.value.segments.single().single().altitudeM)
        assertEquals(WorkoutSegment(start, start + 1, type = 32, endsLap = true, distanceM = 300, floors = 5), d.value.headers.single())
    }

    @Test
    fun `free training details v5 and v6 have longer segment headers`() {
        fun f(version: Int, extra: Int) = file(
            version, 8, 0,
            body {
                hex("C0 00")
                repeat(2) { i ->
                    le(1, 4); le(start + i * 60, 4); write(0x81 + i); le(1, 4); write(ByteArray(extra) { 0x55 })
                    write(120 + i)
                }
            },
        )
        for ((version, extra) in mapOf(5 to 6, 6 to 15)) {
            val d = WorkoutParsers.details(f(version, extra))!!
            assertEquals(emptyList(), d.notes, "v$version")
            assertEquals(listOf(120, 121), d.value.segments.flatten().map { it.heartRate }, "v$version")
            assertEquals(listOf<Int?>(1, 2), d.value.headers.map { it.type }, "v$version")
        }
    }

    @Test
    fun `elliptical and yoga details give heart rate`() {
        val elliptical = file(3, 11, 0, body { hex("CC C0"); le(2, 4); le(start, 4); write(0x7F); hex("11 78 5A 11 79 5B") })
        val e = WorkoutParsers.details(elliptical)!!
        assertEquals(emptyList(), e.notes)
        assertEquals(listOf(120 to 90, 121 to 91), e.value.segments.single().map { it.heartRate to it.cadence })
        val yoga = file(1, 12, 0, body { hex("C0"); le(2, 4); le(start, 4); hex("46 01 47 01") })
        val y = WorkoutParsers.details(yoga)!!
        assertEquals(emptyList(), y.notes)
        assertEquals(listOf(70, 71), y.value.segments.single().map { it.heartRate })
        assertNull(y.value.headers.single().endsLap)
    }

    @Test
    fun `indoor cycling details have distance, speed and power`() {
        val f = file(
            6, 7, 0,
            body {
                hex("CC CC CC C0")
                le(1, 4); le(start, 4); write(0x7F); le(7, 4)
                write(0x11); write(130); write(70); write(8); le(150, 2); le(252, 2); write(80)
            },
        )
        val d = WorkoutParsers.details(f)!!
        assertEquals(emptyList(), d.notes)
        val s = d.value.segments.single().single()
        assertEquals(7.0, s.distanceM!!, 1e-6)
        assertEquals(7.0, s.speed!!, 1e-6)
        assertEquals(150, s.powerW)
        assertEquals(80, s.cadence)
    }

    // --- GPS ---

    private fun ByteArrayOutputStream.point(ts: Long, lon: Float, lat: Float) {
        le(ts, 4); f(lon); f(lat); f(4f); le((30 shl 4).toLong(), 2); f(35f); f(1f)
    }

    @Test
    fun `gps v4 and v5 have a count, and a data block that is skipped`() {
        val v4 = file(
            4, 23, 2,
            body { write(0xFF); le(2, 4); point(start, 13.405f, 52.52f); point(start + 1, 0f, 0f); write(1); le(3, 4); hex("AA BB CC") },
        )
        val a = WorkoutParsers.gps(v4)!!
        assertEquals(emptyList(), a.notes)
        assertEquals(listOf(start), a.value.map { it.time })
        assertEquals(35f, a.value.single().altitudeM)
        val v5 = file(
            5, 22, 2,
            body { hex("FF 80"); le(2, 4); point(start, 13.405f, 52.52f); write(3); point(start + 1, 13.406f, 52.521f); write(3); write(0) },
        )
        val b = WorkoutParsers.gps(v5)!!
        assertEquals(emptyList(), b.notes)
        assertEquals(listOf(start, start + 1), b.value.map { it.time })
        assertEquals(52.521, b.value[1].lat, 1e-4)
    }

    @Test
    fun `gps v4 without points or cut short`() {
        for (empty in listOf(body { write(0xFF) }, body { write(0xFF); le(0, 4); write(0) })) {
            val p = WorkoutParsers.gps(file(4, 22, 2, empty))!!
            assertEquals(emptyList(), p.value)
            assertEquals(emptyList(), p.notes)
        }
        val cut = WorkoutParsers.gps(file(4, 22, 2, body { write(0xFF); le(5, 4); point(start, 13.405f, 52.52f) }))!!
        assertEquals(1, cut.value.size)
        assertEquals(listOf("GPS 22 v4: 5 points declared, 1 there"), cut.notes)
        // Not known for other sports: kept raw.
        assertNull(WorkoutParsers.gps(file(4, 21, 2, body { write(0xFF) })))
    }
}
