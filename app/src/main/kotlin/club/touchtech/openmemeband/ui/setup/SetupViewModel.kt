package club.touchtech.openmemeband.ui.setup

import android.annotation.SuppressLint
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.data.BandConnection
import club.touchtech.openmemeband.data.BandSettingsRepository
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.data.PairedDevice
import club.touchtech.openmemeband.data.PairedDevices
import club.touchtech.openmemeband.data.SavedBand
import club.touchtech.openmemeband.protocol.auth.AuthKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface KeyValidation {
    data object Empty : KeyValidation
    data object Valid : KeyValidation
    data object NotHex : KeyValidation
    data class WrongLength(val hexDigits: Int) : KeyValidation
}

data class SetupUiState(
    val band: SavedBand? = null,
    val savedKey: AuthKey? = null,
    val keyInput: String = "",
    val keyValidation: KeyValidation = KeyValidation.Empty,
    /** Non-null while the paired-device picker is open. */
    val picker: List<PairedDevice>? = null,
    val link: LinkState = LinkState.Idle,
    val log: List<String> = emptyList(),
) {
    val isReady: Boolean get() = band != null && savedKey != null
}

class SetupViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = BandSettingsRepository(application)
    private val local = MutableStateFlow(LocalState())
    private val connection = BandConnection(application, viewModelScope)

    val state: StateFlow<SetupUiState> = combine(
        repository.settings,
        local,
        connection.state,
        connection.log,
    ) { saved, ui, link, log ->
        SetupUiState(
            band = saved.band,
            savedKey = saved.authKey,
            keyInput = ui.keyInput,
            keyValidation = validate(ui.keyInput),
            picker = ui.picker,
            link = link,
            log = log,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SetupUiState())

    /** Caller must hold BLUETOOTH_CONNECT on Android 12+ (checked in the UI). */
    @SuppressLint("MissingPermission")
    fun connect() {
        val current = state.value
        val band = current.band ?: return
        val key = current.savedKey ?: return
        connection.connect(band.address, key)
    }

    fun disconnect() = connection.disconnect()

    fun refreshBattery() = connection.refreshBattery()

    override fun onCleared() {
        connection.disconnect()
    }

    fun onKeyInputChanged(input: String) = local.update { it.copy(keyInput = input) }

    fun saveKey() {
        val key = (AuthKey.parse(local.value.keyInput) as? AuthKey.ParseResult.Valid)?.key ?: return
        viewModelScope.launch {
            repository.saveAuthKey(key)
            local.update { it.copy(keyInput = "") }
        }
    }

    fun clearKey() {
        viewModelScope.launch { repository.clearAuthKey() }
    }

    /** Caller must hold BLUETOOTH_CONNECT on Android 12+ (checked in the UI). */
    @SuppressLint("MissingPermission")
    fun openPicker() {
        local.update { it.copy(picker = PairedDevices.list(getApplication())) }
    }

    fun closePicker() = local.update { it.copy(picker = null) }

    fun chooseBand(device: PairedDevice) {
        viewModelScope.launch {
            repository.saveBand(SavedBand(device.address, device.name))
            closePicker()
        }
    }

    private fun validate(input: String): KeyValidation = when (val result = AuthKey.parse(input)) {
        is AuthKey.ParseResult.Valid -> KeyValidation.Valid
        is AuthKey.ParseResult.Invalid -> when (result.reason) {
            AuthKey.InvalidReason.EMPTY -> KeyValidation.Empty
            AuthKey.InvalidReason.NOT_HEX -> KeyValidation.NotHex
            AuthKey.InvalidReason.WRONG_LENGTH -> KeyValidation.WrongLength(result.hexDigits)
        }
    }

    private data class LocalState(val keyInput: String = "", val picker: List<PairedDevice>? = null)
}
