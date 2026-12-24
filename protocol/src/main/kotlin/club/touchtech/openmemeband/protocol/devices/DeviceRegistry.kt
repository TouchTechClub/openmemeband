package club.touchtech.openmemeband.protocol.devices

import club.touchtech.openmemeband.protocol.features.SettingKind

// Setting keys that devices' [DeviceProfile.neverOffers] lists below use often.
private val RAISE_TO_WAKE = FeatureKeys.setting(SettingKind.RAISE_TO_WAKE)
private val SLEEP_MODE = FeatureKeys.setting(SettingKind.SLEEP_MODE)
private val NIGHT_MODE = FeatureKeys.setting(SettingKind.NIGHT_MODE)

/**
 * Every device OpenMemeBand knows, and lookups by the model code a band reports after login, by
 * the name it advertises with (the same name Mi Fitness logs), or by the model id Mi Fitness logs
 * next to that name.
 *
 * Screen sizes, shapes and GPS are the devices' public specs, and names are the ones each device
 * advertises. Model codes are only filled in once confirmed on a device. Anything left null or
 * empty is unknown, not absent: logs shared from a connected device should fill it.
 *
 * What a device never offers comes from its model's published feature list: raise to wake, sleep
 * mode, night mode, SOS, camera remote and world clocks are hidden where the list leaves them out.
 * For a model sold in several editions, only what none of them has is hidden. The Band 10's list is
 * the one tested on the band itself.
 *
 * Some older models expect the old codes for Indonesian and Hebrew in the language setting
 * ([DeviceProfile.legacyLanguageCodes]).
 */
public object DeviceRegistry {
    /**
     * Model M2459B1, fw 3.2.7 is the test band. The Ceramic and Glimmer editions advertise the same
     * name, so they match this profile too.
     */
    public val SMART_BAND_10: DeviceProfile = DeviceProfile(
        id = "smart_band_10",
        retailName = "Xiaomi Smart Band 10",
        bluetoothNamePrefixes = listOf("Xiaomi Smart Band 10"),
        modelCodePrefixes = listOf("M2459"),
        miFitnessModels = listOf("miwear.watch.o66gl", "miwear.watch.o66glp", "miwear.watch.o66glt"),
        screen = ScreenSize(212, 520),
        screenShape = ScreenShape.CAPSULE,
        kind = DeviceKind.BAND,
        hasGps = false,
        tier = SupportTier.TESTED,
        // Tested on fw 3.2.7, 2026-11-28: always-on display is refused (it's set on the band
        // itself), raise to wake and sleep mode go unanswered, night mode is refused, and there's
        // no SOS or camera remote.
        neverOffers = setOf(
            FeatureKeys.setting(SettingKind.ALWAYS_ON_DISPLAY),
            FeatureKeys.setting(SettingKind.RAISE_TO_WAKE),
            FeatureKeys.setting(SettingKind.SLEEP_MODE),
            FeatureKeys.SOS,
            FeatureKeys.CAMERA_REMOTE,
            NIGHT_MODE,
        ),
        faceTarget = "band-212x520",
    )

    // Community-tested: from user reports. Model codes are not confirmed yet and stay empty until
    // logs from a connected band fill them.

    public val SMART_BAND_9: DeviceProfile = DeviceProfile(
        id = "smart_band_9",
        retailName = "Xiaomi Smart Band 9",
        bluetoothNamePrefixes = listOf("Xiaomi Smart Band 9"),
        miFitnessModels = listOf("miwear.watch.n66gl"),
        screen = ScreenSize(192, 490),
        screenShape = ScreenShape.CAPSULE,
        kind = DeviceKind.BAND,
        hasGps = false,
        tier = SupportTier.COMMUNITY_TESTED,
        neverOffers = setOf(RAISE_TO_WAKE, NIGHT_MODE, FeatureKeys.SOS, FeatureKeys.CAMERA_REMOTE),
        faceTarget = "band-192x490",
    )

