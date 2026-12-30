package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.activity.HrRecovery
import club.touchtech.openmemeband.protocol.activity.HrRecoveryParser

/**
 * Heart-rate recovery of stored workouts: the all-day readings of the hour after a workout, with the
 * band's own second-by-second recording at the start where it sent one. Worked out when shown, so
 * older workouts have it too and a later sync that brings the minutes after a workout fills it in.
 */
object WorkoutRecovery {
    /**
     * Null when nothing was measured at the end of the workout or at the set moments after it. [files]
     * is [HealthStore.recoveryFiles]. [HrRecovery.Note.EASY_FINISH] needs [restingHr].
     */
    fun of(store: HealthStore, w: HealthStore.Workout, files: Map<Long, ActivityFile>, restingHr: Int? = null): HrRecovery? {
        val from = w.end - HrRecovery.BEFORE_S
        return HrRecovery.of(
            end = w.end,
            nextStart = store.nextWorkoutStart(w.start),
            workout = store.workoutHeartRates(w.start, from, w.end),
            minutes = store.minutes(from, w.end + HrRecovery.WINDOW_S).map { m -> HrRecovery.Minute(m.time, m.hr?.takeIf { it > 0 }, m.steps) },
            recording = files[w.start]?.let { runCatching { HrRecoveryParser.parse(it)?.value }.getOrNull() }.orEmpty(),
            restingHr = restingHr,
        )
    }

    /** The latest workouts that have one, newest first. */
    fun recent(store: HealthStore, limit: Int = 200): List<Pair<HealthStore.Workout, HrRecovery>> {
        val files = store.recoveryFiles()
        return store.workouts(limit).mapNotNull { w -> of(store, w, files)?.let { w to it } }
    }
}
