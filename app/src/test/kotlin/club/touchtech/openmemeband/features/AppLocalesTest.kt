package club.touchtech.openmemeband.features

import java.util.Locale
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class AppLocalesTest {
    @Test
    fun `matchSupportedTag matches English base tag`() {
        assertEquals("en", AppLocales.matchSupportedTag(Locale.US))
        assertEquals("en", AppLocales.matchSupportedTag(Locale.ENGLISH))
    }

    @Test
    fun `matchSupportedTag matches simplified Chinese locales`() {
        assertEquals("zh-CN", AppLocales.matchSupportedTag(Locale.forLanguageTag("zh-Hans-CN")))
        assertEquals("zh-CN", AppLocales.matchSupportedTag(Locale.forLanguageTag("zh-SG")))
    }

    @Test
    fun `matchSupportedTag handles Chinese scripts and legacy Indonesian code`() {
        val list = listOf(
            AppLanguage("en", "English"),
            AppLanguage("zh-CN", "简体中文"),
            AppLanguage("zh-TW", "繁體中文"),
            AppLanguage("id", "Bahasa Indonesia"),
        )
        fun match(tag: String) = AppLocales.matchSupportedTag(Locale.forLanguageTag(tag), list)
        assertEquals("zh-CN", match("zh-Hans-CN"))
        assertEquals("zh-CN", match("zh-SG"))
        assertEquals("zh-CN", match("zh-Hans-HK"))
        assertEquals("zh-TW", match("zh-Hant-TW"))
        assertEquals("zh-TW", match("zh-HK"))
        assertEquals("id", match("id-ID"))
        assertEquals("id", AppLocales.matchSupportedTag(Locale.Builder().setLanguage("in").setRegion("ID").build(), list))
    }

    @Test
    fun `a language without a region gets one for the band`() {
        fun region(tag: String, phone: String) =
            AppLocales.withRegion(Locale.forLanguageTag(tag), Locale.forLanguageTag(phone)) { "XX" }.toLanguageTag()
        assertEquals("pl-XX", region("pl", phone = "en-US"))
        // The phone's own region, when it's in that language.
        assertEquals("es-MX", region("es", phone = "es-MX"))
        assertEquals("es-XX", region("es", phone = "es"))
        // A region that's there stays.
        assertEquals("pt-BR", region("pt-BR", phone = "pt-PT"))
    }
}
