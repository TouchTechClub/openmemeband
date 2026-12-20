package club.touchtech.openmemeband.protocol.rules

import club.touchtech.openmemeband.protocol.mifitness.Json

/** A daily window, in minutes after midnight. It may wrap past midnight (22:00–07:00). */
public data class QuietHours(val enabled: Boolean = false, val startMinute: Int = 22 * 60, val endMinute: Int = 7 * 60) {
    public fun contains(minuteOfDay: Int): Boolean = when {
        !enabled || startMinute == endMinute -> false
        startMinute < endMinute -> minuteOfDay in startMinute until endMinute
        else -> minuteOfDay >= startMinute || minuteOfDay < endMinute
    }
}

/** Whether a set of notification channels is a blocklist or an allowlist. */
public enum class FilterMode { EXCLUDE, INCLUDE }

/** Which chat notifications to forward for messaging apps. */
public enum class ChatTypeFilter {
    ALL,

    /** Blocks group chats; non-chat notifications stay controlled by channel rules. */
    DIRECT_ONLY,

    /** Keeps group chats only. */
    GROUPS_ONLY,
}

/** Where keyword filters look inside a notification. */
public enum class MatchScope { ANY, TITLE, BODY }

/** How much of a notification is shown on the band. */
public enum class DisplayMode { FULL, TITLE_ONLY, APP_ONLY }

/** One app's rules. The defaults change nothing. */
public data class AppRule(
    /** Whether [channelIds] are muted or the only channels allowed. Ignored when [channelIds] is empty. */
    val channelMode: FilterMode = FilterMode.EXCLUDE,
    /** Android notification channel IDs to mute or allow. Empty: all channels. */
    val channelIds: Set<String> = emptySet(),
    /** Direct-message vs group-chat filter. */
    val chatType: ChatTypeFilter = ChatTypeFilter.ALL,
    /** Send only if the matched text contains one of these (case-insensitive). Empty: no such filter. */
    val onlyIf: List<String> = emptyList(),
    /** Where [onlyIf] looks. */
    val onlyIfScope: MatchScope = MatchScope.ANY,
    /** Never send if the matched text contains one of these. */
    val neverIf: List<String> = emptyList(),
    /** Where [neverIf] looks. */
    val neverIfScope: MatchScope = MatchScope.ANY,
    /** What the band shows: full message, title only, or just the app name. */
    val displayMode: DisplayMode = DisplayMode.FULL,
    /** Goes through quiet hours, the phone's Do Not Disturb, silent skip and "skip when unlocked". */
    val priority: Boolean = false,
    /** At most one band alert per this many seconds from this app; 0 is off. */
    val cooldownSeconds: Int = 0,
    /** Buzz again every this many minutes while the notification is still on the phone; 0 is off. */
    val repeatEveryMinutes: Int = 0,
    val repeatTimes: Int = 0,
) {
    public val isDefault: Boolean
        get() = normalized() == AppRule()

    /** Drops scope/mode flags that have no effect when their list is empty. */
    public fun normalized(): AppRule = copy(
        channelMode = if (channelIds.isEmpty()) FilterMode.EXCLUDE else channelMode,
        onlyIfScope = if (onlyIf.isEmpty()) MatchScope.ANY else onlyIfScope,
        neverIfScope = if (neverIf.isEmpty()) MatchScope.ANY else neverIfScope,
    )
}

/** The notification fields that rules inspect. Pure, so rules are tested without Android. */
public data class NotificationInput(
    val title: String,
    val body: String,
    /** Raw message text without any prepended group sender name. */
    val messageText: String = body,
    /** Individual sender in a chat (distinct from [title] in group chats), if known. */
    val sender: String? = null,
    val channelId: String? = null,
    /** Android 11+ parent channel for dynamic per-conversation sub-channels, if any. */
    val parentChannelId: String? = null,
    val isGroup: Boolean = false,
    /** True when Android ranks the notification as silent (low or min importance / ambient). */
    val isSilent: Boolean = false,
)

/** Title and body to send to the band after applying [DisplayMode]. */
public data class FormattedNotification(val title: String, val body: String)

/** The phone's state when a notification arrives. */
public data class Moment(
    val minuteOfDay: Int,
    val screenOn: Boolean,
    val phoneDnd: Boolean,
    val nowMillis: Long,
    /** When this app last buzzed the band, or null. */
    val lastSentMillis: Long?,
)

/** The rules every app shares. */
public data class GlobalRules(
    val quietHours: QuietHours = QuietHours(),
    val followPhoneDnd: Boolean = false,
    val skipWhenScreenOn: Boolean = false,
    val skipSilentNotifications: Boolean = false,
)

