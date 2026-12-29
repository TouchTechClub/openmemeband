package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.hex
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32

/** [bytes] with their CRC-32 (LE) at the end, as every activity file has. */
internal fun withCrc(bytes: ByteArray): ByteArray {
    val crc = CRC32().apply { update(bytes) }.value
    return bytes + ByteArray(4) { (crc shr (8 * it)).toByte() }
}

/** A whole file: [head] is the 7-byte ID and the mode byte, in hex. */
internal fun activityFile(head: String, body: ByteArray): ActivityFile = ActivityFile.parse(withCrc(hex(head) + body))

internal fun ByteArrayOutputStream.le(v: Long, n: Int) = repeat(n) { write((v shr (8 * it)).toInt() and 0xFF) }

/** One packet of an all-day sleep file. */
internal fun ByteArrayOutputStream.packet(type: Int, ts: Long, payload: ByteArray) {
    write(hex("FB FA FC FF 11"))
    le(ts, 8)
    write(0)
    write(type)
    write(payload.size shr 8)
    write(payload.size and 0xFF)
    write(payload)
}
