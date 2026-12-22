package club.touchtech.openmemeband.protocol.activity

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Groups sleep sessions into one page per wake-up day: the day's main sleep in focus, with any
 * naps or secondary sleep stretches from that same night/day kept together as extra cards.
 */
public object SleepDays {
    /**
     * A pre-midnight short stretch ending at or after this local hour attaches to the following
     * morning's main night when that main night starts within [EVENING_GAP_S].
     */
    private const val EVENING_CUTOFF_HOUR = 21
    private const val EVENING_GAP_S = 3L * 3600

    /** Sleeps with fewer minutes asleep than this (3 hours) are treated as naps, matching Mi Fitness. */
    public const val MIN_NIGHT_MIN: Int = SleepScore.MIN_ASLEEP_MIN

    /** True when the session is explicitly flagged as a nap or has under 3 hours asleep. */
    public fun isNap(nap: Boolean, asleepMin: Int): Boolean = nap || asleepMin < MIN_NIGHT_MIN

    public data class Entry<T>(
        val item: T,
        val start: Long,
        val end: Long,
        val asleepMin: Int,
        val nap: Boolean,
    ) {
        public val isNap: Boolean get() = isNap(nap, asleepMin)
    }

    /** One calendar wake-up day: [main] in focus, [extras] chronologically (naps and secondary stretches). */
    public data class Day<T>(
        val date: LocalDate,
        val main: T,
        val extras: List<T>,
    )

    /**
     * Groups [entries] by wake-up calendar day in [zone], oldest first.
     *
     * Rules:
     * 1. Each session initially belongs to the local calendar date on which it ended (`end`).
     * 2. If a short session (nap or under 3 hours) ended late in the evening (>= 21:00) and a
     *    longer non-nap sleep ending the next morning starts within 3 hours after it, it attaches
     *    to that next morning's night instead of sitting on the previous day.
     * 3. Within each day there is at most one [Day]: the main sleep is the longest non-nap session
     *    (at least 3 hours asleep; or the longest nap when a day has only naps). Every other session
     *    on that day — whether a nap or a second sleep stretch — becomes an entry in [Day.extras].
     */
    public fun <T> group(entries: List<Entry<T>>, zone: ZoneId): List<Day<T>> {
        if (entries.isEmpty()) return emptyList()
        val sorted = entries.sortedBy { it.start }
        val endDates = sorted.map { Instant.ofEpochSecond(it.end).atZone(zone) }
        val assigned = endDates.map { it.toLocalDate() }.toMutableList()

        // Attach a late-evening pre-midnight nap/stretch to the main night that immediately follows it.
        for (i in sorted.indices) {
            val e = sorted[i]
            val endZoned = endDates[i]
            if (!e.isNap || endZoned.hour < EVENING_CUTOFF_HOUR) continue
            val nextDate = assigned[i].plusDays(1)
            val followingMain = sorted.withIndex().any { (j, other) ->
                j != i &&
                    !other.isNap &&
                    assigned[j] == nextDate &&
                    other.start >= e.end &&
                    other.start - e.end <= EVENING_GAP_S &&
                    other.asleepMin > e.asleepMin
            }
            if (followingMain) assigned[i] = nextDate
        }

        val byDay = linkedMapOf<LocalDate, MutableList<Entry<T>>>()
        for (i in sorted.indices) {
            byDay.getOrPut(assigned[i]) { mutableListOf() }.add(sorted[i])
        }

        return byDay.entries
            .sortedBy { it.key }
            .map { (date, list) ->
                val pool = list.filter { !it.isNap }.ifEmpty { list }
                val main = pool.maxWith(compareBy<Entry<T>>({ it.asleepMin }, { it.end - it.start }, { it.end }))
                val extras = list.filter { it !== main }.sortedBy { it.start }.map { it.item }
                Day(date = date, main = main.item, extras = extras)
            }
    }
}
