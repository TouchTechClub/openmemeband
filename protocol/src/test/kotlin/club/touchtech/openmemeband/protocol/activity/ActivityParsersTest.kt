package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.hex
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ActivityParsersTest {
    private val detailsV4 = hex(
        "00 FE FF 6A 04 04 00 00 BE 0C CC FC C8 C0 55 00 43 3E 00 62 47 02 11 61 FF 00 00 0C 00 00 40 00 00 00 8E 46 81 06 00 26 4B 34 12 00 00 19 47 28 05",
    )
    private val manualV2 = hex("00 FE FF 6A 04 02 18 00 2C FF FF 6A 12 62 58 00 00 6B 13 00 84 01 00 6B 44 5A 0E 00 00 13 2C 0C 97")
    private val manualV1 = hex("EF B9 85 6A F4 01 18 00 FF EF B9 85 6A 02 61 51 1E 46 48")

    @Test
    fun `file id round trip and kinds`() {
        val id = ActivityFileId.parse(hex("21 F3 28 65 04 03 A0"))
        assertEquals(0x6528F321L, id.timestamp)
        assertEquals(3600, id.zoneOffsetSeconds)
        assertEquals(3, id.version)
        assertEquals(ActivityKind.WORKOUT_DETAILS, id.kind)
        assertEquals(8, id.subtype)
        assertContentEquals(hex("21 F3 28 65 04 03 A0"), id.toBytes())
        val manual = ActivityFileId.parse(manualV1)
        assertEquals(-3 * 3600, manual.zoneOffsetSeconds)
        assertEquals(ActivityKind.MANUAL_SAMPLES, manual.kind)
        assertEquals(ActivityKind.DAILY_SUMMARY, ActivityFileId.parse(hex("F0 D0 00 6B 04 05 01")).kind)
    }

    @Test
    fun `daily details v4 worked example`() {
        val file = ActivityFile.parse(detailsV4)
        assertTrue(file.crcOk)
        val (records, notes) = DailyDetailsParser.parse(file)!!
        assertEquals(emptyList(), notes)
        assertEquals(2, records.size)
        val r0 = records[0]
        assertEquals(1795161600L, r0.time)
        assertEquals(85, r0.steps)
        assertEquals(false, r0.abnormalHr)
        assertEquals(1, r0.activityType)
        assertEquals(3, r0.activeKcal)
        assertNull(r0.sportType, "G2 is absent")
        assertEquals(62, r0.distanceM)
        assertEquals(98, r0.heartRate)
        assertEquals(71, r0.bodyEnergy)
        assertEquals(4, r0.totalKcal)
        assertEquals(1, r0.energyState)
        assertEquals(-2, r0.energyChange)
        assertEquals(97, r0.spo2)
        assertNull(r0.stress)
        assertNull(r0.light)
        assertEquals(12, r0.bodyMomentum)
        val r1 = records[1]
        assertEquals(1795161660L, r1.time)
        assertEquals(true, r1.abnormalHr)
        assertEquals(0, r1.steps)
        assertEquals(142, r1.heartRate)
        assertEquals(70, r1.bodyEnergy)
        assertEquals(1, r1.totalKcal)
        assertEquals(2, r1.energyState)
        assertEquals(1, r1.energyChange)
        assertNull(r1.spo2)
        assertEquals(38, r1.stress)
        assertEquals(75, r1.hrBeforeAbnormal)
        assertEquals(0, r1.bodyMomentum)
    }

    @Test
    fun `details honour the abnormal flag only when valid`() {
        // Clear G0's B bit: the extra byte isn't read, so record 1 runs short and is reported as leftover.
        val body = detailsV4.copyOfRange(0, detailsV4.size - 4).also { it[8] = 0x9E.toByte() }
        val (records, notes) = DailyDetailsParser.parse(ActivityFile.parse(withCrc(body)))!!
        assertNull(records[1].hrBeforeAbnormal)
        assertNull(records[1].abnormalHr)
        assertTrue(notes.isNotEmpty() || records.size != 2)
    }

    private fun details(version: String, content: String) =
        DailyDetailsParser.parse(activityFile("F0 D0 00 6B 16 $version 00 00", hex(content)))!!

    @Test
    fun `daily details v2 puts the heart rate before an abnormal minute after G6`() {
        val (records, notes) = details("02", "B0 00 C0 F0 05 40 3C 83 09 4B 06 00 3D 02 05")
        assertEquals(emptyList(), notes)
        assertEquals(listOf<Int?>(5, 6), records.map { it.steps })
        assertEquals(listOf<Int?>(60, 61), records.map { it.heartRate })
        assertEquals(listOf<Int?>(3, -2), records.map { it.energyChange })
        assertEquals(listOf(true, false), records.map { it.abnormalHr })
        assertEquals(listOf(75, null), records.map { it.hrBeforeAbnormal })
    }

    @Test
    fun `daily details v3 adds SpO2 and stress`() {
        val (records, notes) = details("03", "B0 00 00 0C C0 05 40 61 26 4B 06 00 62 27")
        assertEquals(emptyList(), notes)
        assertEquals(listOf<Int?>(5, 6), records.map { it.steps })
        assertEquals(listOf<Int?>(97, 98), records.map { it.spo2 })
        assertEquals(listOf<Int?>(38, 39), records.map { it.stress })
        assertEquals(listOf(75, null), records.map { it.hrBeforeAbnormal })
    }

    @Test
    fun `details with no groups present give no minutes`() {
        for ((version, header) in listOf("01" to "00 00 00 00", "04" to "00 00 00 00 00 00")) {
            val (records, notes) = details(version, "$header 7F")
            assertEquals(emptyList(), records, "v$version")
            assertEquals(1, notes.size, "v$version")
        }
    }

    @Test
    fun `manual samples v2 and v1`() {
        val v2 = ActivityFile.parse(manualV2)
        assertTrue(v2.crcOk)
        val (samples, _) = ManualSamplesParser.parse(v2)!!
        assertEquals(
            listOf(
                ManualSample(0x6AFFFF2CL, ManualKind.SPO2, 98),
                ManualSample(0x6B000184L, ManualKind.TEMPERATURE, 3674, null),
            ),
            samples,
        )
        val v1 = ActivityFile.parse(manualV1)
        assertTrue(v1.crcOk)
        assertEquals(listOf(ManualSample(0x6A85B9EFL, ManualKind.SPO2, 97)), ManualSamplesParser.parse(v1)!!.value)
    }

    @Test
    fun `daily summary v5 decodes slots in order`() {
        // Header: 4 bytes. Mark slots 0, 1, 3, 4, 8, 12, 13, 16, 20 and 27 valid.
        val valid = intArrayOf(0, 1, 3, 4, 8, 12, 13, 16, 20, 27)
        val header = ByteArray(4).also { h -> valid.forEach { i -> h[i / 8] = (h[i / 8].toInt() or (0x80 ushr (i % 8))).toByte() } }
        val body = java.io.ByteArrayOutputStream().apply {
            le(9_876, 4) // 0 steps
            le(321, 2) // 1 active kcal
            le(70, 1) // 2 current HR (invalid)
            le(58, 1) // 3 resting
            le(151, 1) // 4 max
            le(0, 4) // 5
            le(0, 1); le(0, 4) // 6, 7
            le(72, 1) // 8 avg HR
            le(0, 1); le(0, 1); le(0, 1) // 9-11
            le(0b1000_0000_0000_0000_0000_0110, 3) // 12 standing: hours 1, 2, 23
            le(1_900, 2) // 13 total kcal
            le(0, 2) // 14
            le(0, 1); le(99, 1); le(0, 4); le(0, 1); le(0, 4); le(96, 1) // 15-20
            le(0, 2); le(0, 2); le(0, 1) // 21-23
            le(0, 1); le(0, 1); le(0, 1); le(55, 2); le(0, 1); le(0, 1) // 24-29
        }.toByteArray()
        assertEquals(53, body.size)
        val (s, notes) = DailySummaryParser.parse(activityFile("F0 D0 00 6B 16 05 01 00", header + body))!!
        assertEquals(emptyList(), notes)
        assertEquals(9_876L, s.steps)
        assertEquals(321, s.activeKcal)
        assertNull(s.currentHr)
        assertEquals(58, s.restingHr)
        assertEquals(151, s.maxHr)
        assertEquals(72, s.avgHr)
        assertEquals(3, s.standingHours)
        assertEquals(1_900, s.totalKcal)
        assertEquals(99, s.maxSpo2)
        assertEquals(96, s.avgSpo2)
        assertEquals(55, s.vitalityTotal)
        assertEquals(22 * 900, s.zoneOffsetSeconds)
    }

    @Test
    fun `assembler joins chunks and checks the crc`() {
        val a = ActivityFileAssembler()
        val one = a.feed(byteArrayOf(1, 0, 1, 0) + manualV1)
        assertIs<ActivityFileAssembler.Result.Complete>(one)
        assertContentEquals(manualV1, one.file.raw)

        assertIs<ActivityFileAssembler.Result.Progress>(a.feed(byteArrayOf(2, 0, 1, 0) + manualV2.copyOfRange(0, 10)))
        val two = a.feed(byteArrayOf(2, 0, 2, 0) + manualV2.copyOfRange(10, manualV2.size))
        assertIs<ActivityFileAssembler.Result.Complete>(two)
        assertEquals(ActivityKind.MANUAL_SAMPLES, two.file.id.kind)

        // Out of order and corrupted files are errors.
        assertIs<ActivityFileAssembler.Result.Error>(a.feed(byteArrayOf(2, 0, 2, 0) + manualV2))
        val broken = manualV1.copyOf().also { it[14] = 0x62 }
        assertIs<ActivityFileAssembler.Result.Error>(a.feed(byteArrayOf(1, 0, 1, 0) + broken))
    }

    @Test
    fun `sync commands and id lists`() {
        val id = ActivityFileId.parse(hex("21 F3 28 65 04 03 A0"))
        assertContentEquals(hex("08 08 10 03 52 09 12 07 21 F3 28 65 04 03 A0"), ActivitySync.request(listOf(id)))
        assertContentEquals(hex("08 08 10 05 52 09 1A 07 21 F3 28 65 04 03 A0"), ActivitySync.ack(id))
        assertContentEquals(hex("08 08 10 01 52 04 2A 02 08 00"), ActivitySync.todayIds(background = false))
        assertContentEquals(hex("08 08 10 02"), ActivitySync.pastIds())

        val two = id.toBytes() + ActivityFileId.parse(manualV1).toBytes() + ByteArray(7)
        val reply = ProtoWriter().uint(1, 8).uint(2, 1).message(10, ProtoWriter().bytes(2, two)).toByteArray()
        assertEquals(Incoming.ActivityFileIds(true, listOf(id, ActivityFileId.parse(manualV1))), Incoming.parse(8, 1, reply))
        val empty = ProtoWriter().uint(1, 8).uint(2, 2).toByteArray()
        assertEquals(Incoming.ActivityFileIds(false, emptyList()), Incoming.parse(8, 2, empty))
        val bad = ProtoWriter().uint(1, 8).uint(2, 2).message(10, ProtoWriter().bytes(2, ByteArray(8))).toByteArray()
        assertEquals(Incoming.ActivityFileIds(false, null), Incoming.parse(8, 2, bad))

        val live = ProtoWriter().uint(1, 8).uint(2, 47)
            .message(10, ProtoWriter().message(39, ProtoWriter().uint(1, 1234).uint(2, 56).uint(4, 77).uint(6, 3)))
            .toByteArray()
        assertEquals(Incoming.Realtime(RealtimeStats(1234, 56, 77, 3)), Incoming.parse(8, 47, live))
    }
}
