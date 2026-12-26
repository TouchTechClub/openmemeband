package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.activity.BandHrv
import club.touchtech.openmemeband.protocol.activity.HrvSpread
import club.touchtech.openmemeband.protocol.activity.NightlyHrv
import club.touchtech.openmemeband.protocol.activity.SleepDays
import club.touchtech.openmemeband.protocol.activity.SleepParsers
import club.touchtech.openmemeband.protocol.activity.SleepSession
import club.touchtech.openmemeband.protocol.features.BandHrvNight
import club.touchtech.openmemeband.protocol.features.BandSleepNight
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The nights that can go to the band's sleep screen. */
interface BandSleepSource {
    /**
     * Sleeps of the last [days] wake-up days, today included. With [settled], a sleep that ended
     * less than [SETTLE_S] ago is left out: it may still be going on.
     */
    suspend fun nights(days: Int, settled: Boolean): List<BandSleepNight>

    /** HRV of recent nights. With [bandOnly], only figures the band worked out itself. */
    suspend fun hrv(bandOnly: Boolean): List<BandHrvNight>

    companion object {
        /** While you sleep the band's file ends a little before now, so its last sleep looks finished. */
        const val SETTLE_S = 30 * 60L
        const val HRV_DAYS = 30
    }
}

/** [BandSleepSource] from the health store. Reads off the main thread. */
class StoredBandSleep(
    private val store: HealthStore,
    private val now: () -> Long = { System.currentTimeMillis() / 1000 },
) : BandSleepSource {
    override suspend fun nights(days: Int, settled: Boolean): List<BandSleepNight> = withContext(Dispatchers.IO) {
        BandSleepBuilder.days(stored(days), days, now(), ZoneId.systemDefault(), if (settled) BandSleepSource.SETTLE_S else 0).flatMap { day ->
            // The band shows one score per day, so a nap carries its day's score too.
            val score = SleepScores.of(store, day.main, store.stages(day.main.start))?.value
            (day.extras + day.main).map { BandSleepBuilder.night(it, score, file(it)?.let { f -> session(f, it) }) }
        }
    }

    override suspend fun hrv(bandOnly: Boolean): List<BandHrvNight> = withContext(Dispatchers.IO) {
        val days = BandSleepSource.HRV_DAYS
        val nights = BandSleepBuilder.days(stored(days), days, now(), ZoneId.systemDefault(), 0).map { it.main }.filter { !it.nap }
        val own = ArrayList<BandHrvNight>()
        val computed = ArrayList<BandHrvNight>()
        nights.forEach { sleep ->
            val file = file(sleep) ?: return@forEach
            val session = session(file, sleep) ?: return@forEach
            val fromBand = session.bandHrv?.let { BandSleepBuilder.hrv(it, sleep.end) }
            when {
                fromBand != null -> own += fromBand
                // A file with room for the band's own figure: left empty, the band had none for this night.
                bandOnly || file.id.version >= BAND_HRV_VERSION -> Unit
                else -> runCatching { SleepParsers.rrIntervals(file)?.let { NightlyHrv.compute(it, session.start, session.end, session.segments) } }
                    .getOrNull()?.let { BandSleepBuilder.hrv(it.rmssdMs, it.spread, sleep.end) }?.let { computed += it }
            }
        }
        // The two are worked out differently: never in one list.
        if (bandOnly || own.isNotEmpty()) own else computed
    }

    private fun stored(days: Int): List<HealthStore.Sleep> = store.sleeps(now() - (days + 1) * DAY_S, now() + DAY_S)

    /** The band's file for [sleep]; null for an import. */
    private fun file(sleep: HealthStore.Sleep): ActivityFile? = runCatching { store.sleepRawFile(sleep.start) }.getOrNull()

    /** [sleep] as its file has it, with the details the sleep table doesn't keep. */
    private fun session(file: ActivityFile, sleep: HealthStore.Sleep): SleepSession? =
        runCatching { SleepParsers.parse(file)?.value?.firstOrNull { it.start == sleep.start } }.getOrNull()

    private companion object {
        const val DAY_S = 86_400L

        /** All-day sleep files carry the band's own HRV from this version on. */
        const val BAND_HRV_VERSION = 6
    }
}

/** The choices behind [StoredBandSleep], without the database. */
internal object BandSleepBuilder {
    /** The last [days] wake-up days up to today, oldest first, from sleeps that ended [settleS] or more before [now]. */
    fun days(sleeps: List<HealthStore.Sleep>, days: Int, now: Long, zone: ZoneId, settleS: Long): List<SleepDays.Day<HealthStore.Sleep>> {
        val today: LocalDate = Instant.ofEpochSecond(now).atZone(zone).toLocalDate()
        val first = today.minusDays(days - 1L)
        val entries = sleeps.filter { it.end > it.start && it.end <= now - settleS }
            .map { SleepDays.Entry(it, it.start, it.end, asleepMin(it), it.nap) }
        return SleepDays.group(entries, zone).filter { it.date in first..today }
    }

    fun night(s: HealthStore.Sleep, score: Int?, details: SleepSession?) = BandSleepNight(
        start = s.start,
        end = s.end,
        zoneOffsetSeconds = s.tz,
        asleepSec = asleepMin(s) * 60,
        score = score,
        avgHr = s.avgHr,
        avgSpo2 = s.avgSpo2,
        inBedSec = details?.inBedSec,
        fallAsleepSec = details?.fallAsleepSec,
        efficiencyPct = details?.efficiencyPct,
    )

    /** The band's own summary, or null without an average. A missing middle value falls back to the average. */
    fun hrv(h: BandHrv, sleepEnd: Long): BandHrvNight? {
        val average = h.average ?: return null
        val median = h.median ?: h.middlePercentile ?: average
        return BandHrvNight(
            time = h.time ?: sleepEnd,
            average = average,
            standardDeviation = h.standardDeviation ?: 0,
            median = median,
            upper = h.upperPercentile ?: median,
            middle = h.middlePercentile ?: median,
            lower = h.lowerPercentile ?: median,
        )
    }

    /** The app's own figure for the night, or null when there were too few clean beats. */
    fun hrv(rmssd: Double?, spread: HrvSpread?, sleepEnd: Long): BandHrvNight? {
        if (rmssd == null || spread == null) return null
        val median = rmssd.roundToInt()
        return BandHrvNight(
            time = sleepEnd,
            average = spread.mean.roundToInt(),
            standardDeviation = spread.sd.roundToInt(),
            median = median,
            upper = spread.upper.roundToInt(),
            middle = median,
            lower = spread.lower.roundToInt(),
        )
    }

    /** Deep, light and REM when known, else the whole sleep. */
    private fun asleepMin(s: HealthStore.Sleep): Int =
        listOfNotNull(s.deepMin, s.lightMin, s.remMin).takeIf { it.isNotEmpty() }?.sum() ?: ((s.end - s.start) / 60).toInt()
}
