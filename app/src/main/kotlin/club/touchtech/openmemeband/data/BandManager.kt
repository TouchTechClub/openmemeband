package club.touchtech.openmemeband.data

import android.annotation.SuppressLint
import android.content.Context
import android.text.format.DateFormat
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.auth.AuthKey
import club.touchtech.openmemeband.service.BandService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * App-wide owner of the band connection. The UI flips [setKeepConnected]; [BandService] keeps the
 * process alive and runs [runUntilStopped], which connects, and reconnects with backoff when the
 * link drops, until the user turns it off or something only the user can fix goes wrong.
 */
class BandManager(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val nudges = Channel<Unit>(Channel.CONFLATED)

    val settings = BandSettingsRepository(context)
    val connection = BandConnection(context) { DateFormat.is24HourFormat(context) }
    val link: StateFlow<LinkState> = connection.state
    val log: StateFlow<List<String>> = LogBook.tail

    /** Pairs new or reset bands without Mi Fitness. */
    val binder: BandBinder by lazy { BandBinder(context, this) }

    fun setKeepConnected(on: Boolean) {
        scope.launch {
            settings.setKeepConnected(on)
            if (on) {
                connection.note("Background connection on")
                BandService.start(context)
            } else {
                connection.note("Background connection off")
            }
        }
    }

    /** Starts the service if the user left the background connection on. Safe to call any time. */
    fun resumeIfEnabled() {
        scope.launch {
            val s = settings.settings.first()
            if (s.keepConnected && s.band != null && s.authKey != null) BandService.start(context)
        }
    }

    /**
     * One line per feature or prerequisite, for the shared log. Features add their own lines through
     * [reporters] so this file doesn't need to know about every one of them.
     */
    suspend fun featureReport(): List<String> {
        val s = runCatching { settings.settings.first() }.getOrNull()
        val power = context.getSystemService(android.os.PowerManager::class.java)
        val base = listOf(
            "Band chosen: ${s?.band != null} (${s?.band?.name ?: "-"})",
            "Key saved: ${s?.authKey != null}",
            "Keep connected: ${s?.keepConnected}",
            "Bluetooth permission: ${PairedDevices.hasPermission(context)}",
            "Bluetooth on: ${runCatching { PairedDevices.isBluetoothOn(context) }.getOrDefault(false)}",
            "Companion association: ${runCatching { s?.band?.address?.let { CompanionLink.isAssociated(context, it) } ?: false }.getOrDefault(false)}",
            "Battery optimisation ignored: ${power?.isIgnoringBatteryOptimizations(context.packageName)}",
        )
        return base + reporters.flatMap { runCatching { it() }.getOrElse { e -> listOf("report failed: $e") } }
    }

    private val reporters = mutableListOf<() -> List<String>>()

    fun addReporter(reporter: () -> List<String>) {
        reporters += reporter
    }

    /** Skip the current backoff wait and try now, e.g. when the band or Bluetooth comes back. */
    fun nudge() {
        nudges.trySend(Unit)
    }

    /** Runs until the background connection is turned off or the band/key are removed. */
    suspend fun runUntilStopped() {
        try {
            // A new target cancels the attempt in progress; "off" (null) cancels it and ends the loop.
            targets().collectLatest { target -> if (target == null) throw Stop else connectLoop(target) }
        } catch (_: Stop) {
            // Turned off, or band/key removed.
        }
        connection.showStopped()
    }

    private object Stop : Exception() {
        private fun readResolve(): Any = Stop
    }

    private fun targets(): Flow<Target?> = settings.settings
        .map { s -> if (s.keepConnected && s.band != null && s.authKey != null) Target(s.band.address, s.authKey) else null }
        .distinctUntilChanged()

    @SuppressLint("MissingPermission") // checked at the top of each attempt
    private suspend fun connectLoop(target: Target) {
        var failures = 0
        connection.showWaiting(lastError = null, retryAtMillis = null)
        while (true) {
            if (!PairedDevices.hasPermission(context)) return stopWith(LinkError.NO_PERMISSION)
            if (!PairedDevices.isBluetoothOn(context)) {
                connection.showWaiting(LinkError.BLUETOOTH_OFF, retryAtMillis = null)
                withTimeoutOrNull(BLUETOOTH_POLL_MS) { nudges.receive() }
                continue
            }

            val outcome = connection.runOnce(target.address, target.key)
            if (outcome.error.isFatal) return stopWith(outcome.error)

            failures = if (outcome.reachedReady) 0 else failures + 1
            val wait = BACKOFF_MS[minOf(failures, BACKOFF_MS.lastIndex)]
            connection.note("Retrying in ${wait / 1000} s")
            connection.showWaiting(outcome.error, System.currentTimeMillis() + wait)
            withTimeoutOrNull(wait) { nudges.receive() }
        }
    }

    private suspend fun stopWith(error: LinkError) {
        connection.note("Stopped: ${error.name.lowercase()}")
        connection.showFailed(error)
        settings.setKeepConnected(false)
    }

    private data class Target(val address: String, val key: AuthKey)

    private companion object {
        /** After a drop from a working link, retry fast; after repeated failures, back off to 5 min. */
        val BACKOFF_MS = longArrayOf(3_000, 10_000, 30_000, 60_000, 120_000, 300_000)
        const val BLUETOOTH_POLL_MS = 30_000L
    }
}
