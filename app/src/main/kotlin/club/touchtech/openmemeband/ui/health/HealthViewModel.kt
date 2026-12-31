package club.touchtech.openmemeband.ui.health

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.CsvExport
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.RouteExport
import club.touchtech.openmemeband.health.SleepScores
import club.touchtech.openmemeband.protocol.activity.DailyTotals
import club.touchtech.openmemeband.protocol.activity.ManualKind
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One day of synced data, already reduced for the dashboard. */
data class DayData(
    val date: LocalDate,
    val hasData: Boolean,
    val steps: Int?,
    val distanceM: Int?,
    val activeKcal: Int?,
    /** Resolved steps & active-calorie context used when overlaying live counters. */
    val activity: DailyTotals.DailyActivity = DailyTotals.DailyActivity(steps, activeKcal),
    val totalKcal: Int?,
    val standingHours: Int?,
    val restingHr: Int?,
    val avgHr: Int?,
    val minHr: Int?,
    val maxHr: Int?,
    val avgStress: Int?,
    val avgSpo2: Int?,
    val vitality: Int?,
    val vitalityToday: Int?,
    /** Steps per hour of the day; null for an hour with no reading at all (not worn, not synced). */
    val hourlySteps: List<Int?>,
    /** Active kcal per hour of the day; null for an hour with no reading at all. */
    val hourlyKcal: List<Int?>,
    /** (seconds since local midnight, value) */
    val heartRate: List<Pair<Int, Int>>,
    val stress: List<Pair<Int, Int>>,
    val spo2: List<Pair<Int, Int>>,
    val manual: List<HealthStore.Manual>,
)

/** [hrv] is the night's overnight RMSSD in ms, when one could be worked out (never for naps). */
data class SleepNight(val session: HealthStore.Sleep, val stages: List<HealthStore.Stage>, val hrv: Double? = null)

class HealthViewModel(application: Application) : AndroidViewModel(application) {
    private val hub = application.features.health
    val store = hub.store
    val sync = hub.syncer.status
    val live = hub.live
    val healthConnect = hub.healthConnect.status
    val gps = hub.gps.state

    private val zone: ZoneId get() = ZoneId.systemDefault()
    private val _day = MutableStateFlow(LocalDate.now())
    val day: StateFlow<LocalDate> = _day.asStateFlow()

    private val _toast = MutableStateFlow<String?>(null)
    val toast: StateFlow<String?> = _toast.asStateFlow()

    private val days = DayCache(store.changes, ::load)

    /** What's already known about [date], to show before [dayData] has loaded it afresh. */
    fun cachedDay(date: LocalDate): DayData? = days.cached(date)

    /** One day's data for a pager page, reloaded when the store changes. */
    fun dayData(date: LocalDate): Flow<DayData> = days.flow(date)

    /** Reads the days next to [date] ahead of time, so stepping to one shows it without a wait. */
    fun warmAround(date: LocalDate) {
        val today = LocalDate.now()
        // Only the latest day's neighbours matter; stepping on quickly drops the read-ahead before it.
        warming?.cancel()
        warming = viewModelScope.launch {
            listOf(date.minusDays(1), date.plusDays(1), date.minusDays(2)).filter { !it.isAfter(today) }.forEach { days.warm(it) }
        }
    }

    private var warming: Job? = null

