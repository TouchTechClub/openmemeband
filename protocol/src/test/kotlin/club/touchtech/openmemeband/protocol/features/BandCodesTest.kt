package club.touchtech.openmemeband.protocol.features

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BandCodesTest {
    @Test
    fun hexRowsAreMsbFirstAndPadded() {
        // 5 wide: two hex digits per row, the last one padded with zeros.
        val bits = CodeBits.of(5, 2) { x, y -> if (y == 0) x == 0 || x == 4 else x == 1 }
        assertEquals("8840", BandCodes.hex(bits))
    }

    @Test
    fun hexRoundTrips() {
        val bits = CodeBits.of(21, 21) { x, y -> (x * 7 + y * 3) % 5 < 2 }
        val back = BandCodes.bits(21, 21, BandCodes.hex(bits))
        for (y in 0 until 21) for (x in 0 until 21) assertEquals(bits[x, y], back[x, y])
    }

    @Test
    fun matrixAddsQuietZone() {
        val bits = CodeBits.of(21, 21) { _, _ -> true }
        val code = assertNotNull(BandCodes.matrix(bits))
        assertEquals(CodeKind.MATRIX, code.kind)
        assertEquals(25, code.width)
        assertEquals(25, code.height)
        val back = BandCodes.bits(code.width, code.height, code.hex)
        assertTrue(!back[1, 1] && back[2, 2] && back[22, 22] && !back[23, 23])
        assertEquals(8, code.modulePx)
    }

    @Test
    fun matrixTooBigIsRefused() {
        // 200 / (49 + 4) = 3 px: too small. A version 7 QR code (45) gets 4 px.
        assertNull(BandCodes.matrix(CodeBits.of(49, 49) { _, _ -> true }))
        assertEquals(4, BandCodes.matrix(CodeBits.of(45, 45) { _, _ -> true })?.modulePx)
    }

    @Test
    fun barsTurnIntoRowsWithQuietZone() {
        val modules = booleanArrayOf(false, true, false, true, true, false)
        val code = assertNotNull(BandCodes.bars(modules, quiet = 3))
        assertEquals(CodeKind.BARS, code.kind)
        assertEquals(1, code.width)
        // Trimmed to 1 0 1 1, plus 3 + 3.
        assertEquals(10, code.height)
        assertEquals("0008088000", code.hex)
    }

    @Test
    fun longBarcodeIsRefused() {
        assertNull(BandCodes.bars(BooleanArray(200) { it % 2 == 0 }))
        // An EAN-13 is 95 modules: 3 px bars.
        assertEquals(3, BandCodes.bars(BooleanArray(95) { it % 2 == 0 })?.modulePx)
    }

    @Test
    fun wifiTextEscapesAndReadsBack() {
        val text = BandCodes.wifi("Home;Net", "pa:ss\\word")
        assertEquals("WIFI:T:WPA;S:Home\\;Net;P:pa\\:ss\\\\word;;", text)
        assertEquals("Home;Net", BandCodes.wifiName(text))
        assertEquals("WIFI:T:nopass;S:Cafe;;", BandCodes.wifi("Cafe", ""))
        assertNull(BandCodes.wifiName("https://example.com"))
    }
}
