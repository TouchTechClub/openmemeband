package club.touchtech.openmemeband.protocol.devices

import club.touchtech.openmemeband.protocol.features.SettingKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DeviceRegistryTest {
    private val r = DeviceRegistry

    @Test
    fun `the Band 10 is found by its model code and its advertised name`() {
        assertEquals(r.SMART_BAND_10, r.byModelCode("M2459B1"))
        assertEquals(r.SMART_BAND_10, r.byModelCode("  M2459B1 "))
        assertEquals(r.SMART_BAND_10, r.byName("Xiaomi Smart Band 10 A1B2"))
        // Mi Fitness logs the name with trailing spaces.
        assertEquals(r.SMART_BAND_10, r.byName("Xiaomi Smart Band 10   "))
        assertEquals(r.SMART_BAND_10, r.byName("Xiaomi Smart Band 10"))
        assertEquals(SupportTier.TESTED, r.SMART_BAND_10.tier)
    }

    @Test
    fun `the Band 10 profile keeps what was tested`() {
        val p = r.SMART_BAND_10
        assertEquals(ScreenSize(212, 520), p.screen)
        assertEquals(212f / 520f, p.screen?.aspect)
        assertEquals(DeviceKind.BAND, p.kind)
        assertEquals(false, p.hasGps)
        assertEquals(
            setOf("setting_always_on_display", "setting_raise_to_wake", "setting_sleep_mode", "sos", "camera_remote"),
            p.neverOffers,
        )
        assertEquals("setting_always_on_display", FeatureKeys.setting(SettingKind.ALWAYS_ON_DISPLAY))
        assertFalse(p.bandAppsFail)
    }

    @Test
    fun `the longest name wins, so the Pro is not a Band 10`() {
        assertEquals(r.SMART_BAND_10_PRO, r.byName("Xiaomi Smart Band 10 Pro"))
        assertEquals(r.SMART_BAND_10_PRO, r.byName("Xiaomi Smart Band 10 Pro 4C2D"))
    }

    @Test
    fun `a name only matches up to a word boundary`() {
        assertEquals(r.SMART_BAND_11, r.byName("Xiaomi Smart Band 11 77EF"))
        assertNull(r.byName("Xiaomi Smart Band 100"))
        assertNull(r.byName("Xiaomi Smart Band 1"))
        assertEquals(r.SMART_BAND_8, r.byName("xiaomi smart band 8 0F0F"))
        assertEquals(r.SMART_BAND_9, r.byName("Xiaomi Smart Band 9"))
        assertNull(r.byName("Xiaomi Smart Band 8Pro"))
    }

    @Test
    fun `the Redmi Watch 5 Lite is a watch that can't install band apps, and the Watch 5 is not it`() {
        val lite = r.byName("Redmi Watch 5 Lite 1A2B")
        assertEquals(r.REDMI_WATCH_5_LITE, lite)
        assertEquals(DeviceKind.WATCH, lite?.kind)
        assertTrue(lite!!.bandAppsFail)
        assertNull(r.byName("Redmi Watch 5"))
        assertNull(r.byName("Redmi Watch 5 Active"))
    }

    @Test
    fun `facts nobody has confirmed stay empty`() {
        for (p in r.all - r.SMART_BAND_10) {
            assertEquals(SupportTier.COMMUNITY_REPORTED, p.tier)
            assertTrue(p.modelCodePrefixes.isEmpty(), p.id)
            assertTrue(p.bluetoothNamePrefixes.isEmpty(), p.id)
            assertNull(p.hasGps, p.id)
            assertNull(p.screenShape, p.id)
        }
        assertEquals(ScreenSize(192, 490), r.SMART_BAND_9.screen)
        assertNull(r.SMART_BAND_11.screen)
    }

    @Test
    fun `model codes match by prefix and unknown ones don't match`() {
        assertNull(r.byModelCode("M2507B1"))
        assertNull(r.byModelCode(""))
        assertNull(r.byModelCode(null))
    }

    @Test
    fun `identify prefers the model code, then the name, then falls back`() {
        assertEquals(r.SMART_BAND_10, r.identify("M2459B1", "Redmi Watch 5 Lite 1A2B"))
        assertEquals(r.REDMI_WATCH_5_LITE, r.identify("M9999X1", "Redmi Watch 5 Lite 1A2B"))
        assertEquals(r.SMART_BAND_9, r.identify(null, "Xiaomi Smart Band 9 0A0B"))
        // A band that logged in reported a model code, so it is a Xiaomi wearable even with no name.
        assertEquals(r.UNRECOGNISED, r.identify("M9999X1", null))
        assertEquals(r.UNRECOGNISED, r.identify(null, "Xiaomi Smart Band 12 0A0B"))
        assertEquals(r.UNRECOGNISED, r.identify(null, "Redmi Watch 6"))
        assertEquals(SupportTier.UNKNOWN, r.UNRECOGNISED.tier)
        assertFalse(r.UNRECOGNISED.isRecognised)
    }

    @Test
    fun `devices that aren't Xiaomi wearables are not identified`() {
        assertNull(r.identify(null, "Pixel Buds Pro"))
        assertNull(r.identify(null, "XiaomiFake"))
        assertNull(r.identify("", ""))
        assertNull(r.identify(null, null))
    }

    @Test
    fun `pick order puts tested first, then reported, then unrecognised, then the rest`() {
        val sorted = listOf(null, r.UNRECOGNISED, r.SMART_BAND_9, r.SMART_BAND_10).sortedBy(r::pickOrder)
        assertEquals(listOf(r.SMART_BAND_10, r.SMART_BAND_9, r.UNRECOGNISED, null), sorted)
    }
}
