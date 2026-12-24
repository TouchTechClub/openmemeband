package club.touchtech.openmemeband.protocol.devices

import club.touchtech.openmemeband.protocol.features.SettingKind

/**
 * Names for features a band may or may not offer, shared by [DeviceProfile.neverOffers] and the
 * app, which remembers per band what it has answered under the same keys.
 */
public object FeatureKeys {
    public const val SOS: String = "sos"
    public const val CAMERA_REMOTE: String = "camera_remote"
    public const val ALARMS: String = "alarms"
    public const val WORLD_CLOCKS: String = "world_clocks"
    public const val TASKS: String = "tasks"

    /** Sleep results with a score, sent to the band's sleep screen (8/41). */
    public const val SLEEP_RESULTS: String = "sleep_results"

    /** Nightly HRV sent to the band (8/113). */
    public const val SLEEP_HRV: String = "sleep_hrv"

    /** Quick apps (.rpk): the band's app list read (20/0). */
    public const val BAND_APPS: String = "band_apps"

    /**
     * Custom vibration patterns (2/46 and friends, spec-vibration.md). The app has no page for
     * them yet; the key lets the capability word rule them out ([club.touchtech.openmemeband.protocol.features.BandCapabilities]).
     */
    public const val VIBRATION_PATTERNS: String = "vibration_patterns"

    /** The key for one device setting, e.g. `setting_always_on_display`. */
    public fun setting(kind: SettingKind): String = "setting_" + kind.name.lowercase()
}
