package club.touchtech.openmemeband.health

import androidx.health.connect.client.records.ExerciseSegment
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import club.touchtech.openmemeband.protocol.activity.WorkoutSegment
import java.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WorkoutRecordsTest {
    private val start = 1_795_246_200L

    private fun workout(sport: Int, subtype: Int, seconds: Int, ascent: Int? = null) = HealthStore.Workout(
        start = start, end = start + seconds, tz = 3600, sport = sport, fileSubtype = subtype, durationS = seconds, distanceM = null, kcal = null,
        avgHr = null, maxHr = null, minHr = null, steps = null, avgPaceS = null, avgCadence = null, ascentM = ascent, descentM = null, load = null, effect = null,
    )

    private fun records(w: HealthStore.Workout, samples: List<HealthStore.Sample> = emptyList(), segments: List<WorkoutSegment> = emptyList()) =
        WorkoutRecords(w, w.end, samples, segments) { Metadata.autoRecorded(Device(Device.TYPE_FITNESS_BAND), "omb-$it", 1) }

    @Test
    fun `a long workout is split into records with their own ids`() {
        // Two samples outside the workout are left out.
        val samples = (-1L..4000L).map { HealthStore.Sample(start + it, 120, 5.0, 80) }
        val r = records(workout(6, 23, 4000), samples)
        val hr = r.heartRate()
        assertEquals(listOf(1800, 1800, 400), hr.map { it.samples.size })
        assertEquals(listOf("omb-workout-hr-$start-0", "omb-workout-hr-$start-1", "omb-workout-hr-$start-2"), hr.map { it.metadata.clientRecordId })
        assertEquals(Instant.ofEpochSecond(start), hr.first().startTime)
        assertEquals(Instant.ofEpochSecond(start + 4000), hr.last().endTime)
        assertEquals(4000, r.speed().sumOf { it.samples.size })
    }

    @Test
    fun `cadence is steps on foot and pedal turns on a bike`() {
        val samples = (0L..9L).map { HealthStore.Sample(start + it, null, null, 80) }
        val ride = records(workout(6, 23, 10), samples)
        assertEquals(10, ride.pedallingCadence().single().samples.size)
        assertTrue(ride.stepsCadence().isEmpty())
        val run = records(workout(1, 22, 10), samples)
        assertEquals(10, run.stepsCadence().single().samples.size)
        assertTrue(run.pedallingCadence().isEmpty())
    }

    @Test
    fun `a workout without details gives nothing`() {
        val r = records(workout(308, 8, 600))
        assertTrue(r.heartRate().isEmpty() && r.speed().isEmpty() && r.stepsCadence().isEmpty() && r.pedallingCadence().isEmpty())
        assertTrue(r.laps().isEmpty() && r.pauses().isEmpty())
        assertNull(r.elevationGained())
    }

    @Test
    fun `climb covers the whole workout`() {
        val climb = records(workout(1, 22, 600, ascent = 42)).elevationGained()!!
        assertEquals(42.0, climb.elevation.inMeters, 1e-6)
        assertEquals(Instant.ofEpochSecond(start + 600), climb.endTime)
    }

    @Test
    fun `laps and pauses stay inside the workout`() {
        // The last segment runs past the summary's end time.
        val segments = listOf(
            WorkoutSegment(start, start + 100, 33, true, 400),
            WorkoutSegment(start + 160, start + 260, 33, true),
            WorkoutSegment(start + 260, start + 330, 127, false),
        )
        val r = records(workout(1, 22, 300), segments = segments)
        val laps = r.laps()
        assertEquals(listOf(0L to 100L, 160L to 260L, 260L to 300L), laps.map { it.startTime.epochSecond - start to it.endTime.epochSecond - start })
        assertEquals(400.0, laps.first().length!!.inMeters, 1e-6)
        val pause = r.pauses().single()
        assertEquals(100L to 160L, pause.startTime.epochSecond - start to pause.endTime.epochSecond - start)
        assertEquals(ExerciseSegment.EXERCISE_SEGMENT_TYPE_PAUSE, pause.segmentType)
    }

    @Test
    fun `inserts are split by count and by size`() {
        val weights = listOf(1, 1, 1, 5, 9, 20, 1)
        assertEquals(listOf(listOf(1, 1), listOf(1, 5), listOf(9), listOf(20), listOf(1)), HealthConnectExport.batches(weights, maxItems = 2, maxWeight = 10) { it })
        assertTrue(HealthConnectExport.batches(emptyList<Int>(), 2, 10) { it }.isEmpty())
    }
}
