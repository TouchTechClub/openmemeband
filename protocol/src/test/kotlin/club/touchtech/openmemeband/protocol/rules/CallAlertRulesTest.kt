package club.touchtech.openmemeband.protocol.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CallAlertRulesTest {
    private fun activeTracker(screenOnAt: Long = 1_000L): CallAlertTracker =
        CallAlertTracker(wakeGraceMs = 3_000L).apply { onScreenOn(screenOnAt) }

    @Test
    fun `suppresses call when screen is on and unlocked, including follow-up broadcast with number`() {
        val tracker = activeTracker(screenOnAt = 1_000L)

        assertEquals(
            CallRingingAction.Suppressed,
            tracker.onRinging(callsOn = true, skipWhenScreenOn = true, screenInteractive = true, keyguardLocked = false, number = null, nowMs = 5_000L),
        )
        assertFalse(tracker.ringing)

        // Second RINGING broadcast with caller number stays suppressed and does not double-count.
        assertEquals(
            CallRingingAction.Ignore,
            tracker.onRinging(callsOn = true, skipWhenScreenOn = true, screenInteractive = true, keyguardLocked = false, number = "+15551234567", nowMs = 5_050L),
        )
        assertFalse(tracker.ringing)

        // Even if the user turns the screen off mid-ring (e.g. pressing power to silence), it stays suppressed.
        tracker.onScreenOff()
        assertEquals(
            CallRingingAction.Ignore,
            tracker.onRinging(callsOn = true, skipWhenScreenOn = true, screenInteractive = false, keyguardLocked = true, number = "+15551234567", nowMs = 5_500L),
        )
        assertFalse(tracker.ringing)

        // OFFHOOK / IDLE must not send callEnded when the call was suppressed.
        assertFalse(tracker.onCallEnded())
        assertFalse(tracker.onCallEnded())
    }

    @Test
    fun `suppresses call when screen was already on at startup`() {
        val tracker = CallAlertTracker().apply { initScreen(interactive = true) }

        assertEquals(
            CallRingingAction.Suppressed,
            tracker.onRinging(callsOn = true, skipWhenScreenOn = true, screenInteractive = true, keyguardLocked = false, number = "+15551234567", nowMs = 100L),
        )
        assertFalse(tracker.ringing)
    }

    @Test
    fun `alerts band when incoming call wakes a phone without keyguard or before lock delay`() {
        val tracker = CallAlertTracker(wakeGraceMs = 3_000L).apply { initScreen(interactive = false) }

        // Case 1: RINGING arrives while screen is interactive, before ACTION_SCREEN_ON is delivered.
        assertEquals(
            CallRingingAction.Alert(number = null, first = true),
            tracker.onRinging(callsOn = true, skipWhenScreenOn = true, screenInteractive = true, keyguardLocked = false, number = null, nowMs = 1_000L),
        )
        assertTrue(tracker.onCallEnded())

        // Case 2: ACTION_SCREEN_ON arrives just before RINGING (within wake grace window).
        tracker.onScreenOff()
        tracker.onScreenOn(nowMs = 10_000L)
        assertEquals(
            CallRingingAction.Alert(number = "+15550002222", first = true),
            tracker.onRinging(callsOn = true, skipWhenScreenOn = true, screenInteractive = true, keyguardLocked = false, number = "+15550002222", nowMs = 10_500L),
        )
        assertTrue(tracker.ringing)
        assertTrue(tracker.onCallEnded())
    }

    @Test
    fun `alerts band when incoming call wakes the lockscreen`() {
        val tracker = activeTracker(screenOnAt = 1_000L)

        // Even if screen was interactive for > grace ms, keyguardLocked == true means lock screen.
        assertEquals(
            CallRingingAction.Alert(number = null, first = true),
            tracker.onRinging(callsOn = true, skipWhenScreenOn = true, screenInteractive = true, keyguardLocked = true, number = null, nowMs = 10_000L),
        )
        assertTrue(tracker.ringing)

        // Follow-up RINGING broadcast updates the band with the caller's number.
        assertEquals(
            CallRingingAction.Alert(number = "+15551234567", first = false),
            tracker.onRinging(callsOn = true, skipWhenScreenOn = true, screenInteractive = true, keyguardLocked = true, number = "+15551234567", nowMs = 10_050L),
        )
        assertTrue(tracker.ringing)

        // Duplicate broadcast with same number or null is ignored.
        assertEquals(
            CallRingingAction.Ignore,
            tracker.onRinging(callsOn = true, skipWhenScreenOn = true, screenInteractive = true, keyguardLocked = true, number = "+15551234567", nowMs = 10_100L),
        )
        assertEquals(
            CallRingingAction.Ignore,
            tracker.onRinging(callsOn = true, skipWhenScreenOn = true, screenInteractive = true, keyguardLocked = true, number = null, nowMs = 10_150L),
        )

        // OFFHOOK closes the band's call screen once; subsequent IDLE is a no-op.
        assertTrue(tracker.onCallEnded())
        assertFalse(tracker.ringing)
        assertFalse(tracker.onCallEnded())
    }

    @Test
    fun `handles number-first followed by null broadcast for both suppressed and displayed calls`() {
        val tracker = activeTracker(screenOnAt = 1_000L)

        // Suppressed: number first, then null.
        assertEquals(
            CallRingingAction.Suppressed,
            tracker.onRinging(callsOn = true, skipWhenScreenOn = true, screenInteractive = true, keyguardLocked = false, number = "+15551112222", nowMs = 5_000L),
        )
        assertEquals(
            CallRingingAction.Ignore,
            tracker.onRinging(callsOn = true, skipWhenScreenOn = true, screenInteractive = true, keyguardLocked = false, number = null, nowMs = 5_050L),
        )
        assertFalse(tracker.onCallEnded())

        // Displayed: number first, then null.
        assertEquals(
            CallRingingAction.Alert(number = "+15551112222", first = true),
            tracker.onRinging(callsOn = true, skipWhenScreenOn = true, screenInteractive = false, keyguardLocked = true, number = "+15551112222", nowMs = 6_000L),
        )
        assertEquals(
            CallRingingAction.Ignore,
            tracker.onRinging(callsOn = true, skipWhenScreenOn = true, screenInteractive = false, keyguardLocked = true, number = null, nowMs = 6_050L),
        )
        assertTrue(tracker.onCallEnded())
    }

    @Test
    fun `distinct caller arriving without intervening call end is re-evaluated`() {
        val tracker = activeTracker(screenOnAt = 1_000L)

        // First call suppressed (null then number A).
        assertEquals(
            CallRingingAction.Suppressed,
            tracker.onRinging(callsOn = true, skipWhenScreenOn = true, screenInteractive = true, keyguardLocked = false, number = null, nowMs = 5_000L),
        )
        assertEquals(
            CallRingingAction.Ignore,
            tracker.onRinging(callsOn = true, skipWhenScreenOn = true, screenInteractive = true, keyguardLocked = false, number = "+15551110000", nowMs = 5_050L),
        )

        // Distinct caller B arrives without OFFHOOK/IDLE while still unlocked -> new Suppressed.
        assertEquals(
            CallRingingAction.Suppressed,
            tracker.onRinging(callsOn = true, skipWhenScreenOn = true, screenInteractive = true, keyguardLocked = false, number = "+15552220000", nowMs = 6_000L),
        )

        // Distinct caller C arrives without OFFHOOK/IDLE after phone is locked -> alerts band!
        tracker.onScreenOff()
        assertEquals(
            CallRingingAction.Alert(number = "+15553330000", first = true),
            tracker.onRinging(callsOn = true, skipWhenScreenOn = true, screenInteractive = false, keyguardLocked = true, number = "+15553330000", nowMs = 7_000L),
        )
        assertTrue(tracker.ringing)
        assertTrue(tracker.onCallEnded())
    }

    @Test
    fun `alerts band when screen is off even if keyguard is not locked yet`() {
        // The phone was in use, and the screen-off broadcast has not arrived yet.
        val tracker = CallAlertTracker().apply { initScreen(interactive = true) }

        assertEquals(
            CallRingingAction.Alert(number = "+15550001111", first = true),
            tracker.onRinging(callsOn = true, skipWhenScreenOn = true, screenInteractive = false, keyguardLocked = false, number = "+15550001111", nowMs = 5_000L),
        )
        assertTrue(tracker.ringing)
        assertTrue(tracker.onCallEnded())
        assertFalse(tracker.ringing)
    }

    @Test
    fun `alerts band when option is off even if screen is on and unlocked`() {
        val tracker = activeTracker(screenOnAt = 1_000L)

        assertEquals(
            CallRingingAction.Alert(number = "+15552223333", first = true),
            tracker.onRinging(callsOn = true, skipWhenScreenOn = false, screenInteractive = true, keyguardLocked = false, number = "+15552223333", nowMs = 5_000L),
        )
        assertTrue(tracker.ringing)
        assertTrue(tracker.onCallEnded())
    }

    @Test
    fun `follow-up number still updates band if phone is unlocked after initial alert`() {
        val tracker = activeTracker(screenOnAt = 1_000L)

        assertEquals(
            CallRingingAction.Alert(number = null, first = true),
            tracker.onRinging(callsOn = true, skipWhenScreenOn = true, screenInteractive = false, keyguardLocked = true, number = null, nowMs = 5_000L),
        )
        assertEquals(
            CallRingingAction.Alert(number = "+15554445555", first = false),
            tracker.onRinging(callsOn = true, skipWhenScreenOn = true, screenInteractive = true, keyguardLocked = false, number = "+15554445555", nowMs = 5_100L),
        )
        assertTrue(tracker.onCallEnded())
    }

    @Test
    fun `suppression resets on call end so subsequent calls are evaluated fresh`() {
        val tracker = activeTracker(screenOnAt = 1_000L)

        // First call suppressed while unlocked.
        assertEquals(
            CallRingingAction.Suppressed,
            tracker.onRinging(callsOn = true, skipWhenScreenOn = true, screenInteractive = true, keyguardLocked = false, number = null, nowMs = 5_000L),
        )
        assertFalse(tracker.onCallEnded())

        // Second call while still unlocked -> returns Suppressed again (not Ignore), so counters stay accurate.
        assertEquals(
            CallRingingAction.Suppressed,
            tracker.onRinging(callsOn = true, skipWhenScreenOn = true, screenInteractive = true, keyguardLocked = false, number = "+15556660000", nowMs = 6_000L),
        )
        assertFalse(tracker.onCallEnded())

        // Third call arrives after phone is locked -> alerts normally.
        tracker.onScreenOff()
        assertEquals(
            CallRingingAction.Alert(number = "+15556667777", first = true),
            tracker.onRinging(callsOn = true, skipWhenScreenOn = true, screenInteractive = false, keyguardLocked = true, number = "+15556667777", nowMs = 7_000L),
        )
        assertTrue(tracker.ringing)
        assertTrue(tracker.onCallEnded())
        assertFalse(tracker.ringing)
    }

    @Test
    fun `handles settings toggled mid-ring and call waiting updates`() {
        val tracker = activeTracker(screenOnAt = 1_000L)

        // Turning callsOn off mid-ring still allows onCallEnded to clear the band.
        assertEquals(
            CallRingingAction.Alert(number = "+15551110001", first = true),
            tracker.onRinging(callsOn = true, skipWhenScreenOn = false, screenInteractive = true, keyguardLocked = false, number = "+15551110001", nowMs = 5_000L),
        )
        assertEquals(
            CallRingingAction.Ignore,
            tracker.onRinging(callsOn = false, skipWhenScreenOn = false, screenInteractive = true, keyguardLocked = false, number = "+15551110002", nowMs = 5_100L),
        )
        assertTrue(tracker.onCallEnded())

        // Turning skipWhenScreenOn off mid-ring keeps the same suppressed call ignored; next call alerts.
        assertEquals(
            CallRingingAction.Suppressed,
            tracker.onRinging(callsOn = true, skipWhenScreenOn = true, screenInteractive = true, keyguardLocked = false, number = null, nowMs = 6_000L),
        )
        assertEquals(
            CallRingingAction.Ignore,
            tracker.onRinging(callsOn = true, skipWhenScreenOn = false, screenInteractive = true, keyguardLocked = false, number = "+15551110003", nowMs = 6_100L),
        )
        assertFalse(tracker.onCallEnded())
        assertEquals(
            CallRingingAction.Alert(number = "+15551110004", first = true),
            tracker.onRinging(callsOn = true, skipWhenScreenOn = false, screenInteractive = true, keyguardLocked = false, number = "+15551110004", nowMs = 7_000L),
        )
        // Different number while already alerting updates the band (first = false).
        assertEquals(
            CallRingingAction.Alert(number = "+15551110005", first = false),
            tracker.onRinging(callsOn = true, skipWhenScreenOn = false, screenInteractive = true, keyguardLocked = false, number = "+15551110005", nowMs = 7_100L),
        )
        assertTrue(tracker.onCallEnded())
    }

    @Test
    fun `ignores ringing when call alerts are disabled`() {
        val tracker = CallAlertTracker()

        assertEquals(
            CallRingingAction.Ignore,
            tracker.onRinging(callsOn = false, skipWhenScreenOn = true, screenInteractive = false, keyguardLocked = true, number = "+15558889999", nowMs = 5_000L),
        )
        assertFalse(tracker.ringing)
        assertFalse(tracker.onCallEnded())
    }

    @Test
    fun `alert toString redacts phone number`() {
        val action = CallRingingAction.Alert(number = "+15559998888", first = true)
        assertFalse(action.toString().contains("5559998888"))
        assertTrue(action.toString().contains("hasNumber=true"))
    }
}
