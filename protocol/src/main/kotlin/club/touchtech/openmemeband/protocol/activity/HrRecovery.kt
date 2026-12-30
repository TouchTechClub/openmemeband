package club.touchtech.openmemeband.protocol.activity

import kotlin.math.abs

/**
 * How the heart rate came down after a workout, at a few set moments of the hour after it. Only what
 * was measured counts: a moment without a reading close by is left out.
 *
 * The drop after one minute is the best studied (Cole et al. 1999, N Engl J Med 341:1351), but it
 * needs readings every second: half a minute off changes it by many beats. It also repeats less well
 * than the drop after five (Bosquet et al. 2008, Int J Sports Med 29:238). So the [points] start at five.
 */
public data class HrRecovery(
    /** The heart rate at the end of the workout. */
    val endHr: Int,
    /** The heart rate at up to [MAX_POINTS] later moments, earliest first; never empty. */
    val points: List<Point>,
    /** What most changes how to read the numbers, if anything does. */
    val note: Note?,
) {
    public data class Point(val minutes: Int, val bpm: Int)

    /** One all-day minute, timed at its start. */
    public data class Minute(val time: Long, val bpm: Int?, val steps: Int?)

    /** Most useful first: only the first that applies is given. */
    public enum class Note {
        /** The wearer walked or ran on during the first minutes. */
        KEPT_MOVING,

        /** The heart rate had already come down a lot in the workout's last minutes. */
        COOLED_DOWN,

        /** The heart rate clearly went up again, and stayed there, before the last point. */
        ROSE_AGAIN,

        /** The next workout started before every point was reached. */
        NEXT_WORKOUT,

        /** The workout ended so close to the resting heart rate that a small drop is all there can be. */
        EASY_FINISH,
    }

    /** The point that stands for the whole recovery: after five minutes, else the earliest there is. */
    val main: Point get() = points.first()

    /** Beats per minute lost by [main]; null when the heart rate hadn't dropped by then. */
    val drop: Int? get() = (endHr - main.bpm).takeIf { it > 0 }

    public companion object {
        /** How long after a workout readings count as its recovery. */
        public const val WINDOW_S: Long = 3600L

        /** How long before the end of a workout readings are needed. */
        public const val BEFORE_S: Long = 300L

        public const val MAX_POINTS: Int = 3

        private const val MINUTE_S = 60L

        /**
         * The moments shown, in minutes, and how many seconds off a reading may be: more once the
         * heart rate moves slowly. The last one only fills in for a missing earlier one.
         */
        private val MOMENTS = listOf(5 to 30L, 10 to 60L, 30 to 180L, 60 to 300L)

        /** A change that is more than ordinary up and down: about a typical first minute's drop. */
        private const val CLEAR_CHANGE_BPM = 20
        private const val RISE_LASTS_S = 90L

        private const val MOVING_WINDOW_S = 600L
        private const val MOVING_STEPS = 60
        private const val MOVING_MINUTES = 3

        /** Less than this above resting at the end of a workout is an easy finish. */
        private const val EASY_END_BPM = 30

        /**
         * The recovery after a workout that ended at [end]. [workout] holds the workout's own readings
         * (time, bpm); [minutes] the all-day ones, each taken as the middle of its minute; [recording]
         * the band's second-by-second readings from after the workout ([HrRecoveryParser]), used for as
         * long as they last. Readings from [nextStart], the next workout, don't count. [restingHr] is
         * only needed for [Note.EASY_FINISH]. Null when nothing was measured in the workout's last
         * minute or at any of the set moments after it.
         */
        public fun of(
            end: Long,
            nextStart: Long?,
            workout: List<Pair<Long, Int>>,
            minutes: List<Minute>,
            recording: List<Pair<Long, Int>> = emptyList(),
            restingHr: Int? = null,
        ): HrRecovery? {
            val allDay = minutes.mapNotNull { m -> m.bpm?.let { m.time + MINUTE_S / 2 to it } }.sortedBy { it.first }
            val exact = recording.sortedBy { it.first }.takeIf { it.isNotEmpty() && abs(it.first().first - end) <= MINUTE_S }.orEmpty()
            val before = workout.ifEmpty { allDay }.filter { it.first in end - BEFORE_S..end }.sortedBy { it.first }
            val (zero, endHr) = exact.firstOrNull()
                ?: (before.lastOrNull() ?: allDay.lastOrNull { it.first <= end })?.takeIf { it.first >= end - MINUTE_S }?.let { end to it.second }
                ?: return null
            val stop = minOf(zero + WINDOW_S, nextStart?.minus(1) ?: Long.MAX_VALUE)
            val exactUntil = exact.lastOrNull()?.first ?: zero
            val after = (exact.drop(1) + allDay.filter { it.first > exactUntil }).filter { it.first in zero + 1..stop }
            val points = MOMENTS.mapNotNull { (m, tolerance) ->
                val time = zero + m * MINUTE_S
                after.minByOrNull { abs(it.first - time) }?.takeIf { abs(it.first - time) <= tolerance }?.let { Point(m, it.second) }
            }.take(MAX_POINTS)
            if (points.isEmpty()) return null

            val lastPoint = zero + points.last().minutes * MINUTE_S
            val note = when {
                minutes.count { it.time in zero..<zero + MOVING_WINDOW_S && (it.steps ?: 0) >= MOVING_STEPS } >= MOVING_MINUTES -> Note.KEPT_MOVING
                before.any { it.second - endHr >= CLEAR_CHANGE_BPM } -> Note.COOLED_DOWN
                riseAt(after)?.let { it <= lastPoint } == true -> Note.ROSE_AGAIN
                points.size < MAX_POINTS && nextStart != null && nextStart < zero + WINDOW_S -> Note.NEXT_WORKOUT
                restingHr != null && endHr - restingHr < EASY_END_BPM -> Note.EASY_FINISH
                else -> null
            }
            return HrRecovery(endHr, points, note)
        }

        /** When the heart rate was first well above its lowest so far and still was in the readings right after. */
        private fun riseAt(readings: List<Pair<Long, Int>>): Long? {
            var low = Int.MAX_VALUE
            readings.forEachIndexed { i, (time, bpm) ->
                low = minOf(low, bpm)
                if (bpm - low < CLEAR_CHANGE_BPM) return@forEachIndexed
                val next = readings.drop(i + 1).takeWhile { it.first <= time + RISE_LASTS_S }
                // Several readings within seconds don't show that it lasted.
                val lasted = next.isNotEmpty() && next.last().first - time >= RISE_LASTS_S / 2
                if (lasted && next.all { it.second - low >= CLEAR_CHANGE_BPM }) return time
            }
            return null
        }
    }
}

/** The heart-rate recovery file (sport detail type 3): docs/protocol/spec-activity-sleep-workouts.md §5a. */
public object HrRecoveryParser {
    public fun supports(version: Int): Boolean = version == 1

    /** The heart rate after the workout, as (time, bpm), one reading a second. */
    public fun parse(file: ActivityFile): Parsed<List<Pair<Long, Int>>>? {
        val v = file.id.version
        val r = Reader(file.payload)
        if (!supports(v) || r.remaining < 8) return null
        val start = r.u32()
        // The band's own recovery rate and ratio: what they are measured over isn't known, so they aren't used.
        r.skip(2)
        val count = r.u16()
        val whole = minOf(count, r.remaining)
        val readings = (0 until whole).mapNotNull { i -> r.u8().takeIf { it in 1..254 }?.let { start + i to it } }
        val notes = buildList {
            if (whole < count) add("HR recovery v$v: cut short, ${count - whole} readings missing")
            if (r.remaining > 0) add("HR recovery v$v: ${r.remaining} trailing bytes")
        }
        return Parsed(readings, notes)
    }
}
