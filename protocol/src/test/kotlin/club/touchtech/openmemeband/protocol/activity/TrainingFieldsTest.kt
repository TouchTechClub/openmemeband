package club.touchtech.openmemeband.protocol.activity

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Training fields (docs/protocol/spec-hrv-vo2-load.md §8.1) and the census lines (§8.2), on
 * synthetic files built from the documented layouts.
 */
class TrainingFieldsTest {
    private fun hex(s: String) = s.split(" ").filter { it.isNotEmpty() }.map { it.toInt(16).toByte() }.toByteArray()

    private fun file(id: String, body: ByteArray): ActivityFile {
        val raw = hex(id) + body
        val crc = CRC32().apply { update(raw) }.value
        return ActivityFile.parse(raw + byteArrayOf(crc.toByte(), (crc shr 8).toByte(), (crc shr 16).toByte(), (crc shr 24).toByte()))
    }

    private fun ByteArrayOutputStream.le(v: Long, n: Int) = repeat(n) { write((v shr (8 * it)).toInt() and 0xFF) }

    private fun bitmap(size: Int, valid: Collection<Int>) = ByteArray(size).also { h ->
        valid.forEach { i -> h[i / 8] = (h[i / 8].toInt() or (0x80 ushr (i % 8))).toByte() }
    }

    // --- daily summary (spec-activity-daily.md §3.2) ---

    private val slotSizes = intArrayOf(4, 2, 1, 1, 1, 4, 1, 4, 1, 1, 1, 1, 3, 2, 2, 1, 1, 4, 1, 4, 1, 2, 2, 1, 1, 1, 1, 2, 1, 1, 2, 2, 2, 2)

    private fun summary(version: Int, header: Int, slots: Int, values: Map<Int, Long>, valid: Set<Int>): ActivityFile {
        val body = ByteArrayOutputStream().apply {
            write(bitmap(header, valid))
            for (i in 0 until slots) le(values[i] ?: 0, slotSizes[i])
        }.toByteArray()
        return file("F0 D0 00 6B 16 %02X 01 00".format(version), body)
    }

    @Test
    fun `daily summary v5 keeps the training slots and logs their validity`() {
        val values = mapOf(14 to 18L, 21 to 40L, 22 to 310L, 23 to 2L, 24 to 3L, 25 to 5L, 26 to 1L, 27 to 62L, 28 to 1L, 29 to 30L)
        // Slot 29 holds a number but is marked invalid: it must come out null, not 30 and not 0.
        val parsed = DailySummaryParser.parse(summary(5, 4, 30, values, values.keys - 29))!!
        val s = parsed.value
        assertEquals(18, s.recoveryHours)
        assertEquals(40, s.trainingLoadDay)
        assertEquals(310, s.trainingLoadWeek)
        assertEquals(2, s.trainingLoadLevel)
        assertEquals(3, s.vitalityLow)
        assertEquals(5, s.vitalityMedium)
        assertEquals(1, s.vitalityHigh)
        assertEquals(62, s.vitalityTotal)
        assertEquals(1, s.vitalitySuggestedType)
        assertNull(s.vitalitySuggestedMin)
        assertNull(s.fitnessStatus)
        assertEquals("summary v5 census: valid 14 21 22 23 24 25 26 27 28; invalid 29", parsed.census)
    }

    @Test
    fun `daily summary load level 0 is unknown`() {
        val s = DailySummaryParser.parse(summary(5, 4, 30, mapOf(23 to 0L), setOf(23)))!!.value
        assertNull(s.trainingLoadLevel)
    }

    @Test
    fun `daily summary v6 maps the fitness status slots, 30 signed`() {
        val values = mapOf(30 to 0xFFF4L, 31 to 2L, 32 to 55L, 33 to 70L)
        val parsed = DailySummaryParser.parse(summary(6, 5, 34, values, values.keys))!!
        assertEquals(emptyList(), parsed.notes)
        assertEquals(-12, parsed.value.fitnessStatus)
        assertEquals(2, parsed.value.fitnessLevel)
        assertEquals(55, parsed.value.fatigueLevel)
        assertEquals(70, parsed.value.trainingStress)
        assertEquals("summary v6 census: valid 30 31 32 33; invalid 14 21 22 23 24 25 26 27 28 29", parsed.census)
    }

