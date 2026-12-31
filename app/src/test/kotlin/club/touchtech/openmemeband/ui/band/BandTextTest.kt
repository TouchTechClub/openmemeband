package club.touchtech.openmemeband.ui.band

import java.util.Locale
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BandTextTest {
    @Test
    fun `the AM or PM marker goes where the language puts it`() {
        fun first(tag: String) = clockText(15, 30, is24 = false, Locale.forLanguageTag(tag)).run { toString().startsWith(amPm!!) }
        assertFalse(first("en-US"))
        assertFalse(first("vi"))
        assertTrue(first("zh-CN"))
        assertTrue(first("ja"))
        assertTrue(first("ko"))
        assertEquals("15:30", clockText(15, 30, is24 = true, Locale.JAPANESE).toString())
    }

    @Test
    fun `the erase word is taken in any case and accent spelling`() {
        assertTrue(typedMatches(" erase ", "ERASE"))
        assertTrue(typedMatches("xoá", "XÓA"))
        assertTrue(typedMatches("sil", "SİL"))
        assertTrue(typedMatches("sıl", "SİL"))
        assertTrue(typedMatches("मिटाएँ", "मिटाएं"))
        assertFalse(typedMatches("", "ERASE"))
        assertFalse(typedMatches("eras", "ERASE"))
        assertFalse(typedMatches("ลง", "ลบ"))
    }
}
