package club.touchtech.openmemeband.data

import android.Manifest
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresPermission
import club.touchtech.openmemeband.protocol.auth.AuthKey
import club.touchtech.openmemeband.protocol.messages.BatteryStatus
import club.touchtech.openmemeband.protocol.messages.DeviceInfo
import club.touchtech.openmemeband.protocol.messages.PhoneInfo
import club.touchtech.openmemeband.protocol.session.BandEvent
import club.touchtech.openmemeband.protocol.session.BandSession
import club.touchtech.openmemeband.protocol.session.Failure
import club.touchtech.openmemeband.protocol.session.Stage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

sealed interface LinkState {
    data object Idle : LinkState
    data object Connecting : LinkState
    data class LoggingIn(val stage: Stage) : LinkState
    data class Connected(val info: DeviceInfo? = null, val battery: BatteryStatus? = null) : LinkState
    data class Failed(val error: LinkError) : LinkState
}

enum class LinkError {
    /** The socket didn't open: band out of range, asleep, or held by another app. */
    CANT_REACH,
    TIMEOUT,
    WRONG_KEY,
    NOT_BOUND,
    UNSUPPORTED,
    REJECTED,
    PROTOCOL,
    DISCONNECTED,
}

/**
 * One Bluetooth serial connection to the band. Opens the socket, runs a [BandSession] over it,
 * and exposes what we've learned as [state] plus a short human-readable [log] for test builds.
 */
class BandConnection(private val context: Context, private val scope: CoroutineScope) {
    private val _state = MutableStateFlow<LinkState>(LinkState.Idle)
    val state: StateFlow<LinkState> = _state.asStateFlow()

    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log: StateFlow<List<String>> = _log.asStateFlow()

    private var socket: BluetoothSocket? = null
    private var session: BandSession? = null
    private var job: Job? = null

    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    fun connect(address: String, key: AuthKey) {
        if (job?.isActive == true) return
        _log.value = emptyList()
        _state.value = LinkState.Connecting
        job = scope.launch(Dispatchers.IO) { run(address, key) }
    }

    fun disconnect() {
        job?.cancel()
        closeSocket()
        _state.value = LinkState.Idle
        note("Disconnected")
    }

    fun refreshBattery() {
        val s = session ?: return
        scope.launch(Dispatchers.IO) { runCatching { s.requestBattery() }.onFailure { note("Battery request failed: ${it.message}") } }
    }

    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    private suspend fun run(address: String, key: AuthKey) {
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
        val device = adapter?.getRemoteDevice(address) ?: return fail(LinkError.CANT_REACH, "No Bluetooth adapter")
        note("Opening serial link to ${device.name ?: address}")
        val sock = try {
            device.createRfcommSocketToServiceRecord(SPP_UUID).also { it.connect() }
        } catch (e: IOException) {
            return fail(LinkError.CANT_REACH, "Socket failed: ${e.message}")
        }
        socket = sock
        note("Link open, starting session")
        _state.value = LinkState.LoggingIn(Stage.IDLE)

        val output = sock.outputStream
        val newSession = BandSession(
            authKey = key,
            phone = phoneInfo(),
            send = { bytes ->
                synchronized(output) {
                    output.write(bytes)
                    output.flush()
                }
            },
            onEvent = ::onEvent,
        )
        session = newSession

        val watchdog = scope.launch {
            delay(HANDSHAKE_TIMEOUT_MS)
            if (newSession.stage != Stage.READY && newSession.stage != Stage.FAILED) {
                fail(LinkError.TIMEOUT, "No answer during ${newSession.stage.name.lowercase()}")
                closeSocket()
            }
        }
        try {
            newSession.start()
            val input = sock.inputStream
            val buffer = ByteArray(4096)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                newSession.onBytes(buffer.copyOf(n))
            }
            fail(LinkError.DISCONNECTED, "Band closed the link")
        } catch (e: IOException) {
            if (_state.value !is LinkState.Idle) fail(LinkError.DISCONNECTED, "Link lost: ${e.message}")
        } finally {
            watchdog.cancel()
            session = null
            closeSocket()
        }
    }

    private fun onEvent(event: BandEvent) {
        when (event) {
            is BandEvent.StageChanged -> {
                note("Stage: ${event.stage.name.lowercase()}")
                when (event.stage) {
                    Stage.READY -> {
                        _state.value = LinkState.Connected()
                        session?.requestDeviceInfo()
                        session?.requestBattery()
                    }
                    Stage.FAILED, Stage.IDLE -> Unit
                    else -> _state.value = LinkState.LoggingIn(event.stage)
                }
            }
            is BandEvent.Failed -> {
                val error = when (val f = event.failure) {
                    Failure.WrongKey -> LinkError.WRONG_KEY
                    Failure.NotBound -> LinkError.NOT_BOUND
                    is Failure.UnsupportedTransport -> LinkError.UNSUPPORTED
                    is Failure.Rejected -> LinkError.REJECTED.also { note("Rejected, status ${f.status}") }
                    is Failure.Protocol -> LinkError.PROTOCOL.also { note("Protocol error: ${f.message}") }
                }
                fail(error, "Login failed: ${error.name.lowercase()}")
                closeSocket()
            }
            is BandEvent.Info -> {
                note("Device: ${event.info.model}, firmware ${event.info.firmware}")
                updateConnected { it.copy(info = event.info) }
            }
            is BandEvent.Battery -> {
                note("Battery: ${event.status.levelPercent}%${if (event.status.charging == true) ", charging" else ""}")
                updateConnected { it.copy(battery = event.status) }
            }
            is BandEvent.Unhandled -> note("Unhandled command ${event.type}/${event.subtype}")
        }
    }

    private fun updateConnected(change: (LinkState.Connected) -> LinkState.Connected) =
        _state.update { if (it is LinkState.Connected) change(it) else it }

    private fun fail(error: LinkError, message: String) {
        note(message)
        _state.update { if (it is LinkState.Failed || it is LinkState.Idle) it else LinkState.Failed(error) }
    }

    private fun closeSocket() {
        runCatching { socket?.close() }
        socket = null
    }

    private fun note(line: String) {
        Log.i(TAG, line)
        val stamped = "${TIME.format(LocalTime.now())}  $line"
        _log.update { (it + stamped).takeLast(MAX_LOG_LINES) }
    }

    private fun phoneInfo() = PhoneInfo(
        apiLevel = Build.VERSION.SDK_INT,
        model = Build.MODEL,
        region = Locale.getDefault().language.take(2).uppercase(Locale.ROOT).ifEmpty { "EN" },
    )

    private companion object {
        const val TAG = "OpenMemeBand"
        val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        const val HANDSHAKE_TIMEOUT_MS = 20_000L
        const val MAX_LOG_LINES = 40
        val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT)
    }
}
