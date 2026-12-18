package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.zip.CRC32

/**
 * Notification app icons: pixel encoding and the generic file upload that carries them.
 * See docs/protocol/spec-notifications-calls-find.md §1.4.
 *
 * Flow: band 7/16 (which package?) → phone 7/15 "have it" → band 7/15 (format, size) → phone 22/0
 * upload request → band 22/0 ack (chunk size) → phone sends the parts on the bulk channel.
 */
public object Icons {
    public const val FORMAT_RGB565_LE: Int = 0
    public const val FORMAT_RGB565_BE: Int = 1
    public const val FORMAT_XRGB8888_LE: Int = 2
    public const val FORMAT_ARGB8888_LE: Int = 3
    public const val FORMAT_ARGB8565_LE: Int = 7
    public const val FORMAT_ABGR8565_LE: Int = 8

    public fun isSupported(format: Int): Boolean =
        format in setOf(FORMAT_RGB565_LE, FORMAT_RGB565_BE, FORMAT_XRGB8888_LE, FORMAT_ARGB8888_LE, FORMAT_ARGB8565_LE, FORMAT_ABGR8565_LE)

    /**
     * Raw pixels, row-major from the top left, from Android-style ARGB ints (straight alpha).
     * Formats without alpha get the icon composited onto black.
     */
    public fun encode(argb: IntArray, format: Int): ByteArray {
        val out = ByteArrayOutputStream(argb.size * 4)
        for (c in argb) {
            val a = c ushr 24 and 0xFF
            val r = c ushr 16 and 0xFF
            val g = c ushr 8 and 0xFF
            val b = c and 0xFF
            when (format) {
                FORMAT_RGB565_LE, FORMAT_RGB565_BE -> {
                    val v = rgb565(r * a / 255, g * a / 255, b * a / 255)
                    if (format == FORMAT_RGB565_LE) out.le16(v) else out.be16(v)
                }
                FORMAT_XRGB8888_LE -> {
                    out.write(b * a / 255); out.write(g * a / 255); out.write(r * a / 255); out.write(0xFF)
                }
                FORMAT_ARGB8888_LE -> {
                    out.write(b); out.write(g); out.write(r); out.write(a)
                }
                FORMAT_ARGB8565_LE -> {
                    out.le16(rgb565(r, g, b)); out.write(a)
                }
                FORMAT_ABGR8565_LE -> {
                    out.le16(rgb565(b, g, r)); out.write(a)
                }
                else -> throw IllegalArgumentException("Unknown pixel format $format")
            }
        }
        return out.toByteArray()
    }

    /** 7/16 → 7/15: we have an icon for [packageName]; the band then asks for pixels. */
    public fun available(packageName: String): ByteArray = Alerts.iconAvailable(packageName)

    private fun rgb565(r: Int, g: Int, b: Int) = (r shr 3 shl 11) or (g shr 2 shl 5) or (b shr 3)

    private fun ByteArrayOutputStream.le16(v: Int) {
        write(v and 0xFF); write(v ushr 8 and 0xFF)
    }

    private fun ByteArrayOutputStream.be16(v: Int) {
        write(v ushr 8 and 0xFF); write(v and 0xFF)
    }
}

/** The band's answer to an upload request. */
public data class UploadAck(val md5: ByteArray?, val errno: Int, val resumePosition: Int, val chunkSize: Int) {
    override fun equals(other: Any?): Boolean =
        other is UploadAck && md5.contentEquals(other.md5) && errno == other.errno &&
            resumePosition == other.resumePosition && chunkSize == other.chunkSize

    override fun hashCode(): Int = (md5?.contentHashCode() ?: 0) * 31 + errno * 7 + resumePosition * 3 + chunkSize
}

/** Generic file upload (type 22, Command field 24). Icons use upload type 50. */
public object DataUpload {
    public const val TYPE_ICON: Int = 50
    public const val TYPE_WATCHFACE: Int = 16
    public const val TYPE_APP: Int = 64

    /** Other type bytes the upload carries (spec §3). Not used. */
    public const val TYPE_SILENT_FIRMWARE: Int = 47
    public const val TYPE_BACKGROUND_IMAGE: Int = 48
    public const val TYPE_CARD_COVER: Int = 51
    public const val TYPE_FACE_FONT: Int = 53
    public const val TYPE_MUSIC_COVER: Int = 56

