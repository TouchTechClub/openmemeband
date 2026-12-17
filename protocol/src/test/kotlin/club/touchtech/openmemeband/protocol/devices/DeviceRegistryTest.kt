package club.touchtech.openmemeband.protocol.devices

import club.touchtech.openmemeband.protocol.features.SettingKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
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
    fun `the Redmi Watch 5 Lite is a watch that can't install band apps, and the other Watch 5s are not it`() {
        val lite = r.byName("Redmi Watch 5 Lite 1A2B")
        assertEquals(r.REDMI_WATCH_5_LITE, lite)
        assertEquals(DeviceKind.WATCH, lite?.kind)
        assertTrue(lite!!.bandAppsFail)
        assertEquals(r.REDMI_WATCH_5, r.byName("Redmi Watch 5 A1B2"))
        assertEquals(r.REDMI_WATCH_5_ACTIVE, r.byName("Redmi Watch 5 Active A1B2"))
        assertFalse(r.REDMI_WATCH_5.bandAppsFail)
    }

    @Test
    fun `the longest name wins among Pros and Actives`() {
        assertEquals(r.SMART_BAND_9_PRO, r.byName("Xiaomi Smart Band 9 Pro 1A2B"))
        assertEquals(r.SMART_BAND_9, r.byName("Xiaomi Smart Band 9 1A2B"))
        assertEquals(r.SMART_BAND_9_ACTIVE, r.byName("Xiaomi Smart Band 9 Active 1A2B"))
        assertEquals(r.SMART_BAND_8_PRO, r.byName("Xiaomi Smart Band 8 Pro 1A2B"))
        assertEquals(r.SMART_BAND_8_ACTIVE, r.byName("Xiaomi Smart Band 8 Active 1A2B"))
        assertEquals(r.SMART_BAND_11_ACTIVE, r.byName("Xiaomi Smart Band 11 Active 1A2B"))
        assertEquals(r.REDMI_WATCH_3_ACTIVE, r.byName("Redmi Watch 3 Active 1A2B"))
        assertEquals(r.REDMI_WATCH_3, r.byName("Redmi Watch 3 1A2B"))
        assertEquals(r.REDMI_WATCH_2_LITE, r.byName("Redmi Watch 2 Lite 1A2B"))
        assertEquals(r.REDMI_WATCH_2, r.byName("Redmi Watch 2 1A2B"))
        assertEquals(r.XIAOMI_WATCH_S1_PRO, r.byName("Xiaomi Watch S1 Pro 1A2B"))
        assertEquals(r.XIAOMI_WATCH_S1, r.byName("Xiaomi Watch S1 1A2B"))
        assertEquals(r.XIAOMI_WATCH_2_PRO, r.byName("Xiaomi Watch 2 Pro 1A2B"))
        assertEquals(r.XIAOMI_WATCH_2, r.byName("Xiaomi Watch 2 1A2B"))
    }

    @Test
    fun `names that differ from the retail name still match`() {
        // The Active bands may leave out "Smart".
        assertEquals(r.SMART_BAND_8_ACTIVE, r.byName("Xiaomi Band 8 Active 1A2B"))
        assertEquals(r.SMART_BAND_9_ACTIVE, r.byName("Xiaomi Band 9 Active 1A2B"))
        assertEquals(r.SMART_BAND_11_ACTIVE, r.byName("Xiaomi Band 11 Active 1A2B"))
        assertEquals(r.XIAOMI_WATCH_S1_ACTIVE, r.byName("XiaomiWatchS1Active 1A2B"))
        assertEquals(r.XIAOMI_WATCH_S1_ACTIVE, r.byName("Xiaomi Watch S1 Active 1A2B"))
        assertEquals(r.REDMI_WATCH_6_ACTIVE, r.byName("REDMI Watch 6 Active 1A2B"))
        assertEquals(r.REDMI_WATCH_6, r.byName("Redmi Watch 6 1A2B"))
        assertEquals(r.REDMI_WATCH_6, r.byName("Redmi Watch 6 NFC 1A2B"))
        assertEquals(r.REDMI_WATCH_6_LITE, r.byName("Redmi Watch 6 Lite 1A2B"))
        assertEquals(r.REDMI_SMART_BAND_PRO, r.byName("Redmi Band Pro 1A2B"))
        assertEquals(r.REDMI_SMART_BAND_2, r.byName("Redmi Smart Band 2 1A2B"))
        assertEquals(r.XIAOMI_WATCH_S3, r.byName("Xiaomi Watch S3 eSIM 1A2B"))
        assertEquals(r.XIAOMI_WATCH_S4, r.byName("Xiaomi Watch S4 eSIM 1A2B"))
        assertEquals(r.XIAOMI_WATCH_S4, r.byName("Xiaomi Watch S4 41mm 1A2B"))
        assertEquals(r.XIAOMI_WATCH_S5, r.byName("Xiaomi Watch S5 46mm 1A2B"))
        assertEquals(r.POCO_WATCH, r.byName("POCO Watch 1A2B"))
        assertEquals(r.REDMI_WATCH_MOVE, r.byName("Redmi Watch Move"))
    }

    @Test
    fun `the Redmi Watch Move's bare name is too plain to match`() {
        assertNull(r.byName("Move"))
        assertNull(r.identify(null, "Move"))
    }

    @Test
    fun `the Xiaomi Watch 5 is not the Watch S5, a Watch 5 Pro or a Watch 5 Lite`() {
        assertEquals(r.XIAOMI_WATCH_5, r.byName("Xiaomi Watch 5"))
        assertEquals(r.XIAOMI_WATCH_5, r.byName("Xiaomi Watch 5 1A2B"))
        assertEquals(r.XIAOMI_WATCH_S5, r.byName("Xiaomi Watch S5 46mm 1A2B"))
        assertNull(r.byName("Xiaomi Watch 5 Pro 1A2B"))
        assertNull(r.byName("Xiaomi Watch 5 Lite"))
        assertNull(r.byName("Xiaomi Watch 50"))
        // Still a Xiaomi wearable, just not one the registry knows.
        assertEquals(r.UNRECOGNISED, r.identify(null, "Xiaomi Watch 5 Pro 1A2B"))
    }

    @Test
    fun `devices that can't work with the app say why`() {
        val leOnly = listOf(
            r.SMART_BAND_7_PRO, r.SMART_BAND_8_ACTIVE, r.SMART_BAND_9_ACTIVE, r.SMART_BAND_11_ACTIVE,
            r.REDMI_SMART_BAND_2, r.REDMI_SMART_BAND_PRO, r.REDMI_WATCH_2, r.REDMI_WATCH_2_LITE, r.POCO_WATCH,
        )
        val wearOs = listOf(r.XIAOMI_WATCH_2, r.XIAOMI_WATCH_2_PRO, r.XIAOMI_WATCH_5)
        leOnly.forEach { assertEquals(Unsupported.BLUETOOTH_LE_ONLY, it.unsupported, it.id) }
        wearOs.forEach { assertEquals(Unsupported.WEAR_OS, it.unsupported, it.id) }
        for (p in leOnly + wearOs) {
            assertEquals(SupportTier.UNKNOWN, p.tier, p.id)
            assertFalse(p.isRecognised, p.id)
            assertTrue(p in r.all, p.id)
        }
        // Everything else has no known reason not to work.
        assertEquals(leOnly + wearOs, r.all.filter { it.unsupported != null })
        assertNull(r.UNRECOGNISED.unsupported)
        // The Band 8 is reported to work, so how it connects is left open.
        assertNull(r.SMART_BAND_8.unsupported)
        // Disputed, so not in the registry.
        assertEquals(r.UNRECOGNISED, r.identify(null, "Redmi Smart Band 3 1A2B"))
    }

    @Test
    fun `community-tested profiles carry their specs but no model codes yet`() {
        val community = listOf(r.SMART_BAND_8, r.SMART_BAND_9, r.SMART_BAND_10_PRO, r.SMART_BAND_11, r.REDMI_WATCH_5_LITE)
        assertEquals(community, r.all.filter { it.tier == SupportTier.COMMUNITY_TESTED })
        for (p in community) {
            assertTrue(p.modelCodePrefixes.isEmpty(), p.id)
            assertTrue(p.isRecognised, p.id)
            assertNotNull(p.screen, p.id)
            assertNotNull(p.screenShape, p.id)
            assertNotNull(p.hasGps, p.id)
        }
        assertEquals(ScreenSize(192, 490), r.SMART_BAND_8.screen)
        assertEquals(ScreenShape.CAPSULE, r.SMART_BAND_9.screenShape)
        assertEquals(false, r.SMART_BAND_9.hasGps)
        assertEquals(ScreenSize(336, 480), r.SMART_BAND_10_PRO.screen)
        assertEquals(ScreenShape.RECTANGLE, r.SMART_BAND_10_PRO.screenShape)
        assertEquals(true, r.SMART_BAND_10_PRO.hasGps)
        assertEquals(ScreenSize(212, 520), r.SMART_BAND_11.screen)
        assertEquals(false, r.SMART_BAND_11.hasGps)
        assertEquals(ScreenSize(410, 502), r.REDMI_WATCH_5_LITE.screen)
        assertEquals(true, r.REDMI_WATCH_5_LITE.hasGps)
    }

    @Test
    fun `untested devices are identified with their kind and screen`() {
        val untested = r.all.filter { it.tier == SupportTier.UNKNOWN && it.unsupported == null }
        assertEquals(17, untested.size)
        for (p in untested) {
            assertFalse(p.isRecognised, p.id)
            assertNotNull(p.kind, p.id)
            assertNotNull(p.screen, p.id)
            assertNotNull(p.screenShape, p.id)
            assertTrue(p.modelCodePrefixes.isEmpty(), p.id)
            assertEquals(p, r.byName(p.retailName + " 1A2B"), p.id)
        }
        assertEquals(DeviceKind.BAND, r.SMART_BAND_9_PRO.kind)
        assertEquals(DeviceKind.WATCH, r.REDMI_WATCH_4.kind)
        assertEquals(ScreenShape.ROUND, r.XIAOMI_WATCH_S5.screenShape)
        assertEquals(ScreenSize(480, 480), r.XIAOMI_WATCH_S5.screen)
        assertEquals(true, r.REDMI_WATCH_6.hasGps)
        assertEquals(false, r.REDMI_WATCH_5_ACTIVE.hasGps)
        assertNull(r.REDMI_WATCH_MOVE.hasGps)
    }

    @Test
    fun `ids are unique`() {
        assertEquals(r.all.size, r.all.map { it.id }.toSet().size)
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
        // A band that logged in speaks the protocol, whatever its name says.
        assertEquals(r.UNRECOGNISED, r.identify("M9999X1", "Xiaomi Smart Band 9 Active 0A0B"))
        assertEquals(r.UNRECOGNISED, r.identify(null, "Xiaomi Smart Band 12 0A0B"))
        assertEquals(r.UNRECOGNISED, r.identify(null, "Redmi Watch 9"))
        assertEquals(r.REDMI_WATCH_6, r.identify(null, "Redmi Watch 6"))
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
    fun `pick order puts tested first, then reported, then untested, then unsupported, then the rest`() {
        val sorted = listOf(null, r.XIAOMI_WATCH_5, r.UNRECOGNISED, r.SMART_BAND_9, r.SMART_BAND_10).sortedBy(r::pickOrder)
        assertEquals(listOf(r.SMART_BAND_10, r.SMART_BAND_9, r.UNRECOGNISED, r.XIAOMI_WATCH_5, null), sorted)
        assertEquals(r.pickOrder(r.UNRECOGNISED), r.pickOrder(r.REDMI_WATCH_4))
    }
}
