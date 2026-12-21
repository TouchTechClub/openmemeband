package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LiveWorkoutTest {

    private fun hex(s: String): ByteArray =
        s.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun `queryStatus encodes 8-29 with an empty Health body`() {
        assertContentEquals(hex("08 08 10 1D 52 00"), LiveWorkout.queryStatus())
    }

    @Test
    fun `preRequest encodes 8-30 Health 25`() {
        assertContentEquals(
            hex("08 08 10 1E 52 07 CA 01 04 08 01 10 03"),
            LiveWorkout.preRequest(sport = 1, supportedVersion = 3),
        )
        // With mainSport set: field 3 is included.
        val withMain = LiveWorkout.preRequest(sport = 308, supportedVersion = 3, mainSport = 8)
        val parsed = Incoming.parse(8, 30, withMain) as Incoming.Workout
        assertEquals(WorkoutMessage.Open(sport = 308, versions = listOf(3), mainSport = 8), parsed.message)
    }

    @Test
    fun `preResponse parses 8-30 Health 26`() {
        val reply = LiveWorkout.openReply(code = LiveWorkout.CODE_UNSUPPORTED_SPORT, version = 1, accuracy = LiveWorkout.ACCURACY_UNKNOWN)
        val parsed = Incoming.parse(8, 30, reply) as Incoming.Workout
        assertEquals(
            WorkoutMessage.PreResponse(code = LiveWorkout.CODE_UNSUPPORTED_SPORT, selectedVersion = 1, accuracy = LiveWorkout.ACCURACY_UNKNOWN),
            parsed.message,
        )
    }

    @Test
    fun `control encodes 8-26 Health 20 with explicit state zero and signed timezone`() {
        val start = LiveWorkout.control(
            sport = 1,
            state = LiveWorkout.STATE_START,
            timestampSec = 1795246200L,
            tzQuarterHours = -20, // UTC-5
            supportedVersion = 3,
        )
        val cmd = ProtoMessage.parse(start)
        assertEquals(8, cmd.int(1))
        assertEquals(26, cmd.int(2))
        val body = cmd.message(10)?.message(20)
        assertNotNull(body)
        assertEquals(1795246200L, body.uint(1))
        assertEquals(-20, body.message(2)?.sint(1))
        assertEquals(1, body.int(3))
        assertTrue(body.has(4))
        assertEquals(0, body.int(4))
        assertEquals(3, body.int(6))

        // Also round-trips through Incoming.parse as Status.
        val parsed = Incoming.parse(8, 26, start) as Incoming.Workout
        val status = parsed.message as WorkoutMessage.Status
        assertTrue(status.started)
        assertEquals(1, status.sport)
    }

    @Test
    fun `controlResponse parses 8-26 Health 21 including fileIds and currentSport`() {
        val ids = hex("78 48 01 6B 04 06 DD")
        val current = ProtoWriter()
            .uint(1, 308)
            .uint(2, 1795246200L)
            .message(3, ProtoWriter().sint(1, 4).string(3, "Europe/Berlin"))
            .uint(4, 125)
            .bool(5, true)
            .bool(6, true)
            .uint(7, 2)
            .bool(8, false)
        val reply = ProtoWriter()
            .uint(1, 8)
            .uint(2, 26)
            .message(
                10,
                ProtoWriter().message(
                    21,
                    ProtoWriter()
                        .uint(1, LiveWorkout.CODE_BUSY)
                        .bytes(2, ids)
                        .message(3, current)
                        .uint(4, LiveWorkout.ACCURACY_HIGH)
                        .uint(5, 3)
                        .uint(6, 1)
                        .message(7, ProtoWriter().uint(1, 1)),
                ),
            )
            .toByteArray()

        val parsed = (Incoming.parse(8, 26, reply) as Incoming.Workout).message as WorkoutMessage.ControlResponse
        assertEquals(26, parsed.subtype)
        assertEquals(LiveWorkout.CODE_BUSY, parsed.code)
        assertEquals(1, parsed.fileIds.size)
        assertEquals(LiveWorkout.ACCURACY_HIGH, parsed.accuracy)
        assertEquals(3, parsed.selectedVersion)
        assertEquals(1, parsed.wearMode)
        assertTrue(parsed.hasExtra)
        val cur = assertNotNull(parsed.currentSport)
        assertTrue(cur.active)
        assertEquals(308, cur.sport)
        assertEquals(1795246200L, cur.startTime)
        assertEquals(4, cur.tzQuarterHours)
        assertEquals("Europe/Berlin", cur.tzName)
        assertEquals(125, cur.durationSec)
        assertTrue(cur.paused)
        assertTrue(cur.standalone)
        assertEquals(2, cur.version)
        assertFalse(cur.appLaunched)
    }

    @Test
    fun `activeStatus parses 8-29 Health 24 for both idle and running`() {
        val idle = ProtoWriter().uint(1, 8).uint(2, 29).message(10, ProtoWriter().message(24, ProtoWriter())).toByteArray()
        val idleMsg = (Incoming.parse(8, 29, idle) as Incoming.Workout).message as WorkoutMessage.ActiveStatus
        assertFalse(idleMsg.sport.active)
        assertEquals(0, idleMsg.sport.sport)

        val running = ProtoWriter()
            .uint(1, 8)
            .uint(2, 29)
            .message(
                10,
                ProtoWriter().message(
                    24,
                    ProtoWriter()
                        .uint(1, 1)
                        .uint(2, 1795246200L)
                        .message(3, ProtoWriter().sint(1, 22))
                        .uint(4, 42)
                        .bool(5, false)
                        .bool(6, false)
                        .uint(7, 3)
                        .bool(8, true),
                ),
            )
            .toByteArray()
        val runMsg = (Incoming.parse(8, 29, running) as Incoming.Workout).message as WorkoutMessage.ActiveStatus
        assertTrue(runMsg.sport.active)
        assertEquals(1, runMsg.sport.sport)
        assertEquals(22, runMsg.sport.tzQuarterHours)
        assertEquals(42, runMsg.sport.durationSec)
        assertFalse(runMsg.sport.paused)
        assertFalse(runMsg.sport.standalone)
        assertEquals(3, runMsg.sport.version)
        assertTrue(runMsg.sport.appLaunched)
    }

    @Test
    fun `phoneStats encodes 8-49 Health 41`() {
        val packet = LiveWorkout.phoneStats(
            PhoneStats(durationSec = 30, heartRate = 142, calories = 12, distanceM = 120, paceSecPerKm = 310, steps = 45),
        )
        val cmd = ProtoMessage.parse(packet)
        assertEquals(8, cmd.int(1))
        assertEquals(49, cmd.int(2))
        val body = assertNotNull(cmd.message(10)?.message(41))
        assertEquals(30, body.int(1))
        assertEquals(142, body.int(2))
        assertEquals(12, body.int(3))
        assertEquals(120, body.int(4))
        assertEquals(310, body.int(5))
        assertFalse(body.has(6))
        assertEquals(45, body.int(7))
    }

    @Test
    fun `secondaryDisplay encodes 8-111 Health 87 and parses Health 21 reply`() {
        val req = LiveWorkout.secondaryDisplay(enabled = true, sport = 6)
        val cmd = ProtoMessage.parse(req)
        assertEquals(8, cmd.int(1))
        assertEquals(111, cmd.int(2))
        val body = assertNotNull(cmd.message(10)?.message(87))
        assertEquals(true, body.bool(1))
        assertEquals(6, body.int(2))

        val reply = ProtoWriter()
            .uint(1, 8)
            .uint(2, 111)
            .message(10, ProtoWriter().message(21, ProtoWriter().uint(1, LiveWorkout.CODE_OK)))
            .toByteArray()
        val parsed = (Incoming.parse(8, 111, reply) as Incoming.Workout).message as WorkoutMessage.ControlResponse
        assertEquals(111, parsed.subtype)
        assertEquals(LiveWorkout.CODE_OK, parsed.code)
    }
}
