package club.touchtech.openmemeband.ui.features

import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.FeatureState
import club.touchtech.openmemeband.features.WeatherFeed
import club.touchtech.openmemeband.features.WeatherPlace
import club.touchtech.openmemeband.protocol.features.Alerts
import club.touchtech.openmemeband.protocol.features.BandAlarm
import club.touchtech.openmemeband.protocol.features.BandReminder
import club.touchtech.openmemeband.protocol.features.BandApp
import club.touchtech.openmemeband.protocol.features.WatchFace
import club.touchtech.openmemeband.features.City
import club.touchtech.openmemeband.features.WorldCities
import club.touchtech.openmemeband.protocol.features.BandNotification
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.protocol.features.UserProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDateTime

data class AppEntry(val packageName: String, val label: String)

sealed interface PlaceSearch {
    data object Idle : PlaceSearch
    data object Searching : PlaceSearch
    data class Results(val places: List<WeatherPlace>) : PlaceSearch
    data class Error(val message: String) : PlaceSearch
}

class FeaturesViewModel(application: Application) : AndroidViewModel(application) {
    private val hub = application.features
    private val connection = application.bandManager.connection

    val settings: StateFlow<FeatureState> = hub.state
    val recentApps = hub.notifications.recentApps
    val findingBand = hub.find.findingBand
    val phoneRinging = hub.find.phoneRinging
    val wearingMode = hub.find.wearingMode
    val weather = hub.weather.snapshot
    val weatherError = hub.weather.lastError
    val alarms = hub.alarms.book
    val worldClocks = hub.schedule.clocks
    val reminders = hub.schedule.reminders
    val faces = hub.files.faces
    val bandApps = hub.files.apps
    val fileJob = hub.files.job
    val probeLines = hub.bandApps.lines
    val probeRunning = hub.bandApps.launched
    val navigation = hub.navigation.status
    val quickReplies = hub.calls.quickReplies
    val bandSettings = hub.bandSettings.values
    val unsupportedSettings = hub.bandSettings.unsupported

    private val _apps = MutableStateFlow<List<AppEntry>?>(null)

    /** Launchable apps, loaded on first use of the picker. */
    val apps: StateFlow<List<AppEntry>?> = _apps.asStateFlow()

    private val _search = MutableStateFlow<PlaceSearch>(PlaceSearch.Idle)
    val search: StateFlow<PlaceSearch> = _search.asStateFlow()

    private val _toast = MutableStateFlow<String?>(null)

    /** One-shot result messages for buttons like "Send test". */
    val toast: StateFlow<String?> = _toast.asStateFlow()

    fun update(change: (FeatureState) -> FeatureState) = hub.update(change)

    /** Starred contacts with a number: what "favourite contacts" would send. */
    suspend fun starredCount(): Int = withContext(Dispatchers.IO) { hub.contacts.starredCount() }

