package club.touchtech.openmemeband.ui.today

import androidx.compose.ui.platform.LocalConfiguration
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.DailyGoal
import club.touchtech.openmemeband.features.GoalKind
import club.touchtech.openmemeband.protocol.activity.RealtimeStats
import club.touchtech.openmemeband.ui.theme.Omb
import java.time.LocalDate
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.roundToInt

/** The daily numbers goals are measured against; null where nothing was recorded. */
data class GoalInputs(
    val activeKcal: Int?,
    /** Minutes asleep in the night(s) that ended that day. */
    val sleepMin: Int?,
    val workouts: Int,
    val steps: Int?,
    val standingHours: Int?,
    /** Approximated from per-minute steps; see [TodayViewModel]. */
    val movingMin: Int?,
    val distanceM: Int?,
) {
    val hasData: Boolean
        get() = activeKcal != null || sleepMin != null || workouts > 0 || steps != null || standingHours != null || distanceM != null

    /** The day's value in [kind]'s unit (kcal, hours, sessions, steps, hours, minutes, km). */
    fun value(kind: GoalKind): Double = when (kind) {
        GoalKind.CALORIES -> (activeKcal ?: 0).toDouble()
        GoalKind.SLEEP -> (sleepMin ?: 0) / 60.0
        GoalKind.WORKOUT -> workouts.toDouble()
        GoalKind.STEPS -> (steps ?: 0).toDouble()
        GoalKind.STANDING -> (standingHours ?: 0).toDouble()
        GoalKind.MOVING -> (movingMin ?: 0).toDouble()
        GoalKind.DISTANCE -> (distanceM ?: 0) / 1000.0
    }

    /** Today's stored numbers topped up with the band's live counters. */
    fun withLive(live: RealtimeStats?): GoalInputs {
        if (live == null) return this
        return copy(
            activeKcal = listOfNotNull(activeKcal, live.calories).maxOrNull(),
            steps = listOfNotNull(steps, live.steps).maxOrNull(),
            standingHours = listOfNotNull(standingHours, live.standingHours).maxOrNull(),
        )
    }

    fun progress(goals: List<DailyGoal>): List<GoalProgress> = goals.map { GoalProgress(it, value(it.kind)) }

    companion object {
        val EMPTY = GoalInputs(null, null, 0, null, null, null, null)
    }
}

/** One goal on one day. */
data class GoalProgress(val goal: DailyGoal, val value: Double) {
    val met: Boolean get() = value >= goal.target
    val fraction: Float get() = (value / goal.target).toFloat().coerceIn(0f, 1f)
    val left: Double get() = (goal.target - value).coerceAtLeast(0.0)
}

/** A day of the week strip: its date and which goals were met. */
data class StripDay(val date: LocalDate, val inputs: GoalInputs)

@get:StringRes
val GoalKind.label: Int
    get() = when (this) {
        GoalKind.CALORIES -> R.string.today_goal_calories
        GoalKind.SLEEP -> R.string.today_goal_sleep
        GoalKind.WORKOUT -> R.string.today_goal_workout
        GoalKind.STEPS -> R.string.today_goal_steps
        GoalKind.STANDING -> R.string.today_goal_standing
        GoalKind.MOVING -> R.string.today_goal_moving
        GoalKind.DISTANCE -> R.string.today_goal_distance
    }

/** "kcal a day", "hours a night", … under the goal's name in the sheet. */
@get:StringRes
val GoalKind.unitLabel: Int
    get() = when (this) {
        GoalKind.CALORIES -> R.string.today_unit_calories
        GoalKind.SLEEP -> R.string.today_unit_sleep
        GoalKind.WORKOUT -> R.string.today_unit_workout
        GoalKind.STEPS -> R.string.today_unit_steps
        GoalKind.STANDING -> R.string.today_unit_standing
        GoalKind.MOVING -> R.string.today_unit_moving
        GoalKind.DISTANCE -> R.string.today_unit_distance
    }

@get:DrawableRes
val GoalKind.icon: Int
    get() = when (this) {
        GoalKind.CALORIES -> R.drawable.ic_local_fire
        GoalKind.SLEEP -> R.drawable.ic_bedtime
        GoalKind.WORKOUT -> R.drawable.ic_directions_run
        GoalKind.STEPS -> R.drawable.ic_directions_walk
        GoalKind.STANDING -> R.drawable.ic_accessibility
        GoalKind.MOVING -> R.drawable.ic_timer
        GoalKind.DISTANCE -> R.drawable.ic_straighten
    }

