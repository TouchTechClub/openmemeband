package club.touchtech.openmemeband.protocol.features

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.junit.jupiter.api.Assumptions.assumeTrue

class FacePreviewTest {
    /** A minimal 5AA5 face whose header at 0x20 points at one image block. */
    private fun face(sign: Int, flags: Int, width: Int, height: Int, payload: ByteArray): ByteArray {
        val at = 0xA8
        val out = ByteArray(at + 12 + payload.size)
        byteArrayOf(0x5A, 0xA5.toByte(), 0x34, 0x12).copyInto(out)
        le32(out, 0x20, at)
        out[at] = sign.toByte()
        out[at + 1] = flags.toByte()
        out[at + 4] = width.toByte()
        out[at + 5] = (width shr 8).toByte()
        out[at + 6] = height.toByte()
        out[at + 7] = (height shr 8).toByte()
        le32(out, at + 8, payload.size)
        payload.copyInto(out, at + 12)
        return out
    }

    private fun le32(b: ByteArray, at: Int, v: Int) {
        for (i in 0 until 4) b[at + i] = (v shr (8 * i)).toByte()
    }

    private fun packed(rawLength: Int, unit: Int, runs: ByteArray): ByteArray {
        val head = byteArrayOf(0xE0.toByte(), 0x21, 0xA5.toByte(), 0x5A, 0, 0, 0, 0)
        le32(head, 4, (rawLength shl 4) or unit)
        return head + runs
    }

    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    @Test
    fun `uncompressed 32-bit pixels are stored B G R A`() {
        val payload = bytes(0x10, 0x20, 0x30, 0xFF, 0, 0, 0, 0, 0xFF, 0, 0, 0x80, 1, 2, 3, 4)
        val img = assertNotNull(FacePreview.decode(face(0, 0, 2, 2, payload)))
        assertEquals(2, img.width)
        assertEquals(2, img.height)
        assertContentEquals(intArrayOf(0xFF302010.toInt(), 0, 0x800000FF.toInt(), 0x04030201), img.argb)
    }

    @Test
    fun `compressed 32-bit pixels mix repeats and literal runs`() {
        // 3 × red, then 2 literal pixels (green, blue), then 1 × transparent: 6 pixels.
        val runs = bytes(
            3, 0, 0, 0xFF, 0xFF,
            0x82, 0, 0xFF, 0, 0xFF, 0xFF, 0, 0, 0xFF,
            1, 0, 0, 0, 0,
        )
        val img = assertNotNull(FacePreview.decode(face(0, 4, 3, 2, packed(24, 4, runs))))
        val red = 0xFFFF0000.toInt()
        assertContentEquals(intArrayOf(red, red, red, 0xFF00FF00.toInt(), 0xFF0000FF.toInt(), 0), img.argb)
    }

    @Test
    fun `palette images look colours up by index, compressed or not`() {
        val palette = ByteArray(1024)
        bytes(0, 0, 0, 0, 0xFF, 0xFF, 0xFF, 0xFF, 0, 0, 0xFF, 0xFF).copyInto(palette)
        val indices = bytes(1, 1, 2, 0)
        val expected = intArrayOf(-1, -1, 0xFFFF0000.toInt(), 0)

        val plain = assertNotNull(FacePreview.decode(face(0x10, 0, 2, 2, palette + indices)))
        assertContentEquals(expected, plain.argb)

        // The same bytes as runs of 1-byte units: the palette as literals and zero runs, then the indices.
        val runs = ByteArrayOutputStream()
        runs.write(0x80 or 12)
        runs.write(palette, 0, 12)
        var left = 1024 - 12
        while (left > 0) {
            val n = minOf(left, 0x7F)
            runs.write(n)
            runs.write(0)
            left -= n
        }
        runs.write(bytes(2, 1, 0x82, 2, 0))
        val packedImg = assertNotNull(FacePreview.decode(face(0x10, 4, 2, 2, packed(1028, 1, runs.toByteArray()))))
        assertContentEquals(expected, packedImg.argb)
    }

