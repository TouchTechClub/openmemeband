package club.touchtech.openmemeband.ui.setup

import android.annotation.SuppressLint
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.FoundBand
import club.touchtech.openmemeband.data.PairState
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Drives the "pair a new band" sheet: search, pick, bind. */
class PairNewViewModel(application: Application) : AndroidViewModel(application) {
    private val binder = application.bandManager.binder

    val pairState: StateFlow<PairState> = binder.state

    private val _found = MutableStateFlow<List<FoundBand>>(emptyList())
    val found: StateFlow<List<FoundBand>> = _found.asStateFlow()

    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    private var scanJob: Job? = null
    private var pairJob: Job? = null

    fun hasScanPermission(): Boolean = binder.hasScanPermission()

    /** Caller must hold BLUETOOTH_SCAN and BLUETOOTH_CONNECT (checked in the UI). */
    @SuppressLint("MissingPermission")
    fun startScan() {
        if (scanJob?.isActive == true) return
        binder.reset()
        _found.value = emptyList()
        _scanning.value = true
        scanJob = viewModelScope.launch {
            try {
                binder.scan().collect { band ->
                    _found.update { list ->
                        val old = list.firstOrNull { it.address.equals(band.address, ignoreCase = true) }
                        val merged = if (old == null) {
                            band
                        } else {
                            // Keep the best details from both sightings; classic Bluetooth wins, since that's what we connect over.
                            old.copy(
                                name = band.name ?: old.name,
                                rssi = band.rssi ?: old.rssi,
                                bonded = old.bonded || band.bonded,
                                viaClassic = old.viaClassic || band.viaClassic,
                            )
                        }
                        (list.filterNot { it.address.equals(band.address, ignoreCase = true) } + merged)
                            .sortedWith(compareByDescending<FoundBand> { it.viaClassic }.thenByDescending { it.rssi ?: Int.MIN_VALUE })
                    }
                }
            } finally {
                _scanning.value = false
            }
        }
    }

    fun stopScan() {
        scanJob?.cancel()
        scanJob = null
    }

    @SuppressLint("MissingPermission")
    fun pair(band: FoundBand) {
        stopScan()
        if (pairJob?.isActive == true) return
        pairJob = viewModelScope.launch { binder.pair(band.address, band.name) }
    }

    fun submitCode(code: String) = binder.submitCode(code)

    fun cancel() {
        pairJob?.cancel()
        pairJob = null
        stopScan()
        binder.reset()
    }

    override fun onCleared() {
        cancel()
    }
}
