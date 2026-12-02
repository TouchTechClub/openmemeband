package club.touchtech.openmemeband.features

import club.touchtech.openmemeband.data.BandConnection
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.BandApp
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.QuickApps
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject

/** One message to or from a band app, for the test card. */
data class AppLine(val time: String, val fromBand: Boolean, val text: String)

/**
 * Talks to our own apps on the band (spec-watchfaces-apps.md §2.3). Each time one of them
 * starts, the band asks whether its phone side is there (20/6); we say yes (20/7 status 1),
 * which connects the app's `system.interconnect`. Then 20/8 carries our messages and 20/9
 * theirs. Payloads are UTF-8 JSON with a `t` field.
 *
 * The band drops what an app sends in its first moments, so our apps repeat `hello` until we
 * answer `welcome` (bandapp/shared/link.js). That answer is sent here, for every app of ours.
 *
 * Features register a [Handler] for their app's package. The probe is handled here.
 */
class BandAppLink(
    private val connection: BandConnection,
    private val scope: CoroutineScope,
    private val apps: StateFlow<List<BandApp>?>,
) {
    interface Handler {
        /** The app started and was told we're here: it can take messages now. */
        fun onConnected()

        /** The app sent us something. Don't log its contents unless the app only sends diagnostics. */
        fun onMessage(payload: ByteArray)
    }

    private val handlers = ConcurrentHashMap<String, Handler>()

    /** The fingerprint the band last sent with each app's 20/6, which may be fresher than the list's. */
    private val fingerprints = ConcurrentHashMap<String, ByteArray>()

    private val _lines = MutableStateFlow<List<AppLine>>(emptyList())
    val lines: StateFlow<List<AppLine>> = _lines.asStateFlow()

    private val _launched = MutableStateFlow(false)
    val launched: StateFlow<Boolean> = _launched.asStateFlow()

    private var sent = 0
    private var received = 0
    private var opens = 0
    private var pongs = 0
    private var asks = 0
    private var hellos = 0

    @Volatile private var announced = false

    fun register(packageName: String, handler: Handler) {
        handlers[packageName] = handler
    }

    fun installed(packageName: String): BandApp? = apps.value?.firstOrNull { it.packageName == packageName }

    fun probe(): BandApp? = installed(PROBE)

    /** 20/4: open the app on the band. It then asks for us (20/6), and the handler hears onConnected. */
    fun open(packageName: String): Boolean {
        val app = installed(packageName) ?: return false
        opens++
        return connection.send(QuickApps.launch(withFingerprint(app)), "open band app")
    }

    /** 20/8 to [packageName]. False if the app isn't on the band or we're not connected. */
    fun send(packageName: String, text: String): Boolean {
        val app = installed(packageName) ?: return false
        sent++
        return connection.send(QuickApps.message(withFingerprint(app), text.encodeToByteArray()), "band app message", quiet = true)
    }

    fun openProbe(): Boolean {
        _launched.value = false
        add(false, "→ open")
        return open(PROBE)
    }

    fun sendTest(): Boolean =
        sendToProbe(JSONObject().put("t", "hi").put("n", sent + 1).put("at", System.currentTimeMillis()).toString())

    /** 20/7 status 2: tell the probe its phone side went away (to test onclose). */
    fun endSession(): Boolean {
        val app = probe() ?: return false
        _launched.value = false
        add(false, "→ phone status: disconnected")
        return connection.send(QuickApps.phoneAppStatus(app.packageName, fingerprintOf(app), QuickApps.STATUS_DISCONNECTED), "band app phone status")
    }

    fun clear() {
        _lines.value = emptyList()
    }

    fun onDisconnected() {
        _launched.value = false
        announced = false
    }

    fun onBand(event: Incoming) {
        when (event) {
            is Incoming.AppStatusRequest -> onStatusRequest(event)
            is Incoming.AppList -> announce(event.apps)
            is Incoming.AppMessage -> onMessage(event)
            else -> Unit
        }
    }

    /** First app list after login: say we're here for our apps on the band. */
    private fun announce(list: List<BandApp>) {
        if (announced) return
        announced = true
        list.filter { it.packageName.startsWith(OUR_PREFIX) }.forEach {
            connection.send(QuickApps.phoneAppStatus(it.packageName, fingerprintOf(it), QuickApps.STATUS_CONNECTED), "band app phone status")
        }
    }

    /**
     * 20/6: a band app started and asks if its phone side is there. Ours always are; other
     * people's apps get no answer, since we can't speak for their phone apps.
     */
    private fun onStatusRequest(event: Incoming.AppStatusRequest) {
        asks++
        val ours = event.packageName.startsWith(OUR_PREFIX)
        LogBook.i("Band app asks for its phone side: ${label(event.packageName)}")
        if (!ours) return
        event.fingerprint?.let { fingerprints[event.packageName] = it }
        connection.send(QuickApps.phoneAppStatus(event.packageName, event.fingerprint, QuickApps.STATUS_CONNECTED), "band app phone status")
        if (event.packageName == PROBE) {
            _launched.value = true
            add(true, "← app started, asks for phone")
            add(false, "→ phone status: connected")
        }
        handlers[event.packageName]?.let { h -> scope.launch { runCatching { h.onConnected() }.onFailure { LogBook.w("Band app handler failed", it) } } }
    }

    private fun onMessage(event: Incoming.AppMessage) {
        received++
        if (event.packageName.startsWith(OUR_PREFIX) && kindOf(event.payload) == "hello") {
            hellos++
            send(event.packageName, WELCOME)
        }
        handlers[event.packageName]?.let { h ->
            scope.launch { runCatching { h.onMessage(event.payload) }.onFailure { LogBook.w("Band app handler failed", it) } }
            return
        }
        if (event.packageName != PROBE) {
            LogBook.i("Message from another band app, ${event.payload.size} bytes")
            return
        }
        val text = event.payload.decodeToString()
        // The probe only sends its own diagnostics, never user data, so its text is safe to log.
        LogBook.i("Probe says (${event.payload.size} bytes): ${text.take(LOG_CHARS)}")
        add(true, "← $text")
        val json = runCatching { JSONObject(text) }.getOrNull() ?: return
        if (json.optString("t") == "ping") {
            pongs++
            sendToProbe(JSONObject().put("t", "pong").put("n", json.opt("n")).toString())
        }
    }

    /** The `t` of a message, without keeping or logging anything else from it. */
    private fun kindOf(payload: ByteArray): String? =
        runCatching { JSONObject(payload.decodeToString()).optString("t") }.getOrNull()

    private fun sendToProbe(text: String): Boolean {
        add(false, "→ $text")
        return send(PROBE, text)
    }

    private fun fingerprintOf(app: BandApp): ByteArray? = fingerprints[app.packageName] ?: app.fingerprint

    private fun withFingerprint(app: BandApp): BandApp =
        fingerprints[app.packageName]?.let { BandApp(app.packageName, app.name, app.versionCode, app.canRemove, it) } ?: app

    private fun label(pkg: String): String = when {
        pkg == PROBE -> "probe"
        pkg.startsWith(OUR_PREFIX) -> pkg.removePrefix("$OUR_PREFIX.")
        else -> "other app, not answered"
    }

    private fun add(fromBand: Boolean, text: String) {
        _lines.update { (listOf(AppLine(TIME.format(LocalTime.now()), fromBand, text.take(SHOW_CHARS))) + it).take(MAX_LINES) }
    }

    fun report(): List<String> = listOf(
        "Band apps: probe ${if (probe() != null) "installed" else "not installed"}; $asks status asks, $opens opens, $sent sent, $received received, $hellos hellos welcomed, $pongs pongs",
    )

    companion object {
        const val OUR_PREFIX = "club.touchtech.openmemeband"
        const val PROBE = "$OUR_PREFIX.probe"
        private const val MAX_LINES = 30
        private val WELCOME = JSONObject().put("t", "welcome").toString()
        private const val SHOW_CHARS = 600
        private const val LOG_CHARS = 1500
        private val TIME = DateTimeFormatter.ofPattern("HH:mm:ss")
    }
}
