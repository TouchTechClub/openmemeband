package club.touchtech.openmemeband.protocol.keyimport

import club.touchtech.openmemeband.protocol.auth.AuthKey
import club.touchtech.openmemeband.protocol.devices.DeviceProfile
import club.touchtech.openmemeband.protocol.devices.DeviceRegistry
import java.io.BufferedReader

/** A device record with an auth key found in Mi Fitness logs. Fields other than [key] may be blank. */
public data class FoundKey(val key: AuthKey, val name: String, val model: String, val maskedMac: String) {
    /**
     * The device this record is for: by its Mi Fitness [model] id, which still holds when the device
     * was renamed, else by its name (which can end in spaces); null if not a known one.
     */
    val profile: DeviceProfile? get() = DeviceRegistry.byMiFitnessModel(model) ?: DeviceRegistry.byName(name)
}

/**
 * Finds band auth keys in Mi Fitness log text (the files its hidden "Share logs" export contains).
 *
 * Mi Fitness dumps its device list into `XiaomiFit.main.log` as one JSON object per line. Each device
 * has `detail.encryptKey`: that is the auth key (`authKey` in the same record is null). Some versions
 * log `key=value` pairs instead. See docs/protocol/pairing-and-auth.md §3a.
 */
public class MiFitnessLogs {
    private val found = LinkedHashMap<String, FoundKey>()

    /** Feed one log file's text. Lines without "encryptKey" are skipped cheaply. */
    public fun scan(reader: BufferedReader) {
        reader.lineSequence().filter { it.contains("encryptKey") }.forEach(::scanLine)
    }

    public fun scanLine(line: String) {
        val matches = JSON_KEY.findAll(line).toList().ifEmpty { KV_KEY.findAll(line).toList() }
        for (m in matches) {
            val authKey = (AuthKey.parse(m.groupValues[1]) as? AuthKey.ParseResult.Valid)?.key ?: continue
            // A line can hold several devices; take each device's fields from around its own key.
            // In the JSON form `detail{…encryptKey…mac…}` comes before the device's `model` and `name`.
            val after = line.substring(m.range.last + 1, minOf(line.length, m.range.last + 1 + WINDOW))
            val before = line.substring(maxOf(0, m.range.first - WINDOW), m.range.first)
            fun near(name: String) = firstField(after, name) ?: lastField(before, name) ?: ""
            val record = FoundKey(authKey, name = near("name"), model = near("model"), maskedMac = near("mac"))
            val previous = found[authKey.toHex()]
            if (previous == null || record.detail() > previous.detail()) found[authKey.toHex()] = record
        }
    }

    /** Distinct keys: tested devices first, then ones reported to work, then the rest, each in the order first seen. */
    public fun results(): List<FoundKey> = found.values.sortedBy { DeviceRegistry.pickOrder(it.profile) }

    private fun FoundKey.detail() = listOf(name, model, maskedMac).count { it.isNotBlank() }

    private fun patterns(name: String) =
        listOf(Regex("\"$name\"\\s*:\\s*\"([^\"]*)\""), Regex("\\b$name=([^,}\\s]*)"))

    private fun firstField(text: String, name: String): String? =
        patterns(name).mapNotNull { it.find(text) }.minByOrNull { it.range.first }?.groupValues?.get(1)

    private fun lastField(text: String, name: String): String? =
        patterns(name).mapNotNull { it.findAll(text).lastOrNull() }.maxByOrNull { it.range.first }?.groupValues?.get(1)

    private companion object {
        val JSON_KEY = Regex("\"encryptKey\"\\s*:\\s*\"([0-9a-fA-F]{32})\"")
        val KV_KEY = Regex("\\bencryptKey=([0-9a-fA-F]{32})\\b")
        const val WINDOW = 1500
    }
}
