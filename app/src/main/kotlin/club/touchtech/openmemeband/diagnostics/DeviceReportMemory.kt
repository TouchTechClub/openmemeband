package club.touchtech.openmemeband.diagnostics

import android.content.Context
import androidx.core.content.edit
import club.touchtech.openmemeband.data.BandManager
import club.touchtech.openmemeband.data.LinkState
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** What the device report shows about a band while it isn't connected: values from its last connection. */
data class RememberedBand(
    val model: String?,
    val firmware: String?,
    val capabilities: Long?,
    val capabilitiesV2: Long?,
    val capabilitiesV3: Long?,
    val on: LocalDate?,
)

/**
 * Keeps, per saved band, the model code, firmware and capability words from its last connection,
 * so a device report made offline still has them and belongs to the right band. Codes only.
 * Started once from the Application.
 */
class DeviceReportMemory(context: Context, manager: BandManager) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private data class Snapshot(val address: String, val model: String?, val firmware: String?, val caps: Long?, val capsV2: Long?, val capsV3: Long?)

    init {
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            combine(
                manager.settings.settings.map { it.band?.address },
                manager.link,
                manager.connection.capabilities,
                manager.connection.capabilitiesV2,
                manager.connection.capabilitiesV3,
            ) { address, link, caps, v2, v3 ->
                if (address == null || link !is LinkState.Connected) null else Snapshot(address, link.info?.model, link.info?.firmware, caps?.device, v2, v3)
            }
                .filterNotNull()
                .distinctUntilChanged()
                .collect(::remember)
        }
    }

    /** The last connection's values for the band at [address], or null if it hasn't connected since this was added. */
    fun forBand(address: String): RememberedBand? {
        val p = prefix(address)
        val on = prefs.getString(p + K_DATE, null) ?: return null
        return RememberedBand(
            model = prefs.getString(p + K_MODEL, null),
            firmware = prefs.getString(p + K_FIRMWARE, null),
            capabilities = prefs.getString(p + K_CAPS, null)?.toLongOrNull(),
            capabilitiesV2 = prefs.getString(p + K_CAPS_V2, null)?.toLongOrNull(),
            capabilitiesV3 = prefs.getString(p + K_CAPS_V3, null)?.toLongOrNull(),
            on = runCatching { LocalDate.parse(on) }.getOrNull(),
        )
    }

    private fun remember(s: Snapshot) {
        val p = prefix(s.address)
        prefs.edit {
            putString(p + K_DATE, LocalDate.now().toString())
            // Info and capabilities arrive at different moments of the login; keep what this one hasn't sent yet.
            s.model?.let { putString(p + K_MODEL, it) }
            s.firmware?.let { putString(p + K_FIRMWARE, it) }
            s.caps?.let { putString(p + K_CAPS, it.toString()) }
            s.capsV2?.let { putString(p + K_CAPS_V2, it.toString()) }
            s.capsV3?.let { putString(p + K_CAPS_V3, it.toString()) }
        }
    }

    private fun prefix(address: String) = "${address.uppercase()}|"

    private companion object {
        const val PREFS = "device_report"
        const val K_DATE = "date"
        const val K_MODEL = "model"
        const val K_FIRMWARE = "firmware"
        const val K_CAPS = "caps"
        const val K_CAPS_V2 = "caps_v2"
        const val K_CAPS_V3 = "caps_v3"
    }
}
