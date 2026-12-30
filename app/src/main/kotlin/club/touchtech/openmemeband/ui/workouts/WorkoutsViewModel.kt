package club.touchtech.openmemeband.ui.workouts

import android.app.Application
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.lifecycle.AndroidViewModel
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.UnitSystem
import club.touchtech.openmemeband.features.Units
import club.touchtech.openmemeband.health.HealthConnectExport
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.Sports
import club.touchtech.openmemeband.health.WorkoutRecovery
import club.touchtech.openmemeband.health.toWorkoutSamples
import club.touchtech.openmemeband.protocol.activity.HrRecovery
import club.touchtech.openmemeband.protocol.activity.WorkoutLap
import club.touchtech.openmemeband.protocol.activity.WorkoutLaps
import club.touchtech.openmemeband.protocol.activity.WorkoutParsers
import club.touchtech.openmemeband.protocol.activity.WorkoutPause
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One kilometre or mile (or the last, shorter stretch) of a route. */
data class Split(val units: Double, val seconds: Double) {
    val paceS: Int get() = (seconds / units).roundToInt()
    val full: Boolean get() = units >= 0.999
}

/** What a workout shows besides its summary: heart rate, route, zones, splits, laps and pauses. */
data class WorkoutExtras(
    /** (unix seconds, bpm) */
    val heartRate: List<Pair<Long, Int>>,
    val route: List<HealthStore.Point>,
    /** Time in heart-rate zones. Null without zone data or a profile. */
    val zones: HeartZones?,
    val splits: List<Split>,
    /** Laps or intervals recorded by the band; empty when there were none. */
    val laps: List<WorkoutLap>,
    val pauses: List<WorkoutPause>,
    val savedToHealthConnect: Boolean,
    /** Null without enough heart rate readings from the hour after the workout. */
    val recovery: HrRecovery?,
)

/**
 * The Workouts tab's extra reading: per-workout detail (samples, route, zones, splits, laps) and
 * whether a workout already went to Health Connect. Lists, live GPS and sharing come from
 * HealthViewModel.
 */
class WorkoutsViewModel(application: Application) : AndroidViewModel(application) {
    private val hub = application.features
    private val health = hub.health

    suspend fun workout(start: Long): HealthStore.Workout? = withContext(Dispatchers.IO) { health.store.workout(start) }

    suspend fun extras(w: HealthStore.Workout, system: UnitSystem = hub.state.value.unitSystem): WorkoutExtras = withContext(Dispatchers.IO) {
        val samples = health.store.samples(w.start)
        // Only GPS sports have a route: points recorded during a strength workout are not one.
        val route = if (Sports.hasRoute(w)) health.store.route(w.start) else emptyList()
        val own = samples.mapNotNull { s -> s.hr?.takeIf { it > 0 }?.let { s.time to it } }
        // Imported Mi Fitness workouts carry no samples of their own: use the all-day readings
        // stored for the same time instead (about one a minute).
        val fromMinutes = own.isEmpty()
        val hr = if (!fromMinutes) own else health.store.minutes(w.start, w.end + 1).mapNotNull { m -> m.hr?.takeIf { it > 0 }?.let { m.time to it } }
        val segments = health.store.segments(w.start)
        val summary = health.store.workoutSummaryFile(w.start)?.let { runCatching { WorkoutParsers.summary(it)?.value }.getOrNull() }
        WorkoutExtras(
            heartRate = hr,
            route = route,
            zones = HeartZoneMath.build(
                bandSeconds = summary?.hrZones,
                bandLimits = summary?.hrZoneLowerLimits,
                methodCode = summary?.hrZoneMethod,
                hr = hr,
                maxHr = hub.state.value.profile?.maxHeartRate,
                maxGapS = if (fromMinutes) HeartZoneMath.MINUTE_GAP_S else HeartZoneMath.MAX_GAP_S,
            ),
            splits = if (Sports.of(w).distance) splits(route, system) else emptyList(),
            laps = WorkoutLaps.laps(segments, samples.toWorkoutSamples()),
            pauses = WorkoutLaps.pauses(segments),
            savedToHealthConnect = inHealthConnect(w),
            recovery = WorkoutRecovery.of(
                health.store,
                w,
                health.store.recoveryFiles(),
                // The latest from the week before.
                restingHr = health.store.restingHrs(w.end - WEEK_S, w.end).lastOrNull()?.second,
            ),
        )
    }

    private suspend fun inHealthConnect(w: HealthStore.Workout): Boolean {
        val hc = health.healthConnect
        if (!hc.enabled || hc.availability() != HealthConnectExport.Availability.AVAILABLE) return false
        val status = hc.status.value
        val last = status.lastExportMillis ?: return false
        if (status.lastResult?.startsWith("Failed") == true) return false
        // Each export covers everything up to its own time, so a workout that ended before it is in.
        if (last / 1000 < w.end) return false
        return HealthPermission.getWritePermission(ExerciseSessionRecord::class) in hc.granted()
    }

    companion object {
        private const val WEEK_S = 7 * 86_400L

        fun splits(route: List<HealthStore.Point>, system: UnitSystem = UnitSystem.METRIC): List<Split> {
            if (route.size < 2) return emptyList()
            val unitMetres = Units.splitLengthMetres(system)
            val minRemainder = unitMetres * 0.05
            val out = mutableListOf<Split>()
            var total = 0.0
            var splitStartT = route.first().time.toDouble()
            var nextMark = unitMetres
            for (i in 1 until route.size) {
                val a = route[i - 1]
                val b = route[i]
                val d = metres(a, b)
                if (d <= 0) continue
                while (total + d >= nextMark) {
                    val f = (nextMark - total) / d
                    val t = a.time + f * (b.time - a.time)
                    out += Split(1.0, t - splitStartT)
                    splitStartT = t
                    nextMark += unitMetres
                }
                total += d
            }
            if (out.isEmpty()) return emptyList()
            val rest = total - (nextMark - unitMetres)
            val restT = route.last().time - splitStartT
            if (rest >= minRemainder && restT > 0) out += Split(rest / unitMetres, restT)
            return out
        }

        private fun metres(a: HealthStore.Point, b: HealthStore.Point): Double {
            val r = 6_371_000.0
            val la1 = Math.toRadians(a.lat)
            val la2 = Math.toRadians(b.lat)
            val dLa = la2 - la1
            val dLo = Math.toRadians(b.lon - a.lon)
            val h = sin(dLa / 2) * sin(dLa / 2) + cos(la1) * cos(la2) * sin(dLo / 2) * sin(dLo / 2)
            return 2 * r * asin(sqrt(h.coerceIn(0.0, 1.0)))
        }
    }
}
