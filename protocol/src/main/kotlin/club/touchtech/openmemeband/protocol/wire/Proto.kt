package club.touchtech.openmemeband.protocol.wire

import java.io.ByteArrayOutputStream

/** Thrown when bytes from the band are not a valid protobuf message. */
public class ProtoException(message: String) : Exception(message)

/**
 * Minimal protobuf writer: just the wire types the band's messages use
 * (varint, length-delimited, 32-bit). Fields are written in the order they are added.
 */
internal class ProtoWriter {
    private val out = ByteArrayOutputStream()

    fun uint(field: Int, value: Long): ProtoWriter = apply {
        tag(field, WIRE_VARINT)
        varint(value)
    }

    fun uint(field: Int, value: Int): ProtoWriter = uint(field, value.toLong() and 0xFFFF_FFFFL)

    /** Signed varint with zigzag encoding (`sint32`). */
    fun sint(field: Int, value: Int): ProtoWriter = uint(field, ((value shl 1) xor (value shr 31)).toLong() and 0xFFFF_FFFFL)

    fun bool(field: Int, value: Boolean): ProtoWriter = uint(field, if (value) 1L else 0L)

    fun bytes(field: Int, value: ByteArray): ProtoWriter = apply {
        tag(field, WIRE_LENGTH)
        varint(value.size.toLong())
        out.write(value)
    }

    fun string(field: Int, value: String): ProtoWriter = bytes(field, value.toByteArray(Charsets.UTF_8))

    fun message(field: Int, value: ProtoWriter): ProtoWriter = bytes(field, value.toByteArray())

    fun float(field: Int, value: Float): ProtoWriter = apply {
        tag(field, WIRE_FIXED32)
        val bits = value.toRawBits()
        repeat(4) { out.write((bits ushr (8 * it)) and 0xFF) }
    }

    fun double(field: Int, value: Double): ProtoWriter = apply {
        tag(field, WIRE_FIXED64)
        val bits = value.toRawBits()
        repeat(8) { out.write(((bits ushr (8 * it)) and 0xFF).toInt()) }
    }

    fun toByteArray(): ByteArray = out.toByteArray()

    private fun tag(field: Int, wireType: Int) = varint(((field shl 3) or wireType).toLong())

    private fun varint(value: Long) {
        var v = value
        while (v and 0x7FL.inv() != 0L) {
            out.write(((v and 0x7F) or 0x80).toInt())
            v = v ushr 7
        }
        out.write(v.toInt())
    }
}

/**
 * Minimal protobuf reader. Collects every field into a map keyed by field number, so callers
 * pick out what they need and unknown fields are skipped for free.
 */
internal class ProtoMessage private constructor(private val fields: Map<Int, List<Any>>) {

    fun has(field: Int): Boolean = fields.containsKey(field)

    val fieldNumbers: Set<Int> get() = fields.keys

    fun uint(field: Int): Long? = (fields[field]?.lastOrNull() as? Long)

    fun int(field: Int): Int? = uint(field)?.toInt()

    fun bool(field: Int): Boolean? = uint(field)?.let { it != 0L }

    /** Zigzag-decoded `sint32`. */
    fun sint(field: Int): Int? = int(field)?.let { (it ushr 1) xor -(it and 1) }

    fun bytes(field: Int): ByteArray? = fields[field]?.lastOrNull() as? ByteArray

    fun string(field: Int): String? = bytes(field)?.toString(Charsets.UTF_8)

    fun message(field: Int): ProtoMessage? = bytes(field)?.let { parse(it) }

    /** Every occurrence of a repeated length-delimited field, in order. */
    fun messages(field: Int): List<ProtoMessage> = fields[field].orEmpty().filterIsInstance<ByteArray>().map { parse(it) }

    /** A repeated varint field, whether sent packed or one value at a time. */
    fun ints(field: Int): List<Int> = fields[field].orEmpty().flatMap { v ->
        when (v) {
            is Long -> listOf(v.toInt())
            is ByteArray -> {
                val out = ArrayList<Int>()
                var pos = 0
                while (pos < v.size) {
                    var result = 0L
                    var shift = 0
                    while (pos < v.size) {
                        val b = v[pos++].toInt() and 0xFF
                        result = result or ((b and 0x7F).toLong() shl shift)
                        shift += 7
                        if (b and 0x80 == 0) break
                    }
                    out += result.toInt()
                }
                out
            }
            else -> emptyList()
        }
    }

    /** A `fixed32` float field. */
    fun float(field: Int): Float? = (fields[field]?.lastOrNull() as? ByteArray)?.takeIf { it.size == 4 }?.let { b ->
        Float.fromBits((0 until 4).fold(0) { acc, i -> acc or ((b[i].toInt() and 0xFF) shl (8 * i)) })
    }

    fun strings(field: Int): List<String> =
        fields[field].orEmpty().filterIsInstance<ByteArray>().map { it.toString(Charsets.UTF_8) }

    companion object {
        fun parse(data: ByteArray): ProtoMessage {
            val fields = mutableMapOf<Int, MutableList<Any>>()
            var pos = 0

            fun varint(): Long {
                var result = 0L
                var shift = 0
                while (true) {
                    if (pos >= data.size) throw ProtoException("Truncated varint")
                    val b = data[pos++].toInt() and 0xFF
                    result = result or ((b and 0x7F).toLong() shl shift)
                    if (b and 0x80 == 0) return result
                    shift += 7
                    if (shift >= 64) throw ProtoException("Varint too long")
                }
            }

            fun take(n: Long): ByteArray {
                if (n < 0 || pos + n > data.size) throw ProtoException("Field runs past the end")
                return data.copyOfRange(pos, pos + n.toInt()).also { pos += n.toInt() }
            }

            while (pos < data.size) {
                val tag = varint()
                val field = (tag ushr 3).toInt()
                if (field == 0) throw ProtoException("Field number 0")
                val value: Any = when (val wire = (tag and 7).toInt()) {
                    WIRE_VARINT -> varint()
                    WIRE_FIXED64 -> take(8)
                    WIRE_LENGTH -> take(varint())
                    WIRE_FIXED32 -> take(4)
                    else -> throw ProtoException("Unsupported wire type $wire")
                }
                fields.getOrPut(field) { mutableListOf() } += value
            }
            return ProtoMessage(fields)
        }
    }
}

private const val WIRE_VARINT = 0
private const val WIRE_FIXED64 = 1
private const val WIRE_LENGTH = 2
private const val WIRE_FIXED32 = 5
