package club.touchtech.openmemeband.ui.trends

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.NightScore
import club.touchtech.openmemeband.health.ResolvedSleepDetails
import club.touchtech.openmemeband.health.SleepDetails
import club.touchtech.openmemeband.health.SleepScores
import club.touchtech.openmemeband.protocol.activity.NightlyHrv
import club.touchtech.openmemeband.protocol.activity.SleepDays
import club.touchtech.openmemeband.protocol.activity.SleepInsights
import club.touchtech.openmemeband.protocol.activity.SleepParsers
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.ui.health.SleepNight
import club.touchtech.openmemeband.ui.today.Period
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One day on the Sleep screen with full stage/HRV/score details loaded for display. */
data class LoadedSleepDay(
    val date: LocalDate,
    val main: SleepNight,
    val score: NightScore?,
    val extras: List<SleepNight>,
    /**
     * The main night came from a band sleep file that holds no beat-to-beat (RR) intervals at all
     * for it, so no HRV can be worked out (the band stops recording them when its sleep tracking
     * settings change, e.g. after a reset). False when it simply had too few clean beats.
     */
    val noBeats: Boolean = false,
    /** Validated sleep efficiency, latency, time in bed, bed times and band HRV (all-day v5/v6). */
    val details: ResolvedSleepDetails = ResolvedSleepDetails(),
    /** Personal 30-day baseline for app-computed RMSSD HRV, when enough prior nights exist. */
    val rmssdBaseline: NightlyHrv.Baseline? = null,
    val rmssdPosition: NightlyHrv.Position? = null,
)

/** One day inside a Sleep Week or Month period view. */
data class SleepPeriodDay(
    val date: LocalDate,
    val future: Boolean,
    val main: HealthStore.Sleep?,
    val isNight: Boolean,
    val extras: List<HealthStore.Sleep>,
    /** All naps on this day (includes [main] on a nap-only day). */
    val naps: List<HealthStore.Sleep>,
    val napMin: Int?,
    /** Nightly sleep metrics (null on days with no main night >= 3 h). */
    val asleepMin: Int?,
    val deepMin: Int?,
    val lightMin: Int?,
    val remMin: Int?,
    val score: NightScore?,
    val avgHr: Int?,
    val avgSpo2: Int?,
    val hrv: Int?,
    val efficiencyPct: Int? = null,
    val fallAsleepSec: Int? = null,
    val bandHrv: Int? = null,
    /** Every stretch of 3 h or more, in order: a night with a long break in it has two. The minutes above add them up. */
    val stretches: List<HealthStore.Sleep> = emptyList(),
)

