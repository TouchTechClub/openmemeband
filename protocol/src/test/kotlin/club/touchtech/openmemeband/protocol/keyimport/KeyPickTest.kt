package club.touchtech.openmemeband.protocol.keyimport

import club.touchtech.openmemeband.protocol.auth.AuthKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class KeyPickTest {
    private fun key(digit: Char) = (AuthKey.parse(digit.toString().repeat(32)) as AuthKey.ParseResult.Valid).key

    private val band10 = FoundKey(key('1'), "Xiaomi Smart Band 10   ", "miwear.watch.o66gl", "4A:81")
    private val band11 = FoundKey(key('2'), "Xiaomi Smart Band 11", "miwear.watch.x11", "C3:07")
    private val otherBand11 = FoundKey(key('3'), "Xiaomi Smart Band 11", "miwear.watch.x11", "5E:19")

    @Test
    fun `the record with the chosen band's mac wins`() {
        val found = listOf(band10, band11)
        assertEquals(band11, KeyPick.forBand(found, "D4:3B:04:2A:C3:07", "Xiaomi Smart Band 11 C307"))
        assertEquals(band10, KeyPick.forBand(found, "d4:3b:04:2a:4a:81", "Xiaomi Smart Band 10 4A81"))
    }

    @Test
    fun `a tested band in the logs isn't picked for another band`() {
        assertNull(KeyPick.forBand(listOf(band10), "D4:3B:04:2A:C3:07", "Xiaomi Smart Band 11"))
        // Without a mac, the Band 11's own record isn't picked either while another record is there.
        assertNull(KeyPick.forBand(listOf(band10, band11.copy(maskedMac = "")), "D4:3B:04:2A:C3:07", "Xiaomi Smart Band 11"))
    }

    @Test
    fun `a lone record without a mac is picked only when name and model both match`() {
        val noMac = band11.copy(maskedMac = "")
        assertEquals(noMac, KeyPick.forBand(listOf(noMac), "D4:3B:04:2A:C3:07", "Xiaomi Smart Band 11"))
        // The band's name differs from the record's: it could be another unit of the same model.
        assertNull(KeyPick.forBand(listOf(noMac), "D4:3B:04:2A:C3:07", "Xiaomi Smart Band 11 C307"))
        // Same name, but the record is for another model.
        val renamed = band10.copy(name = "Xiaomi Smart Band 11", maskedMac = "")
        assertNull(KeyPick.forBand(listOf(renamed), "D4:3B:04:2A:C3:07", "Xiaomi Smart Band 11"))
    }

    @Test
    fun `a record with another unit's mac is never picked`() {
        // A replaced Band 11: the logs only hold the old unit's record.
        assertNull(KeyPick.forBand(listOf(otherBand11), "D4:3B:04:2A:C3:07", "Xiaomi Smart Band 11"))
    }

    @Test
    fun `two bands of the same model need the user to choose`() {
        val found = listOf(band11.copy(maskedMac = ""), otherBand11.copy(maskedMac = ""))
        assertNull(KeyPick.forBand(found, "D4:3B:04:2A:C3:07", "Xiaomi Smart Band 11"))
        // With macs, the right one is picked.
        assertEquals(band11, KeyPick.forBand(listOf(band11, otherBand11), "D4:3B:04:2A:C3:07", "Xiaomi Smart Band 11"))
    }

    @Test
    fun `two keys for the same mac need the user to choose`() {
        val repaired = band10.copy(key = key('4'))
        assertNull(KeyPick.forBand(listOf(band10, repaired), "D4:3B:04:2A:4A:81", "Xiaomi Smart Band 10"))
    }

    @Test
    fun `a record with nothing to match it by isn't picked when a band is chosen`() {
        val bare = FoundKey(key('5'), "", "", "")
        assertNull(KeyPick.forBand(listOf(bare), "D4:3B:04:2A:C3:07", "Xiaomi Smart Band 11"))
        assertNull(KeyPick.forBand(listOf(bare, band11.copy(maskedMac = "")), "D4:3B:04:2A:C3:07", "Xiaomi Smart Band 11"))
        // With no band chosen, a lone record still fills the field.
        assertEquals(bare, KeyPick.forBand(listOf(bare), null, null))
        assertNull(KeyPick.forBand(listOf(bare, band10), null, null))
    }

    @Test
    fun `a fully masked mac is read by its end`() {
        val masked = band11.copy(maskedMac = "**:**:**:**:C3:07")
        assertEquals(masked, KeyPick.forBand(listOf(band10, masked), "D4:3B:04:2A:C3:07", "Xiaomi Smart Band 11"))
    }
}
