package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.devices.FeatureKeys
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BandCapabilitiesTest {
    @Test
    fun `each gated feature has its bit`() {
        assertEquals(
            mapOf(
                "setting_wear_mode" to 0x400L,
                "vibration_patterns" to 0x800L,
                "setting_vitality_reminder" to 0x1000L,
                "setting_goal_alert" to 0x2000L,
                "setting_always_on_display" to 0x10000L,
            ),
            BandCapabilities.FEATURE_BITS,
        )
    }

    @Test
    fun `the test Band 10 word rules nothing out`() {
        // 0xf7efff3f has every gated bit set, AOD included, though the band refuses AOD: set bits are only a hint.
        assertEquals(emptySet(), BandCapabilities(0xf7efff3fL).rulesOut())
    }

    @Test
    fun `a clear bit rules its feature out`() {
        val word = 0xf7efff3fL and 0x400L.inv() and 0x10000L.inv()
        assertEquals(
            setOf(FeatureKeys.setting(SettingKind.WEAR_MODE), FeatureKeys.setting(SettingKind.ALWAYS_ON_DISPLAY)),
            BandCapabilities(word).rulesOut(),
        )
        assertEquals(BandCapabilities.FEATURE_BITS.keys, BandCapabilities(0).rulesOut())
        assertTrue(BandCapabilities(0x2000).rulesOut().none { it == FeatureKeys.setting(SettingKind.GOAL_ALERT) })
    }

    @Test
    fun `wear mode stays with the necklace bit of the third word when the first word's bit is clear`() {
        val noWearBit = 0xf7efff3fL and 0x400L.inv()
        val wearKey = FeatureKeys.setting(SettingKind.WEAR_MODE)
        assertTrue(wearKey in BandCapabilities(noWearBit).rulesOut())
        assertTrue(wearKey in BandCapabilities(noWearBit, v2 = 0, v3 = 0).rulesOut())
        val necklace = BandCapabilities(noWearBit, v2 = 0, v3 = BandCapabilities.V3_NECKLACE_MODE)
        assertFalse(wearKey in necklace.rulesOut())
        assertTrue(necklace.wearMode)
        assertTrue(necklace.necklaceMode)
        assertFalse(BandCapabilities(0xf7efff3fL).necklaceMode)
        assertTrue(BandCapabilities(0xf7efff3fL).wearMode)
    }

    @Test
    fun `prints every word the band sent, the third as unsigned`() {
        assertEquals("0xf7efff3f", BandCapabilities(0xf7efff3fL).toString())
        assertEquals("0xf7efff3f, v2 0x5, v3 0x8000000004000000", BandCapabilities(0xf7efff3fL, 5, 0x8000_0000_0400_0000UL.toLong()).toString())
    }
}