public enum class Verdict { SEND, QUIET_HOURS, PHONE_DND, SCREEN_ON, SILENT, FILTERED, COOLDOWN }

/** Decides whether a notification goes to the band. Pure, so it's tested without a phone. */
public object NotificationRules {
    public fun decide(
        rule: AppRule,
        global: GlobalRules,
        title: String,
        body: String,
        at: Moment,
        checkCooldown: Boolean = true,
    ): Verdict = decide(rule, global, NotificationInput(title = title, body = body), at, checkCooldown)

    public fun decide(
        rule: AppRule,
        global: GlobalRules,
        input: NotificationInput,
        at: Moment,
        checkCooldown: Boolean = true,
    ): Verdict {
        if (rule.channelIds.isNotEmpty()) {
            val matched = (input.channelId != null && input.channelId in rule.channelIds) ||
                (input.parentChannelId != null && input.parentChannelId in rule.channelIds)
            val blocked = when (rule.channelMode) {
                FilterMode.EXCLUDE -> matched
                FilterMode.INCLUDE -> !matched
            }
            if (blocked) return Verdict.FILTERED
        }

        when (rule.chatType) {
            ChatTypeFilter.ALL -> Unit
            ChatTypeFilter.DIRECT_ONLY -> if (input.isGroup) return Verdict.FILTERED
            ChatTypeFilter.GROUPS_ONLY -> if (!input.isGroup) return Verdict.FILTERED
        }

        if (rule.neverIf.isNotEmpty()) {
            val text = scopedText(input, rule.neverIfScope)
            if (rule.neverIf.any { text.contains(it, ignoreCase = true) }) return Verdict.FILTERED
        }
        if (rule.onlyIf.isNotEmpty()) {
            val text = scopedText(input, rule.onlyIfScope)
            if (rule.onlyIf.none { text.contains(it, ignoreCase = true) }) return Verdict.FILTERED
        }

        if (!rule.priority) {
            if (global.skipSilentNotifications && input.isSilent) return Verdict.SILENT
            if (global.quietHours.contains(at.minuteOfDay)) return Verdict.QUIET_HOURS
            if (global.followPhoneDnd && at.phoneDnd) return Verdict.PHONE_DND
            if (global.skipWhenScreenOn && at.screenOn) return Verdict.SCREEN_ON
        }

        if (checkCooldown && rule.cooldownSeconds > 0 && at.lastSentMillis != null &&
            at.nowMillis - at.lastSentMillis < rule.cooldownSeconds * 1000L
        ) {
            return Verdict.COOLDOWN
        }
        return Verdict.SEND
    }

    /** Formats the title and body shown on the band according to [AppRule.displayMode]. */
    public fun format(
        rule: AppRule,
        appName: String,
        input: NotificationInput,
        hiddenMessage: String = "You have a notification from $appName",
    ): FormattedNotification = when (rule.displayMode) {
        DisplayMode.FULL -> FormattedNotification(input.title, input.body)
        DisplayMode.TITLE_ONLY -> FormattedNotification(input.title, hiddenMessage)
        DisplayMode.APP_ONLY -> FormattedNotification(appName, hiddenMessage)
    }

    private fun scopedText(input: NotificationInput, scope: MatchScope): String = when (scope) {
        MatchScope.ANY -> "${input.title}\n${input.body}"
        MatchScope.TITLE -> if (input.sender.isNullOrBlank()) input.title else "${input.title}\n${input.sender}"
        MatchScope.BODY -> input.messageText
    }

    /** Words typed as a comma- or line-separated list. */
    public fun words(text: String): List<String> = text.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    /** One rule as JSON, for the default ruleset. Returns `""` when default. */
    public fun encodeRule(rule: AppRule): String = if (rule.isDefault) "" else buildString { appendRule(rule) }

    public fun decodeRule(text: String?): AppRule {
        val m = text?.takeIf { it.isNotBlank() }?.let { Json.obj(it) } ?: return AppRule()
        return parseRule(m)
    }

    /**
     * Rules by package as JSON, for storage. Entries matching [defaultRule] are left out (so an
     * explicit "no rules" override is kept whenever [defaultRule] itself has rules).
     */
    public fun encode(rules: Map<String, AppRule>, defaultRule: AppRule = AppRule()): String = buildString {
        append('{')
        val base = defaultRule.normalized()
        rules.filterValues { it.normalized() != base }.entries.sortedBy { it.key }.forEachIndexed { i, (pkg, r) ->
            if (i > 0) append(',')
            append(quote(pkg)).append(':')
            appendRule(r.normalized())
        }
        append('}')
    }

