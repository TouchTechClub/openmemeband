package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.hex
import club.touchtech.openmemeband.protocol.toHex
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VibrationTest {
    private fun systemCmd(subtype: Int, system: ProtoWriter?, status: Int? = null) = ProtoWriter().uint(1, 2).uint(2, subtype)
        .apply { if (system != null) message(4, system) }
        .apply { if (status != null) uint(100, status) }
        .toByteArray()

    @Test
    fun `read is a bare 2 slash 46`() {
        assertEquals("0802102e", Vibration.request().toHex())
    }

    @Test
    fun `play carries System 41 with on and off segments, no strength`() {
        // Command{1: 2, 2: 59, 4: System{41: Play{1: Segment{1: on, 2: 80}}}}; field 41 length-delimited is tag ca 02.
        assertEquals("0802103b" + "2209" + "ca0206" + "0a04" + "08011050", Vibration.play(listOf(80)).toHex())
        // On 120, off 120 (the false bool is written), on 120.
        assertEquals(
            "0802103b" + "2215" + "ca0212" + "0a0408011078" + "0a0408001078" + "0a0408011078",
            Vibration.play(listOf(120, 120, 120)).toHex(),
        )
    }

    @Test
    fun `play refuses what no client would send`() {
        assertFailsWith<IllegalArgumentException> { Vibration.play(emptyList()) }
        assertFailsWith<IllegalArgumentException> { Vibration.play(listOf(0)) }
        assertFailsWith<IllegalArgumentException> { Vibration.play(listOf(5_001)) }
        assertFailsWith<IllegalArgumentException> { Vibration.play(List(51) { 100 }) }
        assertFailsWith<IllegalArgumentException> { Vibration.play(List(3) { 4_000 }) }
        Vibration.play(List(50) { 200 })
    }

    @Test
    fun `parses the list answer, unknown fields included`() {
        val list = ProtoWriter()
            .message(1, ProtoWriter().uint(1, 1).uint(2, 0))
            .message(1, ProtoWriter().uint(1, 4).uint(2, 251).uint(3, 7))
            .message(1, ProtoWriter().uint(1, 8).uint(2, 101))
            .uint(2, 50)
            .message(3, ProtoWriter().uint(1, 250).string(2, "Good day"))
            .message(3, ProtoWriter().uint(1, 251).string(2, "Beeper"))
            .message(3, ProtoWriter().uint(1, 101).string(2, "Mine").uint(4, 8))
            .uint(4, 9)
            .uint(12, 1)
        val answer = Incoming.parse(2, 46, systemCmd(46, ProtoWriter().message(38, list)))
        val expected = VibrationSettings(
            assignments = listOf(
                VibrationAssignment(1, 0),
                VibrationAssignment(4, 251, unknown3 = 7),
                VibrationAssignment(8, 101),
            ),
            maxPatterns = 50,
            patterns = listOf(StoredVibration(250, "Good day", null), StoredVibration(251, "Beeper", null), StoredVibration(101, "Mine", 8)),
            unknown4 = 9,
            otherFields = listOf(12),
        )
        assertEquals(Incoming.VibrationList(expected, null), answer)
        assertEquals(listOf(250, 251), expected.builtInIds)
        assertEquals(listOf(101), expected.customIds)
    }

    @Test
    fun `parses a hand-built answer`() {
        // System{38: {1: {1: 4, 2: 0}, 2: 50, 3: {1: 255, 2: "W"}}}
        val bytes = hex("0802102e 2213 b20210 0a0408041000 1032 1a06 08ff01 120157")
        val settings = (Incoming.parse(2, 46, bytes) as Incoming.VibrationList).settings!!
        assertEquals(listOf(VibrationAssignment(4, 0)), settings.assignments)
        assertEquals(50, settings.maxPatterns)
        assertEquals(listOf(StoredVibration(255, "W", null)), settings.patterns)
        assertTrue(settings.patterns.single().builtIn)
        assertNull(settings.unknown4)
    }

    @Test
    fun `a status-only list answer keeps the status`() {
        assertEquals(Incoming.VibrationList(null, 1), Incoming.parse(2, 46, systemCmd(46, null, status = 1)))
    }

    @Test
    fun `play answers carry the status, the vibration ack, or neither`() {
        assertEquals(Incoming.VibrationPlayed(0, null), Incoming.parse(2, 59, systemCmd(59, null, status = 0)))
        assertEquals(Incoming.VibrationPlayed(null, 2), Incoming.parse(2, 59, systemCmd(59, ProtoWriter().message(43, ProtoWriter().uint(1, 2)))))
        // An empty ack message is proto2 "0 left out".
        assertEquals(Incoming.VibrationPlayed(null, 0), Incoming.parse(2, 59, systemCmd(59, ProtoWriter().message(43, ProtoWriter()))))
        assertEquals(Incoming.VibrationPlayed(null, null), Incoming.parse(2, 59, systemCmd(59, null)))
    }

    @Test
    fun `the vibration capability bit is set in the user's word`() {
        assertEquals(true, BandCapabilities(0xf7efff3fL).vibrationPatterns)
    }
}
