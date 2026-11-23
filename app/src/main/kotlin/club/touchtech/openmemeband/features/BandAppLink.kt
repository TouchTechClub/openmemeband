package club.touchtech.openmemeband.features

import club.touchtech.openmemeband.data.BandConnection
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.BandApp
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.QuickApps
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/** One message to or from a band app, for the test card. */
data class AppLine(val time: String, val fromBand: Boolean, val text: String)

/**
 * Talks to our own apps on the band (20/4 open, 20/8 and 20/9 messages, 20/7 end;
 * spec-watchfaces-apps.md §2.3). For now only the probe app, which reports what the band lets
 * quick apps do. Payloads are JSON in UTF-8 on our side; what the band hands the app is what the
 * probe is there to find out.
 */
class BandAppLink(
    private val connection: BandConnection,
    private val scope: CoroutineScope,
    private val apps: StateFlow<List<BandApp>?>,
) {
    private val _lines = MutableStateFlow<List<AppLine>>(emptyList())
    val lines: StateFlow<List<AppLine>> = _lines.asStateFlow()

    private val _launched = MutableStateFlow(false)
    val launched: StateFlow<Boolean> = _launched.asStateFlow()

    private var sent = 0
    private var received = 0
    private var launches = 0
    private var pongs = 0
    @Volatile private var announced = false

    fun probe(): BandApp? = apps.value?.firstOrNull { it.packageName == PROBE }

    fun openProbe(): Boolean {
        val app = probe() ?: return false
        _launched.value = false
        launches++
        add(false, "→ open")
        return connection.send(QuickApps.launch(app), "open band app")
    }

    fun sendTest(): Boolean {
        val n = sent + 1
        return sendToProbe(JSONObject().put("t", "hi").put("n", n).put("at", System.currentTimeMillis()).toString())
    }

    /** 20/7 status 2: tell the probe its phone side went away (to test onclose). */
    fun endSession(): Boolean {
        val app = probe() ?: return false
        _launched.value = false
        add(false, "→ phone status: disconnected")
        return connection.send(QuickApps.phoneAppStatus(app.packageName, app.fingerprint, QuickApps.STATUS_DISCONNECTED), "band app phone status")
    }

    /** First app list after login: say we're here for our apps on the band. */
    private fun announce(list: List<BandApp>) {
        if (announced) return
        announced = true
        list.filter { it.packageName.startsWith(OUR_PREFIX) }.forEach {
            connection.send(QuickApps.phoneAppStatus(it.packageName, it.fingerprint, QuickApps.STATUS_CONNECTED), "band app phone status")
        }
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

    /**
     * 20/6: a band app started and asks if its phone side is there. Ours always are; other
     * people's apps get no answer, as before, since we can't speak for their phone apps.
     */
    private fun onStatusRequest(event: Incoming.AppStatusRequest) {
        val ours = event.packageName.startsWith(OUR_PREFIX)
        LogBook.i("Band app asks for its phone side: ${if (event.packageName == PROBE) "probe" else if (ours) "ours" else "other app, not answered"}")
        if (!ours) return
        if (event.packageName == PROBE) {
            _launched.value = true
            add(true, "← app started, asks for phone")
            add(false, "→ phone status: connected")
        }
        connection.send(QuickApps.phoneAppStatus(event.packageName, event.fingerprint, QuickApps.STATUS_CONNECTED), "band app phone status")
    }

    private fun onMessage(event: Incoming.AppMessage) {
        received++
        if (event.packageName != PROBE) {
            // Someone else's app: length only.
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
            scope.launch { sendToProbe(JSONObject().put("t", "pong").put("n", json.opt("n")).toString()) }
        }
    }

    private fun sendToProbe(text: String): Boolean {
        val app = probe() ?: return false
        sent++
        add(false, "→ $text")
        return connection.send(QuickApps.message(app, text.encodeToByteArray()), "band app message")
    }

    private fun add(fromBand: Boolean, text: String) {
        _lines.update { (listOf(AppLine(TIME.format(LocalTime.now()), fromBand, text.take(SHOW_CHARS))) + it).take(MAX_LINES) }
    }

    fun report(): List<String> = listOf(
        "Band app link: probe ${if (probe() != null) "installed" else "not installed"}, $launches opens, $sent sent, $received received, $pongs pongs",
    )

    companion object {
        const val PROBE = "club.touchtech.openmemeband.probe"
        private const val OUR_PREFIX = "club.touchtech.openmemeband"
        private const val MAX_LINES = 30
        private const val SHOW_CHARS = 600
        private const val LOG_CHARS = 1500
        private val TIME = DateTimeFormatter.ofPattern("HH:mm:ss")
    }
}
