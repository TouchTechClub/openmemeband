package club.touchtech.openmemeband.protocol.cycle

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** One logged period. [end] is the last day (inclusive); null while it's still going. [updated] is Unix seconds. */
public data class Period(val start: LocalDate, val end: LocalDate?, val updated: Long = 0L) {
    // Dates stay out of logs.
    override fun toString(): String = "Period(${if (end == null) "ongoing" else "ended"})"
}

/** The user's own numbers, used until there's enough history to estimate them. */
public data class CycleSettings(
    val periodDays: Int = DEFAULT_PERIOD_DAYS,
    val cycleDays: Int = DEFAULT_CYCLE_DAYS,
    /** Show predicted periods, ovulation and the fertile window. Off shows logged days only. */
    val predictions: Boolean = true,
) {
    public companion object {
        public const val DEFAULT_PERIOD_DAYS: Int = 5
        public const val DEFAULT_CYCLE_DAYS: Int = 28
        public val PERIOD_RANGE: IntRange = 2..15
        public val CYCLE_RANGE: IntRange = 15..60
    }
}

public enum class DayKind { NONE, PERIOD, OVULATION, FERTILE }

/**
 * Cycle estimates (docs/protocol/spec-sos-todo-cycle.md §3.4):
 *
 * - Period length: with at least three finished periods in the last 120 days, from the newest three;
 *   otherwise the user's setting.
 * - Cycle length: with at least four periods started in the last 120 days, from the three gaps
 *   between the newest four starts; otherwise the user's setting.
 * - "From three values": if two are equal, that value; otherwise their average, rounded down.
 * - Cycles repeat every cycle length from the newest start, forwards and backwards.
 * - Ovulation day (1-based day of the cycle): cycle length − 13, or day 6 for 12–19 day cycles, none
 *   outside 12–59 days. The fertile window runs from 5 days before ovulation to 4 days after.
 */
public class CycleForecast(periods: List<Period>, private val settings: CycleSettings, private val today: LocalDate) {
    private val sorted = periods.sortedByDescending { it.start }
    private val windowStart = today.minusDays(WINDOW_DAYS)

    /** Estimated period length in days. */
    public val periodDays: Int

    /** Estimated cycle length in days. */
    public val cycleDays: Int

    /** The newest logged period's first day, or null with nothing logged. */
    public val latestStart: LocalDate? = sorted.firstOrNull()?.start

    /** The newest period's last day: as logged, or estimated while it's still going. */
    public val latestEnd: LocalDate?

    init {
        val ended = sorted.filter { it.end != null && !it.end.isAfter(today) && !it.start.isBefore(windowStart) }.take(4)
        periodDays = if (ended.size < 3) {
            settings.periodDays
        } else {
            fromThree(ended[0].days(), ended[1].days(), ended[2].days())
        }
        val recent = sorted.filter { !it.start.isBefore(windowStart) }.take(4)
        cycleDays = if (recent.size < 4) {
            settings.cycleDays
        } else {
            fromThree(gap(recent[1], recent[0]), gap(recent[2], recent[1]), gap(recent[3], recent[2]))
        }.takeIf { it > 0 } ?: settings.cycleDays
        val latest = sorted.firstOrNull()
        latestEnd = when {
            latest == null -> null
            latest.end != null -> latest.end
            settings.predictions -> maxOf(latest.start.plusDays(periodDays - 1L), today)
            else -> today
        }
    }

    /** The ovulation day as a 1-based day of the cycle, or null when there is none. */
    public val ovulationIndex: Int? = when (cycleDays) {
        in 12..19 -> 6
        in 20..59 -> cycleDays - 13
        else -> null
    }

    /** First and last 1-based day of the cycle in the fertile window. */
    public val fertileIndices: IntRange? = ovulationIndex?.takeIf { it > 0 }?.let { (it - 5)..(it + 4) }

    /** The first day of the (logged or predicted) cycle that [date] falls in. */
    public fun cycleStart(date: LocalDate): LocalDate {
        val base = latestStart ?: return date
        val gap = ChronoUnit.DAYS.between(base, date)
        return base.plusDays(Math.floorDiv(gap, cycleDays.toLong()) * cycleDays)
    }