    fun loadApps() {
        if (_apps.value != null) return
        viewModelScope.launch {
            _apps.value = withContext(Dispatchers.IO) {
                val pm = getApplication<Application>().packageManager
                val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                @Suppress("DEPRECATION") // the flags overload is API 33+
                pm.queryIntentActivities(launcher, 0)
                    .map { AppEntry(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
                    .filter { it.packageName != getApplication<Application>().packageName }
                    .distinctBy { it.packageName }
                    .sortedBy { it.label.lowercase() }
            }
        }
    }

    fun setAppAllowed(packageName: String, allowed: Boolean) =
        update { it.copy(allowedApps = if (allowed) it.allowedApps + packageName else it.allowedApps - packageName) }

    fun sendTestNotification() {
        val ok = connection.send(
            Alerts.notify(
                BandNotification(
                    id = TEST_ID,
                    packageName = getApplication<Application>().packageName,
                    appName = "OpenMemeBand",
                    title = "Test notification",
                    body = "If you can read this on the band, notifications work.",
                    postedAt = LocalDateTime.now(),
                ),
            ),
            "test notification",
        )
        _toast.value = if (ok) "Sent. Check the band." else "Not connected."
    }

    fun findBand(start: Boolean) {
        if (!hub.find.findBand(start)) _toast.value = "Not connected."
    }

    fun stopRinging() = hub.find.stopRinging(tellBand = true)

    fun searchPlaces(query: String) {
        if (query.isBlank()) return
        _search.value = PlaceSearch.Searching
        viewModelScope.launch {
            _search.value = runCatching { WeatherFeed.search(query) }
                .fold({ PlaceSearch.Results(it) }, { PlaceSearch.Error(it.message ?: it.javaClass.simpleName) })
        }
    }

    fun choosePlace(place: WeatherPlace) {
        _search.value = PlaceSearch.Idle
        LogBook.i("Weather place chosen")
        update { it.copy(weatherPlace = place, weatherOn = true) }
    }

    fun clearSearch() {
        _search.value = PlaceSearch.Idle
    }

    fun sendWeatherNow() {
        viewModelScope.launch {
            hub.weather.pushFresh(force = true)
            _toast.value = when {
                hub.weather.lastError.value != null -> "Couldn't get weather: ${hub.weather.lastError.value}"
                !connection.isReady -> "Weather updated here; not connected to the band."
                else -> "Weather sent."
            }
        }
    }

    fun saveAlarm(alarm: BandAlarm) {
        if (!hub.alarms.save(alarm)) _toast.value = "Not connected."
    }

    fun setAlarmEnabled(alarm: BandAlarm, enabled: Boolean) {
        if (!hub.alarms.setEnabled(alarm, enabled)) _toast.value = "Not connected."
    }

    fun deleteAlarm(alarm: BandAlarm) {
        if (!hub.alarms.delete(alarm)) _toast.value = "Not connected."
    }

    private val _cities = MutableStateFlow<List<City>>(emptyList())

    /** The world clock city table, loaded on first use. */
    val cities: StateFlow<List<City>> = _cities.asStateFlow()

    fun loadCities() {
        if (_cities.value.isNotEmpty()) return
        viewModelScope.launch {
            _cities.value = withContext(Dispatchers.IO) {
                runCatching { WorldCities.all(getApplication()) }.onFailure { LogBook.w("City table failed to load", it) }.getOrDefault(emptyList())
            }
        }
    }

    fun addWorldClock(city: City) {
        if (!hub.schedule.addClock(city.code)) _toast.value = "Not connected."
    }

    fun removeWorldClock(code: String) {
        if (!hub.schedule.removeClock(code)) _toast.value = "Not connected."
    }

    fun saveReminder(reminder: BandReminder) {
        if (!hub.schedule.saveReminder(reminder)) _toast.value = "Not connected."
    }

    fun deleteReminder(reminder: BandReminder) {
        if (!hub.schedule.deleteReminder(reminder)) _toast.value = "Not connected."
    }

    fun installFace(uri: android.net.Uri) = hub.files.installFace(uri)
    fun installApp(uri: android.net.Uri) = hub.files.installApp(uri)
    fun setFace(face: WatchFace) = hub.files.setCurrentFace(face)
    fun deleteFace(face: WatchFace) = hub.files.deleteFace(face)
    fun uninstallApp(app: BandApp) = hub.files.uninstallApp(app)
    fun clearFileResult() = hub.files.clearResult()
    fun openProbe() = hub.bandApps.openProbe()
    fun sendProbeTest() = hub.bandApps.sendTest()
    fun endProbe() = hub.bandApps.endSession()
    fun clearProbe() = hub.bandApps.clear()

    init {
        viewModelScope.launch { hub.schedule.messages.collect { _toast.value = it } }
    }

    /** The switch, and "Answer call" added to or removed from the band's quick replies to match. */
    fun setAnswerFromBand(on: Boolean) {
        update { it.copy(answerFromBand = on) }
        hub.calls.syncAnswerEntry(on, force = true)
    }

    fun setQuickReplies(replies: List<String>) {
        _toast.value = if (hub.calls.setQuickReplies(replies)) "Quick replies saved on the band." else "Not connected."
    }

    /** [raw] is the band's setting with the user's change patched in. */
    fun writeSetting(kind: SettingKind, raw: ByteArray) {
        if (!hub.bandSettings.write(kind, raw)) _toast.value = "Not connected."
    }

    fun retrySetting(kind: SettingKind) = hub.bandSettings.retry(kind)

    fun matchPhoneLanguage() {
        val code = hub.bandSettings.matchPhoneLanguage()
        if (code != null) update { it.copy(bandLanguage = code) }
        _toast.value = if (code != null) "Language sent to the band." else "Not connected."
    }

    fun saveProfile(profile: UserProfile) {
        update { it.copy(profile = profile) }
        _toast.value = if (connection.isReady) "Profile and goals sent to the band." else "Saved; sent when the band connects."
    }

    fun toastShown() {
        _toast.value = null
    }

    private companion object {
        const val TEST_ID = 1
    }
}
