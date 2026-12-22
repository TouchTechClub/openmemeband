package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.data.BandConnection
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.activity.ActivitySync
import club.touchtech.openmemeband.protocol.activity.RealtimeStats
import club.touchtech.openmemeband.protocol.features.Incoming
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Health data: file sync, the local store, Health Connect and Strava export, live stats and phone GPS for workouts. */
class HealthHub(context: Context, private val connection: BandConnection, private val scope: CoroutineScope) {
    val store = HealthStore.get(context)
    val healthConnect = HealthConnectExport(context, store)
    val strava = StravaSync(context, store)
    private var lastExportMillis = 0L
    val syncer = ActivitySyncer(context, connection, scope, store) { stored ->
        // Syncs run every minute while a screen watches; Health Connect (a day of overlap each time) needn't.
        val now = System.currentTimeMillis()
        if (healthConnect.enabled && stored > 0 && now - lastExportMillis >= EXPORT_GAP_MS) {
            lastExportMillis = now
            healthConnect.export()
        }
        // On its own: a slow upload mustn't hold up the next sync.
        if (stored > 0) scope.launch { runCatching { strava.uploadNew() }.onFailure { LogBook.w("Strava auto-upload failed", it) } }
    }
    val gps = PhoneGps(context, connection, scope, store) { syncer.sync(background = true) }
    val importer = MiFitnessImport(context, store, scope)

    private val _live = MutableStateFlow<RealtimeStats?>(null)

    /** Latest 8/47 update while a screen is watching; null otherwise. */
    val live: StateFlow<RealtimeStats?> = _live.asStateFlow()

    @Volatile
    private var liveWatchers = 0
    private var liveSync: Job? = null

    fun start() {
        syncer.start()
        syncer.backfillOnce()
        syncer.hrvBackfillOnce()
        gps.start()
        scope.launch {
            while (true) {
                delay(BACKGROUND_SYNC_MS)
                syncer.sync(background = true, minGapMillis = BACKGROUND_SYNC_MS / 2)
            }
        }
    }

    /** After login: let the connect-time burst (weather, settings, alarms) finish first. */
    suspend fun onReady() {
        delay(SYNC_AFTER_LOGIN_MS)
        syncer.sync(background = true)
        if (liveWatchers > 0) connection.send(ActivitySync.realtime(true), "live stats on")
    }

    fun onDisconnected() {
        syncer.onDisconnected()
        gps.onDisconnected()
        _live.value = null
    }

    fun onBand(event: Incoming) {
        when (event) {
            is Incoming.ActivityFileIds -> syncer.onBand(event)
            is Incoming.Realtime -> if (liveWatchers > 0) {
                _live.value = event.stats
            } else {
                connection.send(ActivitySync.realtime(false), "live stats off (nobody watching)")
            }
            else -> gps.onBand(event)
        }
    }

    /** Screens call this when they show or hide live steps and heart rate. */
    @Synchronized
    fun watchLive(on: Boolean) {
        liveWatchers = (liveWatchers + if (on) 1 else -1).coerceAtLeast(0)
        if (on && liveWatchers == 1) {
            connection.send(ActivitySync.realtime(true), "live stats on")
            // The live stream's calories don't match the band's own figure, so the screens show the synced
            // summary's; a small sync each minute keeps it in step with the band while someone is watching.
            liveSync?.cancel()
            liveSync = scope.launch {
                while (true) {
                    syncer.sync(background = true, minGapMillis = LIVE_SYNC_MS / 2)
                    delay(LIVE_SYNC_MS)
                }
            }
        }
        if (!on && liveWatchers == 0) {
            liveSync?.cancel()
            liveSync = null
            connection.send(ActivitySync.realtime(false), "live stats off")
            _live.value = null
        }
    }

    /** Strava's sign-in redirect; the exchange outlives the activity that received it. */
    fun finishStrava(uri: android.net.Uri) {
        if (strava.isCallback(uri)) scope.launch { strava.finishAuthorization(uri) }
    }

    /** Opening the health screens syncs, at most every 5 minutes. */
    fun syncIfStale() = syncer.sync(background = false, minGapMillis = SCREEN_SYNC_GAP_MS)

    fun report(): List<String> = syncer.report() + gps.report() +
        listOf(
            "Health Connect: ${if (healthConnect.enabled) "on" else "off"}, last ${healthConnect.status.value.lastResult ?: "never"}",
            strava.status.value.let { "Strava: ${if (it.connected) "connected" else "off"}, auto ${it.autoUpload}, ${it.uploaded.size} sent, last ${it.lastResult ?: "never"}" },
        )

    fun log(line: String) = LogBook.i(line)

    private companion object {
        const val SYNC_AFTER_LOGIN_MS = 8_000L
        const val BACKGROUND_SYNC_MS = 60 * 60_000L
        const val SCREEN_SYNC_GAP_MS = 5 * 60_000L
        const val LIVE_SYNC_MS = 60_000L
        const val EXPORT_GAP_MS = 15 * 60_000L
    }
}