    val nights: StateFlow<List<SleepNight>?> = store.changes.map {
        val now = System.currentTimeMillis() / 1000
        store.sleeps(now - 30 * 86_400L, now + 86_400).map {
            SleepNight(it, store.stages(it.start), if (SleepScores.isNap(it)) null else store.hrvFor(it.start, it.end))
        }
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val workouts: StateFlow<List<HealthStore.Workout>?> = store.changes.map { store.workouts() }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun shiftDay(days: Long) {
        val next = _day.value.plusDays(days)
        if (!next.isAfter(LocalDate.now())) _day.value = next
    }

    fun syncIfStale() {
        hub.syncIfStale()
    }

    fun watchLive(on: Boolean) = hub.watchLive(on)

    fun toastShown() {
        _toast.value = null
    }

    private val _healthConnectEnabledFlow = MutableStateFlow(hub.healthConnect.enabled)
    val healthConnectEnabledFlow: StateFlow<Boolean> = _healthConnectEnabledFlow.asStateFlow()

    fun setHealthConnect(on: Boolean) {
        hub.healthConnect.enabled = on
        _healthConnectEnabledFlow.value = on
        if (on) exportNow()
    }

    fun healthConnectAvailability() = hub.healthConnect.availability()

    suspend fun healthConnectGranted() = hub.healthConnect.granted()

    fun exportAllHistory() {
        viewModelScope.launch { _toast.value = hub.healthConnect.exportAll() }
    }

    fun exportNow(full: Boolean = false) {
        viewModelScope.launch { _toast.value = hub.healthConnect.export(full) }
    }

    fun shareRoute(workout: Long, format: RouteExport.Format) {
        viewModelScope.launch {
            runCatching { RouteExport.share(getApplication(), store, workout, format) }.onFailure {
                LogBook.w("Route export failed", it)
                _toast.value = getApplication<Application>().getString(R.string.settings_toast_export_failed)
            }
        }
    }

    val importState = hub.importer.state

    /** Imports a Mi Fitness export; then sends recent data to Health Connect if that is on. */
    fun importMiFitness(uris: List<android.net.Uri>, password: CharArray) {
        hub.importer.start(uris, password) { if (hub.healthConnect.enabled) hub.healthConnect.export() }
    }

    fun shareCsv() {
        viewModelScope.launch {
            runCatching { CsvExport.share(getApplication(), store) }.onFailure {
                LogBook.w("CSV export failed", it)
                _toast.value = getApplication<Application>().getString(R.string.settings_toast_export_failed)
            }
        }
    }

    fun shareRawFiles() {
        viewModelScope.launch { runCatching { RouteExport.shareRawFiles(getApplication(), store) }.onFailure { LogBook.w("Raw export failed", it) } }
    }

    fun reparse() {
        hub.syncer.reparseAll()
        _toast.value = getApplication<Application>().getString(R.string.settings_toast_reparsing)
    }

    suspend fun summaryCounts(): Map<String, Int> = withContext(Dispatchers.IO) { store.summaryCounts() }

    suspend fun syncedDataCounts(): Map<String, Int> = withContext(Dispatchers.IO) { store.syncedDataCounts() }

    private val _phoneGpsEnabledFlow = MutableStateFlow(hub.gps.enabled)
    val phoneGpsEnabledFlow: StateFlow<Boolean> = _phoneGpsEnabledFlow.asStateFlow()

    fun setPhoneGps(on: Boolean) {
        hub.gps.setEnabled(on)
        _phoneGpsEnabledFlow.value = on
    }

    private fun load(date: LocalDate): DayData {
        val start = date.atStartOfDay(zone).toEpochSecond()
        val end = date.plusDays(1).atStartOfDay(zone).toEpochSecond()
        val minutes = store.minutes(start, end)
        // The band dates its summary at local midnight in its own zone; allow some slack.
        val summary = store.summary(start - 3 * 3600, start + 3 * 3600)
        val manual = store.manual(start, end)
        fun rel(t: Long) = (t - start).toInt()
        val hourlySteps = MutableList<Int?>(24) { null }
        val hourlyKcal = MutableList<Int?>(24) { null }
        minutes.forEach { m ->
            val h = (rel(m.time) / 3600).coerceIn(0, 23)
            m.steps?.let { hourlySteps[h] = (hourlySteps[h] ?: 0) + it }
            m.activeKcal?.let { hourlyKcal[h] = (hourlyKcal[h] ?: 0) + it }
        }
        val minuteSteps = minutes.mapNotNull { it.steps }.takeIf { it.isNotEmpty() }?.sum()
        val hrs = minutes.mapNotNull { m -> m.hr?.let { rel(m.time) to it } } +
            manual.filter { it.kind == ManualKind.HEART_RATE }.map { rel(it.time) to it.value }
        val stress = minutes.mapNotNull { m -> m.stress?.let { rel(m.time) to it } } +
            manual.filter { it.kind == ManualKind.STRESS }.map { rel(it.time) to it.value }
        val spo2 = minutes.mapNotNull { m -> m.spo2?.let { rel(m.time) to it } } +
            manual.filter { it.kind == ManualKind.SPO2 }.map { rel(it.time) to it.value }
        fun avg(list: List<Pair<Int, Int>>) = list.takeIf { it.isNotEmpty() }?.map { it.second }?.average()?.roundToInt()
        val minuteKcal = minutes.mapNotNull { it.activeKcal }.takeIf { it.isNotEmpty() }?.sum()
        val minuteKcalFloor = DailyTotals.kcalFloor(minutes.map { it.activeKcal })
        val activity = DailyTotals.resolve(minuteSteps, minuteKcal, minuteKcalFloor, summary?.toSummaryCounters())
        return DayData(
            date = date,
            hasData = minutes.isNotEmpty() || summary != null || manual.isNotEmpty(),
            steps = activity.steps,
            distanceM = minutes.mapNotNull { it.distance }.takeIf { it.isNotEmpty() }?.sum(),
            activeKcal = activity.activeKcal,
            activity = activity,
            totalKcal = summary?.totalKcal,
            standingHours = summary?.standingHours,
            restingHr = summary?.restingHr,
            avgHr = summary?.avgHr ?: avg(hrs),
            minHr = summary?.minHr ?: hrs.minOfOrNull { it.second },
            maxHr = summary?.maxHr ?: hrs.maxOfOrNull { it.second },
            avgStress = summary?.avgStress ?: avg(stress),
            avgSpo2 = summary?.avgSpo2 ?: avg(spo2),
            vitality = summary?.vitalityTotal,
            vitalityToday = summary?.vitalityToday,
            hourlySteps = hourlySteps,
            hourlyKcal = hourlyKcal,
            heartRate = hrs.sortedBy { it.first },
            stress = stress.sortedBy { it.first },
            spo2 = spo2.sortedBy { it.first },
            manual = manual,
        )
    }
}
