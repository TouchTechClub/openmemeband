package club.touchtech.openmemeband.ui.trends

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.DailyGoal
import club.touchtech.openmemeband.features.GoalKind
import club.touchtech.openmemeband.features.UnitSystem
import club.touchtech.openmemeband.features.Units
import club.touchtech.openmemeband.health.FitnessStateCalc
import club.touchtech.openmemeband.health.FitnessStateSnapshot
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.NightScore
import club.touchtech.openmemeband.health.ReadinessCalc
import club.touchtech.openmemeband.health.ReadinessDay
import club.touchtech.openmemeband.health.SleepScores
import club.touchtech.openmemeband.protocol.activity.DailyTotals
import club.touchtech.openmemeband.protocol.activity.FitnessFatigue
import club.touchtech.openmemeband.protocol.activity.NightlyHrv
import club.touchtech.openmemeband.protocol.activity.SleepInsights
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.activity.Training
import java.time.Instant
import java.time.LocalDate
import java.time.Period
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

enum class TrendRange(val days: Int) { WEEK(7), MONTH(30) }

/** One day in the trends view. Sleep is the night that ended that morning. */
data class TrendDay(
    val date: LocalDate,
    val steps: Int?,
    val activeKcal: Int?,
    val distanceM: Int?,
    val restingHr: Int?,
    val avgStress: Int?,
    val avgSpo2: Int?,
    val sleepMin: Int?,
    val deepMin: Int?,
    val remMin: Int?,
)

data class Trends(val range: TrendRange, val end: LocalDate, val days: List<TrendDay>) {
    val start: LocalDate get() = days.firstOrNull()?.date ?: end

    fun average(pick: (TrendDay) -> Int?): Int? = days.mapNotNull(pick).takeIf { it.isNotEmpty() }?.average()?.let { Math.round(it).toInt() }

    fun total(pick: (TrendDay) -> Int?): Int? = days.mapNotNull(pick).takeIf { it.isNotEmpty() }?.sum()
}

/**
 * Everything one Trends page shows: the days of its window ([trends]) and, index for index,
 * workouts, standing hours and the night's sleep score; plus the period before (for "vs last week").
 */
data class TrendPage(
    val trends: Trends,
    val workouts: List<Int>,
    val standingHours: List<Int?>,
    /** Score of the main night that ended on each day. */
    val sleepScores: List<NightScore?>,
    /** Average resting heart rate over the period just before this one. */
    val previousRestingHr: Int?,
    val training: TrainingPage = TrainingPage(),
    /** Sleep insights (scored-night averages and bedtime regularity) over the window. */
    val sleepInsights: SleepInsights.Summary = SleepInsights.Summary(),
)

/**
 * The Training section of a Trends page. Each card's "latest" figures come from the newest day in
 * the window that has them; null means that card is hidden.
 */
data class TrainingPage(
    /** Per day, index for index with the window: the day's load and the 7-day Vitality score. */
    val loadDays: List<Int?> = emptyList(),
    val vitalityDays: List<Int?> = emptyList(),
    val load: LoadSnapshot? = null,
    val vitality: VitalitySnapshot? = null,
    val recovery: RecoverySnapshot? = null,
    val vo2: Vo2Snapshot? = null,
    val hrv: HrvSnapshot? = null,
    val fitnessState: FitnessStateSnapshot? = null,
    val fitness: FitnessSnapshot? = null,
    val readiness: ReadinessSnapshot? = null,
) {
    val isEmpty: Boolean get() =
        load == null && vitality == null && recovery == null && vo2 == null && hrv == null && fitnessState == null && fitness == null && readiness == null
}

/**
 * Readiness for the newest scored morning in the window ([latest]). [days] is index for index with
 * the window; [weekAvg] averages the scores of the 7 days up to [latest] (needs [READINESS_WEEK_MIN] of them).
 */
data class ReadinessSnapshot(val latest: ReadinessDay, val weekAvg: Int?, val days: List<Int?>)

