package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.FitnessFatigue
import club.touchtech.openmemeband.protocol.activity.NightlyHrv
import club.touchtech.openmemeband.protocol.activity.Readiness
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * One morning's readiness and what went into it. [score] is null without last night's HRV
 * ([hrvMs]) or its baseline; [hrvNights] counts the nights in the 30 days before [date], which the
 * baseline needs [NightlyHrv.MIN_BASELINE_NIGHTS] of.
 */
data class ReadinessDay(
    val date: LocalDate,
    val score: Readiness.Score?,
    val hrvMs: Double?,
    val hrvBaseline: NightlyHrv.Baseline?,
    val hrvNights: Int,
    val sleepScore: Int?,
    val restingHr: Int?,
    val restingBaseline: Readiness.RestingBaseline?,
    /** The form zone at the end of the day before, once settled; its form ÷ fitness went into the score. */
    val formZone: FitnessFatigue.Zone?,
    /** The band's recovery time left this morning; only for today, and only used without [formZone]. */
    val recoveryHours: Double?,
) {
    /** Any HRV to speak of: last night's, or nights towards the baseline. */
    val hasHrv: Boolean get() = hrvMs != null || hrvNights > 0
}

/**
 * Works out [ReadinessDay]s from the store, for the Today card and the Trends chart alike, so both
 * show the same number. Call off the main thread.
 */
object ReadinessCalc {
    private const val BASELINE_DAYS = 30L

    /** Slack either side of a summary's midnight: the band dates it in its own zone. */
    private const val SUMMARY_SLACK_S = 3 * 3600L

    /**
     * Each day's training load: the band's daily figure, else the sum of that day's workouts.
     * Days with neither are missing (rest days).
     */
    fun dailyLoads(store: HealthStore, zone: ZoneId): Map<LocalDate, Int> {
        val loads = HashMap<LocalDate, Int>()
        store.dayLoads().forEach { (ts, load) ->
            if (load != null && load >= 0) Instant.ofEpochSecond(ts + SUMMARY_SLACK_S).atZone(zone).toLocalDate().let { d -> loads[d] = maxOf(loads[d] ?: 0, load) }
        }
        store.workoutLoads()
            .filter { it.second > 0 }
            .groupBy({ Instant.ofEpochSecond(it.first).atZone(zone).toLocalDate() }, { it.second })
            .forEach { (d, l) -> loads[d] = maxOf(loads[d] ?: 0, l.sum()) }
        return loads
    }

    /**
     * One [ReadinessDay] per date in [days] (ascending). [sleepScores], when given, are the
     * night scores per day the caller already has; otherwise they're worked out here.
     */
    fun days(
        store: HealthStore,
        days: List<LocalDate>,
        zone: ZoneId,
        loads: Map<LocalDate, Int> = dailyLoads(store, zone),
        sleepScores: Map<LocalDate, NightScore?>? = null,
        now: Instant = Instant.now(),
    ): List<ReadinessDay> {
        if (days.isEmpty()) return emptyList()
        fun startOf(d: LocalDate) = d.atStartOfDay(zone).toEpochSecond()
        fun dateOf(ts: Long) = Instant.ofEpochSecond(ts).atZone(zone).toLocalDate()
        val first = days.first()
        val last = days.last()
        val since = startOf(first.minusDays(BASELINE_DAYS + 1))
        val to = startOf(last.plusDays(1))

        // One HRV value per morning: the last night that ended that day.
        val hrv = store.hrv(since, to).associate { dateOf(it.end) to it.rmssd }
        val resting = store.restingHrs(since - SUMMARY_SLACK_S, to + SUMMARY_SLACK_S)
            .associate { (ts, v) -> dateOf(ts + SUMMARY_SLACK_S) to v }

        val scores = sleepScores ?: run {
            val sleeps = store.sleeps(startOf(first) - 2 * 86_400L, to)
            val nights = sleeps.filter { !SleepScores.isNap(it) }.groupBy { dateOf(it.end) }
            days.filter { it in hrv }.associateWith { d ->
                nights[d]?.maxByOrNull { it.end - it.start }?.let { SleepScores.of(it, store.stages(it.start), sleeps) }
            }
        }

        val form = formZones(loads, days)
        val today = now.atZone(zone).toLocalDate()

        return days.map { d ->
            fun <T> before(values: Map<LocalDate, T>) = values.filterKeys { it >= d.minusDays(BASELINE_DAYS) && it < d }.values.toList()
            val hrvBefore = before(hrv)
            val hrvBaseline = NightlyHrv.baseline(hrvBefore)
            val restingBaseline = Readiness.restingBaseline(before(resting))
            val (zoneOf, share) = form[d] ?: (null to null)
            val recovery = if (d == today && share == null) recoveryLeft(store, d, zone, now) else null
            val inputs = Readiness.Inputs(
                hrvMs = hrv[d],
                hrvBaseline = hrvBaseline,
                sleepScore = scores[d]?.value,
                restingHr = resting[d],
                restingBaseline = restingBaseline,
                formShare = share,
                recoveryHours = recovery,
            )
            ReadinessDay(
                date = d,
                score = Readiness.score(inputs),
                hrvMs = hrv[d],
                hrvBaseline = hrvBaseline,
                hrvNights = hrvBefore.size,
                sleepScore = inputs.sleepScore,
                restingHr = inputs.restingHr,
                restingBaseline = restingBaseline,
                formZone = zoneOf,
                recoveryHours = recovery,
            )
        }
    }

    /**
     * Form zone and form ÷ fitness at the end of the day before each of [days] (a morning score
     * shouldn't count the day's own training), once fitness has [FitnessFatigue.SETTLED_DAYS] of
     * history from the first day with a load.
     */
    private fun formZones(loads: Map<LocalDate, Int>, days: List<LocalDate>): Map<LocalDate, Pair<FitnessFatigue.Zone, Double>> {
        val start = loads.filterValues { it > 0 }.keys.minOrNull() ?: return emptyMap()
        val lastEvening = days.last().minusDays(1)
        if (lastEvening < start) return emptyMap()
        val count = ChronoUnit.DAYS.between(start, lastEvening).toInt() + 1
        val series = FitnessFatigue.series(List(count) { loads[start.plusDays(it.toLong())] ?: 0 })
        return days.mapNotNull { d ->
            val i = ChronoUnit.DAYS.between(start, d.minusDays(1)).toInt()
            if (i + 1 < FitnessFatigue.SETTLED_DAYS || i !in series.indices) return@mapNotNull null
            val day = series[i]
            FitnessFatigue.zone(day.fitness, day.form)?.let { z -> d to (z to day.form / day.fitness) }
        }.toMap()
    }

    /** The band's latest recovery time, counted down from when it arrived. */
    private fun recoveryLeft(store: HealthStore, date: LocalDate, zone: ZoneId, now: Instant): Double? {
        for (back in 0L..2L) {
            val s = date.minusDays(back).atStartOfDay(zone).toEpochSecond()
            val summary = store.summary(s - SUMMARY_SLACK_S, s + SUMMARY_SLACK_S) ?: continue
            val hours = summary.recoveryHours ?: continue
            val at = summary.updatedAt ?: continue
            return (hours - (now.epochSecond - at) / 3600.0).coerceAtLeast(0.0)
        }
        return null
    }
}
