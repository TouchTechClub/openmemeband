package club.touchtech.openmemeband.ui.today

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.protocol.activity.DailyTotals
import club.touchtech.openmemeband.protocol.activity.ManualKind
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.time.temporal.WeekFields
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/**
 * What a metric detail screen shows: one day, one calendar week or one calendar month. Each is a
 * pager: the last page is the period holding today, so you can't swipe past it.
 */
enum class Period(val pages: Int) {
    DAY(3_650),
    WEEK(522),
    MONTH(120),
    ;

    val last: Int get() = pages - 1

    /** The first day of the period holding [date]. */
    fun startOf(date: LocalDate, firstDay: DayOfWeek = firstDayOfWeek()): LocalDate = when (this) {
        DAY -> date
        WEEK -> date.with(TemporalAdjusters.previousOrSame(firstDay))
        MONTH -> date.withDayOfMonth(1)
    }

    /** The last day of the period that starts on [start]. */
    fun endOf(start: LocalDate): LocalDate = when (this) {
        DAY -> start
        WEEK -> start.plusDays(6)
        MONTH -> start.plusMonths(1).minusDays(1)
    }

    fun shift(start: LocalDate, by: Long): LocalDate = when (this) {
        DAY -> start.plusDays(by)
        WEEK -> start.plusWeeks(by)
        MONTH -> start.plusMonths(by)
    }

    /** The pager page of the period holding [date]; today's period is the last page. */
    fun pageOf(date: LocalDate, today: LocalDate, firstDay: DayOfWeek = firstDayOfWeek()): Int {
        val back = when (this) {
            DAY -> ChronoUnit.DAYS.between(date, today)
            WEEK -> ChronoUnit.WEEKS.between(startOf(date, firstDay), startOf(today, firstDay))
            MONTH -> ChronoUnit.MONTHS.between(startOf(date), startOf(today))
        }
        return (last - back).toInt().coerceIn(0, last)
    }

    /** The first day of the period on [page]. */
    fun startAt(page: Int, today: LocalDate, firstDay: DayOfWeek = firstDayOfWeek()): LocalDate =
        shift(startOf(today, firstDay), -(last - page).toLong())

    companion object {
        /** The week starts on the phone's locale's first day, as the "This week" card does. */
        fun firstDayOfWeek(locale: Locale = Locale.getDefault()): DayOfWeek = WeekFields.of(locale).firstDayOfWeek
    }
}

/** One day in a week or month view; every value is null where nothing was recorded. */
data class PeriodDay(
    val date: LocalDate,
    /** After today: nothing can be there yet. */
    val future: Boolean,
    val steps: Int?,
    val activeKcal: Int?,
    val distanceM: Int?,
    val restingHr: Int?,
    val avgHr: Int?,
    val minHr: Int?,
    val maxHr: Int?,
    val avgStress: Int?,
    val avgSpo2: Int?,
    val minSpo2: Int?,
    /** Resolved steps & active-calorie context used when overlaying live counters. */
    val activity: DailyTotals.DailyActivity = DailyTotals.DailyActivity(steps, activeKcal),
)

/** A week or a month of [PeriodDay]s, first day first. */
data class PeriodData(val period: Period, val start: LocalDate, val days: List<PeriodDay>) {
    val end: LocalDate get() = period.endOf(start)

    /** Days up to today. */
    val past: List<PeriodDay> get() = days.filter { !it.future }

    fun average(pick: (PeriodDay) -> Int?): Int? = days.mapNotNull(pick).takeIf { it.isNotEmpty() }?.average()?.let { Math.round(it).toInt() }

    fun total(pick: (PeriodDay) -> Int?): Int? = days.mapNotNull(pick).takeIf { it.isNotEmpty() }?.sum()
}

/**
 * Loads weeks and months for the metric detail screens straight from the health store: one minutes
 * query and one manual-readings query per period, plus the band's daily summary for each day.
 * Results are cached per period and reloaded only when the store changes.
 */
class PeriodViewModel(application: Application) : AndroidViewModel(application) {
    private val store = application.features.health.store
    private val zone: ZoneId get() = ZoneId.systemDefault()

    private data class Key(val period: Period, val start: LocalDate)

