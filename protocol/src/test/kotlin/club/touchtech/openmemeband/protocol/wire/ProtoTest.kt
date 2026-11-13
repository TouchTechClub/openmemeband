package club.touchtech.openmemeband.protocol.wire

import club.touchtech.openmemeband.protocol.hex
import club.touchtech.openmemeband.protocol.toHex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class ProtoTest {

    @Test
    fun `encodes the canonical protobuf examples`() {
        // From the protobuf encoding guide: field 1 = 150, field 2 = "testing".
        assertEquals("089601", ProtoWriter().uint(1, 150).toByteArray().toHex())
        assertEquals("120774657374696e67", ProtoWriter().string(2, "testing").toByteArray().toHex())
        assertEquals("08ac02", ProtoWriter().uint(1, 300).toByteArray().toHex())
        // Zero is still written: the band requires some fields to be present even when 0.
        assertEquals("0800", ProtoWriter().uint(1, 0).toByteArray().toHex())
        // 36.0f = 0x42100000, little-endian fixed32.
        assertEquals("1500001042", ProtoWriter().float(2, 36f).toByteArray().toHex())
        // Field numbers above 15 take a two-byte tag.
        assertEquals("a00601", ProtoWriter().uint(100, 1).toByteArray().toHex())
    }

    @Test
    fun `round trips nested messages and skips unknown fields`() {
        val inner = ProtoWriter().bytes(1, hex("00ff")).bool(2, true)
        val bytes = ProtoWriter()
            .uint(1, 2)
            .uint(2, 0xFFFF_FFFFL)
            .float(9, 1.5f) // unknown to the reader below; must be skipped
            .message(31, inner)
            .toByteArray()

        val msg = ProtoMessage.parse(bytes)
        assertEquals(2, msg.int(1))
        assertEquals(0xFFFF_FFFFL, msg.uint(2))
        assertEquals("00ff", msg.message(31)!!.bytes(1)!!.toHex())
        assertEquals(true, msg.message(31)!!.bool(2))
        assertNull(msg.message(30))
    }

    @Test
    fun `sint32 uses zigzag encoding`() {
        assertEquals("0801", ProtoWriter().sint(1, -1).toByteArray().toHex())
        assertEquals("0802", ProtoWriter().sint(1, 1).toByteArray().toHex())
        assertEquals("082c", ProtoWriter().sint(1, 22).toByteArray().toHex())
        assertEquals("08ffffffff0f", ProtoWriter().sint(1, Int.MIN_VALUE).toByteArray().toHex())
        for (v in listOf(0, -1, 1, 22, -28, Int.MAX_VALUE, Int.MIN_VALUE)) {
            assertEquals(v, ProtoMessage.parse(ProtoWriter().sint(1, v).toByteArray()).sint(1))
        }
    }

    @Test
    fun `rejects truncated input`() {
        assertFailsWith<ProtoException> { ProtoMessage.parse(hex("0a05aabb")) }
        assertFailsWith<ProtoException> { ProtoMessage.parse(hex("08ff")) }
    }
}