    /** The Ceramic and NFC editions advertise the same name, so they match this profile too. */
    public val SMART_BAND_10_PRO: DeviceProfile = DeviceProfile(
        id = "smart_band_10_pro",
        retailName = "Xiaomi Smart Band 10 Pro",
        bluetoothNamePrefixes = listOf("Xiaomi Smart Band 10 Pro"),
        miFitnessModels = listOf("miwear.watch.p67gl", "miwear.watch.p67gln", "miwear.watch.p67glt"),
        screen = ScreenSize(336, 480),
        screenShape = ScreenShape.RECTANGLE,
        kind = DeviceKind.BAND,
        hasGps = true,
        tier = SupportTier.COMMUNITY_TESTED,
        neverOffers = setOf(RAISE_TO_WAKE, SLEEP_MODE, NIGHT_MODE, FeatureKeys.SOS, FeatureKeys.CAMERA_REMOTE),
        faceTarget = "band-336x480",
    )

    /**
     * The Ceramic, NFC and Unibody editions advertise the same name, so they match this profile too.
     * A Band 11 Pro, should one appear, is another device.
     */
    public val SMART_BAND_11: DeviceProfile = DeviceProfile(
        id = "smart_band_11",
        retailName = "Xiaomi Smart Band 11",
        bluetoothNamePrefixes = listOf("Xiaomi Smart Band 11"),
        notNamePrefixes = listOf("Xiaomi Smart Band 11 Pro"),
        miFitnessModels = listOf("miwear.watch.q66gl", "miwear.watch.q66gln", "miwear.watch.q66glt", "miwear.watch.q66glu"),
        screen = ScreenSize(212, 520),
        screenShape = ScreenShape.CAPSULE,
        kind = DeviceKind.BAND,
        hasGps = false,
        tier = SupportTier.COMMUNITY_TESTED,
        neverOffers = setOf(RAISE_TO_WAKE, SLEEP_MODE, NIGHT_MODE, FeatureKeys.SOS, FeatureKeys.CAMERA_REMOTE),
        faceTarget = "band-212x520",
        ownNightlyHrv = true,
    )

    /** A user reported that installing a band app fails with an error. */
    public val REDMI_WATCH_5_LITE: DeviceProfile = DeviceProfile(
        id = "redmi_watch_5_lite",
        retailName = "Redmi Watch 5 Lite",
        bluetoothNamePrefixes = listOf("Redmi Watch 5 Lite"),
        miFitnessModels = listOf("lchz.watch.n65bgl"),
        screen = ScreenSize(410, 502),
        screenShape = ScreenShape.RECTANGLE,
        kind = DeviceKind.WATCH,
        hasGps = true,
        tier = SupportTier.COMMUNITY_TESTED,
        neverOffers = setOf(RAISE_TO_WAKE, FeatureKeys.CAMERA_REMOTE),
        bandAppsFail = true,
        legacyLanguageCodes = true,
    )

    // Untested: these connect over classic Bluetooth like the Band 10, but nobody has reported on
    // them yet. The Redmi Watch 3, Redmi Watch 3 Active, Watch S1 and Watch S1 Active may answer
    // with an older connection protocol, which the app then refuses.

    public val SMART_BAND_8_PRO: DeviceProfile = untested(
        "smart_band_8_pro", "Xiaomi Smart Band 8 Pro", DeviceKind.BAND, ScreenSize(336, 480), ScreenShape.RECTANGLE, hasGps = true,
        never = setOf(RAISE_TO_WAKE, NIGHT_MODE, FeatureKeys.SOS, FeatureKeys.CAMERA_REMOTE),
        legacyLanguage = true,
        models = listOf("lchz.watch.m67gl"),
    )

