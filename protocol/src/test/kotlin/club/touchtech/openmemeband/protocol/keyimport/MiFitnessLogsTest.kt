package club.touchtech.openmemeband.protocol.keyimport

import kotlin.test.Test
import kotlin.test.assertEquals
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
        assertTrue(found.isMiBand10)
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
    fun `reads the key=value log style and ignores authKey and short values`() {
        val logs = MiFitnessLogs()
        logs.scanLine("BindInfo{mac=4A:81, model=miwear.watch.o66gl, name=Band10, encryptKey=$bandKey}")
        logs.scanLine("""{"authKey": "$otherKey", "encryptKey": "abc"}""")
        assertEquals(listOf(bandKey), logs.results().map { it.key.toHex() })
        assertEquals("miwear.watch.o66gl", logs.results()[0].model)
    }
}
