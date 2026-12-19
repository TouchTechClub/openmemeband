package club.touchtech.openmemeband.protocol.keyimport

import club.touchtech.openmemeband.protocol.auth.AuthKey
import club.touchtech.openmemeband.protocol.devices.DeviceProfile
import club.touchtech.openmemeband.protocol.devices.DeviceRegistry
import java.io.BufferedReader

/**
 * A device record with an auth key found in Mi Fitness logs. Fields other than [key] may be blank.
 *
 * [certain] is false when the key couldn't be tied to one device record for sure: the text around
 * it didn't close into a record, or copies of it named different devices. Such a key is offered to
 * choose from, never picked on its own.
 */
public data class FoundKey(
    val key: AuthKey,
    val name: String,
    val model: String,
    val maskedMac: String,
    val certain: Boolean = true,
) {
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
 *
 * A key's name, model and MAC are read only from its own device record: the `{…}` around the key
 * (and, for a key inside `detail`, the device object that holds it), without the objects and
 * lists nested in it. A field the record doesn't have stays blank; it is never taken from the
 * next device on the line.
 */
public class MiFitnessLogs {
    private val found = LinkedHashMap<String, FoundKey>()

    /** Feed one log file's text. Lines without "encryptKey" are skipped cheaply. */
    public fun scan(reader: BufferedReader) {
        reader.lineSequence().filter { it.contains("encryptKey") }.forEach(::scanLine)
    }

    public fun scanLine(line: String) {
        val json = JSON_KEY.containsMatchIn(line)
        val matches = (if (json) JSON_KEY else KV_KEY).findAll(line).toList()
        if (matches.isEmpty()) return
        val nesting = Nesting.of(line, json)
        for (m in matches) {
            val authKey = (AuthKey.parse(m.groupValues[1]) as? AuthKey.ParseResult.Valid)?.key ?: continue
            val record = nesting?.let { read(line, it, m.range.first, json, authKey) } ?: FoundKey(authKey, "", "", "", certain = false)
            val previous = found[authKey.toHex()]
            found[authKey.toHex()] = if (previous == null) record else merge(previous, record)
        }
    }

    /** Distinct keys: tested devices first, then ones reported to work, then the rest, each in the order first seen. */
    public fun results(): List<FoundKey> = found.values.sortedBy { DeviceRegistry.pickOrder(it.profile) }

    /** The record around the key at [at]; null when the key isn't inside an object. */
    private fun read(line: String, nesting: Nesting, at: Int, json: Boolean, key: AuthKey): FoundKey? {
        val own = nesting.innermost(at)?.takeIf { it.isObject } ?: return null
        // In the JSON form the key sits in the device's `detail`, and the device's name and model next to it.
        val device = if (json && DETAIL.containsMatchIn(line.substring(0, own.open))) nesting.parent(own) else own
        if (device == null || !device.isObject) return null
        val texts = listOf(device, own).distinct().map { nesting.ownText(line, it) }
        var certain = true
        fun field(name: String): String {
            val values = texts.flatMap { text -> fieldPattern(name, json).findAll(text).map { it.groupValues[1] } }.distinct()
            // One record naming two different values for a field: which is this device's isn't known.
            if (values.size > 1) certain = false
            return values.singleOrNull().orEmpty()
        }
        val record = FoundKey(key, name = field("name"), model = field("model"), maskedMac = field("mac"))
        return record.copy(certain = certain)
    }

    /**
     * The same key seen again, in a later dump: blanks are filled in, and a different MAC or model
     * for it makes the key uncertain.
     */
    private fun merge(a: FoundKey, b: FoundKey): FoundKey {
        fun conflict(x: String, y: String) = x.isNotBlank() && y.isNotBlank() && !x.trim().equals(y.trim(), ignoreCase = true)
        val certain = a.certain && b.certain && !conflict(a.maskedMac, b.maskedMac) && !conflict(a.model, b.model)
        val richer = if (b.detail() > a.detail()) b else a
        val other = if (richer === a) b else a
        return richer.copy(
            name = richer.name.ifBlank { other.name },
            model = if (conflict(a.model, b.model)) "" else richer.model.ifBlank { other.model },
            maskedMac = if (conflict(a.maskedMac, b.maskedMac)) "" else richer.maskedMac.ifBlank { other.maskedMac },
            certain = certain,
        )
    }

    private fun FoundKey.detail() = listOf(name, model, maskedMac).count { it.isNotBlank() }

    private fun fieldPattern(name: String, json: Boolean) =
        if (json) Regex("\"$name\"\\s*:\\s*\"([^\"]*)\"") else Regex("\\b$name=([^,}\\]\\s]*)")

    /**
     * Where the `{…}` objects and `[…]` lists of one line open and close. In the JSON form text in
     * quotes doesn't count. An object or list still open at the end of the line (a cut-off line)
     * runs to its end.
     */
    private class Nesting(private val spans: List<Span>) {
        class Span(val open: Int, val isObject: Boolean, val parent: Span?) {
            var close: Int = -1
        }

        fun innermost(at: Int): Span? = spans.filter { at > it.open && at < it.close }.maxByOrNull { it.open }

        fun parent(span: Span): Span? = span.parent

        /** [span]'s own text: what it holds, with the objects and lists inside it blanked out. */
        fun ownText(line: String, span: Span): String {
            val text = StringBuilder(line.substring(span.open + 1, span.close))
            for (child in spans) {
                if (child.parent !== span) continue
                for (i in child.open..minOf(child.close, span.close - 1)) text.setCharAt(i - span.open - 1, ' ')
            }
            return text.toString()
        }

        companion object {
            /**
             * Null when brackets don't pair up (a `]` closing a `{`): no record on the line can be
             * trusted. A closer with nothing open is skipped.
             */
            fun of(line: String, json: Boolean): Nesting? {
                val spans = ArrayList<Span>()
                val open = ArrayDeque<Span>()
                var inString = false
                var i = 0
                while (i < line.length) {
                    val c = line[i]
                    if (inString) {
                        if (c == '\\') i++ else if (c == '"') inString = false
                    } else {
                        when (c) {
                            '"' -> inString = json
                            '{', '[' -> Span(i, c == '{', open.lastOrNull()).also { spans += it; open.addLast(it) }
                            '}', ']' -> {
                                // A closer before anything opened (in a log prefix, say) belongs to no record.
                                val span = open.removeLastOrNull()
                                if (span != null) {
                                    if (span.isObject != (c == '}')) return null
                                    span.close = i
                                }
                            }
                        }
                    }
                    i++
                }
                for (span in open) span.close = line.length
                return Nesting(spans)
            }
        }
    }

    private companion object {
        val JSON_KEY = Regex("\"encryptKey\"\\s*:\\s*\"([0-9a-fA-F]{32})\"")
        val KV_KEY = Regex("\\bencryptKey=([0-9a-fA-F]{32})\\b")

        /** The object that opens here is the value of a `detail` field. */
        val DETAIL = Regex("\"detail\"\\s*:\\s*$")
    }
}
