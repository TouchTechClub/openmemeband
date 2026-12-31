package club.touchtech.openmemeband.protocol.devices

import java.util.Locale

/** The language code a band's language setting takes. */
public object BandLanguage {
    /** New code to the old one some devices expect ([DeviceProfile.legacyLanguageCodes]). */
    private val LEGACY = mapOf("id" to "in", "he" to "iw")

    /**
     * Lowercase language and country joined by `_`, e.g. `en_in`, or just the language when there's
     * no country. With [legacyCodes], Indonesian and Hebrew with a country are sent as `in_…` and
     * `iw_…`; a bare language, and every language without [legacyCodes], goes as given.
     */
    public fun code(language: String, country: String, legacyCodes: Boolean): String {
        val region = country.lowercase()
        val lang = language.lowercase().let { if (legacyCodes && region.isNotEmpty()) LEGACY[it] ?: it else it }
        return listOf(lang, region).filter { it.isNotEmpty() }.joinToString("_")
    }

    /** The locale a [code] stands for, old codes included (`in_id` is Indonesian); null when it isn't one. */
    public fun locale(code: String?): Locale? {
        val parts = code?.trim()?.lowercase()?.split('_', '-') ?: return null
        val lang = LEGACY.entries.firstOrNull { it.value == parts[0] }?.key ?: parts[0]
        if (lang.isEmpty()) return null
        return runCatching { Locale.Builder().setLanguage(lang).setRegion(parts.getOrNull(1).orEmpty()).build() }.getOrNull()
    }
}
