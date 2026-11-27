package club.touchtech.openmemeband.protocol.wire

import java.io.ByteArrayOutputStream

/**
 * Edits a few fields of an encoded message and keeps everything else byte for byte, including
 * fields we don't understand. Used to change one band setting without resetting the others.
 */
internal class ProtoPatch(raw: ByteArray) {
    private class Entry(val field: Int, val wire: Int, val value: ByteArray)

    private val entries: MutableList<Entry> = split(raw).toMutableList()

    fun uint(field: Int, value: Int): ProtoPatch = put(field, WIRE_VARINT, varint(value.toLong() and 0xFFFF_FFFFL))

    fun bool(field: Int, value: Boolean): ProtoPatch = uint(field, if (value) 1 else 0)

    /** A 64-bit varint (`uint64`), e.g. a time in seconds. */
    fun ulong(field: Int, value: Long): ProtoPatch = put(field, WIRE_VARINT, varint(value))

    fun string(field: Int, value: String): ProtoPatch = put(field, WIRE_LENGTH, value.toByteArray(Charsets.UTF_8))

    /** Replaces the sub-message at [field] with already-encoded [value]. */
    fun bytes(field: Int, value: ByteArray): ProtoPatch = put(field, WIRE_LENGTH, value)

    /** Drops every occurrence of [field]. */
    fun remove(field: Int): ProtoPatch = apply { entries.removeAll { it.field == field } }

    /** Appends one more occurrence of a repeated length-delimited [field], keeping the ones already there. */
    fun add(field: Int, value: ByteArray): ProtoPatch = apply { entries += Entry(field, WIRE_LENGTH, value) }

    /** Patches the sub-message at [field], creating it if missing. */
    fun message(field: Int, edit: ProtoPatch.() -> Unit): ProtoPatch {
        val current = entries.lastOrNull { it.field == field && it.wire == WIRE_LENGTH }?.value ?: ByteArray(0)
        return put(field, WIRE_LENGTH, ProtoPatch(current).apply(edit).toByteArray())
    }

    fun toByteArray(): ByteArray {
        val out = ByteArrayOutputStream()
        for (e in entries) {
            out.write(varint(((e.field shl 3) or e.wire).toLong()))
            if (e.wire == WIRE_LENGTH) out.write(varint(e.value.size.toLong()))
            out.write(e.value)
        }
        return out.toByteArray()
    }

    /** Replaces every occurrence of [field] in place (first position), or appends it. */
    private fun put(field: Int, wire: Int, value: ByteArray): ProtoPatch = apply {
        val at = entries.indexOfFirst { it.field == field }
        entries.removeAll { it.field == field }
        val entry = Entry(field, wire, value)
        if (at < 0) entries += entry else entries.add(at, entry)
    }

    private companion object {
        const val WIRE_VARINT = 0
        const val WIRE_FIXED64 = 1
        const val WIRE_LENGTH = 2
        const val WIRE_FIXED32 = 5

        fun varint(v: Long): ByteArray {
            val out = ByteArrayOutputStream()
            var x = v
            while (true) {
                if (x and 0x7FL.inv() == 0L) {
                    out.write(x.toInt())
                    return out.toByteArray()
                }
                out.write(((x and 0x7F) or 0x80).toInt())
                x = x ushr 7
            }
        }

        /** Splits into entries; varints keep their original bytes. Throws [ProtoException] on bad input. */
        fun split(raw: ByteArray): List<Entry> {
            val out = mutableListOf<Entry>()
            var pos = 0
            fun readVarint(): Long {
                var result = 0L
                var shift = 0
                while (true) {
                    if (pos >= raw.size) throw ProtoException("Truncated varint")
                    val b = raw[pos++].toInt() and 0xFF
                    result = result or ((b and 0x7F).toLong() shl shift)
                    if (b and 0x80 == 0) return result
                    shift += 7
                    if (shift >= 64) throw ProtoException("Varint too long")
                }
            }
            fun take(n: Long): ByteArray {
                if (n < 0 || pos + n > raw.size) throw ProtoException("Field runs past the end")
                return raw.copyOfRange(pos, pos + n.toInt()).also { pos += n.toInt() }
            }
            while (pos < raw.size) {
                val tag = readVarint()
                val field = (tag ushr 3).toInt()
                val wire = (tag and 7).toInt()
                val value = when (wire) {
                    WIRE_VARINT -> {
                        val start = pos
                        readVarint()
                        raw.copyOfRange(start, pos)
                    }
                    WIRE_FIXED64 -> take(8)
                    WIRE_LENGTH -> take(readVarint())
                    WIRE_FIXED32 -> take(4)
                    else -> throw ProtoException("Unsupported wire type $wire")
                }
                out += Entry(field, wire, value)
            }
            return out
        }
    }
}