/** The container / content pair of the goal's icon disc in the sheet. */
@Composable
fun GoalKind.discColors(): Pair<Color, Color> {
    val c = Omb.colors
    return when (this) {
        GoalKind.CALORIES, GoalKind.MOVING -> c.roseContainer to c.onRoseContainer
        GoalKind.SLEEP, GoalKind.DISTANCE -> c.primaryContainer to c.onPrimaryContainer
        GoalKind.WORKOUT -> c.sunContainer to c.onSunContainer
        GoalKind.STEPS, GoalKind.STANDING -> c.mintContainer to c.onMintContainer
    }
}

/** The figure in a goal ring: "412", "7:24", "8,412", "4.2". */
fun GoalProgress.figure(): String = when (goal.kind) {
    GoalKind.SLEEP -> {
        val minutes = (value * 60).roundToInt()
        "%d:%02d".format(Locale.getDefault(), minutes / 60, minutes % 60)
    }
    GoalKind.DISTANCE -> "%.1f".format(Locale.getDefault(), value)
    else -> formatInt(value.toInt())
}

/** "of 600 kcal", "of 8 h", "of 1 session" under the figure. */
@Composable
fun goalOf(goal: DailyGoal): String {
    val t = goal.target
    return when (goal.kind) {
        GoalKind.CALORIES -> stringResource(R.string.today_of_kcal, formatInt(t))
        GoalKind.SLEEP -> stringResource(R.string.today_of_hours, t)
        GoalKind.WORKOUT -> pluralStringResource(R.plurals.today_of_sessions, t, t)
        GoalKind.STEPS -> stringResource(R.string.today_of_steps, formatInt(t))
        GoalKind.STANDING -> stringResource(R.string.today_of_hours, t)
        GoalKind.MOVING -> stringResource(R.string.today_of_minutes, t)
        GoalKind.DISTANCE -> stringResource(R.string.today_of_km, t)
    }
}

/**
 * The goal card's headline, built from progress: what's done, then what's left of the first goal
 * still open ("Workout done. 188 kcal left to burn."). Past days get a short tally instead.
 */
@Composable
fun goalHeadline(progress: List<GoalProgress>, isToday: Boolean, hasData: Boolean): String {
    if (progress.isEmpty()) return stringResource(R.string.today_headline_no_goals)
    if (!hasData) return stringResource(if (isToday) R.string.today_headline_nothing_yet else R.string.today_headline_no_data)
    val met = progress.filter { it.met }
    if (met.size == progress.size) return stringResource(R.string.today_headline_all_met)
    if (!isToday) return stringResource(R.string.today_headline_past, met.size, progress.size)
    val done = met.take(2).map { doneLine(it.goal.kind) }
    val open = progress.first { !it.met }
    return (done + leftLine(open)).joinToString(" ")
}

@Composable
private fun doneLine(kind: GoalKind): String = stringResource(
    when (kind) {
        GoalKind.CALORIES -> R.string.today_done_calories
        GoalKind.SLEEP -> R.string.today_done_sleep
        GoalKind.WORKOUT -> R.string.today_done_workout
        GoalKind.STEPS -> R.string.today_done_steps
        GoalKind.STANDING -> R.string.today_done_standing
        GoalKind.MOVING -> R.string.today_done_moving
        GoalKind.DISTANCE -> R.string.today_done_distance
    },
)

@Composable
private fun leftLine(p: GoalProgress): String {
    val left = p.left
    return when (p.goal.kind) {
        GoalKind.CALORIES -> stringResource(R.string.today_left_calories, formatInt(ceil(left).toInt()))
        GoalKind.SLEEP -> stringResource(R.string.today_left_sleep, formatMinutes((left * 60).roundToInt()))
        GoalKind.WORKOUT -> if (p.value == 0.0) {
            stringResource(R.string.today_left_workout_none)
        } else {
            pluralStringResource(R.plurals.today_left_workouts, ceil(left).toInt(), ceil(left).toInt())
        }
        GoalKind.STEPS -> stringResource(R.string.today_left_steps, formatInt(ceil(left).toInt()))
        GoalKind.STANDING -> pluralStringResource(R.plurals.today_left_standing, ceil(left).toInt(), ceil(left).toInt())
        GoalKind.MOVING -> stringResource(R.string.today_left_moving, ceil(left).toInt())
        GoalKind.DISTANCE -> stringResource(R.string.today_left_distance, "%.1f".format(LocalConfiguration.current.locales[0], left))
    }
}
