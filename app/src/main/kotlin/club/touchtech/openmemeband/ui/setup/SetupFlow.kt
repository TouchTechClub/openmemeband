package club.touchtech.openmemeband.ui.setup

import android.net.Uri
import club.touchtech.openmemeband.data.BandSettings
import club.touchtech.openmemeband.data.PairedDevice
import club.touchtech.openmemeband.protocol.devices.DeviceProfile
import club.touchtech.openmemeband.protocol.keyimport.FoundKey
import club.touchtech.openmemeband.ui.settings.SettingsViewModel
import kotlinx.coroutines.flow.StateFlow

/** The band said it speaks a connection protocol the app can't: [version], when it said which. */
data class ProtocolRefusal(val version: Int?)

/** What the setup screens read and do: saves the band and key and starts the connection, through the view models. */
class SetupFlow(private val setup: SetupViewModel, private val settingsVm: SettingsViewModel) {
    /** The chosen band and key; null until they've loaded. */
    val saved: StateFlow<BandSettings?> get() = settingsVm.saved
    val state: StateFlow<SetupUiState> get() = setup.state

    /** The chosen band's device profile. */
    val profile: StateFlow<DeviceProfile?> get() = setup.profile

    /** Set when the band refused the connection protocol in this run of the app; null otherwise. */
    val refusal: StateFlow<ProtocolRefusal?> get() = setup.refusal

    /** Caller must hold BLUETOOTH_CONNECT (checked in the UI). */
    fun openPicker() = setup.openPicker()
    fun chooseBand(device: PairedDevice) = setup.chooseBand(device)
    fun onKeyInputChanged(input: String) = setup.onKeyInputChanged(input)

    /** Looks for keys in a log file. One key found (or picked from several) ends as [ImportStatus.Filled]. */
    fun importLogs(uri: Uri) = setup.importLogs(uri)
    fun chooseImported(found: FoundKey) = setup.chooseImported(found)
    fun dismissImport() = setup.dismissImport()

    /**
     * Saves a valid [input] as the key of the band at [forAddress], connects if [connect], then
     * calls [onSaved]. Does nothing when that band is no longer the chosen one.
     */
    fun saveKey(input: String, forAddress: String?, connect: Boolean, onSaved: () -> Unit) =
        settingsVm.saveKey(input, forAddress, connect, onSaved)

    /** Caller must hold BLUETOOTH_CONNECT (checked in the UI). */
    fun connect() = settingsVm.connect()
    fun retryNow() = setup.retryNow()
}
