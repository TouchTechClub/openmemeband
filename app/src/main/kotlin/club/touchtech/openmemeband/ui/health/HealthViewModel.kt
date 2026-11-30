package club.touchtech.openmemeband.ui.health

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.CsvExport
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.RouteExport
import club.touchtech.openmemeband.protocol.activity.ManualKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** One day of synced data, already reduced for the dashboard. */
data class DayData(
    val date: LocalDate,
    val hasData: Boolean,
    val steps: Int?,
    val distanceM: Int?,
    val activeKcal: Int?,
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
    /** Steps per hour of the day. */
    val hourlySteps: List<Int>,
    /** (seconds since local midnight, value) */
    val heartRate: List<Pair<Int, Int>>,
    val stress: List<Pair<Int, Int>>,
    val bodyEnergy: List<Pair<Int, Int>>,
    val spo2: List<Pair<Int, Int>>,
    val manual: List<HealthStore.Manual>,
    /** Steps for the 7 days ending on [date], oldest first. */
    val week: List<Int?>,
)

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

    val dayData: StateFlow<DayData?> = combine(store.changes, _day) { _, d -> load(d) }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val nights: StateFlow<List<SleepNight>?> = store.changes.map {
        val now = System.currentTimeMillis() / 1000
        store.sleeps(now - 30 * 86_400L, now + 86_400).map {
            SleepNight(it, store.stages(it.start), if (it.nap) null else store.hrvFor(it.start, it.end))
        }
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _trendRange = MutableStateFlow(TrendRange.WEEK)
    private val _trendEnd = MutableStateFlow(LocalDate.now())

    val trends: StateFlow<Trends?> = combine(store.changes, _trendRange, _trendEnd) { _, r, end -> loadTrends(r, end) }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun setTrendRange(range: TrendRange) {
        _trendRange.value = range
        _trendEnd.value = LocalDate.now()
    }

    /** Moves the trends window by one whole range; never past today. */
    fun shiftTrends(direction: Int) {
        val next = _trendEnd.value.plusDays(direction.toLong() * _trendRange.value.days)
        _trendEnd.value = if (next.isAfter(LocalDate.now())) LocalDate.now() else next
    }

    val workouts: StateFlow<List<HealthStore.Workout>?> = store.changes.map { store.workouts() }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun shiftDay(days: Long) {
        val next = _day.value.plusDays(days)
        if (!next.isAfter(LocalDate.now())) _day.value = next
    }

    fun syncNow() {
        if (!hub.syncer.sync(background = false)) _toast.value = if (hub.syncer.status.value.running) "Already syncing" else "Band not connected"
    }

    fun syncIfStale() {
        hub.syncIfStale()
    }

    fun watchLive(on: Boolean) = hub.watchLive(on)

    fun toastShown() {
        _toast.value = null
    }

    fun setHealthConnect(on: Boolean) {
        hub.healthConnect.enabled = on
        if (on) exportNow()
    }

    val healthConnectEnabled: Boolean get() = hub.healthConnect.enabled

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
                _toast.value = "Export failed"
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
                _toast.value = "Export failed"
            }
        }
    }

    fun shareRawFiles() {
        viewModelScope.launch { runCatching { RouteExport.shareRawFiles(getApplication(), store) }.onFailure { LogBook.w("Raw export failed", it) } }
    }

    fun reparse() {
        hub.syncer.reparseAll()
        _toast.value = "Re-reading stored files"
    }

    suspend fun counts(): Map<String, Int> = withContext(Dispatchers.IO) { store.counts() }

    suspend fun workoutDetail(start: Long): Pair<List<HealthStore.Sample>, List<HealthStore.Point>> = withContext(Dispatchers.IO) {
        store.samples(start) to store.route(start)
    }

    fun setPhoneGps(on: Boolean) = hub.gps.setEnabled(on)

    val phoneGpsEnabled: Boolean get() = hub.gps.enabled

    private fun loadTrends(range: TrendRange, end: LocalDate): Trends {
        val first = end.minusDays(range.days - 1L)
        val from = first.atStartOfDay(zone).toEpochSecond()
        val to = end.plusDays(1).atStartOfDay(zone).toEpochSecond()
        // Nights are filed under the day they end on; naps don't count.
        val nights = store.sleeps(from - 86_400, to).filter { !it.nap }.groupBy { Instant.ofEpochSecond(it.end).atZone(zone).toLocalDate() }
        val days = (0 until range.days).map { i ->
            val date = first.plusDays(i.toLong())
            val start = date.atStartOfDay(zone).toEpochSecond()
            val a = store.aggregate(start, start + 86_400)
            val summary = store.summary(start - 3 * 3600, start + 3 * 3600)
            val sleep = nights[date].orEmpty()
            fun asleep(s: HealthStore.Sleep) = listOfNotNull(s.deepMin, s.lightMin, s.remMin).takeIf { it.isNotEmpty() }?.sum() ?: ((s.end - s.start) / 60).toInt()
            TrendDay(
                date = date,
                steps = listOfNotNull(a.steps, summary?.steps).maxOrNull(),
                activeKcal = listOfNotNull(a.activeKcal, summary?.activeKcal).maxOrNull(),
                distanceM = a.distance,
                restingHr = summary?.restingHr,
                avgStress = summary?.avgStress ?: a.avgStress,
                avgSpo2 = summary?.avgSpo2 ?: a.avgSpo2,
                sleepMin = sleep.takeIf { it.isNotEmpty() }?.sumOf { asleep(it) },
                deepMin = sleep.mapNotNull { it.deepMin }.takeIf { it.isNotEmpty() }?.sum(),
                remMin = sleep.mapNotNull { it.remMin }.takeIf { it.isNotEmpty() }?.sum(),
            )
        }
        return Trends(range, end, days)
    }

    private fun load(date: LocalDate): DayData {
        val start = date.atStartOfDay(zone).toEpochSecond()
        val end = date.plusDays(1).atStartOfDay(zone).toEpochSecond()
        val minutes = store.minutes(start, end)
        // The band dates its summary at local midnight in its own zone; allow some slack.
        val summary = store.summary(start - 3 * 3600, start + 3 * 3600)
        val manual = store.manual(start, end)
        fun rel(t: Long) = (t - start).toInt()
        val hourly = MutableList(24) { 0 }
        minutes.forEach { m -> m.steps?.let { hourly[(rel(m.time) / 3600).coerceIn(0, 23)] += it } }
        val minuteSteps = minutes.mapNotNull { it.steps }.takeIf { it.isNotEmpty() }?.sum()
        val hrs = minutes.mapNotNull { m -> m.hr?.let { rel(m.time) to it } } +
            manual.filter { it.kind == ManualKind.HEART_RATE }.map { rel(it.time) to it.value }
        val stress = minutes.mapNotNull { m -> m.stress?.let { rel(m.time) to it } } +
            manual.filter { it.kind == ManualKind.STRESS }.map { rel(it.time) to it.value }
        val spo2 = minutes.mapNotNull { m -> m.spo2?.let { rel(m.time) to it } } +
            manual.filter { it.kind == ManualKind.SPO2 }.map { rel(it.time) to it.value }
        val dayStarts = (6 downTo 0).map { date.minusDays(it.toLong()).atStartOfDay(zone).toEpochSecond() }
        fun avg(list: List<Pair<Int, Int>>) = list.takeIf { it.isNotEmpty() }?.map { it.second }?.average()?.toInt()
        return DayData(
            date = date,
            hasData = minutes.isNotEmpty() || summary != null || manual.isNotEmpty(),
            steps = listOfNotNull(minuteSteps, summary?.steps).maxOrNull(),
            distanceM = minutes.mapNotNull { it.distance }.takeIf { it.isNotEmpty() }?.sum(),
            activeKcal = listOfNotNull(minutes.mapNotNull { it.activeKcal }.takeIf { it.isNotEmpty() }?.sum(), summary?.activeKcal).maxOrNull(),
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
            hourlySteps = hourly,
            heartRate = hrs.sortedBy { it.first },
            stress = stress.sortedBy { it.first },
            bodyEnergy = minutes.mapNotNull { m -> m.energy?.let { rel(m.time) to it } },
            spo2 = spo2.sortedBy { it.first },
            manual = manual,
            week = store.dailySteps(dayStarts),
        )
    }
}
