package club.touchtech.openmemeband.ui.today

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.DailyGoal
import club.touchtech.openmemeband.features.GoalKind
import club.touchtech.openmemeband.features.UnitSystem
import club.touchtech.openmemeband.features.Units
import club.touchtech.openmemeband.protocol.activity.DailyTotals
import club.touchtech.openmemeband.protocol.activity.RealtimeStats
import club.touchtech.openmemeband.ui.LocalUnits
import club.touchtech.openmemeband.ui.theme.Omb
import java.text.NumberFormat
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
    val distanceM: Int?,
    /** Resolved steps & active-calorie context used when overlaying live counters. */
    val activity: DailyTotals.DailyActivity = DailyTotals.DailyActivity(steps, activeKcal),
) {
    val hasData: Boolean
        get() = activeKcal != null || sleepMin != null || workouts > 0 || steps != null || standingHours != null || distanceM != null

    /** The day's value in [kind]'s unit (kcal, hours, sessions, steps, hours, km or mi). */
    fun value(kind: GoalKind, system: UnitSystem = UnitSystem.METRIC): Double = when (kind) {
        GoalKind.CALORIES -> (activeKcal ?: 0).toDouble()
        GoalKind.SLEEP -> (sleepMin ?: 0) / 60.0
        GoalKind.WORKOUT -> workouts.toDouble()
        GoalKind.STEPS -> (steps ?: 0).toDouble()
        GoalKind.STANDING -> (standingHours ?: 0).toDouble()
        GoalKind.DISTANCE -> Units.metresToDistance((distanceM ?: 0).toDouble(), system)
    }

    /** Today's stored numbers topped up with the band's live counters. */
    fun withLive(live: RealtimeStats?): GoalInputs {
        if (live == null) return this
        val liveActivity = activity.withLive(live)
        return copy(
            activeKcal = liveActivity.activeKcal,
            steps = liveActivity.steps,
            standingHours = listOfNotNull(standingHours, live.standingHours).maxOrNull(),
            activity = liveActivity,
        )
    }

    fun progress(
        goals: List<DailyGoal>,
        displaySystem: UnitSystem = UnitSystem.METRIC,
        distanceGoalUnit: UnitSystem = displaySystem,
    ): List<GoalProgress> = goals.map { goal ->
        if (goal.kind == GoalKind.DISTANCE) {
            val goalMetres = Units.distanceGoalMetres(goal.target, distanceGoalUnit)
            val met = (distanceM ?: 0) >= goalMetres
            val targetInDisplay = Units.distanceGoalTarget(goal.target, distanceGoalUnit, displaySystem)
            val valueInDisplay = Units.metresToDistance((distanceM ?: 0).toDouble(), displaySystem)
            GoalProgress(goal, valueInDisplay, targetInDisplay, met)
        } else {
            val v = value(goal.kind, displaySystem)
            GoalProgress(goal, v, goal.target.toDouble(), v >= goal.target)
        }
    }

    companion object {
        val EMPTY = GoalInputs(null, null, 0, null, null, null)
    }
}

/** One goal on one day. */
data class GoalProgress(
    val goal: DailyGoal,
    val value: Double,
    val targetValue: Double = goal.target.toDouble(),
    val met: Boolean = value >= targetValue,
) {
    val fraction: Float get() = if (met) 1f else (value / targetValue).toFloat().coerceIn(0f, 1f)
    val left: Double get() = if (met) 0.0 else (targetValue - value).coerceAtLeast(0.0)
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
        GoalKind.DISTANCE -> R.string.today_goal_distance
    }

/** "kcal a day", "hours a night", … under the goal's name in the sheet. */
@StringRes
fun GoalKind.unitLabel(system: UnitSystem = UnitSystem.METRIC): Int = when (this) {
    GoalKind.CALORIES -> R.string.today_unit_calories
    GoalKind.SLEEP -> R.string.today_unit_sleep
    GoalKind.WORKOUT -> R.string.today_unit_workout
    GoalKind.STEPS -> R.string.today_unit_steps
    GoalKind.STANDING -> R.string.today_unit_standing
    GoalKind.DISTANCE -> if (system == UnitSystem.IMPERIAL) R.string.today_unit_distance_mi else R.string.today_unit_distance
}