    /** True when [date] is inside a logged period. An ongoing one counts up to today. */
    public fun isLogged(date: LocalDate): Boolean = sorted.any { p ->
        val end = p.end ?: today
        !date.isBefore(p.start) && !date.isAfter(end)
    }

    /** What [date] is by the forecast alone (period first, then ovulation, then fertile). */
    public fun predicted(date: LocalDate): DayKind {
        val start = latestStart ?: return DayKind.NONE
        val cs = cycleStart(date)
        val currentCycleEnd = start.plusDays(cycleDays - 1L)
        val inPeriod = if (date.isAfter(start) && !date.isAfter(currentCycleEnd)) {
            !date.isAfter(latestEnd ?: start)
        } else {
            !date.isBefore(cs) && !date.isAfter(cs.plusDays(periodDays - 1L))
        }
        val ovulation = ovulationIndex
        return when {
            inPeriod -> DayKind.PERIOD
            ovulation != null && ovulation > 0 && date == cs.plusDays(ovulation - 1L) -> DayKind.OVULATION
            fertileIndices?.let { r -> !date.isBefore(cs.plusDays(r.first - 1L)) && !date.isAfter(cs.plusDays(r.last - 1L)) } == true ->
                DayKind.FERTILE
            else -> DayKind.NONE
        }
    }

    /** The first day after which days are forecast rather than logged. */
    public val firstForecastDay: LocalDate? = latestEnd?.plusDays(1)

    /** What the app and band show for [date]: logged days up to the newest period, the forecast after it. */
    public fun kind(date: LocalDate): DayKind {
        val first = firstForecastDay ?: return DayKind.NONE
        if (date.isBefore(first)) {
            // Logged days, plus the rest of an ongoing period up to its estimated end.
            val inLatest = latestStart != null && !date.isBefore(latestStart) && date.isBefore(first)
            return if (isLogged(date) || inLatest) DayKind.PERIOD else DayKind.NONE
        }
        return if (settings.predictions) predicted(date) else DayKind.NONE
    }

    /** The next predicted period start after [from], or null with nothing logged. */
    public fun nextPeriod(from: LocalDate = today): LocalDate? {
        if (latestStart == null) return null
        val cs = cycleStart(from)
        return if (cs.isAfter(from)) cs else cs.plusDays(cycleDays.toLong())
    }

    /** The ovulation day of the cycle containing [date], if the cycle has one. */
    public fun ovulationIn(date: LocalDate): LocalDate? = ovulationIndex?.takeIf { it > 0 && latestStart != null }?.let { cycleStart(date).plusDays(it - 1L) }

    /** The fertile window of the cycle containing [date]. */
    public fun fertileIn(date: LocalDate): ClosedRange<LocalDate>? {
        val r = fertileIndices ?: return null
        if (latestStart == null) return null
        val cs = cycleStart(date)
        return cs.plusDays(r.first - 1L)..cs.plusDays(r.last - 1L)
    }

    /**
     * What comes after [date] for the band's "next" field: the fertile window's start when it's still
     * ahead in this cycle, otherwise the next period. Type 3 is fertile, 1 is period.
     */
    public fun nextEventAfter(date: LocalDate): Pair<LocalDate, Int>? {
        if (latestStart == null) return null
        val next = cycleStart(date).plusDays(cycleDays.toLong())
        val r = fertileIndices ?: return next to EVENT_PERIOD
        val fertileStart = cycleStart(date).plusDays(r.first - 1L)
        return if (date.isBefore(fertileStart)) fertileStart to EVENT_FERTILE else next to EVENT_PERIOD
    }

    private fun Period.days(): Int = (ChronoUnit.DAYS.between(start, end ?: today) + 1).toInt()

    private fun gap(older: Period, newer: Period): Int = ChronoUnit.DAYS.between(older.start, newer.start).toInt()

    public companion object {
        /** How far back the history is read, in days. */
        public const val WINDOW_DAYS: Long = 120
        public const val EVENT_PERIOD: Int = 1
        public const val EVENT_FERTILE: Int = 3

        /** Two equal values win; otherwise the average, rounded down. */
        public fun fromThree(x: Int, y: Int, z: Int): Int = when {
            x == y || x == z -> x
            y == z -> y
            else -> (x + y + z) / 3
        }
    }
}