    public val SMART_BAND_9_PRO: DeviceProfile = untested(
        "smart_band_9_pro", "Xiaomi Smart Band 9 Pro", DeviceKind.BAND, ScreenSize(336, 480), ScreenShape.RECTANGLE, hasGps = true,
        never = setOf(RAISE_TO_WAKE, NIGHT_MODE, FeatureKeys.SOS, FeatureKeys.CAMERA_REMOTE),
        faceTarget = "band-336x480",
        models = listOf("miwear.watch.n67gl"),
    )

    public val REDMI_WATCH_3: DeviceProfile = untested(
        "redmi_watch_3", "Redmi Watch 3", DeviceKind.WATCH, ScreenSize(390, 450), ScreenShape.RECTANGLE, hasGps = true,
        never = setOf(RAISE_TO_WAKE, FeatureKeys.CAMERA_REMOTE, FeatureKeys.WORLD_CLOCKS),
        models = listOf("lchz.watch.m65sa"),
    )

    public val REDMI_WATCH_3_ACTIVE: DeviceProfile = untested(
        "redmi_watch_3_active", "Redmi Watch 3 Active", DeviceKind.WATCH, ScreenSize(240, 280), ScreenShape.RECTANGLE, hasGps = false,
        never = setOf(RAISE_TO_WAKE, NIGHT_MODE, FeatureKeys.CAMERA_REMOTE, FeatureKeys.WORLD_CLOCKS),
        models = listOf("lchz.watch.m65a"),
    )

    public val REDMI_WATCH_4: DeviceProfile = untested(
        "redmi_watch_4", "Redmi Watch 4", DeviceKind.WATCH, ScreenSize(390, 450), ScreenShape.RECTANGLE, hasGps = true,
        never = setOf(RAISE_TO_WAKE, NIGHT_MODE, FeatureKeys.CAMERA_REMOTE),
        legacyLanguage = true,
        models = listOf("lchz.watch.n65gl"),
    )

    public val REDMI_WATCH_5: DeviceProfile = untested(
        "redmi_watch_5", "Redmi Watch 5", DeviceKind.WATCH, ScreenSize(432, 514), ScreenShape.RECTANGLE, hasGps = true,
        never = setOf(RAISE_TO_WAKE, NIGHT_MODE, FeatureKeys.CAMERA_REMOTE),
        faceTarget = "watch-432x514",
        models = listOf("miwear.watch.o65w"),
    )

    public val REDMI_WATCH_5_ACTIVE: DeviceProfile = untested(
        "redmi_watch_5_active", "Redmi Watch 5 Active", DeviceKind.WATCH, ScreenSize(320, 385), ScreenShape.RECTANGLE, hasGps = false,
        never = setOf(RAISE_TO_WAKE, FeatureKeys.CAMERA_REMOTE),
        legacyLanguage = true,
        models = listOf("lchz.watch.n65agl"),
    )

    /** The NFC edition advertises the same name, so it matches this profile too. */
    public val REDMI_WATCH_6: DeviceProfile = untested(
        "redmi_watch_6", "Redmi Watch 6", DeviceKind.WATCH, ScreenSize(432, 514), ScreenShape.RECTANGLE, hasGps = true,
        names = listOf("REDMI Watch 6"),
        never = setOf(RAISE_TO_WAKE, SLEEP_MODE, NIGHT_MODE, FeatureKeys.CAMERA_REMOTE),
        faceTarget = "watch-432x514",
        models = listOf("miwear.watch.p65gl", "miwear.watch.p65gln"),
    )

    public val REDMI_WATCH_6_ACTIVE: DeviceProfile = untested(
        "redmi_watch_6_active", "Redmi Watch 6 Active", DeviceKind.WATCH, ScreenSize(390, 450), ScreenShape.RECTANGLE, hasGps = null,
        names = listOf("REDMI Watch 6 Active"),
        never = setOf(RAISE_TO_WAKE, SLEEP_MODE, FeatureKeys.CAMERA_REMOTE),
        models = listOf("miwear.watch.q65agl"),
    )

