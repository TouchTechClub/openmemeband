package club.touchtech.openmemeband.ui.trends

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.NightScore
import club.touchtech.openmemeband.health.SleepScores
import club.touchtech.openmemeband.protocol.activity.SleepDays
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.ui.health.SleepNight
import club.touchtech.openmemeband.ui.today.Period
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext

/** One day on the Sleep screen with full stage/HRV/score details loaded for display. */
data class LoadedSleepDay(
    val date: LocalDate,
    val main: SleepNight,
    val score: NightScore?,
    val extras: List<SleepNight>,
)

/** One day inside a Sleep Week or Month period view. */
data class SleepPeriodDay(
    val date: LocalDate,
    val future: Boolean,
    val main: HealthStore.Sleep?,
    val extras: List<HealthStore.Sleep>,
    val asleepMin: Int?,
    val deepMin: Int?,
    val lightMin: Int?,
    val remMin: Int?,
    val awakeMin: Int?,
    val score: NightScore?,
    val avgHr: Int?,
    val avgSpo2: Int?,
    val hrv: Int?,
)

/** A week or month of sleep data for [SleepScreen]. */
data class SleepPeriodData(
    val period: Period,
    val start: LocalDate,
    val days: List<SleepPeriodDay>,
) {
    val end: LocalDate get() = period.endOf(start)
    val past: List<SleepPeriodDay> get() = days.filter { !it.future }

    fun average(pick: (SleepPeriodDay) -> Int?): Int? =
        past.mapNotNull(pick).takeIf { it.isNotEmpty() }?.average()?.let { Math.round(it).toInt() }
}

/**
 * Loads grouped sleep days (main sleep + same-day naps/extra stretches) and calendar Week / Month
 * views straight from [HealthStore].
 */
class SleepViewModel(application: Application) : AndroidViewModel(application) {
    private val store = application.features.health.store
    private val zone: ZoneId get() = ZoneId.systemDefault()

    private data class PeriodKey(val period: Period, val start: LocalDate)

