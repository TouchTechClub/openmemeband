package club.touchtech.openmemeband.ui.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.ViewModel

/** The four bottom-bar destinations. */
enum class Tab { TODAY, TRENDS, WORKOUTS, BAND }

/** What a metric detail screen shows. */
enum class Metric { STEPS, HEART_RATE, STRESS, SPO2, CALORIES }

/** The band-side health settings and other Settings sub-pages. */
enum class SettingsPage {
    HEALTH_TRACKING,
    CONNECTION,
    DATA_BACKUPS,
    UPDATES,
    DEVELOPER,
    HEART_RATE,
    SLEEP_TRACKING,
    BLOOD_OXYGEN,
    STRESS,
    PROFILE,
    HEALTH_CONNECT,
    SYNCED_DATA,
    IMPORT_MI_FITNESS,
    INSPECTOR,
}

/** Screens pushed over the tabs (no bottom bar). */
sealed interface Route {
    // Health
    data object Sleep : Route
    data class MetricDetail(val metric: Metric) : Route
    data class Workout(val start: Long) : Route

    /** The band's past alerts, starting on those of [metric] if given. */
    data class HealthAlerts(val metric: Metric? = null) : Route

    // Band
    data object Alarms : Route
    data object Tasks : Route
    data object WorldClocks : Route
    data object FacesApps : Route
    data object Faces : Route
    data class Store(val path: String = "/") : Route
    data object Navigation : Route
    data object QrCodes : Route
    data object DisplayLock : Route
    data object BandLayout : Route
    data object WeatherMusic : Route
    data object Cycle : Route

    // Alerts
    data object Alerts : Route
    data object WhenToBuzz : Route
    data object HeldBack : Route
    data object Apps : Route
    data object SharedRules : Route
    data class AppRules(val packageName: String) : Route
    data class AppChannels(val packageName: String) : Route
    data object Calls : Route
    data object QuickReplies : Route
    data object FavouriteContacts : Route
    data object SosContacts : Route

    // Settings and setup
    data object Settings : Route
    data class SettingsSub(val page: SettingsPage) : Route
    data object Setup : Route
}

/**
 * The app's navigation state: the selected tab and a stack of pushed screens. Kept in an
 * activity-scoped ViewModel, so it survives rotation; after process death the app reopens on Today.
 */
class Navigator : ViewModel() {
    var tab by mutableStateOf(Tab.TODAY)
        private set
    val stack = mutableStateListOf<Route>()

    /** Setup is the root (no tabs) until a band and key are saved. */
    var setupRoot by mutableStateOf(false)
        private set
    private var started = false

    /**
     * Chooses the root, once per Navigator: a rotation keeps the current one, a process the system
     * killed and restored decides afresh.
     */
    fun start(onSetup: Boolean) {
        if (started) return
        started = true
        setupRoot = onSetup
    }

    val top: Route? get() = stack.lastOrNull()

    fun select(tab: Tab) {
        stack.clear()
        this.tab = tab
    }

    fun push(route: Route) {
        if (stack.lastOrNull() != route) stack.add(route)
    }

    /** Returns false when there was nothing to pop (the system should handle Back). */
    fun back(): Boolean {
        if (stack.isEmpty()) return false
        stack.removeAt(stack.lastIndex)
        return true
    }

    /** Leaves Setup for the tabs, e.g. once the key is saved. */
    fun finishSetup() {
        setupRoot = false
        stack.removeAll { it == Route.Setup }
        tab = Tab.TODAY
    }
}

val LocalNav = staticCompositionLocalOf<Navigator> { error("No Navigator") }

/** The app's navigator, for pushing screens from anywhere in the UI. */
val nav: Navigator
    @Composable get() = LocalNav.current
