package club.touchtech.openmemeband.protocol.keyimport

import club.touchtech.openmemeband.protocol.devices.DeviceRegistry
import kotlin.test.Test
import kotlin.test.assertEquals

/** Synthetic log lines in the shape Mi Fitness writes (no real keys). */
class MiFitnessLogsTest {
    private val bandKey = "00112233445566778899aabbccddeeff"
    private val otherKey = "ffeeddccbbaa99887766554433221100"

    private fun device(key: String, name: String, model: String, mac: String) =
        """{"alias": "", "detail": {"authKey": null, "beaconKey": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", "encryptKey": "$key", """ +
            """"irqKey": "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb", "mac": "$mac", "macAddress": null, "sn": "63269/DY**********65", """ +
            """"token": "cccccccccccccccccccccccccccccccc"}, "model": "$model", "name": "$name"}"""

    @Test
    fun `finds the band's encryptKey with its name, model and masked mac`() {
        val logs = MiFitnessLogs()
        logs.scanLine("""2026-11-13 21:50 I DeviceList {"alias": null, "deviceInfo": {"battery": 39}, "device": ${device(bandKey, "Xiaomi Smart Band 10   ", "miwear.watch.o66gl", "4A:81")}}""")

        val found = logs.results().single()
        assertEquals(bandKey, found.key.toHex())
        assertEquals("Xiaomi Smart Band 10   ", found.name)
        assertEquals("miwear.watch.o66gl", found.model)
        assertEquals("4A:81", found.maskedMac)
        assertEquals(DeviceRegistry.SMART_BAND_10, found.profile)
    }

    @Test
    fun `keeps devices on one line apart and lists the band first`() {
        val logs = MiFitnessLogs()
        logs.scanLine("[" + device(otherKey, "Redmi Watch 5", "miwear.watch.x1", "11:22") + ", " +
            device(bandKey, "Xiaomi Smart Band 10", "miwear.watch.o66gl", "4A:81") + "]")
        // The same band seen again in a later dump doesn't duplicate it.
        logs.scanLine(device(bandKey, "Xiaomi Smart Band 10", "miwear.watch.o66gl", "4A:81"))

        val results = logs.results()
        assertEquals(listOf(bandKey, otherKey), results.map { it.key.toHex() })
        assertEquals("4A:81", results[0].maskedMac)
        assertEquals("Redmi Watch 5", results[1].name)
        assertEquals("11:22", results[1].maskedMac)
    }

    @Test
    fun `lists the tested band, then bands reported to work, then the rest`() {
        val thirdKey = "0123456789abcdef0123456789abcdef"
        val logs = MiFitnessLogs()
        logs.scanLine(device(otherKey, "Redmi Watch 5", "miwear.watch.x1", "11:22"))
        logs.scanLine(device(thirdKey, "Xiaomi Smart Band 9", "miwear.watch.x2", "33:44"))
        logs.scanLine(device(bandKey, "Xiaomi Smart Band 10", "miwear.watch.o66gl", "4A:81"))
        assertEquals(listOf(bandKey, thirdKey, otherKey), logs.results().map { it.key.toHex() })
    }

    @Test
    fun `reads the key=value log style and ignores authKey and short values`() {
        val logs = MiFitnessLogs()
        logs.scanLine("BindInfo{mac=4A:81, model=miwear.watch.o66gl, name=Band10, encryptKey=$bandKey}")
        logs.scanLine("""{"authKey": "$otherKey", "encryptKey": "abc"}""")
        assertEquals(listOf(bandKey), logs.results().map { it.key.toHex() })
        assertEquals("miwear.watch.o66gl", logs.results()[0].model)
    }

    @Test
    fun `knows a renamed or plainly named device by its model id`() {
        val logs = MiFitnessLogs()
        logs.scanLine("BindInfo{mac=4A:81, model=miwear.watch.o66gl, name=Band10, encryptKey=$bandKey}")
        assertEquals(DeviceRegistry.SMART_BAND_10, logs.results().single().profile)
        // Both Watch S5 sizes advertise the same name; the model id tells them apart.
        val s5 = FoundKey(logs.results().single().key, "Xiaomi Watch S5", "miwear.watch.p62g", "")
        assertEquals(DeviceRegistry.XIAOMI_WATCH_S5_46MM, s5.profile)
        // An unknown model id falls back to the name.
        assertEquals(DeviceRegistry.SMART_BAND_9, s5.copy(name = "Xiaomi Smart Band 9", model = "miwear.watch.x2").profile)
        assertEquals(null, s5.copy(name = "Band", model = "").profile)
    }
}
