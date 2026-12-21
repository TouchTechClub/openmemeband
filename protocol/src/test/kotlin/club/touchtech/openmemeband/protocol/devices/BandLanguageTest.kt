package club.touchtech.openmemeband.protocol.devices

import club.touchtech.openmemeband.protocol.features.SettingKind
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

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
        // Only a language with a country is converted: a bare one goes as given.
        assertEquals("he", BandLanguage.code("he", "", legacyCodes = true))
        assertEquals("id", BandLanguage.code("id", "", legacyCodes = true))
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

    @Test
    fun `a code reads back as its locale`() {
        assertEquals(Locale.forLanguageTag("pt-BR"), BandLanguage.locale("pt_br"))
        assertEquals(Locale.forLanguageTag("es"), BandLanguage.locale("es"))
        assertEquals(Locale.forLanguageTag("id-ID"), BandLanguage.locale("in_id"))
        assertEquals(Locale.forLanguageTag("he-IL"), BandLanguage.locale("iw_il"))
        assertNull(BandLanguage.locale(null))
        assertNull(BandLanguage.locale("   "))
        assertNull(BandLanguage.locale("not a code"))
    }

    @Test
    fun `codes and feature keys don't change with the phone's locale`() {
        // Turkish lowercases a plain I to a dotless one in locale-aware conversions.
        val old = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag("tr-TR"))
        try {
            assertEquals("tr_it", BandLanguage.code("tr", "IT", legacyCodes = false))
            assertEquals("en_in", BandLanguage.code("EN", "IN", legacyCodes = false))
            assertEquals("setting_vitality_reminder", FeatureKeys.setting(SettingKind.VITALITY_REMINDER))
            assertEquals("setting_screen_on_notifications", FeatureKeys.setting(SettingKind.SCREEN_ON_NOTIFICATIONS))
        } finally {
            Locale.setDefault(old)
        }
    }
}