/**
 * Fitness, fatigue and form at the end of [date] (the window's last day, or today), worked out
 * from all the load history. [historyDays] counts days since the first one with data; [zone] is
 * only given once there are [FitnessFatigue.SETTLED_DAYS] of them. [fitnessDays] and
 * [fatigueDays] are index for index with the window, null before the history starts.
 */
data class FitnessSnapshot(
    val date: LocalDate,
    val fitness: Int,
    val fatigue: Int,
    val form: Int,
    val zone: FitnessFatigue.Zone?,
    val historyDays: Int,
    val fitnessDays: List<Float?>,
    val fatigueDays: List<Float?>,
)

data class LoadSnapshot(val date: LocalDate, val week: Int?, val day: Int?, val level: Int?)

data class VitalitySnapshot(val date: LocalDate, val total: Int?, val today: Int?, val low: Int?, val medium: Int?, val high: Int?)

/** [asOf] is when the band's copy arrived (Unix s), or null when unknown. */
data class RecoverySnapshot(val hours: Int, val asOf: Long?)

/**
 * Overnight HRV (RMSSD, ms) for the newest night in the window, which ended on [date]. [weekAvg]
 * averages the nights of the 7 days up to it (needs [HRV_WEEK_MIN] of them); [baseline] is the
 * usual range from the 30 days before it (needs 14 nights), with [position] of this night in it.
 * [days] is index for index with the window: each day's night, rounded.
 */
data class HrvSnapshot(
    val date: LocalDate,
    val last: Int,
    val weekAvg: Int?,
    val baseline: NightlyHrv.Baseline?,
    val position: NightlyHrv.Position?,
    val baselineNights: Int,
    val days: List<Int?>,
)

private const val HRV_WEEK_MIN = 3
private const val READINESS_WEEK_MIN = 3
private const val HRV_BASELINE_DAYS = 30L

/** [rating] needs a profile with a birthday and sex. */
data class Vo2Snapshot(val value: Int, val time: Long, val rating: Training.Vo2Rating?)

/**
 * Loads Trends pages. Each swipeable page asks for its own window, so the pages either side of
 * the one on screen are ready while you drag. Windows end on [TrendPage.trends] `end` and run back
 * one whole range (7 or 30 days).
 */
class TrendsViewModel(application: Application) : AndroidViewModel(application) {
    private val hub = application.features
    private val store = hub.health.store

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
        val from = startOf(first)
        val to = startOf(end.plusDays(1))
        val days = (0 until range.days).map { first.plusDays(it.toLong()) }

