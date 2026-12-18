package club.touchtech.openmemeband.protocol.rules

/** What to do when `TelephonyManager.EXTRA_STATE_RINGING` arrives. */
public sealed interface CallRingingAction {
    /** Nothing to send to the band (calls off, duplicate broadcast, or already suppressed). */
    public data object Ignore : CallRingingAction

    /** First broadcast of a call suppressed because the phone screen is on and unlocked. */
    public data object Suppressed : CallRingingAction

    /** Send (or update) the incoming call screen on the band. [first] is true on the first alert for this call. */
    public data class Alert(val number: String?, val first: Boolean) : CallRingingAction {
        override fun toString(): String = "Alert(hasNumber=${number != null}, first=$first)"
    }
}

/**
 * Pure call-alert state machine: decides whether a phone state change alerts the band, updates an
 * already-shown call with the caller's number, suppresses it while the phone is actively in use,
 * or closes the band's call screen. Tested without a phone.
 *
 * Threading: callers must serialize [initScreen], [onScreenOn], [onScreenOff], [onRinging], and
 * [onCallEnded] (for example via `@Synchronized`). Only [ringing] may be read from other threads.
 */
public class CallAlertTracker(private val wakeGraceMs: Long = DEFAULT_WAKE_GRACE_MS) {
    @Volatile
    public var ringing: Boolean = false
        private set

    private var shownNumber: String? = null
    private var suppressed: Boolean = false
    private var suppressedNumber: String? = null
    private var screenAlreadyOn: Boolean = false
    private var screenOnSinceMs: Long? = null

    /** Records whether the screen was already interactive when call monitoring started. */
    public fun initScreen(interactive: Boolean) {
        screenAlreadyOn = interactive
        screenOnSinceMs = null
    }

    /** Records `Intent.ACTION_SCREEN_ON` at monotonic time [nowMs]. */
    public fun onScreenOn(nowMs: Long) {
        if (!screenAlreadyOn && screenOnSinceMs == null) screenOnSinceMs = nowMs
    }

    /** Records `Intent.ACTION_SCREEN_OFF`. */
    public fun onScreenOff() {
        screenAlreadyOn = false
        screenOnSinceMs = null
    }

    /**
     * Handles `EXTRA_STATE_RINGING` at monotonic time [nowMs].
     *
     * Android often sends RINGING twice (one without the number and one with it, in either order).
     * Once a call is suppressed it stays suppressed for its remaining broadcasts (even if the user
     * turns the screen off to silence it), while a clearly distinct caller number without an
     * intervening `OFFHOOK`/`IDLE` is re-evaluated as a new call. Conversely, if the band is
     * already alerting, a follow-up broadcast carrying a number updates the band instead of being
     * dropped.
     *
     * To avoid suppressing calls that wake a pocketed phone (both on the lock screen and when
     * screen lock is disabled or delayed), the phone only counts as actively in use when
     * [screenInteractive] is true, [keyguardLocked] is false, and the screen was already on for at
     * least [wakeGraceMs] before the ring arrived.
     */
    public fun onRinging(
        callsOn: Boolean,
        skipWhenScreenOn: Boolean,
        screenInteractive: Boolean,
        keyguardLocked: Boolean,
        number: String?,
        nowMs: Long = 0L,
    ): CallRingingAction {
        if (!callsOn) return CallRingingAction.Ignore
        if (suppressed) {
            if (number != null && suppressedNumber != null && number != suppressedNumber) {
                // Distinct caller arrived without an intervening OFFHOOK/IDLE: re-evaluate fresh.
                suppressed = false
                suppressedNumber = null
            } else {
                if (suppressedNumber == null && number != null) suppressedNumber = number
                return CallRingingAction.Ignore
            }
        }
        if (ringing) {
            if (number == null || number == shownNumber) return CallRingingAction.Ignore
            shownNumber = number
            return CallRingingAction.Alert(number = number, first = false)
        }
        if (skipWhenScreenOn && isPhoneInUse(screenInteractive, keyguardLocked, nowMs)) {
            suppressed = true
            suppressedNumber = number
            return CallRingingAction.Suppressed
        }
        ringing = true
        shownNumber = number
        return CallRingingAction.Alert(number = number, first = true)
    }

    /**
     * Handles `EXTRA_STATE_OFFHOOK` and `EXTRA_STATE_IDLE`.
     * Returns true when a call alert was shown on the band and should now be closed.
     */
    public fun onCallEnded(): Boolean {
        suppressed = false
        suppressedNumber = null
        if (!ringing) return false
        ringing = false
        shownNumber = null
        return true
    }

    private fun isPhoneInUse(screenInteractive: Boolean, keyguardLocked: Boolean, nowMs: Long): Boolean {
        if (!screenInteractive || keyguardLocked) return false
        if (screenAlreadyOn) return true
        val since = screenOnSinceMs ?: return false
        return nowMs - since >= wakeGraceMs
    }

    public companion object {
        /** Screen must have been interactive for at least this long to rule out wake-on-ring. */
        public const val DEFAULT_WAKE_GRACE_MS: Long = 3_000L
    }
}
