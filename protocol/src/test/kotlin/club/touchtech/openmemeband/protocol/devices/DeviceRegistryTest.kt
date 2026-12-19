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
            setOf("setting_always_on_display", "setting_raise_to_wake", "setting_sleep_mode", "sos", "camera_remote", "setting_night_mode"),
            p.neverOffers,
        )
        assertEquals("setting_always_on_display", FeatureKeys.setting(SettingKind.ALWAYS_ON_DISPLAY))
        assertFalse(p.bandAppsFail)
        assertEquals("band-212x520", p.faceTarget)
    }

    @Test
    fun `each device hides what its model's feature list leaves out`() {
        val rtw = FeatureKeys.setting(SettingKind.RAISE_TO_WAKE)
        val sleep = FeatureKeys.setting(SettingKind.SLEEP_MODE)
        val night = FeatureKeys.setting(SettingKind.NIGHT_MODE)
        val sos = FeatureKeys.SOS
        val camera = FeatureKeys.CAMERA_REMOTE
        val clocks = FeatureKeys.WORLD_CLOCKS
        val expected = mapOf(
            r.SMART_BAND_9 to setOf(rtw, night, sos, camera),
            r.SMART_BAND_10_PRO to setOf(rtw, sleep, night, sos, camera),
            r.SMART_BAND_11 to setOf(rtw, sleep, night, sos, camera),
            r.REDMI_WATCH_5_LITE to setOf(rtw, camera),
            r.SMART_BAND_8_PRO to setOf(rtw, night, sos, camera),
            r.SMART_BAND_9_PRO to setOf(rtw, night, sos, camera),
            r.REDMI_WATCH_3 to setOf(rtw, camera, clocks),
            r.REDMI_WATCH_3_ACTIVE to setOf(rtw, night, camera, clocks),
            r.REDMI_WATCH_4 to setOf(rtw, night, camera),
            r.REDMI_WATCH_5 to setOf(rtw, night, camera),
            r.REDMI_WATCH_5_ACTIVE to setOf(rtw, camera),
            r.REDMI_WATCH_6 to setOf(rtw, sleep, night, camera),
            r.REDMI_WATCH_6_ACTIVE to setOf(rtw, sleep, camera),
            r.REDMI_WATCH_6_LITE to setOf(rtw, sleep, camera),
            r.REDMI_WATCH_MOVE to emptySet(),
            r.XIAOMI_WATCH_S1 to setOf(night, camera, clocks),
            r.XIAOMI_WATCH_S1_ACTIVE to setOf(night, camera, clocks),
            r.XIAOMI_WATCH_S1_PRO to setOf(rtw, night, camera, clocks),
            r.XIAOMI_WATCH_S3 to setOf(rtw, night, camera),
            r.XIAOMI_WATCH_S4 to setOf(rtw, night, camera),
            r.XIAOMI_WATCH_S4_41MM to setOf(rtw, sleep, night, camera),
            r.XIAOMI_WATCH_S5 to setOf(rtw, sleep, night, camera),
            r.XIAOMI_WATCH_S5_41MM to setOf(rtw, sleep, night, camera),
            r.XIAOMI_WATCH_S5_46MM to setOf(rtw, sleep, night, camera),
        )
        // Every device that can connect, apart from the tested Band 10, is listed above.
        assertEquals(
            r.all.filter { it.unsupported == null && it != r.SMART_BAND_10 }.toSet(),
            expected.keys,
        )
        expected.forEach { (p, never) -> assertEquals(never, p.neverOffers, p.id) }
    }

    @Test
    fun `faces are built per screen, and only some devices have a face build`() {
        val expected = mapOf(
            r.SMART_BAND_10 to "band-212x520",
            r.SMART_BAND_11 to "band-212x520",
            r.SMART_BAND_9 to "band-192x490",
            r.SMART_BAND_9_PRO to "band-336x480",
            r.SMART_BAND_10_PRO to "band-336x480",
            r.REDMI_WATCH_5 to "watch-432x514",
            r.REDMI_WATCH_6 to "watch-432x514",
        )
        for (p in r.all + r.UNRECOGNISED) assertEquals(expected[p], p.faceTarget, p.id)
        // A face build fits the screen it's made for.
        for ((p, target) in expected) {
            val screen = checkNotNull(p.screen)
            assertTrue(target.endsWith("-${screen.widthPx}x${screen.heightPx}"), p.id)
        }
        // Same screen as the Redmi Watch 4, but it takes pictures in another format.
        assertEquals(r.REDMI_WATCH_4.screen, r.REDMI_WATCH_6_ACTIVE.screen)
        assertNull(r.REDMI_WATCH_6_ACTIVE.faceTarget)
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
        assertEquals(r.REDMI_WATCH_6, r.byName("REDMI Watch 6 1A2B"))
        assertEquals(r.REDMI_WATCH_6_LITE, r.byName("Redmi Watch 6 Lite 1A2B"))
        assertEquals(r.REDMI_WATCH_6_LITE, r.byName("REDMI Watch 6 Lite 1A2B"))
        assertEquals(r.REDMI_SMART_BAND_PRO, r.byName("Redmi Band Pro 1A2B"))
        assertEquals(r.REDMI_SMART_BAND_2, r.byName("Redmi Smart Band 2 1A2B"))
        assertEquals(r.XIAOMI_WATCH_S3, r.byName("Xiaomi Watch S3 eSIM 1A2B"))
        assertEquals(r.XIAOMI_WATCH_S4, r.byName("Xiaomi Watch S4 eSIM 1A2B"))
        assertEquals(r.XIAOMI_WATCH_S4_41MM, r.byName("Xiaomi Watch S4 41mm 1A2B"))
        assertEquals(r.XIAOMI_WATCH_S5_41MM, r.byName("Xiaomi Watch S5 41mm 1A2B"))
        assertEquals(r.XIAOMI_WATCH_S5_46MM, r.byName("Xiaomi Watch S5 46mm 1A2B"))
        assertEquals(r.POCO_WATCH, r.byName("POCO Watch 1A2B"))
        assertEquals(r.MI_WATCH, r.byName("Mi ColorS 1A2B"))
        assertEquals(r.MI_WATCH_LITE, r.byName("Mi Watch Lite 1A2B"))
        assertEquals(r.MI_SMART_BAND_4C, r.byName("Mi Smart Band 4C 1A2B"))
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
        assertEquals(r.XIAOMI_WATCH_S5_46MM, r.byName("Xiaomi Watch S5 46mm 1A2B"))
        assertNull(r.byName("Xiaomi Watch 5 Pro 1A2B"))
        assertNull(r.byName("Xiaomi Watch 5 Lite"))
        assertNull(r.byName("Xiaomi Watch 50"))
        // Still a Xiaomi wearable, just not one the registry knows.
        assertEquals(r.UNRECOGNISED, r.identify(null, "Xiaomi Watch 5 Pro 1A2B"))
        // It may also advertise its short name.
        assertEquals(r.XIAOMI_WATCH_5, r.byName("o61w"))
        assertEquals(r.XIAOMI_WATCH_5, r.identify(null, "O61W 1A2B"))
    }

    @Test
    fun `the Xiaomi Watch 5 pairs without a Xiaomi account, and the Watch 2s run Wear OS`() {
        assertEquals(Unsupported.LOCAL_PAIRING, r.XIAOMI_WATCH_5.unsupported)
        assertEquals(Unsupported.WEAR_OS, r.XIAOMI_WATCH_2.unsupported)
        assertEquals(Unsupported.WEAR_OS, r.XIAOMI_WATCH_2_PRO.unsupported)
        assertEquals(listOf(r.XIAOMI_WATCH_5), r.all.filter { it.unsupported == Unsupported.LOCAL_PAIRING })
    }

    @Test
    fun `only the older models take the old language codes`() {
        val legacy = listOf(
            r.REDMI_WATCH_5_LITE, r.SMART_BAND_8_PRO, r.REDMI_WATCH_4, r.REDMI_WATCH_5_ACTIVE, r.XIAOMI_WATCH_S3,
            r.SMART_BAND_7_PRO, r.SMART_BAND_8, r.XIAOMI_WATCH_2, r.XIAOMI_WATCH_2_PRO,
        )
        assertEquals(legacy, r.all.filter { it.legacyLanguageCodes })
        assertFalse(r.SMART_BAND_10.legacyLanguageCodes)
        assertFalse(r.REDMI_WATCH_5.legacyLanguageCodes)
        assertFalse(r.UNRECOGNISED.legacyLanguageCodes)
    }

    @Test
    fun `devices that can't work with the app say why`() {
        val leOnly = listOf(
            r.MI_SMART_BAND_5, r.MI_SMART_BAND_6, r.SMART_BAND_7, r.SMART_BAND_7_PRO, r.SMART_BAND_8, r.SMART_BAND_8_ACTIVE, r.SMART_BAND_9_ACTIVE, r.SMART_BAND_11_ACTIVE,
            r.MI_SMART_BAND_4C, r.REDMI_SMART_BAND_2, r.REDMI_SMART_BAND_PRO, r.REDMI_WATCH_2, r.REDMI_WATCH_2_LITE,
            r.POCO_WATCH, r.MI_WATCH_LITE, r.MI_WATCH,
        )
        val wearOs = listOf(r.XIAOMI_WATCH_2, r.XIAOMI_WATCH_2_PRO)
        val localPairing = listOf(r.XIAOMI_WATCH_5)
        leOnly.forEach { assertEquals(Unsupported.BLUETOOTH_LE_ONLY, it.unsupported, it.id) }
        wearOs.forEach { assertEquals(Unsupported.WEAR_OS, it.unsupported, it.id) }
        localPairing.forEach { assertEquals(Unsupported.LOCAL_PAIRING, it.unsupported, it.id) }
        for (p in leOnly + wearOs + localPairing) {
            assertEquals(SupportTier.UNKNOWN, p.tier, p.id)
            assertFalse(p.isRecognised, p.id)
            assertTrue(p in r.all, p.id)
            assertTrue(p.neverOffers.isEmpty(), p.id)
            assertNull(p.faceTarget, p.id)
        }
        // Everything else has no known reason not to work.
        assertEquals(leOnly + wearOs + localPairing, r.all.filter { it.unsupported != null })
        assertNull(r.UNRECOGNISED.unsupported)
        // Screens are known for most of them.
        assertEquals(ScreenSize(192, 490), r.SMART_BAND_8.screen)
        assertEquals(ScreenShape.CAPSULE, r.SMART_BAND_8.screenShape)
        assertEquals(ScreenSize(128, 220), r.MI_SMART_BAND_4C.screen)
        assertEquals(ScreenShape.RECTANGLE, r.MI_WATCH_LITE.screenShape)
        assertEquals(ScreenShape.ROUND, r.MI_WATCH.screenShape)
        assertNull(r.REDMI_WATCH_2.screen)
        // Disputed, so not in the registry.
        assertEquals(r.UNRECOGNISED, r.identify(null, "Redmi Smart Band 3 1A2B"))
    }

    @Test
    fun `community-tested profiles carry their specs but no model codes yet`() {
        val community = listOf(r.SMART_BAND_9, r.SMART_BAND_10_PRO, r.SMART_BAND_11, r.REDMI_WATCH_5_LITE)
        assertEquals(community, r.all.filter { it.tier == SupportTier.COMMUNITY_TESTED })
        for (p in community) {
            assertTrue(p.modelCodePrefixes.isEmpty(), p.id)
            assertTrue(p.isRecognised, p.id)
            assertNotNull(p.screen, p.id)
            assertNotNull(p.screenShape, p.id)
            assertNotNull(p.hasGps, p.id)
        }
        assertEquals(ScreenSize(192, 490), r.SMART_BAND_9.screen)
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
        assertEquals(20, untested.size)
        for (p in untested) {
            assertFalse(p.isRecognised, p.id)
            assertNotNull(p.kind, p.id)
            // Only the Watch S5 by name has no single screen size: it is either size.
            if (p != r.XIAOMI_WATCH_S5) assertNotNull(p.screen, p.id)
            assertNotNull(p.screenAspect, p.id)
            assertNotNull(p.screenShape, p.id)
            assertTrue(p.modelCodePrefixes.isEmpty(), p.id)
            assertEquals(p, r.byName(p.retailName + " 1A2B"), p.id)
        }
        assertEquals(DeviceKind.BAND, r.SMART_BAND_9_PRO.kind)
        assertEquals(DeviceKind.WATCH, r.REDMI_WATCH_4.kind)
        assertEquals(ScreenShape.ROUND, r.XIAOMI_WATCH_S5_46MM.screenShape)
        assertEquals(ScreenSize(480, 480), r.XIAOMI_WATCH_S5_46MM.screen)
        assertEquals(ScreenSize(466, 466), r.XIAOMI_WATCH_S5_41MM.screen)
        assertEquals(ScreenSize(466, 466), r.XIAOMI_WATCH_S4_41MM.screen)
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

    @Test
    fun `the Band 7 and older Mi Bands are Bluetooth LE only, by any name they advertise`() {
        assertEquals(r.SMART_BAND_7, r.identify(null, "Xiaomi Smart Band 7 A2CF"))
        assertEquals(r.SMART_BAND_7, r.identify(null, "L66 A2CF"))
        assertEquals(r.SMART_BAND_7_PRO, r.identify(null, "Xiaomi Smart Band 7 Pro A2CF"))
        assertEquals(r.MI_SMART_BAND_6, r.identify(null, "Mi Smart Band 6 A2CF"))
        assertEquals(r.MI_SMART_BAND_6, r.identify(null, "Pangu"))
        assertEquals(r.MI_SMART_BAND_5, r.identify(null, "Mi Smart Band 5 A2CF"))
        assertEquals(r.MI_SMART_BAND_5, r.identify(null, "Kongming"))
        for (p in listOf(r.SMART_BAND_7, r.SMART_BAND_7_PRO, r.MI_SMART_BAND_6, r.MI_SMART_BAND_5)) {
            assertEquals(Unsupported.BLUETOOTH_LE_ONLY, p.unsupported, p.id)
            assertEquals(DeviceKind.BAND, p.kind, p.id)
        }
        // Not to be confused with the bands that can connect.
        assertNull(r.byName("Mi Smart Band 60"))
        assertNull(r.byName("L660"))
    }

    @Test
    fun `the Watch 2 Pro is known by its model number names too, but a bare Xiaomi name is not`() {
        assertEquals(r.XIAOMI_WATCH_2_PRO, r.identify(null, "M2233W1 9339"))
        assertEquals(r.XIAOMI_WATCH_2_PRO, r.identify(null, "M2234W1 9339"))
        assertEquals(r.XIAOMI_WATCH_2_PRO, r.identify(null, "Xiaomi Watch 2 Pro 9339"))
        assertEquals(Unsupported.WEAR_OS, r.identify(null, "M2233W1")?.unsupported)
        assertEquals(r.XIAOMI_WATCH_2, r.identify(null, "Xiaomi Watch 2 9339"))
        // Any Xiaomi name stays a candidate that can be picked: never taken for an unsupported device.
        assertEquals(r.UNRECOGNISED, r.identify(null, "xiaomi 9339"))
        assertEquals(r.UNRECOGNISED, r.identify(null, "Xiaomi"))
        assertNull(r.byName("Xiaomi 9339"))
        assertNull(r.byName("Xiaomi Watch"))
    }

    @Test
    fun `names that start like a known device's but belong to another are not that device`() {
        // A Band 11 Pro is not the capsule-screen Band 11.
        assertNull(r.byName("Xiaomi Smart Band 11 Pro 1A2B"))
        assertEquals(r.UNRECOGNISED, r.identify(null, "Xiaomi Smart Band 11 Pro 1A2B"))
        assertEquals(r.SMART_BAND_11, r.byName("Xiaomi Smart Band 11 1A2B"))
        assertEquals(r.SMART_BAND_11_ACTIVE, r.byName("Xiaomi Smart Band 11 Active 1A2B"))
        // The S4 Sport is not the S4.
        assertNull(r.byName("Xiaomi Watch S4 Sport 1A2B"))
        assertEquals(r.UNRECOGNISED, r.identify(null, "Xiaomi Watch S4 Sport 1A2B"))
        assertEquals(r.XIAOMI_WATCH_S4, r.byName("Xiaomi Watch S4 1A2B"))
        // The Mi Watch Color 2 is not the Mi Watch, so it isn't blocked as Bluetooth LE only.
        assertNull(r.byName("Mi Watch Color 2 1A2B"))
        assertNull(r.byName("Mi Watch Revolve 1A2B"))
        assertEquals(r.MI_WATCH, r.byName("Mi Watch 1A2B"))
        assertEquals(r.MI_WATCH_LITE, r.byName("Mi Watch Lite 1A2B"))
    }

    @Test
    fun `the Watch S5's plain name is a round watch of either size`() {
        val s5 = r.identify(null, "Xiaomi Watch S5 1A2B")
        assertEquals(r.XIAOMI_WATCH_S5, s5)
        assertEquals(DeviceKind.WATCH, s5?.kind)
        assertEquals(ScreenShape.ROUND, s5?.screenShape)
        assertNull(s5?.screen)
        assertEquals(1f, s5?.screenAspect)
        assertEquals(r.XIAOMI_WATCH_S5_41MM, r.byName("Xiaomi Watch S5 41mm 1A2B"))
        assertEquals(r.XIAOMI_WATCH_S5_46MM, r.byName("Xiaomi Watch S5 46mm 1A2B"))
        assertEquals(r.XIAOMI_WATCH_S5_41MM, r.byMiFitnessModel("miwear.watch.q63gl"))
        assertEquals(r.XIAOMI_WATCH_S5_46MM, r.byMiFitnessModel("miwear.watch.p62g"))
    }

    @Test
    fun `a device found only by its name gives its retail name, kind and screen`() {
        // What the Band tab, face thumbnails and exports use for a band with no known model code.
        val watch = r.known("M2352W1", "Redmi Watch 5 Lite 1A2B")
        assertEquals(r.REDMI_WATCH_5_LITE, watch)
        assertEquals(DeviceKind.WATCH, watch?.kind)
        assertEquals(410f / 502f, watch?.screenAspect)
        val round = r.known(null, "Xiaomi Watch S4 1A2B")
        assertEquals(1f, round?.screenAspect)
        assertEquals(r.SMART_BAND_10, r.known("M2459B1", null))
        // Unrecognised is no name to show: the caller falls back to the raw code.
        assertNull(r.known("M9999X1", null))
        assertNull(r.known(null, "Xiaomi Smart Band 12 1A2B"))
        assertNull(r.known(null, "Pixel Buds Pro"))
        assertNull(r.UNRECOGNISED.screenAspect)
    }

    @Test
    fun `Mi Fitness model ids match a whole id and belong to one device each`() {
        assertEquals(r.SMART_BAND_10, r.byMiFitnessModel("miwear.watch.o66gl"))
        assertEquals(r.SMART_BAND_10, r.byMiFitnessModel(" MIWEAR.WATCH.O66GLT "))
        assertEquals(r.SMART_BAND_11, r.byMiFitnessModel("miwear.watch.q66glu"))
        assertEquals(r.SMART_BAND_7, r.byMiFitnessModel("hmpace.watch.v7nfc"))
        assertEquals(r.XIAOMI_WATCH_2_PRO, r.byMiFitnessModel("mijia.watch.m61twl"))
        assertNull(r.byMiFitnessModel("miwear.watch.o66"))
        assertNull(r.byMiFitnessModel(""))
        assertNull(r.byMiFitnessModel(null))
        val ids = r.all.flatMap { it.miFitnessModels.map(String::lowercase) }
        assertEquals(ids.size, ids.toSet().size)
    }
}
