package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WorkoutLapsTest {
    private fun seg(start: Long, end: Long, type: Int? = 127, endsLap: Boolean? = false, distance: Int? = null) =
        WorkoutSegment(start, end, type, endsLap, distance)

    /** A sample a second over each range, [hr] bpm, 3 m a second. */
    private fun samples(vararg ranges: LongRange, hr: Int = 120): List<WorkoutSample> {
        var metres = 0.0
        return ranges.flatMap { r ->
            r.map { t ->
                metres += 3
                WorkoutSample(t, hr, null, null, null, metres)
            }
        }
    }

    @Test
    fun `no segments, or a single one, give nothing`() {
        assertEquals(emptyList(), WorkoutLaps.laps(emptyList(), emptyList()))
        assertEquals(emptyList(), WorkoutLaps.pauses(emptyList()))
        assertEquals(emptyList(), WorkoutLaps.laps(listOf(seg(0, 600)), emptyList()))
        assertEquals(emptyList(), WorkoutLaps.pauses(listOf(seg(0, 600))))
    }

    @Test
    fun `a paused workout has pauses but no laps`() {
        val segments = listOf(seg(0, 600), seg(700, 900), seg(903, 1000))
        assertEquals(listOf(WorkoutPause(600, 700), WorkoutPause(900, 903)), WorkoutLaps.pauses(segments))
        assertEquals(listOf(100, 3), WorkoutLaps.pauses(segments).map { it.seconds })
        assertEquals(emptyList(), WorkoutLaps.laps(segments, emptyList()))
    }

    @Test
    fun `small gaps are only pauses when the band says so`() {
        // The end of a lap, and a version without the flag: a few lost seconds are not a pause, a minute is.
        assertEquals(emptyList(), WorkoutLaps.pauses(listOf(seg(0, 10, 33, true), seg(13, 20, 33, true))))
        assertEquals(emptyList(), WorkoutLaps.pauses(listOf(seg(0, 10, null, null), seg(14, 20, null, null))))
        assertEquals(listOf(WorkoutPause(10, 70)), WorkoutLaps.pauses(listOf(seg(0, 10, null, null), seg(70, 80, null, null))))
        assertEquals(emptyList(), WorkoutLaps.pauses(listOf(seg(0, 10), seg(11, 20))))
    }

    @Test
    fun `a pause inside a lap stays inside it`() {
        // Lap 1 in one piece, lap 2 paused for a minute, then the rest of the workout.
        val segments = listOf(seg(0, 100, 33, true, 310), seg(100, 150, 127, false, 150), seg(210, 260, 33, true, 300), seg(260, 280))
        val laps = WorkoutLaps.laps(segments, samples(0L until 100, 100L until 150, 210L until 280))
        assertEquals(listOf(0L to 100L, 100L to 260L, 260L to 280L), laps.map { it.start to it.end })
        assertEquals(listOf(100, 100, 20), laps.map { it.activeS })
        // One piece: the band's figure. Two pieces: added up from the records.
        assertEquals(listOf<Double?>(310.0, 300.0, 60.0), laps.map { it.distanceM })
        assertEquals(listOf(LapKind.LAP, LapKind.LAP, LapKind.LAP), laps.map { it.kind })
        assertEquals(listOf<Int?>(120, 120, 120), laps.map { it.avgHr })
    }

    @Test
    fun `interval phases are named and split`() {
        val segments = listOf(seg(0, 60, 0, true), seg(60, 120, 1, true), seg(120, 150, 2, false), seg(200, 260, 1, true), seg(260, 300, 3, false))
        val laps = WorkoutLaps.laps(segments, emptyList())
        assertEquals(listOf(LapKind.WARM_UP, LapKind.TRAINING, LapKind.REST, LapKind.TRAINING, LapKind.COOL_DOWN), laps.map { it.kind })
        assertNull(laps[0].avgHr)
        assertNull(laps[0].distanceM)
    }

    @Test
    fun `speed comes from the band, or else from distance`() {
        val own = listOf(WorkoutSample(1, null, 4.0, null, null, 4.0), WorkoutSample(2, null, null, null, null, 8.0))
        assertEquals(listOf(1L to 4.0), WorkoutLaps.speeds(own))
        // 3 m/s with a pause: averaged over ten seconds, starting again after the pause.
        val speeds = WorkoutLaps.speeds(samples(0L..25L, 100L..112L))
        assertEquals(listOf(10L to 3.0, 20L to 3.0, 110L to 3.0), speeds)
        assertEquals(emptyList(), WorkoutLaps.speeds(listOf(WorkoutSample(1, 100, null, null, null, null))))
    }
}
