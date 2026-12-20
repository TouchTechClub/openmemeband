package club.touchtech.openmemeband.features

import android.app.ActivityOptions
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.service.notification.NotificationListenerService.Ranking
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.BandConnection
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.Alerts
import club.touchtech.openmemeband.protocol.features.BandNotification
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.NotificationRef
import club.touchtech.openmemeband.protocol.rules.AppRule
import club.touchtech.openmemeband.protocol.rules.Moment
import club.touchtech.openmemeband.protocol.rules.NotificationInput
import club.touchtech.openmemeband.protocol.rules.NotificationRules
import club.touchtech.openmemeband.protocol.rules.Verdict
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Sends the phone's notifications from apps the user picked to the band, and keeps dismissals in
 * sync both ways. Never logs titles or text: only package, id and length.
 */
class NotificationForwarder(
    private val context: Context,
    private val connection: BandConnection,
    private val scope: CoroutineScope,
    private val settings: () -> FeatureState,
) {
    private data class Sent(
        val id: Int,
        val sbnKey: String,
        val packageName: String,
        val hash: Int,
        val open: PendingIntent?,
        val input: NotificationInput,
        val note: BandNotification,
    )

    val channels = NotificationChannels(context)

    private val byKey = LinkedHashMap<String, Sent>()
    private val byId = HashMap<Int, Sent>()

    // Starts from the clock so ids from before an app restart don't collide with new ones on the band.
    private val nextId = AtomicInteger(((System.currentTimeMillis() / 1000) % 1_000_000).toInt() + 1)

    private val _recentApps = MutableStateFlow<List<String>>(emptyList())

    /** Packages that posted notifications since the app started, newest first, for the app picker. */
    val recentApps: StateFlow<List<String>> = _recentApps.asStateFlow()

    private var forwarded = 0
    private var ownSkipped = 0
    private var repeated = 0
    private var lastForwardAt: Instant? = null

    /** Why notifications were held back, for the log report. */
    private val held = java.util.EnumMap<Verdict, Int>(Verdict::class.java)

    /** When each app last buzzed the band, for its cooldown. */
    private val lastSentByApp = HashMap<String, Long>()

    /** Pending "buzz again" jobs by notification key. */
    private val repeats = HashMap<String, Job>()

    @Synchronized
    fun onPosted(sbn: StatusBarNotification, ranking: Ranking? = null) {
        val pkg = sbn.packageName
        if (pkg == context.packageName) return
        val n = sbn.notification
        val isSummary = n.flags and Notification.FLAG_GROUP_SUMMARY != 0
        if (!sbn.isOngoing && !isSummary) _recentApps.update { (listOf(pkg) + (it - pkg)).take(MAX_RECENT_APPS) }

        val s = settings()
        if (pkg in s.allowedApps) {
            channels.observe(pkg, ranking?.channel, n.channelId)
        }
        if (!s.notificationsOn || pkg !in s.allowedApps) return
        if (sbn.isOngoing || isSummary || n.category == Notification.CATEGORY_CALL) return

        val extracted = extract(n, ranking) ?: return
        if (extracted.fromMe) {
            ownSkipped++ // your own reply added to the chat: nothing to tell you
            return
        }
        val input = extracted.input
        val hash = extracted.dedupeHash
        val previous = byKey[sbn.key]
        if (previous != null && previous.hash == hash) return // same content re-posted (progress, "updating"…)

        val rule = s.ruleFor(pkg)
        val verdict = NotificationRules.decide(rule, s.globalRules, input, moment(pkg))
        if (verdict != Verdict.SEND) {
            held.merge(verdict, 1, Int::plus)
            LogBook.i("Held notification from $pkg: ${verdict.name.lowercase()}")
            return
        }

        // Always send under a fresh id (dismissing any earlier alert for the same key first) so the
        // band buzzes and wakes reliably on new chat messages without stacking duplicates.
        val id = nextId.getAndIncrement()
        val appName = appLabel(pkg)
        val shown = NotificationRules.format(rule, appName, input, hiddenMessage(appName))
        val note = BandNotification(
            id = id,
            packageName = pkg,
            appName = appName,
            title = shown.title,
            body = shown.body,
            postedAt = LocalDateTime.ofInstant(Instant.ofEpochMilli(sbn.postTime), ZoneId.systemDefault()),
            key = sbn.key,
            openOnPhone = n.contentIntent != null,
        )
        if (previous != null && connection.isReady) {
            connection.send(
                Alerts.dismiss(listOf(NotificationRef(previous.id, previous.packageName, previous.sbnKey))),
                "dismiss ${previous.id} before update",
                quiet = true,
            )
        }
        if (!connection.send(Alerts.notify(note), "notification $id from $pkg (${note.body.length} chars)")) return
        if (previous != null) byId.remove(previous.id)
        val sent = Sent(id, sbn.key, pkg, hash, n.contentIntent, input, note)
        remember(sent)
        forwarded++
        lastForwardAt = Instant.now()
        lastSentByApp[pkg] = System.currentTimeMillis()
        scheduleRepeats(sbn.key, rule)
    }

    private fun moment(pkg: String): Moment {
        val now = System.currentTimeMillis()
        val local = LocalDateTime.now()
        val filter = context.getSystemService(NotificationManager::class.java)?.currentInterruptionFilter ?: NotificationManager.INTERRUPTION_FILTER_UNKNOWN
        return Moment(
            minuteOfDay = local.hour * 60 + local.minute,
            screenOn = context.getSystemService(PowerManager::class.java)?.isInteractive == true,
            phoneDnd = filter > NotificationManager.INTERRUPTION_FILTER_ALL,
            nowMillis = now,
            lastSentMillis = lastSentByApp[pkg],
        )
    }

    /** Buzzes again every few minutes while the notification is still on the phone, if the app's rule says so. */
    private fun scheduleRepeats(key: String, rule: AppRule) {
        repeats.remove(key)?.cancel()
        if (rule.repeatEveryMinutes <= 0 || rule.repeatTimes <= 0) return
        repeats[key] = scope.launch {
            for (round in 1..rule.repeatTimes) {
                delay(rule.repeatEveryMinutes * 60_000L)
                if (!realert(key, round)) break
            }
            synchronized(this@NotificationForwarder) {
                if (repeats[key] === coroutineContext[Job]) repeats.remove(key)
            }
        }
    }

    /** Sends the notification again under a new id so the band buzzes. False once it's gone. */
    @Synchronized
    private fun realert(key: String, round: Int): Boolean {
        val sent = byKey[key] ?: return false
        val s = settings()
        if (!s.notificationsOn || sent.packageName !in s.allowedApps) return false
        val rule = s.ruleFor(sent.packageName)
        val verdict = NotificationRules.decide(rule, s.globalRules, sent.input, moment(sent.packageName), checkCooldown = false)
        if (verdict != Verdict.SEND || !connection.isReady) return true // try again next round
        val id = nextId.getAndIncrement()
        val shown = NotificationRules.format(rule, sent.note.appName, sent.input, hiddenMessage(sent.note.appName))
        val note = sent.note.copy(id = id, title = shown.title, body = shown.body)
        connection.send(Alerts.dismiss(listOf(NotificationRef(sent.id, sent.packageName, sent.sbnKey))), "dismiss ${sent.id} before repeat", quiet = true)
        if (!connection.send(Alerts.notify(note), "repeat $round of notification from ${sent.packageName} as $id")) return true
        byId.remove(sent.id)
        remember(sent.copy(id = id, note = note))
        repeated++
        return true
    }

    @Synchronized
    fun onRemoved(sbn: StatusBarNotification) {
        repeats.remove(sbn.key)?.cancel()
        val sent = byKey.remove(sbn.key) ?: return
        byId.remove(sent.id)
        connection.send(Alerts.dismiss(listOf(NotificationRef(sent.id, sent.packageName, sent.sbnKey))), "dismiss ${sent.id}")
    }

    @Synchronized
    fun onBand(event: Incoming) {
        when (event) {
            is Incoming.DismissedOnBand -> {
                // Seen on the band: stop buzzing again for these.
                event.refs.forEach { ref -> byId[ref.id]?.let { repeats.remove(it.sbnKey)?.cancel() } }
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
            else -> Unit
        }
    }

    fun report(): List<String> = listOf(
        "Notification access: ${hasAccess(context)} (listener bound: ${BandNotificationListener.active != null})",
        "Notifications on: ${settings().notificationsOn}, apps allowed: ${settings().allowedApps.size}, skip when screen on: ${settings().skipWhenScreenOn}",
        "Forwarded since start: $forwarded, repeats: $repeated, last: ${lastForwardAt ?: "-"}, live on band: ${byKey.size}",
        "Held back: ${if (held.isEmpty()) "none" else held.entries.joinToString { "${it.key.name.lowercase()} ${it.value}" }}; " +
            "quiet hours: ${settings().quietHours.enabled}, follow DND: ${settings().followPhoneDnd}, skip silent: ${settings().skipSilentNotifications}, " +
            "default rule: ${!settings().defaultAppRule.isDefault}, apps with rules: ${settings().appRules.size}; " +
            "own replies not forwarded: $ownSkipped",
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

    /** [fromMe]: the newest message in the chat is the user's own (a reply), not news. */
    private data class Extracted(val input: NotificationInput, val dedupeHash: Int, val fromMe: Boolean = false)

    private fun extract(n: Notification, ranking: Ranking?): Extracted? {
        val extras = n.extras
        val channel = ranking?.channel
        val channelId = channel?.id ?: n.channelId
        val parentChannelId = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) channel?.parentChannelId else null
        val isSilent = ranking != null && (ranking.isAmbient || ranking.importance in NotificationManager.IMPORTANCE_MIN..NotificationManager.IMPORTANCE_LOW)
        val isGroupExtra = extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false)

        val messaging = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n)
        val last = messaging?.messages?.lastOrNull()
        if (messaging != null && last != null) {
            // A message with no sender, or sent as the user, is the user's own.
            val me = messaging.user.name?.toString()
            val fromMe = last.person == null || (me != null && last.person?.name?.toString() == me && last.person?.key == messaging.user.key)
            val sender = last.person?.name?.toString()
            val conversation = messaging.conversationTitle?.toString()
            val text = last.text?.toString().orEmpty()
            // A group: the chat's name as the title and who wrote in front of the text. Some apps
            // name the chat without flagging it as a group, so a name that isn't the sender counts too.
            val group = isGroupExtra || (conversation != null && sender != null && (messaging.isGroupConversation || conversation != sender))
            // Include message count + timestamp so consecutive identical messages ("Hi", "Hi") aren't deduped.
            val msgCount = messaging.messages.size
            val msgTime = last.timestamp
            return if (group) {
                val title = conversation ?: extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
                val body = if (!sender.isNullOrBlank()) "$sender: $text" else text
                val input = NotificationInput(
                    title = title,
                    body = body,
                    messageText = text,
                    sender = sender,
                    channelId = channelId,
                    parentChannelId = parentChannelId,
                    isGroup = true,
                    isSilent = isSilent,
                )
                Extracted(input, dedupeHash(title, body, msgCount, msgTime), fromMe)
            } else {
                val title = sender ?: conversation ?: extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
                val input = NotificationInput(
                    title = title,
                    body = text,
                    messageText = text,
                    sender = sender,
                    channelId = channelId,
                    parentChannelId = parentChannelId,
                    isGroup = false,
                    isSilent = isSilent,
                )
                Extracted(input, dedupeHash(title, text, msgCount, msgTime), fromMe)
            }
        }
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val body = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
            ?: extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
            ?: extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.lastOrNull()?.toString()
            ?: ""
        if (title.isBlank() && body.isBlank()) return null
        val input = NotificationInput(
            title = title,
            body = body,
            messageText = body,
            sender = null,
            channelId = channelId,
            parentChannelId = parentChannelId,
            isGroup = isGroupExtra,
            isSilent = isSilent,
        )
        return Extracted(input, dedupeHash(title, body, 0, n.`when`))
    }

    private fun dedupeHash(title: String, body: String, count: Int, timestamp: Long): Int {
        var h = title.hashCode()
        h = 31 * h + body.hashCode()
        h = 31 * h + count
        h = 31 * h + timestamp.hashCode()
        return h
    }

    private fun hiddenMessage(appName: String): String = context.getString(R.string.alerts_rules_hidden_body, appName)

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
