package club.touchtech.openmemeband.features

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.provider.ContactsContract
import android.telecom.TelecomManager
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import club.touchtech.openmemeband.data.BandConnection
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.Alerts
import club.touchtech.openmemeband.protocol.features.Incoming
import java.time.LocalDateTime

/**
 * Incoming calls on the band: caller on ring, close the call screen when it stops ringing, and
 * reject/mute from the band. Numbers and names are never logged.
 */
class CallAlerts(
    private val context: Context,
    private val connection: BandConnection,
    private val settings: () -> FeatureState,
) {
    private var ringing = false
    private var shownNumber: String? = null
    private var mutedVolume: Int? = null
    private var calls = 0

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
    }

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
                    Alerts.incomingCall(name, number, LocalDateTime.now(), repliesAllowed = false),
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
            Incoming.RejectCall -> {
                if (!granted(Manifest.permission.ANSWER_PHONE_CALLS)) return LogBook.w("Reject from band: no permission to end calls")
                runCatching {
                    @Suppress("DEPRECATION") // still works for companion apps; the replacement needs a full InCallService
                    context.getSystemService(TelecomManager::class.java).endCall()
                }.onSuccess { LogBook.i("Call rejected from the band: $it") }.onFailure { LogBook.w("Couldn't reject the call", it) }
            }
            Incoming.MuteCall -> silenceRinger()
            is Incoming.SmsReply -> {
                // Quick SMS replies aren't offered (we never set repliesAllowed); tell the band it failed.
                connection.send(Alerts.smsReplyResult(sent = false), "sms reply refused")
            }
            else -> Unit
        }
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
    )

    companion object {
        val PERMISSIONS = arrayOf(
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.READ_CALL_LOG,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.ANSWER_PHONE_CALLS,
        )
    }
}
