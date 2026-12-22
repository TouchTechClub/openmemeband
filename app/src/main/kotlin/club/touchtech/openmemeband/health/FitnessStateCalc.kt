package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.FitnessState
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * Training state snapshot at the end of [date], comparing the last 7 days of workout load against
 * the last 28 days. [estimated] is true when the band did not report training load and daily loads
 * were estimated from workout heart rate and duration instead.
 */
data class FitnessStateSnapshot(
    val date: LocalDate,
    val result: FitnessState.Result,
    val estimated: Boolean,
)

/**
 * Resolves daily workout load up to the viewed period's end and evaluates [FitnessState].
 *
 * Prefers band-reported load (daily summary slot 21 and workout field 110). When no band-reported
 * load exists on or before the target date — for example on bands whose firmware doesn't compute
 * load — falls back to estimating per-workout load from duration and average heart rate so load
 * scales are never mixed.
 */
object FitnessStateCalc {
    /** Minimal workout fields needed for fallback load estimation. */
    data class WorkoutInput(
        val start: Long,
        val end: Long,
        val durationS: Int?,
        val avgHr: Int?,
    )

    fun evaluate(
        days: List<LocalDate>,
        bandLoads: Map<LocalDate, Int>,
        workouts: List<WorkoutInput>,
        zone: ZoneId,
        restingHr: Int? = null,
        maxHr: Int? = null,
        female: Boolean = false,
        today: LocalDate = LocalDate.now(zone),
    ): FitnessStateSnapshot? {
        if (days.isEmpty()) return null
        val last = minOf(days.last(), today)
        if (days.first() > last) return null

        val bandStart = bandLoads.filter { (d, v) -> !d.isAfter(last) && v > 0 }.keys.minOrNull()
        val (loads, start, estimated) = if (bandStart != null) {
            Triple(bandLoads, bandStart, false)
        } else {
            val est = estimatedDailyLoads(workouts, zone, restingHr, maxHr, female)
            val estStart = est.filter { (d, v) -> !d.isAfter(last) && v > 0 }.keys.minOrNull() ?: return null
            Triple(est, estStart, true)
        }

        val count = ChronoUnit.DAYS.between(start, last).toInt() + 1
        val daily = List(count) { loads[start.plusDays(it.toLong())] ?: 0 }
        val result = FitnessState.evaluate(daily) ?: return null
        return FitnessStateSnapshot(date = last, result = result, estimated = estimated)
    }

    internal fun estimatedDailyLoads(
        workouts: List<WorkoutInput>,
        zone: ZoneId,
        restingHr: Int?,
        maxHr: Int?,
        female: Boolean,
    ): Map<LocalDate, Int> {
        val out = HashMap<LocalDate, Int>()
        workouts.forEach { w ->
            val durationS = w.durationS?.takeIf { it > 0 } ?: (w.end - w.start).toInt().coerceAtLeast(0)
            val load = FitnessState.estimateWorkoutLoad(
                durationSeconds = durationS,
                avgHr = w.avgHr,
                restingHr = restingHr,
                maxHr = maxHr,
                female = female,
            )
            if (load > 0) {
                val date = Instant.ofEpochSecond(w.start).atZone(zone).toLocalDate()
                out[date] = (out[date] ?: 0) + load
            }
        }
        return out
    }
}
