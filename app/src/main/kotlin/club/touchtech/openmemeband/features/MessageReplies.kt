package club.touchtech.openmemeband.features

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.BandApp
import club.touchtech.openmemeband.protocol.features.BandChats
import club.touchtech.openmemeband.protocol.features.ChatLine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Replies from the band. The Band 10 ignores reply flags on normal notifications
 * (spec-notifications-calls-find.md §1.6), so the Messages band app (bandapp/msg) lists the chats
 * that can be answered, shows one, and sends a suggested reply through the notification's own
 * reply action.
 *
 * A chat is a notification from an app the user forwards, with a reply action. Chats are kept in
 * memory only, never saved and never logged: logs say how many and how a reply went.
 */
class MessageReplies(
    private val context: Context,
    private val link: BandAppLink,
    private val scope: CoroutineScope,
    private val settings: () -> FeatureState,
    private val quickReplies: () -> List<String>,
) : BandAppLink.Handler {

    private class Chat(
        val id: Int,
        val pkg: String,
        val app: String,
        val title: String,
        val lines: List<ChatLine>,
        val time: Long,
        val reply: PendingIntent,
        val input: RemoteInput,
        val choices: List<String>,
        val markRead: PendingIntent?,
    ) {
        val freeForm: Boolean get() = input.allowFreeFormInput
    }

    /** By notification key. */
    private val chats = HashMap<String, Chat>()
    private val ids = HashMap<String, Int>()
    private var nextId = 1
    private val labels = ConcurrentHashMap<String, String>()

    private val _count = MutableStateFlow(0)

    /** How many chats the band app can answer right now. */
    val count: StateFlow<Int> = _count.asStateFlow()

    @Volatile private var lastHello = 0L
    @Volatile private var lastList = 0L

    /** The chat the band app has open, to send it again when it changes. */
    @Volatile private var openId: Int? = null
    private var openChanged = false
    private var push: Job? = null

    private var lists = 0
    private var opens = 0
    private var sent = 0
    private var failed = 0

    init {
        link.register(APP, this)
    }

    fun installed(): BandApp? = link.installed(APP)

    /** From the notification listener, for every posted notification. */
    fun onPosted(sbn: StatusBarNotification) {
        val chat = read(sbn)
        synchronized(this) {
            if (chat == null) {
                ids.remove(sbn.key)
                if (chats.remove(sbn.key) != null) changed(null)
                return
            }
            chats[sbn.key] = chat
            // Keep the newest few.
            while (chats.size > BandChats.MAX_CHATS) {
                val oldest = chats.entries.minByOrNull { it.value.time } ?: break
                chats.remove(oldest.key)
                ids.remove(oldest.key)
            }
            changed(chat.id)
        }
    }

    @Synchronized
    fun onRemoved(sbn: StatusBarNotification) {
        ids.remove(sbn.key)
        val gone = chats.remove(sbn.key) ?: return
        changed(gone.id)
    }

    /** Reads the chats again from what's showing on the phone, e.g. when the settings page opens. */
    fun refresh() {
        scope.launch { resync() }
    }

    /**
     * Rebuilds the chats from the phone's current notifications: catches ones posted before the
     * app started and follows changes to which apps are forwarded.
     */
    private fun resync() {
        val listener = BandNotificationListener.active ?: return
        val active = runCatching { listener.activeNotifications }.getOrNull() ?: return
        val fresh = active.mapNotNull { sbn -> read(sbn)?.let { sbn.key to it } }
            .sortedByDescending { it.second.time }
            .take(BandChats.MAX_CHATS)
        synchronized(this) {
            chats.clear()
            fresh.forEach { (key, chat) -> chats[key] = chat }
            ids.keys.retainAll(chats.keys)
            _count.value = visible().size
        }
    }

    override fun onConnected() = Unit

    override fun onMessage(payload: ByteArray) {
        val msg = runCatching { JSONObject(payload.decodeToString()) }.getOrNull() ?: return
        when (msg.optString("t")) {
            "hello" -> {
                lastHello = System.currentTimeMillis()
                openId = null
                // The app repeats hello until it's welcomed; one list is enough.
                if (lastHello - lastList > HELLO_DEBOUNCE_MS) {
                    resync()
                    sendList()
                }
            }
            "open" -> {
                val id = msg.optInt("i", -1)
                openId = id
                opens++
                if (!sendChat(id)) sendList() // gone meanwhile: the band goes back to the list
            }
            "send" -> {
                val id = msg.optInt("i", -1)
                val text = msg.optString("r")
                val ok = reply(id, text)
                link.send(APP, JSONObject().put("t", "sent").put("i", id).put("ok", ok).toString())
            }
        }
    }

    /** The chats the band may see, newest first. */
    @Synchronized
    private fun visible(): List<Chat> {
        val s = settings()
        if (!s.notificationsOn) return emptyList()
        return chats.values.filter { it.pkg in s.allowedApps }.sortedByDescending { it.time }.take(BandChats.MAX_CHATS)
    }

    @Synchronized
    private fun find(id: Int): Chat? = chats.values.firstOrNull { it.id == id }

    private fun sendList() {
        val now = System.currentTimeMillis()
        val list = visible()
        val c = JSONArray()
        list.forEach { chat ->
            c.put(
                JSONObject().put("i", chat.id).put("a", chat.app).put("n", chat.title)
                    .put("p", preview(chat)).put("w", BandChats.minutesAgo(chat.time, now)),
            )
        }
        if (link.send(APP, JSONObject().put("t", "list").put("c", c).toString())) {
            lastList = now
            lists++
            LogBook.i("Messages: ${list.size} chats sent to the band app")
        }
    }

    private fun sendChat(id: Int): Boolean {
        val chat = find(id) ?: return false
        if (visible().none { it.id == id }) return false
        val smart = if (chat.freeForm) smartReplies(chat) else emptyList()
        val quick = if (chat.freeForm) quickReplies() else emptyList()
        val replies = BandChats.suggestions(smart, chat.choices, quick, skip = setOf(CallAlerts.ANSWER_REPLY, "-"))
        val band = BandChats.chat(chat.lines, replies)
        val m = JSONArray()
        band.lines.forEach { line ->
            val o = JSONObject().put("s", line.sender).put("x", line.text)
            if (line.own) o.put("o", 1)
            m.put(o)
        }
        val r = JSONArray()
        band.replies.forEach { r.put(it) }
        return link.send(APP, JSONObject().put("t", "chat").put("i", id).put("m", m).put("r", r).toString())
    }

    /** The system's suggested replies for this chat (Android's smart replies), if any. */
    private fun smartReplies(chat: Chat): List<String> = runCatching {
        val listener = BandNotificationListener.active ?: return emptyList()
        val key = synchronized(this) { chats.entries.firstOrNull { it.value === chat }?.key } ?: return emptyList()
        val ranking = NotificationListenerService.Ranking()
        if (!listener.currentRanking.getRanking(key, ranking)) return emptyList()
        ranking.smartReplies.map { it.toString() }
    }.getOrDefault(emptyList())

    /** Fills in the chat's reply field with [text] and fires its reply action. */
    private fun reply(id: Int, text: String): Boolean {
        val chat = find(id)
        val reply = text.trim()
        val result = when {
            chat == null -> "chat gone"
            reply.isEmpty() -> "empty"
            !chat.freeForm && reply !in chat.choices -> "not a choice"
            else -> runCatching {
                val intent = Intent().addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                RemoteInput.addResultsToIntent(arrayOf(chat.input), intent, Bundle().apply { putCharSequence(chat.input.resultKey, reply) })
                RemoteInput.setResultsSource(intent, if (reply in chat.choices) RemoteInput.SOURCE_CHOICE else RemoteInput.SOURCE_FREE_FORM_INPUT)
                chat.reply.send(context, 0, intent)
            }.exceptionOrNull()?.let { it.javaClass.simpleName }
        }
        if (result != null) {
            failed++
            LogBook.w("Messages: reply failed ($result)")
            return false
        }
        sent++
        LogBook.i("Messages: reply sent")
        val markRead = chat?.markRead
        if (markRead != null && settings().msgMarkRead) {
            // A moment later, so the app has the reply before it's told the chat was read.
            scope.launch {
                delay(MARK_READ_DELAY_MS)
                runCatching { markRead.send() }.onFailure { LogBook.w("Messages: mark as read failed (${it.javaClass.simpleName})") }
            }
        }
        return true
    }

    /** Something changed in [id] (or a chat went): tell the band app if it's probably open. */
    private fun changed(id: Int?) {
        _count.value = visible().size
        if (System.currentTimeMillis() - lastHello > LIVE_MS) return
        if (id != null && id == openId) openChanged = true
        push?.cancel()
        push = scope.launch {
            delay(PUSH_DEBOUNCE_MS)
            sendList()
            val open = openId
            val again = synchronized(this@MessageReplies) { openChanged.also { openChanged = false } }
            if (open != null && again) sendChat(open)
        }
    }

    /** The chat in a notification, or null when it isn't one the band may answer. */
    private fun read(sbn: StatusBarNotification): Chat? {
        val pkg = sbn.packageName
        if (pkg == context.packageName) return null
        val s = settings()
        if (!s.notificationsOn || pkg !in s.allowedApps) return null
        val n = sbn.notification
        if (sbn.isOngoing || n.flags and Notification.FLAG_GROUP_SUMMARY != 0 || n.category == Notification.CATEGORY_CALL) return null
        val action = replyAction(n) ?: return null
        val inputs = action.remoteInputs ?: return null
        val input = inputs.firstOrNull { it.allowFreeFormInput } ?: inputs.firstOrNull() ?: return null
        val pending = action.actionIntent ?: return null
        val markRead = n.actions.orEmpty().firstOrNull { it.semanticAction == Notification.Action.SEMANTIC_ACTION_MARK_AS_READ }?.actionIntent

        val extras = n.extras
        val messaging = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n)
        val title: String
        val lines: List<ChatLine>
        var time = sbn.postTime
        if (messaging != null && messaging.messages.isNotEmpty()) {
            val me = messaging.user
            lines = messaging.messages.takeLast(BandChats.MAX_LINES).map { m ->
                // No sender, or sent as the user, is the user's own (as NotificationForwarder reads it).
                val own = m.person == null || (me.name != null && m.person?.name?.toString() == me.name?.toString() && m.person?.key == me.key)
                ChatLine(if (own) "" else m.person?.name?.toString().orEmpty(), m.text?.toString().orEmpty(), own)
            }
            title = messaging.conversationTitle?.toString()
                ?: extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
                ?: extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
            messaging.messages.last().timestamp.takeIf { it > 0 }?.let { time = it }
        } else {
            title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
            val text = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
                ?: extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
                ?: ""
            lines = listOf(ChatLine("", text))
        }
        if (title.isBlank() && lines.all { it.text.isBlank() }) return null

        val id = synchronized(this) { ids.getOrPut(sbn.key) { nextId++ } }
        return Chat(
            id = id,
            pkg = pkg,
            app = BandChats.clip(appLabel(pkg), BandChats.APP_CHARS),
            title = BandChats.clip(BandChats.oneLine(title), BandChats.TITLE_CHARS),
            lines = lines,
            time = time,
            reply = pending,
            input = input,
            choices = input.choices.orEmpty().map { it.toString() },
            markRead = markRead,
        )
    }

    /** The notification's reply action: the one marked as reply, else any that takes text. */
    private fun replyAction(n: Notification): Notification.Action? {
        val withInput = n.actions.orEmpty().filter { !it.remoteInputs.isNullOrEmpty() && it.actionIntent != null }
        return withInput.firstOrNull { it.semanticAction == Notification.Action.SEMANTIC_ACTION_REPLY }
            ?: withInput.firstOrNull()
            // Some apps put their reply only in the wearable extension.
            ?: Notification.WearableExtender(n).actions.firstOrNull { !it.remoteInputs.isNullOrEmpty() && it.actionIntent != null }
    }

    /** The line under the chat's name: the last message, "Name: " in front when someone else in a group wrote it. */
    private fun preview(chat: Chat): String {
        val last = chat.lines.lastOrNull { it.text.isNotBlank() } ?: return ""
        val who = when {
            last.own -> "You"
            last.sender.isNotBlank() && last.sender != chat.title -> last.sender
            else -> null
        }
        return BandChats.preview(if (who != null) "$who: ${last.text}" else last.text)
    }

    private fun appLabel(pkg: String): String = labels.getOrPut(pkg) {
        runCatching {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault(pkg.substringAfterLast('.'))
    }

    fun report(): List<String> = listOf(
        "Messages: band app ${if (installed() != null) "installed" else "not installed"}; ${count.value} chats; " +
            "$lists lists sent, $opens opened, $sent replies sent, $failed failed",
    )

    companion object {
        const val APP = "${BandAppLink.OUR_PREFIX}.msg"
        private const val HELLO_DEBOUNCE_MS = 1_500L
        private const val PUSH_DEBOUNCE_MS = 1_000L
        private const val MARK_READ_DELAY_MS = 1_000L
        private const val LIVE_MS = 10 * 60_000L
    }
}
