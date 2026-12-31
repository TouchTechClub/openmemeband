package club.touchtech.openmemeband.health

import androidx.health.connect.client.records.CyclingPedalingCadenceRecord
import androidx.health.connect.client.records.ElevationGainedRecord
import androidx.health.connect.client.records.ExerciseLap
import androidx.health.connect.client.records.ExerciseSegment
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.SpeedRecord
import androidx.health.connect.client.records.StepsCadenceRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Length
import androidx.health.connect.client.units.Velocity
import club.touchtech.openmemeband.protocol.activity.WorkoutLaps
import club.touchtech.openmemeband.protocol.activity.WorkoutSample
import club.touchtech.openmemeband.protocol.activity.WorkoutSegment
import java.time.Instant
import java.time.ZoneOffset

/** The stored samples as the protocol module's lap and speed calculations take them. */
internal fun List<HealthStore.Sample>.toWorkoutSamples(): List<WorkoutSample> =
    map { WorkoutSample(it.time, it.hr, it.speed, it.cadence, it.alt, it.distance, it.power) }

/**
 * What Health Connect gets about one workout besides the session itself: second-by-second series, the
 * climb, laps and pauses. Everything is empty or null when the band didn't record it. Health Connect
 * refuses anything outside the session, so all of it is kept between [start] and [end].
 */
internal class WorkoutRecords(
    private val w: HealthStore.Workout,
    private val end: Long,
    samples: List<HealthStore.Sample>,
    private val segments: List<WorkoutSegment>,
    private val meta: (String) -> Metadata,
) {
    private val start = w.start
    private val zone: ZoneOffset = ZoneOffset.ofTotalSeconds(w.tz.coerceIn(-18 * 3600, 18 * 3600))
    private val inside = samples.filter { it.time in start until end }
    private val points = inside.toWorkoutSamples()

    /**
     * Splits a series into records of at most [SAMPLES_PER_RECORD] samples and builds each with
     * [record], which gets its start, its end (just after the last sample), its samples and its ID.
     */
    private fun <T, R> series(kind: String, samples: List<Pair<Long, T>>, record: (Instant, Instant, List<Pair<Instant, T>>, Metadata) -> R): List<R> =
        samples.chunked(SAMPLES_PER_RECORD).mapIndexed { i, part ->
            record(
                Instant.ofEpochSecond(part.first().first),
                Instant.ofEpochSecond(part.last().first + 1),
                part.map { (t, v) -> Instant.ofEpochSecond(t) to v },
                meta("workout-$kind-$start-$i"),
            )
        }

    fun heartRate(): List<HeartRateRecord> = series("hr", inside.mapNotNull { s -> s.hr?.takeIf { it in 1..300 }?.let { s.time to it } }) { from, to, part, meta ->
        HeartRateRecord(from, zone, to, zone, part.map { (t, v) -> HeartRateRecord.Sample(t, v.toLong()) }, meta)
    }

    /** Only for sports where distance means something. */
    fun speed(): List<SpeedRecord> {
        if (!Sports.of(w).distance) return emptyList()
        return series("speed", WorkoutLaps.speeds(points)) { from, to, part, meta ->
            SpeedRecord(from, zone, to, zone, part.map { (t, v) -> SpeedRecord.Sample(t, Velocity.metersPerSecond(v)) }, meta)
        }
    }

    private fun cadence() = inside.mapNotNull { s -> s.cadence?.takeIf { it in 1..MAX_CADENCE }?.let { s.time to it } }

    fun stepsCadence(): List<StepsCadenceRecord> {
        if (w.fileSubtype !in STEP_SUBTYPES) return emptyList()
        return series("steps-cadence", cadence()) { from, to, part, meta ->
            StepsCadenceRecord(from, zone, to, zone, part.map { (t, v) -> StepsCadenceRecord.Sample(t, v.toDouble()) }, meta)
        }
    }

    fun pedallingCadence(): List<CyclingPedalingCadenceRecord> {
        if (!Sports.cycling(w)) return emptyList()
        return series("cycling-cadence", cadence()) { from, to, part, meta ->
            CyclingPedalingCadenceRecord(from, zone, to, zone, part.map { (t, v) -> CyclingPedalingCadenceRecord.Sample(t, v.toDouble()) }, meta)
        }
    }

    fun elevationGained(): ElevationGainedRecord? {
        val climbed = w.ascentM?.takeIf { it > 0 } ?: return null
        return ElevationGainedRecord(
            Instant.ofEpochSecond(start), zone, Instant.ofEpochSecond(end), zone, Length.meters(climbed.toDouble()), meta("workout-climb-$start"),
        )
    }

    fun laps(): List<ExerciseLap> = ordered(WorkoutLaps.laps(segments, points).map { Triple(it.start, it.end, it.distanceM) }).map { (from, to, distance) ->
        ExerciseLap(Instant.ofEpochSecond(from), Instant.ofEpochSecond(to), distance?.takeIf { it in 0.0..1_000_000.0 }?.let(Length::meters))
    }

    fun pauses(): List<ExerciseSegment> = ordered(WorkoutLaps.pauses(segments).map { Triple(it.start, it.end, null) }).map { (from, to) ->
        ExerciseSegment(Instant.ofEpochSecond(from), Instant.ofEpochSecond(to), ExerciseSegment.EXERCISE_SEGMENT_TYPE_PAUSE)
    }

    /** [spans] cut to the session and to where the one before ends; those with nothing left are dropped. */
    private fun ordered(spans: List<Triple<Long, Long, Double?>>): List<Triple<Long, Long, Double?>> {
        val out = ArrayList<Triple<Long, Long, Double?>>()
        spans.sortedBy { it.first }.forEach { (from, to, distance) ->
            val a = maxOf(from, start, out.lastOrNull()?.second ?: start)
            val b = minOf(to, end)
            if (b > a) out += Triple(a, b, distance)
        }
        return out
    }

    companion object {
        /** Half an hour at one a second, to keep each record well below Health Connect's size limit. */
        const val SAMPLES_PER_RECORD = 1800
        private const val MAX_CADENCE = 10_000

        /** File families whose cadence is steps a minute: treadmill, elliptical, outdoor on foot. */
        private val STEP_SUBTYPES = setOf(3, 11, 22)
    }
}
