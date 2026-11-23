package club.touchtech.openmemeband.features

import android.app.Notification
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.service.notification.StatusBarNotification
import android.util.Base64
import club.touchtech.openmemeband.diagnostics.LogBook
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/**
 * Turn-by-turn directions on the band: Google Maps' navigation notification, sent to our
 * navigation band app, which keeps the screen on while directions run.
 *
 * Maps puts the distance to the next step in the title, the road or instruction in the text and
 * "13 min · 4.6 km · 11:55 ETA" in the sub-text; the turn itself is only in the large icon, so the
 * icon goes over as a picture (and as a coarse bitmap the band app can draw if pictures fail).
 *
 * Nothing from these notifications is logged: place names are private. Logs hold counts only.
 */
class MapsNavigation(
    private val context: Context,
    private val link: BandAppLink,
    private val scope: CoroutineScope,
) : BandAppLink.Handler {

    /** What the phone card shows. */
    data class Status(val active: Boolean = false, val bandAppInstalled: Boolean = false, val imageMode: String? = null)

    private data class Step(val distance: String, val text: String, val eta: List<String>, val iconKey: String?)

    private class Icon(val key: String, val png: String, val grid: String)

    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status.asStateFlow()

    @Volatile private var step: Step? = null
    @Volatile private var icon: Icon? = null
    @Volatile private var navKey: String? = null

    /** Icon key the band app has had in this session, so the picture goes once per turn. */
    @Volatile private var iconSentKey: String? = null
    private var pending: Job? = null
    private var lastSentAt = 0L
    private var lastSentJson: String? = null

    private val shapesSeen = java.util.Collections.synchronizedSet(HashSet<String>())
    private var updates = 0
    private var sends = 0
    private var opens = 0
    private var iconsSent = 0

    init {
        link.register(NAV_APP, this)
    }

    private fun bandApp() = link.installed(NAV_APP)

    /** True if this was a Maps navigation notification (handled here, not forwarded). */
    fun onPosted(sbn: StatusBarNotification): Boolean {
        if (sbn.packageName != MAPS) return false
        val n = sbn.notification
        val e = n.extras
        logShape(sbn)
        val sub = e.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.replace('\u00A0', ' ').orEmpty()
        val eta = sub.split('·').map { it.trim() }.filter { it.isNotEmpty() }
        // Maps' layout differs between versions: older ones put "13 min · 4.6 km · 11:55 ETA" in the
        // sub-text; newer ones may use the navigation category or a live-update style instead.
        val looksLikeNav = eta.size >= 3 || n.category == Notification.CATEGORY_NAVIGATION ||
            (sbn.isOngoing && n.channelId?.contains("navigation", ignoreCase = true) == true)
        if (!looksLikeNav) return false
        val distance = e.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().trim()
        val text = (e.getCharSequence(Notification.EXTRA_TEXT) ?: e.getCharSequence(Notification.EXTRA_BIG_TEXT))?.toString().orEmpty().trim()
        if (distance.isEmpty() && text.isEmpty()) return false

        val ic = runCatching { renderIcon(n) }.onFailure { LogBook.w("Navigation icon failed", it) }.getOrNull()
        if (ic != null) icon = ic
        val next = Step(distance, text, eta, ic?.key ?: icon?.key)
        updates++
        val starting = navKey == null
        navKey = sbn.key
        if (next == step) return true
        step = next
        _status.value = Status(active = true, bandAppInstalled = bandApp() != null, imageMode = _status.value.imageMode)
        if (bandApp() == null) return true
        if (starting) {
            iconSentKey = null
            opens++
            LogBook.i("Navigation started: opening the band app")
            link.open(NAV_APP) // the app then asks for us; onConnected sends the step
        }
        schedule()
        return true
    }

    /**
     * The layout of each new kind of Maps notification, once: which fields are filled and how
     * long they are, the category, channel and style. Never the text itself.
     */
    private fun logShape(sbn: StatusBarNotification) {
        val n = sbn.notification
        val e = n.extras
        val fields = e.keySet().sorted().joinToString(" ") { k ->
            when (val v = e.get(k)) {
                null -> "$k=null"
                is CharSequence -> "$k(${v.length}${if (k == Notification.EXTRA_SUB_TEXT) ",dots=" + v.count { it == '·' } else ""})"
                is Boolean, is Int, is Long -> "$k=$v"
                is Array<*> -> "$k[${v.size}]"
                else -> "$k:${v.javaClass.simpleName}"
            }
        }
        val shape = "ongoing=${sbn.isOngoing} localOnly=${n.flags and Notification.FLAG_LOCAL_ONLY != 0} " +
            "category=${n.category} channel=${n.channelId} largeIcon=${n.getLargeIcon() != null} " +
            "actions=${n.actions?.size ?: 0} contentView=${n.contentView != null} $fields"
        if (shapesSeen.add(shape.replace(Regex("\\(\\d+"), "("))) LogBook.i("Maps notification layout: $shape")
    }

    fun onRemoved(sbn: StatusBarNotification) {
        if (sbn.packageName != MAPS || sbn.key != navKey) return
        navKey = null
        step = null
        pending?.cancel()
        _status.value = Status(active = false, bandAppInstalled = bandApp() != null, imageMode = _status.value.imageMode)
        LogBook.i("Navigation ended after $updates updates")
        if (bandApp() != null) link.send(NAV_APP, JSONObject().put("t", "end").toString())
    }

    override fun onConnected() {
        iconSentKey = null
        lastSentJson = null
        sendNow()
    }

    override fun onMessage(payload: ByteArray) {
        // Our nav app only sends its own state and codes, never the directions back.
        val json = runCatching { JSONObject(payload.decodeToString()) }.getOrNull() ?: return
        when (json.optString("t")) {
            "hello" -> {
                iconSentKey = null
                lastSentJson = null
                sendNow()
            }
            "need" -> {
                iconSentKey = null
                lastSentJson = null
                sendNow()
            }
            "img" -> {
                val mode = json.optString("m")
                LogBook.i("Navigation band app draws arrows with: $mode")
                _status.value = _status.value.copy(imageMode = mode)
            }
        }
    }

    /** At most one send per [MIN_GAP_MS]; Maps re-posts the notification every second or so. */
    private fun schedule() {
        if (pending?.isActive == true) return
        val wait = (lastSentAt + MIN_GAP_MS - System.currentTimeMillis()).coerceAtLeast(0)
        pending = scope.launch {
            delay(wait)
            sendNow()
        }
    }

    @Synchronized
    private fun sendNow() {
        val s = step
        if (s == null) {
            link.send(NAV_APP, JSONObject().put("t", "idle").toString())
            return
        }
        val msg = JSONObject()
            .put("t", "nav")
            .put("d", s.distance)
            .put("i", s.text)
            .put("e", JSONArray(s.eta))
            .put("k", s.iconKey ?: "")
        val ic = icon
        val withIcon = ic != null && ic.key == s.iconKey && ic.key != iconSentKey
        val core = msg.toString()
        if (!withIcon && core == lastSentJson) return
        if (withIcon) msg.put("png", ic!!.png).put("g", ic.grid)
        if (link.send(NAV_APP, msg.toString())) {
            sends++
            lastSentAt = System.currentTimeMillis()
            lastSentJson = core
            if (withIcon) {
                iconSentKey = ic!!.key
                iconsSent++
            }
        }
    }

    /** The large icon as a white-on-transparent PNG, plus a [GRID]×[GRID] 1-bit fallback and a key. */
    private fun renderIcon(n: Notification): Icon? {
        val drawable = n.getLargeIcon()?.loadDrawable(context) ?: return null
        val bmp = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, ICON_PX, ICON_PX)
        drawable.draw(Canvas(bmp))
        val px = IntArray(ICON_PX * ICON_PX)
        bmp.getPixels(px, 0, ICON_PX, 0, 0, ICON_PX, ICON_PX)
        // Keep the shape, paint it white: the band app draws on black.
        for (i in px.indices) px[i] = Color.argb(Color.alpha(px[i]), 255, 255, 255)
        bmp.setPixels(px, 0, ICON_PX, 0, 0, ICON_PX, ICON_PX)

        val grid = StringBuilder()
        val bits = StringBuilder()
        val cell = ICON_PX / GRID
        for (gy in 0 until GRID) {
            var row = 0
            for (gx in 0 until GRID) {
                var on = 0
                for (y in gy * cell until (gy + 1) * cell) for (x in gx * cell until (gx + 1) * cell) {
                    if (Color.alpha(px[y * ICON_PX + x]) > 127) on++
                }
                val bit = if (on * 2 >= cell * cell) 1 else 0
                row = (row shl 1) or bit
                bits.append(bit)
            }
            grid.append(row.toString(16).padStart(6, '0'))
        }
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
        return Icon(
            key = Integer.toHexString(bits.toString().hashCode()),
            png = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP),
            grid = grid.toString(),
        )
    }

    fun onBandAppsChanged() {
        _status.value = _status.value.copy(bandAppInstalled = bandApp() != null)
    }

    fun report(): List<String> = listOf(
        "Navigation: ${if (navKey != null) "active" else "idle"}, band app ${if (bandApp() != null) "installed" else "not installed"}, " +
            "$updates updates, $sends sent, $iconsSent arrows, $opens opens, arrows drawn with ${_status.value.imageMode ?: "unknown"}",
    )

    companion object {
        const val NAV_APP = "${BandAppLink.OUR_PREFIX}.nav"
        private const val MAPS = "com.google.android.apps.maps"
        private const val MIN_GAP_MS = 800L
        private const val ICON_PX = 96
        private const val GRID = 24
    }
}
