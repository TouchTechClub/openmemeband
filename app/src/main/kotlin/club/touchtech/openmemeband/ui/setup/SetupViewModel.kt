package club.touchtech.openmemeband.ui.setup

import android.annotation.SuppressLint
import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.batteryHistory
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.data.LogImport
import club.touchtech.openmemeband.data.PairedDevice
import club.touchtech.openmemeband.data.PairedDevices
import club.touchtech.openmemeband.data.RawCommand
import club.touchtech.openmemeband.data.SavedBand
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.lastSeen
import club.touchtech.openmemeband.protocol.auth.AuthKey
import club.touchtech.openmemeband.protocol.devices.DeviceProfile
import club.touchtech.openmemeband.protocol.keyimport.FoundKey
import club.touchtech.openmemeband.protocol.keyimport.KeyPick
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface ImportStatus {
    data object None : ImportStatus
    data object Working : ImportStatus
    data object NothingFound : ImportStatus
    data class Error(val message: String) : ImportStatus

    /** One key put into the field, ready to save for the band at [forAddress] (the band chosen when the file was read). */
    data class Filled(val from: FoundKey, val forAddress: String?) : ImportStatus

    /** Several keys found for the band at [forAddress]; the user picks one. */
    data class Choose(val options: List<FoundKey>, val forAddress: String?) : ImportStatus
}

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
    val keepConnected: Boolean = false,
    val inbox: List<RawCommand> = emptyList(),
    val import: ImportStatus = ImportStatus.None,
) {
    val isReady: Boolean get() = band != null && savedKey != null
}

class SetupViewModel(application: Application) : AndroidViewModel(application) {
    private val manager = application.bandManager
    private val repository = manager.settings
    private val local = MutableStateFlow(LocalState())

    val state: StateFlow<SetupUiState> = combine(
        repository.settings,
        local,
        manager.link,
        manager.connection.inbox,
    ) { saved, ui, link, inbox ->
        SetupUiState(
            band = saved.band,
            savedKey = saved.authKey,
            keyInput = ui.keyInput,
            keyValidation = validate(ui.keyInput),
            picker = ui.picker,
            link = link,
            keepConnected = saved.keepConnected,
            inbox = inbox,
            import = ui.import,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SetupUiState())

    /**
     * The saved band's device profile: from the model code it reported once connected, else from
     * its Bluetooth name, so the tier can change after the first connection.
     */
    val profile: StateFlow<DeviceProfile?> = application.features.support.profile

    /** The band's refusal of the connection protocol, when this run of the app saw one. */
    val refusal: StateFlow<ProtocolRefusal?> = manager.connection.unsupportedTransport
        .map { seen -> seen?.let { ProtocolRefusal(it.version) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Turns the background connection on. Caller must hold BLUETOOTH_CONNECT (checked in the UI). */
    fun connect() = manager.setKeepConnected(true)

    fun disconnect() = manager.setKeepConnected(false)

    fun retryNow() = manager.nudge()

    fun refreshBattery() = manager.connection.refreshBattery()

    /** Returns false if the band isn't connected. */
    fun sendRequest(type: Int, subtype: Int): Boolean = manager.connection.request(type, subtype)

    fun clearInbox() = manager.connection.clearInbox()

    private var importing: Job? = null

    /**
     * Looks for keys in a Mi Fitness log file. A key fills the field on its own only when it is
     * plainly the chosen band's ([KeyPick]); otherwise every key found is offered to choose from.
     */
    fun importLogs(uri: Uri) {
        importing?.cancel()
        local.update { it.copy(import = ImportStatus.Working) }
        importing = viewModelScope.launch {
            val band = repository.settings.first().band
            var match: FoundKey? = null
            val status = try {
                val found = LogImport.findKeys(getApplication(), uri)
                match = KeyPick.forBand(found, band?.address, band?.name)
                when {
                    found.isEmpty() -> ImportStatus.NothingFound
                    match != null -> ImportStatus.Filled(match, band?.address)
                    else -> ImportStatus.Choose(found, band?.address)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LogBook.w("Reading the Mi Fitness logs failed", e)
                ImportStatus.Error(e.javaClass.simpleName)
            }
            // Another band was chosen while the file was read: these keys were looked at for the old one.
            if (!sameBand(repository.settings.first().band, band)) return@launch
            local.update { it.copy(keyInput = match?.key?.toHex() ?: it.keyInput, import = status) }
        }
    }

    /** Puts the key picked from the choice into the field, for the band the choice was made for. */
    fun chooseImported(found: FoundKey) = local.update {
        val choice = it.import as? ImportStatus.Choose ?: return@update it
        it.copy(keyInput = found.key.toHex(), import = ImportStatus.Filled(found, choice.forAddress))
    }

    fun dismissImport() = local.update { it.copy(import = ImportStatus.None) }

    fun onKeyInputChanged(input: String) = local.update { it.copy(keyInput = input) }

    /** Caller must hold BLUETOOTH_CONNECT on Android 12+ (checked in the UI). */
    @SuppressLint("MissingPermission")
    fun openPicker() {
        local.update { it.copy(picker = PairedDevices.list(getApplication())) }
    }

    fun closePicker() = local.update { it.copy(picker = null) }

    fun chooseBand(device: PairedDevice) {
        viewModelScope.launch {
            // What was last seen (model, firmware, battery) belongs to the band being replaced.
            val old = repository.settings.first().band
            if (old != null && !device.address.equals(old.address, ignoreCase = true)) {
                val app = getApplication<Application>()
                app.lastSeen.forget(device.address)
                app.batteryHistory.forget(device.address)
            }
            if (repository.saveBand(SavedBand(device.address, device.name))) {
                // The key typed, or found in a log, was for the band being replaced.
                importing?.cancel()
                local.update { it.copy(keyInput = "", import = ImportStatus.None) }
                manager.connection.forgetBand()
            }
            closePicker()
        }
    }

    private fun sameBand(a: SavedBand?, b: SavedBand?) = a?.address.equals(b?.address, ignoreCase = true)

    private fun validate(input: String): KeyValidation = when (val result = AuthKey.parse(input)) {
        is AuthKey.ParseResult.Valid -> KeyValidation.Valid
        is AuthKey.ParseResult.Invalid -> when (result.reason) {
            AuthKey.InvalidReason.EMPTY -> KeyValidation.Empty
            AuthKey.InvalidReason.NOT_HEX -> KeyValidation.NotHex
            AuthKey.InvalidReason.WRONG_LENGTH -> KeyValidation.WrongLength(result.hexDigits)
        }
    }

    private data class LocalState(
        val keyInput: String = "",
        val picker: List<PairedDevice>? = null,
        val import: ImportStatus = ImportStatus.None,
    )
}
