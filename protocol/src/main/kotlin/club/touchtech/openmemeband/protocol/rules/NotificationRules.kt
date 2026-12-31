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

/** What happens to channels that aren't listed: they pass ([EXCLUDE]) or they don't ([INCLUDE]). */
public enum class FilterMode { EXCLUDE, INCLUDE }

/**
 * Which of an app's Android notification channels reach the band, as an on/off state per channel.
 * [mode] decides for channels not in [ids], so with [FilterMode.EXCLUDE] the ids are the ones that
 * are off and with [FilterMode.INCLUDE] the ones that are on.
 *
 * While [GlobalRules.skipSilentNotifications] is on, channels that are silent on the phone are off
 * instead, except the ones switched back on since ([silentOn]). [mode] and [ids] stay as they were,
 * so the channels return to that state when the setting goes off.
 */
public data class ChannelFilter(
    val mode: FilterMode = FilterMode.EXCLUDE,
    val ids: Set<String> = emptySet(),
    val silentOn: Set<String> = emptySet(),
) {
    /** Whether channels that aren't listed (new ones, say) reach the band. */
    public val newOn: Boolean get() = mode == FilterMode.EXCLUDE

    /** Everything passes, silent channels aside while those are skipped. */
    public val isOpen: Boolean get() = newOn && ids.isEmpty()

    /** [skipped] says that the channel is a silent one and those are being skipped. */
    public fun isOn(id: String, skipped: Boolean = false): Boolean = if (skipped) id in silentOn else (id in ids) != newOn

    public fun toggled(id: String, skipped: Boolean = false): ChannelFilter =
        if (skipped) copy(silentOn = silentOn.flip(id)) else copy(ids = ids.flip(id))

    /** Every channel on. The [skipped] silent ones keep the state they return to later. */
    public fun allOn(skipped: Set<String> = emptySet()): ChannelFilter =
        ChannelFilter(ids = skipped.filterTo(mutableSetOf()) { !isOn(it) }, silentOn = silentOn + skipped)

    /** Changes what happens to unlisted channels. The [known] ones, and any listed here, keep their state. */
    public fun withNew(on: Boolean, known: Set<String>): ChannelFilter = if (on == newOn) {
        this
    } else {
        copy(
            mode = if (on) FilterMode.EXCLUDE else FilterMode.INCLUDE,
            ids = (known + ids).filterTo(mutableSetOf()) { isOn(it) != on },
        )
    }

    /** A conversation's own channel follows the channel it was made from ([parentId]). */
    internal fun passes(id: String?, parentId: String?, skipped: Boolean): Boolean {
        val list = if (skipped) silentOn else ids
        val listed = (id != null && id in list) || (parentId != null && parentId in list)
        return if (skipped) listed else listed != newOn
    }

    private fun Set<String>.flip(id: String) = if (id in this) this - id else this + id
}

/** Which chat notifications to forward for messaging apps. */
public enum class ChatTypeFilter {
    ALL,

    /** Blocks group chats; non-chat notifications stay controlled by channel rules. */
    DIRECT_ONLY,

    /** Keeps group chats only. */
    GROUPS_ONLY,
}

/** How much of a notification is shown on the band. */
public enum class DisplayMode { FULL, TITLE_ONLY, APP_ONLY }

/** Word filters: with [only] set nothing else is sent, and [never] wins over it. */
public data class WordRules(val only: WordFilter = WordFilter(), val never: WordFilter = WordFilter()) {
    public val isEmpty: Boolean get() = only.isEmpty && never.isEmpty
    public fun normalized(): WordRules = WordRules(only.normalized(), never.normalized())
}

/** How often an app may buzz the band. */
public data class Buzzing(
    /** At most one band alert per this many seconds from this app; what arrives meanwhile is sent when it's over. 0 is off. */
    val cooldownSeconds: Int = 0,
    /** Buzz again every this many minutes while the notification is still on the phone; 0 is off. */
    val repeatEveryMinutes: Int = 0,
    val repeatTimes: Int = 0,
) {
    /** Whether it buzzes again for the [round]th time, counted from 1. */
    public fun repeats(round: Int): Boolean = repeatEveryMinutes > 0 && round <= repeatTimes
}

