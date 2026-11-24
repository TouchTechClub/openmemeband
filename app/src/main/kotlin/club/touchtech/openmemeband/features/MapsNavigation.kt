package club.touchtech.openmemeband.features

import android.app.Notification
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.service.notification.StatusBarNotification
import android.telephony.TelephonyManager
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.Maneuvers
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
 * The turn is in the large icon. When the instruction names it (in English) and the band app has
 * our icon set, we send that icon's id; otherwise the large icon goes over as a 1-bit bitmap the
 * band app draws with blocks. Nothing from these notifications is logged: place names are private.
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
        val maneuver: String?,
    )

    private class Icon(val key: String, val grid: String)

    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status.asStateFlow()

    @Volatile private var step: Step? = null
    @Volatile private var icon: Icon? = null
    @Volatile private var navKey: String? = null

    /** Icon key the band app has had in this session, so the arrow goes once per turn. */
    @Volatile private var iconSentKey: String? = null

    /** Version of the maneuver icon set the band app said it has (0: none, draw the grid). */
    @Volatile private var bandIcons = 0
    private var pending: Job? = null
    private var lastSentAt = 0L
    private var lastSentJson: String? = null
    private var lastManeuver: String? = null

    private val layoutsSeen = java.util.Collections.synchronizedSet(HashSet<String>())
    private var updates = 0
    private var sends = 0
    private var iconsSent = 0
    private var opens = 0
    private var liveUpdateLayout = 0
    private var olderLayout = 0
    private var maneuvers = 0
    private var steps = 0
    private var matchedSteps = 0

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
        val maneuver = Maneuvers.match(parsed.second, leftHandTraffic())
        val next = Step(parsed.first, parsed.second, parsed.third, progress, ic?.key ?: icon?.key, maneuver)
        updates++
        val starting = navKey == null
        navKey = sbn.key
        if (next == step) return true
        if (next.text != step?.text) {
            steps++
            if (maneuver != null) matchedSteps++
        }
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
        sendNow()
    }

    override fun onMessage(payload: ByteArray) {
        // Navigate only sends its own state, never the directions back.
        val json = runCatching { JSONObject(payload.decodeToString()) }.getOrNull() ?: return
        when (json.optString("t")) {
            "hello", "need" -> {
                if (json.has("icons")) bandIcons = json.optInt("icons", 0)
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
        val named = s.maneuver != null && bandHasIcons()
        if (named) {
            // A bundled icon: its id is the key, and no bitmap goes over.
            msg.put("k", "a:${s.maneuver}").put("a", s.maneuver)
        } else {
            msg.put("k", s.iconKey ?: "")
        }
        val ic = icon
        val withIcon = !named && ic != null && ic.key == s.iconKey && ic.key != iconSentKey
        val core = msg.toString()
        if (!withIcon && core == lastSentJson) return
        if (withIcon) msg.put("g", ic!!.grid)
        if (link.send(NAV_APP, msg.toString())) {
            sends++
            lastSentAt = System.currentTimeMillis()
            lastSentJson = core
            if (named && s.maneuver != lastManeuver) maneuvers++
            lastManeuver = if (named) s.maneuver else null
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

    /**
     * Whether Navigate on the band bundles our icons. Its "hello" says so, but the band drops
     * messages an app sends in its first moments, so the installed version also counts.
     */
    private fun bandHasIcons(): Boolean =
        bandIcons >= ICON_SET || (bandApp()?.versionCode ?: 0) >= ICONS_SINCE_VERSION_CODE

    /** Left-hand traffic where the phone is: roundabouts run clockwise and U-turns bear right. */
    private fun leftHandTraffic(): Boolean {
        val network = runCatching { context.getSystemService(TelephonyManager::class.java)?.networkCountryIso }.getOrNull()
        val country = network?.takeIf { it.isNotBlank() } ?: java.util.Locale.getDefault().country
        return country.uppercase() in Maneuvers.LEFT_HAND_TRAFFIC
    }

    /** "300 m Turn left" → ("300 m", "Turn left"), for when the chip is empty. */
    private fun leadingDistance(s: String): Pair<String, String> {
        val m = LEADING_DISTANCE.find(s) ?: return "" to s
        return m.value.trim().trimEnd('·', '-', '–', ',').trim() to s.substring(m.range.last + 1).trim()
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
            "$updates updates ($liveUpdateLayout live-update, $olderLayout older), $sends sent, $iconsSent arrows, $opens opens; $matchedSteps of $steps instructions matched an icon, $maneuvers icons sent, band icons ${if (bandHasIcons()) "yes" else "no"} (hello said $bandIcons, app version ${bandApp()?.versionCode})",
    )

    companion object {
        const val NAV_APP = "${BandAppLink.OUR_PREFIX}.nav"
        private const val MAPS = "com.google.android.apps.maps"
        /** Notification.EXTRA_SHORT_CRITICAL_TEXT (API 36): the status-bar chip text. */
        private const val EXTRA_CHIP = "android.shortCriticalText"
        private const val MIN_GAP_MS = 1_500L
        private const val ICON_PX = 96
        private const val GRID = 32
        /** The maneuver icon set this phone app knows (bandapp/nav/design/maneuvers.md). */
        private const val ICON_SET = 1
        /** Navigate 0.4.0, the first with the icons. */
        private const val ICONS_SINCE_VERSION_CODE = 5
        private val LEADING_DISTANCE = Regex("""^\s*\d+(?:[.,]\d+)?\s*(?:m|km|ft|mi|yd)\b\s*[·,\-–]?""", RegexOption.IGNORE_CASE)
    }
}
