package club.touchtech.openmemeband.protocol.devices

import kotlin.test.Test
import kotlin.test.assertEquals

class BandLanguageTest {
    @Test
    fun `language and country go lowercase, joined by an underscore`() {
        assertEquals("en_in", BandLanguage.code("en", "IN", legacyCodes = false))
        assertEquals("de", BandLanguage.code("de", "", legacyCodes = false))
        assertEquals("zh_cn", BandLanguage.code("zh", "CN", legacyCodes = true))
    }

    @Test
    fun `older models get the old codes for Indonesian and Hebrew`() {
        assertEquals("in_id", BandLanguage.code("id", "ID", legacyCodes = true))
        assertEquals("iw_il", BandLanguage.code("he", "IL", legacyCodes = true))
        assertEquals("iw", BandLanguage.code("he", "", legacyCodes = true))
        // Already old codes: left alone.
        assertEquals("in_id", BandLanguage.code("in", "ID", legacyCodes = true))
        assertEquals("iw_il", BandLanguage.code("iw", "IL", legacyCodes = true))
    }

    @Test
    fun `every other model gets the language as given`() {
        assertEquals("id_id", BandLanguage.code("id", "ID", legacyCodes = false))
        assertEquals("he_il", BandLanguage.code("he", "IL", legacyCodes = false))
        assertEquals("in_id", BandLanguage.code("in", "ID", legacyCodes = false))
    }

    @Test
    fun `the registry's old-code models get the old codes`() {
        val legacy = DeviceRegistry.REDMI_WATCH_4.legacyLanguageCodes
        assertEquals("in_id", BandLanguage.code("id", "ID", legacy))
        assertEquals("he_il", BandLanguage.code("he", "IL", DeviceRegistry.SMART_BAND_10.legacyLanguageCodes))
    }
}