    /** Part size, including the 4-byte part header, when the ack gives none. */
    private const val DEFAULT_CHUNK = 4096

    public fun md5(data: ByteArray): ByteArray = MessageDigest.getInstance("MD5").digest(data)

    /** 22/0 from the phone: announce [data] so the band can say where to start and how big the parts are. */
    public fun request(uploadType: Int, data: ByteArray): ByteArray = ProtoWriter()
        .uint(1, TYPE)
        .uint(2, SUB_UPLOAD)
        .message(F_COMMAND, ProtoWriter().message(1, ProtoWriter().uint(1, uploadType).bytes(2, md5(data)).uint(3, data.size)))
        .toByteArray()

    internal fun parseAck(cmd: ProtoMessage): UploadAck? {
        val ack = cmd.message(F_COMMAND)?.message(2) ?: return null
        return UploadAck(
            md5 = ack.bytes(1),
            errno = ack.int(2) ?: 0,
            resumePosition = ack.int(4) ?: 0,
            chunkSize = ack.int(5)?.takeIf { it > 8 } ?: DEFAULT_CHUNK,
        )
    }

    /** The blob header: encrypt flag, type, md5 and length. */
    public const val HEADER_BYTES: Int = 22

    /** Bytes of file data per round when a big file goes in rounds (see [parts]). */
    public const val ROUND_BYTES: Int = 10 * 1024 * 1024

    /**
     * The bulk-channel parts: `0x00 | type | md5 | length u32 LE | data from resume`, a CRC-32 of
     * all that, split into numbered parts that each fit [chunkSize] with their 4-byte header.
     *
     * Resuming from [resumePosition] sends only the data from that point on; the length field is then the
     * remaining length, the CRC covers the header and the remaining data, the md5 is still that of
     * the whole file, and the part numbers start again from 1.
     *
     * With [roundBytes] > 0, the remaining data goes in rounds of that many bytes: the header only
     * at the start of the first, the CRC only at the end of the last. Each round is cut into parts
     * of its own (so a round's last part can be short), the part numbers run on across rounds, and
     * every part carries the count for all rounds together. A file that fits one round comes out
     * the same as with no rounds.
     */
    public fun parts(uploadType: Int, data: ByteArray, resumePosition: Int, chunkSize: Int, roundBytes: Int = 0): List<ByteArray> {
        val from = resumePosition.coerceIn(0, data.size)
        val rest = data.size - from
        val header = ByteArrayOutputStream(HEADER_BYTES).apply {
            write(0)
            write(uploadType)
            write(md5(data))
            writeLe32(rest.toLong())
        }.toByteArray()
        val crc = CRC32().apply {
            update(header)
            update(data, from, rest)
        }.value

        val round = if (roundBytes > 0) roundBytes else maxOf(rest, 1)
        val rounds = maxOf(1, (rest + round - 1) / round)
        val blobs = (0 until rounds).map { r ->
            val start = from + r * round
            val length = minOf(round, data.size - start)
            ByteArrayOutputStream().apply {
                if (r == 0) write(header)
                write(data, start, length)
                if (r == rounds - 1) writeLe32(crc)
            }.toByteArray()
        }

        val room = chunkSize - 4
        val count = blobs.sumOf { (it.size + room - 1) / room }
        var index = 0
        return blobs.flatMap { blob ->
            (0 until (blob.size + room - 1) / room).map { i ->
                index++
                ByteArrayOutputStream().apply {
                    write(count and 0xFF); write(count ushr 8 and 0xFF)
                    write(index and 0xFF); write(index ushr 8 and 0xFF)
                    write(blob, i * room, minOf(room, blob.size - i * room))
                }.toByteArray()
            }
        }
    }

    private fun ByteArrayOutputStream.writeLe32(v: Long) {
        for (shift in 0 until 32 step 8) write((v ushr shift and 0xFF).toInt())
    }

    internal const val TYPE = 22
    internal const val SUB_UPLOAD = 0
    internal const val SUB_CONTROL = 1
    internal const val CONTROL_BAND_CANCELLED = 3
    internal const val F_COMMAND = 24
}
