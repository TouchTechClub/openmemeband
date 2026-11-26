package club.touchtech.openmemeband.ui.band

import android.app.Application
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.AlarmBook
import club.touchtech.openmemeband.features.City
import club.touchtech.openmemeband.features.ReminderBook
import club.touchtech.openmemeband.features.WorldCities
import club.touchtech.openmemeband.protocol.features.Alerts
import club.touchtech.openmemeband.protocol.features.BandAlarm
import club.touchtech.openmemeband.protocol.features.BandApp
import club.touchtech.openmemeband.protocol.features.BandNotification
import club.touchtech.openmemeband.protocol.features.BandReminder
import club.touchtech.openmemeband.protocol.features.WatchFace
import club.touchtech.openmemeband.protocol.features.WorldClocks
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDateTime

/** A one-off message for the snackbar, with an optional action. */
class BandMessage(
    @StringRes val text: Int,
    val args: List<Any> = emptyList(),
    @StringRes val action: Int? = null,
    val onAction: (() -> Unit)? = null,
)

/** Shared plumbing for the band screens: the hub, one-off messages, and "send, then wait for the band". */
abstract class BandScreenViewModel(application: Application) : AndroidViewModel(application) {
    protected val hub = application.features
    protected val manager = application.bandManager
    val link: StateFlow<LinkState> = manager.link

    private val _messages = Channel<BandMessage>(Channel.BUFFERED)
    val messages: Flow<BandMessage> = _messages.receiveAsFlow()

    protected fun say(message: BandMessage) {
        _messages.trySend(message)
    }

    protected fun say(@StringRes text: Int) = say(BandMessage(text))

    /**
     * Runs [send]; if it went out, waits for [watch] to change (the band re-sends its list after
     * a change) and reports [ok], or [failed] with a Retry when the band stays quiet.
     */
    protected fun <T : Any> sendAndConfirm(watch: StateFlow<T?>, @StringRes ok: Int?, @StringRes failed: Int, send: () -> Boolean) {
        val before = watch.value
        viewModelScope.launch {
            val changed = async(start = CoroutineStart.UNDISPATCHED) {
                withTimeoutOrNull(CONFIRM_MS) { watch.first { it != null && it != before } }
            }
            if (!send()) {
                changed.cancel()
                say(R.string.band_not_connected)
                return@launch
            }
            if (changed.await() != null) {
                ok?.let(::say)
            } else {
                say(BandMessage(failed, action = R.string.band_retry) { sendAndConfirm(watch, ok, failed, send) })
            }
        }
    }

    fun refreshLists() {
        hub.alarms.refresh()
        hub.schedule.refresh()
        hub.files.refresh()
    }

    protected companion object {
        const val CONFIRM_MS = 8_000L
    }
}

/** What the device card shows while the band isn't connected: the last values we saw. */
data class LastSeen(
    val model: String? = null,
    val firmware: String? = null,
    val serialTail: String? = null,
    val battery: Int? = null,
    val charging: Boolean? = null,
    val batteryAt: Long? = null,
)

/** How the current run of connection attempts is going, for the errors sheet. */
data class Attempts(val lastTriedAt: Long? = null, val count: Int = 0)

/** The Band tab: device card, quick actions and the live subtitles of "On your band". */
class BandTabViewModel(application: Application) : BandScreenViewModel(application) {
    private val prefs = application.getSharedPreferences("band_card", Context.MODE_PRIVATE)

    val settings = hub.state
    val findingBand = hub.find.findingBand
    val phoneRinging = hub.find.phoneRinging
    val wearingMode = hub.find.wearingMode
    val weather = hub.weather.snapshot
    val bandSettings = hub.bandSettings.values
    val unsupportedSettings = hub.bandSettings.unsupported

    private val _lastSeen = MutableStateFlow(readLastSeen())
    val lastSeen: StateFlow<LastSeen> = _lastSeen.asStateFlow()

    private val _attempts = MutableStateFlow(Attempts())
    val attempts: StateFlow<Attempts> = _attempts.asStateFlow()