@get:DrawableRes
val GoalKind.icon: Int
    get() = when (this) {
        GoalKind.CALORIES -> R.drawable.ic_local_fire
        GoalKind.SLEEP -> R.drawable.ic_bedtime
        GoalKind.WORKOUT -> R.drawable.ic_directions_run
        GoalKind.STEPS -> R.drawable.ic_directions_walk
        GoalKind.STANDING -> R.drawable.ic_accessibility
        GoalKind.DISTANCE -> R.drawable.ic_straighten
    }

/** The container / content pair of the goal's icon disc in the sheet. */
@Composable
fun GoalKind.discColors(): Pair<Color, Color> {
    val c = Omb.colors
    return when (this) {
        GoalKind.CALORIES -> c.roseContainer to c.onRoseContainer
        GoalKind.SLEEP, GoalKind.DISTANCE -> c.primaryContainer to c.onPrimaryContainer
        GoalKind.WORKOUT -> c.sunContainer to c.onSunContainer
        GoalKind.STEPS, GoalKind.STANDING -> c.mintContainer to c.onMintContainer
    }
}

/** The figure in a goal ring: "412", "7:24", "8,412", "4.2". */
fun GoalProgress.figure(locale: Locale = Locale.getDefault()): String = when (goal.kind) {
    GoalKind.SLEEP -> {
        val minutes = (value * 60).roundToInt()
        "%d:%02d".format(locale, minutes / 60, minutes % 60)
    }
    GoalKind.DISTANCE -> "%.1f".format(locale, value)
    else -> NumberFormat.getIntegerInstance(locale).format(value.toInt())
}

/** "of 600 kcal", "of 8 h", "of 1 session" under the figure. */
@Composable
fun goalOf(
    goal: DailyGoal,
    distanceGoalUnit: UnitSystem = LocalUnits.current.system,
    displaySystem: UnitSystem = LocalUnits.current.system,
): String {
    val t = goal.target
    val locale = LocalConfiguration.current.locales[0]
    return when (goal.kind) {
        GoalKind.CALORIES -> stringResource(R.string.today_of_kcal, formatInt(t))
        GoalKind.SLEEP -> stringResource(R.string.today_of_hours, t)
        GoalKind.WORKOUT -> pluralStringResource(R.plurals.today_of_sessions, t, t)
        GoalKind.STEPS -> stringResource(R.string.today_of_steps, formatInt(t))
        GoalKind.STANDING -> stringResource(R.string.today_of_hours, t)
        GoalKind.DISTANCE -> stringResource(
            if (displaySystem == UnitSystem.IMPERIAL) R.string.today_of_mi else R.string.today_of_km,
            Units.formatDistanceGoal(t, distanceGoalUnit, displaySystem, locale),
        )
    }
}

/**
 * The goal card's headline, built from progress: what's done, then what's left of the first goal
 * still open ("Workout done. 188 kcal left to burn."). Past days get a short tally instead.
 */
@Composable
fun goalHeadline(progress: List<GoalProgress>, isToday: Boolean, hasData: Boolean, system: UnitSystem = LocalUnits.current.system): String {
    if (progress.isEmpty()) return stringResource(R.string.today_headline_no_goals)
    if (!hasData) return stringResource(if (isToday) R.string.today_headline_nothing_yet else R.string.today_headline_no_data)
    val met = progress.filter { it.met }
    if (met.size == progress.size) return stringResource(R.string.today_headline_all_met)
    if (!isToday) return stringResource(R.string.today_headline_past, met.size, progress.size)
    val done = met.take(2).map { doneLine(it.goal.kind) }
    val open = progress.first { !it.met }
    return (done + leftLine(open, system)).joinToString(" ")
}

@Composable
private fun doneLine(kind: GoalKind): String = stringResource(
    when (kind) {
        GoalKind.CALORIES -> R.string.today_done_calories
        GoalKind.SLEEP -> R.string.today_done_sleep
        GoalKind.WORKOUT -> R.string.today_done_workout
        GoalKind.STEPS -> R.string.today_done_steps
        GoalKind.STANDING -> R.string.today_done_standing
        GoalKind.DISTANCE -> R.string.today_done_distance
    },
)

@Composable
private fun leftLine(p: GoalProgress, system: UnitSystem): String {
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
        GoalKind.DISTANCE -> stringResource(
            if (system == UnitSystem.IMPERIAL) R.string.today_left_distance_mi else R.string.today_left_distance,
            "%.1f".format(LocalConfiguration.current.locales[0], left),
        )
    }
}