/** The rules in force for one app. The defaults change nothing. */
public data class AppRule(
    val channels: ChannelFilter = ChannelFilter(),
    /** Direct-message vs group-chat filter. */
    val chatType: ChatTypeFilter = ChatTypeFilter.ALL,
    val words: WordRules = WordRules(),
    /** What the band shows: full message, title only, or just the app name. */
    val displayMode: DisplayMode = DisplayMode.FULL,
    val buzzing: Buzzing = Buzzing(),
    /** Goes through quiet hours, the phone's Do Not Disturb and "skip when unlocked". */
    val priority: Boolean = false,
) {
    /**
     * This rule as the one all apps share. Channels belong to one app, priority for everyone would
     * switch quiet hours off, and "groups only" would block everything that isn't a chat, so none of
     * them apply.
     */
    public fun shared(): AppRule = copy(
        channels = ChannelFilter(),
        chatType = if (chatType == ChatTypeFilter.GROUPS_ONLY) ChatTypeFilter.ALL else chatType,
        words = words.normalized(),
        priority = false,
    )

    /** The parts of this rule that differ from the plain defaults, for storage. */
    internal fun toOverride(): AppOverride {
        val plain = AppRule()
        return AppOverride(
            channels = channels,
            chatType = chatType.takeIf { it != plain.chatType },
            words = words.normalized().takeIf { !it.isEmpty },
            displayMode = displayMode.takeIf { it != plain.displayMode },
            buzzing = buzzing.takeIf { it != plain.buzzing },
            priority = priority,
        )
    }
}

/** What one app has set for itself. A null part follows the rule all apps share, also when that changes later. */
public data class AppOverride(
    val channels: ChannelFilter = ChannelFilter(),
    val chatType: ChatTypeFilter? = null,
    val words: WordRules? = null,
    val displayMode: DisplayMode? = null,
    val buzzing: Buzzing? = null,
    val priority: Boolean = false,
) {
    public val isEmpty: Boolean get() = this == AppOverride()

    /** The rule in force, given the one all apps share. */
    public fun over(shared: AppRule): AppRule = AppRule(
        channels = channels,
        chatType = chatType ?: shared.chatType,
        words = words ?: shared.words,
        displayMode = displayMode ?: shared.displayMode,
        buzzing = buzzing ?: shared.buzzing,
        priority = priority,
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
) {
    internal fun text(scope: MatchScope): String = when (scope) {
        MatchScope.ANY -> "$title\n$body"
        MatchScope.TITLE -> if (sender.isNullOrBlank()) title else "$title\n$sender"
        MatchScope.BODY -> messageText
    }
}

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
    /** Silent channels are off in every app, except the ones in its [ChannelFilter.silentOn]. */
    val skipSilentNotifications: Boolean = false,
)

/** Whether a notification is sent, or what holds it back. */
public enum class Verdict {
    SEND,
    CHANNEL,
    CHAT_TYPE,
    WORDS,
    QUIET_HOURS,
    PHONE_DND,
    SCREEN_ON,
    SILENT,
    COOLDOWN,

    /** The band wasn't connected. Set by the sender, never by [NotificationRules.decide]. */
    DISCONNECTED,
}

/** One version of a notification, to tell news from re-posts of the same thing. */
public data class Posted(
    val title: String,
    val body: String,
    /** When the newest chat message was written; null for notifications that aren't chats. */
    val messageAt: Long?,
    /** The notification's own time. */
    val postedAt: Long,
)

/** What to do when an app posts a notification again under the same key. */
public enum class Repost {
    /** Nothing new. */
    IGNORE,

    /** Changed, but not worth another buzz: update what the band shows. */
    REPLACE,

    /** News: buzz. */
    ALERT,
}

