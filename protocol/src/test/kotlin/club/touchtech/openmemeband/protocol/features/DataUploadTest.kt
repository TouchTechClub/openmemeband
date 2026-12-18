package club.touchtech.openmemeband.protocol.features

import java.util.zip.CRC32
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DataUploadTest {
    private fun u16(p: ByteArray, at: Int) = (p[at].toInt() and 0xFF) or ((p[at + 1].toInt() and 0xFF) shl 8)

    private fun le32(b: ByteArray, at: Int) = (0 until 4).fold(0L) { acc, i -> acc or ((b[at + i].toLong() and 0xFF) shl (8 * i)) }

    private fun blob(parts: List<ByteArray>) = parts.fold(ByteArray(0)) { acc, p -> acc + p.copyOfRange(4, p.size) }

    /** Every part carries the same count and numbers run 1..count. */
    private fun assertNumbered(parts: List<ByteArray>) {
        parts.forEachIndexed { i, p ->
            assertEquals(parts.size, u16(p, 0), "count in part ${i + 1}")
            assertEquals(i + 1, u16(p, 2), "index of part ${i + 1}")
        }
    }

    private val data = ByteArray(5000) { (it * 31 + 7).toByte() }

    @Test
    fun `resume sends the remaining length, the rest of the data and a crc over both`() {
        val from = 1234
        val parts = DataUpload.parts(DataUpload.TYPE_APP, data, resumePosition = from, chunkSize = 1000)
        assertNumbered(parts)
        val blob = blob(parts)
        val rest = data.size - from
        assertEquals(DataUpload.HEADER_BYTES + rest + 4, blob.size)
        assertEquals(0, blob[0].toInt())
        assertEquals(DataUpload.TYPE_APP, blob[1].toInt())
        assertContentEquals(DataUpload.md5(data), blob.copyOfRange(2, 18), "md5 is still over the whole file")
        assertEquals(rest.toLong(), le32(blob, 18), "length field is the remaining length")
        assertContentEquals(data.copyOfRange(from, data.size), blob.copyOfRange(22, 22 + rest))
        val crc = CRC32().apply { update(blob, 0, blob.size - 4) }.value
        assertEquals(crc, le32(blob, blob.size - 4), "crc covers header and the remaining data")
    }

    @Test
    fun `no resume keeps the full length`() {
        val blob = blob(DataUpload.parts(DataUpload.TYPE_WATCHFACE, data, resumePosition = 0, chunkSize = 1000))
        assertEquals(data.size.toLong(), le32(blob, 18))
        assertContentEquals(data, blob.copyOfRange(22, 22 + data.size))
    }

    @Test
    fun `a file that fits one round comes out the same as without rounds`() {
        val plain = DataUpload.parts(DataUpload.TYPE_APP, data, 0, 4096)
        val rounded = DataUpload.parts(DataUpload.TYPE_APP, data, 0, 4096, roundBytes = DataUpload.ROUND_BYTES)
        assertEquals(plain.size, rounded.size)
        plain.indices.forEach { assertContentEquals(plain[it], rounded[it]) }
        val exact = DataUpload.parts(DataUpload.TYPE_APP, data, 0, 4096, roundBytes = data.size)
        plain.indices.forEach { assertContentEquals(plain[it], exact[it], "a file of exactly one round") }
    }

    @Test
    fun `rounds put the header first, the crc last and number parts across rounds`() {
        val parts = DataUpload.parts(DataUpload.TYPE_APP, data, 0, chunkSize = 300, roundBytes = 2000)
        // Rounds: header + 2000 = 2022, 2000, 1000 + crc = 1004 bytes; 296 bytes per part.
        val perRound = listOf(2022, 2000, 1004).map { (it + 295) / 296 }
        assertEquals(perRound.sum(), parts.size)
        assertNumbered(parts)
        // Each round's last part is short: the next round starts a fresh part.
        assertEquals(2022 - (perRound[0] - 1) * 296 + 4, parts[perRound[0] - 1].size)
        assertEquals(2000 - (perRound[1] - 1) * 296 + 4, parts[perRound[0] + perRound[1] - 1].size)
        // Joined up, the rounds carry exactly the single-run blob.
        assertContentEquals(blob(DataUpload.parts(DataUpload.TYPE_APP, data, 0, 300)), blob(parts))
    }

    @Test
    fun `resumed rounds split only what is left`() {
        val from = 1500
        val parts = DataUpload.parts(DataUpload.TYPE_APP, data, from, chunkSize = 300, roundBytes = 2000)
        // 3500 bytes left: rounds of header + 2000 and 1500 + crc.
        assertEquals((2022 + 295) / 296 + (1504 + 295) / 296, parts.size)
        assertNumbered(parts)
        val blob = blob(parts)
        assertEquals((data.size - from).toLong(), le32(blob, 18))
        assertContentEquals(blob(DataUpload.parts(DataUpload.TYPE_APP, data, from, 300)), blob)
    }

    @Test
    fun `files over 10 MiB go in 10 MiB rounds`() {
        val big = ByteArray(DataUpload.ROUND_BYTES + 5000) { (it % 251).toByte() }
        val parts = DataUpload.parts(DataUpload.TYPE_WATCHFACE, big, 0, 4096, DataUpload.ROUND_BYTES)
        val first = (DataUpload.HEADER_BYTES + DataUpload.ROUND_BYTES + 4091) / 4092
        val second = (5000 + 4 + 4091) / 4092
        assertEquals(first + second, parts.size)
        assertNumbered(parts)
        assertTrue(parts[first - 1].size < 4096, "the first round ends on a short part")
        assertEquals(10_485_760, DataUpload.ROUND_BYTES)
    }
}
