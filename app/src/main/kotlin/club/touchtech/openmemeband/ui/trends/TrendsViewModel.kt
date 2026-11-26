package club.touchtech.openmemeband.ui.trends

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.DailyGoal
import club.touchtech.openmemeband.features.GoalKind
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.NightScore
import club.touchtech.openmemeband.health.SleepScores
import club.touchtech.openmemeband.ui.health.TrendDay
import club.touchtech.openmemeband.ui.health.TrendRange
import club.touchtech.openmemeband.ui.health.Trends
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Everything one Trends page shows: the days of its window ([trends]) and, index for index,
 * workouts, standing hours and the night's sleep score; plus the period before (for "vs last week").
 */
data class TrendPage(
    val trends: Trends,
    val workouts: List<Int>,
    val standingHours: List<Int?>,
    /** Score of the longest night that ended on each day. */
    val sleepScores: List<NightScore?>,
    /** Average resting heart rate over the period just before this one. */
    val previousRestingHr: Int?,
)

/**
 * Loads Trends pages. Each swipeable page asks for its own window, so the pages either side of
 * the one on screen are ready while you drag. Windows end on [TrendPage.trends] `end` and run back
 * one whole range (7 or 30 days), as HealthViewModel's single window did.
 */
class TrendsViewModel(application: Application) : AndroidViewModel(application) {
    private val store = application.features.health.store

    /** Recent windows, so swiping back and forth doesn't reload; the oldest are dropped. */
    private val pages = object : LinkedHashMap<Pair<TrendRange, LocalDate>, StateFlow<TrendPage?>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<TrendRange, LocalDate>, StateFlow<TrendPage?>>?) = size > 12
    }

    fun page(range: TrendRange, end: LocalDate): StateFlow<TrendPage?> = synchronized(pages) {
        pages.getOrPut(range to end) {
            store.changes.map { load(range, end) }
                .flowOn(Dispatchers.IO)
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
        }
    }

    private fun load(range: TrendRange, end: LocalDate): TrendPage {
        val zone = ZoneId.systemDefault()
        val first = end.minusDays(range.days - 1L)
        fun startOf(d: LocalDate) = d.atStartOfDay(zone).toEpochSecond()
        fun endDay(s: HealthStore.Sleep) = Instant.ofEpochSecond(s.end).atZone(zone).toLocalDate()
        val from = startOf(first)
        val to = startOf(end.plusDays(1))
        val days = (0 until range.days).map { first.plusDays(it.toLong()) }
        // The band dates its summary at local midnight in its own zone; allow some slack (as HealthViewModel does).
        fun summary(d: LocalDate) = startOf(d).let { s -> store.summary(s - 3 * 3600, s + 3 * 3600) }
        // Nights are filed under the day they end on; naps don't count. Two extra days for the
        // first night's predecessor (sleep score regularity).
        val sleeps = store.sleeps(from - 2 * 86_400L, to)
        val nights = sleeps.filter { !it.nap }.groupBy(::endDay)
        val perDayWorkouts = store.workouts(limit = 5_000)
            .filter { it.start in from until to }
            .groupingBy { Instant.ofEpochSecond(it.start).atZone(zone).toLocalDate() }
            .eachCount()
        val summaries = days.associateWith(::summary)
        val trendDays = days.map { date ->
            val start = startOf(date)
            val a = store.aggregate(start, start + 86_400)
            val sm = summaries[date]
            val sleep = nights[date].orEmpty()
            TrendDay(
                date = date,
                steps = listOfNotNull(a.steps, sm?.steps).maxOrNull(),
                activeKcal = listOfNotNull(a.activeKcal, sm?.activeKcal).maxOrNull(),
                distanceM = a.distance,
                restingHr = sm?.restingHr,
                avgStress = sm?.avgStress ?: a.avgStress,
                avgSpo2 = sm?.avgSpo2 ?: a.avgSpo2,
                sleepMin = sleep.takeIf { it.isNotEmpty() }?.sumOf(::asleep),
                deepMin = sleep.mapNotNull { it.deepMin }.takeIf { it.isNotEmpty() }?.sum(),
                remMin = sleep.mapNotNull { it.remMin }.takeIf { it.isNotEmpty() }?.sum(),
            )
        }
        val scores = days.map { date ->
            nights[date]?.maxByOrNull { it.end - it.start }?.let { SleepScores.of(it, store.stages(it.start), sleeps) }
        }
        val previous = (1..range.days).mapNotNull { summary(first.minusDays(it.toLong()))?.restingHr }
        return TrendPage(
            trends = Trends(range, end, trendDays),
            workouts = days.map { perDayWorkouts[it] ?: 0 },
            standingHours = days.map { summaries[it]?.standingHours },
            sleepScores = scores,
            previousRestingHr = previous.takeIf { it.isNotEmpty() }?.average()?.let { Math.round(it).toInt() },
        )
    }

    private fun asleep(s: HealthStore.Sleep): Int =
        listOfNotNull(s.deepMin, s.lightMin, s.remMin).takeIf { it.isNotEmpty() }?.sum() ?: ((s.end - s.start) / 60).toInt()
}

/** One goal across the period: [met] per day, or null when the app can't measure that kind. */
data class GoalDays(val goal: DailyGoal, val met: List<Boolean>?, val hasData: List<Boolean>) {
    val count: Int get() = met?.count { it } ?: 0
}

/** Met / not met per day for each goal, from what the store has. */
fun goalDays(goals: List<DailyGoal>, page: TrendPage): List<GoalDays> {
    val days = page.trends.days
    return goals.map { g ->
        val values: List<Int?> = when (g.kind) {
            GoalKind.CALORIES -> days.map { it.activeKcal }
            GoalKind.SLEEP -> days.map { it.sleepMin }
            GoalKind.STEPS -> days.map { it.steps }
            GoalKind.DISTANCE -> days.map { it.distanceM }
            GoalKind.WORKOUT -> page.workouts
            GoalKind.STANDING -> page.standingHours
        }
        val target = when (g.kind) {
            GoalKind.SLEEP -> g.target * 60
            GoalKind.DISTANCE -> g.target * 1000
            else -> g.target
        }
        GoalDays(
            goal = g,
            met = values.map { (it ?: -1) >= target },
            hasData = values.map { it != null },
        )
    }
}

/** How a goal went over the period, for the summary sentence. */
enum class GoalVerdict { ON_TRACK, SHORT, MIXED, UNKNOWN }

/**
 * On track when met on at least 70 % of the days the band recorded, short when met on 30 % or
 * fewer. Workouts count every day of the period (no workout is a real "no").
 */
fun GoalDays.verdict(): GoalVerdict {
    val m = met ?: return GoalVerdict.UNKNOWN
    val counted = if (goal.kind == GoalKind.WORKOUT) m.size else hasData.count { it }
    if (counted == 0) return GoalVerdict.UNKNOWN
    val ratio = count / counted.toFloat()
    return when {
        ratio >= 0.7f -> GoalVerdict.ON_TRACK
        ratio <= 0.3f -> GoalVerdict.SHORT
        else -> GoalVerdict.MIXED
    }
}