    // --- workout summary (spec-activity-sleep-workouts.md §3.2–3.3) ---

    /** Writes [layout] (the spec's field list) for [version]: ids valid in [valid] get a bit, [values] fill them. */
    private fun workoutBody(layout: String, version: Int, validitySize: Int, values: Map<Int, Number>, valid: Set<Int>): ByteArray {
        val fields = layout.split(" ").filter { it.isNotBlank() && it != "C" }.flatMap { token ->
            val (ids, rest) = token.split(":")
            val since = rest.substringAfter("@", "1").toInt()
            val size = rest.substringBefore("@")
            val idList = if ("-" in ids) ids.split("-").map(String::toInt).let { (a, b) -> (a..b).toList() } else listOf(ids.toInt())
            idList.map { Triple(it, size, since) }
        }.filter { it.third <= version }
        val bits = fields.indices.filter { fields[it].first in valid }
        return ByteArrayOutputStream().apply {
            write(bitmap(validitySize, bits))
            fields.forEach { (id, size, _) ->
                val v = values[id] ?: 0
                if (size.endsWith("f")) le(v.toFloat().toRawBits().toLong(), 4) else le(v.toLong(), size.toInt())
            }
        }.toByteArray()
    }

    private val freeTraining =
        "1:4 2:4 3:4 6:2 16:1 17:1 18:1 101-106:1@6 25:4f 107:1@7 28:1 29:2 30-34:4 158-162:1@11 7:2@2 4:4@3 26:4f@3 " +
            "108:1@7 163:4f@11 164:1@11 65:2@4 90:1@5 C 91:1@5 92:4@5 93:2@5 110:2@7 111:1@7 117:1@8 118-121:2@8 " +
            "122:4f@8 123:2@8 124:1@8 149-151:2@9 152:1@10 165:2@11 206:8@12 207:4@12"

    @Test
    fun `free training v10 keeps effect, load, recovery and vitality`() {
        val values = mapOf<Int, Number>(
            1 to 1795246200L, 2 to 1795249800L, 3 to 3600, 6 to 300, 16 to 120, 17 to 160, 18 to 80,
            25 to 2.6f, 107 to 3, 26 to 1.4f, 108 to 0, 29 to 20, 110 to 85, 111 to 3, 117 to 9, 152 to 4,
        )
        val valid = values.keys - 152
        // FreeTraining v10: 45 validity bits in 6 bytes.
        val body = workoutBody(freeTraining, 10, 6, values, valid)
        val parsed = WorkoutParsers.summary(file("78 48 01 6B 04 0A A1 00", body))!!
        assertEquals(emptyList(), parsed.notes)
        val w = parsed.value
        assertEquals(2.6f, w.aerobicEffect!!, 0.001f)
        assertEquals(3, w.aerobicLevel)
        assertEquals(1.4f, w.anaerobicEffect!!, 0.001f)
        assertNull(w.anaerobicLevel, "level 0 means not set")
        assertEquals(20, w.recoveryHours)
        assertEquals(85, w.trainingLoad)
        assertEquals(3, w.trainingLoadLevel)
        assertEquals(9, w.vitalityGain)
        assertNull(w.vo2max)
        assertNull(w.vo2maxLevel)
        assertEquals("workout summary 8 v10 census: valid 25 26 29 107 108 110 111 117; invalid 152; absent 27 109", parsed.census)
    }

