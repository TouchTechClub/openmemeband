package club.touchtech.openmemeband.protocol.rules

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** Where word filters look inside a notification. */
public enum class MatchScope { ANY, TITLE, BODY }

/** Words (found anywhere, ignoring case) and regular expressions, and where to look for them. */
public data class WordFilter(
    val words: List<String> = emptyList(),
    /** Regular expressions, see [Patterns]. */
    val patterns: List<String> = emptyList(),
    val scope: MatchScope = MatchScope.ANY,
) {
    public val size: Int get() = words.size + patterns.size
    public val isEmpty: Boolean get() = size == 0

    /** Drops a scope that has no effect because there is nothing to look for. */
    public fun normalized(): WordFilter = if (isEmpty) WordFilter() else this

    /** True when any word or pattern is found. */
    public fun matches(input: NotificationInput): Boolean {
        if (isEmpty) return false
        val text = input.text(scope)
        return words.any { text.contains(it, ignoreCase = true) } || patterns.any { Patterns.matches(it, text) }
    }

    public companion object {
        /** Words typed as a comma- or line-separated list. */
        public fun words(text: String): List<String> = text.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    }
}

/** Why a regular expression can't be used as a filter. */
public enum class PatternProblem { INVALID, TOO_LONG, MATCHES_EVERYTHING, TOO_SLOW }

/**
 * Runs the user's regular expressions. Case is ignored, and `^` and `$` match at every line (the
 * title and the text are separate lines). A pattern can take practically forever on some texts, and
 * notifications are filtered on the main thread, so each match runs on a worker with a time limit;
 * a pattern that keeps running over it is skipped until the app restarts.
 */
public object Patterns {
    public const val MAX_LENGTH: Int = 200
    private const val MAX_TEXT = 2_000
    private const val LIMIT_MS = 400L
    private const val MAX_TIMEOUTS = 2

    /** Long enough for a bad pattern to go over the limit, short enough that it still ends. */
    private const val SLOW_LENGTH = 24

    private val compiled = ConcurrentHashMap<String, Regex>()
    private val timeouts = ConcurrentHashMap<String, Int>()
    private val workers = Executors.newCachedThreadPool { task -> Thread(task, "notification-regex").apply { isDaemon = true } }

    /** Texts that make common badly nested patterns blow up. */
    private val slowTexts = listOf("a".repeat(SLOW_LENGTH) + "!", "1".repeat(SLOW_LENGTH) + "!", " ".repeat(SLOW_LENGTH) + "!")

    /** What's wrong with [pattern], or null when it can be used. */
    public fun check(pattern: String): PatternProblem? {
        if (pattern.length > MAX_LENGTH) return PatternProblem.TOO_LONG
        val regex = runCatching { compile(pattern) }.getOrNull() ?: return PatternProblem.INVALID
        return try {
            when {
                find(regex, "") && find(regex, "\u00a7") -> PatternProblem.MATCHES_EVERYTHING
                else -> {
                    slowTexts.forEach { find(regex, it) }
                    null
                }
            }
        } catch (_: TimeoutException) {
            PatternProblem.TOO_SLOW
        } catch (_: ExecutionException) {
            PatternProblem.TOO_SLOW
        }
    }

    /** True when [pattern] is found in [text]; false for a pattern that's invalid or too slow. */
    public fun matches(pattern: String, text: String): Boolean {
        if ((timeouts[pattern] ?: 0) >= MAX_TIMEOUTS) return false
        val regex = runCatching { compile(pattern) }.getOrNull() ?: return false
        return try {
            find(regex, text.take(MAX_TEXT))
        } catch (_: TimeoutException) {
            timeouts.merge(pattern, 1, Int::plus)
            false
        } catch (_: ExecutionException) {
            false // the regex engine ran out of stack
        }
    }

    private fun compile(pattern: String): Regex =
        compiled.getOrPut(pattern) { Regex(pattern, setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE)) }

    private fun find(regex: Regex, text: String): Boolean {
        val result = workers.submit<Boolean> { regex.containsMatchIn(text) }
        return try {
            result.get(LIMIT_MS, TimeUnit.MILLISECONDS)
        } finally {
            result.cancel(true)
        }
    }
}
