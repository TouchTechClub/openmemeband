package club.touchtech.openmemeband.protocol.activity

import kotlin.math.abs

/**
 * How far the heart rate fell after a workout: at the end, and one and two minutes later. At least
 * one of the later two is there.
 */
public data class HrRecovery(
    val endHr: Int,
    val after1Min: Int?,
    val after2Min: Int?,
    /** From the band's own second-by-second recording, not from readings about a minute apart. */
    val exact: Boolean,
) {
    /** Beats per minute lost in the first minute; negative when the heart rate rose. */
    val drop1Min: Int? get() = after1Min?.let { endHr - it }
    val drop2Min: Int? get() = after2Min?.let { endHr - it }

    public companion object {
        private const val MINUTE_S = 60L

        /** How far a reading may be from the moment it stands for. */
        private const val EXACT_TOLERANCE_S = 5L
        private const val MINUTE_TOLERANCE_S = 30L

        /** From the band's recording of the minutes after a workout ([HrRecoveryParser]). */
        public fun fromRecording(readings: List<Pair<Long, Int>>): HrRecovery? {
            val (start, endHr) = readings.minByOrNull { it.first } ?: return null
            return build(endHr, start, readings, EXACT_TOLERANCE_S, exact = true)
        }

        /**
         * From ordinary readings, for a workout that ended at [end]. [workout] holds the workout's own
         * readings (time, bpm); [minutes] the all-day ones, each timed at the start of the minute it
         * covers and so taken as its middle. Readings from [nextStart], the next workout, don't count:
         * the heart rate is no longer recovering. Null when nothing was measured at the end or after it.
         */
        public fun fromReadings(end: Long, nextStart: Long?, workout: List<Pair<Long, Int>>, minutes: List<Pair<Long, Int>>): HrRecovery? {
            val allDay = minutes.map { (time, bpm) -> time + MINUTE_S / 2 to bpm }
            fun last(readings: List<Pair<Long, Int>>) = readings.filter { it.first in end - MINUTE_S..end }.maxByOrNull { it.first }?.second
            val endHr = last(workout) ?: last(allDay) ?: return null
            val after = allDay.filter { it.first > end && (nextStart == null || it.first < nextStart) }
            return build(endHr, end, after, MINUTE_TOLERANCE_S, exact = false)
        }

        private fun build(endHr: Int, end: Long, readings: List<Pair<Long, Int>>, tolerance: Long, exact: Boolean): HrRecovery? {
            fun at(time: Long) = readings.filter { abs(it.first - time) <= tolerance }.minByOrNull { abs(it.first - time) }?.second
            val one = at(end + MINUTE_S)
            val two = at(end + 2 * MINUTE_S)
            return if (one == null && two == null) null else HrRecovery(endHr, one, two, exact)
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
