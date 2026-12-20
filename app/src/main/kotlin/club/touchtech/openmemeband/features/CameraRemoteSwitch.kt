package club.touchtech.openmemeband.features

import club.touchtech.openmemeband.data.BandConnection
import club.touchtech.openmemeband.data.LinkOwner
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.CameraRemote
import club.touchtech.openmemeband.protocol.features.Incoming
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** What the app knows about the band's camera-remote (HID shutter) mode on this connection. */
sealed interface CameraRemoteStatus {
    /** Not asked yet on this connection. */
    data object Unknown : CameraRemoteStatus
    data object Reading : CameraRemoteStatus

    /** The band never answered the read on this connection. */
    data object Silent : CameraRemoteStatus

    /** The band refused the read. */
    data object Refused : CameraRemoteStatus

    /** [saving]: a write is on its way and the band hasn't confirmed it yet. */
    data class Known(val enabled: Boolean, val saving: Boolean = false) : CameraRemoteStatus
}

/**
 * The band's Camera app as a remote shutter. The band keeps the setting itself; the phone reads it
 * (2/7) once after login and when a screen shows the switch, and writes it (2/8) when the user
 * flips it. The switch shows only for a band that has answered the read, now or in an earlier
 * session ([BandSupport]).
 * With it on, the band acts as a Bluetooth (HID) shutter button for whatever camera app is open
 * on the phone; no photo data or shutter event passes through this app.
 * See docs/protocol/spec-camera-remote.md.
 */
class CameraRemoteSwitch(private val connection: BandConnection, private val scope: CoroutineScope, private val support: BandSupport) {
    private val _status = MutableStateFlow<CameraRemoteStatus>(CameraRemoteStatus.Unknown)
    val status: StateFlow<CameraRemoteStatus> = _status.asStateFlow()

    /** Answered on this connection, or (not refused now) in an earlier session. */
    val visible: StateFlow<Boolean> = combine(_status, support.known) { s, known ->
        when (s) {
            is CameraRemoteStatus.Known -> true
            CameraRemoteStatus.Refused -> false
            else -> known[BandSupport.CAMERA_REMOTE] == true
        }
    }.stateIn(scope, SharingStarted.Eagerly, false)

    private var timer: Job? = null
    private var reads = 0
    private var writes = 0
    private var refusals = 0

    /** Asks the band once per connection; [force] asks again (after a write). */
    fun refresh(force: Boolean = false) {
        val now = _status.value
        if (!force && now != CameraRemoteStatus.Unknown) return
        read(attempt = 1)
    }

    /** After login: one quiet read, so the switch can show up for a band that offers it. */
    fun onReady() = refresh()

    /** Reads on [login] only: its retry and give-up stay with the connection the read went out on. */
    private fun read(attempt: Int, login: LinkOwner? = connection.owner) {
        if (support.never(BandSupport.CAMERA_REMOTE) || login == null) return
        if (!connection.send(CameraRemote.request(), "read camera remote" + if (attempt > 1) " (retry)" else "", to = login)) return
        reads++
        // Keep a known value on screen while re-reading.
        if (_status.value !is CameraRemoteStatus.Known) _status.value = CameraRemoteStatus.Reading
        restartTimer {
            if (connection.owner != login) return@restartTimer
            val shown = _status.value
            when {
                attempt < MAX_ATTEMPTS -> read(attempt + 1, login)
                // A write the band never confirmed: keep what the user picked, stop showing it as pending.
                shown is CameraRemoteStatus.Known -> _status.value = shown.copy(saving = false)
                else -> {
                    LogBook.i("No camera remote answer after $attempt tries")
                    _status.value = CameraRemoteStatus.Silent
                    if (support.known.value[BandSupport.CAMERA_REMOTE] != true) support.record(BandSupport.CAMERA_REMOTE, offered = false, login)
                }
            }
        }
    }

    /** Turns the band's shutter mode on or off. Returns false when not connected. */
    fun set(enabled: Boolean): Boolean {
        if (!connection.send(CameraRemote.set(enabled), if (enabled) "camera remote on" else "camera remote off")) return false
        writes++
        _status.value = CameraRemoteStatus.Known(enabled, saving = true)
        // No answer at all: read back what the band kept.
        restartTimer { read(attempt = 1) }
        return true
    }

    /** [from]: the login the event came in on. */
    fun onBand(event: Incoming, from: LinkOwner) {
        when (event) {
            is Incoming.CameraRemoteState -> {
                timer?.cancel()
                _status.value = CameraRemoteStatus.Known(event.enabled)
                support.record(BandSupport.CAMERA_REMOTE, offered = true, from)
            }
            is Incoming.Ack -> {
                if (event.type != SYSTEM) return
                when (event.subtype) {
                    SUB_GET -> if (event.status != null && event.status != 0) {
                        timer?.cancel()
                        _status.value = CameraRemoteStatus.Refused
                        support.record(BandSupport.CAMERA_REMOTE, offered = false, from)
                    }
                    SUB_SET -> {
                        if (event.status != null && event.status != 0) {
                            refusals++
                            LogBook.w("Band refused the camera remote change (status ${event.status})")
                        }
                        timer?.cancel()
                        read(attempt = 1)
                    }
                }
            }
            else -> Unit
        }
    }

    fun onDisconnected() {
        timer?.cancel()
        _status.value = CameraRemoteStatus.Unknown
    }

    private fun restartTimer(onTimeout: () -> Unit) {
        timer?.cancel()
        timer = scope.launch {
            delay(ANSWER_TIMEOUT_MS)
            onTimeout()
        }
    }

    fun report(): List<String> = listOf(
        "Camera remote: ${describe(_status.value)}; reads $reads, writes $writes, refused $refusals",
    )

    private fun describe(s: CameraRemoteStatus): String = when (s) {
        CameraRemoteStatus.Unknown -> "not read"
        CameraRemoteStatus.Reading -> "reading"
        CameraRemoteStatus.Silent -> "no answer"
        CameraRemoteStatus.Refused -> "refused"
        is CameraRemoteStatus.Known -> (if (s.enabled) "on" else "off") + if (s.saving) " (saving)" else ""
    }

    private companion object {
        const val SYSTEM = 2
        const val SUB_GET = 7
        const val SUB_SET = 8
        const val ANSWER_TIMEOUT_MS = 5_000L
        const val MAX_ATTEMPTS = 2
    }
}
