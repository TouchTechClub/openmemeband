package club.touchtech.openmemeband.data

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Context
import android.os.Build
import androidx.annotation.RequiresPermission
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.activity.WorkoutMessage
import club.touchtech.openmemeband.protocol.auth.AuthKey
import club.touchtech.openmemeband.protocol.features.BandCapabilities
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.messages.BatteryStatus
import club.touchtech.openmemeband.protocol.messages.DeviceInfo
import club.touchtech.openmemeband.protocol.messages.PhoneInfo
import club.touchtech.openmemeband.protocol.session.BandEvent
import club.touchtech.openmemeband.protocol.session.BandSession
import club.touchtech.openmemeband.protocol.session.Failure
import club.touchtech.openmemeband.protocol.session.Stage
import club.touchtech.openmemeband.protocol.wire.ProtoDump
import java.io.IOException
import java.time.Instant
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface LinkState {
    data object Idle : LinkState
    data object Connecting : LinkState
    data class LoggingIn(val stage: Stage) : LinkState

    /** [address]: the band this link is to. */
    data class Connected(val info: DeviceInfo? = null, val battery: BatteryStatus? = null, val address: String? = null) : LinkState

    /** Between attempts. [lastError] is why the previous attempt ended; null for a clean start. */
    data class Waiting(val lastError: LinkError?, val retryAtMillis: Long?) : LinkState

    /** Stopped for good until the user acts: wrong key, unpaired band, missing permission. */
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
    BLUETOOTH_OFF,
    NO_PERMISSION,
    ;

    /** Retrying won't help; the user has to fix something first. */
    val isFatal: Boolean get() = this in setOf(WRONG_KEY, NOT_BOUND, UNSUPPORTED, REJECTED, NO_PERMISSION)
}

/** Why [BandConnection.sendBulkPaced] stopped before the end; [reason] is for the log. */
enum class UploadError(val reason: String) {
    CANCELLED("the band cancelled the upload"),

    /** Our own side ended it: the job was cancelled. */
    STOPPED("the upload was stopped"),
    LINK_DOWN("the link went down"),
    NO_ACKS("the band stopped acknowledging"),
}

private class UploadStopped(val why: UploadError) : Exception(why.reason)

/** A command from the band we don't handle yet, decoded generically for the inspector. */
data class RawCommand(val time: String, val type: Int, val subtype: Int, val dump: String, val redactedDump: String)

/** The capability words one login sent, and the band ([address]) that sent them. */
data class CapabilityReport(val address: String, val words: BandCapabilities)

/**
 * One login to one band: the band's [address], and a number no other login in this run shares, so
 * a reconnect to the same band is a different owner.
 */
data class LinkOwner(val address: String, val login: Long)

/** One battery reading, the band ([address]) it came from, and when ([at], seconds since 1970). */
data class BatteryReading(val address: String, val at: Long, val status: BatteryStatus)

/** A command the band sent, with the login ([owner]) it came in on. */
data class FromBand(val owner: LinkOwner, val event: Incoming)

/** The part of the link a feature reads and writes the band through, so the feature can be tested without one. */
interface BandLink {
    /** The login under way or up now; null between connections. */
    val owner: LinkOwner?

    /** Logged in and ready for commands. */
    val isReady: Boolean

    /**
     * Sends an encoded command; false when not logged in. With [to], only while that is still the
     * login that's up. See [BandConnection.send].
     */
    fun send(bytes: ByteArray, label: String, quiet: Boolean = false, to: LinkOwner? = null): Boolean
}

/** How one connection attempt ended. */
data class Outcome(val error: LinkError, val reachedReady: Boolean)

/**
 * Bluetooth serial connection to the band. [runOnce] opens the socket, logs in, and keeps the
 * link until it drops or the caller is cancelled. [BandManager] runs it in a reconnect loop.
 */
class BandConnection(private val context: Context, private val is24Hour: () -> Boolean) : BandLink {
    private val _state = MutableStateFlow<LinkState>(LinkState.Idle)
    val state: StateFlow<LinkState> = _state.asStateFlow()

    private val _inbox = MutableStateFlow<List<RawCommand>>(emptyList())

    /** Newest first. */
    val inbox: StateFlow<List<RawCommand>> = _inbox.asStateFlow()

    @Volatile
    private var session: BandSession? = null

    @Volatile
    private var _owner: LinkOwner? = null