        // The band dates its summary at local midnight in its own zone; allow some slack (as the Today page does).
        fun summary(d: LocalDate) = startOf(d).let { s -> store.summary(s - 3 * 3600, s + 3 * 3600) }
        // Nights are grouped by wake-up day; naps (including sleeps under 3 h) don't count as nights.
        // Two extra days feed the first night's predecessor (sleep score regularity).
        val sleeps = store.sleeps(from - 2 * 86_400L, to)
        val grouped = SleepViewModel.groupSleeps(sleeps, zone).associateBy { it.date }
        val nightByDay = days.associateWith { date ->
            grouped[date]?.main?.takeIf { !SleepScores.isNap(it) }
        }
        val stagesByStart = HashMap<Long, List<HealthStore.Stage>>()
        fun stagesOf(s: HealthStore.Sleep) = stagesByStart.getOrPut(s.start) { store.stages(s.start) }
        val scoresByDay = days.associateWith { date ->
            nightByDay[date]?.let { SleepScores.of(it, stagesOf(it), sleeps) }
        }
        val perDayWorkouts = store.workoutStarts(from, to, limit = 5_000)
            .groupingBy { Instant.ofEpochSecond(it).atZone(zone).toLocalDate() }
            .eachCount()
        val summaries = days.associateWith(::summary)
        val insightNights = ArrayList<SleepInsights.Night>()
        val trendDays = days.map { date ->
            // Up to the next midnight: a day the clocks change isn't 24 hours long.
            val a = store.aggregate(startOf(date), startOf(date.plusDays(1)))
            val sm = summaries[date]
            val night = nightByDay[date]
            val stretches = SleepViewModel.nightStretches(grouped[date])
            val sleepMin = SleepViewModel.nightMin(stretches)
            val deepMin = SleepViewModel.nightStageMin(stretches, ::stagesOf, SleepStage.DEEP)
            val remMin = SleepViewModel.nightStageMin(stretches, ::stagesOf, SleepStage.REM)
            if (night != null && sleepMin != null) {
                insightNights += SleepInsights.Night(
                    wakeDate = date,
                    bedtime = night.start,
                    wakeTime = night.end,
                    asleepMin = sleepMin,
                    deepMin = deepMin,
                    remMin = remMin,
                    score = scoresByDay[date]?.value,
                    avgHr = night.avgHr,
                    avgSpo2 = night.avgSpo2,
                )
            }
            val activity = DailyTotals.resolve(a.steps, a.activeKcal, a.activeKcalFloor, sm?.toSummaryCounters())
            TrendDay(
                date = date,
                steps = activity.steps,
                activeKcal = activity.activeKcal,
                distanceM = a.distance,
                restingHr = sm?.restingHr,
                avgStress = sm?.avgStress ?: a.avgStress,
                avgSpo2 = sm?.avgSpo2 ?: a.avgSpo2,
                sleepMin = sleepMin,
                deepMin = deepMin,
                remMin = remMin,
            )
        }
        val scores = days.map { scoresByDay[it] }
        val sleepInsights = SleepInsights.summarize(insightNights, zone)
        val previous = (1..range.days).mapNotNull { summary(first.minusDays(it.toLong()))?.restingHr }
        val loads = ReadinessCalc.dailyLoads(store, zone)
        val readiness = ReadinessCalc.days(store, days, zone, loads, sleepScores = scoresByDay)
        val training = training(days, summaries, to, zone)
            .copy(
                hrv = hrv(days, to, zone),
                fitnessState = FitnessStateCalc.evaluate(days, loads),
                fitness = fitness(days, loads),
                readiness = readinessSnapshot(readiness),
            )
        return TrendPage(
            trends = Trends(range, end, trendDays),
            workouts = days.map { perDayWorkouts[it] ?: 0 },
            standingHours = days.map { summaries[it]?.standingHours },
            sleepScores = scores,
            previousRestingHr = previous.takeIf { it.isNotEmpty() }?.average()?.let { Math.round(it).toInt() },
            training = training,
            sleepInsights = sleepInsights,
        )
    }

    private fun training(days: List<LocalDate>, summaries: Map<LocalDate, HealthStore.Summary?>, to: Long, zone: ZoneId): TrainingPage {
        val newestFirst = days.reversed().mapNotNull { d -> summaries[d]?.let { d to it } }
        val load = newestFirst.firstOrNull { (_, s) -> s.loadWeek != null || s.loadDay != null || s.loadLevel != null }
            ?.let { (d, s) -> LoadSnapshot(d, s.loadWeek, s.loadDay, s.loadLevel) }
        val vitality = newestFirst.firstOrNull { (_, s) -> s.vitalityTotal != null || s.vitalityToday != null }
            ?.let { (d, s) -> VitalitySnapshot(d, s.vitalityTotal, s.vitalityToday, s.vitalityLow, s.vitalityMedium, s.vitalityHigh) }
        val recovery = newestFirst.firstOrNull { it.second.recoveryHours != null }?.second?.let { RecoverySnapshot(it.recoveryHours!!, it.updatedAt) }
        val vo2 = store.latestVo2(before = to)?.let { v ->
            val profile = hub.state.value.profile
            val age = profile?.let { Period.between(it.birthday, Instant.ofEpochSecond(v.time).atZone(zone).toLocalDate()).years }
            Vo2Snapshot(v.value, v.time, if (profile != null && age != null) Training.vo2Rating(v.value, age, profile.sex) else null)
        }
        return TrainingPage(
            loadDays = days.map { summaries[it]?.loadDay },
            vitalityDays = days.map { summaries[it]?.vitalityTotal },
            load = load,
            vitality = vitality,
            recovery = recovery,
            vo2 = vo2,
        )
    }

    private fun readinessSnapshot(days: List<ReadinessDay>): ReadinessSnapshot? {
        val latest = days.lastOrNull { it.score != null } ?: return null
        val week = days.filter { it.date in latest.date.minusDays(6)..latest.date }.mapNotNull { it.score?.value }
        return ReadinessSnapshot(
            latest = latest,
            weekAvg = week.takeIf { it.size >= READINESS_WEEK_MIN }?.average()?.let { Math.round(it).toInt() },
            days = days.map { it.score?.value },
        )
    }

    private fun fitness(days: List<LocalDate>, loads: Map<LocalDate, Int>): FitnessSnapshot? {
        // Days without a load are rest days (0), from the first day with a load. Earlier days
        // (steps-only history, say) don't count: they'd pass as rest and drag fitness down.
        val start = loads.filterValues { it > 0 }.keys.minOrNull() ?: return null
        val last = minOf(days.last(), LocalDate.now())
        if (last < start || days.first() > last) return null
        val count = ChronoUnit.DAYS.between(start, last).toInt() + 1
        val series = FitnessFatigue.series(List(count) { loads[start.plusDays(it.toLong())] ?: 0 })
        fun at(d: LocalDate) = ChronoUnit.DAYS.between(start, d).toInt().takeIf { it in series.indices }?.let(series::get)
        val end = series.last()
        return FitnessSnapshot(
            date = last,
            fitness = Math.round(end.fitness).toInt(),
            fatigue = Math.round(end.fatigue).toInt(),
            form = Math.round(end.form).toInt(),
            zone = if (count >= FitnessFatigue.SETTLED_DAYS) FitnessFatigue.zone(end.fitness, end.form) else null,
            historyDays = count,
            fitnessDays = days.map { at(it)?.fitness?.toFloat() },
            fatigueDays = days.map { at(it)?.fatigue?.toFloat() },
        )
    }

    private fun hrv(days: List<LocalDate>, to: Long, zone: ZoneId): HrvSnapshot? {
        val first = days.first()
        val since = first.minusDays(HRV_BASELINE_DAYS + 1).atStartOfDay(zone).toEpochSecond()
        // One value per morning: the last night that ended that day.
        val byDay = store.hrv(since, to).associate { Instant.ofEpochSecond(it.end).atZone(zone).toLocalDate() to it.rmssd }
        val date = days.lastOrNull { it in byDay } ?: return null
        val last = byDay.getValue(date)
        val week = byDay.filterKeys { it in date.minusDays(6)..date }.values
        val before = byDay.filterKeys { it >= date.minusDays(HRV_BASELINE_DAYS) && it < date }.values.toList()
        val baseline = NightlyHrv.baseline(before)
        return HrvSnapshot(
            date = date,
            last = Math.round(last).toInt(),
            weekAvg = week.takeIf { it.size >= HRV_WEEK_MIN }?.average()?.let { Math.round(it).toInt() },
            baseline = baseline,
            position = baseline?.let { NightlyHrv.position(last, it) },
            baselineNights = before.size,
            days = days.map { d -> byDay[d]?.let { Math.round(it).toInt() } },
        )
    }
}

/** One goal across the period: [met] per day. */
data class GoalDays(val goal: DailyGoal, val met: List<Boolean>, val hasData: List<Boolean>) {
    val count: Int get() = met.count { it }
}

/** Met / not met per day for each goal, from what the store has. */
fun goalDays(goals: List<DailyGoal>, page: TrendPage, distanceGoalUnit: UnitSystem = UnitSystem.METRIC): List<GoalDays> {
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
            GoalKind.DISTANCE -> Units.distanceGoalMetres(g.target, distanceGoalUnit)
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
    val counted = if (goal.kind == GoalKind.WORKOUT) met.size else hasData.count { it }
    if (counted == 0) return GoalVerdict.UNKNOWN
    val ratio = count / counted.toFloat()
    return when {
        ratio >= 0.7f -> GoalVerdict.ON_TRACK
        ratio <= 0.3f -> GoalVerdict.SHORT
        else -> GoalVerdict.MIXED
    }
}
