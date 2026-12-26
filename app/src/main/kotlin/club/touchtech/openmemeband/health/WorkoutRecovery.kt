package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.activity.HrRecovery
import club.touchtech.openmemeband.protocol.activity.HrRecoveryParser

/**
 * Heart-rate recovery of stored workouts: from the band's own recording where it sent one, else from
 * the workout's last reading and the all-day readings after it. Worked out when shown, so a later
 * sync that brings the minutes after a workout fills it in.
 */
object WorkoutRecovery {
    /** How far around the end of a workout readings are looked up: past the two minutes after it. */
    private const val BEFORE_S = 120L
    private const val AFTER_S = 180L

    /** Null when nothing was measured at the right moments. [files] is [HealthStore.recoveryFiles]. */
    fun of(store: HealthStore, w: HealthStore.Workout, files: Map<Long, ActivityFile>): HrRecovery? {
        val recorded = files[w.start]?.let { runCatching { HrRecoveryParser.parse(it)?.value }.getOrNull() }
        recorded?.let { HrRecovery.fromRecording(it) }?.let { return it }
        return HrRecovery.fromReadings(
            end = w.end,
            nextStart = store.nextWorkoutStart(w.start),
            workout = store.workoutHeartRates(w.start, w.end - BEFORE_S, w.end),
            minutes = store.minutes(w.end - BEFORE_S, w.end + AFTER_S).mapNotNull { m -> m.hr?.takeIf { it > 0 }?.let { m.time to it } },
        )
    }

    /** The latest workouts that have one, newest first. */
    fun recent(store: HealthStore, limit: Int = 200): List<Pair<HealthStore.Workout, HrRecovery>> {
        val files = store.recoveryFiles()
        return store.workouts(limit).mapNotNull { w -> of(store, w, files)?.let { w to it } }
    }
}