    public fun decode(text: String?): Map<String, AppRule> {
        val root = text?.let { Json.obj(it) } ?: return emptyMap()
        return root.mapNotNull { (pkg, value) ->
            @Suppress("UNCHECKED_CAST")
            val m = value as? Map<String, Any?> ?: return@mapNotNull null
            pkg to parseRule(m)
        }.toMap()
    }

    private fun StringBuilder.appendRule(r: AppRule) {
        append('{')
        append("\"onlyIf\":").append(r.onlyIf.joinToString(",", "[", "]", transform = ::quote))
        if (r.onlyIf.isNotEmpty() && r.onlyIfScope != MatchScope.ANY) {
            append(",\"onlyIfScope\":").append(quote(r.onlyIfScope.name))
        }
        append(",\"neverIf\":").append(r.neverIf.joinToString(",", "[", "]", transform = ::quote))
        if (r.neverIf.isNotEmpty() && r.neverIfScope != MatchScope.ANY) {
            append(",\"neverIfScope\":").append(quote(r.neverIfScope.name))
        }
        append(",\"titleOnly\":").append(r.displayMode == DisplayMode.TITLE_ONLY)
        if (r.displayMode != DisplayMode.FULL) {
            append(",\"displayMode\":").append(quote(r.displayMode.name))
        }
        if (r.channelIds.isNotEmpty()) {
            append(",\"channelMode\":").append(quote(r.channelMode.name))
            append(",\"channelIds\":").append(r.channelIds.sorted().joinToString(",", "[", "]", transform = ::quote))
        }
        if (r.chatType != ChatTypeFilter.ALL) {
            append(",\"chatType\":").append(quote(r.chatType.name))
        }
        append(",\"priority\":").append(r.priority)
        append(",\"cooldown\":").append(r.cooldownSeconds)
        append(",\"repeatEvery\":").append(r.repeatEveryMinutes)
        append(",\"repeatTimes\":").append(r.repeatTimes)
        append('}')
    }

    private fun parseRule(m: Map<String, Any?>): AppRule {
        val channelIds = (m["channelIds"] as? List<*>).orEmpty().filterIsInstance<String>().toSet()
        val onlyIf = (m["onlyIf"] as? List<*>).orEmpty().filterIsInstance<String>()
        val neverIf = (m["neverIf"] as? List<*>).orEmpty().filterIsInstance<String>()
        val displayMode = enumOrNull<DisplayMode>(m["displayMode"])
            ?: if (m["titleOnly"] == true) DisplayMode.TITLE_ONLY else DisplayMode.FULL
        return AppRule(
            channelMode = if (channelIds.isEmpty()) FilterMode.EXCLUDE else enumOrNull<FilterMode>(m["channelMode"]) ?: FilterMode.EXCLUDE,
            channelIds = channelIds,
            chatType = enumOrNull<ChatTypeFilter>(m["chatType"]) ?: ChatTypeFilter.ALL,
            onlyIf = onlyIf,
            onlyIfScope = if (onlyIf.isEmpty()) MatchScope.ANY else enumOrNull<MatchScope>(m["onlyIfScope"]) ?: MatchScope.ANY,
            neverIf = neverIf,
            neverIfScope = if (neverIf.isEmpty()) MatchScope.ANY else enumOrNull<MatchScope>(m["neverIfScope"]) ?: MatchScope.ANY,
            displayMode = displayMode,
            priority = m["priority"] == true,
            cooldownSeconds = (m["cooldown"] as? Number)?.toInt()?.coerceIn(0, 3600) ?: 0,
            repeatEveryMinutes = (m["repeatEvery"] as? Number)?.toInt()?.coerceIn(0, 120) ?: 0,
            repeatTimes = (m["repeatTimes"] as? Number)?.toInt()?.coerceIn(0, 10) ?: 0,
        )
    }

    private inline fun <reified E : Enum<E>> enumOrNull(raw: Any?): E? =
        (raw as? String)?.let { name -> enumValues<E>().firstOrNull { it.name == name } }

    private fun quote(s: String): String = buildString {
        append('"')
        s.forEach { c ->
            when {
                c == '"' -> append("\\\"")
                c == '\\' -> append("\\\\")
                c == '\n' -> append("\\n")
                c < ' ' -> append("\\u%04x".format(c.code))
                else -> append(c)
            }
        }
        append('"')
    }
}
