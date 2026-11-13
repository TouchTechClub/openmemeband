package club.touchtech.openmemeband.data

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.annotation.RequiresPermission

data class PairedDevice(val address: String, val name: String?) {
    /** The band advertises as "Xiaomi Smart Band 10 XXXX". */
    val isMiBand10: Boolean get() = name?.startsWith(MI_BAND_10_PREFIX) == true

    private companion object {
        const val MI_BAND_10_PREFIX = "Xiaomi Smart Band 10"
    }
}

/** Reads the phone's bonded Bluetooth devices, which is how we find a band paired by another app. */
object PairedDevices {

    fun hasPermission(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    fun isBluetoothOn(context: Context): Boolean =
        context.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true

    /** Mi Band 10s first, then everything else by name. Empty if Bluetooth is off. */
    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    fun list(context: Context): List<PairedDevice> {
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return emptyList()
        if (!adapter.isEnabled) return emptyList()
        return adapter.bondedDevices.orEmpty()
            .map { PairedDevice(it.address, it.name) }
            .sortedWith(compareByDescending<PairedDevice> { it.isMiBand10 }.thenBy { it.name ?: "" })
    }
}
