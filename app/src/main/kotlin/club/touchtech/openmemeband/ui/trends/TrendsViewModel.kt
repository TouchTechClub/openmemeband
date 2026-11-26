package club.touchtech.openmemeband.ui.trends

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.DailyGoal
import club.touchtech.openmemeband.features.GoalKind
import club.touchtech.openmemeband.ui.health.TrendRange
import club.touchtech.openmemeband.ui.health.Trends
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * What the Trends tab needs beyond [Trends]: per-day workouts and standing hours (for goals),
 * and the period before (for "vs last week"). Same window as [Trends], index for index.
 */
data class TrendExtras(
    val range: TrendRange,
    val end: LocalDate,
    val workouts: List<Int>,
    val standingHours: List<Int?>,
    /** Average resting heart rate over the period just before this one. */
    val previousRestingHr: Int?,
) {
    fun matches(t: Trends) = t.range == range && t.end == end && t.days.size == workouts.size
}

/** Reads the extras for the window the Trends tab shows; the window itself lives in HealthViewModel. */
class TrendsViewModel(application: Application) : AndroidViewModel(application) {
    private val store = application.features.health.store
    private val window = MutableStateFlow<Pair<TrendRange, LocalDate>?>(null)

    val extras: StateFlow<TrendExtras?> = combine(store.changes, window) { _, w -> w?.let { load(it.first, it.second) } }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun follow(range: TrendRange, end: LocalDate) {
        window.value = range to end
    }

    private fun load(range: TrendRange, end: LocalDate): TrendExtras {
        val zone = ZoneId.systemDefault()
        val first = end.minusDays(range.days - 1L)
        fun startOf(d: LocalDate) = d.atStartOfDay(zone).toEpochSecond()
        val from = startOf(first)
        val to = startOf(end.plusDays(1))
        val perDay = store.workouts(limit = 5_000)
            .filter { it.start in from until to }
            .groupingBy { Instant.ofEpochSecond(it.start).atZone(zone).toLocalDate() }
            .eachCount()
        // The band dates its summary at local midnight in its own zone; allow some slack (as HealthViewModel does).
        fun summary(d: LocalDate) = startOf(d).let { s -> store.summary(s - 3 * 3600, s + 3 * 3600) }
        val days = (0 until range.days).map { first.plusDays(it.toLong()) }
        val previous = (1..range.days).mapNotNull { summary(first.minusDays(it.toLong()))?.restingHr }
        return TrendExtras(
            range = range,
            end = end,
            workouts = days.map { perDay[it] ?: 0 },
            standingHours = days.map { summary(it)?.standingHours },
            previousRestingHr = previous.takeIf { it.isNotEmpty() }?.average()?.let { Math.round(it).toInt() },
        )
    }
}

/** One goal across the period: [met] per day, or null when the app can't measure that kind. */
data class GoalDays(val goal: DailyGoal, val met: List<Boolean>?, val hasData: List<Boolean>) {
    val count: Int get() = met?.count { it } ?: 0
}

/** Met / not met per day for each goal, from what the store has. Moving minutes aren't recorded. */
fun goalDays(goals: List<DailyGoal>, trends: Trends, extras: TrendExtras?): List<GoalDays> {
    val ex = extras?.takeIf { it.matches(trends) }
    return goals.map { g ->
        val values: List<Int?>? = when (g.kind) {
            GoalKind.CALORIES -> trends.days.map { it.activeKcal }
            GoalKind.SLEEP -> trends.days.map { it.sleepMin }
            GoalKind.STEPS -> trends.days.map { it.steps }
            GoalKind.DISTANCE -> trends.days.map { it.distanceM }
            GoalKind.WORKOUT -> ex?.workouts
            GoalKind.STANDING -> ex?.standingHours
            GoalKind.MOVING -> null
        }
        val target = when (g.kind) {
            GoalKind.SLEEP -> g.target * 60
            GoalKind.DISTANCE -> g.target * 1000
            else -> g.target
        }
        GoalDays(
            goal = g,
            met = values?.map { (it ?: -1) >= target },
            hasData = values?.map { it != null } ?: List(trends.days.size) { false },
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
