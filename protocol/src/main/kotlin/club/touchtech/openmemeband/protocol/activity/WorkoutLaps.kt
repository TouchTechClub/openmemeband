package club.touchtech.openmemeband.protocol.activity

/** What a lap was: a plain lap, or a phase of an interval workout or running plan. */
public enum class LapKind { LAP, WARM_UP, TRAINING, REST, COOL_DOWN, RUN, WALK }

/** One lap or interval. Pauses inside it count towards [end] but not [activeS]. */
public data class WorkoutLap(
    val kind: LapKind,
    val start: Long,
    val end: Long,
    val activeS: Int,
    val distanceM: Double?,
    val avgHr: Int?,
    val floors: Int?,
)

public data class WorkoutPause(val start: Long, val end: Long) {
    val seconds: Int get() = (end - start).toInt()
}

/** Laps, pauses and speed worked out from a workout's details (spec-activity-sleep-workouts.md §4.1). */
public object WorkoutLaps {
    internal const val TYPE_TRAINING = 1
    internal const val TYPE_REST = 2
    private const val TYPE_NORMAL = 127

    /** A gap longer than this is a pause whatever the segment says; shorter ones are lost records. */
    private const val CLEAR_GAP_S = 5
    private const val MIN_PAUSE_S = 2

    /** Speed worked out from distance is averaged over this long: single seconds are too coarse. */
    private const val SPEED_WINDOW_S = 10

    /** The breaks between segments, oldest first. */
    public fun pauses(segments: List<WorkoutSegment>): List<WorkoutPause> = segments.sortedBy { it.start }.zipWithNext().mapNotNull { (a, b) ->
        val gap = b.start - a.end
        val paused = gap > CLEAR_GAP_S || (gap >= MIN_PAUSE_S && a.endsLap == false)
        if (paused) WorkoutPause(a.end, b.start) else null
    }

    /**
     * The laps or intervals, oldest first; empty when the workout wasn't split into at least two.
     * A pause doesn't end a lap: the segments around it are one lap.
     */
    public fun laps(segments: List<WorkoutSegment>, samples: List<WorkoutSample>): List<WorkoutLap> {
        val groups = ArrayList<List<WorkoutSegment>>()
        var open = ArrayList<WorkoutSegment>()
        fun close() {
            if (open.any { it.end > it.start }) groups += open
            open = ArrayList()
        }
        for (s in segments.sortedBy { it.start }) {
            val before = open.lastOrNull()?.type
            // Two different phases are two laps even if a pause fell exactly between them.
            if (before != null && s.type != null && before != s.type && before != TYPE_NORMAL && s.type != TYPE_NORMAL) close()
            open += s
            if (s.endsLap == true) close()
        }
        close()
        if (groups.size < 2) return emptyList()
        val sorted = samples.sortedBy { it.time }
        return groups.map { lap(it, sorted) }
    }

    private fun lap(parts: List<WorkoutSegment>, samples: List<WorkoutSample>): WorkoutLap {
        val start = parts.first().start
        val end = parts.last().end
        val inside = samples.filter { it.time in start until end }
        val hr = inside.mapNotNull { it.heartRate }
        // The header's distance is the band's own figure, but in a lap broken by a pause it isn't clear
        // whether it covers the whole lap, so then the records are added up instead.
        val header = parts.singleOrNull()?.distanceM?.toDouble()
        return WorkoutLap(
            kind = kind(parts.last().type),
            start = start,
            end = end,
            activeS = parts.sumOf { it.end - it.start }.toInt(),
            distanceM = header ?: covered(samples, start, end),
            avgHr = if (hr.isEmpty()) null else Math.round(hr.average()).toInt(),
            floors = parts.singleOrNull()?.floors,
        )
    }

    /** Metres covered in [start, end) from the running distance on the samples. */
    private fun covered(samples: List<WorkoutSample>, start: Long, end: Long): Double? {
        val last = samples.lastOrNull { it.time in start until end && it.distanceM != null }?.distanceM ?: return null
        val before = samples.lastOrNull { it.time < start && it.distanceM != null }?.distanceM ?: 0.0
        return (last - before).takeIf { it > 0 }
    }

    private fun kind(type: Int?): LapKind = when (type) {
        0 -> LapKind.WARM_UP
        TYPE_TRAINING -> LapKind.TRAINING
        TYPE_REST, 12 -> LapKind.REST
        3 -> LapKind.COOL_DOWN
        4, 11 -> LapKind.WALK
        5, 6, 7, 9, 10 -> LapKind.RUN
        else -> LapKind.LAP
    }

    /**
     * Speed in m/s over the workout, as (time, speed). The band's own readings when it has any, else
     * averages worked out from the distance in each second. Never spans a pause.
     */
    public fun speeds(samples: List<WorkoutSample>): List<Pair<Long, Double>> {
        val own = samples.mapNotNull { s -> s.speed?.let { s.time to it } }
        if (own.isNotEmpty()) return own
        val out = ArrayList<Pair<Long, Double>>()
        var from: WorkoutSample? = null
        var previous: WorkoutSample? = null
        for (s in samples) {
            val distance = s.distanceM ?: continue
            val last = previous
            if (last == null || s.time - last.time > CLEAR_GAP_S) from = s
            previous = s
            val anchor = from ?: continue
            val seconds = s.time - anchor.time
            if (seconds >= SPEED_WINDOW_S) {
                out += s.time to ((distance - anchor.distanceM!!) / seconds).coerceAtLeast(0.0)
                from = s
            }
        }
        return out
    }
}