    public val REDMI_WATCH_6_LITE: DeviceProfile = untested(
        "redmi_watch_6_lite", "Redmi Watch 6 Lite", DeviceKind.WATCH, ScreenSize(410, 502), ScreenShape.RECTANGLE, hasGps = null,
        names = listOf("REDMI Watch 6 Lite"),
        never = setOf(RAISE_TO_WAKE, SLEEP_MODE, FeatureKeys.CAMERA_REMOTE),
        models = listOf("miwear.watch.q65bgl"),
    )

    /**
     * It advertises as just "Move", too plain to tell apart from other devices, so only its retail
     * name matches. Its feature list isn't published, so nothing is hidden for it.
     */
    public val REDMI_WATCH_MOVE: DeviceProfile = untested(
        "redmi_watch_move", "Redmi Watch Move", DeviceKind.WATCH, ScreenSize(390, 450), ScreenShape.RECTANGLE, hasGps = null,
        names = emptyList(),
    )

    public val XIAOMI_WATCH_S1: DeviceProfile = untested(
        "xiaomi_watch_s1", "Xiaomi Watch S1", DeviceKind.WATCH, ScreenSize(466, 466), ScreenShape.ROUND, hasGps = true,
        never = setOf(NIGHT_MODE, FeatureKeys.CAMERA_REMOTE, FeatureKeys.WORLD_CLOCKS),
        models = listOf("midr.watch.k62a"),
    )

    /** It advertises its name without spaces. */
    public val XIAOMI_WATCH_S1_ACTIVE: DeviceProfile = untested(
        "xiaomi_watch_s1_active", "Xiaomi Watch S1 Active", DeviceKind.WATCH, ScreenSize(466, 466), ScreenShape.ROUND, hasGps = true,
        names = listOf("XiaomiWatchS1Active"),
        never = setOf(NIGHT_MODE, FeatureKeys.CAMERA_REMOTE, FeatureKeys.WORLD_CLOCKS),
        models = listOf("midr.watch.k63a"),
    )

    public val XIAOMI_WATCH_S1_PRO: DeviceProfile = untested(
        "xiaomi_watch_s1_pro", "Xiaomi Watch S1 Pro", DeviceKind.WATCH, ScreenSize(480, 480), ScreenShape.ROUND, hasGps = true,
        never = setOf(RAISE_TO_WAKE, NIGHT_MODE, FeatureKeys.CAMERA_REMOTE, FeatureKeys.WORLD_CLOCKS),
        models = listOf("mijia.watch.l61w"),
    )

    /** The eSIM model adds "eSIM" to its name. */
    public val XIAOMI_WATCH_S3: DeviceProfile = untested(
        "xiaomi_watch_s3", "Xiaomi Watch S3", DeviceKind.WATCH, ScreenSize(466, 466), ScreenShape.ROUND, hasGps = true,
        names = listOf("Xiaomi Watch S3", "Xiaomi Watch S3 eSIM"),
        never = setOf(RAISE_TO_WAKE, NIGHT_MODE, FeatureKeys.CAMERA_REMOTE),
        legacyLanguage = true,
        models = listOf("mijia.watch.n62w"),
    )

    /** The eSIM model adds "eSIM" to its name. The 41 mm model and the S4 Sport are their own devices. */
    public val XIAOMI_WATCH_S4: DeviceProfile = untested(
        "xiaomi_watch_s4", "Xiaomi Watch S4", DeviceKind.WATCH, ScreenSize(466, 466), ScreenShape.ROUND, hasGps = true,
        names = listOf("Xiaomi Watch S4", "Xiaomi Watch S4 eSIM"),
        notNames = listOf("Xiaomi Watch S4 Sport"),
        never = setOf(RAISE_TO_WAKE, NIGHT_MODE, FeatureKeys.CAMERA_REMOTE),
        models = listOf("mijia.watch.o62gl"),
    )

