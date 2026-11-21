package club.touchtech.openmemeband.health

import androidx.health.connect.client.records.ExerciseSessionRecord

/** Names and export types for the band's workout kinds (file subtypes, docs/protocol/spec-activity-sync.md §2.4). */
object Sports {
    data class Sport(val name: String, val healthConnect: Int, val gpxType: String, val tcxSport: String, val outdoor: Boolean = false)

    private val OTHER = Sport("Workout", ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT, "workout", "Other")

    private val BY_SUBTYPE = mapOf(
        1 to Sport("Outdoor run", ExerciseSessionRecord.EXERCISE_TYPE_RUNNING, "running", "Running", outdoor = true),
        2 to Sport("Outdoor walk", ExerciseSessionRecord.EXERCISE_TYPE_WALKING, "walking", "Other", outdoor = true),
        3 to Sport("Treadmill", ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL, "running", "Running"),
        4 to Sport("Climbing", ExerciseSessionRecord.EXERCISE_TYPE_HIKING, "hiking", "Other", outdoor = true),
        5 to Sport("Trail run", ExerciseSessionRecord.EXERCISE_TYPE_RUNNING, "running", "Running", outdoor = true),
        6 to Sport("Outdoor cycling", ExerciseSessionRecord.EXERCISE_TYPE_BIKING, "cycling", "Biking", outdoor = true),
        7 to Sport("Indoor cycling", ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY, "cycling", "Biking"),
        8 to Sport("Freestyle", ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT, "workout", "Other"),
        9 to Sport("Pool swim", ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL, "swimming", "Other"),
        10 to Sport("Open water swim", ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_OPEN_WATER, "swimming", "Other", outdoor = true),
        11 to Sport("Elliptical", ExerciseSessionRecord.EXERCISE_TYPE_ELLIPTICAL, "workout", "Other"),
        12 to Sport("Yoga", ExerciseSessionRecord.EXERCISE_TYPE_YOGA, "workout", "Other"),
        13 to Sport("Rowing machine", ExerciseSessionRecord.EXERCISE_TYPE_ROWING_MACHINE, "workout", "Other"),
        14 to Sport("Jump rope", ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT, "workout", "Other"),
        15 to Sport("Hiking", ExerciseSessionRecord.EXERCISE_TYPE_HIKING, "hiking", "Other", outdoor = true),
        16 to Sport("HIIT", ExerciseSessionRecord.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING, "workout", "Other"),
        18 to Sport("Ball sport", ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT, "workout", "Other"),
        19 to Sport("Basketball", ExerciseSessionRecord.EXERCISE_TYPE_BASKETBALL, "workout", "Other"),
        22 to Sport("Outdoor walk", ExerciseSessionRecord.EXERCISE_TYPE_WALKING, "walking", "Other", outdoor = true),
        23 to Sport("Outdoor workout", ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT, "workout", "Other", outdoor = true),
    )

    fun of(w: HealthStore.Workout): Sport = SportCodes.byCode(w.sport) ?: BY_SUBTYPE[w.fileSubtype] ?: OTHER

    fun bySubtype(subtype: Int): Sport = BY_SUBTYPE[subtype] ?: OTHER
}
