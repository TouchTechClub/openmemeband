package club.touchtech.openmemeband.protocol.keyimport

import club.touchtech.openmemeband.protocol.devices.DeviceRegistry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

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

    private val keyA = "a".repeat(32)
    private val keyB = "b".repeat(32)
    private val keyC = "c".repeat(32)

    private fun keyOf(results: List<FoundKey>, hex: String) = results.single { it.key.toHex() == hex }

    @Test
    fun `fields before the key are read from its own record, not the next one`() {
        val logs = MiFitnessLogs()
        logs.scanLine(
            "BindInfo{mac=11:22, model=miwear.watch.o66gl, name=Alpha, encryptKey=$keyA}, " +
                "BindInfo{mac=C3:07, model=miwear.watch.q66gl, name=Beta, encryptKey=$keyB}, " +
                "BindInfo{mac=33:44, model=miwear.watch.q66gl, name=Gamma, encryptKey=$keyC}",
        )
        val results = logs.results()
        assertEquals(listOf("11:22", "C3:07", "33:44"), listOf(keyA, keyB, keyC).map { keyOf(results, it).maskedMac })
        assertEquals(listOf("Alpha", "Beta", "Gamma"), listOf(keyA, keyB, keyC).map { keyOf(results, it).name })
        assertEquals(keyB, KeyPick.forBand(results, "AA:BB:CC:DD:C3:07", "Xiaomi Smart Band 11 C307")?.key?.toHex())
        assertEquals(keyC, KeyPick.forBand(results, "AA:BB:CC:DD:33:44", "Xiaomi Smart Band 11 3344")?.key?.toHex())
        assertEquals(keyA, KeyPick.forBand(results, "AA:BB:CC:DD:11:22", "Xiaomi Smart Band 10 1122")?.key?.toHex())
    }

    @Test
    fun `a field missing from one record isn't borrowed from the next`() {
        val noMac = """{"detail": {"encryptKey": "$keyA", "mac": null}, "name": "Xiaomi Smart Band 11"}"""
        val full = """{"model": "miwear.watch.q66gl", "detail": {"mac": "C3:07", "encryptKey": "$keyB"}, "name": "Xiaomi Smart Band 11"}"""
        val logs = MiFitnessLogs()
        logs.scanLine("[$noMac, $full]")
        val results = logs.results()
        val a = keyOf(results, keyA)
        assertEquals("", a.maskedMac)
        assertEquals("", a.model)
        assertEquals("Xiaomi Smart Band 11", a.name)
        assertEquals("C3:07", keyOf(results, keyB).maskedMac)
        assertEquals("miwear.watch.q66gl", keyOf(results, keyB).model)
        // The band with the full record's mac gets its key; any other Band 11 has to choose.
        assertEquals(keyB, KeyPick.forBand(results, "AA:BB:CC:DD:C3:07", "Xiaomi Smart Band 11")?.key?.toHex())
        assertNull(KeyPick.forBand(results, "AA:BB:CC:DD:5E:19", "Xiaomi Smart Band 11"))
    }

    @Test
    fun `fields in nested objects of a record or in a sibling object don't count`() {
        val line = """{"deviceInfo": {"mac": "99:99", "model": "miwear.watch.o66gl"}, "device": """ +
            """{"detail": {"encryptKey": "$keyA"}, "extra": {"mac": "88:88"}, "name": "Xiaomi Smart Band 11"}}"""
        val logs = MiFitnessLogs()
        logs.scanLine(line)
        val found = logs.results().single()
        assertEquals("", found.maskedMac)
        assertEquals("", found.model)
        assertTrue(found.certain)
        assertNull(KeyPick.forBand(logs.results(), "AA:BB:CC:DD:99:99", "Xiaomi Smart Band 10"))
    }

    @Test
    fun `a cut-off line still reads the record that was open`() {
        val logs = MiFitnessLogs()
        logs.scanLine("""[{"model": "miwear.watch.q66gl", "detail": {"mac": "C3:07", "encryptKey": "$keyA", "token": "ab""")
        val found = logs.results().single()
        assertEquals("C3:07", found.maskedMac)
        assertEquals("miwear.watch.q66gl", found.model)
        assertTrue(found.certain)
    }

    @Test
    fun `a stray closer in the log prefix doesn't spoil the records after it`() {
        val logs = MiFitnessLogs()
        logs.scanLine("I main] devices: BindInfo{mac=C3:07, model=miwear.watch.q66gl, encryptKey=$keyA}")
        val found = logs.results().single()
        assertEquals("C3:07", found.maskedMac)
        assertTrue(found.certain)
    }

    @Test
    fun `a key that can't be tied to one record makes the user choose`() {
        // Outside any record.
        val loose = MiFitnessLogs().apply { scanLine("mac=C3:07 encryptKey=$keyA") }
        assertFalse(loose.results().single().certain)
        assertNull(KeyPick.forBand(loose.results(), "AA:BB:CC:DD:C3:07", "Xiaomi Smart Band 11"))

        // Brackets that don't pair up.
        val broken = MiFitnessLogs().apply { scanLine("[BindInfo{mac=C3:07, model=miwear.watch.q66gl, encryptKey=$keyA]}") }
        assertFalse(broken.results().single().certain)
        assertNull(KeyPick.forBand(broken.results(), "AA:BB:CC:DD:C3:07", "Xiaomi Smart Band 11"))

        // One record with two macs.
        val twice = MiFitnessLogs().apply { scanLine("BindInfo{mac=C3:07, mac=33:44, encryptKey=$keyA}") }
        assertFalse(twice.results().single().certain)
        assertEquals("", twice.results().single().maskedMac)

        // The same key logged for two different macs; another band's clean record doesn't help.
        val conflicting = MiFitnessLogs().apply {
            scanLine("BindInfo{mac=C3:07, model=miwear.watch.q66gl, encryptKey=$keyA}")
            scanLine("BindInfo{mac=33:44, model=miwear.watch.q66gl, encryptKey=$keyA}")
            scanLine("BindInfo{mac=11:22, model=miwear.watch.o66gl, encryptKey=$keyB}")
        }
        assertFalse(keyOf(conflicting.results(), keyA).certain)
        assertNull(KeyPick.forBand(conflicting.results(), "AA:BB:CC:DD:C3:07", "Xiaomi Smart Band 11"))
        assertNull(KeyPick.forBand(conflicting.results(), "AA:BB:CC:DD:11:22", "Xiaomi Smart Band 10"))
    }

    @Test
    fun `a later dump of the same key fills in what an earlier one left blank`() {
        val logs = MiFitnessLogs()
        logs.scanLine("BindInfo{mac=C3:07, encryptKey=$keyA}")
        logs.scanLine("BindInfo{mac=C3:07, model=miwear.watch.q66gl, name=Band, encryptKey=$keyA}")
        val found = logs.results().single()
        assertEquals("miwear.watch.q66gl", found.model)
        assertEquals("C3:07", found.maskedMac)
        assertTrue(found.certain)
    }
}
