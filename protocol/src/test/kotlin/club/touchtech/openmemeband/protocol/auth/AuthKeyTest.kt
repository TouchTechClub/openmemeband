package club.touchtech.openmemeband.protocol.auth

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class AuthKeyTest {
    private val hexKey = "00112233445566778899aabbccddeeff"

    @Test
    fun `accepts plain, 0x-prefixed, upper-case and spaced keys`() {
        listOf(
            hexKey,
            "0x$hexKey",
            hexKey.uppercase(),
            "  00 11 22 33 44 55 66 77 88 99 aa bb cc dd ee ff \n",
            "00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF",
        ).forEach { input ->
            val result = AuthKey.parse(input)
            assertIs<AuthKey.ParseResult.Valid>(result, "input: '$input'")
            assertEquals(hexKey, result.key.toHex())
        }
    }

    @Test
    fun `explains why a key is invalid`() {
        assertEquals(AuthKey.InvalidReason.EMPTY, (AuthKey.parse("   ") as AuthKey.ParseResult.Invalid).reason)
        assertEquals(AuthKey.InvalidReason.NOT_HEX, (AuthKey.parse("zz112233445566778899aabbccddeeff") as AuthKey.ParseResult.Invalid).reason)
        val short = AuthKey.parse("0011") as AuthKey.ParseResult.Invalid
        assertEquals(AuthKey.InvalidReason.WRONG_LENGTH, short.reason)
        assertEquals(4, short.hexDigits)
    }

    @Test
    fun `toString never reveals the full key`() {
        val key = (AuthKey.parse(hexKey) as AuthKey.ParseResult.Valid).key
        assertFalse(key.toString().contains(hexKey))
        assertTrue(key.toString().endsWith("eeff)"))
    }
}
