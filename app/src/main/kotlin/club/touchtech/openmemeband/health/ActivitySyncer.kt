package club.touchtech.openmemeband.health

import android.content.Context
import androidx.core.content.edit
import club.touchtech.openmemeband.data.BandConnection
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.activity.ActivityCoverage
import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.activity.ActivityFileId
import club.touchtech.openmemeband.protocol.activity.ActivityKind
import club.touchtech.openmemeband.protocol.activity.ActivitySync
import club.touchtech.openmemeband.protocol.activity.DailySummaryParser
import club.touchtech.openmemeband.protocol.activity.SleepParsers
import club.touchtech.openmemeband.protocol.activity.WorkoutParsers
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.session.BandEvent
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Pulls activity files off the band one at a time (docs/protocol/spec-activity-sync.md §4): list
 * today's and earlier files, request each, store the raw file, then acknowledge it so the band can
 * drop it, and parse it into the health tables.
 */
class ActivitySyncer(
    context: Context,
    private val connection: BandConnection,
    private val scope: CoroutineScope,
    private val store: HealthStore,
    private val afterSync: suspend (filesStored: Int) -> Unit,
) {
    data class Status(
        val running: Boolean = false,
        val step: String? = null,
        val done: Int = 0,
        val total: Int = 0,
        val lastSyncMillis: Long? = null,
        val lastResult: String? = null,
    )

    private val prefs = context.getSharedPreferences("activity_sync", Context.MODE_PRIVATE)
    private val _status = MutableStateFlow(Status(lastSyncMillis = prefs.getLong("last", 0L).takeIf { it > 0 }, lastResult = prefs.getString("result", null)))
    val status: StateFlow<Status> = _status.asStateFlow()

    private val inbox = Channel<Any>(Channel.UNLIMITED)

    @Volatile
    private var job: Job? = null

    @Volatile
    private var lastAuto = 0L
    private val ingest = HealthIngest(store)

    /**
     * Held while files are read into the tables, by a sync or from the store: an older sleep read
     * after a newer one it overlaps would replace it.
     */
    private val reading = Mutex()

    // Counters for the diagnostics report.
    private var filesOk = 0
    private var filesBad = 0
    private var filesTimedOut = 0
    private val versionsSeen = sortedSetOf<String>()

    fun start() {
        scope.launch { connection.activity.collect { if (job?.isActive == true) inbox.trySend(it) } }
    }

    /** Called from the feature hub for 8/1 and 8/2 replies. */
    fun onBand(event: Incoming.ActivityFileIds) {
        if (job?.isActive == true) inbox.trySend(event) else LogBook.i("Activity: unrequested file list (${event.ids?.size} ids)")
    }

    /** Syncs unless one ran within [minGapMillis]. Returns false when nothing was started. */
    @Synchronized
    fun sync(background: Boolean, minGapMillis: Long = 0L): Boolean {
        if (!connection.isReady || job?.isActive == true) return false
        val now = System.currentTimeMillis()
        if (minGapMillis > 0 && now - maxOf(lastAuto, status.value.lastSyncMillis ?: 0L) < minGapMillis) return false
        lastAuto = now
        job = scope.launch { reading.withLock { run(background) } }
        return true
    }

    @Synchronized
    fun onDisconnected() {
        job?.cancel()
        _status.update { it.copy(running = false, step = null) }
    }

    /** Re-parses every stored raw file, e.g. after a parser fix. */
    fun reparseAll() = scope.launch {
        reading.withLock {
            store.clearDerived()
            readUnread()
            store.notifyChanged()
        }
    }

    /**
     * Once after the schema-2 upgrade: fills the new training columns (recovery, load level, Vitality
     * by intensity, VO₂ max, training effect levels) from the stored raw files, so history shows them
     * without a sync, and logs each file's census. Other columns are left alone.
     *
     * Then, once per [SLEEP_REPLAY] revision: stored sleep files that an earlier build kept raw
     * because it couldn't read them (all-day sleep v6, naps), or that failed to store, are parsed
     * now, so those nights show without a sync. The band has usually dropped them after the
     * acknowledgement. The same goes for health alert and heart-rate recovery files ([ALERT_REPLAY]).
     */
    fun backfillOnce() = scope.launch(Dispatchers.IO) { reading.withLock { backfill() } }

    private fun backfill() {
        if (readUnread()) store.notifyChanged()
        if (prefs.getInt("training_backfill", 0) < 1) trainingBackfill()
        if (prefs.getInt("subtype7_cleanup", 0) < 1) subtype7Cleanup()
        if (prefs.getInt("sleep_replay", 0) < SLEEP_REPLAY) sleepReplay()
        if (prefs.getInt("sleep_details_backfill", 0) < SLEEP_DETAILS_BACKFILL) sleepDetailsBackfill()
        if (prefs.getInt("alert_replay", 0) < ALERT_REPLAY) alertReplay()
        if (prefs.getInt("workout_replay", 0) < WORKOUT_REPLAY) workoutReplay()
    }

    /**
     * Reads the stored files still marked unread: all of them for a re-read, or what one, or a sync,
     * left when the app stopped partway. Returns whether anything changed.
     */
    private fun readUnread(): Boolean {
        var files = 0
        var keptBack = false
        runCatching {
            store.unreadRawFiles().forEach {
                ingest.ingest(it)
                files++
            }
            keptBack = store.putBackKept()
        }.onFailure { LogBook.w("Activity: reading stored files failed; trying again next launch", it) }
        if (files > 0) LogBook.i("Activity: read $files stored files")
        return files > 0 || keptBack
    }

    /**
     * Once: an earlier build read daily subtype 7 files as all-day sleep. Their sleeps and HRV are
     * removed and the files kept raw (see [HealthStore.dropDailySubtype7Sleep]); then the real
     * sleep files around each removed sleep are parsed again, so a night it displaced comes back.
     * A file that fails here is left to the sleep replay on the next launch.
     */
    private fun subtype7Cleanup() {
        val result = runCatching {
            val removed = store.dropDailySubtype7Sleep()
            val tally = IngestTally()
            if (removed.isNotEmpty()) {
                val from = removed.minOf { it.first } - REBUILD_MARGIN_S
                val to = removed.maxOf { it.second } + REBUILD_MARGIN_S
                store.sleepRawFiles(from, to).forEach { file ->
                    when {
                        file == null -> tally.unreadable()
                        ActivityCoverage.readableSleep(file.id) -> tally += ingest.ingest(file)
                    }
                }
            }
            removed.size to tally
        }
        result.onFailure { LogBook.w("Activity: subtype 7 cleanup failed; trying again next launch", it) }
        result.onSuccess { (removed, tally) ->
            prefs.edit {
                putInt("subtype7_cleanup", 1)
                if (!tally.complete) putInt("sleep_replay", 0)
            }
            LogBook.i("Activity: subtype 7 cleanup: $removed sleeps removed; sleep files parsed again: $tally")
            if (removed > 0) store.notifyChanged()
        }
    }

    private fun trainingBackfill() {
        var days = 0
        var workouts = 0
        val result = runCatching {
            store.trainingRawFiles().forEach { (file, receivedAt) ->
                val parsed = runCatching {
                    when (file.id.kind) {
                        ActivityKind.DAILY_SUMMARY -> DailySummaryParser.parse(file)?.also {
                            store.backfillSummary(it.value, receivedAt)
                            days++
                        }
                        ActivityKind.WORKOUT_SUMMARY -> WorkoutParsers.summary(file)?.also {
                            store.backfillWorkout(WorkoutIngest.run { it.value.toStore(file.id.timestamp) })
                            workouts++
                        }
                        ActivityKind.SLEEP_DETAILS -> SleepParsers.parse(file)
                        else -> null
                    }
                }.getOrNull()
                parsed?.census?.let { LogBook.i("Activity: $it") }
            }
        }
        result.onFailure { LogBook.w("Activity: training backfill failed", it) }
        if (result.isSuccess) {
            prefs.edit { putInt("training_backfill", 1) }
            LogBook.i("Activity: training backfill: $days daily summaries, $workouts workouts")
            store.notifyChanged()
        }
    }

    /**
     * Marks the replay done only when no file failed for a reason that may pass (an exception or a
     * database error): those stay unparsed and are tried again on the next launch. Damaged files
     * are counted apart and not retried.
     */
    private fun sleepReplay() {
        val result = runCatching {
            val tally = IngestTally()
            store.unparsedSleepRawFiles().forEach { file ->
                when {
                    file == null -> tally.unreadable()
                    ActivityCoverage.readableSleep(file.id) -> tally += ingest.ingest(file)
                }
            }
            tally
        }
        result.onFailure { LogBook.w("Activity: sleep replay failed; trying again next launch", it) }
        result.onSuccess { tally ->
            LogBook.i("Activity: sleep replay: $tally")
            if (tally.complete) {
                prefs.edit { putInt("sleep_replay", SLEEP_REPLAY) }
            } else {
                LogBook.w("Activity: sleep replay: ${tally.failed} files failed; trying again next launch")
            }
            if (tally.parsed > 0) store.notifyChanged()
        }
    }

    /** Like [sleepReplay], for the health alert and heart-rate recovery files earlier builds only kept raw. */
    private fun alertReplay() {
        val tally = IngestTally()
        val result = runCatching {
            store.unparsedAlertRawFiles().forEach { file ->
                when {
                    file == null -> tally.unreadable()
                    ActivityCoverage.readableAlert(file.id) -> tally += ingest.ingest(file)
                }
            }
        }
        result.onFailure { LogBook.w("Activity: alert replay failed; trying again next launch", it) }
        LogBook.i("Activity: alert replay: $tally")
        if (result.isSuccess && tally.complete) prefs.edit { putInt("alert_replay", ALERT_REPLAY) }
        if (tally.parsed > 0) store.notifyChanged()
    }

    /**
     * Once per [SLEEP_DETAILS_BACKFILL] revision: fills the new sleep timing/efficiency details and v6 band
     * HRV columns from stored all-day sleep raw files without needing a sync.
     */
    private fun sleepDetailsBackfill() {
        var files = 0
        var updated = 0
        val result = runCatching {
            store.allDaySleepRawFiles().forEach { file ->
                val sessions = runCatching { SleepParsers.parse(file)?.value }.getOrNull() ?: return@forEach
                files++
                sessions.forEach { s ->
                    val stored = SleepIngest.run { s.toStore() }
                    if (store.backfillSleepDetails(stored)) updated++
                }
            }
        }
        result.onFailure { LogBook.w("Activity: sleep details backfill failed", it) }
        if (result.isSuccess) {
            prefs.edit { putInt("sleep_details_backfill", SLEEP_DETAILS_BACKFILL) }
            LogBook.i("Activity: sleep details backfill: $files sleep files, $updated sleeps updated")
            if (updated > 0) store.notifyChanged()
        }
    }

    /**
     * Once per [WORKOUT_REPLAY] revision: every stored workout file is parsed again, so past workouts
     * get their laps, height and power, and files an earlier build couldn't read yet show up. Like
     * the sleep replay, it runs again on the next launch when a file failed for a reason that may pass.
     */
    private fun workoutReplay() {
        val result = runCatching {
            val tally = IngestTally()
            store.workoutRawKeys().forEach { key ->
                val file = store.rawFile(key)
                if (file == null) tally.unreadable() else tally += ingest.ingest(file)
            }
            tally
        }
        result.onFailure { LogBook.w("Activity: workout replay failed; trying again next launch", it) }
        result.onSuccess { tally ->
            LogBook.i("Activity: workout replay: $tally")
            if (tally.complete) prefs.edit { putInt("workout_replay", WORKOUT_REPLAY) }
            if (tally.parsed > 0) store.notifyChanged()
        }
    }

    /**
     * Once after the schema-3 upgrade: computes nightly HRV from the stored all-day sleep files, so
     * past nights show it without a sync. Sleep rows are left alone. New files get theirs on ingest.
     * Version 2 runs it again so overlapping sessions keep the most complete night.
     */
    fun hrvBackfillOnce() = scope.launch(Dispatchers.IO) {
        if (prefs.getInt("hrv_backfill", 0) >= HRV_BACKFILL) return@launch
        var files = 0
        var nights = 0
        val result = runCatching {
            store.allDaySleepRawFiles().forEach { file ->
                val sessions = runCatching { SleepParsers.parse(file)?.value }.getOrNull() ?: return@forEach
                files++
                nights += SleepIngest.hrv(store, file, sessions)
            }
        }
        result.onFailure { LogBook.w("Activity: HRV backfill failed", it) }
        if (result.isSuccess) {
            prefs.edit { putInt("hrv_backfill", HRV_BACKFILL) }
            LogBook.i("Activity: HRV backfill: $files sleep files, $nights nights")
            store.notifyChanged()
        }
    }

    private suspend fun run(background: Boolean) {
        while (inbox.tryReceive().isSuccess) Unit
        _status.update { it.copy(running = true, step = "Listing files", done = 0, total = 0) }
        val progress = SyncProgress()
        var notified = false
        try {
            val ids = LinkedHashSet<ActivityFileId>()
            for (today in listOf(true, false)) {
                val sent = connection.send(if (today) ActivitySync.todayIds(background) else ActivitySync.pastIds(), if (today) "today's file list" else "earlier file list")
                if (!sent) return
                val list = awaitList(today)
                if (list == null) {
                    LogBook.w("Activity: no ${if (today) "today" else "earlier"} list from the band")
                    continue
                }
                progress.lists++
                LogBook.i("Activity: ${if (today) "today" else "earlier"} list: ${list.size} files ${list.joinToString { "${it.kind.label} v${it.version}" }}")
                ids += list.filter { it.type != 0 || it.subtype != SUBTYPE_PROFILE }
            }
            val queue = ids.sortedWith(FETCH_ORDER)
            progress.queued = queue.size
            _status.update { it.copy(step = "Fetching", total = queue.size) }
            for ((i, id) in queue.withIndex()) {
                progress.stored += fetch(id)
                _status.update { it.copy(done = i + 1) }
            }
            if (progress.stored > 0) store.notifyChanged()
            notified = true
            // Without the link the last requests went nowhere.
            progress.finished = connection.isReady
            LogBook.i("Activity: sync done, ${progress.result}")
            runCatching { afterSync(progress.stored) }.onFailure { LogBook.w("After-sync step failed", it) }
        } finally {
            // Cut short (the link dropped, or an error): what was stored before that still has to show.
            if (!notified && progress.stored > 0) store.notifyChanged()
            val result = progress.result
            if (progress.complete) {
                val now = System.currentTimeMillis()
                prefs.edit { putLong("last", now).putString("result", result) }
                _status.update { it.copy(running = false, step = null, lastSyncMillis = now, lastResult = result) }
            } else {
                // It doesn't count as a sync, so the next one needn't wait.
                lastAuto = 0L
                prefs.edit { putString("result", result) }
                _status.update { it.copy(running = false, step = null, lastResult = result) }
            }
        }
    }

    private suspend fun awaitList(today: Boolean): List<ActivityFileId>? = withTimeoutOrNull(LIST_TIMEOUT_MS) {
        var ids: List<ActivityFileId>? = null
        while (ids == null) {
            val e = inbox.receive()
            if (e is Incoming.ActivityFileIds && e.today == today) {
                if (e.ids == null) LogBook.w("Activity: malformed file list")
                ids = e.ids.orEmpty()
            }
        }
        ids
    }

    /** Stores the raw file, then acks it (so the band may drop it), then parses it. */
    private fun keep(file: ActivityFile) {
        store.putRaw(file)
        connection.send(ActivitySync.ack(file.id), "ack ${file.id.kind.label}")
        // The band may drop an acknowledged file, so a sleep or an alert that failed to store is
        // replayed from the raw copy on the next launch.
        if (ingest.ingest(file) == IngestOutcome.FAILED) {
            if (ActivityCoverage.readableSleep(file.id)) prefs.edit { putInt("sleep_replay", 0) }
            if (ActivityCoverage.readableAlert(file.id)) prefs.edit { putInt("alert_replay", 0) }
        }
        filesOk++
        versionsSeen += "${file.id.kind.label} v${file.id.version}"
    }

    /**
     * Requests one file and waits for it, giving up after [FILE_TIMEOUT_MS] without a chunk. Files the
     * band sends that we didn't ask for (seen: a fresh details file right after acking the old one) are
     * kept too, and the wait goes on. Returns how many files were stored.
     */
    private suspend fun fetch(id: ActivityFileId): Int {
        if (!connection.send(ActivitySync.request(listOf(id)), "request ${id.kind.label}")) return 0
        var kept = 0
        while (true) {
            val e = withTimeoutOrNull(FILE_TIMEOUT_MS) { inbox.receive() }
            when (e) {
                null -> {
                    filesTimedOut++
                    LogBook.w("Activity: ${id.kind.label} v${id.version} timed out")
                    return kept
                }
                is BandEvent.ActivityFileReceived -> {
                    val file = e.file
                    LogBook.i("Activity: got ${file.id.kind.label} v${file.id.version}, ${file.raw.size} bytes")
                    if (file.raw[ActivityFile.SIZE_PREFIX - 1].toInt() != 0) LogBook.w("Activity: reserved byte not zero")
                    keep(file)
                    kept++
                    if (file.id == id) return kept
                    LogBook.w("Activity: asked for ${id.key()}, got ${file.id.key()}; still waiting")
                }
                is BandEvent.ActivityFileError -> {
                    filesBad++
                    LogBook.w("Activity: ${id.kind.label} dropped: ${e.reason}")
                    return kept
                }
                else -> Unit // chunk progress resets the timeout; stray lists are ignored
            }
        }
    }

    fun report(): List<String> = listOf(
        "Activity sync: last ${status.value.lastSyncMillis?.let { DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault())) } ?: "never"} " +
            "(${status.value.lastResult ?: "-"}); this run: $filesOk stored, $filesBad bad, $filesTimedOut timed out",
        "Activity files seen: ${versionsSeen.joinToString().ifEmpty { "none" }}",
        "Activity files not parsed yet (since app start): ${ingest.notParsedYet.joinToString().ifEmpty { "none" }}",
        "Health store: ${store.counts().entries.joinToString { "${it.key} ${it.value}" }}",
    )

    private companion object {
        const val HRV_BACKFILL = 2

        /** How far around a removed sleep the subtype 7 cleanup parses sleep files again (by file time). */
        const val REBUILD_MARGIN_S = 2 * 86_400L

        /** Raise when a parser fix makes more stored sleep files readable. */
        const val SLEEP_REPLAY = 1

        /** Raise when a parser change makes more of the stored workout files readable, or reads more from them. */
        const val WORKOUT_REPLAY = 1

        /** The same for health alert and heart-rate recovery files. */
        const val ALERT_REPLAY = 1

        /** 2: also fills nights that a build without the detail columns stored after an earlier backfill. */
        const val SLEEP_DETAILS_BACKFILL = 2
        const val LIST_TIMEOUT_MS = 20_000L
        const val FILE_TIMEOUT_MS = 10_000L
        const val SUBTYPE_PROFILE = 5

        /** Oldest first; for one workout the summary, then details, GPS and heart-rate recovery. */
        val FETCH_ORDER = compareBy<ActivityFileId>({ it.timestamp }, { it.zoneQuarterHours }, { it.type }, { it.subtype }, {
            when (it.detailType) { 1 -> 0; 0 -> 1; else -> it.detailType }
        }, { it.version })
    }
}
