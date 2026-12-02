package club.touchtech.openmemeband.protocol.wire

import club.touchtech.openmemeband.protocol.hex
import kotlin.test.Test
import kotlin.test.assertEquals

class ProtoDumpTest {

    @Test
    fun `renders a nested command as a field tree`() {
        val bytes = ProtoWriter()
            .uint(1, 10)
            .uint(2, 3)
            .message(
                12,
                ProtoWriter().string(1, "Asia/Kolkata").bytes(2, hex("00ff")).float(3, 1f),
            )
            .toByteArray()

        assertEquals(
            """
            1: 10
            2: 3
            12 {
              1: "Asia/Kolkata"
              2: 0x00ff
              3: 0x0000803f (fixed32)
            }
            """.trimIndent(),
            ProtoDump.describe(bytes),
        )
    }

    @Test
    fun `falls back to hex for bytes that are not a message`() {
        assertEquals("<ffff>", ProtoDump.describe(hex("ffff")))
        assertEquals("", ProtoDump.describe(ByteArray(0)))
    }

    @Test
    fun `redacted dumps keep structure and small codes but not text or values`() {
        val bytes = ProtoWriter().uint(1, 2).uint(3, 72).message(4, ProtoWriter().string(2, "secret-1234")).toByteArray()
        val out = ProtoDump.describe(bytes, redact = true)
        assertEquals("1: 2\n3: <number>\n4 {\n  2: <text, 11 bytes>\n}", out)
    }
}
