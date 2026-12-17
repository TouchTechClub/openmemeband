package club.touchtech.openmemeband.protocol.features

/**
 * QR codes and barcodes as the QR codes band app (bandapp/qr) draws them: a 1-bit picture sent
 * as hex rows, which the band draws with plain blocks (it froze on a picture sent from the phone).
 *
 * - A 2D code ([CodeKind.MATRIX]: QR, Aztec, Data Matrix) goes with its quiet zone already added,
 *   and the band scales its square modules to fit a [MATRIX_PANEL_PX] wide white panel.
 * - A 1D barcode ([CodeKind.BARS]) is turned a quarter so the bars run across the band's tall
 *   screen: one bit per row, top to bottom, and the band stretches each row to the panel's width
 *   and adds the quiet zone above and below itself.
 *
 * Wire format of the picture (`g`): [BandCode.height] rows, each ceil(width / 4) hex digits, most
 * significant bit = leftmost module, 1 = dark, rows concatenated.
 */
public enum class CodeKind(public val wire: String) { MATRIX("m"), BARS("b") }

/**
 * A code ready for the band. [spacePx] is the room the band app gives it: the panel's width for a
 * 2D code, the bars' height for a barcode.
 */
public class BandCode(
    public val kind: CodeKind,
    public val width: Int,
    public val height: Int,
    public val hex: String,
    public val spacePx: Int = if (kind == CodeKind.MATRIX) BandCodes.MATRIX_PANEL_PX else BandCodes.BARS_SPACE_PX,
) {
    /** How many pixels each module gets in the band app's layout. */
    public val modulePx: Int
        get() = when (kind) {
            CodeKind.MATRIX -> spacePx / width
            CodeKind.BARS -> spacePx / height
        }
}

/** A plain 1-bit picture: [width] × [height], row by row, true = dark. */
public class CodeBits(public val width: Int, public val height: Int, private val bits: BooleanArray) {
    init {
        require(width > 0 && height > 0 && bits.size == width * height) { "bad code size" }
    }

    public operator fun get(x: Int, y: Int): Boolean = bits[y * width + x]

    public companion object {
        public fun of(width: Int, height: Int, dark: (x: Int, y: Int) -> Boolean): CodeBits =
            CodeBits(width, height, BooleanArray(width * height) { dark(it % width, it / width) })
    }
}

public object BandCodes {
    /**
     * The white panel a 2D code is drawn in. Sizes here are in the band app's layout pixels: it is
     * laid out for a 212 px wide screen (the Band 10's), and the band scales that to its own screen.
     */
    public const val MATRIX_PANEL_PX: Int = 200

    /** The height a barcode's bars can use: the band app's 320 px panel less its 16 px quiet zones. */
    public const val BARS_SPACE_PX: Int = 288

    /**
     * Smaller modules than this don't scan well from the band's screen, and a bigger code means
     * more blocks for the band to draw (a version 7 QR code is the largest that fits).
     */
    public const val MIN_MATRIX_PX: Int = 4
    public const val MIN_BARS_PX: Int = 2

    /** Quiet zone around a 2D code, in modules (QR asks for 4; 2 scans fine on a lit screen). */
    public const val MATRIX_QUIET: Int = 2

    /** Most codes the band app keeps. */
    public const val MAX_CODES: Int = 30

    /** Longest name the band shows. */
    public const val NAME_MAX: Int = 24

    /**
     * A 2D code with no margin ([bits] trimmed to its modules) → the band's picture, quiet zone
     * added. Null when the modules would be too small to scan.
     */
    public fun matrix(bits: CodeBits, quiet: Int = MATRIX_QUIET, panelPx: Int = MATRIX_PANEL_PX): BandCode? {
        val side = maxOf(bits.width, bits.height) + 2 * quiet
        if (panelPx / side < MIN_MATRIX_PX) return null
        val w = bits.width + 2 * quiet
        val h = bits.height + 2 * quiet
        val padded = CodeBits.of(w, h) { x, y ->
            val bx = x - quiet
            val by = y - quiet
            bx in 0 until bits.width && by in 0 until bits.height && bits[bx, by]
        }
        return BandCode(CodeKind.MATRIX, w, h, hex(padded), panelPx)
    }

