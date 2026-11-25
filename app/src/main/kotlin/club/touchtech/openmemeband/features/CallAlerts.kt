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
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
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
 * reject/mute from the band, and quick SMS replies. With "Answer from the band", one quick reply
 * is [ANSWER_REPLY]: picking it answers the call, on the headset if one is connected, otherwise on
 * the speaker. Numbers, names and reply text are never logged.
 */
class CallAlerts(
    private val context: Context,
    private val connection: BandConnection,
    private val settings: () -> FeatureState,
) {
    @Volatile private var ringing = false
    private var shownNumber: String? = null
    private var mutedVolume: Int? = null
    private var calls = 0
    private var smsSent = 0
    private var smsFailed = 0
    private var answers = 0

    /** We answered the current call from the band and may have moved it to the speaker. */
    @Volatile private var answeredFromBand = false
    @Volatile private var speakerSet = false

    /**
     * The band follows every quick reply with a reject (7/2) about 60 ms later, since for it a reply
     * means "text them and hang up". After "Answer call" that reject is ignored until this time.
     */
    @Volatile private var ignoreRejectUntil = 0L

    /** The "Answer call" entry is written at most once per connection, so a band that changes it can't loop. */
    @Volatile private var answerEntryWritten = false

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
        answerEntryWritten = false
        connection.send(Alerts.cannedRepliesRequest(), "read quick replies")
    }

    /**
     * Replaces the band's quick SMS replies, padded or trimmed to what it accepts. "Answer call"
     * stays first when it's on, and isn't one of [replies].
     */
    fun setQuickReplies(replies: List<String>): Boolean {
        val current = _quickReplies.value ?: return false
        if (!current.supported) return false
        val cleaned = replies.map { it.trim() }.filter { it.isNotEmpty() && it != ANSWER_REPLY }
        return write(current, if (wantAnswerEntry()) listOf(ANSWER_REPLY) + cleaned else cleaned)
    }

    /**
     * Adds or removes "Answer call" on the band to match the switch ([on]: its new value). On its
     * own after reading the band's list, at most once per connection; [force] when the user flips it.
     */
    fun syncAnswerEntry(on: Boolean = settings().answerFromBand, force: Boolean = false) {
        val current = _quickReplies.value ?: return
        if (!current.supported || (answerEntryWritten && !force)) return
        val want = on && granted(Manifest.permission.ANSWER_PHONE_CALLS)
        if ((ANSWER_REPLY in current.replies) == want) return
        answerEntryWritten = true
        val others = smsReplies(current.replies)
        write(current, if (want) listOf(ANSWER_REPLY) + others else others)
    }

    private fun write(current: QuickReplies, list: List<String>): Boolean {
        val cut = list.take(current.max)
        val padded = cut + List((current.min - cut.size).coerceAtLeast(0)) { "-" }
        val ok = connection.send(Alerts.setCannedReplies(padded, current.min, current.max), "write ${padded.size} quick replies")
        if (ok) {
            _quickReplies.value = current.copy(replies = padded)
            connection.send(Alerts.cannedRepliesRequest(), "read quick replies back")
        }
        return ok
    }

    private fun wantAnswerEntry() = settings().answerFromBand && granted(Manifest.permission.ANSWER_PHONE_CALLS)

    private fun smsRepliesAllowed(): Boolean =
        granted(Manifest.permission.SEND_SMS) && _quickReplies.value?.let { it.supported && smsReplies(it.replies).isNotEmpty() } == true

    private fun answerAllowed(): Boolean =
        wantAnswerEntry() && _quickReplies.value?.replies?.contains(ANSWER_REPLY) == true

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
                    Alerts.incomingCall(name, number, LocalDateTime.now(), repliesAllowed = (number != null && smsRepliesAllowed()) || answerAllowed()),
                    "incoming call (number ${if (number != null) "known" else "hidden"}, contact ${name != null})",
                )
            }
            TelephonyManager.EXTRA_STATE_OFFHOOK, TelephonyManager.EXTRA_STATE_IDLE -> {
                if (state == TelephonyManager.EXTRA_STATE_IDLE) {
                    restoreAudio()
                } else if (answeredFromBand && ringing) {
                    // Picked up: let the dialer set up its audio first, then check it took.
                    main.postDelayed({ routeAudio(retry = true) }, ROUTE_DELAY_MS)
                }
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
            Incoming.RejectCall -> if (SystemClock.elapsedRealtime() < ignoreRejectUntil) {
                LogBook.i("Band's reject after Answer call ignored")
            } else {
                endCall("rejected from the band")
            }
            Incoming.MuteCall -> silenceRinger()
            is Incoming.SmsReply -> sendQuickReply(event)
            is Incoming.CannedReplies -> {
                _quickReplies.value = QuickReplies(event.replies, event.min, event.max)
                LogBook.i("Band quick replies: ${event.replies.size} (min ${event.min}, max ${event.max}), answer entry ${ANSWER_REPLY in event.replies}")
                syncAnswerEntry()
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
        if (reply.message?.trim() == ANSWER_REPLY) {
            // Set before answering: the band's reject may arrive while we're still in here.
            ignoreRejectUntil = SystemClock.elapsedRealtime() + IGNORE_REJECT_MS
            return answerCall()
        }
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

    /** "Answer call" was picked on the band: pick up; [routeAudio] follows once the call is off-hook. */
    @SuppressLint("MissingPermission") // checked on the first line
    private fun answerCall() {
        val ok = ringing && granted(Manifest.permission.ANSWER_PHONE_CALLS) && runCatching {
            @Suppress("DEPRECATION") // still works with ANSWER_PHONE_CALLS; the replacement needs a full InCallService
            context.getSystemService(TelecomManager::class.java).acceptRingingCall()
        }.onFailure { LogBook.w("Couldn't answer the call", it) }.isSuccess
        if (!ok) ignoreRejectUntil = 0L
        if (ok) {
            answers++
            answeredFromBand = true
            LogBook.i("Call answered from the band")
        } else {
            LogBook.w("Answer from the band refused (ringing $ringing, permission ${granted(Manifest.permission.ANSWER_PHONE_CALLS)})")
        }
        connection.send(Alerts.smsReplyResult(sent = ok), "answer result")
    }

    /**
     * After answering from the band: a connected headset (Bluetooth or wired) already gets the
     * call, so leave it; otherwise ask for the speaker. Checks once more, as the dialer may set its
     * own route after us.
     */
    private fun routeAudio(retry: Boolean) {
        if (!answeredFromBand) return
        val audio = context.getSystemService(AudioManager::class.java)
        val devices = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            audio.availableCommunicationDevices
        } else {
            audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
        }
        if (devices.any { it.type in HEADSETS }) {
            LogBook.i("Answered from the band: headset connected, the call stays on it")
            return
        }
        val requested = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val speaker = devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                speaker != null && audio.setCommunicationDevice(speaker)
            } else {
                @Suppress("DEPRECATION")
                audio.isSpeakerphoneOn = true
                true
            }
        }.onFailure { LogBook.w("Couldn't switch the call to the speaker", it) }.getOrDefault(false)
        speakerSet = speakerSet || requested
        val now = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) audio.communicationDevice?.type else null
        LogBook.i("Answered from the band: speaker requested ($requested), call audio now on device type $now")
        if (retry) main.postDelayed({ routeAudio(retry = false) }, ROUTE_CHECK_MS)
    }

    /** The call is over: give the audio route back. */
    private fun restoreAudio() {
        if (speakerSet) {
            val audio = context.getSystemService(AudioManager::class.java)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    audio.clearCommunicationDevice()
                } else {
                    @Suppress("DEPRECATION")
                    audio.isSpeakerphoneOn = false
                }
            }
        }
        speakerSet = false
        answeredFromBand = false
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
        "Quick replies: ${_quickReplies.value?.let { "${it.replies.size} on band (min ${it.min}, max ${it.max}), answer entry ${ANSWER_REPLY in it.replies}" } ?: "not read"}; " +
            "SMS permission: ${granted(Manifest.permission.SEND_SMS)}; replies sent $smsSent, failed $smsFailed; answered from the band $answers",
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

        /** The quick reply that answers the call instead of texting. */
        const val ANSWER_REPLY = "Answer call"
        private const val ROUTE_DELAY_MS = 700L
        private const val ROUTE_CHECK_MS = 2_000L
        private const val IGNORE_REJECT_MS = 5_000L
        private val HEADSETS = setOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_HEARING_AID,
        )

        /** The SMS replies among what the band has: not padding, not "Answer call". */
        fun smsReplies(replies: List<String>): List<String> = replies.filter { it != "-" && it != ANSWER_REPLY }
    }
}
