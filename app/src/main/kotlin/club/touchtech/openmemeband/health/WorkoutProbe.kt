package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.data.BandConnection
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.activity.ActiveSport
import club.touchtech.openmemeband.protocol.activity.ActivitySync
import club.touchtech.openmemeband.protocol.activity.LiveWorkout
import club.touchtech.openmemeband.protocol.activity.PhoneStats
import club.touchtech.openmemeband.protocol.activity.WorkoutMessage
import club.touchtech.openmemeband.protocol.features.Incoming
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Temporary diagnostic controller for probing phone-led workout control on real bands
 * (8/29 query, 8/30 pre-check, 8/26 start/pause/resume/finish, 8/49 phone stats, 8/111 secondary display).
 */
class WorkoutProbe(
    private val connection: BandConnection,
    private val scope: CoroutineScope,
    private val syncFiles: () -> Unit,
) {
    data class State(
        val activeStatus: ActiveSport? = null,
        val lastPreResponse: WorkoutMessage.PreResponse? = null,
        val lastControlResponse: WorkoutMessage.ControlResponse? = null,
        val lastBandStatus: WorkoutMessage.Status? = null,
        val lastStats: WorkoutMessage.Stats? = null,
        val statsCount: Int = 0,
        val sendPhoneStats: Boolean = false,
        val phoneStatsRunning: Boolean = false,
        val phoneStatsCount: Int = 0,
        val sweeping: Boolean = false,
        val log: List<String> = emptyList(),
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private var statsTicker: Job? = null
    private var sweepJob: Job? = null
    private var finishJob: Job? = null
    private var elapsedSec = 0
    private var sessionActive = false
    private var sessionPaused = false

    @Volatile
    private var pendingPre: CompletableDeferred<WorkoutMessage.PreResponse>? = null

    fun queryStatus(): Boolean {
        val caps = connection.capabilities.value
        val secBit = caps?.has(CAP_SECONDARY_DISPLAY)
        record("Send 8/29 query (caps=$caps, secDisplayBit=$secBit)")
        return send(LiveWorkout.queryStatus(), "workout probe 8/29 query")
    }

    fun preCheck(sport: Int): Boolean {
        record("Send 8/30 pre-check sport=$sport (${sportLabel(sport)}) ver=${LiveWorkout.DEFAULT_VERSION}")
        return send(LiveWorkout.preRequest(sport), "workout probe 8/30 sport=$sport")
    }

    fun startWorkout(sport: Int): Boolean {
        finishJob?.cancel()
        val now = nowSec()
        val tz = tzQuarterHours()
        elapsedSec = 0
        sessionActive = true
        sessionPaused = false
        _state.update { it.copy(statsCount = 0, phoneStatsCount = 0) }
        record("Send 8/26 START sport=$sport (${sportLabel(sport)}) ts=$now tz=$tz ver=${LiveWorkout.DEFAULT_VERSION} send8_49=${_state.value.sendPhoneStats}")
        val ok = send(LiveWorkout.control(sport, LiveWorkout.STATE_START, now, tz), "workout probe 8/26 start sport=$sport")
        if (ok && _state.value.sendPhoneStats) startStatsTicker()
        return ok
    }

    fun pauseWorkout(sport: Int): Boolean {
        val now = nowSec()
        val tz = tzQuarterHours()
        sessionPaused = true
        stopStatsTicker()
        record("Send 8/26 PAUSE sport=$sport (${sportLabel(sport)}) ts=$now tz=$tz")
        return send(LiveWorkout.control(sport, LiveWorkout.STATE_PAUSE, now, tz), "workout probe 8/26 pause sport=$sport")
    }

    fun resumeWorkout(sport: Int): Boolean {
        val now = nowSec()
        val tz = tzQuarterHours()
        sessionActive = true
        sessionPaused = false
        record("Send 8/26 RESUME sport=$sport (${sportLabel(sport)}) ts=$now tz=$tz")
        val ok = send(LiveWorkout.control(sport, LiveWorkout.STATE_RESUME, now, tz), "workout probe 8/26 resume sport=$sport")
        if (ok && _state.value.sendPhoneStats) startStatsTicker()
        return ok
    }

    /** Sends PAUSE, waits 500 ms, then sends FINISH. */
    fun finishWorkout(sport: Int): Boolean {
        if (!connection.isReady) {
            record("Not connected; cannot finish sport=$sport")
            return false
        }
        sessionActive = false
        sessionPaused = false
        stopStatsTicker()
        finishJob?.cancel()
        finishJob = scope.launch {
            val t1 = nowSec()
            val tz = tzQuarterHours()
            record("Send 8/26 FINISH sequence (pause -> 500 ms -> finish) sport=$sport (${sportLabel(sport)})")
            send(LiveWorkout.control(sport, LiveWorkout.STATE_PAUSE, t1, tz), "workout probe 8/26 pause-before-finish sport=$sport")
            delay(FINISH_GAP_MS)
            val t2 = nowSec()
            send(LiveWorkout.control(sport, LiveWorkout.STATE_FINISH, t2, tz), "workout probe 8/26 finish sport=$sport")
        }
        return true
    }

    /** Sends FINISH (state=3) directly without a preceding PAUSE. */
    fun finishWorkoutRaw(sport: Int): Boolean {
        sessionActive = false
        sessionPaused = false
        stopStatsTicker()
        val now = nowSec()
        val tz = tzQuarterHours()
        record("Send 8/26 RAW FINISH (state=3) sport=$sport (${sportLabel(sport)}) ts=$now tz=$tz")
        return send(LiveWorkout.control(sport, LiveWorkout.STATE_FINISH, now, tz), "workout probe 8/26 raw finish sport=$sport")
    }

    fun setSendPhoneStats(on: Boolean) {
        _state.update { it.copy(sendPhoneStats = on) }
        record("8/49 phone stats ${if (on) "ON" else "OFF"}")
        if (on && sessionActive && !sessionPaused) startStatsTicker() else if (!on) stopStatsTicker()
    }

    fun secondaryDisplay(enabled: Boolean, sport: Int): Boolean {
        record("Send 8/111 secondary display enabled=$enabled sport=$sport (${sportLabel(sport)})")
        return send(LiveWorkout.secondaryDisplay(enabled, sport), "workout probe 8/111 enabled=$enabled sport=$sport")
    }

    /** Read-only 8/30 pre-check across common & arbitrary sports. */
    fun sweepPreCheck(sports: List<Int> = SWEEP_SPORTS): Boolean {
        if (!connection.isReady) {
            record("Not connected; cannot run 8/30 sweep")
            return false
        }
        sweepJob?.cancel()
        _state.update { it.copy(sweeping = true) }
        sweepJob = scope.launch {
            val results = mutableListOf<String>()
            record("Starting 8/30 pre-check sweep for ${sports.size} sports: ${sports.joinToString(",")}")
            try {
                for (sport in sports) {
                    if (!connection.isReady) {
                        record("Sweep stopped: band disconnected")
                        break
                    }
                    val deferred = CompletableDeferred<WorkoutMessage.PreResponse>()
                    pendingPre = deferred
                    send(LiveWorkout.preRequest(sport), "workout probe 8/30 sweep sport=$sport")
                    val reply = withTimeoutOrNull(SWEEP_TIMEOUT_MS) { deferred.await() }
                    pendingPre = null
                    val summary = if (reply != null) {
                        "$sport=${LiveWorkout.codeName(reply.code)}(v${reply.selectedVersion ?: "-"})"
                    } else {
                        "$sport=timeout"
                    }
                    results += summary
                    record("Sweep sport=$sport (${sportLabel(sport)}): $summary")
                    delay(SWEEP_GAP_MS)
                }
                record("Sweep done: ${results.joinToString(" ")}")
            } finally {
                pendingPre = null
                _state.update { it.copy(sweeping = false) }
            }
        }
        return true
    }

    fun triggerSync() {
        record("Manual file sync requested")
        syncFiles()
    }

    fun clearLog() {
        _state.update { it.copy(log = emptyList()) }
    }

    fun onDisconnected() {
        stopStatsTicker()
        sweepJob?.cancel()
        finishJob?.cancel()
        pendingPre = null
        _state.update { it.copy(sweeping = false, phoneStatsRunning = false) }
        record("Band disconnected")
    }

    fun onBand(event: Incoming) {
        when (event) {
            is Incoming.Workout -> onWorkout(event.message)
            is Incoming.Ack -> if (event.type == ActivitySync.TYPE && event.subtype in PROBED_SUBTYPES) {
                record("Recv ${event.type}/${event.subtype} Ack status=${event.status}")
            }
            else -> Unit
        }
    }

    private fun onWorkout(m: WorkoutMessage) {
        when (m) {
            is WorkoutMessage.ActiveStatus -> {
                _state.update { it.copy(activeStatus = m.sport) }
                record("Recv 8/29 ActiveStatus: ${formatActive(m.sport)}")
            }
            is WorkoutMessage.PreResponse -> {
                _state.update { it.copy(lastPreResponse = m) }
                pendingPre?.complete(m)
                record("Recv 8/30 PreResponse: code=${m.code} (${LiveWorkout.codeName(m.code)}), ver=${m.selectedVersion}, acc=${m.accuracy}")
            }
            is WorkoutMessage.ControlResponse -> {
                _state.update {
                    it.copy(
                        lastControlResponse = m,
                        activeStatus = m.currentSport ?: it.activeStatus,
                    )
                }
                val files = if (m.fileIds.isEmpty()) "0" else "${m.fileIds.size} [${m.fileIds.joinToString(",") { it.key() }}]"
                val cur = m.currentSport?.let { ", cur={${formatActive(it)}}" }.orEmpty()
                record(
                    "Recv 8/${m.subtype} ControlResponse: code=${m.code} (${LiveWorkout.codeName(m.code)}), " +
                        "files=$files, ver=${m.selectedVersion}, acc=${m.accuracy}, wear=${m.wearMode}, extra=${m.hasExtra}$cur",
                )
            }
            is WorkoutMessage.Status -> {
                _state.update { it.copy(lastBandStatus = m) }
                val stateStr = m.status?.let { "$it (${LiveWorkout.stateName(it)})" } ?: "null"
                val files = if (m.fileIds.isEmpty()) "0" else "${m.fileIds.size} [${m.fileIds.joinToString(",") { it.key() }}]"
                record("Recv 8/26 BandStatus: state=$stateStr, sport=${m.sport}, time=${m.time}, files=$files")
                if (m.finished) {
                    sessionActive = false
                    sessionPaused = false
                    stopStatsTicker()
                }
            }
            is WorkoutMessage.Open -> {
                record("Recv 8/30 BandOpen: sport=${m.sport}, versions=${m.versions}, main=${m.mainSport}")
            }
            is WorkoutMessage.Stats -> {
                var count = 0
                _state.update {
                    count = it.statsCount + 1
                    it.copy(lastStats = m, statsCount = count)
                }
                if (count == 1 || count % 10 == 0) {
                    record("Recv 8/50 Stats #$count: hr=${m.heartRate}, kcal=${m.calories}, steps=${m.steps}, distM=${m.distanceM}")
                }
            }
        }
    }

    private fun startStatsTicker() {
        statsTicker?.cancel()
        _state.update { it.copy(phoneStatsRunning = true) }
        statsTicker = scope.launch {
            while (true) {
                delay(1_000L)
                if (!connection.isReady) break
                elapsedSec += 1
                val band = _state.value.lastStats
                val packet = LiveWorkout.phoneStats(
                    PhoneStats(
                        durationSec = elapsedSec,
                        heartRate = band?.heartRate ?: LiveWorkout.UNKNOWN_HEART_RATE,
                        calories = band?.calories ?: 0,
                        distanceM = band?.distanceM ?: 0,
                        steps = band?.steps ?: 0,
                    ),
                )
                connection.send(packet, "workout probe 8/49", quiet = true)
                var sent = 0
                _state.update {
                    sent = it.phoneStatsCount + 1
                    it.copy(phoneStatsCount = sent)
                }
                if (sent == 1 || sent % 10 == 0) {
                    record("Sent 8/49 PhoneStats #$sent: dur=${elapsedSec}s, hr=${band?.heartRate ?: LiveWorkout.UNKNOWN_HEART_RATE}, distM=${band?.distanceM ?: 0}")
                }
            }
            _state.update { it.copy(phoneStatsRunning = false) }
        }
    }

    private fun stopStatsTicker() {
        statsTicker?.cancel()
        statsTicker = null
        _state.update { it.copy(phoneStatsRunning = false) }
    }

    private fun send(bytes: ByteArray, label: String): Boolean {
        val ok = connection.send(bytes, label)
        if (!ok) record("Dropped ($label): not connected")
        return ok
    }

    private fun record(line: String) {
        LogBook.i("WorkoutProbe: $line")
        val stamped = "${TIME.format(LocalTime.now())}  $line"
        _state.update { it.copy(log = (listOf(stamped) + it.log).take(MAX_LOG_LINES)) }
    }

    fun report(): List<String> {
        val s = _state.value
        val header = "Workout probe: 8/50 count=${s.statsCount}, 8/49 sent=${s.phoneStatsCount}, active=${s.activeStatus?.let(::formatActive) ?: "none"}"
        return listOf(header) + s.log.take(40).reversed().map { "  $it" }
    }

    private fun nowSec(): Long = Instant.now().epochSecond

    private fun tzQuarterHours(): Int = ZoneId.systemDefault().rules.getOffset(Instant.now()).totalSeconds / 900

    private fun sportLabel(code: Int): String = SportCodes.byCode(code)?.name ?: "unknown"

    private fun formatActive(a: ActiveSport): String =
        if (!a.active) {
            "idle (sport=0, ver=${a.version}, standalone=${a.standalone}, appLaunched=${a.appLaunched})"
        } else {
            "sport=${a.sport} (${sportLabel(a.sport)}), start=${a.startTime}, dur=${a.durationSec}s, " +
                "paused=${a.paused}, standalone=${a.standalone}, appLaunched=${a.appLaunched}, " +
                "ver=${a.version}, tz=${a.tzQuarterHours}${a.tzName?.let { "/$it" }.orEmpty()}, " +
                "add=${a.additionalSport}, extra=${a.extraEnum}"
        }

    companion object {
        val PRESET_SPORTS: List<Int> = listOf(1, 2, 3, 6, 8, 14, 308, 608)
        val SWEEP_SPORTS: List<Int> = listOf(1, 2, 3, 6, 8, 12, 14, 308, 608)
        private val PROBED_SUBTYPES = setOf(
            LiveWorkout.SUB_STATUS,
            LiveWorkout.SUB_QUERY,
            LiveWorkout.SUB_OPEN,
            LiveWorkout.SUB_PHONE_STATS,
            LiveWorkout.SUB_SECONDARY_DISPLAY,
        )
        private const val CAP_SECONDARY_DISPLAY = 0x0080_0000L
        private const val FINISH_GAP_MS = 500L
        private const val SWEEP_TIMEOUT_MS = 2_500L
        private const val SWEEP_GAP_MS = 400L
        private const val MAX_LOG_LINES = 120
        private val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")
    }
}
