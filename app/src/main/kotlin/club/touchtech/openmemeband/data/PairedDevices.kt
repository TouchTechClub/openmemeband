package club.touchtech.openmemeband.data

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.annotation.RequiresPermission
import club.touchtech.openmemeband.protocol.devices.DeviceProfile
import club.touchtech.openmemeband.protocol.devices.DeviceRegistry

data class PairedDevice(val address: String, val name: String?) {
    /**
     * The device its Bluetooth name belongs to (the Band 10 advertises as "Xiaomi Smart Band 10 XXXX"),
     * [DeviceRegistry.UNRECOGNISED] for another Xiaomi-looking name, null for anything else.
     */
    val profile: DeviceProfile? get() = DeviceRegistry.identify(null, name)

    /** Tested or reported to work: offered first when picking a band. */
    val isRecognised: Boolean get() = profile?.isRecognised == true
}

/** Reads the phone's bonded Bluetooth devices, which is how we find a band paired by another app. */
object PairedDevices {

    fun hasPermission(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    fun isBluetoothOn(context: Context): Boolean =
        context.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true

    /** Tested bands first, then ones reported to work, then other Xiaomi devices, then everything else, each by name. Empty if Bluetooth is off. */
    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    fun list(context: Context): List<PairedDevice> {
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return emptyList()
        if (!adapter.isEnabled) return emptyList()
        return adapter.bondedDevices.orEmpty()
            .map { PairedDevice(it.address, it.name) }
            .sortedWith(compareBy<PairedDevice> { DeviceRegistry.pickOrder(it.profile) }.thenBy { it.name ?: "" })
    }
}
