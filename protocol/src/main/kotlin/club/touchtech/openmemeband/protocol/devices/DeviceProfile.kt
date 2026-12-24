package club.touchtech.openmemeband.protocol.devices

/** Worn as a band (a strap with a narrow screen) or as a watch. */
public enum class DeviceKind { BAND, WATCH }

/** The outline of a device's screen. */
public enum class ScreenShape { CAPSULE, RECTANGLE, ROUND }

/** How far OpenMemeBand is known to work on a device. */
public enum class SupportTier {
    /** Tested by the people who build the app. */
    TESTED,

    /** Users report that most things work; nobody on the team has tested it. */
    COMMUNITY_TESTED,

    /** Nobody has reported on it yet, or it's a Xiaomi wearable the app doesn't know. Shown as "Untested". */
    UNKNOWN,
}

/** Why a device can't work with OpenMemeBand yet, whatever else is known about it. */
public enum class Unsupported {
    /** It only connects over Bluetooth LE; the app connects over classic Bluetooth. */
    BLUETOOTH_LE_ONLY,

    /** A Wear OS watch: it pairs and logs in a different way. */
    WEAR_OS,

    /**
     * It pairs straight with the phone using a code, with no Xiaomi account, and logs in with what
     * that pairing gives it. The app can't pair that way yet.
     */
    LOCAL_PAIRING,
}

/** A screen's size in pixels. */
public data class ScreenSize(val widthPx: Int, val heightPx: Int) {
    /** Width over height. */
    val aspect: Float get() = widthPx.toFloat() / heightPx
}

/**
 * What OpenMemeBand knows about one device model. Screens and GPS are public specs, names are the
 * ones the device advertises, what it never offers comes from its published feature list, and
 * model codes come from a band that logged in. Fields nobody knows yet are null or empty, never
 * guessed: logs shared from a connected device fill them in.
 */
public data class DeviceProfile(
    /** Stable id for settings and logs, e.g. `smart_band_10`. */
    val id: String,
    /** The name the device is sold under, e.g. "Xiaomi Smart Band 10". */
    val retailName: String,
    /** Starts of the Bluetooth name the device advertises with (it adds a short tail such as "A1B2"), where known. */
    val bluetoothNamePrefixes: List<String> = emptyList(),
    /**
     * Names that start like one of this device's but belong to another device, so they don't
     * match it: "Xiaomi Watch 5 Pro" is not a Xiaomi Watch 5.
     */
    val notNamePrefixes: List<String> = emptyList(),
    /** Confirmed starts of the model code the device reports after login, e.g. `M2459` for `M2459B1`. */
    val modelCodePrefixes: List<String> = emptyList(),
    /**
     * The model ids Mi Fitness logs for the device next to its name, e.g. `miwear.watch.o66gl`, one
     * per edition. They still tell the device apart when it was renamed or its name is too plain.
     */
    val miFitnessModels: List<String> = emptyList(),
    val screen: ScreenSize? = null,
    val screenShape: ScreenShape? = null,
    val kind: DeviceKind? = null,
    /** Whether the device has its own GPS; null when not known. */
    val hasGps: Boolean? = null,
    val tier: SupportTier,
    /** Feature keys ([FeatureKeys]) the device is known never to offer: hidden, and never asked for. */
    val neverOffers: Set<String> = emptySet(),
    /**
     * The face build this device installs, e.g. `band-212x520`; faces are built per screen size and
     * format. Null when no face build exists for it.
     */
    val faceTarget: String? = null,
    /** True when installing a band app (.rpk) is known to fail on this device. */
    val bandAppsFail: Boolean = false,
    /** Set when the device is known not to work with the app at all, with the reason. */
    val unsupported: Unsupported? = null,
    /**
     * True when the device expects the old codes for Indonesian (`in`) and Hebrew (`iw`) in the
     * language setting, rather than `id` and `he` ([BandLanguage]).
     */
    val legacyLanguageCodes: Boolean = false,
    /**
     * True when the device works out a nightly HRV itself (all-day sleep v6). It has its own scale,
     * so the app's RMSSD is never sent to it.
     */
    val ownNightlyHrv: Boolean = false,
) {
    /** Width over height of the screen: from [screen], or 1 for a round one of unknown size; null when unknown. */
    val screenAspect: Float? get() = screen?.aspect ?: if (screenShape == ScreenShape.ROUND) 1f else null

    /** Tested or reported to work. A device that is [unsupported] never is. */
    val isRecognised: Boolean get() = tier != SupportTier.UNKNOWN && unsupported == null

    /**
     * Names this device is matched by: its advertised Bluetooth prefixes, then its retail name.
     * The Band 10 advertises and appears in Mi Fitness under its retail name plus a tail; the
     * retail name is assumed to work the same way on the others until their logs say otherwise.
     */
    val namePrefixes: List<String> get() = (bluetoothNamePrefixes + retailName).distinct()
}
