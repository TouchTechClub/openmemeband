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
    fun `keyword scopes match strictly title or message body`() {
        val groupMsg = NotificationInput(
            title = "Weekend Plans",
            body = "Alex: see you at the bank",
            messageText = "see you at the bank",
            sender = "Alex",
            isGroup = true,
        )
        // Title scope checks group name and sender, not body
        assertEquals(
            Verdict.SEND,
            NotificationRules.decide(AppRule(onlyIf = listOf("Alex"), onlyIfScope = MatchScope.TITLE), GlobalRules(), groupMsg, noon),
        )
        assertEquals(
            Verdict.SEND,
            NotificationRules.decide(AppRule(onlyIf = listOf("Weekend"), onlyIfScope = MatchScope.TITLE), GlobalRules(), groupMsg, noon),
        )
        assertEquals(
            Verdict.FILTERED,
            NotificationRules.decide(AppRule(onlyIf = listOf("bank"), onlyIfScope = MatchScope.TITLE), GlobalRules(), groupMsg, noon),
        )
        // Body scope checks message text without prepended sender name
        assertEquals(
            Verdict.SEND,
            NotificationRules.decide(AppRule(onlyIf = listOf("bank"), onlyIfScope = MatchScope.BODY), GlobalRules(), groupMsg, noon),
        )
        assertEquals(
            Verdict.FILTERED,
            NotificationRules.decide(AppRule(onlyIf = listOf("Alex"), onlyIfScope = MatchScope.BODY), GlobalRules(), groupMsg, noon),
        )
        assertEquals(
            Verdict.SEND,
            NotificationRules.decide(AppRule(neverIf = listOf("Alex"), neverIfScope = MatchScope.BODY), GlobalRules(), groupMsg, noon),
        )
    }

    @Test
    fun `channel filter handles exclude, include and parent channel fallback`() {
        val muted = AppRule(channelMode = FilterMode.EXCLUDE, channelIds = setOf("promos", "group_chat_defaults"))
        assertEquals(
            Verdict.FILTERED,
            NotificationRules.decide(muted, GlobalRules(), NotificationInput("Deal", "50% off", channelId = "promos"), noon),
        )
        assertEquals(
            Verdict.FILTERED,
            NotificationRules.decide(
                muted,
                GlobalRules(),
                NotificationInput("Family", "Hi", channelId = "chat_sub_42", parentChannelId = "group_chat_defaults"),
                noon,
            ),
        )
        assertEquals(
            Verdict.SEND,
            NotificationRules.decide(muted, GlobalRules(), NotificationInput("Mom", "Hi", channelId = "dm"), noon),
        )

        val only = AppRule(channelMode = FilterMode.INCLUDE, channelIds = setOf("dm"))
        assertEquals(
            Verdict.SEND,
            NotificationRules.decide(only, GlobalRules(), NotificationInput("Mom", "Hi", channelId = "chat_sub_1", parentChannelId = "dm"), noon),
        )
        assertEquals(
            Verdict.FILTERED,
            NotificationRules.decide(only, GlobalRules(), NotificationInput("Promo", "Buy", channelId = "promos"), noon),
        )
        assertEquals(
            Verdict.FILTERED,
            NotificationRules.decide(only, GlobalRules(), NotificationInput("Other", "Hi", channelId = null), noon),
        )
    }

    @Test
    fun `chat type filter separates direct messages and groups`() {
        val dm = NotificationInput("Mom", "On my way", isGroup = false)
        val group = NotificationInput("Family", "Mom: On my way", messageText = "On my way", sender = "Mom", isGroup = true)
        val nonChat = NotificationInput("WhatsApp", "Backing up messages", isGroup = false)

        val directOnly = AppRule(chatType = ChatTypeFilter.DIRECT_ONLY)
        assertEquals(Verdict.SEND, NotificationRules.decide(directOnly, GlobalRules(), dm, noon))
        assertEquals(Verdict.FILTERED, NotificationRules.decide(directOnly, GlobalRules(), group, noon))
        assertEquals(Verdict.SEND, NotificationRules.decide(directOnly, GlobalRules(), nonChat, noon))

        val groupsOnly = AppRule(chatType = ChatTypeFilter.GROUPS_ONLY)
        assertEquals(Verdict.FILTERED, NotificationRules.decide(groupsOnly, GlobalRules(), dm, noon))
        assertEquals(Verdict.SEND, NotificationRules.decide(groupsOnly, GlobalRules(), group, noon))
    }

    @Test
    fun `quiet hours, phone dnd, screen on and silent, unless priority`() {
        val night = noon.copy(minuteOfDay = 23 * 60)
        val global = GlobalRules(
            QuietHours(true, 22 * 60, 7 * 60),
            followPhoneDnd = true,
            skipWhenScreenOn = true,
            skipSilentNotifications = true,
        )
        val silent = NotificationInput("Sync", "Done", isSilent = true)
        assertEquals(Verdict.QUIET_HOURS, NotificationRules.decide(AppRule(), global, "t", "b", night))
        assertEquals(Verdict.PHONE_DND, NotificationRules.decide(AppRule(), global, "t", "b", noon.copy(phoneDnd = true)))
        assertEquals(Verdict.SCREEN_ON, NotificationRules.decide(AppRule(), global, "t", "b", noon.copy(screenOn = true)))
        assertEquals(Verdict.SILENT, NotificationRules.decide(AppRule(), global, silent, noon))
        assertEquals(
            Verdict.SEND,
            NotificationRules.decide(AppRule(priority = true), global, silent, night.copy(phoneDnd = true, screenOn = true)),
        )
    }

    @Test
    fun `display mode formats full, title only and app only`() {
        val input = NotificationInput("Mom", "Dinner at 7")
        assertEquals(FormattedNotification("Mom", "Dinner at 7"), NotificationRules.format(AppRule(displayMode = DisplayMode.FULL), "WhatsApp", input))
        assertEquals(
            FormattedNotification("Mom", "You have a notification from WhatsApp"),
            NotificationRules.format(AppRule(displayMode = DisplayMode.TITLE_ONLY), "WhatsApp", input),
        )
        assertEquals(
            FormattedNotification("WhatsApp", "You have a notification from WhatsApp"),
            NotificationRules.format(AppRule(displayMode = DisplayMode.APP_ONLY), "WhatsApp", input),
        )
        assertEquals(
            FormattedNotification("WhatsApp", "Custom hidden text"),
            NotificationRules.format(AppRule(displayMode = DisplayMode.APP_ONLY), "WhatsApp", input, "Custom hidden text"),
        )
    }

    @Test
    fun `cooldown limits how often an app buzzes`() {
        val rule = AppRule(cooldownSeconds = 60)
        assertEquals(Verdict.COOLDOWN, NotificationRules.decide(rule, GlobalRules(), "t", "b", noon.copy(lastSentMillis = noon.nowMillis - 30_000)))
        assertEquals(Verdict.SEND, NotificationRules.decide(rule, GlobalRules(), "t", "b", noon.copy(lastSentMillis = noon.nowMillis - 61_000)))
        assertEquals(Verdict.SEND, NotificationRules.decide(rule, GlobalRules(), "t", "b", noon.copy(lastSentMillis = noon.nowMillis - 30_000), checkCooldown = false))
    }

    @Test
    fun `rules survive a round trip, legacy titleOnly migrates and defaults are left out`() {
        val rules = mapOf(
            "com.whatsapp" to AppRule(
                channelMode = FilterMode.INCLUDE,
                channelIds = setOf("dm_1", "calls_1"),
                chatType = ChatTypeFilter.DIRECT_ONLY,
                neverIf = listOf("Family \"group\"", "a,b\\c"),
                neverIfScope = MatchScope.TITLE,
                displayMode = DisplayMode.APP_ONLY,
                cooldownSeconds = 120,
            ),
            "com.bank" to AppRule(
                onlyIf = listOf("OTP"),
                onlyIfScope = MatchScope.BODY,
                priority = true,
                displayMode = DisplayMode.TITLE_ONLY,
                repeatEveryMinutes = 2,
                repeatTimes = 3,
            ),
            "com.plain" to AppRule(),
            "com.noop" to AppRule(channelMode = FilterMode.INCLUDE, onlyIfScope = MatchScope.TITLE),
        )
        val back = NotificationRules.decode(NotificationRules.encode(rules))
        assertEquals(rules - "com.plain" - "com.noop", back)
        assertEquals(emptyMap(), NotificationRules.decode(null))
        assertEquals(emptyMap(), NotificationRules.decode("not json"))

        // Legacy JSON with only "titleOnly":true (no displayMode / channel / scope fields)
        val legacy = """{"com.old":{"onlyIf":["hi"],"neverIf":[],"titleOnly":true,"priority":false,"cooldown":0,"repeatEvery":0,"repeatTimes":0}}"""
        val decoded = NotificationRules.decode(legacy)
        assertEquals(AppRule(onlyIf = listOf("hi"), displayMode = DisplayMode.TITLE_ONLY), decoded["com.old"])

        // Default rule round-trip and preserving explicit empty override when default is non-empty
        val defaultRule = AppRule(displayMode = DisplayMode.APP_ONLY, cooldownSeconds = 60)
        assertEquals(defaultRule, NotificationRules.decodeRule(NotificationRules.encodeRule(defaultRule)))
        assertEquals(AppRule(), NotificationRules.decodeRule(NotificationRules.encodeRule(AppRule())))
        val overrides = mapOf("com.whatsapp" to AppRule(), "com.same" to defaultRule)
        assertEquals(mapOf("com.whatsapp" to AppRule()), NotificationRules.decode(NotificationRules.encode(overrides, defaultRule)))
    }

    @Test
    fun `words split on commas and lines`() {
        assertEquals(listOf("otp", "bank", "due"), NotificationRules.words(" otp, bank\n\ndue ,otp"))
    }
}
