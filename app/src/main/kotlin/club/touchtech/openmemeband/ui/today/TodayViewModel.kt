package club.touchtech.openmemeband.ui.today

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LastSeen
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.DailyGoal
import club.touchtech.openmemeband.features.FeatureState
import club.touchtech.openmemeband.features.GoalKind
import club.touchtech.openmemeband.features.UnitSystem
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.ReadinessCalc
import club.touchtech.openmemeband.health.ReadinessDay
import club.touchtech.openmemeband.lastSeen
import club.touchtech.openmemeband.protocol.activity.DailyTotals
import club.touchtech.openmemeband.protocol.features.GoalAlertSettings
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.protocol.features.UserProfile
import club.touchtech.openmemeband.starNudge
import club.touchtech.openmemeband.ui.health.DayCache
import club.touchtech.openmemeband.ui.health.SleepNight
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.time.temporal.WeekFields
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** What the Today screen and the metric details need beyond [club.touchtech.openmemeband.ui.health.DayData]. */
data class DayExtras(
    val date: LocalDate,
    val inputs: GoalInputs,
    /** Active kcal per hour of the day; null for an hour with no reading at all. */
    val hourlyKcal: List<Int?>,
    /** Workouts that started that day, oldest first. */
    val workouts: List<HealthStore.Workout>,
    /** The night that ended that morning (naps only when there was no night). */
    val night: SleepNight?,
    /** [night]'s score: the band's, or the app's estimate. */
    val nightScore: club.touchtech.openmemeband.health.NightScore? = null,
    /** The calendar week holding [date], first day per the phone's locale. */
    val week: List<WeekDay>,
    /** That morning's readiness, or how far the HRV baseline has got. */
    val readiness: ReadinessDay? = null,
)

/** One day of a detail screen's week chart; values are null for days still to come. */
data class WeekDay(val date: LocalDate, val steps: Int?, val activeKcal: Int?)

/**
 * The Today tab's own data: goal progress for the week strip and the selected day, the extras the
 * detail screens chart, the band's battery and goal-alert setting, and saving the daily goals.
 */
class TodayViewModel(application: Application) : AndroidViewModel(application) {
    private val hub = application.features
    private val store = hub.health.store
    private val connection = application.bandManager.connection
    private val zone: ZoneId get() = ZoneId.systemDefault()

    val settings: StateFlow<FeatureState> = hub.state
    val bandSettings = hub.bandSettings.values
    val unsupportedSettings = hub.bandSettings.unsupported

    val link: StateFlow<LinkState> = application.bandManager.link
    private val lastSeen = application.lastSeen.value
    private val starNudge = application.starNudge

    /** Whether to show the one-time GitHub star card. */
    val showStarNudge: StateFlow<Boolean> = starNudge.show
    fun starNudgeDone() = starNudge.done()