/** Decides whether a notification goes to the band. Pure, so it's tested without a phone. */
public object NotificationRules {
    public fun decide(
        rule: AppRule,
        global: GlobalRules,
        input: NotificationInput,
        at: Moment,
        checkCooldown: Boolean = true,
    ): Verdict {
        val skipped = global.skipSilentNotifications && input.isSilent
        if (!rule.channels.passes(input.channelId, input.parentChannelId, skipped)) return if (skipped) Verdict.SILENT else Verdict.CHANNEL

        when (rule.chatType) {
            ChatTypeFilter.ALL -> Unit
            ChatTypeFilter.DIRECT_ONLY -> if (input.isGroup) return Verdict.CHAT_TYPE
            ChatTypeFilter.GROUPS_ONLY -> if (!input.isGroup) return Verdict.CHAT_TYPE
        }

        if (rule.words.never.matches(input)) return Verdict.WORDS
        if (!rule.words.only.isEmpty && !rule.words.only.matches(input)) return Verdict.WORDS

        if (!rule.priority) {
            if (global.quietHours.contains(at.minuteOfDay)) return Verdict.QUIET_HOURS
            if (global.followPhoneDnd && at.phoneDnd) return Verdict.PHONE_DND
            if (global.skipWhenScreenOn && at.screenOn) return Verdict.SCREEN_ON
        }

        if (checkCooldown && rule.buzzing.cooldownSeconds > 0 && at.lastSentMillis != null &&
            at.nowMillis - at.lastSentMillis < rule.buzzing.cooldownSeconds * 1000L
        ) {
            return Verdict.COOLDOWN
        }
        return Verdict.SEND
    }

