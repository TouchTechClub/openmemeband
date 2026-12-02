package club.touchtech.openmemeband.protocol.wire

/**
 * Renders protobuf bytes we have no schema for as an indented field tree, for debugging:
 *
 * ```
 * 1: 10
 * 2: 3
 * 12 {
 *   1: "Asia/Kolkata"
 *   2: 0x00ff
 * }
 * ```
 * Length-delimited fields are shown as a nested message if they parse as one, as a string if they
 * are printable UTF-8, and as hex otherwise. Output never fails: bad input is shown as hex.
 */
public object ProtoDump {

    /**
     * With [redact], strings and raw bytes are replaced by their length and numbers above
     * [REDACT_ABOVE] by their kind, so the tree can go in a shared log without leaking names,
     * passwords or health values. Structure, field numbers and small codes stay.
     */
    public fun describe(bytes: ByteArray, maxDepth: Int = 8, redact: Boolean = false): String =
        buildString { render(bytes, 0, maxDepth, redact) }.trimEnd()

    private fun StringBuilder.render(bytes: ByteArray, depth: Int, maxDepth: Int, redact: Boolean) {
        val fields = parseOrNull(bytes)
        if (fields == null) {
            line(depth, if (redact) "<${bytes.size} bytes>" else "<${hex(bytes)}>")
            return
        }
        for ((field, value) in fields) {
            when (value) {
                is Long -> line(depth, if (redact && value !in 0..REDACT_ABOVE) "$field: <number>" else "$field: $value")
                is Fixed -> line(depth, if (redact) "$field: <fixed${value.bytes.size * 8}>" else "$field: 0x${hex(value.bytes)} (fixed${value.bytes.size * 8})")
                is ByteArray -> {
                    val text = printable(value)
                    val nested = if (depth < maxDepth && value.isNotEmpty()) parseOrNull(value) else null
                    when {
                        // Prefer text when it reads as text; short strings can accidentally parse as messages.
                        text != null && (nested == null || looksLikeWords(text)) ->
                            line(depth, if (redact) "$field: <text, ${value.size} bytes>" else "$field: \"$text\"")
                        nested != null -> {
                            line(depth, "$field {")
                            render(value, depth + 1, maxDepth, redact)
                            line(depth, "}")
                        }
                        value.isEmpty() -> line(depth, "$field: \"\"")
                        redact -> line(depth, "$field: <${value.size} bytes>")
                        else -> line(depth, "$field: 0x${hex(value)}")
                    }
                }
            }
        }
    }

    /** Redacted dumps keep numbers up to this (flags, enums, small codes). */
    private const val REDACT_ABOVE = 15L

    private class Fixed(val bytes: ByteArray)

    /** Field list in wire order, or null if [bytes] is not a well-formed message. */
    private fun parseOrNull(bytes: ByteArray): List<Pair<Int, Any>>? {
        val out = mutableListOf<Pair<Int, Any>>()
        var pos = 0
        fun varint(): Long? {
            var result = 0L
            var shift = 0
            while (pos < bytes.size && shift < 64) {
                val b = bytes[pos++].toInt() and 0xFF
                result = result or ((b and 0x7F).toLong() shl shift)
                if (b and 0x80 == 0) return result
                shift += 7
            }
            return null
        }
        while (pos < bytes.size) {
            val tag = varint() ?: return null
            val field = (tag ushr 3).toInt()
            if (field <= 0 || field > MAX_FIELD) return null
            when ((tag and 7).toInt()) {
                0 -> out += field to (varint() ?: return null)
                1 -> {
                    if (pos + 8 > bytes.size) return null
                    out += field to Fixed(bytes.copyOfRange(pos, pos + 8)); pos += 8
                }
                2 -> {
                    val len = varint() ?: return null
                    if (len < 0 || pos + len > bytes.size) return null
                    out += field to bytes.copyOfRange(pos, pos + len.toInt()); pos += len.toInt()
                }
                5 -> {
                    if (pos + 4 > bytes.size) return null
                    out += field to Fixed(bytes.copyOfRange(pos, pos + 4)); pos += 4
                }
                else -> return null
            }
        }
        return out
    }

    private fun printable(bytes: ByteArray): String? {
        val s = runCatching { Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString() }.getOrNull()
            ?: return null
        return s.takeIf { it.all { c -> !c.isISOControl() || c == '\n' || c == '\t' } }
    }

    private fun looksLikeWords(s: String) = s.any { it.isLetterOrDigit() } && s.count { it.isLetterOrDigit() || it in " _-./:" } * 10 >= s.length * 8

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

    private fun StringBuilder.line(depth: Int, text: String) {
        repeat(depth) { append("  ") }
        append(text).append('\n')
    }

    /** Protobuf allows up to 2^29-1; real messages here stay far below this, so it filters out noise. */
    private const val MAX_FIELD = 10_000
}