    /**
     * The login under way or up now; null between connections. Set before that login's session
     * starts and cleared after it ends, so an event tagged with an older login never matches it.
     */
    override val owner: LinkOwner? get() = _owner

    /** Counts logins in this run, for [LinkOwner.login]. */
    private val logins = AtomicLong()

    private val _incoming = MutableSharedFlow<FromBand>(extraBufferCapacity = 64)

    /**
     * Decoded band-initiated commands for the feature handlers, each with the login it came in on.
     * Hot; nothing is replayed. An event can still be queued here after its login ended, so whoever
     * keeps or stores what it says checks [owner] first.
     */
    val incoming: SharedFlow<FromBand> = _incoming.asSharedFlow()

    private val _activity = MutableSharedFlow<BandEvent>(extraBufferCapacity = 256)

    /** Activity-file traffic from channel 5: whole files, chunk progress and dropped files. */
    val activity: SharedFlow<BandEvent> = _activity.asSharedFlow()

    private val _ready = MutableSharedFlow<Unit>(extraBufferCapacity = 4)

    /** Fires each time a login completes, after the clock sync, so features can push their state. */
    val ready: SharedFlow<Unit> = _ready.asSharedFlow()

    private val _battery = MutableSharedFlow<BatteryReading>(replay = 1, extraBufferCapacity = 16)

    /** Every battery reading, also when nothing changed since the last one (which [state] wouldn't show). */
    val battery: SharedFlow<BatteryReading> = _battery.asSharedFlow()

    override val isReady: Boolean get() = session?.stage == Stage.READY

    private val _capabilities = MutableStateFlow<BandCapabilities?>(null)

    /**
     * The capability words from this login, each null when the band left it out (set even when it
     * sent none, so a login always replaces the last one); null before login.
     */
    val capabilities: StateFlow<BandCapabilities?> = _capabilities.asStateFlow()

    private val _capabilityReport = MutableStateFlow<CapabilityReport?>(null)

    /**
     * The same words as [capabilities], with the band that sent them, so what they say is only
     * ever applied to that band; null before login.
     */
    val capabilityReport: StateFlow<CapabilityReport?> = _capabilityReport.asStateFlow()

    private val _unsupportedTransport = MutableStateFlow<Failure.UnsupportedTransport?>(null)

    /**
     * Set when the last login ended because the band answered with a transport version the app
     * can't speak (its version, or null when it sent none); cleared by the next login that works.
     */
    val unsupportedTransport: StateFlow<Failure.UnsupportedTransport?> = _unsupportedTransport.asStateFlow()

