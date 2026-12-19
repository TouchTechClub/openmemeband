package club.touchtech.openmemeband.protocol.devices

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
}
