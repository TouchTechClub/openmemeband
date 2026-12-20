package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import java.util.zip.CRC32
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class IconsTest {
    // Opaque pure red, and half-transparent white.
    private val red = 0xFFFF0000.toInt()
    private val ghost = 0x80FFFFFF.toInt()

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    @Test
    fun `pixel formats`() {
        assertEquals("00f8", hex(Icons.encode(intArrayOf(red), Icons.FORMAT_RGB565_LE)))
        assertEquals("f800", hex(Icons.encode(intArrayOf(red), Icons.FORMAT_RGB565_BE)))
        assertEquals("0000ffff", hex(Icons.encode(intArrayOf(red), Icons.FORMAT_XRGB8888_LE)))
        assertEquals("ffffff80", hex(Icons.encode(intArrayOf(ghost), Icons.FORMAT_ARGB8888_LE)))
        assertEquals("00f8ff", hex(Icons.encode(intArrayOf(red), Icons.FORMAT_ARGB8565_LE)))
        assertEquals("1f00ff", hex(Icons.encode(intArrayOf(red), Icons.FORMAT_ABGR8565_LE)), "red lands in the blue bits")
        // No alpha channel: composited onto black.
        assertEquals("8410", hex(Icons.encode(intArrayOf(ghost), Icons.FORMAT_RGB565_BE)), "50% grey")
    }

    @Test
    fun `upload request carries type, md5 and size`() {
        val data = ByteArray(300) { it.toByte() }
        val cmd = ProtoMessage.parse(DataUpload.request(DataUpload.TYPE_ICON, data))
        assertEquals(22, cmd.int(1))
        assertEquals(0, cmd.int(2))
        val req = cmd.message(24)!!.message(1)!!
        assertEquals(50, req.int(1))
        assertContentEquals(DataUpload.md5(data), req.bytes(2))
        assertEquals(300, req.int(3))
    }

    @Test
    fun `parts reassemble into header, data and crc`() {
        val data = ByteArray(5000) { (it * 7).toByte() }
        val parts = DataUpload.parts(DataUpload.TYPE_ICON, data, resumePosition = 0, chunkSize = 1000)
        val headerSize = 1 + 1 + 16 + 4
        val blobSize = headerSize + data.size + 4
        assertEquals((blobSize + 995) / 996, parts.size)
        parts.forEachIndexed { i, p ->
            assert(p.size <= 1000)
            assertEquals(parts.size, (p[0].toInt() and 0xFF) or ((p[1].toInt() and 0xFF) shl 8))
            assertEquals(i + 1, (p[2].toInt() and 0xFF) or ((p[3].toInt() and 0xFF) shl 8))
        }
        val blob = parts.fold(ByteArray(0)) { acc, p -> acc + p.copyOfRange(4, p.size) }
        assertEquals(blobSize, blob.size)
        assertEquals(0, blob[0].toInt())
        assertEquals(50, blob[1].toInt())
        assertContentEquals(DataUpload.md5(data), blob.copyOfRange(2, 18))
        assertEquals("88130000", hex(blob.copyOfRange(18, 22)), "total length 5000, little-endian")
        assertContentEquals(data, blob.copyOfRange(22, 22 + data.size))
        val crc = CRC32().apply { update(blob, 0, blob.size - 4) }.value
        val written = blob.copyOfRange(blob.size - 4, blob.size).foldIndexed(0L) { i, acc, b -> acc or ((b.toLong() and 0xFF) shl (8 * i)) }
        assertEquals(crc, written)
    }

    @Test
    fun `parses the band's upload answer`() {
        val md5 = ByteArray(16) { 1 }
        val reply = ProtoWriter().uint(1, 22).uint(2, 0)
            .message(24, ProtoWriter().message(2, ProtoWriter().bytes(1, md5).uint(2, 0).uint(4, 0).uint(5, 4096)))
            .toByteArray()
        assertEquals(Incoming.UploadAnswer(UploadAck(md5, 0, 0, 4096)), Incoming.parse(22, 0, reply))
        val noChunk = ProtoWriter().uint(1, 22).uint(2, 0).message(24, ProtoWriter().message(2, ProtoWriter().uint(2, 3))).toByteArray()
        assertEquals(Incoming.UploadAnswer(UploadAck(null, 3, 0, null)), Incoming.parse(22, 0, noChunk))
        // A size too small to carry data is no size.
        val tiny = ProtoWriter().uint(1, 22).uint(2, 0).message(24, ProtoWriter().message(2, ProtoWriter().uint(5, 8))).toByteArray()
        assertEquals(null, (Incoming.parse(22, 0, tiny) as Incoming.UploadAnswer).ack.chunkSize)
    }

    @Test
    fun `part size comes from the upload ack, then the install answer, then the default`() {
        assertEquals(1024, DataUpload.partSize(ack = 1024, prepared = 2048), "the ack wins when both give one")
        assertEquals(2048, DataUpload.partSize(ack = null, prepared = 2048), "the install answer fills in a missing ack size")
        assertEquals(DataUpload.DEFAULT_CHUNK, DataUpload.partSize(ack = null, prepared = null))
        assertEquals(DataUpload.DEFAULT_CHUNK, DataUpload.partSize(ack = null, prepared = 4), "too small to carry data")
        assertEquals(2048, DataUpload.partSize(ack = 0, prepared = 2048))
    }
}
