package club.touchtech.openmemeband.ui.workouts

import android.app.Application
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.lifecycle.AndroidViewModel
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.HealthConnectExport
import club.touchtech.openmemeband.health.HealthStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** One kilometre (or the last, shorter stretch) of a route. */
data class Split(val km: Double, val seconds: Int) {
    val paceS: Int get() = (seconds / km).toInt()
    val full: Boolean get() = km >= 0.999
}

/** What a workout shows besides its summary: heart rate, route, zones and splits. */
data class WorkoutExtras(
    /** (unix seconds, bpm) */
    val heartRate: List<Pair<Long, Int>>,
    val route: List<HealthStore.Point>,
    /** Seconds in each zone: warm-up, fat burn, aerobic, anaerobic, max. Null without a profile. */
    val zones: List<Int>?,
    val splits: List<Split>,
    val savedToHealthConnect: Boolean,
)

/**
 * The Workouts tab's extra reading: per-workout detail (samples, route, zones, splits) and
 * whether a workout already went to Health Connect. Lists, live GPS and sharing come from
 * HealthViewModel.
 */
class WorkoutsViewModel(application: Application) : AndroidViewModel(application) {
    private val hub = application.features
    private val health = hub.health

    suspend fun workout(start: Long): HealthStore.Workout? = withContext(Dispatchers.IO) { health.store.workout(start) }

    suspend fun extras(w: HealthStore.Workout): WorkoutExtras = withContext(Dispatchers.IO) {
        val samples = health.store.samples(w.start)
        val route = health.store.route(w.start)
        val hr = samples.mapNotNull { s -> s.hr?.takeIf { it > 0 }?.let { s.time to it } }
        WorkoutExtras(
            heartRate = hr,
            route = route,
            zones = hub.state.value.profile?.maxHeartRate?.let { zones(hr, it) },
            splits = splits(route),
            savedToHealthConnect = inHealthConnect(w),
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
        /** Zone floors as a share of max heart rate, as the band's own zones: 50, 60, 70, 80, 90 %. */
        private val ZONE_FLOORS = listOf(0.5, 0.6, 0.7, 0.8, 0.9)
        private const val MAX_GAP_S = 30L

        fun zones(hr: List<Pair<Long, Int>>, maxHr: Int): List<Int>? {
            if (hr.size < 2) return null
            val out = IntArray(ZONE_FLOORS.size)
            hr.forEachIndexed { i, (t, bpm) ->
                val next = hr.getOrNull(i + 1)?.first ?: return@forEachIndexed
                val dt = (next - t).coerceIn(0, MAX_GAP_S).toInt()
                val zone = ZONE_FLOORS.indexOfLast { bpm >= it * maxHr }
                if (zone >= 0) out[zone] += dt
            }
            return out.toList().takeIf { it.any { s -> s > 0 } }
        }

        fun splits(route: List<HealthStore.Point>): List<Split> {
            if (route.size < 2) return emptyList()
            val out = mutableListOf<Split>()
            var total = 0.0
            var splitStartT = route.first().time.toDouble()
            var nextMark = 1000.0
            for (i in 1 until route.size) {
                val a = route[i - 1]
                val b = route[i]
                val d = metres(a, b)
                if (d <= 0) continue
                while (total + d >= nextMark) {
                    val f = (nextMark - total) / d
                    val t = a.time + f * (b.time - a.time)
                    out += Split(1.0, (t - splitStartT).toInt())
                    splitStartT = t
                    nextMark += 1000.0
                }
                total += d
            }
            if (out.isEmpty()) return emptyList()
            val rest = total - (nextMark - 1000.0)
            val restT = route.last().time - splitStartT
            if (rest >= 50 && restT > 0) out += Split(rest / 1000.0, restT.toInt())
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
