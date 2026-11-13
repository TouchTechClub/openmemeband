package club.touchtech.openmemeband.protocol.transport

import java.io.ByteArrayOutputStream

/**
 * Byte-level framing on the band's Bluetooth serial (SPP) link.
 *
 * The connection opens with one legacy "v1" frame (the version query). Bands that answer with
 * version ≥ 2 then switch to "v2" frames for everything else; the Band 10 is one of those.
 */
public object SppV1 {
    private val PREAMBLE = byteArrayOf(0xBA.toByte(), 0xDC.toByte(), 0xFE.toByte())
    private const val EPILOGUE = 0xEF.toByte()
    private const val HEADER = 10 // preamble(3) channel(1) flags(1) length(2) opcode(1) serial(1) dataType(1)

    /** v1 frame asking the band which transport version it speaks: channel 0, read, needs a reply. */
    public fun versionRequest(): ByteArray = byteArrayOf(
        *PREAMBLE,
        0x00, // channel: version
        0xC0.toByte(), // flags: 0x80 always set, 0x40 = needs response
        0x03, 0x00, // length of opcode + serial + data type + payload (LE)
        0x00, // opcode: read
        0x00, // frame serial
        0x00, // data type: plain
        EPILOGUE,
    )

    /**
     * Tries to read one v1 frame from the start of [buffer].
     * Returns the frame's channel and payload plus how many bytes it used, or null if more bytes are needed.
     * Throws [FrameException] if the start of the buffer is not a v1 frame.
     */
    public fun read(buffer: ByteArray): Read? {
        if (buffer.size < HEADER + 1) {
            if (!buffer.startsWithPartial(PREAMBLE)) throw FrameException("Not a v1 frame")
            return null
        }
        if (!buffer.startsWithPartial(PREAMBLE)) throw FrameException("Not a v1 frame")
        val length = (buffer[5].toInt() and 0xFF) or ((buffer[6].toInt() and 0xFF) shl 8)
        if (length < 3) throw FrameException("v1 length too short: $length")
        val total = 7 + length + 1
        if (buffer.size < total) return null
        if (buffer[total - 1] != EPILOGUE) throw FrameException("Bad v1 epilogue")
        return Read(
            channel = buffer[3].toInt() and 0x0F,
            payload = buffer.copyOfRange(HEADER, total - 1),
            consumed = total,
        )
    }

    public class Read(public val channel: Int, public val payload: ByteArray, public val consumed: Int)

    public const val CHANNEL_VERSION: Int = 0
}

public class FrameException(message: String) : Exception(message)

public enum class FrameType(internal val raw: Int) {
    NACK(0),
    ACK(1),
    SESSION_CONFIG(2),
    DATA(3),
    ;

    internal companion object {
        fun of(raw: Int): FrameType? = entries.firstOrNull { it.raw == raw }
    }
}

/** One v2 frame: `A5 A5 | type | seq | len (u16 LE) | crc16 (u16 LE) | payload`. */
public class SppV2Frame(public val type: FrameType, public val sequence: Int, public val payload: ByteArray) {

    public fun encode(): ByteArray {
        val out = ByteArray(HEADER + payload.size)
        out[0] = MAGIC
        out[1] = MAGIC
        out[2] = (type.raw and 0x0F).toByte()
        out[3] = sequence.toByte()
        out.putU16(4, payload.size)
        out.putU16(6, Crc16.arc(payload))
        payload.copyInto(out, HEADER)
        return out
    }

    override fun toString(): String = "SppV2Frame($type, seq=$sequence, ${payload.size} bytes)"

    public companion object {
        internal const val HEADER = 8
        internal const val MAGIC = 0xA5.toByte()

        /** Session config, opcode 1 (start). Values: version 1.0.0, max packet 0xFC00, window 32, timeout 10 s. */
        public fun startSession(): SppV2Frame = SppV2Frame(
            FrameType.SESSION_CONFIG,
            sequence = 0,
            payload = byteArrayOf(
                SESSION_START_REQUEST.toByte(),
                0x01, 0x03, 0x00, 0x01, 0x00, 0x00, // version: 3 bytes
                0x02, 0x02, 0x00, 0x00, 0xFC.toByte(), // max packet size: 0xFC00
                0x03, 0x02, 0x00, 0x20, 0x00, // tx window: 32
                0x04, 0x02, 0x00, 0x10, 0x27, // send timeout: 10000 ms
            ),
        )

        public fun ack(sequence: Int): SppV2Frame = SppV2Frame(FrameType.ACK, sequence, ByteArray(0))

        public const val SESSION_START_REQUEST: Int = 1
        public const val SESSION_START_RESPONSE: Int = 2
    }
}

