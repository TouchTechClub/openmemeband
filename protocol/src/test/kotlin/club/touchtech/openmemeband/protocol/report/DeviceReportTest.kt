package club.touchtech.openmemeband.protocol.report

import club.touchtech.openmemeband.protocol.devices.FeatureKeys
import club.touchtech.openmemeband.protocol.features.SettingKind
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DeviceReportTest {
    // Made-up values throughout.
    private val connected = DeviceReportInput(
        appVersion = "0.0.24 (25)",
        phone = "Example Phone 1, Android 16 (API 36)",
        link = "connected",
        bluetoothName = "Xiaomi Smart Band 10 A1B2",
        modelCode = Seen("M2459B1", live = true),
        firmware = Seen("3.2.7", live = true),
        capabilities = Seen(0xf7efff3fL, live = true),
        capabilitiesV2 = null,
        capabilitiesV3 = null,
        featureAnswers = mapOf(FeatureKeys.setting(SettingKind.HEART_RATE) to true, FeatureKeys.setting(SettingKind.GOAL_ALERT) to false),
        activityFiles = listOf(
            ActivityFileStats(type = 0, subtype = 0, detail = 0, version = 4, files = 30, parsed = 30, noParser = 0, failed = 0, waiting = 0),
            ActivityFileStats(type = 0, subtype = 9, detail = 0, version = 1, files = 2, parsed = 0, noParser = 2, failed = 0, waiting = 0),
        ),
        faces = ItemCount(9, 5),
        bandApps = ItemCount(6, 2),
        ownBandApps = listOf("nav v8"),
    )

    @Test
    fun `a connected Band 10 resolves to the tested profile with live values`() {
        val text = DeviceReport.format(connected)
        assertTrue("| Model code | M2459B1 |" in text)
        assertTrue("| Firmware | 3.2.7 |" in text)
        assertTrue("`smart_band_10` (Xiaomi Smart Band 10), matched by model code" in text)
        assertTrue("| Support tier | Tested |" in text)
        assertTrue("| Capabilities | 0xf7efff3f |" in text)
        assertTrue("| Capabilities v2 | not sent |" in text)
        assertTrue("| Capabilities v3 | not sent |" in text)
        assertTrue("| 0/0/0 | daily details | 4 | 30 | 30 | 0 | 0 | 0 |" in text)
        assertTrue("| 0/9/0 | other | 1 | 2 | 0 | 2 | 0 | 0 |" in text)
        assertTrue("- Watch faces: 9 (5 removable)" in text)
        assertTrue("- OpenMemeBand band apps: nav v8" in text)
        assertFalse("Not known" in text)
        assertFalse("last seen" in text)
        // The Band 10's registry entry is complete.
        assertFalse("Not yet in the registry" in text)
    }

    @Test
    fun `the third capability word is printed in full, unsigned`() {
        val text = DeviceReport.format(
            connected.copy(
                capabilitiesV2 = Seen(0x5L, live = true),
                capabilitiesV3 = Seen(0x8000_0000_0400_0000UL.toLong(), live = false, on = LocalDate.of(2026, 12, 1)),
            ),
        )
        assertTrue("| Capabilities v2 | 0x5 |" in text)
        assertTrue("| Capabilities v3 | 0x8000000004000000 _(last seen 2026-12-01)_ |" in text)
    }

    @Test
    fun `feature answers cover every key and tell the registry's never-offered apart`() {
        val text = DeviceReport.format(connected)
        assertTrue("| `setting_heart_rate` | offered |" in text)
        assertTrue("| `setting_goal_alert` | not offered (refused or no answer) |" in text)
        assertTrue("| `setting_stress` | never answered |" in text)
        assertTrue("| `sos` | not offered (known for this model, not asked) |" in text)
        DeviceReport.featureKeys.forEach { assertTrue("| `$it` |" in text, it) }
    }

    @Test
    fun `offline values are marked stale and missing ones listed`() {
        val text = DeviceReport.format(
            connected.copy(
                link = "waiting (cant_reach)",
                modelCode = null,
                firmware = Seen("1.0.5", live = false, on = LocalDate.of(2026, 12, 1)),
                capabilities = null,
                bluetoothName = "Xiaomi Smart Band 9 C3D4",
                faces = null,
                bandApps = null,
                ownBandApps = null,
                activityFiles = emptyList(),
            ),
        )
        assertTrue("| Firmware | 1.0.5 _(last seen 2026-12-01)_ |" in text)
        assertTrue("| Model code | _not known_ |" in text)
        assertTrue("`smart_band_9` (Xiaomi Smart Band 9), matched by name" in text)
        assertTrue("| Support tier | Community-tested |" in text)
        assertTrue("**Not known:** model code, capabilities, watch faces, band apps." in text)
        assertTrue("Values marked _last seen_" in text)
        assertTrue("None yet." in text)
        assertTrue("**Not yet in the registry for this device:** model code." in text)
        assertFalse("Not supported" in text)
    }

    @Test
    fun `an unknown Xiaomi wearable is reported as untested`() {
        val text = DeviceReport.format(connected.copy(modelCode = Seen("M9999X1", live = true), bluetoothName = "Xiaomi Watch Example 1F2E"))
        assertTrue("`unrecognised` (Xiaomi wearable), not in the registry" in text)
        assertTrue("| Support tier | Untested |" in text)
        // Nothing is known for it, so nothing is never-offered either.
        assertTrue("| `sos` | never answered |" in text)
    }

    @Test
    fun `an untested device in the registry lists what a report would add`() {
        val text = DeviceReport.format(connected.copy(modelCode = null, bluetoothName = "Redmi Watch 6 Active 1F2E"))
        assertTrue("`redmi_watch_6_active` (Redmi Watch 6 Active), matched by name" in text)
        assertTrue("| Support tier | Untested |" in text)
        assertTrue("**Not yet in the registry for this device:** model code, GPS." in text)
        // Its model's feature list has no raise to wake, so it isn't asked for.
        assertTrue("| `setting_raise_to_wake` | not offered (known for this model, not asked) |" in text)
        assertTrue("| `sos` | never answered |" in text)
    }

    @Test
    fun `a device that can't work with the app says why, and asks for nothing more`() {
        val ble = DeviceReport.format(connected.copy(modelCode = null, bluetoothName = "Xiaomi Band 9 Active 1F2E"))
        assertTrue("`smart_band_9_active` (Xiaomi Smart Band 9 Active), matched by name" in ble)
        assertTrue("| Not supported | Bluetooth LE only |" in ble)
        assertFalse("Not yet in the registry" in ble)
        val wearOs = DeviceReport.format(connected.copy(modelCode = null, bluetoothName = "Xiaomi Watch 2 Pro 1F2E"))
        assertTrue("| Not supported | Wear OS |" in wearOs)
        val localPairing = DeviceReport.format(connected.copy(modelCode = null, bluetoothName = "Xiaomi Watch 5 1F2E"))
        assertTrue("| Not supported | Pairs without a Xiaomi account |" in localPairing)
    }

    @Test
    fun `the name's address tail is hidden and nothing address-shaped survives`() {
        assertEquals("Xiaomi Smart Band 10 XXXX", DeviceReport.maskName("Xiaomi Smart Band 10 A1B2"))
        assertEquals("Xiaomi Smart Band 10", DeviceReport.maskName("Xiaomi Smart Band 10"))
        assertEquals("Redmi Watch 5 Lite (XXXX)", DeviceReport.maskName("Redmi Watch 5 Lite (9f0c)"))
        val text = DeviceReport.format(connected.copy(firmware = Seen("AA:BB:CC:DD:EE:FF", live = true)))
        assertFalse("A1B2" in text)
        assertFalse("AA:BB" in text)
        assertTrue("XX:XX:XX:XX:XX:XX" in text)
    }

    @Test
    fun `a pipe in a value doesn't break the table`() {
        val text = DeviceReport.format(connected.copy(firmware = Seen("1.0|beta", live = true)))
        assertTrue("| Firmware | 1.0\\|beta |" in text)
    }
}
