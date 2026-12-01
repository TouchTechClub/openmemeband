package club.touchtech.openmemeband.protocol.features

/**
 * The capability word a band sends in its login confirmation
 * ([club.touchtech.openmemeband.protocol.session.BandEvent.Capabilities]). The bits say which
 * features the band has; only the ones we use are named here.
 * See spec-display-layout.md §1 and spec-worldclock-reminders.md §3.
 */
public data class BandCapabilities(val device: Long) {
    /** Always-on display exists (System.11, 2/65 and 2/66). */
    public val alwaysOnDisplay: Boolean get() = has(AOD)

    /** The task list has done state: it is "Tasks" instead of "Event reminders". */
    public val tasks: Boolean get() = has(TODO)

    /** Vibration patterns (2/46 and friends) need this bit. Set on a test Band 10 (0xf7efff3f). */
    public val vibrationPatterns: Boolean get() = has(VIBRATE_MODE)

    public fun has(bit: Long): Boolean = device and bit != 0L

    override fun toString(): String = "0x" + device.toString(16)

    public companion object {
        public const val VIBRATE_MODE: Long = 0x800
        public const val AOD: Long = 0x10000
        public const val TODO: Long = 0x20000
    }
}
