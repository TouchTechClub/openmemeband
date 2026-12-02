package club.touchtech.openmemeband.features

import android.app.Notification
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.service.notification.StatusBarNotification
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

/**
 * Turn-by-turn directions on the band: Google Maps' navigation notification, sent to our
 * Navigate band app, which keeps the screen on while directions run.
 *
 * Maps has two layouts (bandapp/README.md):
 * - live update (Android 16+, seen on a test phone): the distance to the next step is the
 *   status-bar chip text, the instruction is the title, the arrival line is the sub-text, and
 *   progress/progressMax is how far along the trip is;
 * - older: distance in the title, road in the text, "13 min · 4.6 km · 11:55 ETA" in the sub-text.
 *
 * Either way the turn itself is only in the large icon, which goes over as a 1-bit bitmap the band
 * app draws with blocks. Nothing from these notifications is logged: place names are private.
 */
class MapsNavigation(
    private val context: Context,
    private val link: BandAppLink,
    private val scope: CoroutineScope,
    private val settings: () -> FeatureState,
) : BandAppLink.Handler {

    /** What the phone card shows. */
    data class Status(val active: Boolean = false, val bandAppInstalled: Boolean = false)

    private data class Step(
        val distance: String,
        val text: String,
        val eta: List<String>,
        val progress: Int,
        val iconKey: String?,
        /** Traffic ahead for each of Navigate's progress dots ("" where it flows normally); null if Maps gives none. */
        val traffic: List<String>? = null,
    )

    private class Icon(val key: String, val grid: String)

    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status.asStateFlow()

    @Volatile private var step: Step? = null

    @Volatile private var icon: Icon? = null

    @Volatile private var navKey: String? = null

    /** Icon key the band app has had in this session, so the arrow goes once per turn. */
    @Volatile private var iconSentKey: String? = null
    private var pending: Job? = null
    private var lastSentAt = 0L
    private var lastSentJson: String? = null

    private val layoutsSeen = java.util.Collections.synchronizedSet(HashSet<String>())
    private var updates = 0
    private var sends = 0
    private var iconsSent = 0
    private var opens = 0
    private var liveUpdateLayout = 0
    private var olderLayout = 0

    init {
        link.register(NAV_APP, this)
    }

    private fun bandApp() = link.installed(NAV_APP)

    /** True if this was a Maps navigation notification (handled here, not forwarded). */
    fun onPosted(sbn: StatusBarNotification): Boolean {
        if (sbn.packageName != MAPS) return false
        val n = sbn.notification
        val e = n.extras
        logLayout(sbn)
        val title = e.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().trim()
        val text = e.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty().trim()
        val sub = e.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty().replace(' ', ' ').trim()
        val chip = e.getCharSequence(EXTRA_CHIP)?.toString().orEmpty().trim()
        val dotted = sub.split('·').map { it.trim() }.filter { it.isNotEmpty() }

        val isNav = n.category == Notification.CATEGORY_NAVIGATION || dotted.size >= 3
        if (!isNav || (title.isEmpty() && text.isEmpty())) return false
        if (!settings().navOn) return true // directions stay off the band (and out of the notification feed)

        val parsed = if (text.isEmpty()) {
            liveUpdateLayout++
            val (lead, rest) = leadingDistance(title)
            Triple(chip.ifEmpty { lead }, if (chip.isEmpty() && lead.isNotEmpty()) rest else title, listOfNotNull(sub.ifEmpty { null }))
        } else {
            olderLayout++
            Triple(title, text, if (dotted.size >= 2) dotted else listOfNotNull(sub.ifEmpty { null }))
        }
        val max = e.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
        val progress = if (max > 0) (e.getInt(Notification.EXTRA_PROGRESS, 0) * 100 / max).coerceIn(0, 100) else -1

        val ic = runCatching { renderIcon(n) }.onFailure { LogBook.w("Navigation icon failed", it) }.getOrNull()
        if (ic != null) icon = ic
        val next = Step(parsed.first, parsed.second, parsed.third, progress, ic?.key ?: icon?.key, runCatching { traffic(e) }.getOrNull())
        updates++
        val starting = navKey == null
        if (starting) logProgressBar(e, n.actions?.size ?: 0)
        navKey = sbn.key
        if (next == step) return true
        step = next
        _status.value = Status(active = true, bandAppInstalled = bandApp() != null)
        if (bandApp() == null) return true
        if (starting) {
            iconSentKey = null
            if (settings().navAutoOpen) {
                opens++
                LogBook.i("Navigation started: opening the band app")
                link.open(NAV_APP) // the app then asks for us; onConnected sends the step
            } else {
                LogBook.i("Navigation started")
            }
        }
        schedule()
        return true
    }

    fun onRemoved(sbn: StatusBarNotification) {
        if (sbn.packageName != MAPS || sbn.key != navKey) return
        navKey = null
        step = null
        pending?.cancel()
        _status.value = Status(active = false, bandAppInstalled = bandApp() != null)
        LogBook.i("Navigation ended after $updates updates ($liveUpdateLayout live-update layout, $olderLayout older layout)")
        if (bandApp() != null) link.send(NAV_APP, JSONObject().put("t", "end").toString())
    }

    override fun onConnected() {
        iconSentKey = null
        lastSentJson = null
        sendClock()
        sendNow()
    }

    /**
     * The phone's UTC offset and 12/24-hour setting, so Navigate's clock matches the phone's
     * without relying on the band app's own time zone.
     */
    private fun sendClock() {
        val offsetMin = java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60_000
        val h24 = android.text.format.DateFormat.is24HourFormat(context)
        link.send(NAV_APP, JSONObject().put("t", "clock").put("o", offsetMin).put("h24", h24).toString())
    }

    override fun onMessage(payload: ByteArray) {
        // Navigate only sends its own state, never the directions back.
        val json = runCatching { JSONObject(payload.decodeToString()) }.getOrNull() ?: return
        when (json.optString("t")) {
            "hello" -> {
                iconSentKey = null
                lastSentJson = null
                sendClock()
                sendNow()
            }
            "need" -> {
                iconSentKey = null
                lastSentJson = null
                sendNow()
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
            .put("p", s.progress)
            .put("k", s.iconKey ?: "")
        s.traffic?.let { msg.put("tc", JSONArray(it)) }
        val ic = icon
        val withIcon = ic != null && ic.key == s.iconKey && ic.key != iconSentKey
        val core = msg.toString()
        if (!withIcon && core == lastSentJson) return
        if (withIcon) msg.put("g", ic!!.grid)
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

    /**
     * The large icon as a [GRID]×[GRID] 1-bit picture ([GRID] rows of [GRID]/4 hex digits) and a
     * key. The band app draws it with blocks: a PNG sent as a data URI froze the band.
     */
    private fun renderIcon(n: Notification): Icon? {
        val drawable = n.getLargeIcon()?.loadDrawable(context) ?: return null
        val bmp = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, ICON_PX, ICON_PX)
        drawable.draw(Canvas(bmp))
        val px = IntArray(ICON_PX * ICON_PX)
        bmp.getPixels(px, 0, ICON_PX, 0, 0, ICON_PX, ICON_PX)
        bmp.recycle()

        val grid = StringBuilder()
        val cell = ICON_PX / GRID
        for (gy in 0 until GRID) {
            var row = 0L
            for (gx in 0 until GRID) {
                var on = 0
                for (y in gy * cell until (gy + 1) * cell) for (x in gx * cell until (gx + 1) * cell) {
                    if (Color.alpha(px[y * ICON_PX + x]) > 127) on++
                }
                row = (row shl 1) or (if (on * 2 >= cell * cell) 1L else 0L)
            }
            grid.append(row.toString(16).padStart(GRID / 4, '0'))
        }
        val g = grid.toString()
        return Icon(key = Integer.toHexString(g.hashCode()), grid = g)
    }

    /** "300 m Turn left" → ("300 m", "Turn left"), for when the chip is empty. */
    private fun leadingDistance(s: String): Pair<String, String> {
        val m = LEADING_DISTANCE.find(s) ?: return "" to s
        return m.value.trim().trimEnd('·', '-', '–', ',').trim() to s.substring(m.range.last + 1).trim()
    }

    /**
     * The live update's progress bar is split into segments coloured by traffic (the user saw
     * yellow and red). For each of Navigate's [DOTS] progress dots: the colour of the segment
     * under it, or "" where it's the bar's usual colour (the one covering most of the trip).
     * Null when there are no segments or they're all one colour.
     */
    private fun traffic(e: android.os.Bundle): List<String>? {
        @Suppress("DEPRECATION")
        val list = e.get("android.progressSegments") as? List<*> ?: return null
        val segs = list.mapNotNull { item ->
            val b = item as? android.os.Bundle ?: return@mapNotNull null
            fun int(part: String): Int? = b.keySet().firstOrNull { it.contains(part, ignoreCase = true) }?.let { k ->
                @Suppress("DEPRECATION")
                b.get(k) as? Int
            }
            val length = int("length") ?: return@mapNotNull null
            val color = int("color") ?: return@mapNotNull null
            if (length > 0) length to color else null
        }
        if (segs.size < 2) return null
        val usual = segs.groupBy { it.second }.maxBy { (_, s) -> s.sumOf { it.first } }.key
        if (segs.all { it.second == usual }) return null
        val total = segs.sumOf { it.first }.toDouble()
        return List(DOTS) { i ->
            val at = (i + 0.5) / DOTS * total
            var end = 0.0
            val seg = segs.firstOrNull { end += it.first; at < end } ?: segs.last()
            if (seg.second == usual) "" else String.format(java.util.Locale.ROOT, "#%06x", seg.second and 0xffffff)
        }
    }

    /**
     * Once per trip: the shape of the live update's progress bar (Android 16 ProgressStyle), to
     * learn what Maps puts there. Only numbers: how many segments and points, their lengths,
     * positions and colours. Never places or text.
     */
    private fun logProgressBar(e: android.os.Bundle, actions: Int) {
        fun describe(key: String): String {
            @Suppress("DEPRECATION")
            val list = e.get(key) as? List<*> ?: return "none"
            val items = list.take(12).joinToString(",") { item ->
                val b = item as? android.os.Bundle ?: return@joinToString "?"
                b.keySet().sorted().joinToString("/") { k ->
                    @Suppress("DEPRECATION")
                    when (val v = b.get(k)) {
                        is Int -> if (k.contains("color", ignoreCase = true)) "$k=#" + Integer.toHexString(v) else "$k=$v"
                        is Number, is Boolean -> "$k=$v"
                        else -> k
                    }
                }
            }
            return "${list.size} [$items]"
        }
        val max = e.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
        LogBook.i("Maps progress bar: max $max, segments ${describe("android.progressSegments")}, points ${describe("android.progressPoints")}, tracker icon ${e.containsKey("android.progressTrackerIcon")}, $actions actions")
    }

    /** Once per kind of Maps notification: its fields and their types, never values or text. */
    private fun logLayout(sbn: StatusBarNotification) {
        val n = sbn.notification
        val e = n.extras
        val fields = e.keySet().sorted().joinToString(" ") { k ->
            @Suppress("DEPRECATION")
            val v = e.get(k)
            if (v is CharSequence) "$k(${if (v.isEmpty()) "empty" else "text"})" else "$k:${v?.javaClass?.simpleName ?: "null"}"
        }
        val layout = "ongoing=${sbn.isOngoing} category=${n.category} channel=${n.channelId} $fields"
        if (layoutsSeen.add(layout)) LogBook.i("Maps notification layout: $layout")
    }

    fun onBandAppsChanged() {
        _status.value = _status.value.copy(bandAppInstalled = bandApp() != null)
    }

    fun report(): List<String> = listOf(
        "Navigation: ${if (navKey != null) "active" else "idle"}, band app ${if (bandApp() != null) "installed" else "not installed"}, " +
            "$updates updates ($liveUpdateLayout live-update, $olderLayout older), $sends sent, $iconsSent arrows, $opens opens",
    )

    companion object {
        const val NAV_APP = "${BandAppLink.OUR_PREFIX}.nav"
        private const val MAPS = "com.google.android.apps.maps"

        /** Navigate's progress dots (bandapp/nav). */
        private const val DOTS = 15

        /** Notification.EXTRA_SHORT_CRITICAL_TEXT (API 36): the status-bar chip text. */
        private const val EXTRA_CHIP = "android.shortCriticalText"
        private const val MIN_GAP_MS = 1_500L
        private const val ICON_PX = 96
        private const val GRID = 32
        private val LEADING_DISTANCE = Regex("""^\s*\d+(?:[.,]\d+)?\s*(?:m|km|ft|mi|yd)\b\s*[·,\-–]?""", RegexOption.IGNORE_CASE)
    }
}