    public val XIAOMI_WATCH_S4_41MM: DeviceProfile = untested(
        "xiaomi_watch_s4_41mm", "Xiaomi Watch S4 41mm", DeviceKind.WATCH, ScreenSize(466, 466), ScreenShape.ROUND, hasGps = null,
        never = setOf(RAISE_TO_WAKE, SLEEP_MODE, NIGHT_MODE, FeatureKeys.CAMERA_REMOTE),
        models = listOf("miwear.watch.o63w"),
    )

    /**
     * The Watch S5 comes in two case sizes that advertise the same name, "Xiaomi Watch S5 A1B2", so
     * by name it is either size: a round screen of unknown size. The size profiles below match
     * by their Mi Fitness model id, or by a name that carries the size.
     */
    public val XIAOMI_WATCH_S5: DeviceProfile = untested(
        "xiaomi_watch_s5", "Xiaomi Watch S5", DeviceKind.WATCH, screen = null, ScreenShape.ROUND, hasGps = null,
        never = setOf(RAISE_TO_WAKE, SLEEP_MODE, NIGHT_MODE, FeatureKeys.CAMERA_REMOTE),
    )

    public val XIAOMI_WATCH_S5_41MM: DeviceProfile = untested(
        "xiaomi_watch_s5_41mm", "Xiaomi Watch S5 41mm", DeviceKind.WATCH, ScreenSize(466, 466), ScreenShape.ROUND, hasGps = null,
        never = setOf(RAISE_TO_WAKE, SLEEP_MODE, NIGHT_MODE, FeatureKeys.CAMERA_REMOTE),
        models = listOf("miwear.watch.q63gl"),
    )

    public val XIAOMI_WATCH_S5_46MM: DeviceProfile = untested(
        "xiaomi_watch_s5_46mm", "Xiaomi Watch S5 46mm", DeviceKind.WATCH, ScreenSize(480, 480), ScreenShape.ROUND, hasGps = true,
        never = setOf(RAISE_TO_WAKE, SLEEP_MODE, NIGHT_MODE, FeatureKeys.CAMERA_REMOTE),
        models = listOf("miwear.watch.p62g"),
    )

    // Not supported yet. Most connect over Bluetooth LE only, which the app doesn't speak; Wear OS
    // watches pair and log in a different way, and the Xiaomi Watch 5 pairs without a Xiaomi
    // account. They are listed so setup can say so plainly instead of failing to connect.

    /** It may also advertise as "Kongming". */
    public val MI_SMART_BAND_5: DeviceProfile = unsupported(
        "mi_smart_band_5", "Mi Smart Band 5", DeviceKind.BAND, Unsupported.BLUETOOTH_LE_ONLY,
        ScreenSize(126, 294), ScreenShape.RECTANGLE,
        names = listOf("Mi Smart Band 5", "Kongming"),
    )

    /** The NFC edition advertises the same name. It may also advertise as "Pangu". */
    public val MI_SMART_BAND_6: DeviceProfile = unsupported(
        "mi_smart_band_6", "Mi Smart Band 6", DeviceKind.BAND, Unsupported.BLUETOOTH_LE_ONLY,
        ScreenSize(152, 486), ScreenShape.RECTANGLE,
        names = listOf("Mi Smart Band 6", "Pangu"),
        models = listOf("hmpace.motion.v6", "hmpace.motion.v6nfc"),
    )

    /** The NFC edition advertises the same name. It may also advertise as "L66". Not the Band 7 Pro. */
    public val SMART_BAND_7: DeviceProfile = unsupported(
        "smart_band_7", "Xiaomi Smart Band 7", DeviceKind.BAND, Unsupported.BLUETOOTH_LE_ONLY,
        ScreenSize(192, 490), ScreenShape.CAPSULE,
        names = listOf("Xiaomi Smart Band 7", "L66"),
        models = listOf("hmpace.watch.v7", "hmpace.watch.v7nfc"),
    )

