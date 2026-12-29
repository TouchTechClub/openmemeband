package club.touchtech.openmemeband.protocol.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NotificationRulesTest {
    private val noon = Moment(minuteOfDay = 12 * 60, screenOn = false, phoneDnd = false, nowMillis = 1_000_000, lastSentMillis = null)

    @Test
    fun `quiet hours wrap past midnight`() {
        val q = QuietHours(enabled = true, startMinute = 22 * 60, endMinute = 7 * 60)
        assertTrue(q.contains(23 * 60))
        assertTrue(q.contains(0))
        assertTrue(q.contains(6 * 60 + 59))
        assertFalse(q.contains(7 * 60))
        assertFalse(q.contains(12 * 60))
        assertFalse(q.copy(enabled = false).contains(23 * 60))
        assertTrue(QuietHours(true, 13 * 60, 14 * 60).contains(13 * 60 + 30))
    }

    @Test
    fun `keyword filters are case-insensitive and never wins`() {
        val rule = AppRule(onlyIf = listOf("otp", "bank"), neverIf = listOf("promo"))
        assertEquals(Verdict.SEND, NotificationRules.decide(rule, GlobalRules(), "HDFC Bank", "Your OTP is 1234", noon))
        assertEquals(Verdict.FILTERED, NotificationRules.decide(rule, GlobalRules(), "Shop", "Big sale", noon))
        assertEquals(Verdict.FILTERED, NotificationRules.decide(rule, GlobalRules(), "Bank PROMO", "offer", noon))
    }

    @Test
    fun `quiet hours, phone dnd and screen on, unless priority`() {
        val night = noon.copy(minuteOfDay = 23 * 60)
        val global = GlobalRules(QuietHours(true, 22 * 60, 7 * 60), followPhoneDnd = true, skipWhenScreenOn = true)
        assertEquals(Verdict.QUIET_HOURS, NotificationRules.decide(AppRule(), global, "t", "b", night))
        assertEquals(Verdict.PHONE_DND, NotificationRules.decide(AppRule(), global, "t", "b", noon.copy(phoneDnd = true)))
        assertEquals(Verdict.SCREEN_ON, NotificationRules.decide(AppRule(), global, "t", "b", noon.copy(screenOn = true)))
        assertEquals(Verdict.SEND, NotificationRules.decide(AppRule(priority = true), global, "t", "b", night.copy(phoneDnd = true, screenOn = true)))
    }

    @Test
    fun `cooldown limits how often an app buzzes`() {
        val rule = AppRule(cooldownSeconds = 60)
        assertEquals(Verdict.COOLDOWN, NotificationRules.decide(rule, GlobalRules(), "t", "b", noon.copy(lastSentMillis = noon.nowMillis - 30_000)))
        assertEquals(Verdict.SEND, NotificationRules.decide(rule, GlobalRules(), "t", "b", noon.copy(lastSentMillis = noon.nowMillis - 61_000)))
        assertEquals(Verdict.SEND, NotificationRules.decide(rule, GlobalRules(), "t", "b", noon.copy(lastSentMillis = noon.nowMillis - 30_000), checkCooldown = false))
    }

    @Test
    fun `it buzzes again only as often as the rule says`() {
        val twice = AppRule(repeatEveryMinutes = 5, repeatTimes = 2)
        assertEquals(listOf(1, 2), (1..4).filter(twice::repeats))
        assertEquals(emptyList(), (1..4).filter(twice.copy(repeatEveryMinutes = 0)::repeats))
        assertEquals(emptyList(), (1..4).filter(AppRule()::repeats))
    }

    @Test
    fun `rules survive a round trip and defaults are left out`() {
        val rules = mapOf(
            "com.whatsapp" to AppRule(neverIf = listOf("Family \"group\"", "a,b\\c"), cooldownSeconds = 120),
            "com.bank" to AppRule(onlyIf = listOf("OTP"), priority = true, titleOnly = true, repeatEveryMinutes = 2, repeatTimes = 3),
            "com.plain" to AppRule(),
        )
        val back = NotificationRules.decode(NotificationRules.encode(rules))
        assertEquals(rules - "com.plain", back)
        assertEquals(emptyMap(), NotificationRules.decode(null))
        assertEquals(emptyMap(), NotificationRules.decode("not json"))
    }

    @Test
    fun `words split on commas and lines`() {
        assertEquals(listOf("otp", "bank", "due"), NotificationRules.words(" otp, bank\n\ndue ,otp"))
    }
}
