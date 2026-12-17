package club.touchtech.openmemeband.protocol.devices

import club.touchtech.openmemeband.protocol.features.SettingKind

/**
 * Every device OpenMemeBand knows, and lookups by the model code a band reports after login or
 * by the name it advertises with (the same name Mi Fitness logs).
 *
 * Screen sizes, shapes and GPS are the devices' public specs, and names are the ones each device
 * advertises. Model codes and what a device never offers are only filled in once confirmed on a
 * device. Anything left null or empty is unknown, not absent: a device report should fill it.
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

    // Community-tested: from user reports. Model codes are not confirmed yet and stay empty until
    // a device report fills them.

    /**
     * Users report that it works, but it is also said to connect over Bluetooth LE only, so how it
     * connects is left open until a device report shows it.
     */
    public val SMART_BAND_8: DeviceProfile = DeviceProfile(
        id = "smart_band_8",
        retailName = "Xiaomi Smart Band 8",
        bluetoothNamePrefixes = listOf("Xiaomi Smart Band 8"),
        screen = ScreenSize(192, 490),
        screenShape = ScreenShape.CAPSULE,
        kind = DeviceKind.BAND,
        hasGps = false,
        tier = SupportTier.COMMUNITY_TESTED,
    )

    public val SMART_BAND_9: DeviceProfile = DeviceProfile(
        id = "smart_band_9",
        retailName = "Xiaomi Smart Band 9",
        bluetoothNamePrefixes = listOf("Xiaomi Smart Band 9"),
        screen = ScreenSize(192, 490),
        screenShape = ScreenShape.CAPSULE,
        kind = DeviceKind.BAND,
        hasGps = false,
        tier = SupportTier.COMMUNITY_TESTED,
    )

    public val SMART_BAND_10_PRO: DeviceProfile = DeviceProfile(
        id = "smart_band_10_pro",
        retailName = "Xiaomi Smart Band 10 Pro",
        bluetoothNamePrefixes = listOf("Xiaomi Smart Band 10 Pro"),
        screen = ScreenSize(336, 480),
        screenShape = ScreenShape.RECTANGLE,
        kind = DeviceKind.BAND,
        hasGps = true,
        tier = SupportTier.COMMUNITY_TESTED,
    )

    public val SMART_BAND_11: DeviceProfile = DeviceProfile(
        id = "smart_band_11",
        retailName = "Xiaomi Smart Band 11",
        bluetoothNamePrefixes = listOf("Xiaomi Smart Band 11"),
        screen = ScreenSize(212, 520),
        screenShape = ScreenShape.CAPSULE,
        kind = DeviceKind.BAND,
        hasGps = false,
        tier = SupportTier.COMMUNITY_TESTED,
    )

    /** A user reported that installing a band app fails with an error. */
    public val REDMI_WATCH_5_LITE: DeviceProfile = DeviceProfile(
        id = "redmi_watch_5_lite",
        retailName = "Redmi Watch 5 Lite",
        bluetoothNamePrefixes = listOf("Redmi Watch 5 Lite"),
        screen = ScreenSize(410, 502),
        screenShape = ScreenShape.RECTANGLE,
        kind = DeviceKind.WATCH,
        hasGps = true,
        tier = SupportTier.COMMUNITY_TESTED,
        bandAppsFail = true,
    )

    // Untested: these connect over classic Bluetooth like the Band 10 as far as is known, but
    // nobody has reported on them yet. The Redmi Watch 3, Redmi Watch 3 Active, Watch S1 and
    // Watch S1 Active may answer with an older connection protocol, which the app then refuses.

    public val SMART_BAND_8_PRO: DeviceProfile = untested(
        "smart_band_8_pro", "Xiaomi Smart Band 8 Pro", DeviceKind.BAND, ScreenSize(336, 480), ScreenShape.RECTANGLE, hasGps = true,
    )

    public val SMART_BAND_9_PRO: DeviceProfile = untested(
        "smart_band_9_pro", "Xiaomi Smart Band 9 Pro", DeviceKind.BAND, ScreenSize(336, 480), ScreenShape.RECTANGLE, hasGps = true,
    )

    public val REDMI_WATCH_3: DeviceProfile = untested(
        "redmi_watch_3", "Redmi Watch 3", DeviceKind.WATCH, ScreenSize(390, 450), ScreenShape.RECTANGLE, hasGps = true,
    )

    public val REDMI_WATCH_3_ACTIVE: DeviceProfile = untested(
        "redmi_watch_3_active", "Redmi Watch 3 Active", DeviceKind.WATCH, ScreenSize(240, 280), ScreenShape.RECTANGLE, hasGps = false,
    )

    public val REDMI_WATCH_4: DeviceProfile = untested(
        "redmi_watch_4", "Redmi Watch 4", DeviceKind.WATCH, ScreenSize(390, 450), ScreenShape.RECTANGLE, hasGps = true,
    )

    public val REDMI_WATCH_5: DeviceProfile = untested(
        "redmi_watch_5", "Redmi Watch 5", DeviceKind.WATCH, ScreenSize(432, 514), ScreenShape.RECTANGLE, hasGps = true,
    )

    public val REDMI_WATCH_5_ACTIVE: DeviceProfile = untested(
        "redmi_watch_5_active", "Redmi Watch 5 Active", DeviceKind.WATCH, ScreenSize(320, 385), ScreenShape.RECTANGLE, hasGps = false,
    )

    /** Sold with and without NFC; the NFC one adds "NFC" to its name. */
    public val REDMI_WATCH_6: DeviceProfile = untested(
        "redmi_watch_6", "Redmi Watch 6", DeviceKind.WATCH, ScreenSize(432, 514), ScreenShape.RECTANGLE, hasGps = true,
        names = listOf("Redmi Watch 6", "Redmi Watch 6 NFC"),
    )

    public val REDMI_WATCH_6_ACTIVE: DeviceProfile = untested(
        "redmi_watch_6_active", "Redmi Watch 6 Active", DeviceKind.WATCH, ScreenSize(390, 450), ScreenShape.RECTANGLE, hasGps = null,
        names = listOf("REDMI Watch 6 Active"),
    )

    /** The name it advertises isn't known yet: matched by its retail name only. */
    public val REDMI_WATCH_6_LITE: DeviceProfile = untested(
        "redmi_watch_6_lite", "Redmi Watch 6 Lite", DeviceKind.WATCH, ScreenSize(410, 502), ScreenShape.RECTANGLE, hasGps = null,
        names = emptyList(),
    )

    /** It advertises as just "Move", too plain to tell apart from other devices, so only its retail name matches. */
    public val REDMI_WATCH_MOVE: DeviceProfile = untested(
        "redmi_watch_move", "Redmi Watch Move", DeviceKind.WATCH, ScreenSize(390, 450), ScreenShape.RECTANGLE, hasGps = null,
        names = emptyList(),
    )

    public val XIAOMI_WATCH_S1: DeviceProfile = untested(
        "xiaomi_watch_s1", "Xiaomi Watch S1", DeviceKind.WATCH, ScreenSize(466, 466), ScreenShape.ROUND, hasGps = true,
    )

    /** It advertises its name without spaces. */
    public val XIAOMI_WATCH_S1_ACTIVE: DeviceProfile = untested(
        "xiaomi_watch_s1_active", "Xiaomi Watch S1 Active", DeviceKind.WATCH, ScreenSize(466, 466), ScreenShape.ROUND, hasGps = true,
        names = listOf("XiaomiWatchS1Active"),
    )

    public val XIAOMI_WATCH_S1_PRO: DeviceProfile = untested(
        "xiaomi_watch_s1_pro", "Xiaomi Watch S1 Pro", DeviceKind.WATCH, ScreenSize(480, 480), ScreenShape.ROUND, hasGps = true,
    )

    /** The eSIM model adds "eSIM" to its name. */
    public val XIAOMI_WATCH_S3: DeviceProfile = untested(
        "xiaomi_watch_s3", "Xiaomi Watch S3", DeviceKind.WATCH, ScreenSize(466, 466), ScreenShape.ROUND, hasGps = true,
        names = listOf("Xiaomi Watch S3", "Xiaomi Watch S3 eSIM"),
    )

    /** The eSIM model adds "eSIM" to its name; the 41 mm model has the same screen size. */
    public val XIAOMI_WATCH_S4: DeviceProfile = untested(
        "xiaomi_watch_s4", "Xiaomi Watch S4", DeviceKind.WATCH, ScreenSize(466, 466), ScreenShape.ROUND, hasGps = true,
        names = listOf("Xiaomi Watch S4", "Xiaomi Watch S4 eSIM"),
    )

    /** Its name carries the case size, e.g. "Xiaomi Watch S5 46mm". */
    public val XIAOMI_WATCH_S5: DeviceProfile = untested(
        "xiaomi_watch_s5", "Xiaomi Watch S5", DeviceKind.WATCH, ScreenSize(480, 480), ScreenShape.ROUND, hasGps = true,
    )

    // Not supported yet. Most connect over Bluetooth LE only, which the app doesn't speak; Wear OS
    // watches pair and log in a different way. They are listed so setup can say so plainly
    // instead of failing to connect.

    public val SMART_BAND_7_PRO: DeviceProfile = unsupported(
        "smart_band_7_pro", "Xiaomi Smart Band 7 Pro", DeviceKind.BAND, Unsupported.BLUETOOTH_LE_ONLY,
        names = listOf("Xiaomi Smart Band 7 Pro"),
    )

    /** The Active bands advertise with or without "Smart": "Xiaomi Band 9 Active A1B2". */
    public val SMART_BAND_8_ACTIVE: DeviceProfile = unsupported(
        "smart_band_8_active", "Xiaomi Smart Band 8 Active", DeviceKind.BAND, Unsupported.BLUETOOTH_LE_ONLY,
        names = listOf("Xiaomi Smart Band 8 Active", "Xiaomi Band 8 Active"),
    )

    public val SMART_BAND_9_ACTIVE: DeviceProfile = unsupported(
        "smart_band_9_active", "Xiaomi Smart Band 9 Active", DeviceKind.BAND, Unsupported.BLUETOOTH_LE_ONLY,
        names = listOf("Xiaomi Smart Band 9 Active", "Xiaomi Band 9 Active"),
    )

    public val SMART_BAND_11_ACTIVE: DeviceProfile = unsupported(
        "smart_band_11_active", "Xiaomi Smart Band 11 Active", DeviceKind.BAND, Unsupported.BLUETOOTH_LE_ONLY,
        names = listOf("Xiaomi Smart Band 11 Active", "Xiaomi Band 11 Active"),
    )

    public val REDMI_SMART_BAND_2: DeviceProfile = unsupported(
        "redmi_smart_band_2", "Redmi Smart Band 2", DeviceKind.BAND, Unsupported.BLUETOOTH_LE_ONLY,
        names = listOf("Redmi Smart Band 2"),
    )

    /** It advertises as "Redmi Band Pro". */
    public val REDMI_SMART_BAND_PRO: DeviceProfile = unsupported(
        "redmi_smart_band_pro", "Redmi Smart Band Pro", DeviceKind.BAND, Unsupported.BLUETOOTH_LE_ONLY,
        names = listOf("Redmi Band Pro"),
    )

    public val REDMI_WATCH_2: DeviceProfile = unsupported(
        "redmi_watch_2", "Redmi Watch 2", DeviceKind.WATCH, Unsupported.BLUETOOTH_LE_ONLY,
        names = listOf("Redmi Watch 2"),
    )

    public val REDMI_WATCH_2_LITE: DeviceProfile = unsupported(
        "redmi_watch_2_lite", "Redmi Watch 2 Lite", DeviceKind.WATCH, Unsupported.BLUETOOTH_LE_ONLY,
        names = listOf("Redmi Watch 2 Lite"),
    )

    public val POCO_WATCH: DeviceProfile = unsupported(
        "poco_watch", "POCO Watch", DeviceKind.WATCH, Unsupported.BLUETOOTH_LE_ONLY,
    )

    public val XIAOMI_WATCH_2: DeviceProfile = unsupported(
        "xiaomi_watch_2", "Xiaomi Watch 2", DeviceKind.WATCH, Unsupported.WEAR_OS,
    )

    public val XIAOMI_WATCH_2_PRO: DeviceProfile = unsupported(
        "xiaomi_watch_2_pro", "Xiaomi Watch 2 Pro", DeviceKind.WATCH, Unsupported.WEAR_OS,
    )

    /** Not the Watch S5, and not a Watch 5 Pro or Lite, should one appear. */
    public val XIAOMI_WATCH_5: DeviceProfile = unsupported(
        "xiaomi_watch_5", "Xiaomi Watch 5", DeviceKind.WATCH, Unsupported.WEAR_OS,
        names = listOf("Xiaomi Watch 5"),
        notNames = listOf("Xiaomi Watch 5 Pro", "Xiaomi Watch 5 Lite"),
    )

    /** A Xiaomi wearable that isn't in the list: nothing is known about it. */
    public val UNRECOGNISED: DeviceProfile = DeviceProfile(
        id = "unrecognised",
        retailName = "Xiaomi wearable",
        tier = SupportTier.UNKNOWN,
    )

    /** Known devices: tested first, then community-tested, untested, and not supported. */
    public val all: List<DeviceProfile> = listOf(
        SMART_BAND_10,
        SMART_BAND_8,
        SMART_BAND_9,
        SMART_BAND_10_PRO,
        SMART_BAND_11,
        REDMI_WATCH_5_LITE,
        SMART_BAND_8_PRO,
        SMART_BAND_9_PRO,
        REDMI_WATCH_3,
        REDMI_WATCH_3_ACTIVE,
        REDMI_WATCH_4,
        REDMI_WATCH_5,
        REDMI_WATCH_5_ACTIVE,
        REDMI_WATCH_6,
        REDMI_WATCH_6_ACTIVE,
        REDMI_WATCH_6_LITE,
        REDMI_WATCH_MOVE,
        XIAOMI_WATCH_S1,
        XIAOMI_WATCH_S1_ACTIVE,
        XIAOMI_WATCH_S1_PRO,
        XIAOMI_WATCH_S3,
        XIAOMI_WATCH_S4,
        XIAOMI_WATCH_S5,
        SMART_BAND_7_PRO,
        SMART_BAND_8_ACTIVE,
        SMART_BAND_9_ACTIVE,
        SMART_BAND_11_ACTIVE,
        REDMI_SMART_BAND_2,
        REDMI_SMART_BAND_PRO,
        REDMI_WATCH_2,
        REDMI_WATCH_2_LITE,
        POCO_WATCH,
        XIAOMI_WATCH_2,
        XIAOMI_WATCH_2_PRO,
        XIAOMI_WATCH_5,
    )

    /** Names a Xiaomi wearable's Bluetooth name starts with, as far as anyone has seen. */
    private val XIAOMI_BRANDS = listOf("Xiaomi", "Redmi")

    /** The device whose model code prefix [modelCode] starts with (longest prefix wins); null if none. */
    public fun byModelCode(modelCode: String?): DeviceProfile? {
        val code = modelCode?.trim().orEmpty()
        if (code.isEmpty()) return null
        return longest(code, wholeWord = false, excluded = { emptyList() }) { it.modelCodePrefixes }
    }

    /**
     * The device a Bluetooth or Mi Fitness name belongs to; null if none. The longest matching
     * name wins and a match must end at a word boundary, so "Xiaomi Smart Band 10 Pro" is the
     * Pro, and "Xiaomi Smart Band 100" is not a Band 10. A device never matches a name that starts
     * with one of its [DeviceProfile.notNamePrefixes].
     */
    public fun byName(name: String?): DeviceProfile? {
        val n = name?.trim().orEmpty()
        if (n.isEmpty()) return null
        return longest(n, wholeWord = true, excluded = { it.notNamePrefixes }) { it.namePrefixes }
    }

    /**
     * The best guess for a device: by model code if it matches, else by name. A device that
     * matches neither is [UNRECOGNISED] when it reported a model code (only a band that logged in
     * has one) or its name looks like a Xiaomi wearable, and null otherwise.
     *
     * A band that reported a model code has logged in, so it speaks the app's protocol: a name
     * that matches a device marked [DeviceProfile.unsupported] is ignored for it.
     */
    public fun identify(modelCode: String?, name: String?): DeviceProfile? {
        val loggedIn = !modelCode.isNullOrBlank()
        return byModelCode(modelCode)
            ?: byName(name)?.takeUnless { loggedIn && it.unsupported != null }
            ?: UNRECOGNISED.takeIf { loggedIn || looksXiaomi(name) }
    }

    /** Whether [name] starts with a Xiaomi brand. A loose check: a Xiaomi phone or speaker passes too. */
    public fun looksXiaomi(name: String?): Boolean {
        val n = name?.trim().orEmpty()
        return XIAOMI_BRANDS.any { startsWith(n, it, wholeWord = true) }
    }

    /**
     * Sort key for lists of devices to pick from: tested first, then reported to work, then
     * untested and unrecognised Xiaomi devices, then ones that aren't supported, then everything
     * else (null).
     */
    public fun pickOrder(profile: DeviceProfile?): Int = when {
        profile == null -> SupportTier.entries.size + 1
        profile.unsupported != null -> SupportTier.entries.size
        else -> profile.tier.ordinal
    }

    /** An untested device; it advertises [names], its retail name unless said otherwise. */
    private fun untested(
        id: String,
        retailName: String,
        kind: DeviceKind,
        screen: ScreenSize,
        shape: ScreenShape,
        hasGps: Boolean?,
        names: List<String> = listOf(retailName),
    ) = DeviceProfile(
        id = id,
        retailName = retailName,
        bluetoothNamePrefixes = names,
        screen = screen,
        screenShape = shape,
        kind = kind,
        hasGps = hasGps,
        tier = SupportTier.UNKNOWN,
    )

    /** A device that can't work with the app, for [reason]. */
    private fun unsupported(
        id: String,
        retailName: String,
        kind: DeviceKind,
        reason: Unsupported,
        names: List<String> = emptyList(),
        notNames: List<String> = emptyList(),
    ) = DeviceProfile(
        id = id,
        retailName = retailName,
        bluetoothNamePrefixes = names,
        notNamePrefixes = notNames,
        kind = kind,
        tier = SupportTier.UNKNOWN,
        unsupported = reason,
    )

    private fun longest(
        text: String,
        wholeWord: Boolean,
        excluded: (DeviceProfile) -> List<String>,
        prefixes: (DeviceProfile) -> List<String>,
    ): DeviceProfile? =
        all.filter { p -> excluded(p).none { startsWith(text, it, wholeWord) } }
            .flatMap { p -> prefixes(p).map { it to p } }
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
