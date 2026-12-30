package club.touchtech.openmemeband.ui.health

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.WorkoutRecovery
import club.touchtech.openmemeband.protocol.activity.HealthAlert
import club.touchtech.openmemeband.protocol.activity.HealthAlerts
import club.touchtech.openmemeband.protocol.activity.HrRecovery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** The band's past health alerts and the heart-rate recovery of past workouts; null while loading. */
class HealthAlertsViewModel(application: Application) : AndroidViewModel(application) {
    private val hub = application.features
    private val store = hub.health.store

    val bandSettings = hub.bandSettings.values

    /** Newest first. */
    val alerts: StateFlow<List<HealthAlert>?> = store.changes
        .map { HealthAlerts.merge(store.alerts(), HealthAlerts.fromFlaggedMinutes(store.flaggedHeartRates())) }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Newest first; workouts without a reading at one of the set moments are left out. */
    val recoveries: StateFlow<List<Pair<HealthStore.Workout, HrRecovery>>?> = store.changes
        .map { WorkoutRecovery.recent(store) }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}
