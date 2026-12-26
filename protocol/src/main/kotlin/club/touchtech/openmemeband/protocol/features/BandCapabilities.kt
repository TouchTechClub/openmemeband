package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.devices.FeatureKeys

/**
 * The capability words a band sends in its login confirmation
 * ([club.touchtech.openmemeband.protocol.session.BandEvent.Capabilities]): [device] (the first
 * word), [v2] and [v3], each null when the band left it out. The bits say which features the band
 * has; only the ones we use are named here.
 * See spec-band-settings-extra.md §8, spec-display-layout.md §1 and spec-worldclock-reminders.md §3.
 *
 * Set bits over-report: a test Band 10 sets the always-on display bit but refuses that setting.
 * So a set bit is only a hint, and the band's answer decides. A clear bit is reliable: the band
 * has no such feature, and the app hides it without asking ([rulesOut]).
 *
 * A word the band didn't send says nothing: the features it covers are unknown (null), never
 * absent, and nothing is ruled out by it.
 */
public data class BandCapabilities(val device: Long?, val v2: Long? = null, val v3: Long? = null) {
    /** Always-on display exists (System.11, 2/65 and 2/66); null without the first word. */
    public val alwaysOnDisplay: Boolean? get() = has(AOD)

    /** The task list has done state: it is "Tasks" instead of "Event reminders". Null without the first word. */
    public val tasks: Boolean? get() = has(TODO)

    /** The band keeps a week of sleep results (8/41), not just last night's. Null without the first word. */
    public val sleepWeek: Boolean? get() = has(SLEEP_WEEK)

    /** Vibration patterns (2/46 and friends) need this bit. Set on a test Band 10 (0xf7efff3f). */
    public val vibrationPatterns: Boolean? get() = has(VIBRATE_MODE)

    /**
     * The band can be worn on a necklace, and has no shoe clip mode (third word). It also offers
     * wear mode when the first word's [WEAR_MODE] bit is clear (spec-band-settings-extra.md §6).
     * Null without the third word.
     */
    public val necklaceMode: Boolean? get() = hasV3(V3_NECKLACE_MODE)

    /**
     * Wear mode exists: the first word's [WEAR_MODE] bit, or [necklaceMode]. False only when both
     * words were sent and neither has its bit; null when that can't be told.
     */
    public val wearMode: Boolean? get() = when {
        has(WEAR_MODE) == true || necklaceMode == true -> true
        has(WEAR_MODE) == false && necklaceMode == false -> false
        else -> null
    }

    /**
     * The band reports face changes made on the band itself (4/15, [FaceEvent]); second word.
     * Without it, re-read the face list instead (spec-watchfaces-apps.md §1.8). Null without the
     * second word.
     */
    public val faceEvents: Boolean? get() = hasV2(V2_FACE_EVENTS)

    /** A bit of the first word; null when the band sent none. */
    public fun has(bit: Long): Boolean? = device?.let { it and bit != 0L }

    /** A bit of the second word; null when the band sent none. */
    public fun hasV2(bit: Long): Boolean? = v2?.let { it and bit != 0L }

    /** A bit of the third word; null when the band sent none. */
    public fun hasV3(bit: Long): Boolean? = v3?.let { it and bit != 0L }

    /**
     * Feature keys ([FeatureKeys]) the words say the band doesn't have: a clear bit in
     * [FEATURE_BITS], except wear mode, which only goes when [wearMode] is false. Nothing goes for
     * a word the band didn't send.
     */
    public fun rulesOut(): Set<String> = FEATURE_BITS.filter { (key, bit) ->
        if (key == WEAR_MODE_KEY) wearMode == false else has(bit) == false
    }.keys

    /** `0xf7efff3f`, plus `v2 0x…` and `v3 0x…` for the words the band sent; "none sent" for none. */
    override fun toString(): String =
        listOfNotNull(device?.let(::hex), v2?.let { "v2 " + hex(it) }, v3?.let { "v3 " + hex(it) }).joinToString().ifEmpty { "none sent" }

    private fun hex(word: Long) = "0x" + java.lang.Long.toUnsignedString(word, 16)

    public companion object {
        public const val SLEEP_WEEK: Long = 0x20
        public const val WEAR_MODE: Long = 0x400
        public const val VIBRATE_MODE: Long = 0x800
        public const val VITALITY_REMIND: Long = 0x1000
        public const val GOAL_REACHED: Long = 0x2000
        public const val AOD: Long = 0x10000
        public const val TODO: Long = 0x20000

        /** Second word: the band sends face events (4/15). */
        public const val V2_FACE_EVENTS: Long = 0x400000

        /** Third word: necklace wear mode; the shoe clip mode isn't offered then. */
        public const val V3_NECKLACE_MODE: Long = 0x4000000

        private val WEAR_MODE_KEY = FeatureKeys.setting(SettingKind.WEAR_MODE)

        /**
         * Feature key → the first-word bit it needs. When the bit is clear the feature is hidden and
         * never asked for; when it's set, the band still has to answer (spec-band-settings-extra.md §8).
         * Wear mode also counts as there when the third word has [V3_NECKLACE_MODE] ([rulesOut]).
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