    /** (store version it was loaded at, data); least recently used dropped past [CACHE]. */
    private val cache = object : LinkedHashMap<Key, Pair<Long, PeriodData>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, Pair<Long, PeriodData>>?) = size > CACHE
    }

    /** What's cached for the period, possibly from before the last sync; null if never loaded. */
    fun cached(period: Period, start: LocalDate): PeriodData? = synchronized(cache) { cache[Key(period, start)]?.second }

    /** The period, reloaded whenever the store changes. */
    fun data(period: Period, start: LocalDate): Flow<PeriodData> {
        val key = Key(period, start)
        return store.changes.map { version ->
            synchronized(cache) { cache[key] }?.takeIf { it.first == version }?.second
                ?: load(period, start).also { synchronized(cache) { cache[key] = version to it } }
        }.flowOn(Dispatchers.IO)
    }

    private fun start(d: LocalDate) = d.atStartOfDay(zone).toEpochSecond()

    /** Running totals for one day while the period's minutes stream past. */
    private class Acc {
        var steps = 0
        var stepsN = 0
        var kcal = 0
        var kcalN = 0
        var kcalFloor = 0
        var distance = 0
        var distanceN = 0
        var hr = 0L
        var hrN = 0
        var hrMin = Int.MAX_VALUE
        var hrMax = Int.MIN_VALUE
        var stress = 0L
        var stressN = 0
        var spo2 = 0L
        var spo2N = 0
        var spo2Min = Int.MAX_VALUE

        fun hr(v: Int) {
            hr += v
            hrN++
            hrMin = minOf(hrMin, v)
            hrMax = maxOf(hrMax, v)
        }

        fun stress(v: Int) {
            stress += v
            stressN++
        }

        fun spo2(v: Int) {
            spo2 += v
            spo2N++
            spo2Min = minOf(spo2Min, v)
        }
    }

    private fun load(period: Period, first: LocalDate): PeriodData {
        val last = period.endOf(first)
        val today = LocalDate.now()
        val count = ChronoUnit.DAYS.between(first, last).toInt() + 1
        val starts = LongArray(count + 1) { start(first.plusDays(it.toLong())) }
        val accs = Array(count) { Acc() }
        val known = if (first.isAfter(today)) 0 else (ChronoUnit.DAYS.between(first, minOf(last, today)).toInt() + 1)
        if (known > 0) {
            val from = starts[0]
            val to = starts[known]
            fun dayOf(t: Long): Int {
                var i = 0
                while (i < known - 1 && t >= starts[i + 1]) i++
                return i
            }
            var i = 0
            store.minutes(from, to).forEach { m ->
                // Minutes come sorted, so the day index only moves forward.
                while (i < known - 1 && m.time >= starts[i + 1]) i++
                val a = accs[i]
                m.steps?.let {
                    a.steps += it
                    a.stepsN++
                }
                m.activeKcal?.let {
                    a.kcal += it
                    a.kcalN++
                    if (it > 1) a.kcalFloor += it - 1
                }
                m.distance?.let {
                    a.distance += it
                    a.distanceN++
                }
                m.hr?.let(a::hr)
                m.stress?.let(a::stress)
                m.spo2?.let(a::spo2)
            }
            store.manual(from, to).forEach { r ->
                val a = accs[dayOf(r.time)]
                when (r.kind) {
                    ManualKind.HEART_RATE -> a.hr(r.value)
                    ManualKind.STRESS -> a.stress(r.value)
                    ManualKind.SPO2 -> a.spo2(r.value)
                    else -> Unit
                }
            }
        }
        val days = (0 until count).map { i ->
            val date = first.plusDays(i.toLong())
            if (i >= known) return@map PeriodDay(date, date.isAfter(today), null, null, null, null, null, null, null, null, null, null)
            val a = accs[i]
            val ds = starts[i]
            // The band dates its summary at local midnight in its own zone; allow some slack.
            val s: HealthStore.Summary? = store.summary(ds - 3 * 3600, ds + 3 * 3600)
            val minuteSteps = a.steps.takeIf { a.stepsN > 0 }
            val minuteKcal = a.kcal.takeIf { a.kcalN > 0 }
            val minuteKcalFloor = a.kcalFloor.takeIf { a.kcalN > 0 }
            val activity = DailyTotals.resolve(minuteSteps, minuteKcal, minuteKcalFloor, s?.toSummaryCounters())
            PeriodDay(
                date = date,
                future = false,
                steps = activity.steps,
                activeKcal = activity.activeKcal,
                distanceM = a.distance.takeIf { a.distanceN > 0 },
                restingHr = s?.restingHr,
                avgHr = s?.avgHr ?: avg(a.hr, a.hrN),
                minHr = s?.minHr ?: a.hrMin.takeIf { a.hrN > 0 },
                maxHr = s?.maxHr ?: a.hrMax.takeIf { a.hrN > 0 },
                avgStress = s?.avgStress ?: avg(a.stress, a.stressN),
                avgSpo2 = s?.avgSpo2 ?: avg(a.spo2, a.spo2N),
                minSpo2 = a.spo2Min.takeIf { a.spo2N > 0 },
                activity = activity,
            )
        }
        return PeriodData(period, first, days)
    }

    private fun avg(sum: Long, n: Int): Int? = if (n > 0) Math.round(sum.toDouble() / n).toInt() else null

    private companion object {
        const val CACHE = 24
    }
}
