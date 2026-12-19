package club.touchtech.openmemeband.ui.settings

import android.app.Application
import android.app.NotificationManager
import android.companion.CompanionDeviceManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.BandSettings
import club.touchtech.openmemeband.protocol.auth.AuthKey
import club.touchtech.openmemeband.service.BandService
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * What Settings and Setup need beyond [club.touchtech.openmemeband.ui.setup.SetupViewModel]:
 * the saved band (null while it loads, so Setup doesn't flash the wrong step), saving the key
 * and then connecting in one go, and the app version for the footer.
 */
class SettingsViewModel(application: Application) : AndroidViewModel(application) {
    private val manager = application.bandManager

    /** The saved band and key; null until the first read finishes. */
    val saved: StateFlow<BandSettings?> = manager.settings.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val appVersion: String = runCatching {
        val pm = application.packageManager
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(application.packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION") // the flags overload is API 33+
            pm.getPackageInfo(application.packageName, 0)
        }
        info.versionName
    }.getOrNull().orEmpty()

    /**
     * Saves the key typed in Setup for the band at [forAddress], then (when [connect]) turns the
     * background connection on. The key is never logged; [onSaved] runs on the main thread once it
     * is stored. When another band was chosen in the meantime nothing is saved or connected.
     */
    fun saveKey(input: String, forAddress: String?, connect: Boolean, onSaved: () -> Unit) {
        val key = (AuthKey.parse(input) as? AuthKey.ParseResult.Valid)?.key ?: return
        viewModelScope.launch {
            if (!manager.settings.saveAuthKey(key, forAddress)) return@launch
            if (connect) manager.setKeepConnected(true)
            onSaved()
        }
    }

    /** Turns the background connection on. Caller must hold BLUETOOTH_CONNECT. */
    fun connect() = manager.setKeepConnected(true)
}

/** Removes the companion association for [address], so Android stops waking the app for it. */
internal fun disassociateCompanion(context: Context, address: String): Boolean {
    val cdm = context.getSystemService(CompanionDeviceManager::class.java) ?: return false
    return runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            cdm.myAssociations
                .filter { it.deviceMacAddress?.toString().equals(address, ignoreCase = true) }
                .forEach { cdm.disassociate(it.id) }
        } else {
            @Suppress("DEPRECATION") // the id-based call is API 33+
            cdm.disassociate(address)
        }
    }.isSuccess
}

/** Whether the user has switched off the background connection's notification (or all of the app's). */
internal fun connectionNotificationHidden(context: Context): Boolean {
    val nm = context.getSystemService(NotificationManager::class.java) ?: return false
    if (!nm.areNotificationsEnabled()) return true
    val channel = nm.getNotificationChannel(BandService.CHANNEL_ID) ?: return false
    return channel.importance == NotificationManager.IMPORTANCE_NONE
}
