package club.touchtech.openmemeband.protocol.devices

import club.touchtech.openmemeband.protocol.features.SettingKind

/**
 * Every device OpenMemeBand knows, and lookups by the model code a band reports after login or
 * by the name it advertises with (the same name Mi Fitness logs).
 *
 * Only facts confirmed on a device or in docs/protocol are filled in. Anything left null or empty
 * is unknown, not absent: a device report should fill it.
 */
public object DeviceRegistry {
    /** Model M2459B1, fw 3.2.7 is the test band. */
    public val SMART_BAND_10: DeviceProfile = DeviceProfile(
        id = "smart_band_10",
        retailName = "Xiaomi Smart Band 10",
        bluetoothNamePrefixes = listOf("Xiaomi Smart Band 10"),
        modelCodePrefixes = listOf("M2459"),
        screen = ScreenSize(212, 520),
        screenShape = ScreenShape.CAPSULE,
        kind = DeviceKind.BAND,
        hasGps = false,
        tier = SupportTier.TESTED,
        // Tested on fw 3.2.7, 2026-11-28: always-on display is refused (it's set on the band
        // itself), raise to wake and sleep mode go unanswered, and there's no SOS or camera remote.
        neverOffers = setOf(
            FeatureKeys.setting(SettingKind.ALWAYS_ON_DISPLAY),
            FeatureKeys.setting(SettingKind.RAISE_TO_WAKE),
            FeatureKeys.setting(SettingKind.SLEEP_MODE),
            FeatureKeys.SOS,
            FeatureKeys.CAMERA_REMOTE,
        ),
    )

    // The profiles below are from user reports. Model codes, advertised names, screen shapes and
    // GPS are not confirmed yet and stay empty until a device report fills them.

    public val SMART_BAND_8: DeviceProfile = DeviceProfile(
        id = "smart_band_8",
        retailName = "Xiaomi Smart Band 8",
        kind = DeviceKind.BAND,
        tier = SupportTier.COMMUNITY_REPORTED,
    )

    public val SMART_BAND_9: DeviceProfile = DeviceProfile(
        id = "smart_band_9",
        retailName = "Xiaomi Smart Band 9",
        screen = ScreenSize(192, 490),
        kind = DeviceKind.BAND,
        tier = SupportTier.COMMUNITY_REPORTED,
    )

    public val SMART_BAND_10_PRO: DeviceProfile = DeviceProfile(
        id = "smart_band_10_pro",
        retailName = "Xiaomi Smart Band 10 Pro",
        kind = DeviceKind.BAND,
        tier = SupportTier.COMMUNITY_REPORTED,
    )

    public val SMART_BAND_11: DeviceProfile = DeviceProfile(
        id = "smart_band_11",
        retailName = "Xiaomi Smart Band 11",
        kind = DeviceKind.BAND,
        tier = SupportTier.COMMUNITY_REPORTED,
    )

    /** A user reported that installing a band app fails with an error. */
    public val REDMI_WATCH_5_LITE: DeviceProfile = DeviceProfile(
        id = "redmi_watch_5_lite",
        retailName = "Redmi Watch 5 Lite",
        kind = DeviceKind.WATCH,
        tier = SupportTier.COMMUNITY_REPORTED,
        bandAppsFail = true,
    )

    /** A Xiaomi wearable that isn't in the list: nothing is known about it. */
    public val UNRECOGNISED: DeviceProfile = DeviceProfile(
        id = "unrecognised",
        retailName = "Xiaomi wearable",
        tier = SupportTier.UNKNOWN,
    )

    /** Known devices, tested first. */
    public val all: List<DeviceProfile> = listOf(
        SMART_BAND_10,
        SMART_BAND_8,
        SMART_BAND_9,
        SMART_BAND_10_PRO,
        SMART_BAND_11,
        REDMI_WATCH_5_LITE,
    )

    /** Names a Xiaomi wearable's Bluetooth name starts with, as far as anyone has seen. */
    private val XIAOMI_BRANDS = listOf("Xiaomi", "Redmi")

    /** The device whose model code prefix [modelCode] starts with (longest prefix wins); null if none. */
    public fun byModelCode(modelCode: String?): DeviceProfile? {
        val code = modelCode?.trim().orEmpty()
        if (code.isEmpty()) return null
        return longest(code, wholeWord = false) { it.modelCodePrefixes }
    }

    /**
     * The device a Bluetooth or Mi Fitness name belongs to; null if none. The longest matching
     * name wins and a match must end at a word boundary, so "Xiaomi Smart Band 10 Pro" is the
     * Pro, and "Xiaomi Smart Band 100" is not a Band 10.
     */
    public fun byName(name: String?): DeviceProfile? {
        val n = name?.trim().orEmpty()
        if (n.isEmpty()) return null
        return longest(n, wholeWord = true) { it.namePrefixes }
    }

    /**
     * The best guess for a device: by model code if it matches, else by name. A device that
     * matches neither is [UNRECOGNISED] when it reported a model code (only a band that logged in
     * has one) or its name looks like a Xiaomi wearable, and null otherwise.
     */
    public fun identify(modelCode: String?, name: String?): DeviceProfile? =
        byModelCode(modelCode)
            ?: byName(name)
            ?: UNRECOGNISED.takeIf { !modelCode.isNullOrBlank() || looksXiaomi(name) }

    /** Whether [name] starts with a Xiaomi brand. A loose check: a Xiaomi phone or speaker passes too. */
    public fun looksXiaomi(name: String?): Boolean {
        val n = name?.trim().orEmpty()
        return XIAOMI_BRANDS.any { startsWith(n, it, wholeWord = true) }
    }

    /**
     * Sort key for lists of devices to pick from: tested first, then reported to work, then
     * unrecognised Xiaomi devices, then everything else (null).
     */
    public fun pickOrder(profile: DeviceProfile?): Int = profile?.tier?.ordinal ?: SupportTier.entries.size

    private fun longest(text: String, wholeWord: Boolean, prefixes: (DeviceProfile) -> List<String>): DeviceProfile? =
        all.flatMap { p -> prefixes(p).map { it to p } }
            .filter { (prefix, _) -> startsWith(text, prefix, wholeWord) }
            .maxByOrNull { (prefix, _) -> prefix.length }
            ?.second

    /**
     * [text] starts with [prefix], in any case. With [wholeWord], the prefix must also be followed
     * by the end or by something other than a letter or digit (a model code runs straight into its
     * variant, "M2459" + "B1", so it doesn't ask for that).
     */
    private fun startsWith(text: String, prefix: String, wholeWord: Boolean): Boolean {
        if (!text.startsWith(prefix, ignoreCase = true)) return false
        return !wholeWord || text.length == prefix.length || !text[prefix.length].isLetterOrDigit()
    }
}