    private val outdoorNoStep =
        "65:2 1:4 2:4 3:4 4:4 5:4 7:2 6:2 8:4 9:4 11:4f@5 12:4f 16:1 17:1 18:1 19-23:4f 25:4f 107:1@2 26:4f 108:1@2 " +
            "163:4f@7 164:1@7 27:1 109:1@2 28:1 29:2 91:1 30-34:4 158-162:1@7 92:4 93:2 94:4 99:4f 90:1 C 110:2@2 111:1@2 " +
            "112:4f@3 113:1@3 114:1@3 153:2@6 154:2@6 156:2@6 155:2@6 117:1@4 115:2@4 116:2@4 152:1@6 165:2@7 198:1@8"

    @Test
    fun `outdoor cycling v6 keeps vo2 max and its level`() {
        val values = mapOf<Int, Number>(65 to 6, 1 to 1795246200L, 2 to 1795249925L, 3 to 3725, 27 to 47, 109 to 4, 29 to 28)
        // OutdoorNoStep v6: 7 validity bytes.
        val body = workoutBody(outdoorNoStep, 6, 7, values, values.keys)
        val parsed = WorkoutParsers.summary(file("78 48 01 6B 04 06 DD 00", body))!!
        assertEquals(emptyList(), parsed.notes)
        assertEquals(47, parsed.value.vo2max)
        assertEquals(4, parsed.value.vo2maxLevel)
        assertEquals(28, parsed.value.recoveryHours)
        assertNull(parsed.value.anaerobicEffect, "field 26 is invalid here")
        assertEquals("workout summary 23 v6 census: valid 27 29 109; invalid 25 26 107 108 110 111 117 152; absent -", parsed.census)
    }

    private val hiking =
        "1:4 2:4 3:4 5:4 6:2 8:4 9:4 12:4f 13:4 14:2 16:1 17:1 18:1 19-23:4f 25:4f 27:1 28:1 29:2 30-34:4 7:2 4:4@2 26:4f@2 " +
            "90:1@3 C 91:1@3 92:4@3 93:2@3 94:4@3 95:4@3 96:2@3"

    @Test
    fun `hiking v1 has total calories and v2 adds field 4 and the anaerobic effect`() {
        val values = mapOf<Int, Number>(1 to 1795246200L, 2 to 1795249800L, 3 to 3600, 6 to 300, 7 to 380, 4 to 5, 26 to 1.5f, 29 to 12)
        // Hiking v1: 28 bits, v2: 30 bits, both in 4 validity bytes.
        val v1 = WorkoutParsers.summary(file("78 48 01 6B 04 01 BD 00", workoutBody(hiking, 1, 4, values, values.keys)))!!
        assertEquals(emptyList(), v1.notes)
        assertEquals(380, v1.value.totalKcal)
        assertEquals(12, v1.value.recoveryHours)
        assertNull(v1.value.anaerobicEffect, "field 26 starts at v2")
        val v2 = WorkoutParsers.summary(file("78 48 01 6B 04 02 BD 00", workoutBody(hiking, 2, 4, values, values.keys)))!!
        assertEquals(emptyList(), v2.notes)
        assertEquals(380, v2.value.totalKcal)
        assertEquals(1.5f, v2.value.anaerobicEffect!!, 0.001f)
        assertEquals(15, v2.value.sport)
    }

