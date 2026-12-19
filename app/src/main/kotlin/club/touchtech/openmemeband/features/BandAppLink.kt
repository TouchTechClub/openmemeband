package club.touchtech.openmemeband.features

import club.touchtech.openmemeband.data.BandConnection
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.BandApp
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.QuickApps
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Talks to our own apps on the band (spec-watchfaces-apps.md §2.3). Each time one of them
 * starts, the band asks whether its phone side is there (20/6); we say yes (20/7 status 1),
 * which connects the app's `system.interconnect`. Then 20/8 carries our messages and 20/9
 * theirs. Payloads are UTF-8 JSON with a `t` field.
 *
 * The band drops what an app sends in its first moments, so our apps repeat `hello` until we
 * answer `welcome` (bandapp/shared/link.js). That answer is sent here, for every app of ours.
 *
 * Features register a [Handler] for their app's package.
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

    private var sent = 0
    private var received = 0
    private var opens = 0
    private var asks = 0
    private var hellos = 0

    @Volatile private var announced = false

    fun register(packageName: String, handler: Handler) {
        handlers[packageName] = handler
    }

    fun installed(packageName: String): BandApp? = apps.value?.firstOrNull { it.packageName == packageName }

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

    fun onDisconnected() {
        announced = false
    }

    fun onBand(event: Incoming) {
        when (event) {
            is Incoming.AppStatusRequest -> onStatusRequest(event)
            is Incoming.AppList -> if (!event.failed) announce(event.apps)
            is Incoming.AppMessage -> onMessage(event)
            else -> Unit
        }
    }

    /** First real app list after login (an error is no list): say we're here for our apps on the band. */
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
        LogBook.i("Message from another band app, ${event.payload.size} bytes")
    }

    /** The `t` of a message, without keeping or logging anything else from it. */
    private fun kindOf(payload: ByteArray): String? =
        runCatching { JSONObject(payload.decodeToString()).optString("t") }.getOrNull()

    private fun fingerprintOf(app: BandApp): ByteArray? = fingerprints[app.packageName] ?: app.fingerprint

    private fun withFingerprint(app: BandApp): BandApp =
        fingerprints[app.packageName]?.let { BandApp(app.packageName, app.name, app.versionCode, app.canRemove, it) } ?: app

    private fun label(pkg: String): String = when {
        pkg.startsWith(OUR_PREFIX) -> pkg.removePrefix("$OUR_PREFIX.")
        else -> "other app, not answered"
    }

    fun report(): List<String> = listOf(
        "Band apps: $asks status asks, $opens opens, $sent sent, $received received, $hellos hellos welcomed",
    )

    companion object {
        const val OUR_PREFIX = "club.touchtech.openmemeband"
        private val WELCOME = JSONObject().put("t", "welcome").toString()
    }
}
