package club.touchtech.openmemeband.ui.bandsettings

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.PhoneLocation
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Where "Use my location" is. */
enum class Locate { IDLE, LOCATING, DONE, NO_FIX, NO_PERMISSION }

/**
 * The weather place from the phone's rough location: once ([follow] false) or following the phone.
 * The place is saved with coordinates rounded to about a kilometre; logs say what happened, never where.
 */
class WeatherPlaceViewModel(application: Application) : AndroidViewModel(application) {
    private val hub = application.features

    private val _state = MutableStateFlow(Locate.IDLE)
    val state: StateFlow<Locate> = _state.asStateFlow()

    private var job: Job? = null

    fun locate(follow: Boolean) {
        if (job?.isActive == true) return
        val app = getApplication<Application>()
        if (!PhoneLocation.allowed(app)) {
            _state.value = Locate.NO_PERMISSION
            return
        }
        _state.value = Locate.LOCATING
        job = viewModelScope.launch {
            val fix = PhoneLocation.roughFix(app, maxAgeMs = FRESH_MS, wait = true)
            if (fix == null) {
                LogBook.i("Weather location: no fix")
                _state.value = Locate.NO_FIX
                return@launch
            }
            val place = PhoneLocation.placeFor(app, fix)
            LogBook.i("Weather place from the phone's location, follow $follow")
            hub.update { it.copy(weatherPlace = place, weatherFollow = follow, weatherOn = true) }
            _state.value = Locate.DONE
        }
    }

    /** In follow mode, checks whether the phone has moved (cheap: last-known fix only, fetches only when stale). */
    fun refreshFollowed() {
        if (!hub.state.value.weatherFollow) return
        viewModelScope.launch { hub.weather.pushFresh() }
    }

    fun reset() {
        if (_state.value != Locate.LOCATING) _state.value = Locate.IDLE
    }

    private companion object {
        const val FRESH_MS = 10 * 60_000L
    }
}