    /** Live battery while connected, else the last level seen (the app-wide store keeps it across restarts). */
    val battery: StateFlow<Int?> = combine(link, lastSeen) { l, seen -> batteryOf(l, seen) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), batteryOf(link.value, lastSeen.value))

    private fun batteryOf(link: LinkState, seen: LastSeen): Int? = (link as? LinkState.Connected)?.battery?.levelPercent ?: seen.battery

    private val shownDay = MutableStateFlow(LocalDate.now())

    /** Mirrors the day the health view model shows, so both screens agree. */
    fun setDay(day: LocalDate) {
        shownDay.value = day
    }

    /**
     * Seven days, oldest first, for the week strip: the last seven ending today, or, once the
     * selected day is older than that, the seven-day block holding it (blocks step back from today).
     */
    val strip: StateFlow<List<StripDay>?> = combine(store.changes, shownDay.map { stripEnd(it) }.distinctUntilChanged()) { _, end -> loadStrip(end) }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val extrasByDay = DayCache(store.changes, ::loadExtras)

    /** What's already known about [date]'s extras, to show before [extras] has loaded them afresh. */
    fun cachedExtras(date: LocalDate): DayExtras? = extrasByDay.cached(date)

    /** One day's extras for a pager page, reloaded when the store changes. */
    fun extras(date: LocalDate): Flow<DayExtras> = extrasByDay.flow(date)

    /** Reads the days next to [date] ahead of time, so stepping to one shows it without a wait. */
    fun warmAround(date: LocalDate) {
        val today = LocalDate.now()
        // Only the latest day's neighbours matter; stepping on quickly drops the read-ahead before it.
        warming?.cancel()
        warming = viewModelScope.launch {
            listOf(date.minusDays(1), date.plusDays(1), date.minusDays(2)).filter { !it.isAfter(today) }.forEach { extrasByDay.warm(it) }
        }
    }

    private var warming: Job? = null

    /** The target for [kind]: the daily goal if set, else the band profile's, else the default. */
    fun target(kind: GoalKind): Int {
        val s = settings.value
        s.dailyGoals.firstOrNull { it.kind == kind }?.let { return it.target }
        val p = s.profile
        return when (kind) {
            GoalKind.STEPS -> p?.goalSteps
            GoalKind.CALORIES -> p?.goalCalories
            GoalKind.STANDING -> p?.goalStandingHours
            else -> null
        } ?: DailyGoal.defaultTarget(kind)
    }

    val connected: Boolean get() = connection.isReady

    /** The band's "vibrate when a goal is reached" switch; null while unknown. */
    fun goalAlert(values: Map<SettingKind, ByteArray>): Boolean? = values[SettingKind.GOAL_ALERT]?.let { GoalAlertSettings.read(it).enabled }

    /** What [saveGoals] did, for the snackbar. */
    enum class SaveResult { SAVED, SENT, SEND_LATER }

    /**
     * Saves the goals. With [sendToBand] and a saved profile, the band-side goals (steps, kcal,
     * standing) are copied into the profile, which the feature hub sends on change.
     * [buzz] is written to the band's goal alert when it differs from what the band has.
     */
    fun saveGoals(
        goals: List<DailyGoal>,
        sendToBand: Boolean,
        buzz: Boolean?,
        distanceGoalUnit: UnitSystem = settings.value.distanceGoalUnit,
    ): SaveResult {
        val profile = settings.value.profile
        val changesProfile = sendToBand && profile != null && profile.withGoals(goals) != profile
        hub.update { s ->
            val p = s.profile
            s.copy(
                dailyGoals = goals,
                distanceGoalUnit = distanceGoalUnit,
                sendGoalsToBand = sendToBand,
                profile = if (sendToBand && p != null) p.withGoals(goals) else p,
            )
        }
        val raw = bandSettings.value[SettingKind.GOAL_ALERT]
        var wrote = false
        if (buzz != null && raw != null && GoalAlertSettings.read(raw).enabled != buzz) {
            wrote = hub.bandSettings.write(SettingKind.GOAL_ALERT, GoalAlertSettings(buzz).applyTo(raw))
        }
        return when {
            !changesProfile && !wrote -> SaveResult.SAVED
            connection.isReady -> SaveResult.SENT
            else -> SaveResult.SEND_LATER
        }
    }

    private fun UserProfile.withGoals(goals: List<DailyGoal>): UserProfile {
        fun t(kind: GoalKind) = goals.firstOrNull { it.kind == kind }?.target
        return copy(
            goalSteps = t(GoalKind.STEPS) ?: goalSteps,
            goalCalories = t(GoalKind.CALORIES) ?: goalCalories,
            goalStandingHours = t(GoalKind.STANDING) ?: goalStandingHours,
        )
    }

    // ------------------------------------------------------------------ Loading

    private fun start(d: LocalDate) = d.atStartOfDay(zone).toEpochSecond()

    private fun stripEnd(day: LocalDate): LocalDate {
        val today = LocalDate.now()
        val back = ChronoUnit.DAYS.between(day, today).coerceAtLeast(0)
        return today.minusDays(back / 7 * 7)
    }

    private fun loadStrip(end: LocalDate): List<StripDay> {
        val first = end.minusDays(6)
        val from = start(first)
        val to = start(end.plusDays(1))
        val workouts = store.workouts(200).filter { it.start in from until to }
        val sleeps = store.sleeps(from - 86_400, to)
        return (0L..6L).map { i ->
            val d = first.plusDays(i)
            val a = store.aggregate(start(d), start(d.plusDays(1)))
            StripDay(d, inputs(d, MinuteTotals(a.steps, a.activeKcal, a.activeKcalFloor, a.distance), workouts, sleeps))
        }
    }

    /** One day's totals over its per-minute data; null where nothing was recorded. */
    private class MinuteTotals(val steps: Int?, val activeKcal: Int?, val activeKcalFloor: Int?, val distance: Int?)

    private fun totalsOf(minutes: List<HealthStore.Minute>): MinuteTotals {
        fun sumOf(pick: (HealthStore.Minute) -> Int?) = minutes.mapNotNull(pick).takeIf { it.isNotEmpty() }?.sum()
        return MinuteTotals(sumOf { it.steps }, sumOf { it.activeKcal }, DailyTotals.kcalFloor(minutes.map { it.activeKcal }), sumOf { it.distance })
    }

    private fun inputs(date: LocalDate, minutes: MinuteTotals, workouts: List<HealthStore.Workout>, sleeps: List<HealthStore.Sleep>): GoalInputs {
        val s = start(date)
        val e = start(date.plusDays(1))
        val summary = store.summary(s - 3 * 3600, s + 3 * 3600)
        val nights = nightsEnding(date, sleeps)
        val activity = DailyTotals.resolve(minutes.steps, minutes.activeKcal, minutes.activeKcalFloor, summary?.toSummaryCounters())
        return GoalInputs(
            activeKcal = activity.activeKcal,
            sleepMin = nights.takeIf { it.isNotEmpty() }?.sumOf { asleep(it) },
            workouts = workouts.count { it.start in s until e },
            steps = activity.steps,
            standingHours = summary?.standingHours,
            distanceM = minutes.distance,
            activity = activity,
        )
    }

    /** Nights are filed under the day they end on; naps don't count towards the sleep goal. */
    private fun nightsEnding(date: LocalDate, sleeps: List<HealthStore.Sleep>) =
        sleeps.filter { !it.nap && Instant.ofEpochSecond(it.end).atZone(zone).toLocalDate() == date }

    private fun loadExtras(date: LocalDate): DayExtras {
        val s = start(date)
        val e = start(date.plusDays(1))
        val minutes = store.minutes(s, e)
        val allWorkouts = store.workouts(200)
        val sleeps = store.sleeps(s - 86_400, e)
        val hourly = MutableList<Int?>(24) { null }
        minutes.forEach { m ->
            m.activeKcal?.let {
                val h = ((m.time - s) / 3600).toInt().coerceIn(0, 23)
                hourly[h] = (hourly[h] ?: 0) + it
            }
        }
        val endingToday = sleeps.filter { Instant.ofEpochSecond(it.end).atZone(zone).toLocalDate() == date }
        val night = (endingToday.filter { !it.nap }.ifEmpty { endingToday }).maxByOrNull { it.end - it.start }
        val firstDay = WeekFields.of(Locale.getDefault()).firstDayOfWeek
        val weekStart = date.with(TemporalAdjusters.previousOrSame(firstDay))
        val today = LocalDate.now()
        val week = (0L..6L).map { i ->
            val d = weekStart.plusDays(i)
            if (d.isAfter(today)) {
                WeekDay(d, null, null)
            } else {
                val ds = start(d)
                val a = store.aggregate(ds, ds + 86_400)
                val summary = store.summary(ds - 3 * 3600, ds + 3 * 3600)
                val totals = DailyTotals.resolve(a.steps, a.activeKcal, a.activeKcalFloor, summary?.toSummaryCounters())
                // Null, not 0, for a day with nothing synced, so the chart can say "nothing recorded".
                WeekDay(d, totals.steps, totals.activeKcal)
            }
        }
        val nightData = night?.let { SleepNight(it, store.stages(it.start)) }
        return DayExtras(
            date = date,
            inputs = inputs(date, totalsOf(minutes), allWorkouts, sleeps),
            hourlyKcal = hourly,
            workouts = allWorkouts.filter { it.start in s until e }.sortedBy { it.start },
            night = nightData,
            nightScore = nightData?.let { club.touchtech.openmemeband.health.SleepScores.of(store, it.session, it.stages) },
            week = week,
            readiness = ReadinessCalc.days(store, listOf(date), zone).firstOrNull(),
        )
    }

    companion object {
        fun asleep(s: HealthStore.Sleep): Int =
            listOfNotNull(s.deepMin, s.lightMin, s.remMin).takeIf { it.isNotEmpty() }?.sum() ?: ((s.end - s.start) / 60).toInt()
    }
}
