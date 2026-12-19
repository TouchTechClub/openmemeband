package club.touchtech.openmemeband.features

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.content.ContextCompat
import club.touchtech.openmemeband.MainActivity
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.BandConnection
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.Alerts
import club.touchtech.openmemeband.protocol.features.Incoming
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Find band (make it vibrate), find phone (ring loudly when the band asks), and the band's
 * "mute phone" toggle.
 */
class FindAndSilent(
    private val context: Context,
    private val connection: BandConnection,
    private val scope: CoroutineScope,
    private val settings: () -> FeatureState,
) {
    private val _findingBand = MutableStateFlow(false)
    val findingBand: StateFlow<Boolean> = _findingBand.asStateFlow()

    private val _phoneRinging = MutableStateFlow(false)
    val phoneRinging: StateFlow<Boolean> = _phoneRinging.asStateFlow()

    private val _wearingMode = MutableStateFlow<Int?>(null)
    val wearingMode: StateFlow<Int?> = _wearingMode.asStateFlow()

    private var player: MediaPlayer? = null
    private var savedAlarmVolume: Int? = null
    private var ringTimeout: Job? = null
    private var bandTimeout: Job? = null

    private val stopReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = stopRinging(tellBand = true)
    }

    fun start() {
        createChannel()
        runCatching {
            ContextCompat.registerReceiver(context, stopReceiver, IntentFilter(ACTION_FOUND_PHONE), ContextCompat.RECEIVER_NOT_EXPORTED)
        }
    }

    /** Another band was chosen: forget the wear mode the old one reported. */
    fun onBandChanged() {
        _wearingMode.value = null
    }

    fun findBand(start: Boolean): Boolean {
        val ok = connection.send(Alerts.findBand(start), if (start) "find band" else "stop finding band")
        _findingBand.value = start && ok
        bandTimeout?.cancel()
        if (start && ok) {
            bandTimeout = scope.launch {
                delay(FIND_BAND_UI_TIMEOUT_MS)
                _findingBand.value = false
            }
        }
        return ok
    }

    fun onBand(event: Incoming) {
        when (event) {
            Incoming.BandFound -> {
                _findingBand.value = false
                LogBook.i("Band found (stopped on the band)")
            }
            is Incoming.FindPhone -> if (event.start) startRinging() else stopRinging(tellBand = false)
            Incoming.SilentModeQuery -> sendSilentMode(force = true)
            is Incoming.SilentModeSet -> applySilentMode(event.silent)
            is Incoming.WearingMode -> _wearingMode.value = event.mode
            else -> Unit
        }
    }

    /** Pushes the phone's ringer state; called on the band's query and when the ringer changes. */
    @Synchronized
    fun sendSilentMode(force: Boolean = false) {
        val audio = context.getSystemService(AudioManager::class.java)
        val silent = audio.ringerMode != AudioManager.RINGER_MODE_NORMAL
        val now = System.currentTimeMillis()
        // Our own ringer change also fires the system broadcast; don't tell the band twice.
        if (!force && silent == lastSilentSent && now - lastSilentAt < SILENT_DEDUPE_MS) return
        if (connection.send(Alerts.phoneSilentMode(silent), "phone silent=$silent")) {
            lastSilentSent = silent
            lastSilentAt = now
        }
    }

    private var lastSilentSent: Boolean? = null
    private var lastSilentAt = 0L

    private fun applySilentMode(silent: Boolean) {
        if (!settings().silentSyncOn) return LogBook.i("Band asked to ${if (silent) "mute" else "unmute"} the phone; sync is off")
        val audio = context.getSystemService(AudioManager::class.java)
        val notifications = context.getSystemService(NotificationManager::class.java)
        val target = when {
            !silent -> AudioManager.RINGER_MODE_NORMAL
            notifications.isNotificationPolicyAccessGranted -> AudioManager.RINGER_MODE_SILENT
            else -> AudioManager.RINGER_MODE_VIBRATE
        }
        runCatching { audio.ringerMode = target }
            .onSuccess { LogBook.i("Phone ringer set to $target from the band") }
            .onFailure { LogBook.w("Couldn't change the ringer", it) }
        sendSilentMode()
    }

    @Synchronized
    private fun startRinging() {
        if (!settings().findPhoneOn) return LogBook.i("Band asked to find the phone; find phone is off")
        if (_phoneRinging.value) return
        LogBook.i("Finding phone: ringing")
        val audio = context.getSystemService(AudioManager::class.java)
        runCatching {
            savedAlarmVolume = audio.getStreamVolume(AudioManager.STREAM_ALARM)
            audio.setStreamVolume(AudioManager.STREAM_ALARM, audio.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0)
        }
        val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
        player = runCatching {
            MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
                )
                setDataSource(context, uri)
                isLooping = true
                prepare()
                start()
            }
        }.onFailure { LogBook.w("Couldn't play the ringtone", it) }.getOrNull()
        runCatching { vibrator().vibrate(VibrationEffect.createWaveform(longArrayOf(0, 800, 400), 0)) }
        _phoneRinging.value = true
        showNotification()
        ringTimeout = scope.launch {
            delay(FIND_PHONE_TIMEOUT_MS)
            stopRinging(tellBand = true)
        }
    }

    @Synchronized
    fun stopRinging(tellBand: Boolean) {
        if (!_phoneRinging.value) return
        ringTimeout?.cancel()
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
        runCatching { vibrator().cancel() }
        savedAlarmVolume?.let { v ->
            runCatching { context.getSystemService(AudioManager::class.java).setStreamVolume(AudioManager.STREAM_ALARM, v, 0) }
        }
        savedAlarmVolume = null
        _phoneRinging.value = false
        context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        LogBook.i("Finding phone: stopped${if (tellBand) " on the phone" else " on the band"}")
        if (tellBand) connection.send(Alerts.findPhoneStopped(), "found phone")
    }

    private fun vibrator(): Vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        context.getSystemService(VibratorManager::class.java).defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Vibrator::class.java)
    }

    private fun createChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.find_channel),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = context.getString(R.string.find_channel_desc)
            setSound(null, null) // we play the sound ourselves on the alarm stream
            enableVibration(false)
        }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun showNotification() {
        val stop = PendingIntent.getBroadcast(
            context,
            0,
            Intent(ACTION_FOUND_PHONE).setPackage(context.packageName),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val open = PendingIntent.getActivity(context, 2, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_band)
            .setContentTitle(context.getString(R.string.find_phone_title))
            .setContentText(
                context.getString(
                    if (context.getSystemService(AudioManager::class.java).ringerMode != AudioManager.RINGER_MODE_NORMAL) {
                        R.string.band_find_phone_silent
                    } else {
                        R.string.find_phone_text
                    },
                ),
            )
            .setContentIntent(open)
            .setDeleteIntent(stop)
            .setCategory(Notification.CATEGORY_ALARM)
            .addAction(Notification.Action.Builder(null, context.getString(R.string.find_phone_found), stop).build())
            .build()
        runCatching { context.getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification) }
    }

    fun report(): List<String> {
        val nm = context.getSystemService(NotificationManager::class.java)
        return listOf(
            "Find phone on: ${settings().findPhoneOn}; notifications allowed: ${nm.areNotificationsEnabled()}",
            "Silent sync on: ${settings().silentSyncOn}; DND access: ${nm.isNotificationPolicyAccessGranted}; wearing mode: ${_wearingMode.value}",
        )
    }

    private companion object {
        const val CHANNEL_ID = "find_phone"
        const val NOTIFICATION_ID = 20
        const val ACTION_FOUND_PHONE = "club.touchtech.openmemeband.FOUND_PHONE"
        const val FIND_PHONE_TIMEOUT_MS = 60_000L
        const val FIND_BAND_UI_TIMEOUT_MS = 30_000L
        const val SILENT_DEDUPE_MS = 3_000L
    }
}
