package club.touchtech.openmemeband.features

import android.app.ActivityOptions
import android.app.Notification
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import club.touchtech.openmemeband.data.BandConnection
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.Alerts
import club.touchtech.openmemeband.protocol.features.BandNotification
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.NotificationRef
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicInteger

/**
 * Sends the phone's notifications from apps the user picked to the band, and keeps dismissals in
 * sync both ways. Never logs titles or text: only package, id and length.
 */
class NotificationForwarder(
    private val context: Context,
    private val connection: BandConnection,
    private val settings: () -> FeatureState,
) {
    private data class Sent(val id: Int, val sbnKey: String, val packageName: String, val hash: Int, val open: PendingIntent?)

    private val byKey = LinkedHashMap<String, Sent>()
    private val byId = HashMap<Int, Sent>()

    // Starts from the clock so ids from before an app restart don't collide with new ones on the band.
    private val nextId = AtomicInteger(((System.currentTimeMillis() / 1000) % 1_000_000).toInt() + 1)

    private val _recentApps = MutableStateFlow<List<String>>(emptyList())

    /** Packages that posted notifications since the app started, newest first, for the app picker. */
    val recentApps: StateFlow<List<String>> = _recentApps.asStateFlow()

    private var forwarded = 0
    private var skipped = 0
    private var lastForwardAt: Instant? = null

    @Synchronized
    fun onPosted(sbn: StatusBarNotification) {
        val pkg = sbn.packageName
        if (pkg == context.packageName) return
        val n = sbn.notification
        val isSummary = n.flags and Notification.FLAG_GROUP_SUMMARY != 0
        if (!sbn.isOngoing && !isSummary) _recentApps.update { (listOf(pkg) + (it - pkg)).take(MAX_RECENT_APPS) }

        val s = settings()
        if (!s.notificationsOn || pkg !in s.allowedApps) return
        if (sbn.isOngoing || isSummary || n.category == Notification.CATEGORY_CALL) return
        if (s.skipWhenScreenOn && context.getSystemService(PowerManager::class.java)?.isInteractive == true) {
            skipped++
            return
        }

        val content = extract(n) ?: return
        val hash = content.hashCode()
        val previous = byKey[sbn.key]
        if (previous != null && previous.hash == hash) return // same content re-posted (progress, "updating"…)

        // Reuse the id for an updated notification so the band replaces it rather than stacking.
        val id = previous?.id ?: nextId.getAndIncrement()
        val note = BandNotification(
            id = id,
            packageName = pkg,
            appName = appLabel(pkg),
            title = content.title,
            body = content.body,
            postedAt = LocalDateTime.ofInstant(Instant.ofEpochMilli(sbn.postTime), ZoneId.systemDefault()),
            key = sbn.key,
            openOnPhone = n.contentIntent != null,
        )
        if (!connection.send(Alerts.notify(note), "notification $id from $pkg (${content.body.length} chars)")) return
        val sent = Sent(id, sbn.key, pkg, hash, n.contentIntent)
        remember(sent)
        forwarded++
        lastForwardAt = Instant.now()
    }

    @Synchronized
    fun onRemoved(sbn: StatusBarNotification) {
        val sent = byKey.remove(sbn.key) ?: return
        byId.remove(sent.id)
        connection.send(Alerts.dismiss(listOf(NotificationRef(sent.id, sent.packageName, sent.sbnKey))), "dismiss ${sent.id}")
    }

    @Synchronized
    fun onBand(event: Incoming) {
        when (event) {
            is Incoming.DismissedOnBand -> {
                if (!settings().dismissOnPhone) return
                val listener = BandNotificationListener.active ?: return LogBook.w("Band dismissed, but no listener access")
                event.refs.forEach { ref ->
                    val sent = byId.remove(ref.id) ?: return@forEach
                    byKey.remove(sent.sbnKey)
                    runCatching { listener.cancelNotification(sent.sbnKey) }
                        .onSuccess { LogBook.i("Cleared ${sent.id} on the phone") }
                        .onFailure { LogBook.w("Couldn't clear ${sent.id}", it) }
                }
            }
            is Incoming.OpenOnPhone -> {
                val sent = byId[event.ref.id]
                val intent = sent?.open ?: return LogBook.i("Open on phone: ${event.ref.id} not known any more")
                runCatching {
                    val options = ActivityOptions.makeBasic()
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
                        options.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS)
                    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        @Suppress("DEPRECATION") // replaced by ALLOW_ALWAYS in API 36
                        options.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                    }
                    intent.send(context, 0, null, null, null, null, options.toBundle())
                }.onSuccess { LogBook.i("Opened ${sent.id} on the phone") }
                    .onFailure { LogBook.w("Couldn't open ${sent.id}", it) }
            }
            is Incoming.IconQuery -> {
                // App icon upload isn't implemented yet; the band keeps its generic icon.
                LogBook.i("Band asked for the icon of ${event.packageName}")
            }
            is Incoming.IconRequest -> LogBook.i("Band icon request: format ${event.pixelFormat}, ${event.size}px, ok=${event.ok}")
            else -> Unit
        }
    }

    fun report(): List<String> = listOf(
        "Notification access: ${hasAccess(context)} (listener bound: ${BandNotificationListener.active != null})",
        "Notifications on: ${settings().notificationsOn}, apps allowed: ${settings().allowedApps.size}, skip when screen on: ${settings().skipWhenScreenOn}",
        "Forwarded since start: $forwarded, skipped (screen on): $skipped, last: ${lastForwardAt ?: "-"}, live on band: ${byKey.size}",
    )

    private fun remember(sent: Sent) {
        byKey.remove(sent.sbnKey)
        byKey[sent.sbnKey] = sent
        byId[sent.id] = sent
        while (byKey.size > MAX_TRACKED) {
            val oldest = byKey.entries.first()
            byKey.remove(oldest.key)
            byId.remove(oldest.value.id)
        }
    }

    private data class Content(val title: String, val body: String)

    private fun extract(n: Notification): Content? {
        val extras = n.extras
        val messaging = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n)
        val last = messaging?.messages?.lastOrNull()
        if (messaging != null && last != null) {
            val sender = last.person?.name?.toString()
            val conversation = messaging.conversationTitle?.toString()
            val text = last.text?.toString().orEmpty()
            return if (conversation != null && messaging.isGroupConversation && sender != null) {
                Content(conversation, "$sender: $text")
            } else {
                Content(sender ?: conversation ?: extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty(), text)
            }
        }
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val body = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
            ?: extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
            ?: extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.lastOrNull()?.toString()
            ?: ""
        if (title.isBlank() && body.isBlank()) return null
        return Content(title, body)
    }

    private fun appLabel(pkg: String): String = runCatching {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)

    companion object {
        private const val MAX_TRACKED = 128
        private const val MAX_RECENT_APPS = 30

        fun hasAccess(context: Context): Boolean {
            val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners") ?: return false
            val mine = ComponentName(context, BandNotificationListener::class.java)
            return flat.split(':').any { ComponentName.unflattenFromString(it) == mine }
        }
    }
}