/**
 * The payload of a v2 DATA frame: `channel | opcode | body`.
 * Opcode 1 = plaintext, 2 = encrypted with the session's stream key.
 */
public class DataPayload(public val channel: Int, public val encrypted: Boolean, public val body: ByteArray) {
    public fun encode(): ByteArray = byteArrayOf((channel and 0x0F).toByte(), (if (encrypted) 2 else 1).toByte()) + body

    public companion object {
        public const val CHANNEL_COMMAND: Int = 1
        public const val CHANNEL_DATA: Int = 2
        public const val CHANNEL_ACTIVITY: Int = 5

        public fun decode(bytes: ByteArray): DataPayload {
            if (bytes.size < 2) throw FrameException("Data payload too short")
            return DataPayload(
                channel = bytes[0].toInt() and 0x0F,
                encrypted = (bytes[1].toInt() and 0xFF) == 2,
                body = bytes.copyOfRange(2, bytes.size),
            )
        }
    }
}

/**
 * Reassembles v2 frames from a byte stream. Feed it whatever the socket returns; it hands back
 * every complete frame and skips garbage or frames with a bad checksum.
 */
public class SppV2Reader {
    private val pending = ByteArrayOutputStream()

    /** Number of frames dropped for a bad checksum or unknown type since creation. */
    public var dropped: Int = 0
        private set

    public fun feed(bytes: ByteArray): List<SppV2Frame> {
        pending.write(bytes)
        val buf = pending.toByteArray()
        val frames = mutableListOf<SppV2Frame>()
        var pos = 0
        while (true) {
            // Resync to the next magic.
            while (pos < buf.size && !(buf[pos] == SppV2Frame.MAGIC && (pos + 1 >= buf.size || buf[pos + 1] == SppV2Frame.MAGIC))) pos++
            if (buf.size - pos < SppV2Frame.HEADER) break
            val type = FrameType.of(buf[pos + 2].toInt() and 0x0F)
            val length = buf.u16(pos + 4)
            // Reject a false start before waiting for its body, or a stray A5 A5 could stall the stream.
            if (type == null || length > MAX_PAYLOAD) {
                dropped++
                pos += 1
                continue
            }
            val end = pos + SppV2Frame.HEADER + length
            if (end > buf.size) break
            val payload = buf.copyOfRange(pos + SppV2Frame.HEADER, end)
            if (Crc16.arc(payload) != buf.u16(pos + 6)) {
                dropped++
                pos += 1 // skip this magic and look for the next one
                continue
            }
            frames += SppV2Frame(type, buf[pos + 3].toInt() and 0xFF, payload)
            pos = end
        }
        pending.reset()
        if (pos < buf.size) pending.write(buf, pos, buf.size - pos)
        return frames
    }

    private companion object {
        /** The largest packet size we offer in the session config. */
        const val MAX_PAYLOAD = 0xFC00
    }
}

/** CRC-16/ARC (poly 0x8005 reflected, init 0), used as the v2 payload checksum. */
public object Crc16 {
    public fun arc(data: ByteArray): Int {
        var crc = 0
        for (b in data) {
            crc = crc xor (b.toInt() and 0xFF)
            repeat(8) { crc = if (crc and 1 != 0) (crc ushr 1) xor 0xA001 else crc ushr 1 }
        }
        return crc
    }
}

private fun ByteArray.putU16(offset: Int, value: Int) {
    this[offset] = value.toByte()
    this[offset + 1] = (value ushr 8).toByte()
}

private fun ByteArray.u16(offset: Int): Int = (this[offset].toInt() and 0xFF) or ((this[offset + 1].toInt() and 0xFF) shl 8)

private fun ByteArray.startsWithPartial(prefix: ByteArray): Boolean {
    val n = minOf(size, prefix.size)
    for (i in 0 until n) if (this[i] != prefix[i]) return false
    return true
}
