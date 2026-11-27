package club.touchtech.openmemeband.protocol.features

/** A decoded image: [argb] holds [width] × [height] pixels, row by row, as straight (not premultiplied) ARGB. */
public class FaceImage(public val width: Int, public val height: Int, public val argb: IntArray)

/**
 * The preview picture inside a Band 10 face file (`5A A5` family). The file's u32 at 0x20 points at
 * an image block; docs/protocol/face-previews.md has the layout and how we worked out the RLE.
 *
 * Image block: sign u8, flags u8, two bytes we skip, width u16, height u16, payload length u32,
 * payload. Supported:
 * - sign 0x00: 32-bit pixels stored B, G, R, A;
 * - sign 0x10: a BGRA palette (normally 256 entries) followed by one index byte per pixel.
 *
 * Either payload may be compressed (flags non-zero, 4 in every sample): `E0 21 A5 5A`, then u32 (raw length shl 4 | bytes per unit),
 * then runs. A control byte with the top bit set copies (ctrl and 0x7F) units as they are; otherwise
 * the next unit repeats ctrl times. A unit is 4 bytes for 32-bit pixels and 1 byte for palette data.
 */
public object FacePreview {
    /** The preview of a face file, or null when it has none we can read. Never throws. */
    public fun decode(face: ByteArray): FaceImage? = runCatching {
        if (face.size < 0x24 || face[0] != 0x5A.toByte() || face[1] != 0xA5.toByte()) return null
        val at = le32(face, 0x20)
        if (at <= 0 || at > face.size - BLOCK_HEADER) return null
        decodeBlock(face, at)
    }.getOrNull()

    /** The image block at [at] in [data]; null when it's a kind we don't know or doesn't add up. */
    public fun decodeBlock(data: ByteArray, at: Int): FaceImage? {
        if (at < 0 || at > data.size - BLOCK_HEADER) return null
        val sign = data[at].toInt() and 0xFF
        val packed = (data[at + 1].toInt() and 0xFF) != 0
        val width = le16(data, at + 4)
        val height = le16(data, at + 6)
        val length = le32(data, at + 8)
        val start = at + BLOCK_HEADER
        if (width !in 1..MAX_SIDE || height !in 1..MAX_SIDE || length <= 0 || length > data.size - start) return null
        val pixels = width * height
        return when (sign) {
            SIGN_BGRA -> {
                val raw = payload(data, start, length, packed, 4) ?: return null
                if (raw.size < pixels * 4) return null
                FaceImage(width, height, IntArray(pixels) { bgra(raw, it * 4) })
            }
            SIGN_PALETTE -> {
                val raw = payload(data, start, length, packed, 1) ?: return null
                val paletteBytes = raw.size - pixels
                if (paletteBytes < 4 || paletteBytes > 1024 || paletteBytes % 4 != 0) return null
                val colours = IntArray(paletteBytes / 4) { bgra(raw, it * 4) }
                FaceImage(width, height, IntArray(pixels) { colours.getOrElse(raw[paletteBytes + it].toInt() and 0xFF) { 0 } })
            }
            else -> null
        }
    }

    /**
     * The payload; unpacked when the flags say compressed (4 in every sample) and it starts with the
     * magic. Null when the unit size in the packed header doesn't match.
     */
    private fun payload(data: ByteArray, start: Int, length: Int, packed: Boolean, unit: Int): ByteArray? {
        if (!packed || length < 8 || !(data[start] == M0 && data[start + 1] == M1 && data[start + 2] == M2 && data[start + 3] == M3)) {
            return data.copyOfRange(start, start + length)
        }
        val word = le32(data, start + 4)
        val rawLength = word ushr 4
        if ((word and 0xF) != unit || rawLength <= 0 || rawLength > MAX_RAW) return null
        return unpack(data, start + 8, start + length, unit, rawLength)
    }

    /** Runs in data[from until to] → exactly [rawLength] bytes, or null when they don't fill it. */
    internal fun unpack(data: ByteArray, from: Int, to: Int, unit: Int, rawLength: Int): ByteArray? {
        val out = ByteArray(rawLength)
        var i = from
        var o = 0
        while (i < to && o < rawLength) {
            val ctrl = data[i++].toInt() and 0xFF
            if ((ctrl and 0x80) != 0) {
                val n = minOf((ctrl and 0x7F) * unit, to - i, rawLength - o)
                System.arraycopy(data, i, out, o, n)
                i += (ctrl and 0x7F) * unit
                o += n
            } else {
                if (i + unit > to) return null
                repeat(ctrl) {
                    if (o + unit > rawLength) return@repeat
                    System.arraycopy(data, i, out, o, unit)
                    o += unit
                }
                i += unit
            }
        }
        return if (o == rawLength) out else null
    }

    private fun bgra(b: ByteArray, at: Int): Int =
        ((b[at + 3].toInt() and 0xFF) shl 24) or ((b[at + 2].toInt() and 0xFF) shl 16) or ((b[at + 1].toInt() and 0xFF) shl 8) or (b[at].toInt() and 0xFF)

    private fun le16(d: ByteArray, at: Int): Int = (d[at].toInt() and 0xFF) or ((d[at + 1].toInt() and 0xFF) shl 8)

    private fun le32(d: ByteArray, at: Int): Int =
        (d[at].toInt() and 0xFF) or ((d[at + 1].toInt() and 0xFF) shl 8) or ((d[at + 2].toInt() and 0xFF) shl 16) or ((d[at + 3].toInt() and 0xFF) shl 24)

    private const val BLOCK_HEADER = 12
    private const val SIGN_BGRA = 0x00
    private const val SIGN_PALETTE = 0x10
    private const val MAX_SIDE = 1024
    private const val MAX_RAW = MAX_SIDE * MAX_SIDE * 4 + 1024
    private const val M0 = 0xE0.toByte()
    private const val M1 = 0x21.toByte()
    private const val M2 = 0xA5.toByte()
    private const val M3 = 0x5A.toByte()
}
