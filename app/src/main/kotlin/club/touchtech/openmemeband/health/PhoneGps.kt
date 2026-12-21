package club.touchtech.openmemeband.health

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import club.touchtech.openmemeband.data.BandConnection
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.activity.LiveWorkout
import club.touchtech.openmemeband.protocol.activity.PhoneFix
import club.touchtech.openmemeband.protocol.activity.WorkoutMessage
import club.touchtech.openmemeband.protocol.features.Incoming
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Lends the phone's GPS to an outdoor workout started on the band (the Band 10 has none):
 * answer the band's 8/30, stream a fix a second with 8/48 until the band reports the end, then sync
 * the workout files. Points are also kept on the phone as a fallback route.
 * See docs/protocol/spec-activity-sleep-workouts.md §7.
 */
class PhoneGps(
    private val context: Context,
    private val connection: BandConnection,
    private val scope: CoroutineScope,
    private val store: HealthStore,
    private val onFinished: () -> Unit,
) {
    data class State(
        val active: Boolean = false,
        val sport: Int? = null,
        val fixes: Int = 0,
        val heartRate: Int? = null,
        val distanceM: Int? = null,
        val note: String? = null,
    )

    private val prefs = context.getSharedPreferences("phone_gps", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    val enabled: Boolean get() = prefs.getBoolean("enabled", true)

    fun setEnabled(on: Boolean) {
        prefs.edit().putBoolean("enabled", on).apply()
        if (!on) stop("turned off")
    }

    private val locations = context.getSystemService(LocationManager::class.java)
    private var listening = false
    private var replied = false
    private var version = 2
    private var lastStats = 0L
    private var lastFixTime = 0L
    private var replyTimer: Job? = null
    private var watchdog: Job? = null
    private var opens = 0
    private var sessions = 0

    private val listener = LocationListener { onFix(it) }

    fun start() = Unit

    fun onDisconnected() = stop("band disconnected")

    fun onBand(event: Incoming) {
        if (event !is Incoming.Workout) return
        when (val m = event.message) {
            is WorkoutMessage.Open -> onOpen(m)
            is WorkoutMessage.Status -> onStatus(m)
            is WorkoutMessage.Stats -> {
                lastStats = System.currentTimeMillis()
                _state.update { it.copy(heartRate = m.heartRate ?: it.heartRate, distanceM = m.distanceM ?: it.distanceM) }
                // Reconnected mid-workout: the band won't ask again, so pick the stream back up.
                if (!_state.value.active && enabled && canLocate() && replied) resume()
            }
            is WorkoutMessage.PreResponse, is WorkoutMessage.ControlResponse, is WorkoutMessage.ActiveStatus -> Unit
        }
    }

    private fun canLocate() = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun onOpen(m: WorkoutMessage.Open) {
        opens++
        version = LiveWorkout.pickVersion(m.versions)
        LogBook.i("Workout: band asks for GPS (sport ${m.sport}, versions ${m.versions})")
        if (!Sports.wantsGps(m.sport)) {
            // The band asks at the start of every workout. Say yes but lend no
            // location to an indoor or strength workout, so it never gets a route.
            connection.send(LiveWorkout.openReply(LiveWorkout.CODE_OK, version, LiveWorkout.ACCURACY_LOW), "workout GPS not needed (sport ${m.sport})")
            return
        }
        if (!enabled || !canLocate()) {
            val why = if (!enabled) "phone GPS is off" else "no location permission"
            connection.send(LiveWorkout.openReply(LiveWorkout.CODE_NO_PERMISSION, version, LiveWorkout.ACCURACY_UNKNOWN), "workout GPS refused ($why)")
            _state.value = State(note = "Band asked for GPS, but $why")
            return
        }
        if (_state.value.active && replied) {
            // The band repeats 8/30 until it hears back; answer again.
            connection.send(LiveWorkout.openReply(LiveWorkout.CODE_OK, version, LiveWorkout.ACCURACY_HIGH), "workout GPS ok (again)")
            return
        }
        replied = false
        _state.value = State(active = true, sport = m.sport, note = "Waiting for a GPS fix")
        sessions++
        startListening()
        // Newer firmware stops repeating 8/30 quickly: say yes after a few seconds even without a fix.
        replyTimer?.cancel()
        replyTimer = scope.launch {
            delay(REPLY_WITHOUT_FIX_MS)
            if (!replied && _state.value.active) reply("no fix yet")
        }
        startWatchdog()
    }

    private fun reply(why: String) {
        replied = true
        connection.send(LiveWorkout.openReply(LiveWorkout.CODE_OK, version, LiveWorkout.ACCURACY_HIGH), "workout GPS ok ($why)")
    }

    private fun onStatus(m: WorkoutMessage.Status) {
        LogBook.i("Workout: status ${m.status} (sport ${m.sport}, ${m.fileIds.size} files)")
        when (m.status) {
            0 -> _state.update { it.copy(note = "Workout running") }
            1 -> _state.update { it.copy(note = "Paused") }
            2 -> _state.update { it.copy(note = "Running") }
            3 -> {
                stop("workout finished")
                scope.launch {
                    delay(FILES_READY_DELAY_MS)
                    onFinished()
                }
            }
        }
    }

    private fun resume() {
        LogBook.i("Workout: stats without a GPS session; resuming location")
        _state.update { it.copy(active = true, note = "Resumed after reconnect") }
        startListening()
        startWatchdog()
    }

    private fun startWatchdog() {
        watchdog?.cancel()
        lastStats = System.currentTimeMillis()
        watchdog = scope.launch {
            while (true) {
                delay(10_000)
                if (System.currentTimeMillis() - lastStats > STATS_TIMEOUT_MS) {
                    stop("no workout stats for a minute")
                    onFinished()
                    break
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startListening() {
        if (listening || !canLocate()) return
        sharing.value = true
        scope.launch(Dispatchers.Main) {
            runCatching {
                val provider = LocationManager.GPS_PROVIDER
                locations.requestLocationUpdates(provider, 1000L, 0f, listener, Looper.getMainLooper())
                listening = true
                // A recent fix lets the band start right away.
                locations.getLastKnownLocation(provider)?.takeIf { System.currentTimeMillis() - it.time < 10_000 }?.let(::onFix)
            }.onFailure {
                LogBook.w("Workout: location updates failed", it)
                _state.update { s -> s.copy(note = "Location unavailable") }
            }
        }
    }

    private fun stop(why: String) {
        replyTimer?.cancel()
        watchdog?.cancel()
        if (listening) {
            scope.launch(Dispatchers.Main) { runCatching { locations.removeUpdates(listener) } }
            listening = false
            LogBook.i("Workout: GPS stopped ($why), ${_state.value.fixes} fixes sent")
        }
        sharing.value = false
        replied = false
        if (_state.value.active) _state.update { it.copy(active = false, note = "Stopped: $why") }
    }

    private fun onFix(location: Location) {
        if (!_state.value.active) return
        val t = location.time / 1000
        if (t == lastFixTime) return
        lastFixTime = t
        if (!replied) reply("first fix")
        val fix = PhoneFix(
            time = t,
            lat = location.latitude,
            lon = location.longitude,
            altitudeM = location.altitude.takeIf { location.hasAltitude() },
            speedMs = location.speed.takeIf { location.hasSpeed() },
            bearing = location.bearing.takeIf { location.hasBearing() },
            accuracyM = location.accuracy.takeIf { location.hasAccuracy() },
            verticalAccuracyM = location.verticalAccuracyMeters.takeIf { location.hasVerticalAccuracy() },
        )
        val level = when {
            !location.hasAccuracy() -> LiveWorkout.ACCURACY_UNKNOWN
            location.accuracy <= 20 -> LiveWorkout.ACCURACY_HIGH
            location.accuracy <= 50 -> LiveWorkout.ACCURACY_MEDIUM
            else -> LiveWorkout.ACCURACY_LOW
        }
        // No position or log line: only the count.
        connection.send(LiveWorkout.location(fix, level), "workout location", quiet = true)
        _state.update { it.copy(fixes = it.fixes + 1, note = "Sharing location") }
        scope.launch(Dispatchers.IO) {
            store.putRoute(0, listOf(HealthStore.Point(t, fix.lat, fix.lon, fix.altitudeM, fix.accuracyM?.toDouble())), source = 1)
        }
    }

    fun report(): List<String> = listOf(
        "Phone GPS: ${if (enabled) "on" else "off"}, permission ${canLocate()}, band asked $opens times, sessions $sessions, " +
            "fixes sent ${_state.value.fixes}, ${_state.value.note ?: "idle"}",
    )

    companion object {
        private const val REPLY_WITHOUT_FIX_MS = 4_000L
        private const val STATS_TIMEOUT_MS = 60_000L
        private const val FILES_READY_DELAY_MS = 5_000L

        /** True while a workout borrows the phone's location; the service adds the location type then. */
        val sharing = MutableStateFlow(false)
    }
}
