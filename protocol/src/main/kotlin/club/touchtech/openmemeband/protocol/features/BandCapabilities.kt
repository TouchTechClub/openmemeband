package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.devices.FeatureKeys

/**
 * The capability word a band sends in its login confirmation
 * ([club.touchtech.openmemeband.protocol.session.BandEvent.Capabilities]). The bits say which
 * features the band has; only the ones we use are named here.
 * See spec-band-settings-extra.md §8, spec-display-layout.md §1 and spec-worldclock-reminders.md §3.
 *
 * Set bits over-report: a test Band 10 sets the always-on display bit but refuses that setting.
 * So a set bit is only a hint, and the band's answer decides. A clear bit is reliable: the band
 * has no such feature, and the app hides it without asking ([rulesOut]).
 */
public data class BandCapabilities(val device: Long) {
    /** Always-on display exists (System.11, 2/65 and 2/66). */
    public val alwaysOnDisplay: Boolean get() = has(AOD)

    /** The task list has done state: it is "Tasks" instead of "Event reminders". */
    public val tasks: Boolean get() = has(TODO)

    /** Vibration patterns (2/46 and friends) need this bit. Set on a test Band 10 (0xf7efff3f). */
    public val vibrationPatterns: Boolean get() = has(VIBRATE_MODE)

    public fun has(bit: Long): Boolean = device and bit != 0L

    /** Feature keys ([FeatureKeys]) whose bit in [FEATURE_BITS] is clear: the band doesn't have them. */
    public fun rulesOut(): Set<String> = FEATURE_BITS.filterValues { !has(it) }.keys

    override fun toString(): String = "0x" + device.toString(16)

    public companion object {
        public const val WEAR_MODE: Long = 0x400
        public const val VIBRATE_MODE: Long = 0x800
        public const val VITALITY_REMIND: Long = 0x1000
        public const val GOAL_REACHED: Long = 0x2000
        public const val AOD: Long = 0x10000
        public const val TODO: Long = 0x20000

        /**
         * Feature key → the bit it needs. When the bit is clear the feature is hidden and never
         * asked for; when it's set, the band still has to answer (spec-band-settings-extra.md §8).
         */
        public val FEATURE_BITS: Map<String, Long> = mapOf(
            FeatureKeys.setting(SettingKind.WEAR_MODE) to WEAR_MODE,
            FeatureKeys.VIBRATION_PATTERNS to VIBRATE_MODE,
            FeatureKeys.setting(SettingKind.VITALITY_REMINDER) to VITALITY_REMIND,
            FeatureKeys.setting(SettingKind.GOAL_ALERT) to GOAL_REACHED,
            FeatureKeys.setting(SettingKind.ALWAYS_ON_DISPLAY) to AOD,
        )
    }
}
