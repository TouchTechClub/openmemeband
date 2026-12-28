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

/** One app's rules. The defaults change nothing. */
public data class AppRule(
    /** Send only if the title or text contains one of these (case-insensitive). Empty: no such filter. */
    val onlyIf: List<String> = emptyList(),
    /** Never send if the title or text contains one of these. */
    val neverIf: List<String> = emptyList(),
    /** Send the title only, never the message text. */
    val titleOnly: Boolean = false,
    /** Goes through quiet hours, the phone's Do Not Disturb and "skip when unlocked". */
    val priority: Boolean = false,
    /** At most one band alert per this many seconds from this app; 0 is off. */
    val cooldownSeconds: Int = 0,
    /** Buzz again every this many minutes while the notification is still on the phone; 0 is off. */
    val repeatEveryMinutes: Int = 0,
    val repeatTimes: Int = 0,
) {
    val isDefault: Boolean get() = this == AppRule()

    /** Whether it buzzes again for the [round]th time, counted from 1. */
    public fun repeats(round: Int): Boolean = repeatEveryMinutes > 0 && round <= repeatTimes
}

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
)

public enum class Verdict { SEND, QUIET_HOURS, PHONE_DND, SCREEN_ON, FILTERED, COOLDOWN }

/** Decides whether a notification goes to the band. Pure, so it's tested without a phone. */
public object NotificationRules {
    public fun decide(rule: AppRule, global: GlobalRules, title: String, body: String, at: Moment, checkCooldown: Boolean = true): Verdict {
        val text = "$title\n$body"
        if (rule.neverIf.any { text.contains(it, ignoreCase = true) }) return Verdict.FILTERED
        if (rule.onlyIf.isNotEmpty() && rule.onlyIf.none { text.contains(it, ignoreCase = true) }) return Verdict.FILTERED
        if (!rule.priority) {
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

    /** Words typed as a comma- or line-separated list. */
    public fun words(text: String): List<String> = text.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    /** Rules by package as JSON, for storage. Apps with default rules are left out. */
    public fun encode(rules: Map<String, AppRule>): String = buildString {
        append('{')
        rules.filterValues { !it.isDefault }.entries.sortedBy { it.key }.forEachIndexed { i, (pkg, r) ->
            if (i > 0) append(',')
            append(quote(pkg)).append(":{")
            append("\"onlyIf\":").append(r.onlyIf.joinToString(",", "[", "]", transform = ::quote))
            append(",\"neverIf\":").append(r.neverIf.joinToString(",", "[", "]", transform = ::quote))
            append(",\"titleOnly\":").append(r.titleOnly)
            append(",\"priority\":").append(r.priority)
            append(",\"cooldown\":").append(r.cooldownSeconds)
            append(",\"repeatEvery\":").append(r.repeatEveryMinutes)
            append(",\"repeatTimes\":").append(r.repeatTimes)
            append('}')
        }
        append('}')
    }

    public fun decode(text: String?): Map<String, AppRule> {
        val root = text?.let { Json.obj(it) } ?: return emptyMap()
        return root.mapNotNull { (pkg, value) ->
            @Suppress("UNCHECKED_CAST")
            val m = value as? Map<String, Any?> ?: return@mapNotNull null
            pkg to AppRule(
                onlyIf = (m["onlyIf"] as? List<*>).orEmpty().filterIsInstance<String>(),
                neverIf = (m["neverIf"] as? List<*>).orEmpty().filterIsInstance<String>(),
                titleOnly = m["titleOnly"] == true,
                priority = m["priority"] == true,
                cooldownSeconds = (m["cooldown"] as? Number)?.toInt()?.coerceIn(0, 3600) ?: 0,
                repeatEveryMinutes = (m["repeatEvery"] as? Number)?.toInt()?.coerceIn(0, 120) ?: 0,
                repeatTimes = (m["repeatTimes"] as? Number)?.toInt()?.coerceIn(0, 10) ?: 0,
            )
        }.toMap()
    }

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
