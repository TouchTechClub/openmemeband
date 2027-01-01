package club.touchtech.openmemeband.data

import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.BluetoothDeviceFilter
import android.companion.CompanionDeviceManager
import android.companion.ObservingDevicePresenceRequest
import android.content.Context
import android.content.IntentSender
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.RequiresApi

/**
 * Registers the band with Android's companion device manager. Once the user confirms, the system
 * lets us run and start the connection service from the background, and (Android 12+) wakes us
 * when the band appears or connects.
 */
object CompanionLink {
    private const val TAG = "OpenMemeBand"

    fun isAssociated(context: Context, address: String): Boolean {
        val cdm = context.getSystemService(CompanionDeviceManager::class.java) ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            cdm.myAssociations.any { it.deviceMacAddress?.toString().equals(address, ignoreCase = true) }
        } else {
            @Suppress("DEPRECATION")
            cdm.associations.any { it.equals(address, ignoreCase = true) }
        }
    }

    /**
     * Starts the association flow for [address]. [launch] must start the IntentSender for a result
     * (the system's confirmation dialog); [onDone] runs once the association exists.
     * Call from an Activity context.
     */
    fun associate(
        activityContext: Context,
        address: String,
        launch: (IntentSender) -> Unit,
        onDone: () -> Unit,
        onFailed: (CharSequence?) -> Unit,
    ) {
        val cdm = activityContext.getSystemService(CompanionDeviceManager::class.java) ?: return onFailed(null)
        val request = AssociationRequest.Builder()
            .addDeviceFilter(BluetoothDeviceFilter.Builder().setAddress(address).build())
            .setSingleDevice(true)
            .apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setDeviceProfile(AssociationRequest.DEVICE_PROFILE_WATCH)
                }
            }
            .build()
        val callback = object : CompanionDeviceManager.Callback() {
            // Android 13+: the dialog to show.
            override fun onAssociationPending(intentSender: IntentSender) = launch(intentSender)

            // Android 13+: the user confirmed.
            override fun onAssociationCreated(associationInfo: AssociationInfo) {
                observe(activityContext, address)
                onDone()
            }

            // Android 10–12: the dialog to show; the result comes back to the activity.
            @Deprecated("Replaced by onAssociationPending on Android 13")
            override fun onDeviceFound(intentSender: IntentSender) = launch(intentSender)

            override fun onFailure(error: CharSequence?) = onFailed(error)
        }
        cdm.associate(request, callback, Handler(Looper.getMainLooper()))
    }

    /** Asks the system to tell [BandPresenceService] when the band is around. No-op before Android 12. */
    fun observe(context: Context, address: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val cdm = context.getSystemService(CompanionDeviceManager::class.java) ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
                observeById(cdm, address)
            } else {
                @Suppress("DEPRECATION")
                cdm.startObservingDevicePresence(address)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't observe band presence", e)
        }
    }

    /** Re-registers presence observation for every associated band; cheap and idempotent. */
    fun observeAll(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val cdm = context.getSystemService(CompanionDeviceManager::class.java) ?: return
        cdm.myAssociations.mapNotNull { it.deviceMacAddress?.toString() }.forEach { observe(context, it) }
    }

    @RequiresApi(Build.VERSION_CODES.BAKLAVA)
    private fun observeById(cdm: CompanionDeviceManager, address: String) {
        val id = cdm.myAssociations.firstOrNull { it.deviceMacAddress?.toString().equals(address, ignoreCase = true) }?.id
            ?: return
        cdm.startObservingDevicePresence(ObservingDevicePresenceRequest.Builder().setAssociationId(id).build())
    }
}
