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
    COMMUNITY_REPORTED,

    /** A Xiaomi wearable the app doesn't know yet. */
    UNKNOWN,
}

/** A screen's size in pixels. */
public data class ScreenSize(val widthPx: Int, val heightPx: Int) {
    /** Width over height. */
    val aspect: Float get() = widthPx.toFloat() / heightPx
}

/**
 * What OpenMemeBand knows about one device model. Fields that aren't confirmed yet are null or
 * empty, never guessed: a device report fills them in.
 */
public data class DeviceProfile(
    /** Stable id for settings and logs, e.g. `smart_band_10`. */
    val id: String,
    /** The name the device is sold under, e.g. "Xiaomi Smart Band 10". */
    val retailName: String,
    /** Confirmed starts of the Bluetooth name the device advertises with (it adds a short tail such as "A1B2"). */
    val bluetoothNamePrefixes: List<String> = emptyList(),
    /** Confirmed starts of the model code the device reports after login, e.g. `M2459` for `M2459B1`. */
    val modelCodePrefixes: List<String> = emptyList(),
    val screen: ScreenSize? = null,
    val screenShape: ScreenShape? = null,
    val kind: DeviceKind? = null,
    /** Whether the device has its own GPS; null when not known. */
    val hasGps: Boolean? = null,
    val tier: SupportTier,
    /** Feature keys ([FeatureKeys]) the device is known never to offer: hidden, and never asked for. */
    val neverOffers: Set<String> = emptySet(),
    /** True when installing a band app (.rpk) is known to fail on this device. */
    val bandAppsFail: Boolean = false,
) {
    /** Tested or reported to work. */
    val isRecognised: Boolean get() = tier != SupportTier.UNKNOWN

    /**
     * Names this device is matched by: its confirmed Bluetooth prefixes, then its retail name.
     * The Band 10 advertises and appears in Mi Fitness under its retail name plus a tail; the
     * retail name is assumed to work the same way on the others until a device report says otherwise.
     */
    val namePrefixes: List<String> get() = (bluetoothNamePrefixes + retailName).distinct()
}