    /** The lists as last read on any connection, so the tiles keep their values while disconnected. */
    val alarms: StateFlow<AlarmBook?> = remembered(hub.alarms.book)
    val reminders: StateFlow<ReminderBook?> = remembered(hub.schedule.reminders)
    val clocks: StateFlow<List<String>?> = remembered(hub.schedule.clocks)
    val faces: StateFlow<List<WatchFace>?> = remembered(hub.files.faces)
    val apps: StateFlow<List<BandApp>?> = remembered(hub.files.apps)

    /** Live (this connection only) app list, for "is the Navigate app installed". */
    val liveApps = hub.files.apps

    private val _cities = MutableStateFlow<Map<String, City>>(emptyMap())
    val cities: StateFlow<Map<String, City>> = _cities.asStateFlow()

    init {
        viewModelScope.launch {
            var previous: LinkState? = null
            manager.link.collect { state ->
                when (state) {
                    LinkState.Connecting -> _attempts.value = Attempts(System.currentTimeMillis(), _attempts.value.count + 1)
                    is LinkState.Connected -> {
                        _attempts.value = Attempts()
                        remember(state)
                    }
                    else -> Unit
                }
                // The battery we last read was current until the link dropped.
                if (previous is LinkState.Connected && state !is LinkState.Connected) (previous as LinkState.Connected).let(::remember)
                previous = state
            }
        }
        viewModelScope.launch {
            _cities.value = withContext(Dispatchers.IO) { runCatching { WorldCities.byCode(application) }.getOrDefault(emptyMap()) }
        }
    }

    private fun <T : Any> remembered(live: StateFlow<T?>): StateFlow<T?> {
        val last = MutableStateFlow(live.value)
        viewModelScope.launch { live.collect { if (it != null) last.value = it } }
        return last.asStateFlow()
    }

    private fun remember(state: LinkState.Connected) {
        val old = _lastSeen.value
        val new = old.copy(
            model = state.info?.model ?: old.model,
            firmware = state.info?.firmware ?: old.firmware,
            serialTail = state.info?.serialNumber?.let(::serialTail) ?: old.serialTail,
            battery = state.battery?.levelPercent ?: old.battery,
            charging = state.battery?.charging ?: old.charging,
            batteryAt = if (state.battery != null) System.currentTimeMillis() else old.batteryAt,
        )
        if (new == old) return
        _lastSeen.value = new
        prefs.edit()
            .putString(K_MODEL, new.model)
            .putString(K_FIRMWARE, new.firmware)
            .putString(K_SERIAL, new.serialTail)
            .putInt(K_BATTERY, new.battery ?: -1)
            .putInt(K_CHARGING, when (new.charging) { true -> 1; false -> 0; null -> -1 })
            .putLong(K_BATTERY_AT, new.batteryAt ?: 0L)
            .apply()
    }

    private fun readLastSeen() = LastSeen(
        model = prefs.getString(K_MODEL, null),
        firmware = prefs.getString(K_FIRMWARE, null),
        serialTail = prefs.getString(K_SERIAL, null),
        battery = prefs.getInt(K_BATTERY, -1).takeIf { it >= 0 },
        charging = when (prefs.getInt(K_CHARGING, -1)) { 1 -> true; 0 -> false; else -> null },
        batteryAt = prefs.getLong(K_BATTERY_AT, 0L).takeIf { it > 0 },
    )

    fun findBand(start: Boolean) {
        if (!hub.find.findBand(start)) say(R.string.band_not_connected)
    }

    fun stopRinging() = hub.find.stopRinging(tellBand = true)

    fun sendTestAlert() {
        val app = getApplication<Application>()
        val ok = manager.connection.send(
            Alerts.notify(
                BandNotification(
                    id = TEST_ID,
                    packageName = app.packageName,
                    appName = app.getString(R.string.app_name),
                    title = app.getString(R.string.band_test_title),
                    body = app.getString(R.string.band_test_body),
                    postedAt = LocalDateTime.now(),
                ),
            ),
            "test notification",
        )
        say(if (ok) R.string.band_test_sent else R.string.band_not_connected)
    }

