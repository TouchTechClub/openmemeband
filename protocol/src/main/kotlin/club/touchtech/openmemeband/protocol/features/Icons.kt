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

/**
 * The band's answer to an upload request. [chunkSize] is the part size the band asked for, or null
 * when it gave none (see [DataUpload.partSize]).
 */
public data class UploadAck(val md5: ByteArray?, val errno: Int, val resumePosition: Int, val chunkSize: Int?) {
    override fun equals(other: Any?): Boolean =
        other is UploadAck && md5.contentEquals(other.md5) && errno == other.errno &&
            resumePosition == other.resumePosition && chunkSize == other.chunkSize

    override fun hashCode(): Int = (md5?.contentHashCode() ?: 0) * 31 + errno * 7 + resumePosition * 3 + (chunkSize ?: 0)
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

    /** Part size, including the 4-byte part header, when neither the ack nor the install answer gives one. */
    public const val DEFAULT_CHUNK: Int = 4096

    /**
     * The part size to send with: the upload ack's [ack] size, else the size the install answer
     * gave ([prepared], from 4/4 or 20/1), else [DEFAULT_CHUNK]. A size too small to carry data
     * counts as none.
     */
    public fun partSize(ack: Int?, prepared: Int? = null): Int =
        ack?.takeIf { it > MIN_CHUNK } ?: prepared?.takeIf { it > MIN_CHUNK } ?: DEFAULT_CHUNK

    private const val MIN_CHUNK = 8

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
            chunkSize = ack.int(5)?.takeIf { it > MIN_CHUNK },
        )
    }

    /**
     * The bulk-channel parts: `0x00 | type | md5 | total length u32 LE | data from resume`, a
     * CRC-32 of all that, split into numbered parts that each fit [chunkSize] with their 4-byte header.
     *
     * Each part is built when it is read, and again each time it is read, so a large file isn't
     * copied up front. Don't change [data] until the last part is sent.
     */
    public fun parts(uploadType: Int, data: ByteArray, resumePosition: Int, chunkSize: Int): List<ByteArray> {
        val start = resumePosition.coerceIn(0, data.size)
        val header = ByteArrayOutputStream().apply {
            write(0)
            write(uploadType)
            write(md5(data))
            writeLe32(data.size.toLong())
        }.toByteArray()
        val crc = CRC32().apply { update(header); update(data, start, data.size - start) }.value
        val trailer = ByteArrayOutputStream().apply { writeLe32(crc) }.toByteArray()

        val trailerAt = header.size + data.size - start
        val total = trailerAt + trailer.size
        val room = chunkSize - 4
        val count = (total + room - 1) / room
        return object : AbstractList<ByteArray>(), RandomAccess {
            override val size = count.coerceAtLeast(0)

            override fun get(index: Int): ByteArray {
                if (index !in 0 until size) throw IndexOutOfBoundsException("Part $index of $size")
                val from = index * room
                val to = minOf(total, from + room)
                val part = ByteArray(4 + to - from)
                part[0] = count.toByte()
                part[1] = (count ushr 8).toByte()
                part[2] = (index + 1).toByte()
                part[3] = ((index + 1) ushr 8).toByte()

                // [source] from [offset] on sits at [at] in the whole upload; copies what falls in this part.
                fun copy(source: ByteArray, offset: Int, at: Int) {
                    val first = maxOf(from, at)
                    val end = minOf(to, at + source.size - offset)
                    if (first < end) source.copyInto(part, 4 + first - from, offset + first - at, offset + end - at)
                }
                copy(header, 0, 0)
                copy(data, start, header.size)
                copy(trailer, 0, trailerAt)
                return part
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
