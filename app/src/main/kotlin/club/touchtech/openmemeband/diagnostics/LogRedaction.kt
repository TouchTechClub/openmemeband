package club.touchtech.openmemeband.diagnostics

import club.touchtech.openmemeband.protocol.devices.DeviceRegistry

/**
 * Takes device identifiers out of a log before it is shared. A full Bluetooth MAC keeps only its
 * last two bytes (`**:C3:07`), enough to tell two bands apart in one log. A device name, which the
 * user can change to anything, becomes the name of the model it belongs to, or "band".
 */
internal object LogRedaction {
    /**
     * [text] without full MACs and without [deviceNames] (the chosen band's name, say). Names in
     * the lines that are known to carry one are replaced too, so an earlier band's name in an
     * older line goes as well.
     */
    fun redact(text: String, deviceNames: Collection<String?> = emptyList()): String {
        var out = MAC.replace(text) { "**:${it.groupValues[1]}" }
        for (line in NAMED_LINES) out = line.replace(out) { m -> m.groupValues[1] + shownAs(m.groupValues[2]) + m.groupValues[3] }
        val names = deviceNames.mapNotNull { it?.trim() }.filter { it.length >= MIN_NAME }.distinct().sortedByDescending { it.length }
        for (name in names) {
            val shown = shownAs(name)
            if (shown.equals(name, ignoreCase = true)) continue
            val whole = Regex("(?<![\\p{L}\\p{N}])${Regex.escape(name)}(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)
            out = whole.replace(out, Regex.escapeReplacement(shown))
        }
        return out
    }

    /** What a device name is shown as: the model it belongs to, else "band". A shortened MAC or "-" stays. */
    fun shownAs(name: String): String = when {
        name.isBlank() || name.trim() == "-" || SHORT_MAC.matches(name.trim()) -> name
        else -> DeviceRegistry.byName(name)?.retailName ?: "band"
    }

    private const val MIN_NAME = 3

    /** Six hex bytes; the last two are kept. */
    private val MAC = Regex("(?<![0-9A-Fa-f:])(?:[0-9A-Fa-f]{2}:){4}([0-9A-Fa-f]{2}:[0-9A-Fa-f]{2})(?![0-9A-Fa-f:])")
    private val SHORT_MAC = Regex("\\*\\*:[0-9A-Fa-f]{2}:[0-9A-Fa-f]{2}")

    /** Log and report lines with a device name in them: the text before it, the name, the text after. */
    private val NAMED_LINES = listOf(
        Regex("(?m)(Opening serial link to )(.+?)(\\s*)$"),
        Regex("(?m)(Band chosen: \\w+ \\()(.*)(\\)\\s*)$"),
    )
}