    public val SMART_BAND_7_PRO: DeviceProfile = unsupported(
        "smart_band_7_pro", "Xiaomi Smart Band 7 Pro", DeviceKind.BAND, Unsupported.BLUETOOTH_LE_ONLY,
        ScreenSize(280, 456), ScreenShape.RECTANGLE,
        names = listOf("Xiaomi Smart Band 7 Pro"),
        legacyLanguage = true,
        models = listOf("hqbd3.watch.l67in"),
    )

    public val SMART_BAND_8: DeviceProfile = unsupported(
        "smart_band_8", "Xiaomi Smart Band 8", DeviceKind.BAND, Unsupported.BLUETOOTH_LE_ONLY,
        ScreenSize(192, 490), ScreenShape.CAPSULE,
        names = listOf("Xiaomi Smart Band 8"),
        legacyLanguage = true,
        models = listOf("miwear.watch.m66gl"),
    )

    /** The Active bands advertise with or without "Smart": "Xiaomi Band 9 Active A1B2". */
    public val SMART_BAND_8_ACTIVE: DeviceProfile = unsupported(
        "smart_band_8_active", "Xiaomi Smart Band 8 Active", DeviceKind.BAND, Unsupported.BLUETOOTH_LE_ONLY,
        ScreenSize(172, 320), ScreenShape.RECTANGLE,
        names = listOf("Xiaomi Smart Band 8 Active", "Xiaomi Band 8 Active"),
        models = listOf("mijia.watch.m69bgl"),
    )

    public val SMART_BAND_9_ACTIVE: DeviceProfile = unsupported(
        "smart_band_9_active", "Xiaomi Smart Band 9 Active", DeviceKind.BAND, Unsupported.BLUETOOTH_LE_ONLY,
        ScreenSize(172, 320), ScreenShape.RECTANGLE,
        names = listOf("Xiaomi Smart Band 9 Active", "Xiaomi Band 9 Active"),
        models = listOf("miwear.watch.n69gl"),
    )

    public val SMART_BAND_11_ACTIVE: DeviceProfile = unsupported(
        "smart_band_11_active", "Xiaomi Smart Band 11 Active", DeviceKind.BAND, Unsupported.BLUETOOTH_LE_ONLY,
        ScreenSize(172, 320), ScreenShape.RECTANGLE,
        names = listOf("Xiaomi Smart Band 11 Active", "Xiaomi Band 11 Active"),
        models = listOf("miwear.watch.q69gl"),
    )

    public val MI_SMART_BAND_4C: DeviceProfile = unsupported(
        "mi_smart_band_4c", "Mi Smart Band 4C", DeviceKind.BAND, Unsupported.BLUETOOTH_LE_ONLY,
        ScreenSize(128, 220), ScreenShape.RECTANGLE,
        names = listOf("Mi Smart Band 4C"),
        models = listOf("mijia.watch.band01dist", "mijia.watch.band01me"),
    )

    public val REDMI_SMART_BAND_2: DeviceProfile = unsupported(
        "redmi_smart_band_2", "Redmi Smart Band 2", DeviceKind.BAND, Unsupported.BLUETOOTH_LE_ONLY,
        ScreenSize(172, 320), ScreenShape.RECTANGLE,
        names = listOf("Redmi Smart Band 2"),
        models = listOf("mijia.watch.m69gl"),
    )

    /** It advertises as "Redmi Band Pro". */
    public val REDMI_SMART_BAND_PRO: DeviceProfile = unsupported(
        "redmi_smart_band_pro", "Redmi Smart Band Pro", DeviceKind.BAND, Unsupported.BLUETOOTH_LE_ONLY,
        ScreenSize(194, 368), ScreenShape.RECTANGLE,
        names = listOf("Redmi Band Pro"),
        models = listOf("midr.bracelet.k67"),
    )

