package club.touchtech.openmemeband.features

import club.touchtech.openmemeband.features.IconUploads.Upload
import club.touchtech.openmemeband.protocol.features.UploadAck
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class IconUploadsTest {
    private var now = 0L
    private val uploads = IconUploads { now }
    private val first = Upload("com.example.one", byteArrayOf(1))
    private val second = Upload("com.example.two", byteArrayOf(2))
    private val third = Upload("com.example.three", byteArrayOf(3))

    private fun ack(md5: ByteArray?) = UploadAck(md5, errno = 0, resumePosition = 0, chunkSize = null)

    @Test
    fun `one icon goes at a time, and its answer lets the next one go`() {
        assertTrue(uploads.start(first))
        assertFalse(uploads.start(second))
        assertEquals(first, uploads.answered(ack(null)), "an answer that names no upload is for the only one there is")
        assertTrue(uploads.start(second))
        assertEquals(second, uploads.answered(ack(second.md5)))
        assertFalse(uploads.busy)
    }

    @Test
    fun `an icon the band never answers doesn't hold up the next one`() {
        uploads.start(first)
        now = 29_000
        assertTrue(uploads.busy, "a slow answer still counts")
        now = 30_000
        assertFalse(uploads.busy)
        assertTrue(uploads.start(second))
        assertEquals(second, uploads.answered(ack(second.md5)))
    }

    @Test
    fun `a late answer isn't taken for the next upload's`() {
        uploads.start(first)
        now = 30_000
        uploads.start(second)
        assertTrue(uploads.isLate(ack(first.md5)))
        assertFalse(uploads.isLate(ack(second.md5)))
        assertNull(uploads.answered(ack(first.md5)))
        assertEquals(second, uploads.answered(ack(second.md5)), "the second one still waits for its own")
    }

    @Test
    fun `an answer that could be either's drops both, and the next icon goes as usual`() {
        uploads.start(first)
        now = 30_000
        uploads.start(second)
        assertNull(uploads.answered(ack(null)))
        assertTrue(uploads.start(third))
        assertEquals(third, uploads.answered(ack(null)))
    }

    @Test
    fun `an icon given up for a face upload doesn't answer for it`() {
        uploads.start(first)
        uploads.giveUp()
        assertFalse(uploads.busy)
        assertTrue(uploads.isLate(ack(first.md5)))
        assertFalse(uploads.isLate(ack(null)))
        assertNull(uploads.answered(ack(first.md5)))
    }
}
