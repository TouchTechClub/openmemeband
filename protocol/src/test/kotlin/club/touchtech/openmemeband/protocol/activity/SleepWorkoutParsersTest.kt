package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SleepWorkoutParsersTest {
    private fun hex(s: String) = s.split(Regex("\\s+")).filter { it.isNotEmpty() }.map { it.toInt(16).toByte() }.toByteArray()

    private val night = hex(
        """
        38 C5 00 6B 04 02 0C 00 FF FF 52 50 55 01 02 B3
        01 38 C5 00 6B 58 2C 01 6B 4B 14 01 5F 00 0E 01
        46 00 05 00 52 38 C5 00 6B 03 40 CC 00 6B 02 F8
        D7 00 6B 03 B0 E3 00 6B 04 B8 EA 00 6B 03 20 FB
        00 6B 02 AC 05 01 6B 05 D8 06 01 6B 03 40 17 01
        6B 04 A0 20 01 6B 03 58 2C 01 6B 05 D2 37 BA D4
        """,
    )

    private val cycling = hex(
        """
        78 48 01 6B 04 06 DD 00 F7 FF FF 5F FB 90 80 06
        00 78 48 01 6B 05 57 01 6B 8D 0E 00 00 10 0E 00
        00 B6 4E 00 00 62 02 08 02 5F 00 00 00 A4 01 00
        00 33 33 A1 41 CD CC 18 42 8A AB 5C 00 80 38 43
        00 00 33 43 33 33 51 42 9A 99 C1 42 00 00 F8 41
        66 66 46 40 03 9A 99 99 3F 01 00 00 00 1C 00 00
        78 00 00 00 84 03 00 00 DC 05 00 00 20 03 00 00
        95 01 00 00 10 0E 00 00 F4 01 20 4E 00 00 00 00
        00 00 00 60 00 02 00 00 00 00 00 00 00 00 00 00
        00 00 00 00 06 00 00 00 00 00 E1 51 F0 EA
        """,
    )

    @Test
    fun `night sleep worked example`() {
        val file = ActivityFile.parse(night)
        assertTrue(file.crcOk)
        assertEquals(ActivityKind.SLEEP_STAGES, file.id.kind)
        val (sessions, notes) = SleepParsers.parse(file)!!
        assertEquals(emptyList(), notes)
        val s = sessions.single()
        assertEquals(1795212600L, s.start)
        assertEquals(1795239000L, s.end)
        assertEquals(82, s.score)
        assertEquals(95, s.deepMin)
        assertEquals(270, s.lightMin)
        assertEquals(70, s.remMin)
        assertEquals(5, s.awakeMin)
        assertEquals(10, s.segments.size)
        assertEquals(SleepSegment(1795212600L, 1795214400L, SleepStage.LIGHT), s.segments.first())
        assertEquals(SleepStage.AWAKE, s.segments[6].stage)
        assertEquals(95, s.minutes(SleepStage.DEEP))
        assertEquals(270, s.minutes(SleepStage.LIGHT))
        assertEquals(70, s.minutes(SleepStage.REM))
    }

    @Test
    fun `all-day sleep stage packets`() {
        // v4: validity (HR flag only), finished, bed, wake, quality, one HR series of 3, then a 0x11 stage packet.
        val body = java.io.ByteArrayOutputStream().apply {
            fun le(v: Long, n: Int) = repeat(n) { write((v shr (8 * it)).toInt() and 0xFF) }
            write(0b1111_0000) // bed, wake, quality, HR series
            write(1)
            le(1795212600, 4); le(1795239000, 4); write(80)
            le(60, 2); le(3, 2); le(1795212600, 4); write(60); write(58); write(0)
            // a "fell asleep" marker: its length field is flags, and no payload follows
            write(hex("FB FA FC FF 11")); le(1795212600, 8); write(0); write(0x02); write(0x01); write(0x05)
            // packet: magic, header 17, u64 ts, parity, type 0x11, BE length 4: light 30 min, deep 60 min
            write(hex("FB FA FC FF 11")); le(1795212600, 8); write(0); write(0x11); write(0); write(4)
            write(hex("10 1E 20 3C"))
        }.toByteArray()
        val raw = hex("38 C5 00 6B 04 04 20 00") + body
        val crc = java.util.zip.CRC32().apply { update(raw) }.value
        val file = ActivityFile.parse(raw + byteArrayOf(crc.toByte(), (crc shr 8).toByte(), (crc shr 16).toByte(), (crc shr 24).toByte()))
        assertEquals(8, file.id.subtype)
        val (sessions, _) = SleepParsers.parse(file)!!
        val s = sessions.single()
        assertEquals(1795212600L, s.start)
        assertEquals(1795212600L + 90 * 60, s.end)
        assertEquals(listOf(SleepStage.LIGHT, SleepStage.DEEP), s.segments.map { it.stage })
        assertEquals(59, s.avgHr)
    }

    /**
     * v6: 3-byte validity; header fields, 11 HRV summary fields, then HR, (no SpO2), HRV and an
     * empty snore series. [sdValid] sets bit 9, the HRV standard deviation, whose value is [sd].
     */
    private fun allDayV6(sdValid: Boolean, sd: Long): ActivityFile {
        val body = java.io.ByteArrayOutputStream().apply {
            fun le(v: Long, n: Int) = repeat(n) { write((v shr (8 * it)).toInt() and 0xFF) }
            write(0xFF); write(if (sdValid) 0b1111_1111 else 0b1011_1111); write(0b1111_0110)
            write(1)
            le(1795212600, 4); le(1795239000, 4); write(80)
            write(91); le(600, 4); le(26400, 4); le(1795211000, 4); le(1795239600, 4)
            listOf(45L, sd, 44L, 30L, 60L, 46L).forEach { le(it, 2) }; le(1795239000, 4)
            listOf(80, 20, 55, 35).forEach { le(it.toLong(), 2) }
            le(60, 2); le(3, 2); le(1795212600, 4); write(60); write(58); write(0)
            le(300, 2); le(2, 2); le(1795212600, 4); le(40, 2); le(44, 2)
            le(60, 2); le(0, 2)
            write(hex("FB FA FC FF 11")); le(1795212600, 8); write(0); write(0x11); write(0); write(4)
            write(hex("10 1E 20 3C"))
        }.toByteArray()
        val raw = hex("38 C5 00 6B 04 06 20 00") + body
        val crc = java.util.zip.CRC32().apply { update(raw) }.value
        return ActivityFile.parse(raw + byteArrayOf(crc.toByte(), (crc shr 8).toByte(), (crc shr 16).toByte(), (crc shr 24).toByte()))
    }

    @Test
    fun `all-day sleep v6 with the HRV summary and series`() {
        // Bit 9 (the HRV standard deviation) is clear: its bytes are there but the value is ignored.
        val file = allDayV6(sdValid = false, sd = 12)
        assertEquals(6, file.id.version)
        val parsed = SleepParsers.parse(file)!!
        assertEquals(emptyList(), parsed.notes)
        val s = parsed.value.single()
        assertEquals(1795212600L, s.start)
        assertEquals(1795212600L + 90 * 60, s.end)
        assertEquals(listOf(SleepStage.LIGHT, SleepStage.DEEP), s.segments.map { it.stage })
        assertEquals(59, s.avgHr)
        assertEquals(80, s.breathingQuality)
        assertEquals(91, s.efficiencyPct)
        assertEquals(600, s.fallAsleepSec)
        assertEquals(26400, s.inBedSec)
        assertEquals(1795211000L, s.bedTime)
        assertEquals(1795239600L, s.outOfBedTime)
        assertEquals(
            BandHrv(
                average = 45, standardDeviation = null, median = 44, lowerPercentile = 30, upperPercentile = 60,
                middlePercentile = 46, time = 1795239000L, max = 80, min = 20, baselineMax = 55, baselineMin = 35,
            ),
            s.bandHrv,
        )
    }

    @Test
    fun `all-day sleep v6 keeps a valid zero HRV standard deviation`() {
        // Equal observations spread by nothing: 0 is a real value, unlike 0 for the average.
        assertEquals(0, SleepParsers.parse(allDayV6(sdValid = true, sd = 0))!!.value.single().bandHrv!!.standardDeviation)
        assertEquals(12, SleepParsers.parse(allDayV6(sdValid = true, sd = 12))!!.value.single().bandHrv!!.standardDeviation)
        assertNull(SleepParsers.parse(allDayV6(sdValid = true, sd = 0xFFFF))!!.value.single().bandHrv!!.standardDeviation)
    }

    @Test
    fun `all-day sleep v5 header fields honour their validity bits`() {
        // v5: 2-byte validity. Bits 0-7: bed, wake, quality, efficiency, time to fall asleep (clear),
        // time in bed, into bed, out of bed; bit 8 HR series; SpO2 and snore clear.
        val body = java.io.ByteArrayOutputStream().apply {
            fun le(v: Long, n: Int) = repeat(n) { write((v shr (8 * it)).toInt() and 0xFF) }
            write(0b1111_0111); write(0b1000_0000)
            write(1)
            le(1795212600, 4); le(1795239000, 4)
            // quality 0 (no value, as a Band 10 sends), efficiency 88, fall asleep 900 s (invalid), in bed 27000 s
            write(0); write(88); le(900, 4); le(27000, 4); le(1795211700, 4); le(1795239300, 4)
            le(60, 2); le(2, 2); le(1795212600, 4); write(60); write(58)
            // an earlier short sleep (20 min light), then the night (light 30 min, deep 60 min)
            write(hex("FB FA FC FF 11")); le(1795190000, 8); write(0); write(0x11); write(0); write(2)
            write(hex("10 14"))
            write(hex("FB FA FC FF 11")); le(1795212600, 8); write(0); write(0x11); write(0); write(4)
            write(hex("10 1E 20 3C"))
        }.toByteArray()
        val raw = hex("38 C5 00 6B 04 05 21 00") + body
        val crc = java.util.zip.CRC32().apply { update(raw) }.value
        val file = ActivityFile.parse(raw + byteArrayOf(crc.toByte(), (crc shr 8).toByte(), (crc shr 16).toByte(), (crc shr 24).toByte()))
        assertEquals(5, file.id.version)
        val parsed = SleepParsers.parse(file)!!
        assertEquals(emptyList(), parsed.notes)
        val (short, night) = parsed.value
        assertEquals(1795212600L, night.start)
        assertEquals(59, night.avgHr)
        assertNull(night.breathingQuality)
        assertEquals(88, night.efficiencyPct)
        assertNull(night.fallAsleepSec)
        assertEquals(27000, night.inBedSec)
        assertEquals(1795211700L, night.bedTime)
        assertEquals(1795239300L, night.outOfBedTime)
        assertNull(night.bandHrv)
        // The header describes the night, not the earlier short sleep.
        assertEquals(1795190000L, short.start)
        assertNull(short.efficiencyPct)
        assertNull(short.inBedSec)
    }

    @Test
    fun `workout summary worked example`() {
        val file = ActivityFile.parse(cycling)
        assertTrue(file.crcOk)
        assertEquals(ActivityKind.WORKOUT_SUMMARY, file.id.kind)
        val (w, notes) = WorkoutParsers.summary(file)!!
        assertEquals(emptyList(), notes)
        assertEquals(6, w.sport)
        assertEquals(23, w.fileSubtype)
        assertEquals(1795246200L, w.start)
        assertEquals(1795249925L, w.end)
        assertEquals(3725, w.durationS)
        assertEquals(20150, w.distanceM)
        assertEquals(610, w.totalKcal)
        assertEquals(520, w.activeKcal)
        assertEquals(138, w.avgHr)
        assertEquals(171, w.maxHr)
        assertEquals(92, w.minHr)
        assertEquals(20.15f, w.avgSpeedKmh!!, 0.01f)
        assertEquals(184.5f, w.ascentM!!, 0.01f)
        assertEquals(3.1f, w.aerobicEffect!!, 0.01f)
        assertNull(w.vo2max)
        assertEquals(96, w.trainingLoad)
        assertEquals(28, w.recoveryHours)
        assertEquals(listOf(120, 900, 1500, 800, 405), w.hrZones)
        // v6 has no zone limits (they start at v7); the zone method byte is 0, % of max HR.
        assertNull(w.hrZoneLowerLimits)
        assertEquals(0, w.hrZoneMethod)
    }

    @Test
    fun `workout summary rejects a wrong version`() {
        val v5 = cycling.copyOfRange(0, cycling.size - 4).also { it[5] = 5 }
        val crc = java.util.zip.CRC32().apply { update(v5) }.value
        val file = ActivityFile.parse(v5 + byteArrayOf(crc.toByte(), (crc shr 8).toByte(), (crc shr 16).toByte(), (crc shr 24).toByte()))
        // v5 has a 6-byte validity: the file decodes to the wrong length and says so.
        val parsed = WorkoutParsers.summary(file)!!
        assertTrue(parsed.notes.isNotEmpty())
    }

    @Test
    fun `gps track and details`() {
        val body = java.io.ByteArrayOutputStream().apply {
            fun le(v: Long, n: Int) = repeat(n) { write((v shr (8 * it)).toInt() and 0xFF) }
            fun f(v: Float) = le(v.toRawBits().toLong(), 4)
            write(0xF8) // time, lon, lat, accuracy, speed valid
            le(1795246200, 4); f(13.405f); f(52.52f); f(4f); le((56 shl 4).toLong(), 2)
            le(1795246201, 4); f(0f); f(0f); f(4f); le(0, 2) // no fix: skipped
        }.toByteArray()
        val raw = hex("78 48 01 6B 04 02 DE 00") + body
        val crc = java.util.zip.CRC32().apply { update(raw) }.value
        val file = ActivityFile.parse(raw + byteArrayOf(crc.toByte(), (crc shr 8).toByte(), (crc shr 16).toByte(), (crc shr 24).toByte()))
        assertEquals(ActivityKind.WORKOUT_GPS, file.id.kind)
        val points = WorkoutParsers.gps(file)!!.value
        assertEquals(1, points.size)
        assertEquals(52.52, points[0].lat, 1e-4)
        assertEquals(13.405, points[0].lon, 1e-4)
        assertEquals(5.6f, points[0].speedMs!!, 0.01f)

        // Cycling details v3: groups cal, HR, altitude, distance, speed, cadence; one segment of 2 records.
        // The altitude nibble is F: its direction and change bits are set too.
        val details = java.io.ByteArrayOutputStream().apply {
            fun le(v: Long, n: Int) = repeat(n) { write((v shr (8 * it)).toInt() and 0xFF) }
            write(hex("CC FC CC"))
            le(100f.toRawBits().toLong(), 4); le(2, 4); le(1795246200, 4); write(0x7F); le(10, 4)
            write(1); write(120); write(0x45); write(5); le(180, 2); write(80)
            write(1); write(122); write(0x05); write(6); le(190, 2); write(82)
        }.toByteArray()
        val rawD = hex("78 48 01 6B 04 03 DC 00") + details
        val crcD = java.util.zip.CRC32().apply { update(rawD) }.value
        val d = WorkoutParsers.details(ActivityFile.parse(rawD + byteArrayOf(crcD.toByte(), (crcD shr 8).toByte(), (crcD shr 16).toByte(), (crcD shr 24).toByte())))!!
        assertEquals(emptyList(), d.notes)
        val samples = d.value.segments.single()
        assertEquals(listOf(120, 122), samples.map { it.heartRate })
        assertEquals(100.5, samples[0].altitudeM!!, 1e-6)
        assertEquals(100.0, samples[1].altitudeM!!, 1e-6)
        assertEquals(11.0, samples[1].distanceM!!, 1e-6)
        assertEquals(5.0, samples[0].speed!!, 1e-6)
        assertEquals(82, samples[1].cadence)
    }

    @Test
    fun `live workout messages match the spec hex`() {
        val open = hex("08 08 10 1E 52 09 CA 01 06 08 06 10 02 18 06")
        assertEquals(Incoming.Workout(WorkoutMessage.Open(6, listOf(2), 6)), Incoming.parse(8, 30, open))
        assertContentEquals(hex("08 08 10 1E 52 09 D2 01 06 08 00 10 02 18 02"), LiveWorkout.openReply(0, 2, 2))
        val started = hex("08 08 10 1A 52 11 A2 01 0E 08 F8 90 85 D8 06 12 02 08 08 18 06 20 00")
        val status = (Incoming.parse(8, 26, started) as Incoming.Workout).message as WorkoutMessage.Status
        assertTrue(status.started)
        assertEquals(1795246200L, status.time)
        assertEquals(6, status.sport)
        val loc = LiveWorkout.location(PhoneFix(1795246260, lat = 52.52, lon = 13.405, speedMs = 5.6f, accuracyM = 4f))
        assertContentEquals(
            hex("08 08 10 30 52 27 C2 02 24 08 02 10 B4 91 85 D8 06 19 8F C2 F5 28 5C CF 2A 40 21 C3 F5 28 5C 8F 42 4A 40 35 33 33 B3 40 45 00 00 80 40"),
            loc,
        )
        val stats = hex("08 08 10 32 52 0C D2 02 09 08 37 10 8B 05 18 00 20 00")
        assertEquals(Incoming.Workout(WorkoutMessage.Stats(55, 651, 0, 0)), Incoming.parse(8, 50, stats))
        // Finished, with file IDs.
        val ids = hex("78 48 01 6B 04 06 DD 78 48 01 6B 04 03 DC")
        val fin = ProtoWriter().uint(1, 8).uint(2, 26).message(10, ProtoWriter().message(20, ProtoWriter().uint(4, 3).bytes(5, ids))).toByteArray()
        val done = (Incoming.parse(8, 26, fin) as Incoming.Workout).message as WorkoutMessage.Status
        assertTrue(done.finished)
        assertEquals(2, done.fileIds.size)
        assertFailsWith<IllegalStateException> { check(false) }
    }
}
