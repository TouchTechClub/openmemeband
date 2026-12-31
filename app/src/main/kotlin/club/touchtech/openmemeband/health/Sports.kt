package club.touchtech.openmemeband.health

import androidx.annotation.StringRes
import androidx.health.connect.client.records.ExerciseSessionRecord
import club.touchtech.openmemeband.R

/**
 * Names, groups and export types for the band's workout kinds. The exact sport code (summary
 * field 65) is looked up in [SportCodes]; files without one fall back to their subtype.
 * See docs/protocol/sport-types-and-hr-zones.md.
 */
object Sports {
    /** How the Workouts tab groups sports, and which stats make sense for them. */
    enum class Category { OUTDOOR_DISTANCE, INDOOR_CARDIO, STRENGTH, BALL, WATER, MIND_BODY, WINTER, OTHER }

    data class Sport(
        /** Canonical English name (used for GPX/Health Connect exports and stable filter keys). */
        val name: String,
        /** Localized UI label for this sport. */
        @StringRes val nameRes: Int,
        val healthConnect: Int,
        val gpxType: String,
        val tcxSport: String,
        val outdoor: Boolean = false,
        /** The band's sport code, 0 when only the file subtype was known. */
        val code: Int = 0,
        val category: Category = Category.OTHER,
        /** Distance is a meaningful figure for this sport (it may still be missing). */
        val distance: Boolean = false,
        /** Pace per km is a meaningful figure (foot sports). */
        val pace: Boolean = false,
    )

    private val OTHER = Sport("Workout", R.string.sport_workout, ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT, "workout", "Other")

    /**
     * File subtypes ("proto types") we treat as GPS sports: only these get the phone's
     * location during the workout, and only these show a route afterwards.
     */
    private val GPS_SUBTYPES = setOf(1, 2, 4, 5, 6, 10, 15, 17, 21, 22, 23, 24, 25)

    /** Outdoor rock climbing records a route whatever its file subtype. */
    private const val OUTDOOR_ROCK_CLIMBING = 1001

    fun of(w: HealthStore.Workout): Sport = SportCodes.byCode(w.sport) ?: SportCodes.byCode(w.fileSubtype) ?: OTHER

    /** Whether [w] is a cycling workout, indoors or out: its cadence is pedal turns, not steps. */
    fun cycling(w: HealthStore.Workout): Boolean = of(w).gpxType == "cycling"

    /** Whether the band's 8/30 for [sport] (a file subtype or sport code) needs the phone's location. */
    fun wantsGps(sport: Int): Boolean = sport in GPS_SUBTYPES || sport == OUTDOOR_ROCK_CLIMBING

    /**
     * Whether this workout can have a route. A strength or indoor workout never has one, even if
     * location points were recorded while it ran.
     */
    fun hasRoute(w: HealthStore.Workout): Boolean = hasRoute(w.fileSubtype, w.sport)

    fun hasRoute(fileSubtype: Int, sport: Int): Boolean = fileSubtype in GPS_SUBTYPES || sport == OUTDOOR_ROCK_CLIMBING
}
