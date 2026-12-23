package club.touchtech.openmemeband.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What the UI shows about the band while it isn't connected: the last values seen, kept across restarts. */
data class LastSeen(
    val model: String? = null,
    val firmware: String? = null,
    /** "…7K2F": only the serial's last four characters are ever stored. */
    val serialTail: String? = null,
    val battery: Int? = null,
    val charging: Boolean? = null,
    val batteryAt: Long? = null,
    /** When the band says it was last charged, in seconds since 1970. */
    val lastChargeAt: Long? = null,
)

/**
 * Remembers the band's model, firmware, serial tail and battery from every connection, app-wide,
 * in a small private preferences file. Started once from the Application.
 */
class LastSeenStore(context: Context, link: StateFlow<LinkState>) {
    private val prefs = context.getSharedPreferences("band_card", Context.MODE_PRIVATE)
    private val _value = MutableStateFlow(read())
    val value: StateFlow<LastSeen> = _value.asStateFlow()

    /**
     * Held while checking [owner], changing the values and editing the preferences, by [remember]
     * and [forget] alike: a late report from the old band can't pass the check and then land
     * after the new one took over.
     */
    private val lock = Any()

    /** The band the values are kept for; a link to any other band is ignored. Null for no band yet. Guarded by [lock]. */
    private var owner: String? = prefs.getString(K_OWNER, null)

    /** Whether another band was chosen at some point, so anything older may not be about this one. */
    val switchedBands: Boolean get() = synchronized(lock) { owner != null }

    init {
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            var previous: LinkState? = null
            link.collect { state ->
                if (state is LinkState.Connected) remember(state)
                // The battery we last read was current until the link dropped.
                if (previous is LinkState.Connected && state !is LinkState.Connected) remember(previous as LinkState.Connected)
                previous = state
            }
        }
    }

    /**
     * Forgets it all, when the band at [address] is chosen instead: none of it is about the new one.
     * The old band's link can still report while it closes; that is ignored from now on.
     */
    fun forget(address: String): Unit = synchronized(lock) {
        owner = address
        _value.value = LastSeen()
        prefs.edit {
            clear()
            putString(K_OWNER, address)
        }
    }

    private fun remember(state: LinkState.Connected): Unit = synchronized(lock) {
        val band = owner
        if (band != null && state.address != null && !state.address.equals(band, ignoreCase = true)) return
        val old = _value.value
        val new = old.copy(
            model = state.info?.model ?: old.model,
            firmware = state.info?.firmware ?: old.firmware,
            serialTail = state.info?.serialNumber?.let(::serialTail) ?: old.serialTail,
            battery = state.battery?.levelPercent ?: old.battery,
            charging = state.battery?.charging ?: old.charging,
            batteryAt = if (state.battery != null) System.currentTimeMillis() else old.batteryAt,
            lastChargeAt = state.battery?.lastChargeAt ?: old.lastChargeAt,
        )
        if (new == old) return
        _value.value = new
        prefs.edit()
            .putString(K_MODEL, new.model)
            .putString(K_FIRMWARE, new.firmware)
            .putString(K_SERIAL, new.serialTail)
            .putInt(K_BATTERY, new.battery ?: -1)
            .putInt(K_CHARGING, when (new.charging) { true -> 1; false -> 0; null -> -1 })
            .putLong(K_BATTERY_AT, new.batteryAt ?: 0L)
            .putLong(K_LAST_CHARGE_AT, new.lastChargeAt ?: 0L)
            .apply()
    }

    private fun read() = LastSeen(
        model = prefs.getString(K_MODEL, null),
        firmware = prefs.getString(K_FIRMWARE, null),
        serialTail = prefs.getString(K_SERIAL, null),
        battery = prefs.getInt(K_BATTERY, -1).takeIf { it >= 0 },
        charging = when (prefs.getInt(K_CHARGING, -1)) { 1 -> true; 0 -> false; else -> null },
        batteryAt = prefs.getLong(K_BATTERY_AT, 0L).takeIf { it > 0 },
        lastChargeAt = prefs.getLong(K_LAST_CHARGE_AT, 0L).takeIf { it > 0 },
    )

    private companion object {
        const val K_MODEL = "model"
        const val K_FIRMWARE = "firmware"
        const val K_SERIAL = "serial_tail"
        const val K_BATTERY = "battery"
        const val K_CHARGING = "charging"
        const val K_BATTERY_AT = "battery_at"
        const val K_LAST_CHARGE_AT = "last_charge_at"
        const val K_OWNER = "address"

        fun serialTail(serial: String?): String? = serial?.trim()?.takeIf { it.length >= 4 }?.let { "…" + it.takeLast(4) }
    }
}
