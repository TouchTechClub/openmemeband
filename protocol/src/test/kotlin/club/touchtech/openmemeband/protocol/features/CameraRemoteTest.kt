package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.hex
import club.touchtech.openmemeband.protocol.toHex
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import kotlin.test.Test
import kotlin.test.assertEquals

class CameraRemoteTest {
    private fun systemCmd(subtype: Int, body: ProtoWriter?) = ProtoWriter().uint(1, 2).uint(2, subtype)
        .apply { if (body != null) message(4, body) }
        .toByteArray()

    @Test
    fun `read is a bare 2 slash 7`() {
        assertEquals("08021007", CameraRemote.request().toHex())
    }

    @Test
    fun `write carries System 15 with the bool, false included`() {
        // Command{1: 2, 2: 8, 4: System{15: Camera{1: on}}}
        assertEquals("080210082204" + "7a020801", CameraRemote.set(true).toHex())
        assertEquals("080210082204" + "7a020800", CameraRemote.set(false).toHex())
    }

    @Test
    fun `parses the state reply`() {
        val on = systemCmd(7, ProtoWriter().message(15, ProtoWriter().bool(1, true)))
        assertEquals(Incoming.CameraRemoteState(true), Incoming.parse(2, 7, on))
        val off = systemCmd(7, ProtoWriter().message(15, ProtoWriter().bool(1, false)))
        assertEquals(Incoming.CameraRemoteState(false), Incoming.parse(2, 7, off))
        // An empty camera block is proto2 "false left out".
        val empty = systemCmd(7, ProtoWriter().message(15, ProtoWriter()))
        assertEquals(Incoming.CameraRemoteState(false), Incoming.parse(2, 7, empty))
    }

    @Test
    fun `a status-only read reply is an ack, so the app can call it unsupported`() {
        assertEquals(Incoming.Ack(2, 7, 1), Incoming.parse(2, 7, ProtoWriter().uint(1, 2).uint(2, 7).uint(100, 1).toByteArray()))
    }

    @Test
    fun `write answers are acks, with or without an echo`() {
        assertEquals(Incoming.Ack(2, 8, 0), Incoming.parse(2, 8, ProtoWriter().uint(1, 2).uint(2, 8).uint(100, 0).toByteArray()))
        assertEquals(Incoming.Ack(2, 8, 0), Incoming.parse(2, 8, hex("080210082204 7a020801")))
        assertEquals(Incoming.Ack(2, 8, 0), Incoming.parse(2, 8, ProtoWriter().uint(1, 2).uint(2, 8).toByteArray()))
        assertEquals(Incoming.Ack(2, 8, 3), Incoming.parse(2, 8, ProtoWriter().uint(1, 2).uint(2, 8).uint(100, 3).toByteArray()))
    }
}
