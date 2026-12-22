package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.FitnessState
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * Training state snapshot at the end of [date], comparing the last 7 days of native workout load
 * against the last 28 days.
 */
data class FitnessStateSnapshot(
    val date: LocalDate,
    val result: FitnessState.Result,
)

/**
 * Resolves native band-reported daily workout load (daily summary slot 21 and workout field 110)
 * up to the viewed period's end and evaluates [FitnessState]. Returns null when no native load
 * exists on or before the target date, so the card stays hidden on bands that don't report load.
 */
object FitnessStateCalc {
    fun evaluate(
        days: List<LocalDate>,
        bandLoads: Map<LocalDate, Int>,
        today: LocalDate = LocalDate.now(),
    ): FitnessStateSnapshot? {
        if (days.isEmpty()) return null
        val last = minOf(days.last(), today)
        if (days.first() > last) return null

        val start = bandLoads.filter { (d, v) -> !d.isAfter(last) && v > 0 }.keys.minOrNull() ?: return null
        val count = ChronoUnit.DAYS.between(start, last).toInt() + 1
        val daily = List(count) { bandLoads[start.plusDays(it.toLong())] ?: 0 }
        val result = FitnessState.evaluate(daily) ?: return null
        return FitnessStateSnapshot(date = last, result = result)
    }
}