    public val REDMI_WATCH_2: DeviceProfile = unsupported(
        "redmi_watch_2", "Redmi Watch 2", DeviceKind.WATCH, Unsupported.BLUETOOTH_LE_ONLY,
        names = listOf("Redmi Watch 2"),
    )

    public val REDMI_WATCH_2_LITE: DeviceProfile = unsupported(
        "redmi_watch_2_lite", "Redmi Watch 2 Lite", DeviceKind.WATCH, Unsupported.BLUETOOTH_LE_ONLY,
        ScreenSize(320, 360), ScreenShape.RECTANGLE,
        names = listOf("Redmi Watch 2 Lite"),
        models = listOf("midr.watch.k65a"),
    )

    public val POCO_WATCH: DeviceProfile = unsupported(
        "poco_watch", "POCO Watch", DeviceKind.WATCH, Unsupported.BLUETOOTH_LE_ONLY,
        ScreenSize(320, 360), ScreenShape.RECTANGLE,
        models = listOf("midr.watch.k65w"),
    )

    public val MI_WATCH_LITE: DeviceProfile = unsupported(
        "mi_watch_lite", "Mi Watch Lite", DeviceKind.WATCH, Unsupported.BLUETOOTH_LE_ONLY,
        ScreenSize(320, 320), ScreenShape.RECTANGLE,
        names = listOf("Mi Watch Lite"),
        models = listOf("mijia.watch.v1dist", "mijia.watch.v1la"),
    )

    /**
     * Also sold as the Mi Watch Color Sport. It advertises as "Mi ColorS". The Mi Watch Color 2 and
     * Mi Watch Revolve are other watches, though their names start with this one's.
     */
    public val MI_WATCH: DeviceProfile = unsupported(
        "mi_watch", "Mi Watch", DeviceKind.WATCH, Unsupported.BLUETOOTH_LE_ONLY,
        ScreenSize(454, 454), ScreenShape.ROUND,
        names = listOf("Mi ColorS"),
        notNames = listOf("Mi Watch Color 2", "Mi Watch Revolve"),
        models = listOf("midr.watch.sportsa"),
    )

    public val XIAOMI_WATCH_2: DeviceProfile = unsupported(
        "xiaomi_watch_2", "Xiaomi Watch 2", DeviceKind.WATCH, Unsupported.WEAR_OS,
        ScreenSize(466, 466), ScreenShape.ROUND,
        legacyLanguage = true,
        models = listOf("mijia.watch.m61c"),
    )

    /** It may also advertise under its model number, M2233W1 or M2234W1. */
    public val XIAOMI_WATCH_2_PRO: DeviceProfile = unsupported(
        "xiaomi_watch_2_pro", "Xiaomi Watch 2 Pro", DeviceKind.WATCH, Unsupported.WEAR_OS,
        ScreenSize(466, 466), ScreenShape.ROUND,
        names = listOf("Xiaomi Watch 2 Pro", "M2233W1", "M2234W1"),
        legacyLanguage = true,
        models = listOf("mijia.watch.m61w", "mijia.watch.m61wl", "mijia.watch.m61twl"),
    )