    /**
     * Whether [next], posted under the same key as [previous], is news. Two chat messages with the
     * same text are ("Hi", "Hi"); the same message posted again isn't, nor is an older one that's
     * back on top because the newest was deleted. [onlyAlertOnce] is the app asking not to alert
     * for updates, which only makes sense while the band still shows it ([onBand]).
     */
    public fun repost(previous: Posted?, next: Posted, onBand: Boolean, onlyAlertOnce: Boolean): Repost {
        if (previous == null) return Repost.ALERT
        val sameText = previous.title == next.title && previous.body == next.body
        if (previous.messageAt != null && next.messageAt != null) {
            return when {
                next.messageAt > previous.messageAt -> Repost.ALERT
                next.messageAt < previous.messageAt || sameText -> Repost.IGNORE
                else -> Repost.ALERT // some apps only keep whole seconds
            }
        }
        return when {
            sameText && (onlyAlertOnce || previous.postedAt == next.postedAt) -> Repost.IGNORE
            onlyAlertOnce && onBand -> Repost.REPLACE
            else -> Repost.ALERT
        }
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

    /** The rule all apps share as JSON; `""` when it changes nothing. */
    public fun encodeShared(rule: AppRule): String {
        val parts = rule.shared().toOverride()
        return if (parts.isEmpty) "" else buildString { appendRule(parts) }
    }

    public fun decodeShared(text: String?): AppRule {
        val m = text?.takeIf { it.isNotBlank() }?.let { Json.obj(it) } ?: return AppRule()
        return parseRule(m).over(AppRule()).shared()
    }

    /** Each app's own settings by package as JSON, for storage. Apps with none are left out. */
    public fun encode(rules: Map<String, AppOverride>): String = buildString {
        append('{')
        rules.filterValues { !it.isEmpty }.entries.sortedBy { it.key }.forEachIndexed { i, (pkg, r) ->
            if (i > 0) append(',')
            append(quote(pkg)).append(':')
            appendRule(r)
        }
        append('}')
    }

    public fun decode(text: String?): Map<String, AppOverride> {
        val root = text?.let { Json.obj(it) } ?: return emptyMap()
        return root.mapNotNull { (pkg, value) ->
            @Suppress("UNCHECKED_CAST")
            val m = value as? Map<String, Any?> ?: return@mapNotNull null
            (pkg to parseRule(m)).takeIf { !it.second.isEmpty }
        }.toMap()
    }

    /** Only the parts that are set, so the others keep following the shared rule. */
    private fun StringBuilder.appendRule(r: AppOverride) {
        append("{\"v\":").append(FORMAT)
        if (!r.channels.isOpen) {
            append(",\"channelMode\":").append(quote(r.channels.mode.name))
            append(",\"channelIds\":").append(list(r.channels.ids.sorted()))
        }
        if (r.channels.silentOn.isNotEmpty()) append(",\"silentOn\":").append(list(r.channels.silentOn.sorted()))
        r.chatType?.let { append(",\"chatType\":").append(quote(it.name)) }
        r.words?.let {
            appendWords("onlyIf", it.only)
            appendWords("neverIf", it.never)
        }
        r.displayMode?.let {
            append(",\"displayMode\":").append(quote(it.name))
            // For versions that only know this one: hides the message there too.
            append(",\"titleOnly\":").append(it != DisplayMode.FULL)
        }
        r.buzzing?.let {
            append(",\"cooldown\":").append(it.cooldownSeconds)
            append(",\"repeatEvery\":").append(it.repeatEveryMinutes)
            append(",\"repeatTimes\":").append(it.repeatTimes)
        }
        if (r.priority) append(",\"priority\":true")
        append('}')
    }

    private fun StringBuilder.appendWords(name: String, filter: WordFilter) {
        append(",\"$name\":").append(list(filter.words))
        if (filter.patterns.isNotEmpty()) append(",\"${name}Regex\":").append(list(filter.patterns))
        if (!filter.isEmpty && filter.scope != MatchScope.ANY) append(",\"${name}Scope\":").append(quote(filter.scope.name))
    }

    /**
     * Rules from before [FORMAT] 2 list every part, set or not, so the ones at their default count
     * as not set.
     */
    private fun parseRule(m: Map<String, Any?>): AppOverride {
        val legacy = ((m["v"] as? Number)?.toInt() ?: 1) < FORMAT
        val ids = strings(m["channelIds"]).toSet()
        val mode = enumOrNull<FilterMode>(m["channelMode"]) ?: FilterMode.EXCLUDE
        val rule = AppOverride(
            // An empty "only these" list used to mean no filter.
            channels = if (legacy && ids.isEmpty()) ChannelFilter() else ChannelFilter(mode, ids, strings(m["silentOn"]).toSet()),
            chatType = enumOrNull<ChatTypeFilter>(m["chatType"]),
            words = if ("onlyIf" in m || "neverIf" in m) WordRules(parseWords(m, "onlyIf"), parseWords(m, "neverIf")) else null,
            displayMode = enumOrNull<DisplayMode>(m["displayMode"]) ?: DisplayMode.TITLE_ONLY.takeIf { m["titleOnly"] == true },
            buzzing = if ("cooldown" in m) {
                Buzzing(
                    cooldownSeconds = (m["cooldown"] as? Number)?.toInt()?.coerceIn(0, 3600) ?: 0,
                    repeatEveryMinutes = (m["repeatEvery"] as? Number)?.toInt()?.coerceIn(0, 120) ?: 0,
                    repeatTimes = (m["repeatTimes"] as? Number)?.toInt()?.coerceIn(0, 10) ?: 0,
                )
            } else {
                null
            },
            priority = m["priority"] == true,
        )
        return if (legacy) rule.over(AppRule()).toOverride() else rule
    }

    private fun parseWords(m: Map<String, Any?>, name: String): WordFilter = WordFilter(
        words = strings(m[name]),
        patterns = strings(m["${name}Regex"]),
        scope = enumOrNull<MatchScope>(m["${name}Scope"]) ?: MatchScope.ANY,
    ).normalized()

    private fun strings(value: Any?): List<String> = (value as? List<*>).orEmpty().filterIsInstance<String>()

    private fun list(values: Collection<String>): String = values.joinToString(",", "[", "]", transform = ::quote)

    private const val FORMAT = 2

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
