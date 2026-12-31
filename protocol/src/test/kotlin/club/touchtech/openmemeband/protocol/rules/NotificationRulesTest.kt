package club.touchtech.openmemeband.protocol.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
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

    private fun decide(rule: AppRule, input: NotificationInput, global: GlobalRules = GlobalRules(), at: Moment = noon, checkCooldown: Boolean = true) =
        NotificationRules.decide(rule, global, input, at, checkCooldown)

    private fun only(vararg words: String, scope: MatchScope = MatchScope.ANY) = AppRule(words = WordRules(only = WordFilter(words.toList(), scope = scope)))

    private fun never(vararg words: String, scope: MatchScope = MatchScope.ANY) = AppRule(words = WordRules(never = WordFilter(words.toList(), scope = scope)))

    private fun neverPattern(pattern: String) = AppRule(words = WordRules(never = WordFilter(patterns = listOf(pattern))))

    @Test
    fun `word filters ignore case and never wins`() {
        val rule = AppRule(words = WordRules(only = WordFilter(listOf("otp", "bank")), never = WordFilter(listOf("promo"))))
        assertEquals(Verdict.SEND, decide(rule, NotificationInput("HDFC Bank", "Your OTP is 1234")))
        assertEquals(Verdict.WORDS, decide(rule, NotificationInput("Shop", "Big sale")))
        assertEquals(Verdict.WORDS, decide(rule, NotificationInput("Bank PROMO", "offer")))
    }

    @Test
    fun `word scopes look in the title or the message only`() {
        val group = NotificationInput("Weekend Plans", "Alex: see you at the bank", messageText = "see you at the bank", sender = "Alex", isGroup = true)
        // The title scope covers the group's name and the sender, not the message.
        assertEquals(Verdict.SEND, decide(only("Alex", scope = MatchScope.TITLE), group))
        assertEquals(Verdict.SEND, decide(only("Weekend", scope = MatchScope.TITLE), group))
        assertEquals(Verdict.WORDS, decide(only("bank", scope = MatchScope.TITLE), group))
        // The message scope leaves out the sender in front of the text.
        assertEquals(Verdict.SEND, decide(only("bank", scope = MatchScope.BODY), group))
        assertEquals(Verdict.WORDS, decide(only("Alex", scope = MatchScope.BODY), group))
        assertEquals(Verdict.SEND, decide(never("Alex", scope = MatchScope.BODY), group))
    }

    @Test
    fun `patterns work next to words`() {
        val whole = neverPattern("""\bsale\b""")
        assertEquals(Verdict.WORDS, decide(whole, NotificationInput("Shop", "Big SALE today")))
        assertEquals(Verdict.SEND, decide(whole, NotificationInput("Shop", "Wholesale prices")))

        val codes = AppRule(words = WordRules(only = WordFilter(words = listOf("urgent"), patterns = listOf("""\b\d{4,6}\b"""))))
        assertEquals(Verdict.SEND, decide(codes, NotificationInput("Bank", "Your code is 123456")))
        assertEquals(Verdict.SEND, decide(codes, NotificationInput("Boss", "Urgent, call me")))
        assertEquals(Verdict.WORDS, decide(codes, NotificationInput("Bank", "Your statement is ready")))

        // ^ and $ work on the title and on the text.
        assertEquals(Verdict.WORDS, decide(neverPattern("^Mom$"), NotificationInput("Mom", "Hi")))
        assertEquals(Verdict.WORDS, decide(neverPattern("^Hi"), NotificationInput("Mom", "Hi there")))
        assertEquals(Verdict.SEND, decide(neverPattern("^Mom$"), NotificationInput("Mom and Dad", "Hi")))
    }

    @Test
    fun `patterns that can't be used are named, and never match`() {
        assertNull(Patterns.check("""\bsale\b"""))
        assertNull(Patterns.check("^(otp|code)"))
        assertEquals(PatternProblem.INVALID, Patterns.check("(sale"))
        assertEquals(PatternProblem.TOO_LONG, Patterns.check("a".repeat(Patterns.MAX_LENGTH + 1)))
        assertEquals(PatternProblem.MATCHES_EVERYTHING, Patterns.check("sale|"))
        assertEquals(PatternProblem.MATCHES_EVERYTHING, Patterns.check(".*"))
        assertEquals(PatternProblem.TOO_SLOW, Patterns.check("""(a|a)*\1b"""))
        assertFalse(Patterns.matches("(sale", "(sale"))
    }

    @Test
    fun `channel filter handles both modes and a conversation's parent channel`() {
        val muted = AppRule(channels = ChannelFilter(FilterMode.EXCLUDE, setOf("promos", "groups")))
        assertEquals(Verdict.CHANNEL, decide(muted, NotificationInput("Deal", "50% off", channelId = "promos")))
        assertEquals(Verdict.CHANNEL, decide(muted, NotificationInput("Family", "Hi", channelId = "chat_42", parentChannelId = "groups")))
        assertEquals(Verdict.SEND, decide(muted, NotificationInput("Mom", "Hi", channelId = "dm")))

        val listed = AppRule(channels = ChannelFilter(FilterMode.INCLUDE, setOf("dm")))
        assertEquals(Verdict.SEND, decide(listed, NotificationInput("Mom", "Hi", channelId = "chat_1", parentChannelId = "dm")))
        assertEquals(Verdict.CHANNEL, decide(listed, NotificationInput("Promo", "Buy", channelId = "promos")))
        assertEquals(Verdict.CHANNEL, decide(listed, NotificationInput("Other", "Hi", channelId = null)))
    }

    @Test
    fun `switching new channels off or on leaves the other channels as they are`() {
        val known = setOf("messages", "groups", "promos")
        val start = ChannelFilter().toggled("promos")
        assertTrue(start.isOn("messages"))
        assertFalse(start.isOn("promos"))

        val closed = start.withNew(false, known)
        assertEquals(setOf("messages", "groups"), known.filter(closed::isOn).toSet())
        assertFalse(closed.isOn("made later"))
        assertEquals(start, closed.withNew(true, known))
        assertEquals(closed, closed.withNew(false, known))

        // Switching the last one off means nothing passes, not everything.
        val none = closed.toggled("messages").toggled("groups")
        assertFalse(none.isOpen)
        assertEquals(Verdict.CHANNEL, decide(AppRule(channels = none), NotificationInput("Mom", "Hi", channelId = "messages")))
        assertEquals(none, NotificationRules.decode(NotificationRules.encode(mapOf("a" to AppOverride(channels = none))))["a"]?.channels)
    }

    @Test
    fun `skipping silent notifications switches silent channels off until the user turns one on`() {
        val skip = GlobalRules(skipSilentNotifications = true)
        val sync = NotificationInput("Sync", "Done", channelId = "sync", isSilent = true)
        val tips = NotificationInput("Tip", "Try this", channelId = "tips", isSilent = true)
        val before = ChannelFilter().toggled("tips").toggled("promos")
        assertEquals(Verdict.SEND, decide(AppRule(channels = before), sync))
        assertEquals(Verdict.CHANNEL, decide(AppRule(channels = before), tips))

        assertFalse(before.isOn("sync", skipped = true))
        assertEquals(Verdict.SILENT, decide(AppRule(channels = before), sync, skip))
        assertEquals(Verdict.SILENT, decide(AppRule(channels = before, priority = true), sync, skip))

        // Also a channel that was off before, and a conversation made from a channel that's on.
        val chosen = before.toggled("tips", skipped = true)
        assertTrue(chosen.isOn("tips", skipped = true))
        assertEquals(Verdict.SEND, decide(AppRule(channels = chosen), tips, skip))
        assertEquals(Verdict.SEND, decide(AppRule(channels = chosen), tips.copy(channelId = "chat_1", parentChannelId = "tips"), skip))
        assertEquals(Verdict.SILENT, decide(AppRule(channels = chosen), sync, skip))
        assertEquals(before, chosen.toggled("tips", skipped = true))

        // Channels with a sound follow the filter as always.
        assertEquals(Verdict.CHANNEL, decide(AppRule(channels = chosen), NotificationInput("Deal", "50%", channelId = "promos"), skip))

        // With the setting off again, every channel is back to what it was.
        assertEquals(Verdict.CHANNEL, decide(AppRule(channels = chosen), tips))
        assertEquals(Verdict.SEND, decide(AppRule(channels = chosen), sync))
        assertEquals(before, chosen.copy(silentOn = emptySet()))
    }

    @Test
    fun `turning channels on while silent ones are skipped keeps what those return to`() {
        val before = ChannelFilter().toggled("tips").toggled("promos")
        val all = before.allOn(skipped = setOf("sync", "tips"))
        assertTrue(all.isOn("promos"))
        assertTrue(all.isOn("sync", skipped = true))
        assertTrue(all.isOn("tips", skipped = true))
        assertTrue(all.isOn("sync"))
        assertFalse(all.isOn("tips"))
        assertEquals(ChannelFilter(), before.allOn())

        val closed = all.withNew(false, setOf("sync", "tips", "promos"))
        assertEquals(all.silentOn, closed.silentOn)
        assertEquals(all, closed.withNew(true, setOf("sync", "tips", "promos")))
    }

    @Test
    fun `chat type filter separates direct messages and groups`() {
        val dm = NotificationInput("Mom", "On my way", isGroup = false)
        val group = NotificationInput("Family", "Mom: On my way", messageText = "On my way", sender = "Mom", isGroup = true)
        val nonChat = NotificationInput("WhatsApp", "Backing up messages", isGroup = false)

        val directOnly = AppRule(chatType = ChatTypeFilter.DIRECT_ONLY)
        assertEquals(Verdict.SEND, decide(directOnly, dm))
        assertEquals(Verdict.CHAT_TYPE, decide(directOnly, group))
        assertEquals(Verdict.SEND, decide(directOnly, nonChat))

        val groupsOnly = AppRule(chatType = ChatTypeFilter.GROUPS_ONLY)
        assertEquals(Verdict.CHAT_TYPE, decide(groupsOnly, dm))
        assertEquals(Verdict.SEND, decide(groupsOnly, group))
    }

    @Test
    fun `quiet hours, phone dnd and screen on, unless priority`() {
        val night = noon.copy(minuteOfDay = 23 * 60)
        val global = GlobalRules(
            QuietHours(true, 22 * 60, 7 * 60),
            followPhoneDnd = true,
            skipWhenScreenOn = true,
        )
        val plain = NotificationInput("t", "b")
        assertEquals(Verdict.QUIET_HOURS, decide(AppRule(), plain, global, night))
        assertEquals(Verdict.PHONE_DND, decide(AppRule(), plain, global, noon.copy(phoneDnd = true)))
        assertEquals(Verdict.SCREEN_ON, decide(AppRule(), plain, global, noon.copy(screenOn = true)))
        assertEquals(Verdict.SEND, decide(AppRule(priority = true), plain, global, night.copy(phoneDnd = true, screenOn = true)))
    }

    @Test
    fun `display mode formats full, title only and app only`() {
        val input = NotificationInput("Mom", "Dinner at 7")
        val hidden = "You have a notification from WhatsApp"
        assertEquals(FormattedNotification("Mom", "Dinner at 7"), NotificationRules.format(AppRule(), "WhatsApp", input))
        assertEquals(FormattedNotification("Mom", hidden), NotificationRules.format(AppRule(displayMode = DisplayMode.TITLE_ONLY), "WhatsApp", input))
        assertEquals(FormattedNotification("WhatsApp", hidden), NotificationRules.format(AppRule(displayMode = DisplayMode.APP_ONLY), "WhatsApp", input))
        assertEquals(
            FormattedNotification("WhatsApp", "Custom hidden text"),
            NotificationRules.format(AppRule(displayMode = DisplayMode.APP_ONLY), "WhatsApp", input, "Custom hidden text"),
        )
    }

    @Test
    fun `cooldown limits how often an app buzzes`() {
        val rule = AppRule(buzzing = Buzzing(cooldownSeconds = 60))
        val input = NotificationInput("t", "b")
        val recent = noon.copy(lastSentMillis = noon.nowMillis - 30_000)
        assertEquals(Verdict.COOLDOWN, decide(rule, input, at = recent))
        assertEquals(Verdict.SEND, decide(rule, input, at = noon.copy(lastSentMillis = noon.nowMillis - 61_000)))
        assertEquals(Verdict.SEND, decide(rule, input, at = recent, checkCooldown = false))
    }

    @Test
    fun `it buzzes again only as often as the rule says`() {
        val twice = Buzzing(repeatEveryMinutes = 5, repeatTimes = 2)
        assertEquals(listOf(1, 2), (1..4).filter(twice::repeats))
        assertEquals(emptyList(), (1..4).filter(twice.copy(repeatEveryMinutes = 0)::repeats))
        assertEquals(emptyList(), (1..4).filter(Buzzing()::repeats))
    }

    @Test
    fun `an app follows the shared rule except where it has its own`() {
        val app = AppOverride(chatType = ChatTypeFilter.DIRECT_ONLY)
        val shared = AppRule(displayMode = DisplayMode.APP_ONLY, buzzing = Buzzing(cooldownSeconds = 60))
        assertEquals(DisplayMode.FULL, app.over(AppRule()).displayMode)
        // Hiding messages for all apps reaches an app that only had its chats changed.
        assertEquals(shared.copy(chatType = ChatTypeFilter.DIRECT_ONLY), app.over(shared))
        // Its own choice stays, also when it's the plain one.
        assertEquals(DisplayMode.FULL, app.copy(displayMode = DisplayMode.FULL).over(shared).displayMode)
    }

    @Test
    fun `the shared rule can't block or let through everything`() {
        val rule = AppRule(
            channels = ChannelFilter(FilterMode.INCLUDE, setOf("x")),
            chatType = ChatTypeFilter.GROUPS_ONLY,
            displayMode = DisplayMode.APP_ONLY,
            priority = true,
        )
        assertEquals(AppRule(displayMode = DisplayMode.APP_ONLY), rule.shared())
        assertEquals(rule.shared(), NotificationRules.decodeShared(NotificationRules.encodeShared(rule)))
        assertEquals("", NotificationRules.encodeShared(AppRule(priority = true)))
        assertEquals(AppRule(), NotificationRules.decodeShared(""))
        assertEquals(AppRule(), NotificationRules.decodeShared(null))
    }

    @Test
    fun `rules survive a round trip`() {
        val rules = mapOf(
            "com.whatsapp" to AppOverride(
                channels = ChannelFilter(FilterMode.INCLUDE, setOf("dm_1", "calls_1")),
                chatType = ChatTypeFilter.DIRECT_ONLY,
                words = WordRules(never = WordFilter(listOf("Family \"group\"", "a,b\\c"), listOf("""\bsale\b"""), MatchScope.TITLE)),
                displayMode = DisplayMode.APP_ONLY,
                buzzing = Buzzing(cooldownSeconds = 120),
            ),
            "com.bank" to AppOverride(
                words = WordRules(only = WordFilter(listOf("OTP"), scope = MatchScope.BODY)),
                displayMode = DisplayMode.TITLE_ONLY,
                buzzing = Buzzing(repeatEveryMinutes = 2, repeatTimes = 3),
                priority = true,
            ),
            // Set to the plain value on purpose, against a stricter shared rule.
            "com.open" to AppOverride(chatType = ChatTypeFilter.ALL, words = WordRules(), displayMode = DisplayMode.FULL, buzzing = Buzzing()),
            "com.silent" to AppOverride(channels = ChannelFilter(silentOn = setOf("sync"))),
            "com.both" to AppOverride(channels = ChannelFilter(FilterMode.INCLUDE, setOf("dm"), setOf("sync", "tips"))),
            "com.plain" to AppOverride(),
        )
        assertEquals(rules - "com.plain", NotificationRules.decode(NotificationRules.encode(rules)))
        assertEquals(emptyMap(), NotificationRules.decode(null))
        assertEquals(emptyMap(), NotificationRules.decode("not json"))
    }

    @Test
    fun `rules from older versions keep what was set and follow the shared rule for the rest`() {
        val tail = """"priority":false,"cooldown":0,"repeatEvery":0,"repeatTimes":0"""
        val old = NotificationRules.decode(
            """{"com.old":{"onlyIf":["hi"],"neverIf":[],"titleOnly":true,$tail},""" +
                """"com.dev":{"onlyIf":[],"neverIf":["x"],"neverIfScope":"TITLE","titleOnly":false,"channelMode":"EXCLUDE","channelIds":["promos"],$tail},""" +
                """"com.none":{"onlyIf":[],"neverIf":[],"titleOnly":false,$tail}}""",
        )
        assertEquals(AppOverride(words = WordRules(only = WordFilter(listOf("hi"))), displayMode = DisplayMode.TITLE_ONLY), old["com.old"])
        assertEquals(
            AppOverride(
                channels = ChannelFilter(FilterMode.EXCLUDE, setOf("promos")),
                words = WordRules(never = WordFilter(listOf("x"), scope = MatchScope.TITLE)),
            ),
            old["com.dev"],
        )
        assertFalse("com.none" in old)
    }

    @Test
    fun `a new chat message is news even with the same text`() {
        val hi = Posted("Mom", "Hi", messageAt = 1_000, postedAt = 1_000)
        fun next(p: Posted, once: Boolean = false) = NotificationRules.repost(hi, p, onBand = true, onlyAlertOnce = once)
        assertEquals(Repost.ALERT, NotificationRules.repost(null, hi, onBand = false, onlyAlertOnce = true))
        assertEquals(Repost.ALERT, next(hi.copy(messageAt = 2_000)))
        assertEquals(Repost.ALERT, next(hi.copy(messageAt = 2_000), once = true))
        // Two messages within a second, from an app that keeps whole seconds.
        assertEquals(Repost.ALERT, next(hi.copy(body = "There?")))
        // The same message again, or an older one after the newest was deleted.
        assertEquals(Repost.IGNORE, next(hi.copy(postedAt = 9_000)))
        assertEquals(Repost.IGNORE, next(Posted("Mom", "Earlier", messageAt = 500, postedAt = 9_000)))
    }

    @Test
    fun `updates that ask not to alert again don't`() {
        val first = Posted("Order", "Being prepared", messageAt = null, postedAt = 1_000)
        val changed = first.copy(body = "On its way", postedAt = 2_000)
        assertEquals(Repost.REPLACE, NotificationRules.repost(first, changed, onBand = true, onlyAlertOnce = true))
        assertEquals(Repost.ALERT, NotificationRules.repost(first, changed, onBand = false, onlyAlertOnce = true))
        assertEquals(Repost.ALERT, NotificationRules.repost(first, changed, onBand = true, onlyAlertOnce = false))
        assertEquals(Repost.IGNORE, NotificationRules.repost(first, first.copy(postedAt = 2_000), onBand = true, onlyAlertOnce = true))
        assertEquals(Repost.ALERT, NotificationRules.repost(first, first.copy(postedAt = 2_000), onBand = true, onlyAlertOnce = false))
        assertEquals(Repost.IGNORE, NotificationRules.repost(first, first, onBand = true, onlyAlertOnce = false))
    }

    @Test
    fun `words split on commas and lines`() {
        assertEquals(listOf("otp", "bank", "due"), WordFilter.words(" otp, bank\n\ndue ,otp"))
    }
}
