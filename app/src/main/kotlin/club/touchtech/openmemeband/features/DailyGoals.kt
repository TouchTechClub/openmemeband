package club.touchtech.openmemeband.features

/** The app's look: follow the system, or always light / dark. */
enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** What a daily goal counts, in the unit the goal is set in. */
enum class GoalKind(val step: Int, val min: Int, val max: Int) {
    /** Active kcal burnt. */
    CALORIES(step = 50, min = 50, max = 5_000),

    /** Hours slept (the night ending that morning). */
    SLEEP(step = 1, min = 4, max = 12),

    /** Workouts recorded that day. */
    WORKOUT(step = 1, min = 1, max = 10),
    STEPS(step = 500, min = 1_000, max = 50_000),
    STANDING(step = 1, min = 1, max = 16),

    /** Kilometres (metric) or miles (imperial). */
    DISTANCE(step = 1, min = 1, max = 50),
}

/** One goal: [target] is in [kind]'s unit (kcal, hours, sessions, steps, hours, km or mi). */
data class DailyGoal(val kind: GoalKind, val target: Int) {
    companion object {
        const val MAX = 3

        val DEFAULTS = listOf(DailyGoal(GoalKind.CALORIES, 600), DailyGoal(GoalKind.SLEEP, 8), DailyGoal(GoalKind.WORKOUT, 1))

        fun defaultTarget(kind: GoalKind, system: UnitSystem = UnitSystem.METRIC): Int = when (kind) {
            GoalKind.CALORIES -> 600
            GoalKind.SLEEP -> 8
            GoalKind.WORKOUT -> 1
            GoalKind.STEPS -> 8_000
            GoalKind.STANDING -> 12
            GoalKind.DISTANCE -> if (system == UnitSystem.IMPERIAL) 3 else 5
        }

        fun encode(goals: List<DailyGoal>): String = goals.joinToString(",") { "${it.kind.name}:${it.target}" }

        fun decode(raw: String): List<DailyGoal> = raw.split(',').mapNotNull { part ->
            val (k, v) = part.split(':').takeIf { it.size == 2 } ?: return@mapNotNull null
            val kind = runCatching { GoalKind.valueOf(k) }.getOrNull() ?: return@mapNotNull null
            DailyGoal(kind, v.toIntOrNull()?.coerceIn(kind.min, kind.max) ?: return@mapNotNull null)
        }.distinctBy { it.kind }.take(MAX)
    }
}