    private companion object {
        const val TEST_ID = 1
        const val K_MODEL = "model"
        const val K_FIRMWARE = "firmware"
        const val K_SERIAL = "serial_tail"
        const val K_BATTERY = "battery"
        const val K_CHARGING = "charging"
        const val K_BATTERY_AT = "battery_at"
    }
}

class AlarmsViewModel(application: Application) : BandScreenViewModel(application) {
    val book = hub.alarms.book

    fun refresh() = hub.alarms.refresh()

    fun save(alarm: BandAlarm) =
        sendAndConfirm(book, R.string.band_alarm_saved, R.string.band_save_no_answer) { hub.alarms.save(alarm) }

    fun setEnabled(alarm: BandAlarm, enabled: Boolean) {
        if (!hub.alarms.setEnabled(alarm, enabled)) say(R.string.band_not_connected)
    }

    fun delete(alarm: BandAlarm) =
        sendAndConfirm(book, R.string.band_alarm_deleted, R.string.band_delete_no_answer) { hub.alarms.delete(alarm) }

    fun full(max: Int) = say(BandMessage(R.string.band_full, listOf(max)))
}

class RemindersViewModel(application: Application) : BandScreenViewModel(application) {
    val book = hub.schedule.reminders

    fun refresh() = hub.schedule.refresh()

    fun save(reminder: BandReminder) =
        sendAndConfirm(book, R.string.band_reminder_saved, R.string.band_save_no_answer) { hub.schedule.saveReminder(reminder) }

    fun delete(reminder: BandReminder) =
        sendAndConfirm(book, R.string.band_reminder_deleted, R.string.band_delete_no_answer) { hub.schedule.deleteReminder(reminder) }

    fun full(max: Int) = say(BandMessage(R.string.band_full, listOf(max)))
}

class WorldClocksViewModel(application: Application) : BandScreenViewModel(application) {
    val codes = hub.schedule.clocks
    val max = WorldClocks.MAX

    private val _cities = MutableStateFlow<List<City>>(emptyList())
    val cities: StateFlow<List<City>> = _cities.asStateFlow()

    init {
        viewModelScope.launch {
            _cities.value = withContext(Dispatchers.IO) { runCatching { WorldCities.all(application) }.getOrDefault(emptyList()) }
        }
    }

    fun refresh() = hub.schedule.refresh()

    fun full() = say(BandMessage(R.string.band_full, listOf(max)))

    fun add(city: City) {
        if ((codes.value?.size ?: 0) >= max) return full()
        sendAndConfirm(codes, R.string.band_city_added, R.string.band_save_no_answer) { hub.schedule.addClock(city.code) }
    }

    fun remove(code: String) =
        sendAndConfirm(codes, null, R.string.band_delete_no_answer) { hub.schedule.removeClock(code) }
}

class FacesAppsViewModel(application: Application) : BandScreenViewModel(application) {
    val faces = hub.files.faces
    val apps = hub.files.apps
    val job = hub.files.job
    val settings = hub.state

    /** The name of the file being installed, for the progress card; kept only in memory. */
    private val _fileName = MutableStateFlow<String?>(null)
    val fileName: StateFlow<String?> = _fileName.asStateFlow()

    /** Both lists, or null until each has been read on this connection. */
    val loaded: StateFlow<Boolean> = combine(faces, apps) { f, a -> f != null && a != null }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    fun refresh() = hub.files.refresh()

    fun installFace(uri: Uri) {
        _fileName.value = displayName(uri)
        hub.files.installFace(uri)
    }

    fun installApp(uri: Uri) {
        _fileName.value = displayName(uri)
        hub.files.installApp(uri)
    }

    fun setFace(face: WatchFace) = hub.files.setCurrentFace(face)
    fun deleteFace(face: WatchFace) = hub.files.deleteFace(face)
    fun uninstallApp(app: BandApp) = hub.files.uninstallApp(app)

    fun clearResult() {
        hub.files.clearResult()
        _fileName.value = null
    }

    private fun displayName(uri: Uri): String? = runCatching {
        getApplication<Application>().contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()
}
