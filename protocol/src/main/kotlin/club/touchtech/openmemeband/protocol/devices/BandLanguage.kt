package club.touchtech.openmemeband.protocol.devices

/** The language code a band's language setting takes. */
public object BandLanguage {
    /** New code to the old one some devices expect ([DeviceProfile.legacyLanguageCodes]). */
    private val LEGACY = mapOf("id" to "in", "he" to "iw")

    /**
     * Lowercase language and country joined by `_`, e.g. `en_in`, or just the language when there's
     * no country. With [legacyCodes], Indonesian and Hebrew are sent as `in` and `iw`; otherwise
     * the language goes as given.
     */
    public fun code(language: String, country: String, legacyCodes: Boolean): String {
        val lang = language.lowercase().let { if (legacyCodes) LEGACY[it] ?: it else it }
        return listOf(lang, country.lowercase()).filter { it.isNotEmpty() }.joinToString("_")
    }
}
