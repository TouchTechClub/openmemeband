package club.touchtech.openmemeband.service

import android.companion.AssociationInfo
import android.companion.CompanionDeviceService
import android.companion.DevicePresenceEvent
import android.os.Build
import androidx.annotation.RequiresApi
import club.touchtech.openmemeband.bandManager

/**
 * Bound by the system when an associated band appears or connects (Android 12+). We use it to
 * restart the connection service and to cut short any reconnect backoff.
 */
@RequiresApi(Build.VERSION_CODES.S)
class BandPresenceService : CompanionDeviceService() {

    private fun onBandNearby() {
        bandManager.resumeIfEnabled()
        bandManager.nudge()
    }

    // Android 16+.
    @RequiresApi(Build.VERSION_CODES.BAKLAVA)
    override fun onDevicePresenceEvent(event: DevicePresenceEvent) {
        when (event.event) {
            DevicePresenceEvent.EVENT_BLE_APPEARED, DevicePresenceEvent.EVENT_BT_CONNECTED -> onBandNearby()
        }
    }

    // Android 13–15.
    @Deprecated("Replaced by onDevicePresenceEvent on Android 16")
    override fun onDeviceAppeared(associationInfo: AssociationInfo) = onBandNearby()

    // Android 12.
    @Deprecated("Replaced by onDeviceAppeared(AssociationInfo) on Android 13")
    override fun onDeviceAppeared(address: String) = onBandNearby()
}