    /**
     * Another band was chosen: the last band's refusal, failure and capability words aren't about
     * it. The connection to the old band is stopping (its key is gone), so the link shows idle.
     */
    fun forgetBand() {
        _unsupportedTransport.value = null
        _capabilities.value = null
        _capabilityReport.value = null
        _state.update { if (it is LinkState.Failed) LinkState.Idle else it }
    }

    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    suspend fun runOnce(address: String, key: AuthKey): Outcome = withContext(Dispatchers.IO) {
        _state.value = LinkState.Connecting
        _capabilities.value = null
        _capabilityReport.value = null
        val device = context.getSystemService(BluetoothManager::class.java)?.adapter?.getRemoteDevice(address)
            ?: return@withContext Outcome(LinkError.CANT_REACH, false).also { note("No Bluetooth adapter") }
        val sock = try {
            device.createRfcommSocketToServiceRecord(SPP_UUID)
        } catch (e: IOException) {
            note("Couldn't create socket: ${e.message}")
            return@withContext Outcome(LinkError.CANT_REACH, false)
        }

        var ending: LinkError? = null
        var reachedReady = false

        coroutineScope {
            // Blocking socket calls ignore cancellation; closing the socket is what unblocks them.
            val closer = launch {
                try {
                    awaitCancellation()
                } finally {
                    runCatching { sock.close() }
                }
            }
            try {
                note("Opening serial link to ${device.name ?: address}")
                try {
                    sock.connect()
                } catch (e: IOException) {
                    note("Couldn't open the link: ${e.message}")
                    ending = LinkError.CANT_REACH
                    return@coroutineScope
                }
                note("Link open, logging in")
                _state.value = LinkState.LoggingIn(Stage.IDLE)

                val output = sock.outputStream
                val owner = LinkOwner(address, logins.incrementAndGet())
                val newSession = BandSession(
                    authKey = key,
                    phone = phoneInfo(),
                    send = { bytes ->
                        synchronized(output) {
                            output.write(bytes)
                            output.flush()
                        }
                    },
                    onEvent = { event ->
                        when (event) {
                            is BandEvent.StageChanged -> {
                                note("Stage: ${event.stage.name.lowercase()}")
                                when (event.stage) {
                                    Stage.READY -> {
                                        reachedReady = true
                                        _unsupportedTransport.value = null
                                        _state.value = LinkState.Connected(address = address)
                                        afterLogin()
                                    }
                                    Stage.FAILED, Stage.IDLE -> Unit
                                    else -> _state.value = LinkState.LoggingIn(event.stage)
                                }
                            }
                            is BandEvent.Failed -> {
                                ending = event.failure.toLinkError()
                                (event.failure as? Failure.UnsupportedTransport)?.let { _unsupportedTransport.value = it }
                                note("Login failed: ${event.failure}")
                                runCatching { sock.close() }
                            }
                            is BandEvent.Capabilities -> onCapabilities(address, event)
                            else -> onEvent(event, owner)
                        }
                    },
                )
                _owner = owner
                session = newSession

                launch {
                    delay(HANDSHAKE_TIMEOUT_MS)
                    if (newSession.stage != Stage.READY) {
                        ending = ending ?: LinkError.TIMEOUT
                        note("No answer during ${newSession.stage.name.lowercase()}")
                        runCatching { sock.close() }
                    }
                }
                launch {
                    // Keeps the battery figure fresh, and doubles as a keep-alive.
                    while (true) {
                        delay(BATTERY_REFRESH_MS)
                        if (newSession.stage == Stage.READY) runCatching { newSession.requestBattery() }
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
                    note("Band closed the link")
                } catch (e: IOException) {
                    if (ending == null) note("Link lost: ${e.message}")
                }
            } finally {
                session = null
                _owner = null
                // Stops the closer, the login watchdog and the battery ticker so the scope can finish.
                coroutineContext.cancelChildren()
            }
        }
        Outcome(ending ?: LinkError.DISCONNECTED, reachedReady)
    }

    /** Re-sends the phone's time and zone, e.g. after the user changes them. */
    fun syncClock() {
        val s = session?.takeIf { it.stage == Stage.READY } ?: return
        runCatching { s.setClock(ZonedDateTime.now(), is24Hour()) }
            .onSuccess { note("Clock synced") }
            .onFailure { note("Clock sync failed: ${it.message}") }
    }

    /**
     * Sends an encoded command built by a feature. [label] goes in the log, so it must never
     * contain message text. Returns false when not logged in. [quiet] skips the "Sent" log line,
     * for once-a-second traffic. With [to], it goes only while that is still the login that's up,
     * so a read or retry started for one login never goes out on the next one.
     */
    override fun send(bytes: ByteArray, label: String, quiet: Boolean, to: LinkOwner?): Boolean = send(bytes, label, quiet, to) {}

    /** Like [send], and calls [onLost] when it was accepted (true) but then couldn't be written because the link went down. */
    fun send(bytes: ByteArray, label: String, quiet: Boolean = false, to: LinkOwner? = null, onLost: () -> Unit): Boolean {
        val s = session?.takeIf { it.stage == Stage.READY && (to == null || _owner == to) }
            ?: return false.also { note("Not connected, dropped $label") }
        // Socket writes can block when the link degrades; never do them on the caller's (often main) thread.
        writer.execute {
            if (s.stage != Stage.READY) {
                note("Link went down, dropped $label")
                return@execute onLost()
            }
            runCatching { s.sendEncoded(bytes) }
                .onSuccess { if (!quiet) note("Sent $label") }
                .onFailure {
                    note("Sending $label failed: ${it.message}")
                    onLost()
                }
        }
        return true
    }

    /** Sends upload parts on the bulk channel, in order, after the band accepted the upload. */
    fun sendBulk(parts: List<ByteArray>, label: String): Boolean {
        val s = session?.takeIf { it.stage == Stage.READY } ?: return false.also { note("Not connected, dropped $label") }
        writer.execute {
            var bytes = 0
            runCatching { parts.forEach { bytes += it.size; if (s.stage == Stage.READY) s.sendBulk(it) } }
                .onSuccess { note("Sent $label (${parts.size} parts, $bytes bytes)") }
                .onFailure { note("Sending $label failed: ${it.message}") }
        }
        return true
    }

    /**
     * Sends a large upload (a watch face or band app) on its own thread so commands keep flowing,
     * keeping at most [UPLOAD_WINDOW] frames unacknowledged so the band isn't flooded. [cancelled]
     * is the band calling it off; once [active] is false (the job was cancelled) nothing more is
     * sent and [onProgress] isn't called again. [onProgress] gets parts sent and the total;
     * [onDone] gets null on success or why it stopped.
     */
    fun sendBulkPaced(
        parts: List<ByteArray>,
        label: String,
        cancelled: () -> Boolean,
        active: () -> Boolean,
        onProgress: (Int, Int) -> Unit,
        onDone: (UploadError?) -> Unit,
    ): Boolean {
        val s = session?.takeIf { it.stage == Stage.READY } ?: return false.also { note("Not connected, dropped $label") }

        // The link is up while this login's session is still the current one.
        fun up() = s.stage == Stage.READY && session === s
        uploader.execute {
            var bytes = 0
            val error = runCatching {
                parts.forEachIndexed { i, part ->
                    if (cancelled()) throw UploadStopped(UploadError.CANCELLED)
                    var waited = 0L
                    while (s.inFlight() >= UPLOAD_WINDOW) {
                        // The band's own cancel can come in while the window is full: stop waiting for acks.
                        if (cancelled()) throw UploadStopped(UploadError.CANCELLED)
                        if (!active()) throw UploadStopped(UploadError.STOPPED)
                        if (!up()) throw UploadStopped(UploadError.LINK_DOWN)
                        if (waited >= UPLOAD_STALL_MS) throw UploadStopped(UploadError.NO_ACKS)
                        Thread.sleep(5)
                        waited += 5
                    }
                    if (!up()) throw UploadStopped(UploadError.LINK_DOWN)
                    if (!active()) throw UploadStopped(UploadError.STOPPED)
                    // Checked again right before each part, so a cancel during the wait doesn't let one more (maybe the last) go.
                    if (cancelled()) throw UploadStopped(UploadError.CANCELLED)
                    s.sendBulk(part)
                    bytes += part.size
                    if (active()) onProgress(i + 1, parts.size)
                }
            }.exceptionOrNull()
            if (error == null) note("Sent $label (${parts.size} parts, $bytes bytes)")
            else note("Sending $label failed: ${error.message}")
            onDone(error?.let { (it as? UploadStopped)?.why ?: UploadError.LINK_DOWN })
        }
        return true
    }

    private val uploader = Executors.newSingleThreadExecutor { Thread(it, "band-upload").apply { isDaemon = true } }

    /** One thread for all feature writes, so they stay in order. */
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "band-writer").apply { isDaemon = true } }

    /** Sends a bare `Command{type, subtype}`; replies show up in [inbox] unless we already decode them. */
    fun request(type: Int, subtype: Int): Boolean {
        val s = session?.takeIf { it.stage == Stage.READY } ?: return false
        return runCatching { s.request(type, subtype) }
            .onSuccess { note("Sent request $type/$subtype") }
            .onFailure { note("Request $type/$subtype failed: ${it.message}") }
            .isSuccess
    }

    fun clearInbox() {
        _inbox.value = emptyList()
    }

    fun refreshBattery() {
        val s = session?.takeIf { it.stage == Stage.READY } ?: return
        runCatching { s.requestBattery() }.onFailure { note("Battery request failed: ${it.message}") }
    }

    fun showWaiting(lastError: LinkError?, retryAtMillis: Long?) {
        _state.value = LinkState.Waiting(lastError, retryAtMillis)
    }

    fun showFailed(error: LinkError) {
        _state.value = LinkState.Failed(error)
    }

    /** Back to idle, unless we're showing a failure the user still needs to see. */
    fun showStopped() {
        _state.update { if (it is LinkState.Failed) it else LinkState.Idle }
    }

    fun note(line: String) = LogBook.i(line)

    private fun afterLogin() {
        val s = session ?: return
        runCatching {
            s.setClock(ZonedDateTime.now(), is24Hour())
            note("Clock synced")
            s.requestDeviceInfo()
            s.requestBattery()
        }.onFailure { note("Post-login requests failed: ${it.message}") }
        _ready.tryEmit(Unit)
    }

    private fun onEvent(event: BandEvent, owner: LinkOwner) {
        when (event) {
            is BandEvent.Info -> {
                note("Device: ${event.info.model}, firmware ${event.info.firmware}")
                updateConnected { it.copy(info = event.info) }
            }
            is BandEvent.Battery -> {
                // BatteryHistory.fromLog reads the start of this line back; keep its shape.
                note(
                    "Battery: ${event.status.levelPercent}%${if (event.status.charging == true) ", charging" else ""}" +
                        (event.status.lastChargeAt?.let { "; band's last charge ${Instant.ofEpochSecond(it)}" } ?: ""),
                )
                updateConnected { it.copy(battery = event.status) }
                _battery.tryEmit(BatteryReading(owner.address, System.currentTimeMillis() / 1000, event.status))
            }
            is BandEvent.Charging -> {
                note("Band: ${if (event.charging) "on" else "off"} the charger")
                // Read the level right away, so the start and end of a charge are known to the minute.
                if ((_state.value as? LinkState.Connected)?.battery?.charging != event.charging) {
                    updateConnected { it.copy(battery = it.battery?.copy(charging = event.charging)) }
                    refreshBattery()
                }
            }
            is BandEvent.Unhandled -> {
                val decoded = Incoming.parse(event.type, event.subtype, event.command)
                if (decoded != null) {
                    // Once-a-second streams: delivered, not logged. Phone-usage requests are logged once by the feature hub.
                    val quiet = decoded is Incoming.Realtime ||
                        (decoded is Incoming.Workout && decoded.message is WorkoutMessage.Stats) ||
                        decoded is Incoming.PhoneUsageRequest
                    // Class name only: the decoded value can hold message text or phone numbers.
                    if (!quiet) note("Band: ${event.type}/${event.subtype} ${decoded.javaClass.simpleName}")
                    _incoming.tryEmit(FromBand(owner, decoded))
                    return
                }
                note("Unhandled command ${event.type}/${event.subtype}")
                val entry = RawCommand(
                    time = TIME.format(LocalTime.now()),
                    type = event.type,
                    subtype = event.subtype,
                    dump = ProtoDump.describe(event.command),
                    redactedDump = ProtoDump.describe(event.command, redact = true),
                )
                _inbox.update { (listOf(entry) + it).take(MAX_INBOX) }
            }
            is BandEvent.ActivityFileReceived, is BandEvent.ActivityChunk, is BandEvent.ActivityFileError -> {
                if (!_activity.tryEmit(event)) note("Activity event dropped: $event")
            }
            is BandEvent.Capabilities, is BandEvent.StageChanged, is BandEvent.Failed -> Unit
        }
    }

    private fun onCapabilities(address: String, event: BandEvent.Capabilities) {
        fun hex(word: Long?) = word?.let { "0x" + java.lang.Long.toUnsignedString(it, 16) } ?: "none"
        note("Band capabilities: ${hex(event.device)}, v2 ${hex(event.v2)}, v3 ${hex(event.v3)}")
        val words = BandCapabilities(event.device, event.v2, event.v3)
        _capabilityReport.value = CapabilityReport(address, words)
        _capabilities.value = words
    }

    private fun updateConnected(change: (LinkState.Connected) -> LinkState.Connected) =
        _state.update { if (it is LinkState.Connected) change(it) else it }

    private fun Failure.toLinkError() = when (this) {
        Failure.WrongKey -> LinkError.WRONG_KEY
        Failure.NotBound -> LinkError.NOT_BOUND
        is Failure.UnsupportedTransport -> LinkError.UNSUPPORTED
        is Failure.Rejected -> LinkError.REJECTED
        is Failure.Protocol -> LinkError.PROTOCOL
    }

    private fun phoneInfo() = PhoneInfo(
        apiLevel = Build.VERSION.SDK_INT,
        model = Build.MODEL,
        region = Locale.getDefault().language.take(2).uppercase(Locale.ROOT).ifEmpty { "EN" },
    )

    private companion object {
        val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        const val HANDSHAKE_TIMEOUT_MS = 20_000L
        const val UPLOAD_WINDOW = 16
        const val UPLOAD_STALL_MS = 40_000L
        const val BATTERY_REFRESH_MS = 15 * 60_000L
        const val MAX_INBOX = 30
        val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT)
    }
}
