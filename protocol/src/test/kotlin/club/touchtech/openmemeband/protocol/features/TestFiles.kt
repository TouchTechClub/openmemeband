package club.touchtech.openmemeband.protocol.features

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** [size] zero bytes that start like a 5AA5 face file. */
internal fun faceBytes(size: Int): ByteArray = ByteArray(size).also { byteArrayOf(0x5A, 0xA5.toByte(), 0x34, 0x12).copyInto(it) }

internal fun putU32(buf: ByteArray, at: Int, value: Int) {
    for (i in 0 until 4) buf[at + i] = (value shr (8 * i)).toByte()
}

internal fun zipOf(vararg entries: Pair<String, ByteArray>): ByteArray {
    val out = ByteArrayOutputStream()
    ZipOutputStream(out).use { zip ->
        for ((name, bytes) in entries) {
            zip.putNextEntry(ZipEntry(name))
            zip.write(bytes)
        }
    }
    return out.toByteArray()
}
