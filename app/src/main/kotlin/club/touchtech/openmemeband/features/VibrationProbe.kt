package club.touchtech.openmemeband.features

import club.touchtech.openmemeband.data.BandConnection
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.BandCapabilities
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.Vibration
import club.touchtech.openmemeband.protocol.features.VibrationSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the app knows about the band's vibration settings on this connection. */
sealed interface VibrationStatus {
    data object Unknown : VibrationStatus
    data object Reading : VibrationStatus
    data object Silent : VibrationStatus
    data class Refused(val status: Int?) : VibrationStatus
    data class Known(val settings: VibrationSettings) : VibrationStatus
}

/** A test pattern: alternating on/off durations in ms, starting with on. */
enum class VibrationPreset(val durationsMs: List<Int>) {
    SHORT_TICK(listOf(80)),
    DOUBLE(listOf(120, 120, 120)),
    LONG(listOf(600)),

    /** 3 short, 3 long, 3 short: 5 s in all, every segment a multiple of 100 ms. */
    SOS(listOf(200, 200, 200, 200, 200, 400, 600, 200, 600, 200, 600, 400, 200, 200, 200, 200, 200)),
}

/** The last try of a preset: still waiting, the band's codes, or no answer. */
sealed interface TryResult {
    data object Waiting : TryResult
    data class Answered(val status: Int?, val ack: Int?) : TryResult
    data object NoAnswer : TryResult
}

/**
 * Read-only vibration probe: reads the band's event type → pattern mapping (2/46) once after login
 * and plays test patterns without storing them (2/59). It never assigns, creates, renames or deletes
 * patterns (2/47, 2/58, 2/60, 2/61). Logs numbers only. See docs/protocol/spec-vibration.md.
 */
class VibrationProbe(
    private val connection: BandConnection,
    private val scope: CoroutineScope,
    private val capabilities: () -> BandCapabilities?,
) {
    private val _status = MutableStateFlow<VibrationStatus>(VibrationStatus.Unknown)
    val status: StateFlow<VibrationStatus> = _status.asStateFlow()

    private val _tries = MutableStateFlow<Map<VibrationPreset, TryResult>>(emptyMap())
    val tries: StateFlow<Map<VibrationPreset, TryResult>> = _tries.asStateFlow()

    private var readTimer: Job? = null

    /** Tries waiting for an answer, oldest first; the band's answers carry no id, so they're matched in order. */
    private val pending = ArrayDeque<Pending>()

    private class Pending(val preset: VibrationPreset, val timer: Job)

    private var reads = 0
    private var plays = 0

    /** After login: one read, unless the capability word says the band has no vibration settings. */
    fun onReady() {
        if (capabilities()?.vibrationPatterns == false) {
            LogBook.i("Vibration: capability bit 0x800 not set, not reading")
            return
        }
        refresh()
    }

    /** Reads once per connection; [force] reads again. */
    fun refresh(force: Boolean = false) {
        val now = _status.value
        if (!force && (now is VibrationStatus.Known || now == VibrationStatus.Reading)) return
        read(attempt = 1)
    }

    private fun read(attempt: Int) {
        if (!connection.send(Vibration.request(), "read vibration settings" + if (attempt > 1) " (retry)" else "")) return
        reads++
        if (_status.value !is VibrationStatus.Known) _status.value = VibrationStatus.Reading
        readTimer?.cancel()
        readTimer = scope.launch {
            delay(ANSWER_TIMEOUT_MS)
            if (attempt < MAX_ATTEMPTS) {
                read(attempt + 1)
            } else {
                LogBook.i("Vibration: no answer to 2/46 after $attempt tries")
                if (_status.value !is VibrationStatus.Known) _status.value = VibrationStatus.Silent
            }
        }
    }

    /** Plays [preset] on the band now (2/59); nothing is stored. Returns false when not connected. */
    fun tryPreset(preset: VibrationPreset): Boolean {
        if (!connection.send(Vibration.play(preset.durationsMs), "vibration try ${preset.label}")) return false
        plays++
        _tries.update { it + (preset to TryResult.Waiting) }
        val timer = scope.launch {
            // Long enough for the longest pattern to finish, in case the band answers only afterwards.
            delay(Vibration.MAX_TOTAL_MS + ANSWER_TIMEOUT_MS)
            val gone = synchronized(pending) { pending.removeAll { it.preset == preset && it.timer === coroutineContext[Job] } }
            if (gone) {
                LogBook.i("Vibration: try ${preset.label} → no answer")
                _tries.update { it + (preset to TryResult.NoAnswer) }
            }
        }
        synchronized(pending) { pending.addLast(Pending(preset, timer)) }
        return true
    }

    fun onBand(event: Incoming) {
        when (event) {
            is Incoming.VibrationList -> {
                readTimer?.cancel()
                val settings = event.settings
                if (settings == null) {
                    LogBook.i("Vibration: 2/46 answered without settings, status ${event.status ?: "none"}")
                    _status.value = VibrationStatus.Refused(event.status)
                } else {
                    LogBook.i(describe(settings))
                    _status.value = VibrationStatus.Known(settings)
                }
            }
            is Incoming.VibrationPlayed -> {
                val done = synchronized(pending) { pending.removeFirstOrNull() }
                done?.timer?.cancel()
                val codes = "status ${event.status ?: "none"}" + (event.ack?.let { ", ack $it" } ?: "")
                LogBook.i("Vibration: try ${done?.preset?.label ?: "unknown"} → $codes")
                if (done != null) _tries.update { it + (done.preset to TryResult.Answered(event.status, event.ack)) }
            }
            else -> Unit
        }
    }

    fun onDisconnected() {
        readTimer?.cancel()
        synchronized(pending) {
            pending.forEach { it.timer.cancel() }
            pending.clear()
        }
        _status.value = VibrationStatus.Unknown
        _tries.value = emptyMap()
    }

    fun report(): List<String> = listOf(
        "Vibration: " + when (val s = _status.value) {
            VibrationStatus.Unknown -> "not read"
            VibrationStatus.Reading -> "reading"
            VibrationStatus.Silent -> "no answer"
            is VibrationStatus.Refused -> "refused (status ${s.status ?: "none"})"
            is VibrationStatus.Known -> "${s.settings.assignments.size} event types, ${s.settings.patterns.size} patterns"
        } + "; reads $reads, tries $plays",
    )

    companion object {
        private const val ANSWER_TIMEOUT_MS = 5_000L
        private const val MAX_ATTEMPTS = 2

        val VibrationPreset.label: String get() = name.lowercase().replace('_', ' ')

        /** One log line, numbers only (pattern names are user text). */
        fun describe(s: VibrationSettings): String {
            val types = s.assignments.joinToString(" ") { a -> "${a.eventType}→${a.patternId}" + (a.unknown3?.let { "($it)" } ?: "") }
            val extra = listOfNotNull(
                s.unknown4?.let { "field4 $it" },
                s.otherFields.takeIf { it.isNotEmpty() }?.let { "other fields $it" },
            )
            return "Vibration: event types ${s.assignments.size} [$types]; patterns ${s.patterns.size} of max ${s.maxPatterns ?: "none"}; " +
                "built-in ${s.builtInIds}; custom ${s.customIds}" + extra.joinToString("") { "; $it" }
        }
    }
}
