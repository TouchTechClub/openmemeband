package club.touchtech.openmemeband.protocol.activity

import kotlin.math.abs

/**
 * How the heart rate came down in the hour after a workout, from what was measured only: nothing is
 * filled in between readings or carried on past the last one.
 *
 * The heart rate falls fast for a minute or two, then slowly, and can stay above its level from
 * before for up to an hour (Javorka et al. 2002, Braz J Med Biol Res 35:991). The drop after one
 * minute is the best studied (Cole et al. 1999, N Engl J Med 341:1351), but it needs readings every
 * second: half a minute off changes it by many beats. It also repeats less well than the drop after
 * five (Bosquet et al. 2008, Int J Sports Med 29:238). So one minute comes only from the band's own
 * recording, and the [points] start at three.
 */
public data class HrRecovery(
    /** (time, bpm): the end of the workout first, then every reading of the hour after it. */
    val readings: List<Pair<Long, Int>>,
    /** The heart rate at the set moments that have a reading close by, earliest first. */
    val points: List<Point>,
    /** Beats per minute lost in the first minute; only from a second-by-second recording. */
    val drop1Min: Int?,
    /** How far the heart rate had already come down in the workout's last minutes, when that was a lot. */
    val droppedBefore: Int?,
    /** Seconds after the workout when the heart rate had clearly gone up again and stayed there. */
    val roseAgainAfterS: Int?,
    /** Whether the wearer walked or ran on during the first minutes. */
    val keptMoving: Boolean,
    /** Seconds after the workout when the next one started, if that was within the hour. */
    val nextWorkoutAfterS: Int?,
) {
    public data class Point(val minutes: Int, val bpm: Int)

    /** One all-day minute, timed at its start. */
    public data class Minute(val time: Long, val bpm: Int?, val steps: Int?)

    val end: Long get() = readings.first().first
    val endHr: Int get() = readings.first().second

    /** Seconds from the end of the workout to the last reading. */
    val lastAfterS: Int get() = (readings.last().first - end).toInt()

    /** Whether some readings are too far apart to be joined by a line. */
    val hasGaps: Boolean get() = readings.zipWithNext().any { (a, b) -> b.first - a.first > MAX_GAP_S }

    /** The point that stands for the whole recovery: after five minutes, else the earliest there is. */
    val main: Point? get() = points.firstOrNull { it.minutes == MAIN_MINUTES } ?: points.firstOrNull()

    /** Beats per minute lost by [point]; negative when the heart rate rose. */
    public fun drop(point: Point): Int = endHr - point.bpm

    public companion object {
        /** How long after a workout readings count as its recovery. */
        public const val WINDOW_S: Long = 3600L

        /** How long before the end of a workout readings are needed. */
        public const val BEFORE_S: Long = 300L

        /** Readings further apart than this aren't joined. */
        public const val MAX_GAP_S: Long = 180L

        private const val MINUTE_S = 60L
        private const val MAIN_MINUTES = 5
        private const val EXACT_TOLERANCE_S = 5L

        /** The moments shown, in minutes, and how many seconds off a reading may be: more once the heart rate moves slowly. */
        private val MOMENTS = listOf(3 to 30L, 5 to 30L, 10 to 60L, 30 to 180L, 60 to 300L)

        /** A change that is more than ordinary up and down: about a typical first minute's drop. */
        private const val CLEAR_CHANGE_BPM = 20
        private const val RISE_LASTS_S = 90L

        private const val MOVING_WINDOW_S = 600L
        private const val MOVING_STEPS = 60
        private const val MOVING_MINUTES = 3

        /**
         * The recovery after a workout that ended at [end]. [workout] holds the workout's own readings
         * (time, bpm); [minutes] the all-day ones, each taken as the middle of its minute; [recording]
         * the band's second-by-second readings from after the workout ([HrRecoveryParser]), used for as
         * long as they last. Readings from [nextStart], the next workout, don't count. Null when nothing
         * was measured in the workout's last minute or in the hour after it.
         */
        public fun of(
            end: Long,
            nextStart: Long?,
            workout: List<Pair<Long, Int>>,
            minutes: List<Minute>,
            recording: List<Pair<Long, Int>> = emptyList(),
        ): HrRecovery? {
            val allDay = minutes.mapNotNull { m -> m.bpm?.let { m.time + MINUTE_S / 2 to it } }.sortedBy { it.first }
            val exact = recording.sortedBy { it.first }.takeIf { it.isNotEmpty() && abs(it.first().first - end) <= MINUTE_S }.orEmpty()
            val before = workout.ifEmpty { allDay }.filter { it.first in end - BEFORE_S..end }.sortedBy { it.first }
            val atEnd = exact.firstOrNull()
                ?: (before.lastOrNull() ?: allDay.lastOrNull { it.first <= end })?.takeIf { it.first >= end - MINUTE_S }?.let { end to it.second }
                ?: return null
            val (zero, endHr) = atEnd
            val stop = minOf(zero + WINDOW_S, nextStart?.minus(1) ?: Long.MAX_VALUE)
            val exactUntil = exact.lastOrNull()?.first ?: zero
            val after = (exact.drop(1) + allDay.filter { it.first > exactUntil }).filter { it.first in zero + 1..stop }
            if (after.isEmpty()) return null

            fun near(readings: List<Pair<Long, Int>>, afterMinutes: Int, tolerance: Long): Int? {
                val time = zero + afterMinutes * MINUTE_S
                return readings.minByOrNull { abs(it.first - time) }?.takeIf { abs(it.first - time) <= tolerance }?.second
            }
            return HrRecovery(
                readings = listOf(atEnd) + after,
                points = MOMENTS.mapNotNull { (m, tolerance) -> near(after, m, tolerance)?.let { Point(m, it) } },
                drop1Min = near(after.filter { it.first <= exactUntil }, 1, EXACT_TOLERANCE_S)?.let { endHr - it },
                droppedBefore = before.maxOfOrNull { it.second }?.minus(endHr)?.takeIf { it >= CLEAR_CHANGE_BPM },
                roseAgainAfterS = riseAt(after)?.minus(zero)?.toInt(),
                keptMoving = minutes.count { it.time in zero..<zero + MOVING_WINDOW_S && (it.steps ?: 0) >= MOVING_STEPS } >= MOVING_MINUTES,
                nextWorkoutAfterS = nextStart?.minus(zero)?.takeIf { it < WINDOW_S }?.toInt(),
            )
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
