package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class EmergencySosTest {
    private fun contact(name: String, number: String) = ProtoWriter().string(1, name).string(2, number)

    private fun setupReply(): ByteArray {
        val setup = ProtoWriter()
            .bool(1, true)
            .message(2, contact("A", "+100"))
            .bool(3, false)
            .message(4, contact("B", "200"))
            .uint(5, 2)
            .bool(6, true)
            .uint(7, 1)
            .uint(99, 7)
        return ProtoWriter().uint(1, 21).uint(2, 0).message(23, ProtoWriter().message(1, setup)).toByteArray()
    }

    private fun currentSetup() = assertIs<Incoming.EmergencyInfo>(Incoming.parse(21, 0, setupReply())).setup!!

    @Test
    fun `sos setup is read with its contacts in order`() {
        val s = currentSetup()
        assertTrue(s.sosOn)
        assertEquals(listOf(BandContact("A", "+100"), BandContact("B", "200")), s.contacts)
        assertEquals(2, s.fallDetection)
        assertEquals(1, s.textWithLocation)
        assertTrue(s.callEmergencyServices)
        assertFalse(s.toString().contains("100"))
    }

    @Test
    fun `a band without an sos setup answers with none`() {
        val empty = ProtoWriter().uint(1, 21).uint(2, 0).toByteArray()
        assertEquals(Incoming.EmergencyInfo(null), Incoming.parse(21, 0, empty))
    }

    @Test
    fun `writing sos replaces only the switch and contacts`() {
        val contacts = listOf(BandContact("C", "3"), BandContact("D", "4"), BandContact("E", "5"), BandContact("F", "6"))
        val out = ProtoMessage.parse(EmergencySos.write(currentSetup(), sosOn = false, contacts = contacts))
        assertEquals(21, out.int(1))
        assertEquals(1, out.int(2))
        val s = out.message(23)!!.message(1)!!
        assertEquals(false, s.bool(1))
        assertEquals("C", s.message(2)!!.string(1))
        assertEquals("3", s.message(2)!!.string(2))
        assertEquals(listOf("4", "5"), s.messages(4).map { it.string(2) }) // three at most
        assertEquals(false, s.bool(3))
        assertEquals(2, s.int(5))
        assertEquals(true, s.bool(6))
        assertEquals(1, s.int(7))
        assertEquals(7, s.int(99))
    }

    @Test
    fun `writing no contacts leaves both contact fields out`() {
        val s = ProtoMessage.parse(EmergencySos.write(currentSetup(), true, emptyList())).message(23)!!.message(1)!!
        assertFalse(s.has(2))
        assertFalse(s.has(4))
        assertEquals(true, s.bool(1))
    }

    @Test
    fun `sos help request is reduced to a count`() {
        val help = ProtoWriter().uint(1, 21).uint(2, 10)
            .message(23, ProtoWriter().message(7, ProtoWriter().string(1, "1").string(1, "2").uint(2, 1))).toByteArray()
        assertEquals(Incoming.SosHelp(2, true), Incoming.parse(21, 10, help))
        assertEquals(Incoming.Ignored(21, 8), Incoming.parse(21, 8, ProtoWriter().uint(1, 21).uint(2, 8).toByteArray()))
        assertEquals(Incoming.SosHelpEnded, Incoming.parse(21, 11, ProtoWriter().uint(1, 21).uint(2, 11).toByteArray()))
    }

    @Test
    fun `numbers keep what a phone dials`() {
        assertEquals("+4412345", EmergencySos.cleanNumber(" +44 (12) 3-45 "))
        assertEquals("112", EmergencySos.cleanNumber("112"))
        assertEquals("*31#5", EmergencySos.cleanNumber("*31# 5"))
    }
}
