package club.touchtech.openmemeband.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.Build
import android.os.IBinder
import android.os.LocaleList
import android.os.ParcelUuid
import android.provider.Settings
import android.util.Log
import java.util.UUID
import club.touchtech.openmemeband.MainActivity
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkError
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.health.PhoneGps
import club.touchtech.openmemeband.ui.band.bandModelName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Foreground service that keeps the band connected while the app is in the background.
 * It owns no connection logic itself: it keeps the process alive, runs the manager's reconnect
 * loop, mirrors the link state into its notification, and forwards clock and Bluetooth changes.
 */
class BandService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val manager get() = bandManager
    private var shownLocales = LocaleList.getEmptyLocaleList()
    private var bleScanner: BluetoothLeScanner? = null
    private val bleKeepAliveCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult?) = Unit
    }

    private fun startBleKeepAlive() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            checkSelfPermission(android.Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED
        ) return
        val scanner = getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeScanner ?: return
        val filter = ScanFilter.Builder()
            .setServiceUuid(ParcelUuid(UUID.fromString("0000fee0-0000-1000-8000-00805f9b34fb")))
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_POWER)
            .build()
        runCatching {
            scanner.startScan(listOf(filter), settings, bleKeepAliveCallback)
            bleScanner = scanner
        }.onFailure {
            Log.w(TAG, "BLE keep-alive scan failed", it)
        }
    }

    private fun stopBleKeepAlive() {
        val scanner = bleScanner ?: return
        bleScanner = null
        runCatching { scanner.stopScan(bleKeepAliveCallback) }
    }

    private val systemEvents = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> manager.connection.syncClock()
                BluetoothAdapter.ACTION_STATE_CHANGED ->
                    if (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1) == BluetoothAdapter.STATE_ON) manager.nudge()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        shownLocales = resources.configuration.locales
        createChannel()
        if (!enterForeground(buildNotification(manager.link.value))) {
            stopSelf()
            return
        }
        startBleKeepAlive()

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(systemEvents, filter, RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(systemEvents, filter)
        }

        val notifier = scope.launch {
            val notifications = getSystemService(NotificationManager::class.java)
            manager.link.collect { state ->
                // Idle/Failed mean we're about to stop; posting then would leave an orphaned notification.
                if (state !is LinkState.Idle && state !is LinkState.Failed) {
                    notifications.notify(NOTIFICATION_ID, buildNotification(state))
                }
            }
        }
        scope.launch {
            // A band workout borrowing the phone's GPS needs the location type while it runs.
            PhoneGps.sharing.collect { on ->
                locationMode = on && checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                enterForeground(buildNotification(manager.link.value))
            }
        }
        scope.launch {
            manager.runUntilStopped()
            notifier.cancel()
            leaveForeground()
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) manager.setKeepConnected(false)
        return START_STICKY
    }

    /** A new language: the notification and its channel are written again in it. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (newConfig.locales == shownLocales) return
        shownLocales = newConfig.locales
        createChannel()
        val state = manager.link.value
        if (state !is LinkState.Idle && state !is LinkState.Failed) {
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(state))
        }
    }

    override fun onDestroy() {
        stopBleKeepAlive()
        scope.cancel()
        runCatching { unregisterReceiver(systemEvents) }
        leaveForeground()
        super.onDestroy()
    }

    private fun leaveForeground() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private var locationMode = false

    private fun enterForeground(notification: Notification): Boolean = try {
        val types = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or
            if (locationMode) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        startForeground(NOTIFICATION_ID, notification, types)
        true
    } catch (e: Exception) {
        // E.g. Bluetooth permission revoked, or the OS refused a start from the background.
        Log.w(TAG, "Couldn't enter the foreground", e)
        false
    }

    private fun createChannel() {
        val notifications = getSystemService(NotificationManager::class.java)
        // Minimised: no sound, no status-bar icon, folded at the bottom of the shade. Users who don't
        // want it at all can switch the channel off; the service keeps running either way.
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_connection),
            NotificationManager.IMPORTANCE_MIN,
        ).apply {
            description = getString(R.string.notif_channel_connection_desc)
            setShowBadge(false)
        }
        notifications.createNotificationChannel(channel)
        notifications.deleteNotificationChannel(OLD_CHANNEL_ID)
    }

    private fun buildNotification(state: LinkState): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        if (locationMode) {
            // Lending GPS to a band workout: say so, and only offer to open the app.
            return notification(
                getString(R.string.notif_workout_gps),
                getString(R.string.workouts_notif_text),
                getString(R.string.workouts_notif_sub),
                open,
                Notification.Action.Builder(null, getString(R.string.workouts_notif_open), open).build(),
            )
        }
        val hide = PendingIntent.getActivity(
            this,
            2,
            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                .putExtra(Settings.EXTRA_CHANNEL_ID, CHANNEL_ID)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val title = when (state) {
            is LinkState.Connected -> state.battery?.let {
                getString(
                    if (it.charging == true) R.string.band_notif_connected_charging else R.string.notif_connected_battery,
                    it.levelPercent,
                )
            } ?: getString(R.string.notif_connected)
            LinkState.Connecting, is LinkState.LoggingIn -> getString(R.string.notif_connecting)
            is LinkState.Waiting -> getString(
                if (state.lastError == LinkError.BLUETOOTH_OFF) R.string.notif_bluetooth_off else R.string.notif_waiting,
            )
            is LinkState.Failed -> getString(R.string.notif_stopped)
            LinkState.Idle -> getString(R.string.notif_connecting)
        }
        val text = (state as? LinkState.Connected)?.let {
            getString(R.string.band_notif_in_reach, bandModelName(it.info?.model, null) ?: getString(R.string.band_your_band))
        }
        return notification(
            title,
            text,
            getString(R.string.band_notif_sub),
            open,
            Notification.Action.Builder(null, getString(R.string.band_notif_hide), hide).build(),
        )
    }

    private fun notification(title: String, text: String?, sub: String, open: PendingIntent, action: Notification.Action) =
        Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_band)
            .setContentTitle(title)
            .setContentText(text)
            .setSubText(sub)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_SERVICE)
            .addAction(action)
            .build()

    companion object {
        private const val TAG = "OpenMemeBand"

        /** Public so the app can open this channel's settings for the user to hide it. */
        const val CHANNEL_ID = "band_link"
        private const val OLD_CHANNEL_ID = "connection"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_STOP = "club.touchtech.openmemeband.STOP"

        /** Starts (or pokes) the service. Swallows the OS refusing a background start. */
        fun start(context: Context) {
            try {
                context.startForegroundService(Intent(context, BandService::class.java))
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't start the connection service", e)
            }
        }
    }
}
