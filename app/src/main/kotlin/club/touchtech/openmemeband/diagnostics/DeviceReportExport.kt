package club.touchtech.openmemeband.diagnostics

import android.content.Context
import android.content.Intent
import android.os.Build
import club.touchtech.openmemeband.OpenMemeBandApp
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.BandAppLink
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.lastSeen
import club.touchtech.openmemeband.protocol.devices.DeviceRegistry
import club.touchtech.openmemeband.protocol.report.DeviceReport
import club.touchtech.openmemeband.protocol.report.DeviceReportInput
import club.touchtech.openmemeband.protocol.report.ItemCount
import club.touchtech.openmemeband.protocol.report.Seen
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

val Context.deviceReportMemory: DeviceReportMemory
    get() = (applicationContext as OpenMemeBandApp).deviceReportMemory

/**
 * Gathers the device report: codes, versions and counts about the saved band, for a GitHub issue.
 * Works offline from the last connection's values. The formatting, and what may go in, is in
 * [DeviceReport]; this only collects. Never passes on the auth key, the serial number, the
 * Bluetooth address or anything read from health data, contacts or notifications.
 */
object DeviceReportExport {

    /** The report text, and whether the band was connected while it was made. */
    data class Report(val text: String, val connected: Boolean)

    suspend fun build(context: Context): Report = withContext(Dispatchers.IO) {
        val manager = context.bandManager
        val hub = context.features
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        val band = runCatching { manager.settings.settings.first().band }.getOrNull()
        val link = manager.link.value
        val live = (link as? LinkState.Connected)?.info.takeIf { band != null }
        val memory = band?.let { context.deviceReportMemory.forBand(it.address) }
        // Before this report existed only the app-wide last-seen values were kept. Use them unless
        // they clearly belong to another band.
        val older = context.lastSeen.value.value.takeIf { memory == null && band != null }?.takeIf { seen ->
            val byModel = DeviceRegistry.byModelCode(seen.model)
            val byName = DeviceRegistry.byName(band?.name)
            byModel == null || byName == null || byModel == byName
        }
        val lastSeenOn = older?.batteryAt?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate() }

        fun <T> pick(now: T?, remembered: T?, old: T?): Seen<T>? = when {
            now != null -> Seen(now, live = true)
            remembered != null -> Seen(remembered, live = false, on = memory?.on)
            old != null -> Seen(old, live = false, on = lastSeenOn)
            else -> null
        }

        val connected = live != null
        val caps = if (connected) manager.connection.capabilities.value?.device else null
        val capsV2 = if (connected) manager.connection.capabilitiesV2.value else null
        val capsV3 = if (connected) manager.connection.capabilitiesV3.value else null
        val apps = if (connected) hub.files.apps.value else null
        val faces = if (connected) hub.files.faces.value else null

        val input = DeviceReportInput(
            appVersion = "${info.versionName} (${info.longVersionCode})",
            phone = "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            link = if (band == null) {
                "no band chosen"
            } else {
                // A band that answers with a transport version the app can't speak never logs in; say which one.
                describe(link) + (manager.connection.unsupportedTransport.value?.let { "; transport version ${it.version ?: "not sent"} not supported" } ?: "")
            },
            bluetoothName = band?.name,
            modelCode = pick(live?.model, memory?.model, older?.model),
            firmware = pick(live?.firmware, memory?.firmware, older?.firmware),
            capabilities = pick(caps, memory?.capabilities, null),
            capabilitiesV2 = pick(capsV2, memory?.capabilitiesV2, null),
            capabilitiesV3 = pick(capsV3, memory?.capabilitiesV3, null),
            featureAnswers = if (band == null) emptyMap() else hub.support.known.value,
            activityFiles = runCatching { HealthStore.get(context).rawFileStats() }.onFailure { LogBook.w("Device report: reading raw files failed", it) }.getOrNull(),
            faces = faces?.let { f -> ItemCount(f.size, f.count { it.canRemove }) },
            bandApps = apps?.let { a -> ItemCount(a.size, a.count { it.canRemove }) },
            ownBandApps = apps?.filter { it.packageName.startsWith(BandAppLink.OUR_PREFIX + ".") }
                ?.map { "${it.packageName.removePrefix(BandAppLink.OUR_PREFIX + ".")} v${it.versionCode ?: "?"}" },
        )
        Report(DeviceReport.format(input), connected)
    }

    /** Opens the share sheet with the report as plain text. */
    fun share(context: Context, text: String) {
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, text)
            .putExtra(Intent.EXTRA_SUBJECT, "OpenMemeBand device report")
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** The new-device issue form on GitHub. */
    const val ISSUE_URL = "https://github.com/TouchTechClub/openmemeband/issues/new?template=device_support.yml"

    private fun describe(state: LinkState): String = when (state) {
        is LinkState.Connected -> "connected"
        LinkState.Idle -> "not connected"
        LinkState.Connecting, is LinkState.LoggingIn -> "connecting"
        is LinkState.Waiting -> "not connected" + (state.lastError?.let { " (last error: ${it.name.lowercase()})" } ?: "")
        is LinkState.Failed -> "stopped (${state.error.name.lowercase()})"
    }
}