    /**
     * Not a plain Wear OS watch: it talks to the phone over classic Bluetooth like the bands, but
     * pairs with a code and no Xiaomi account, which the app can't do yet. It may also advertise
     * as "o61w". Not the Watch S5, and not a Watch 5 Pro or Lite, should one appear.
     */
    public val XIAOMI_WATCH_5: DeviceProfile = unsupported(
        "xiaomi_watch_5", "Xiaomi Watch 5", DeviceKind.WATCH, Unsupported.LOCAL_PAIRING,
        ScreenSize(480, 480), ScreenShape.ROUND,
        names = listOf("Xiaomi Watch 5", "o61w"),
        notNames = listOf("Xiaomi Watch 5 Pro", "Xiaomi Watch 5 Lite"),
        models = listOf("miwear.watch.o61w"),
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
        XIAOMI_WATCH_S4_41MM,
        XIAOMI_WATCH_S5,
        XIAOMI_WATCH_S5_41MM,
        XIAOMI_WATCH_S5_46MM,
        MI_SMART_BAND_5,
        MI_SMART_BAND_6,
        SMART_BAND_7,
        SMART_BAND_7_PRO,
        SMART_BAND_8,
        SMART_BAND_8_ACTIVE,
        SMART_BAND_9_ACTIVE,
        SMART_BAND_11_ACTIVE,
        MI_SMART_BAND_4C,
        REDMI_SMART_BAND_2,
        REDMI_SMART_BAND_PRO,
        REDMI_WATCH_2,
        REDMI_WATCH_2_LITE,
        POCO_WATCH,
        MI_WATCH_LITE,
        MI_WATCH,
        XIAOMI_WATCH_2,
        XIAOMI_WATCH_2_PRO,
        XIAOMI_WATCH_5,
    )

    /**
     * Names a Xiaomi wearable's Bluetooth name starts with, as far as anyone has seen. Only a loose
     * hint: a name that is just "Xiaomi" plus something unknown is never taken for a known device.
     */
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

    /**
     * The device [identify] finds, unless it is only [UNRECOGNISED]: what the app shows or exports
     * as the device's name and kind. Null when the device isn't one in the list.
     */
    public fun known(modelCode: String?, name: String?): DeviceProfile? = identify(modelCode, name)?.takeUnless { it == UNRECOGNISED }

    /**
     * The device a model id from Mi Fitness's logs belongs to, such as `miwear.watch.o66gl`; null if
     * none. It must match a whole id.
     */
    public fun byMiFitnessModel(model: String?): DeviceProfile? {
        val m = model?.trim().orEmpty()
        if (m.isEmpty()) return null
        return all.firstOrNull { p -> p.miFitnessModels.any { it.equals(m, ignoreCase = true) } }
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

    /**
     * An untested device; it advertises [names], its retail name unless said otherwise, but not
     * [notNames], Mi Fitness logs it as one of [models], it never offers [never], installs faces
     * built for [faceTarget] and, with [legacyLanguage], takes the old language codes.
     */
    private fun untested(
        id: String,
        retailName: String,
        kind: DeviceKind,
        screen: ScreenSize?,
        shape: ScreenShape,
        hasGps: Boolean?,
        names: List<String> = listOf(retailName),
        notNames: List<String> = emptyList(),
        never: Set<String> = emptySet(),
        faceTarget: String? = null,
        legacyLanguage: Boolean = false,
        models: List<String> = emptyList(),
    ) = DeviceProfile(
        id = id,
        retailName = retailName,
        bluetoothNamePrefixes = names,
        notNamePrefixes = notNames,
        miFitnessModels = models,
        screen = screen,
        screenShape = shape,
        kind = kind,
        hasGps = hasGps,
        tier = SupportTier.UNKNOWN,
        neverOffers = never,
        faceTarget = faceTarget,
        legacyLanguageCodes = legacyLanguage,
    )

    /** A device that can't work with the app, for [reason]; the rest as for [untested]. */
    private fun unsupported(
        id: String,
        retailName: String,
        kind: DeviceKind,
        reason: Unsupported,
        screen: ScreenSize? = null,
        shape: ScreenShape? = null,
        names: List<String> = emptyList(),
        notNames: List<String> = emptyList(),
        legacyLanguage: Boolean = false,
        models: List<String> = emptyList(),
    ) = DeviceProfile(
        id = id,
        retailName = retailName,
        bluetoothNamePrefixes = names,
        notNamePrefixes = notNames,
        miFitnessModels = models,
        screen = screen,
        screenShape = shape,
        kind = kind,
        tier = SupportTier.UNKNOWN,
        unsupported = reason,
        legacyLanguageCodes = legacyLanguage,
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
