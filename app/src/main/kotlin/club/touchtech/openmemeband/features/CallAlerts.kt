package club.touchtech.openmemeband.features

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.telecom.TelecomManager
import android.telephony.SmsManager
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import club.touchtech.openmemeband.data.BandConnection
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.Alerts
import club.touchtech.openmemeband.protocol.features.Incoming
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.LocalDateTime
import java.util.concurrent.atomic.AtomicInteger

/** The band's quick SMS replies for calls, and how many it takes. */
data class QuickReplies(val replies: List<String>, val min: Int, val max: Int) {
    val supported: Boolean get() = max > 0
}

/**
 * Incoming calls on the band: caller on ring, close the call screen when it stops ringing,
 * reject/mute from the band, and quick SMS replies. Numbers, names and reply text are never logged.
 */
class CallAlerts(
    private val context: Context,
    private val connection: BandConnection,
    private val settings: () -> FeatureState,
) {
    @Volatile private var ringing = false
    private var shownNumber: String? = null

    /** A call is on the band's screen, so a quick reply from the band is for the caller. */
    val showingCall: Boolean get() = ringing
    private var mutedVolume: Int? = null
    private var calls = 0
    private var smsSent = 0
    private var smsFailed = 0

    private val _quickReplies = MutableStateFlow<QuickReplies?>(null)

    /** What the band last reported; null until read after a connect. */
    val quickReplies: StateFlow<QuickReplies?> = _quickReplies.asStateFlow()

    private val main = Handler(Looper.getMainLooper())
    private val replySeq = AtomicInteger()

    /** The quick reply waiting for the SMS sent-result, so the band gets exactly one answer. */
    @Volatile private var pendingReply: Int? = null

    private val smsSentReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            finishReply(intent.getIntExtra(EXTRA_REPLY_ID, -1), resultCode == Activity.RESULT_OK, "result code $resultCode")
        }
    }

    private val receiver = object : BroadcastReceiver() {
        @Suppress("DEPRECATION") // EXTRA_INCOMING_NUMBER is still the only way short of becoming a dialer.
        override fun onReceive(context: Context, intent: Intent) {
            val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE)
            val number = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)
            onPhoneState(state, number)
        }
    }

    /** Listens for call state; needs READ_PHONE_STATE (and READ_CALL_LOG for the number). */
    fun start() {
        val filter = IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED)
        runCatching { ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED) }
            .onFailure { LogBook.w("Couldn't listen for calls", it) }
        runCatching {
            ContextCompat.registerReceiver(context, smsSentReceiver, IntentFilter(ACTION_SMS_SENT), ContextCompat.RECEIVER_NOT_EXPORTED)
        }.onFailure { LogBook.w("Couldn't listen for SMS results", it) }
    }

    /** Reads the band's quick replies; called after every login. */
    fun onReady() {
        connection.send(Alerts.cannedRepliesRequest(), "read quick replies")
    }

    /** Replaces the band's quick replies, padded or trimmed to what it accepts. */
    fun setQuickReplies(replies: List<String>): Boolean {
        val current = _quickReplies.value ?: return false
        if (!current.supported) return false
        val cleaned = replies.map { it.trim() }.filter { it.isNotEmpty() }.take(current.max)
        val padded = cleaned + List((current.min - cleaned.size).coerceAtLeast(0)) { "-" }
        val ok = connection.send(Alerts.setCannedReplies(padded, current.min, current.max), "write ${padded.size} quick replies")
        if (ok) {
            _quickReplies.value = current.copy(replies = padded)
            connection.send(Alerts.cannedRepliesRequest(), "read quick replies back")
        }
        return ok
    }

    private fun repliesAllowed(): Boolean =
        granted(Manifest.permission.SEND_SMS) && _quickReplies.value?.let { it.supported && it.replies.any { r -> r != "-" } } == true

    @Synchronized
    private fun onPhoneState(state: String?, number: String?) {
        when (state) {
            TelephonyManager.EXTRA_STATE_RINGING -> {
                if (!settings().callsOn) return
                // The broadcast comes twice when we may read the number: once without, once with it.
                // The second one re-sends id 0 with the number, which replaces the first on the band.
                if (ringing && (number == null || number == shownNumber)) return
                if (!ringing) calls++
                ringing = true
                shownNumber = number
                val name = number?.let(::contactName)
                connection.send(
                    Alerts.incomingCall(name, number, LocalDateTime.now(), repliesAllowed = number != null && repliesAllowed()),
                    "incoming call (number ${if (number != null) "known" else "hidden"}, contact ${name != null})",
                )
            }
            TelephonyManager.EXTRA_STATE_OFFHOOK, TelephonyManager.EXTRA_STATE_IDLE -> {
                if (!ringing) return
                ringing = false
                shownNumber = null
                connection.send(Alerts.callEnded(), "call ended")
                restoreRinger()
            }
        }
    }

    @SuppressLint("MissingPermission") // checked just before use
    fun onBand(event: Incoming) {
        when (event) {
            Incoming.RejectCall -> endCall("rejected from the band")
            Incoming.MuteCall -> silenceRinger()
            is Incoming.SmsReply -> sendQuickReply(event)
            is Incoming.CannedReplies -> {
                _quickReplies.value = QuickReplies(event.replies, event.min, event.max)
                LogBook.i("Band quick replies: ${event.replies.size} (min ${event.min}, max ${event.max})")
            }
            else -> Unit
        }
    }

    @SuppressLint("MissingPermission") // checked on the first line
    private fun endCall(why: String) {
        if (!granted(Manifest.permission.ANSWER_PHONE_CALLS)) return LogBook.w("Call $why: no permission to end calls")
        runCatching {
            @Suppress("DEPRECATION") // still works for companion apps; the replacement needs a full InCallService
            context.getSystemService(TelecomManager::class.java).endCall()
        }.onSuccess { LogBook.i("Call $why: $it") }.onFailure { LogBook.w("Couldn't end the call", it) }
    }

    /** 7/13: text the caller the chosen reply, end the call, and answer 7/14 once the SMS is out. */
    @SuppressLint("MissingPermission") // checked just before use
    private fun sendQuickReply(reply: Incoming.SmsReply) {
        val number = reply.number?.takeIf { it.isNotBlank() }
        val text = reply.message?.takeIf { it.isNotBlank() }
        if (number == null || text == null || !granted(Manifest.permission.SEND_SMS)) {
            LogBook.w("Quick reply refused (number ${number != null}, text ${text != null}, SMS permission ${granted(Manifest.permission.SEND_SMS)})")
            smsFailed++
            connection.send(Alerts.smsReplyResult(sent = false), "quick reply refused")
            return
        }
        val id = replySeq.incrementAndGet()
        pendingReply = id
        val sent = PendingIntent.getBroadcast(
            context,
            id,
            Intent(ACTION_SMS_SENT).setPackage(context.packageName).putExtra(EXTRA_REPLY_ID, id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT,
        )
        runCatching {
            val sms = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                context.getSystemService(SmsManager::class.java)
            } else {
                @Suppress("DEPRECATION")
                SmsManager.getDefault()
            }
            val parts = sms.divideMessage(text)
            if (parts.size <= 1) {
                sms.sendTextMessage(number, null, text, sent, null)
            } else {
                // Only the last part reports back; the reply counts as sent when that one is.
                val intents = ArrayList<PendingIntent?>(List(parts.size) { i -> if (i == parts.lastIndex) sent else null })
                sms.sendMultipartTextMessage(number, null, parts, intents, null)
            }
        }.onSuccess {
            LogBook.i("Quick reply SMS queued")
            main.postDelayed({ finishReply(id, false, "no result in ${SMS_TIMEOUT_MS / 1000} s") }, SMS_TIMEOUT_MS)
        }.onFailure {
            LogBook.w("Couldn't send the quick reply", it)
            finishReply(id, false, "send failed")
        }
        endCall("ended after a quick reply")
    }

    private fun finishReply(id: Int, ok: Boolean, detail: String) {
        synchronized(this) {
            if (pendingReply != id) return
            pendingReply = null
        }
        if (ok) smsSent++ else smsFailed++
        LogBook.i("Quick reply ${if (ok) "sent" else "failed ($detail)"}")
        connection.send(Alerts.smsReplyResult(sent = ok), "quick reply result")
    }

    /** TelecomManager.silenceRinger needs a system permission, so mute the ring stream until the call stops ringing. */
    @Synchronized
    private fun silenceRinger() {
        if (!ringing || mutedVolume != null) return
        val audio = context.getSystemService(AudioManager::class.java)
        runCatching {
            mutedVolume = audio.getStreamVolume(AudioManager.STREAM_RING)
            audio.adjustStreamVolume(AudioManager.STREAM_RING, AudioManager.ADJUST_MUTE, 0)
        }.onSuccess { LogBook.i("Ring stream muted from the band") }.onFailure { LogBook.w("Couldn't mute the ringer", it) }
    }

    @Synchronized
    private fun restoreRinger() {
        if (mutedVolume == null) return
        mutedVolume = null
        runCatching {
            context.getSystemService(AudioManager::class.java).adjustStreamVolume(AudioManager.STREAM_RING, AudioManager.ADJUST_UNMUTE, 0)
        }
    }

    private fun contactName(number: String): String? {
        if (!granted(Manifest.permission.READ_CONTACTS)) return null
        val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        return runCatching {
            context.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull()
    }

    private fun granted(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    fun report(): List<String> = listOf(
        "Calls on: ${settings().callsOn}; phone state: ${granted(Manifest.permission.READ_PHONE_STATE)}, " +
            "call log (number): ${granted(Manifest.permission.READ_CALL_LOG)}, contacts: ${granted(Manifest.permission.READ_CONTACTS)}, " +
            "end calls: ${granted(Manifest.permission.ANSWER_PHONE_CALLS)}; calls shown since start: $calls",
        "Quick replies: ${_quickReplies.value?.let { "${it.replies.size} on band (min ${it.min}, max ${it.max})" } ?: "not read"}; " +
            "SMS permission: ${granted(Manifest.permission.SEND_SMS)}; replies sent $smsSent, failed $smsFailed",
    )

    companion object {
        val PERMISSIONS = arrayOf(
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.READ_CALL_LOG,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.ANSWER_PHONE_CALLS,
        )

        private const val ACTION_SMS_SENT = "club.touchtech.openmemeband.QUICK_REPLY_SENT"
        private const val EXTRA_REPLY_ID = "reply"
        private const val SMS_TIMEOUT_MS = 20_000L
    }
}
