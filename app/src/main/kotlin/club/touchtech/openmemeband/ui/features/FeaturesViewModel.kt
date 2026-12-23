package club.touchtech.openmemeband.ui.features

import android.app.Application
import android.content.Intent
import android.content.pm.ApplicationInfo
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.ChannelCatalog
import club.touchtech.openmemeband.features.FeatureState
import club.touchtech.openmemeband.features.WeatherFeed
import club.touchtech.openmemeband.features.WeatherPlace
import club.touchtech.openmemeband.protocol.features.NavCue
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.protocol.features.UserProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    val heldBack = hub.notifications.heldBack.entries
    val wearingMode = hub.wearingMode

    /** The login capability words, for options that depend on a bit (the wear modes on offer). */
    val capabilities = connection.capabilities
    val weather = hub.weather.snapshot
    val weatherError = hub.weather.lastError
    val bandApps = hub.files.apps
    val navigation = hub.navigation.status
    val quickReplies = hub.calls.quickReplies
    val bandSettings = hub.bandSettings.values
    val unsupportedSettings = hub.bandSettings.unsupported
    val noAnswerSettings = hub.bandSettings.noAnswer

    private val _apps = MutableStateFlow<List<AppEntry>?>(null)

    /** Launchable apps, loaded on first use of the picker. */
    val apps: StateFlow<List<AppEntry>?> = _apps.asStateFlow()

    private val _search = MutableStateFlow<PlaceSearch>(PlaceSearch.Idle)
    val search: StateFlow<PlaceSearch> = _search.asStateFlow()

    private val _toast = MutableStateFlow<String?>(null)
    private var lastNavPreviewAt = 0L

    /** One-shot result messages. */
    val toast: StateFlow<String?> = _toast.asStateFlow()

    fun update(change: (FeatureState) -> FeatureState) = hub.update(change)

    /** Starred contacts with a number: what "favourite contacts" would send. */
    suspend fun starredCount(): Int = withContext(Dispatchers.IO) { hub.contacts.starredCount() }

    /** Loads Android notification channels for [packageName] (live when paired, plus observed). */
    suspend fun loadChannels(packageName: String): ChannelCatalog = withContext(Dispatchers.IO) {
        hub.notifications.channels.load(packageName)
    }

    /** Whether the app is worth a chats setting: it posts chat messages, or hasn't posted anything to tell by. */
    fun postsChats(packageName: String): Boolean {
        val social = runCatching {
            getApplication<Application>().packageManager.getApplicationInfo(packageName, 0).category == ApplicationInfo.CATEGORY_SOCIAL
        }.getOrDefault(false)
        return social || hub.notifications.channels.postsChats(packageName) != false
    }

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

    fun searchPlaces(query: String) {
        if (query.isBlank()) return
        _search.value = PlaceSearch.Searching
        viewModelScope.launch {
            _search.value = runCatching { WeatherFeed.search(query) }
                .fold({ PlaceSearch.Results(it) }, { PlaceSearch.Error(it.message ?: it.javaClass.simpleName) })
        }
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

    fun probeDisplay() = hub.probeDisplay()

    fun previewNavVibration(cue: NavCue) {
        val now = System.currentTimeMillis()
        if (now - lastNavPreviewAt < NAV_PREVIEW_DEBOUNCE_MS) return
        lastNavPreviewAt = now
        if (!hub.navigation.previewVibration(cue)) {
            _toast.value = "Couldn’t vibrate the band."
        }
    }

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

    /** A page showing [kinds] opened: settings the band hasn't answered yet may be asked for now. */
    fun pageOpened(vararg kinds: SettingKind) = hub.bandSettings.askOnOpen(kinds.toList())

    fun matchPhoneLanguage() {
        val code = hub.matchPhoneLanguage()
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
        const val NAV_PREVIEW_DEBOUNCE_MS = 1_000L
    }
}