    private val periodCache = object : LinkedHashMap<PeriodKey, Pair<Long, SleepPeriodData>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<PeriodKey, Pair<Long, SleepPeriodData>>?) = size > CACHE
    }

    /** All sleep days in the store, grouped one per wake-up day, oldest first. */
    val days: StateFlow<List<SleepDays.Day<HealthStore.Sleep>>?> = store.changes.map {
        val now = System.currentTimeMillis() / 1000
        val all = store.sleeps(0L, now + 86_400L)
        groupSleeps(all, zone)
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Loaded days by the day as it was grouped, so a day already seen (or read ahead) shows at once. */
    private val dayCache = object : LinkedHashMap<SleepDays.Day<HealthStore.Sleep>, LoadedSleepDay>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<SleepDays.Day<HealthStore.Sleep>, LoadedSleepDay>?) = size > CACHE
    }

    private var dayCacheVersion = 0L

    /** [day] with its details, if it has been loaded since the store last changed. */
    fun cachedDay(day: SleepDays.Day<HealthStore.Sleep>): LoadedSleepDay? = synchronized(dayCache) {
        val version = store.changes.value
        if (version != dayCacheVersion) {
            dayCache.clear()
            dayCacheVersion = version
        }
        dayCache[day]
    }

    /** Counts up whenever the store changes; a day's details are read again when it does. */
    val version: StateFlow<Long> get() = store.changes

    /** Loads stages, HRV and score for one sleep day off the main thread. */
    suspend fun loadDay(day: SleepDays.Day<HealthStore.Sleep>): LoadedSleepDay = cachedDay(day) ?: withContext(Dispatchers.IO) {
        val version = store.changes.value
        val mainStages = store.stages(day.main.start)
        val mainHrv = if (day.main.nap) null else store.hrvFor(day.main.start, day.main.end)
        val mainNight = SleepNight(day.main, mainStages, mainHrv)
        val score = SleepScores.of(store, day.main, mainStages)
        val extras = day.extras.map { s -> SleepNight(s, store.stages(s.start), null) }
        LoadedSleepDay(day.date, mainNight, score, extras).also {
            // Kept only if nothing was synced while it was being read; otherwise it may already be old.
            synchronized(dayCache) { if (version == dayCacheVersion && version == store.changes.value) dayCache[day] = it }
        }
    }

    fun cachedPeriod(period: Period, start: LocalDate): SleepPeriodData? =
        synchronized(periodCache) { periodCache[PeriodKey(period, start)]?.second }

    fun period(period: Period, start: LocalDate): Flow<SleepPeriodData> {
        val key = PeriodKey(period, start)
        return store.changes.map { version ->
            synchronized(periodCache) { periodCache[key] }?.takeIf { it.first == version }?.second
                ?: loadPeriod(period, start).also { synchronized(periodCache) { periodCache[key] = version to it } }
        }.flowOn(Dispatchers.IO)
    }

    private fun loadPeriod(period: Period, first: LocalDate): SleepPeriodData {
        val last = period.endOf(first)
        val today = LocalDate.now()
        val count = ChronoUnit.DAYS.between(first, last).toInt() + 1
        val fromSec = first.minusDays(2).atStartOfDay(zone).toEpochSecond()
        val toSec = last.plusDays(1).atStartOfDay(zone).toEpochSecond()
        val rawSleeps = store.sleeps(fromSec, toSec)
        val grouped = groupSleeps(rawSleeps, zone).associateBy { it.date }
        val hrvByDay = store.hrv(fromSec, toSec).associate {
            Instant.ofEpochSecond(it.end).atZone(zone).toLocalDate() to Math.round(it.rmssd).toInt()
        }

        val days = (0 until count).map { i ->
            val date = first.plusDays(i.toLong())
            if (date.isAfter(today)) {
                return@map SleepPeriodDay(date, true, null, emptyList(), null, null, null, null, null, null, null, null, null)
            }
            val day = grouped[date]
            val main = day?.main
            val stages = main?.let { store.stages(it.start) }.orEmpty()
            val score = main?.let { SleepScores.of(it, stages, rawSleeps) }
            val deep = main?.let { stageMin(it, stages, SleepStage.DEEP) }
            val light = main?.let { stageMin(it, stages, SleepStage.LIGHT) }
            val rem = main?.let { stageMin(it, stages, SleepStage.REM) }
            val awake = main?.let { stageMin(it, stages, SleepStage.AWAKE) }
            SleepPeriodDay(
                date = date,
                future = false,
                main = main,
                extras = day?.extras.orEmpty(),
                asleepMin = main?.let(::asleepMinutes),
                deepMin = deep,
                lightMin = light,
                remMin = rem,
                awakeMin = awake,
                score = score,
                avgHr = main?.avgHr,
                avgSpo2 = main?.avgSpo2,
                hrv = hrvByDay[date],
            )
        }
        return SleepPeriodData(period, first, days)
    }

    private fun stageMin(s: HealthStore.Sleep, stages: List<HealthStore.Stage>, stage: SleepStage): Int? {
        val reported = when (stage) {
            SleepStage.DEEP -> s.deepMin
            SleepStage.LIGHT -> s.lightMin
            SleepStage.REM -> s.remMin
            SleepStage.AWAKE -> s.awakeMin
            else -> null
        }
        if (reported != null) return reported
        if (stages.isEmpty()) return null
        return stages.filter { it.stage == stage }.sumOf { (it.end - it.start).toInt() } / 60
    }

    companion object {
        private const val CACHE = 24

        fun asleepMinutes(s: HealthStore.Sleep): Int =
            listOfNotNull(s.deepMin, s.lightMin, s.remMin).takeIf { it.isNotEmpty() }?.sum() ?: ((s.end - s.start) / 60).toInt()

        fun groupSleeps(sleeps: List<HealthStore.Sleep>, zone: ZoneId): List<SleepDays.Day<HealthStore.Sleep>> =
            SleepDays.group(
                sleeps.map { SleepDays.Entry(it, it.start, it.end, asleepMinutes(it), it.nap) },
                zone,
            )
    }
}
