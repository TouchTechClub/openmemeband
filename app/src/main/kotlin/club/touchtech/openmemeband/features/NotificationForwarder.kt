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
import club.touchtech.openmemeband.protocol.rules.Posted
import club.touchtech.openmemeband.protocol.rules.Repost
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
    /** One notification on the phone, with what's needed to send it now or later. */
    private data class Item(
        val key: String,
        val packageName: String,
        val input: NotificationInput,
        val open: PendingIntent?,
        val postedAt: Long,
        val arrivedAt: Long,
    )

    private data class Sent(val id: Int, val item: Item)

    /** [reason] is [Verdict.COOLDOWN] or [Verdict.DISCONNECTED]. */
    private data class Waiting(val item: Item, val reason: Verdict)

    val channels = NotificationChannels(context)

    /** What was held back and why, for the app's Held back list. */
    val heldBack = HeldBack()

    /** On the band now, by notification key and by band id. */
    private val byKey = LinkedHashMap<String, Sent>()
    private val byId = HashMap<Int, Sent>()

    /** The last version of each notification still on the phone, sent or not, to spot re-posts. */
    private val seen = LinkedHashMap<String, Posted>()

    /** Passed the rules but not sent yet, oldest first; gone once read on the phone. */
    private val waiting = LinkedHashMap<String, Waiting>()

    /** Per app, the job that sends what's waiting once its cooldown is over. */
    private val cooldowns = HashMap<String, Job>()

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
            ownSkipped++ // your own reply added to the chat: nothing to tell you, and what came before is read
            waiting.remove(sbn.key)
            repeats.remove(sbn.key)?.cancel()
            return
        }
        val input = extracted.input
        channels.observeKind(pkg, isChat = extracted.posted.messageAt != null)
        val previous = seen[sbn.key]
        val onlyAlertOnce = n.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0
        val item = Item(sbn.key, pkg, input, n.contentIntent, sbn.postTime, System.currentTimeMillis())
        val repost = NotificationRules.repost(previous, extracted.posted, onBand = sbn.key in byKey, onlyAlertOnce = onlyAlertOnce)
        if (repost == Repost.IGNORE) return
        seen.remove(sbn.key)
        seen[sbn.key] = extracted.posted
        while (seen.size > MAX_TRACKED) seen.remove(seen.keys.first())
        when (repost) {
            Repost.IGNORE -> Unit
            Repost.REPLACE -> replace(item, s)
            Repost.ALERT -> offer(item, s, checkCooldown = true)
        }
    }

    /** Sends [item] if the rules let it through; otherwise notes why not, and keeps it when that reason passes. */
    private fun offer(item: Item, s: FeatureState, checkCooldown: Boolean) {
        val pkg = item.packageName
        val rule = s.ruleFor(pkg)
        when (val verdict = NotificationRules.decide(rule, s.globalRules, item.input, moment(pkg), checkCooldown)) {
            Verdict.SEND -> if (!alert(item, rule)) keep(item, Verdict.DISCONNECTED)
            Verdict.COOLDOWN -> {
                keep(item, verdict)
                sendAfterCooldown(pkg, rule)
            }
            else -> hold(item, verdict)
        }
    }

    private fun hold(item: Item, reason: Verdict) {
        held.merge(reason, 1, Int::plus)
        heldBack.add(item.key, item.packageName, reason)
        LogBook.i("Held notification from ${item.packageName}: ${reason.name.lowercase()}")
    }

    private fun keep(item: Item, reason: Verdict) {
        hold(item, reason)
        waiting.remove(item.key)
        waiting[item.key] = Waiting(item, reason)
        while (waiting.size > MAX_TRACKED) waiting.remove(waiting.keys.first())
    }

    /** Messages held by a cooldown aren't lost: they go together, as one buzz, when it's over. */
    private fun sendAfterCooldown(pkg: String, rule: AppRule) {
        if (cooldowns[pkg]?.isActive == true) return
        val until = (lastSentByApp[pkg] ?: return) + rule.buzzing.cooldownSeconds * 1000L
        cooldowns[pkg] = scope.launch {
            delay((until - System.currentTimeMillis()).coerceAtLeast(0))
            synchronized(this@NotificationForwarder) {
                cooldowns.remove(pkg)
                sendWaiting(waiting.values.filter { it.reason == Verdict.COOLDOWN && it.item.packageName == pkg })
            }
        }
    }

    /** The band is back: sends what came in shortly before and is still unread, but not a whole backlog. */
    @Synchronized
    fun onReady() {
        val missed = waiting.values.filter { it.reason == Verdict.DISCONNECTED }
        if (missed.isEmpty()) return
        val oldest = System.currentTimeMillis() - CATCH_UP_MS
        val due = missed.filter { it.item.arrivedAt >= oldest }.takeLast(MAX_CATCH_UP)
        missed.forEach { waiting.remove(it.item.key) }
        LogBook.i("Band is back: ${missed.size} notifications missed, sending ${due.size}")
        sendWaiting(due)
    }

    /** The rules are checked again: quiet hours may have started since, or a setting changed. */
    private fun sendWaiting(due: List<Waiting>) {
        due.forEach { waiting.remove(it.item.key) }
        val s = settings()
        if (!s.notificationsOn) return
        due.filter { it.item.packageName in s.allowedApps }.forEach { offer(it.item, s, checkCooldown = false) }
    }

    /**
     * Buzzes the band with [item]. Always under a fresh id, dismissing any earlier alert for the
     * same notification first, so the band wakes for new chat messages without stacking them.
     * False when it couldn't be sent.
     */
    private fun alert(item: Item, rule: AppRule): Boolean {
        if (!connection.isReady) return false
        val previous = byKey[item.key]
        val id = nextId.getAndIncrement()
        val note = noteFor(item, rule, id)
        if (previous != null) dismissOnBand(previous, "before update", quiet = true)
        if (!connection.send(Alerts.notify(note), "notification $id from ${item.packageName} (${note.body.length} chars)") { lost(id) }) return false
        if (previous != null) byId.remove(previous.id)
        remember(Sent(id, item))
        waiting.remove(item.key)
        heldBack.sent(item.key)
        forwarded++
        lastForwardAt = Instant.now()
        lastSentByApp[item.packageName] = System.currentTimeMillis()
        scheduleRepeats(item.key, item.packageName)
        return true
    }

    /** The link broke before the notification was written: it waits for the band to come back. */
    @Synchronized
    private fun lost(id: Int) {
        val sent = byId.remove(id) ?: return
        byKey.remove(sent.item.key)
        repeats.remove(sent.item.key)?.cancel()
        keep(sent.item, Verdict.DISCONNECTED)
    }

    /** Updates what the band already shows, under the same id, so it doesn't count as a new alert. */
    private fun replace(item: Item, s: FeatureState) {
        val sent = byKey[item.key] ?: return
        val rule = s.ruleFor(item.packageName)
        if (NotificationRules.decide(rule, s.globalRules, item.input, moment(item.packageName), checkCooldown = false) != Verdict.SEND) return
        val note = noteFor(item, rule, sent.id)
        if (!connection.send(Alerts.notify(note), "update of notification ${sent.id} from ${item.packageName}")) return
        waiting.remove(item.key)
        remember(Sent(sent.id, item))
    }

    private fun noteFor(item: Item, rule: AppRule, id: Int): BandNotification {
        val appName = appLabel(item.packageName)
        val shown = NotificationRules.format(rule, appName, item.input, hiddenMessage(appName))
        return BandNotification(
            id = id,
            packageName = item.packageName,
            appName = appName,
            title = shown.title,
            body = shown.body,
            postedAt = LocalDateTime.ofInstant(Instant.ofEpochMilli(item.postedAt), ZoneId.systemDefault()),
            key = item.key,
            openOnPhone = item.open != null,
        )
    }

    private fun dismissOnBand(sent: Sent, why: String = "", quiet: Boolean = false) {
        val ref = NotificationRef(sent.id, sent.item.packageName, sent.item.key)
        connection.send(Alerts.dismiss(listOf(ref)), "dismiss ${sent.id} $why".trimEnd(), quiet = quiet)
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

    /**
     * Buzzes again every few minutes while the notification is still on the phone, if [pkg]'s rule
     * says so. The rule is read again each round: it may change while this waits.
     */
    private fun scheduleRepeats(key: String, pkg: String) {
        repeats.remove(key)?.cancel()
        if (!settings().ruleFor(pkg).buzzing.repeats(1)) return
        repeats[key] = scope.launch {
            var round = 1
            while (true) {
                val buzzing = settings().ruleFor(pkg).buzzing
                if (!buzzing.repeats(round)) break
                delay(buzzing.repeatEveryMinutes * 60_000L)
                if (!realert(key, round++)) break
            }
            synchronized(this@NotificationForwarder) {
                if (repeats[key] === coroutineContext[Job]) repeats.remove(key)
            }
        }
    }

    /** Sends the notification again under a new id so the band buzzes. False once it's gone or the rule has no more repeats. */
    @Synchronized
    private fun realert(key: String, round: Int): Boolean {
        val sent = byKey[key] ?: return false
        val item = sent.item
        val s = settings()
        if (!s.notificationsOn || item.packageName !in s.allowedApps) return false
        val rule = s.ruleFor(item.packageName)
        if (!rule.buzzing.repeats(round)) return false
        val verdict = NotificationRules.decide(rule, s.globalRules, item.input, moment(item.packageName), checkCooldown = false)
        if (verdict != Verdict.SEND || !connection.isReady) return true // try again next round
        val id = nextId.getAndIncrement()
        val note = noteFor(item, rule, id)
        dismissOnBand(sent, "before repeat", quiet = true)
        if (!connection.send(Alerts.notify(note), "repeat $round of notification from ${item.packageName} as $id") { lost(id) }) return true
        byId.remove(sent.id)
        remember(Sent(id, item))
        repeated++
        return true
    }

    @Synchronized
    fun onRemoved(sbn: StatusBarNotification) {
        repeats.remove(sbn.key)?.cancel()
        seen.remove(sbn.key)
        waiting.remove(sbn.key)
        val sent = byKey.remove(sbn.key) ?: return
        byId.remove(sent.id)
        dismissOnBand(sent)
    }

    @Synchronized
    fun onBand(event: Incoming) {
        when (event) {
            is Incoming.DismissedOnBand -> {
                // Seen on the band: stop buzzing again for these.
                event.refs.forEach { ref -> byId[ref.id]?.let { repeats.remove(it.item.key)?.cancel() } }
                if (!settings().dismissOnPhone) return
                val listener = BandNotificationListener.active ?: return LogBook.w("Band dismissed, but no listener access")
                event.refs.forEach { ref ->
                    val sent = byId.remove(ref.id) ?: return@forEach
                    byKey.remove(sent.item.key)
                    runCatching { listener.cancelNotification(sent.item.key) }
                        .onSuccess { LogBook.i("Cleared ${sent.id} on the phone") }
                        .onFailure { LogBook.w("Couldn't clear ${sent.id}", it) }
                }
            }
            is Incoming.OpenOnPhone -> {
                val sent = byId[event.ref.id]
                val intent = sent?.item?.open ?: return LogBook.i("Open on phone: ${event.ref.id} not known any more")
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
        "Forwarded since start: $forwarded, repeats: $repeated, last: ${lastForwardAt ?: "-"}, live on band: ${byKey.size}, waiting: ${waiting.size}",
        "Held back: ${if (held.isEmpty()) "none" else held.entries.joinToString { "${it.key.name.lowercase()} ${it.value}" }}; " +
            "quiet hours: ${settings().quietHours.enabled}, follow DND: ${settings().followPhoneDnd}, skip silent: ${settings().skipSilentNotifications}, " +
            "rules for all apps: ${settings().sharedRule != AppRule()}, apps with rules: ${settings().appRules.size}; " +
            "own replies not forwarded: $ownSkipped",
    )

    private fun remember(sent: Sent) {
        byKey.remove(sent.item.key)
        byKey[sent.item.key] = sent
        byId[sent.id] = sent
        while (byKey.size > MAX_TRACKED) {
            val oldest = byKey.entries.first()
            byKey.remove(oldest.key)
            byId.remove(oldest.value.id)
        }
    }

    /** [fromMe]: the newest message in the chat is the user's own (a reply), not news. */
    private data class Extracted(val input: NotificationInput, val posted: Posted, val fromMe: Boolean = false)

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
                Extracted(input, Posted(title, body, last.timestamp, n.`when`), fromMe)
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
                Extracted(input, Posted(title, text, last.timestamp, n.`when`), fromMe)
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
        return Extracted(input, Posted(title, body, null, n.`when`))
    }

    private fun hiddenMessage(appName: String): String = context.getString(R.string.alerts_rules_hidden_body, appName)

    private fun appLabel(pkg: String): String = runCatching {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)

    companion object {
        private const val MAX_TRACKED = 128
        private const val MAX_RECENT_APPS = 30

        /** After a reconnect, at most this many missed notifications go to the band, none older than this. */
        private const val MAX_CATCH_UP = 5
        private const val CATCH_UP_MS = 10 * 60_000L

        fun hasAccess(context: Context): Boolean {
            val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners") ?: return false
            val mine = ComponentName(context, BandNotificationListener::class.java)
            return flat.split(':').any { ComponentName.unflattenFromString(it) == mine }
        }
    }
}