    /**
     * A 1D barcode's modules, left to right → the band's picture: turned so each module is one row.
     * The band adds the quiet zone; [quiet] adds white modules here too. Null when the bars would
     * be too thin to scan.
     */
    public fun bars(modules: BooleanArray, quiet: Int = 0, spacePx: Int = BARS_SPACE_PX): BandCode? {
        val trimmed = trim(modules)
        if (trimmed.isEmpty()) return null
        val h = trimmed.size + 2 * quiet
        if (spacePx / h < MIN_BARS_PX) return null
        val rows = CodeBits.of(1, h) { _, y -> (y - quiet) in trimmed.indices && trimmed[y - quiet] }
        return BandCode(CodeKind.BARS, 1, h, hex(rows), spacePx)
    }

    /** The picture as hex rows (see the class comment). */
    public fun hex(bits: CodeBits): String {
        val digits = (bits.width + 3) / 4
        val out = StringBuilder(digits * bits.height)
        for (y in 0 until bits.height) {
            for (d in 0 until digits) {
                var nibble = 0
                for (b in 0 until 4) {
                    val x = d * 4 + b
                    nibble = nibble shl 1
                    if (x < bits.width && bits[x, y]) nibble = nibble or 1
                }
                out.append(HEX[nibble])
            }
        }
        return out.toString()
    }

    /** Reads a picture back from [hex] (for tests and the phone's preview). */
    public fun bits(width: Int, height: Int, hex: String): CodeBits {
        val digits = (width + 3) / 4
        require(hex.length == digits * height) { "hex doesn't match the size" }
        return CodeBits.of(width, height) { x, y ->
            val nibble = Character.digit(hex[y * digits + x / 4], 16)
            (nibble shr (3 - x % 4)) and 1 == 1
        }
    }

    /** A Wi-Fi network as the `WIFI:` text phone cameras understand. Empty [password] = open network. */
    public fun wifi(ssid: String, password: String, hidden: Boolean = false): String {
        val type = if (password.isEmpty()) "nopass" else "WPA"
        val sb = StringBuilder("WIFI:T:").append(type).append(";S:").append(escape(ssid)).append(';')
        if (password.isNotEmpty()) sb.append("P:").append(escape(password)).append(';')
        if (hidden) sb.append("H:true;")
        return sb.append(';').toString()
    }

    /** The network name in a `WIFI:` text, or null if [text] isn't one. */
    public fun wifiName(text: String): String? {
        if (!text.startsWith("WIFI:", ignoreCase = true)) return null
        var i = 5
        while (i < text.length) {
            val end = fieldEnd(text, i)
            val field = text.substring(i, end)
            if (field.startsWith("S:")) return unescape(field.substring(2))
            i = end + 1
        }
        return null
    }

    private fun fieldEnd(text: String, from: Int): Int {
        var i = from
        while (i < text.length) {
            when (text[i]) {
                '\\' -> i += 2
                ';' -> return i
                else -> i++
            }
        }
        return text.length
    }

    private fun escape(s: String): String = buildString {
        s.forEach { ch ->
            if (ch == '\\' || ch == ';' || ch == ',' || ch == '"' || ch == ':') append('\\')
            append(ch)
        }
    }

    private fun unescape(s: String): String = buildString {
        var i = 0
        while (i < s.length) {
            if (s[i] == '\\' && i + 1 < s.length) i++
            append(s[i])
            i++
        }
    }

    private fun trim(m: BooleanArray): BooleanArray {
        val first = m.indexOfFirst { it }
        if (first < 0) return BooleanArray(0)
        val last = m.indexOfLast { it }
        return m.copyOfRange(first, last + 1)
    }

    private val HEX = "0123456789abcdef".toCharArray()
}