/** A week or month of sleep data and insights for [SleepScreen]. */
data class SleepPeriodData(
    val period: Period,
    val start: LocalDate,
    val days: List<SleepPeriodDay>,
    val insights: SleepInsights.Summary = SleepInsights.Summary(),
    val delta: SleepInsights.Delta? = null,
) {
    val end: LocalDate get() = period.endOf(start)
    val past: List<SleepPeriodDay> get() = days.filter { !it.future }
    val totalNaps: Int get() = past.sumOf { it.naps.size }
    val totalNapMin: Int get() = past.sumOf { it.napMin ?: 0 }

    /** The average of [pick] over the same nights as [insights]: the scored ones when there are any. */
    fun average(pick: (SleepPeriodDay) -> Int?): Int? = past
        .filter { it.isNight && (!insights.averagedOverScored || it.score != null) }
        .mapNotNull(pick)
        .takeIf { it.isNotEmpty() }
        ?.let { Math.round(it.average()).toInt() }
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
        val mainIsNap = SleepScores.isNap(day.main)
        val mainStages = store.stages(day.main.start)
        val mainHrv = if (mainIsNap) null else store.hrvFor(day.main.start, day.main.end)
        val mainNight = SleepNight(day.main, mainStages, mainHrv)
        val score = SleepScores.of(store, day.main, mainStages)
        val extras = day.extras.map { s -> SleepNight(s, store.stages(s.start), null) }
        val asleep = asleepMinutes(day.main)
        val details = SleepDetails.resolve(day.main, asleep)
        val rmssdBaseline = if (mainHrv != null) {
            val since = day.date.minusDays(HRV_BASELINE_DAYS + 1).atStartOfDay(zone).toEpochSecond()
            val beforeStart = day.date.atStartOfDay(zone).toEpochSecond()
            val byDay = store.hrv(since, beforeStart).associate {
                Instant.ofEpochSecond(it.end).atZone(zone).toLocalDate() to it.rmssd
            }
            val prior = byDay.filterKeys { it >= day.date.minusDays(HRV_BASELINE_DAYS) && it < day.date }.values.toList()
            NightlyHrv.baseline(prior)
        } else {
            null
        }
        val rmssdPosition = if (mainHrv != null && rmssdBaseline != null) NightlyHrv.position(mainHrv, rmssdBaseline) else null
        val noBeats = !mainIsNap && mainHrv == null && details.bandHrv?.value == null && mainStages.isNotEmpty() &&
            asleep >= MIN_HRV_MINUTES && lacksBeats(day.main)
        LoadedSleepDay(day.date, mainNight, score, extras, noBeats, details, rmssdBaseline, rmssdPosition).also {
            // Kept only if nothing was synced while it was being read; otherwise it may already be old.
            synchronized(dayCache) { if (version == dayCacheVersion && version == store.changes.value) dayCache[day] = it }
        }
    }

    /** True when the sleep's band file is an all-day sleep file without a single RR beat inside the sleep. */
    private fun lacksBeats(s: HealthStore.Sleep): Boolean = runCatching {
        val file = store.sleepRawFile(s.start) ?: return@runCatching false
        val rr = SleepParsers.rrIntervals(file) ?: return@runCatching false
        val from = s.start * 1000
        val to = s.end * 1000
        rr.timesMs.none { it in from until to }
    }.getOrDefault(false)

    /** Only touched off the main thread: the first read loads the file from disk. */
    private val notes by lazy { application.getSharedPreferences("sleep_notes", Context.MODE_PRIVATE) }

    /** When the card was closed in this session; earlier closings are read from [notes]. */
    private val noBeatsClosedNow = MutableStateFlow<Long?>(null)

    /**
     * The "no HRV" card is hidden on nights that ended at or before this time (Unix s); null shows
     * it on every such night. Once closed it stays hidden until the band records HRV again, so it
     * comes back only for nights after that, when the beats go missing anew.
     */
    val noBeatsHiddenThrough: StateFlow<Long?> = combine(store.changes, noBeatsClosedNow) { _, closedNow ->
        val at = closedNow ?: notes.getLong(K_NO_BEATS_DISMISSED, 0L).takeIf { it > 0 }
        at?.let { store.hrv(it, Long.MAX_VALUE).firstOrNull()?.end ?: Long.MAX_VALUE }
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Long.MAX_VALUE)

    fun dismissNoBeats() {
        val now = System.currentTimeMillis() / 1000
        noBeatsClosedNow.value = now
        viewModelScope.launch(Dispatchers.IO) { notes.edit().putLong(K_NO_BEATS_DISMISSED, now).apply() }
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
        val days = loadPeriodDays(first, last, today, includeHrv = true)
        val nights = days.mapNotNull { it.toInsightNight() }
        val insights = SleepInsights.summarize(nights, zone)
        val prevFirst = if (period == Period.WEEK) first.minusWeeks(1) else first.minusMonths(1)
        val prevLast = period.endOf(prevFirst)
        val prevNights = loadPeriodDays(prevFirst, prevLast, today, includeHrv = false).mapNotNull { it.toInsightNight() }
        val delta = SleepInsights.compare(insights, SleepInsights.summarize(prevNights, zone))
        return SleepPeriodData(period, first, days, insights, delta)
    }

    private fun loadPeriodDays(first: LocalDate, last: LocalDate, today: LocalDate, includeHrv: Boolean): List<SleepPeriodDay> {
        val count = ChronoUnit.DAYS.between(first, last).toInt() + 1
        val fromSec = first.minusDays(2).atStartOfDay(zone).toEpochSecond()
        val toSec = last.plusDays(1).atStartOfDay(zone).toEpochSecond()
        val rawSleeps = store.sleeps(fromSec, toSec)
        val grouped = groupSleeps(rawSleeps, zone).associateBy { it.date }
        val hrvByDay = if (includeHrv) {
            store.hrv(fromSec, toSec).associate {
                Instant.ofEpochSecond(it.end).atZone(zone).toLocalDate() to Math.round(it.rmssd).toInt()
            }
        } else {
            emptyMap()
        }

        return (0 until count).map { i ->
            val date = first.plusDays(i.toLong())
            if (date.isAfter(today)) {
                return@map SleepPeriodDay(date, true, null, false, emptyList(), emptyList(), null, null, null, null, null, null, null, null, null)
            }
            val day = grouped[date]
            val main = day?.main
            val extras = day?.extras.orEmpty()
            val isNight = main != null && !SleepScores.isNap(main)
            val stretches = nightStretches(day)
            val naps = if (main != null && !isNight) listOf(main) + extras else extras.filter(SleepScores::isNap)
            val napMin = naps.takeIf { it.isNotEmpty() }?.sumOf(::asleepMinutes)
            val night = if (isNight) main else null
            val stages = night?.let { store.stages(it.start) }.orEmpty()
            val score = night?.let { SleepScores.of(it, stages, rawSleeps) }
            fun stagesOf(s: HealthStore.Sleep) = if (s === night) stages else store.stages(s.start)
            val deep = nightStageMin(stretches, ::stagesOf, SleepStage.DEEP)
            val light = nightStageMin(stretches, ::stagesOf, SleepStage.LIGHT)
            val rem = nightStageMin(stretches, ::stagesOf, SleepStage.REM)
            val asleep = nightMin(stretches)
            val details = night?.let { SleepDetails.resolve(it, asleepMinutes(it)) }
            SleepPeriodDay(
                date = date,
                future = false,
                main = main,
                isNight = isNight,
                extras = extras,
                naps = naps,
                napMin = napMin,
                asleepMin = asleep,
                deepMin = deep,
                lightMin = light,
                remMin = rem,
                score = score,
                avgHr = night?.avgHr,
                avgSpo2 = night?.avgSpo2,
                hrv = if (isNight) hrvByDay[date] else null,
                efficiencyPct = details?.efficiencyPct,
                fallAsleepSec = details?.fallAsleepSec,
                bandHrv = details?.bandHrv?.value,
                stretches = stretches,
            )
        }
    }

    private fun SleepPeriodDay.toInsightNight(): SleepInsights.Night? {
        val s = main?.takeIf { !future && isNight } ?: return null
        val asleep = asleepMin ?: return null
        return SleepInsights.Night(
            wakeDate = date,
            bedtime = s.start,
            wakeTime = s.end,
            asleepMin = asleep,
            deepMin = deepMin,
            remMin = remMin,
            score = score?.value,
            avgHr = avgHr,
            avgSpo2 = avgSpo2,
            hrvMs = hrv,
        )
    }

    companion object {
        private const val CACHE = 24
        private const val HRV_BASELINE_DAYS = 30L

        /** An hour asleep: the least that can give a nightly HRV (NightlyHrv.MIN_WINDOWS 5-minute windows). */
        private const val MIN_HRV_MINUTES = (NightlyHrv.MIN_WINDOWS * NightlyHrv.WINDOW_S / 60).toInt()
        private const val K_NO_BEATS_DISMISSED = "no_beats_dismissed_at"

        fun asleepMinutes(s: HealthStore.Sleep): Int = SleepScores.asleepMin(s)

        fun stageMin(s: HealthStore.Sleep, stages: List<HealthStore.Stage>, stage: SleepStage): Int? {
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

        /** The day's sleeps that count as night sleep (3 h or more, not naps), in order. */
        fun nightStretches(day: SleepDays.Day<HealthStore.Sleep>?): List<HealthStore.Sleep> =
            day?.let { listOf(it.main) + it.extras }.orEmpty().filterNot(SleepScores::isNap).sortedBy { it.start }

        /** Minutes asleep over a night's [stretches]; null without any. */
        fun nightMin(stretches: List<HealthStore.Sleep>): Int? = stretches.takeIf { it.isNotEmpty() }?.sumOf(::asleepMinutes)

        /** Minutes in [stage] over a night's [stretches]; null when none of them was staged. */
        fun nightStageMin(stretches: List<HealthStore.Sleep>, stages: (HealthStore.Sleep) -> List<HealthStore.Stage>, stage: SleepStage): Int? =
            stretches.mapNotNull { stageMin(it, stages(it), stage) }.takeIf { it.isNotEmpty() }?.sum()

        fun groupSleeps(sleeps: List<HealthStore.Sleep>, zone: ZoneId): List<SleepDays.Day<HealthStore.Sleep>> =
            SleepDays.group(
                sleeps.map { SleepDays.Entry(it, it.start, it.end, asleepMinutes(it), SleepScores.isNap(it)) },
                zone,
            )
    }
}
