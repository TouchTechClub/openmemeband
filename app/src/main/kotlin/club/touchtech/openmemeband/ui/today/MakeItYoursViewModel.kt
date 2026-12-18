package club.touchtech.openmemeband.ui.today

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.protocol.features.UserProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn

/**
 * The Today tab's "Make it yours" card: what it needs beyond the permission checks the screen does
 * itself. The card is over for good once dismissed or once everything on it is done; that flag is
 * kept in a private preferences file (covered by the app's own backups).
 */
class MakeItYoursViewModel(application: Application) : AndroidViewModel(application) {
    private val prefs = application.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val over = MutableStateFlow(prefs.getBoolean(K_DONE, false))

    /** The saved band and the profile, once setup is done and the card isn't over; null otherwise and while loading. */
    data class Base(val bandAddress: String, val profile: UserProfile?)

    val base: StateFlow<Base?> = combine(application.bandManager.settings.settings, application.features.store.state, over) { band, features, done ->
        val address = band.band?.address
        if (done || address == null || band.authKey == null) null else Base(address, features.profile)
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Hides the card for good: dismissed, or everything on it done. */
    fun finish() {
        prefs.edit().putBoolean(K_DONE, true).apply()
        over.value = true
    }

    private companion object {
        const val PREFS = "make_it_yours"
        const val K_DONE = "done"
    }
}
