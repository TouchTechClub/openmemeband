package club.touchtech.openmemeband.features

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import club.touchtech.openmemeband.protocol.features.BandCode
import club.touchtech.openmemeband.protocol.features.BandCodes
import club.touchtech.openmemeband.protocol.features.CodeBits
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.MultiFormatWriter
import com.google.zxing.NotFoundException
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.Encoder
import java.nio.charset.StandardCharsets

/** A code read from a picture: its text and kind (a zxing [BarcodeFormat] name). */
class FoundCode(val text: String, val format: String)

/** Why a code can't go to the band. */
enum class CodeProblem { UNSUPPORTED, TOO_BIG, INVALID }

/** Reads codes from pictures and draws them for the band app (zxing). */
object CodeImages {
    private val MATRIX = setOf(BarcodeFormat.QR_CODE, BarcodeFormat.AZTEC, BarcodeFormat.DATA_MATRIX)
    private val BARS = setOf(
        BarcodeFormat.EAN_13, BarcodeFormat.EAN_8, BarcodeFormat.UPC_A, BarcodeFormat.UPC_E,
        BarcodeFormat.CODE_128, BarcodeFormat.CODE_39, BarcodeFormat.CODE_93, BarcodeFormat.ITF,
        BarcodeFormat.CODABAR,
    )

    /** Kinds we can show on the band. PDF417 (boarding passes) is too wide for its screen. */
    val supported: Set<BarcodeFormat> = MATRIX + BARS

    fun isBarcode(format: String): Boolean = BARS.any { it.name == format }

    /** [text] as [format], drawn for the band, or why it can't be. */
    fun encode(text: String, format: String): Result<BandCode> {
        val f = BarcodeFormat.entries.firstOrNull { it.name == format }
        if (f == null || f !in supported) return Result.failure(CodeError(CodeProblem.UNSUPPORTED))
        if (text.isEmpty()) return Result.failure(CodeError(CodeProblem.INVALID))
        val code = try {
            when (f) {
                BarcodeFormat.QR_CODE -> BandCodes.matrix(qr(text))
                in MATRIX -> BandCodes.matrix(bits(MultiFormatWriter().encode(text, f, 0, 0, utf8(text))))
                else -> {
                    val m = MultiFormatWriter().encode(text, f, 0, 0, mapOf(EncodeHintType.MARGIN to 0))
                    BandCodes.bars(BooleanArray(m.width) { m[it, 0] })
                }
            }
        } catch (_: Exception) {
            // WriterException or IllegalArgumentException: letters in an EAN, a wrong check digit, too long for the kind.
            return Result.failure(CodeError(CodeProblem.INVALID))
        }
        return code?.let { Result.success(it) } ?: Result.failure(CodeError(CodeProblem.TOO_BIG))
    }

    /** The QR code's modules without a margin, at the lowest error correction (the biggest modules). */
    private fun qr(text: String): CodeBits {
        val m = Encoder.encode(text, ErrorCorrectionLevel.L, utf8(text)).matrix
        return CodeBits.of(m.width, m.height) { x, y -> m[x, y].toInt() == 1 }
    }

    private fun bits(m: BitMatrix): CodeBits = CodeBits.of(m.width, m.height) { x, y -> m[x, y] }

    /** UTF-8 only when needed: zxing's default (ISO-8859-1) keeps plain codes free of an ECI marker. */
    private fun utf8(text: String): Map<EncodeHintType, Any> =
        if (StandardCharsets.ISO_8859_1.newEncoder().canEncode(text)) emptyMap() else mapOf(EncodeHintType.CHARACTER_SET to "UTF-8")

    /** The first code in the picture at [uri], or null. Call off the main thread. */
    fun read(context: Context, uri: Uri): FoundCode? {
        val bitmap = runCatching {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val side = maxOf(info.size.width, info.size.height)
                if (side > MAX_SIDE) {
                    val scale = MAX_SIDE.toFloat() / side
                    decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
                }
            }
        }.getOrNull() ?: return null
        return read(bitmap)
    }

    private fun read(bitmap: Bitmap): FoundCode? {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val source = RGBLuminanceSource(w, h, pixels)
        val hints = mapOf(
            DecodeHintType.TRY_HARDER to true,
            DecodeHintType.POSSIBLE_FORMATS to supported.toList(),
        )
        // Hybrid first (photos with uneven light), then global (flat screenshots), then light-on-dark.
        val tries = listOf(
            { BinaryBitmap(HybridBinarizer(source)) },
            { BinaryBitmap(GlobalHistogramBinarizer(source)) },
            { BinaryBitmap(HybridBinarizer(source.invert())) },
        )
        val reader = MultiFormatReader()
        for (t in tries) {
            try {
                val r = reader.decode(t(), hints)
                return FoundCode(r.text, r.barcodeFormat.name)
            } catch (_: NotFoundException) {
            } catch (_: Exception) {
            } finally {
                reader.reset()
            }
        }
        return null
    }

    private const val MAX_SIDE = 2048
}

class CodeError(val problem: CodeProblem) : Exception(problem.name)