    @Test
    fun `broken or unknown blocks give null`() {
        val ok = face(0, 0, 1, 1, bytes(1, 2, 3, 4))
        assertNotNull(FacePreview.decode(ok))
        assertNull(FacePreview.decode(ok.copyOf(ok.size - 1)), "payload cut short")
        assertNull(FacePreview.decode(face(0x08, 0, 1, 1, bytes(1, 2, 3, 4))), "unknown pixel format")
        assertNull(FacePreview.decode(face(0, 0, 0, 1, bytes(1, 2, 3, 4))), "zero width")
        assertNull(FacePreview.decode(face(0, 4, 2, 1, packed(8, 4, bytes(1, 1, 2, 3, 4)))), "runs too short")
        assertNull(FacePreview.decode(face(0, 4, 1, 1, packed(4, 1, bytes(4, 9)))), "unit size mismatch")
        assertNull(FacePreview.decode(ok.copyOf().also { le32(it, 0x20, 0x7FFFFFF0) }), "offset past the end")
        assertNull(FacePreview.decode(ByteArray(0x100)), "not a face")
    }

    private class Sample(val path: String, val width: Int, val height: Int, val sum: Long, val first: Int, val centre: Int)

    // Expected values from our own scratch decoder (docs/protocol/face-previews.md), checked by eye.
    private val samples = listOf(
        Sample("band10-toolkit-carbon-signal/carbon-signal.face", 212, 520, 430456494159024, 0, 0xFF000000.toInt()),
        Sample("band10-toolkit-glass-lock/glass-lock.face", 212, 520, 431244127681743, 0, 0xFF0A1638.toInt()),
        Sample("elfimov-pill-dial/pill-dial-v01-mb10-en.bin", 134, 328, 172187156022058, 0, 0xFFFEFEFE.toInt()),
        Sample("juzeon-ema/ema.face", 212, 520, 472682090606041, 0xFF454545.toInt(), 0xFF665F70.toInt()),
        Sample("sanbery-stack-bold/stack-bold-six-colors.bin", 212, 520, 430949931793312, 0, 0xFF000000.toInt()),
        Sample("tinbotu-large-seconds/miband10-large-seconds.face", 212, 520, 471998557506740, 0xFF14151A.toInt(), 0xFF000000.toInt()),
    )

    /** Third-party sample faces, read in place and only when present (never copied into the repo). */
    @Test
    fun `sample faces decode to the expected pictures`() {
        val dir = System.getenv("OMB_SAMPLE_FACES")
        assumeTrue(dir != null, "OMB_SAMPLE_FACES is not set")
        val present = samples.filter { File(dir, it.path).isFile }
        assumeTrue(present.isNotEmpty(), "sample faces not on this machine")
        for (s in present) {
            val img = assertNotNull(FacePreview.decode(File(dir, s.path).readBytes()), s.path)
            assertEquals(s.width, img.width, s.path)
            assertEquals(s.height, img.height, s.path)
            assertEquals(s.first, img.argb[0], s.path)
            assertEquals(s.centre, img.argb[(s.height / 2) * s.width + s.width / 2], s.path)
            assertEquals(s.sum, img.argb.sumOf { it.toLong() and 0xFFFFFFFFL }, s.path)
        }
    }

    @Test
    fun `rpk icon is the png the manifest names`() {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3)
        fun rpk(manifest: String, icon: ByteArray?): ByteArray {
            val out = ByteArrayOutputStream()
            ZipOutputStream(out).use { zip ->
                zip.putNextEntry(ZipEntry("manifest.json"))
                zip.write(manifest.toByteArray())
                if (icon != null) {
                    zip.putNextEntry(ZipEntry("common/logo.png"))
                    zip.write(icon)
                }
            }
            return out.toByteArray()
        }
        assertContentEquals(png, BandFilesFormat.appIcon(rpk("""{"package":"a.b","icon":"/common/logo.png"}""", png)))
        assertNull(BandFilesFormat.appIcon(rpk("""{"package":"a.b"}""", png)), "no icon key")
        assertNull(BandFilesFormat.appIcon(rpk("""{"package":"a.b","icon":"/common/logo.png"}""", null)), "missing file")
        assertNull(BandFilesFormat.appIcon(rpk("""{"package":"a.b","icon":"/common/logo.png"}""", byteArrayOf(1, 2, 3))), "not a png")
    }
}