    @Test
    fun `workout summaries and details newer than our tables are left raw`() {
        val values = mapOf<Int, Number>(1 to 1795246200L, 2 to 1795249800L, 3 to 3600)
        // FreeTraining v12 is the newest layout we have; v13 adds fields and must not be read with v12's.
        val v12 = workoutBody(freeTraining, 12, 7, values, values.keys)
        assertEquals(3600, WorkoutParsers.summary(file("78 48 01 6B 04 0C A1 00", v12))!!.value.durationS)
        assertNull(WorkoutParsers.summary(file("78 48 01 6B 04 0D A1 00", v12 + ByteArray(10))))
        assertNull(WorkoutParsers.summary(file("78 48 01 6B 04 00 A1 00", v12)))
        assertTrue(WorkoutParsers.supportsSummary(8, 12))
        assertFalse(WorkoutParsers.supportsSummary(8, 13))
        assertFalse(WorkoutParsers.supportsSummary(23, 9))
        assertFalse(WorkoutParsers.supportsSummary(3, 14))
        assertFalse(WorkoutParsers.supportsSummary(9, 8))
        // Details: outdoor run v8 and cycling v5 are the newest we read.
        assertTrue(WorkoutParsers.supportsDetails(22, 8))
        assertFalse(WorkoutParsers.supportsDetails(22, 9))
        assertTrue(WorkoutParsers.supportsDetails(23, 5))
        assertFalse(WorkoutParsers.supportsDetails(23, 6))
        assertTrue(WorkoutParsers.supportsDetails(16, 2))
        assertFalse(WorkoutParsers.supportsDetails(16, 3))
        val details = ByteArrayOutputStream().apply {
            write(hex("CC CC CC CC"))
            le(100f.toRawBits().toLong(), 4); le(1, 4); le(1795246200, 4); write(0x7F); le(10, 4)
            write(1); write(120); le(1000, 4); le(50, 2); le(180, 2); write(80); le(0, 2)
        }.toByteArray()
        assertNull(WorkoutParsers.details(file("78 48 01 6B 04 07 DC 00", details)))
    }

    // --- all-day sleep packets (spec-activity-sleep-workouts.md §2.5) ---

    @Test
    fun `all-day sleep census counts packets and rr beats, never values`() {
        fun ByteArrayOutputStream.packet(type: Int, payload: ByteArray) {
            write(hex("FB FA FC FF 11")); le(1795212600, 8); write(0); write(type); write(payload.size shr 8); write(payload.size and 0xFF)
            write(payload)
        }
        val body = ByteArrayOutputStream().apply {
            write(0b1111_0000) // bed, wake, quality, HR series
            write(1)
            le(1795212600, 4); le(1795239000, 4); write(80)
            le(60, 2); le(3, 2); le(1795212600, 4); write(60); write(58); write(0)
            // Two RR packets of 250 beats at 1.00 s each: 500 beats, 8 min 20 s.
            repeat(2) { packet(0x01, ByteArray(250) { 100 }) }
            packet(0x0A, ByteArray(6))
            packet(0x11, hex("10 1E 20 3C"))
        }.toByteArray()
        val parsed = SleepParsers.parse(file("38 C5 00 6B 04 04 20 00", body))!!
        assertEquals(1, parsed.value.size)
        assertEquals("all-day sleep v4 census: packets 0x01:2 0x0a:1 0x11:1; rr 500 beats, 8 min", parsed.census)
    }

    // --- labels ---

    @Test
    fun `training effect level falls back to whole-number buckets`() {
        assertEquals(3, Training.effectLevel(2.6, 3))
        assertEquals(3, Training.effectLevel(2.6, 0))
        assertEquals(1, Training.effectLevel(0.4, null))
        assertEquals(5, Training.effectLevel(4.9, null))
        assertEquals(6, Training.effectLevel(5.0, null))
        assertNull(Training.effectLevel(null, 0))
    }

    @Test
    fun `vo2 max rating by age and sex`() {
        assertEquals(Training.Vo2Rating.GOOD, Training.vo2Rating(47, 25, 1))
        assertEquals(Training.Vo2Rating.SUPERIOR, Training.vo2Rating(56, 25, 1))
        assertEquals(Training.Vo2Rating.POOR, Training.vo2Rating(30, 35, 2))
        assertEquals(Training.Vo2Rating.EXCELLENT, Training.vo2Rating(40, 45, 2))
        // Younger than 20 uses the 20–29 row; older than 79 the 70–79 row.
        assertEquals(Training.vo2Rating(47, 25, 1), Training.vo2Rating(47, 16, 1))
        assertEquals(Training.Vo2Rating.SUPERIOR, Training.vo2Rating(43, 85, 1))
    }
}
