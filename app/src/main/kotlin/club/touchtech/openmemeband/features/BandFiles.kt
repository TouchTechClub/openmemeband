package club.touchtech.openmemeband.features

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.annotation.StringRes
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.BandConnection
import club.touchtech.openmemeband.data.LinkOwner
import club.touchtech.openmemeband.data.UploadError
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.devices.ScreenSize
import club.touchtech.openmemeband.protocol.features.BandApp
import club.touchtech.openmemeband.protocol.features.BandFilesFormat
import club.touchtech.openmemeband.protocol.features.DataUpload
import club.touchtech.openmemeband.protocol.features.FaceEvent
import club.touchtech.openmemeband.protocol.features.FaceListPages
import club.touchtech.openmemeband.protocol.features.FaceStore
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.InstallCheck
import club.touchtech.openmemeband.protocol.features.QuickApps
import club.touchtech.openmemeband.protocol.features.WatchFace
import club.touchtech.openmemeband.protocol.features.Watchfaces
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * What a file from outside the store is, for the question asked before it's installed. A face
 * whose tables can't be read is [FACE_MAYBE_SCRIPT]: it may run a script.
 */
enum class OutsideFile { FACE, FACE_WITH_SCRIPT, FACE_MAYBE_SCRIPT, APP }

// Asks the user whether to install a file from outside the store.
typealias ConfirmInstall = suspend (file: OutsideFile) -> Boolean

/** What a running [FileJob] is doing. */
enum class FileStep(@StringRes val labelRes: Int) {
    DOWNLOADING(R.string.band_step_downloading),
    SWITCHING_FACE(R.string.band_step_switching_face),
    DELETING_FACE(R.string.band_step_deleting_face),
    REMOVING_APP(R.string.band_step_removing_app),
    READING_FILE(R.string.band_step_reading_file),
    REMOVING_OLD(R.string.band_step_removing_old),
    WAITING_CONFIRM(R.string.band_step_waiting_confirm),
    ASKING_BAND(R.string.band_step_asking_band),
    STARTING_UPLOAD(R.string.band_step_starting_upload),
    SENDING(R.string.band_step_sending),
    INSTALLING(R.string.band_step_installing),
}

/** Where an install or other face/app action stands, for the card. */
sealed interface FileJob {
    data object Idle : FileJob
    data class Working(val step: FileStep, val progress: Float? = null) : FileJob
    data class Done(val message: String, override val at: Long = SystemClock.elapsedRealtime()) : FileJob, Finished
    data class Failed(val message: String, override val at: Long = SystemClock.elapsedRealtime()) : FileJob, Finished

    /** A result; [at] is when it came in (elapsed realtime), so its card's timer runs from then, not from when it's shown. */
    sealed interface Finished {
        val at: Long
    }
}

/**
 * Watch faces and quick apps on the band: list, switch, delete, and install from a file the user
 * picks (docs/protocol/spec-watchfaces-apps.md §5). One job at a time. The file format is
 * unconfirmed on the Band 10, so each face file's header goes to the log.
 */
class BandFiles(
    private val context: Context,
    private val connection: BandConnection,
    private val scope: CoroutineScope,
    /** The connected band's screen, when known, to keep faces made for another screen off it. */
    private val screen: () -> ScreenSize? = { null },
    private val iconUploadBusy: () -> Boolean,
    /** Drops an icon upload the band still hasn't answered, so this one can go. */
    private val giveUpIconUpload: () -> Unit,
    /** The face with this ID was deleted from the band, or a file was uploaded over it, through this app. */
    private val faceChanged: (String) -> Unit = {},
) {
    private val _faces = MutableStateFlow<List<WatchFace>?>(null)
    val faces: StateFlow<List<WatchFace>?> = _faces.asStateFlow()

    private val _apps = MutableStateFlow<List<BandApp>?>(null)
    val apps: StateFlow<List<BandApp>?> = _apps.asStateFlow()

    private val _job = MutableStateFlow<FileJob>(FileJob.Idle)
    val job: StateFlow<FileJob> = _job.asStateFlow()

    /** Face previews and app icons taken from files installed through this app. */
    val previews = FacePreviews(context, scope)

    private val replies = MutableSharedFlow<Incoming>(extraBufferCapacity = 32)

    /** Every face list read that ended, joined from its pages, for the jobs waiting on one. */
    private val faceReads = MutableSharedFlow<FaceRead>(extraBufferCapacity = 8)

    /** Numbers each face list read this phone starts, so a job can tell its own read from one begun before. */
    private val readCount = java.util.concurrent.atomic.AtomicLong()

    /** The number of the face list read under way (or the last one). */
    @Volatile private var currentRead = 0L

    /**
     * The face or app job under way (started from the UI, cancelled on disconnect from another thread),
     * and the parent of this connection's jobs and face reads, so they end with it and never reach the next band.
     */
    private val owner = JobOwner(scope)

    /**
     * Joins a face list the band sends in pages (a band that doesn't page passes straight through),
     * and keeps to one list read at a time: a second request while one is under way waits for it.
     */
    private val facePages = FaceListPages()

    @Volatile private var bandCancelled = false

    /** Counts disconnects, so a job can tell the band it started with is still the one connected. */
    @Volatile private var disconnects = 0

    /** Face events and the reads they start go one at a time, so two can't race on the list. */
    private val faceSync = Mutex()

    /** 4/7 was sent after this connection's first face list. */
    @Volatile private var currentAsked = false

    /** 4/7 requests the band left unanswered on this connection; after [MAX_SILENT] it isn't asked again until the next one. */
    @Volatile private var currentSilent = 0

    /** First-time log lines (once per run each), so the log shows whether this band does 4/7, 4/14 and 4/15. */
    private val firstSeen = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    /** True between our 22/0 request and the band's answer, so the answer comes here and not to the icons. */
    @Volatile var awaitingUploadAnswer = false
        private set

    /** A face or app upload is under way; icon uploads wait. */
    val busy: Boolean get() = owner.busy

    /** Ends the job as failed, with [why] on its card. */
    private class Stop(val why: UiText) : Exception()

    /**
     * A face list read that ended: [faces] is null when the band answered it with an error. [whole]
     * is false for a list cut short or one a face change on the band made stale. [read] is its number.
     */
    private class FaceRead(val faces: List<WatchFace>?, val whole: Boolean, val read: Long)

    /**
     * The face list a job read after its operation: [faces] is null without one (no answer, or an
     * error). [current] only when it is whole and came from a read the job started itself, so it
     * began after the operation.
     */
    private class FaceSnapshot(val faces: List<WatchFace>?, val current: Boolean) {
        /** The list, only when it may contradict what the band said about the operation. */
        val conclusive: List<WatchFace>? get() = faces?.takeIf { current }
    }

    fun refresh() {
        requestFaceList()
        refreshAppList()
    }

    /** Asks for the band app list again, on its own: a band that ignores it doesn't hold up the faces. */
    fun refreshAppList() {
        connection.send(QuickApps.listRequest(), "band app list request")
    }

    fun onDisconnected() {
        disconnects++
        // An install still waiting for the band's result can't finish on another connection.
        owner.end { failWorking() }
        _faces.value = null
        _apps.value = null
        facePages.reset()
        currentAsked = false
        currentSilent = 0
    }

    /**
     * The faces page opened. With face events (4/15) the list is kept up to date as things change
     * on the band, so only the current face is checked (4/7). Without them, the list is read again,
     * which also shows what was switched or deleted on the band. A read, never repeated on its own.
     */
    fun onFacesScreenOpen() {
        // Not read yet: the list sent at connect is on its way. A job re-reads the list when it ends.
        if (!connection.isReady || busy || _faces.value == null) return
        scope.launch(owner.session) {
            faceSync.withLock {
                if (connection.capabilities.value?.faceEvents == true) askCurrent("faces page opened") else relist()
            }
        }
    }

    /** [from]: the login the event came in on; a reply from one that has ended never reaches this connection's lists. */
    fun onBand(event: Incoming, from: LinkOwner) {
        if (connection.owner != from) return
        when (event) {
            is Incoming.FaceList -> {
                when (val step = facePages.onPage(event, SystemClock.elapsedRealtime())) {
                    is FaceListPages.Step.More -> {
                        LogBook.i("Watch face list continues from ${step.startIndex}")
                        sendFaceListRequest(Watchfaces.listRequest(step.startIndex), "watch face list request (from ${step.startIndex})")
                        return
                    }
                    FaceListPages.Step.Verify -> {
                        LogBook.i("Watch face list: the first page could be the late end of the dropped read; asking for the list once more to check")
                        sendFaceListRequest(Watchfaces.listRequest(), "watch face list request (check)")
                        return
                    }
                    FaceListPages.Step.Ignored -> {
                        LogBook.w("Watch face list: ignored a page that belongs to no list being read")
                        return
                    }
                    is FaceListPages.Step.Failed -> {
                        // An error is no list: what's shown stays, and a job waiting on it can't count it either way.
                        LogBook.w("Watch face list: the band answered with an error (status ${step.status}); the list stays as it was")
                        faceReads.tryEmit(FaceRead(null, false, currentRead))
                        if (step.stale) scope.launch(owner.session) { faceSync.withLock { relist() } }
                        return
                    }
                    is FaceListPages.Step.Done -> {
                        if (step.cut) LogBook.w("Watch face list cut short: the band kept paging")
                        _faces.value = step.faces
                        LogBook.i("Band has ${step.faces.size} watch faces (${step.faces.count { it.canRemove }} removable)")
                        faceReads.tryEmit(FaceRead(step.faces, !step.cut && !step.stale, currentRead))
                        if (step.stale) {
                            LogBook.i("A face changed on the band while the list was read; reading it again")
                            scope.launch(owner.session) { faceSync.withLock { relist() } }
                        }
                        if (!currentAsked) {
                            currentAsked = true
                            onFirstFaceList()
                        }
                        return
                    }
                }
            }
            is Incoming.AppList -> if (event.failed) {
                // An error is no list: an empty one would look like every app was removed.
                LogBook.w("Band app list: the band answered with an error (status ${event.status}); the list stays as it was")
            } else {
                _apps.value = event.apps.sortedBy { it.name.lowercase() }
                LogBook.i("Band has ${event.apps.size} apps (${event.apps.count { it.canRemove }} removable)")
            }
            is Incoming.FaceChanged -> scope.launch(owner.session) { faceSync.withLock { onFaceEvent(event.event) } }
            is Incoming.UploadAnswer -> awaitingUploadAnswer = false
            Incoming.UploadCancelled -> {
                bandCancelled = true
                LogBook.w("Band cancelled the upload")
            }
            else -> Unit
        }
        replies.tryEmit(event)
    }

    /**
     * After this connection's first face list: log whether the band says it sends face events, and
     * ask for the current face (4/7) once, so the log shows whether the band answers it.
     */
    private fun onFirstFaceList() {
        val events = connection.capabilities.value?.faceEvents
        LogBook.i(
            "Face events (4/15): " + when (events) {
                true -> "the band says it sends them (capability bit set); the face list follows changes made on the band"
                false -> "not offered by this band (capability bit clear); the list is read again when the faces page opens"
                null -> "unknown (no capability words); the list is read again when the faces page opens"
            },
        )
        scope.launch(owner.session) { faceSync.withLock { askCurrent("after connecting") } }
    }

    /**
     * 4/7: which face is current. Marks it in the list, or reads the list again when the band
     * names a face the list doesn't have. No answer changes nothing.
     */
    private suspend fun askCurrent(reason: String) {
        if (currentSilent >= MAX_SILENT || !connection.isReady) return
        val info = try {
            request(Watchfaces.currentRequest(), "current watch face request ($reason)", SHORT_MS) {
                (it as? Incoming.FaceInfo)?.takeIf { i -> i.subtype == Watchfaces.SUB_GET_CURRENT }
            }
        } catch (_: Stop) {
            return
        }
        val face = info?.face
        if (face == null) {
            currentSilent = if (info == null) currentSilent + 1 else MAX_SILENT
            once("4/7 none") {
                LogBook.i(
                    "Get current face (4/7): " +
                        (if (info == null) "no answer within ${SHORT_MS / 1000} s" else "answered without a face (status ${info.status ?: "none"})") +
                        "; the face list stays as it is. Logged once per run.",
                )
            }
            return
        }
        currentSilent = 0
        once("4/7 face") { LogBook.i("Get current face (4/7): the band answers it (first answer this run)") }
        val known = _faces.value?.any { it.id == face.id }
        when {
            known == null -> Unit
            known -> markCurrent(face.id, "get current face")
            else -> {
                LogBook.i("Get current face (4/7): the band's current face isn't in the list; reading the list again")
                relist()
            }
        }
    }

    /** 4/14: one face by [id], or null when the band doesn't answer with it. */
    private suspend fun askFace(id: String): WatchFace? {
        val info = try {
            request(Watchfaces.faceRequest(id), "watch face request (one face)", SHORT_MS) {
                (it as? Incoming.FaceInfo)?.takeIf { i -> i.subtype == Watchfaces.SUB_GET_ONE }
            }
        } catch (_: Stop) {
            return null
        }
        val face = info?.face?.takeIf { it.id == id }
        if (face == null) {
            once("4/14 none") {
                LogBook.i(
                    "Get one face (4/14): " +
                        when {
                            info == null -> "no answer within ${SHORT_MS / 1000} s"
                            info.face == null -> "answered without a face (status ${info.status ?: "none"})"
                            else -> "answered with a different face"
                        } + "; reading the whole list instead. Logged once per run.",
                )
            }
        } else {
            once("4/14 face") { LogBook.i("Get one face (4/14): the band answers it (first answer this run)") }
        }
        return face
    }

    /**
     * 4/15: a face was switched, removed or changed on the band. Updates the list in place where
     * it can; anything it can't place (an unknown face that 4/14 doesn't return, an unknown event
     * type) reads the whole list again.
     */
    private suspend fun onFaceEvent(e: FaceEvent) {
        val known = _faces.value?.any { it.id == e.id }
        val what = when (e.type) {
            FaceEvent.SWITCHED -> "switched"
            FaceEvent.REMOVED -> "removed"
            FaceEvent.CHANGED -> "added or changed"
            else -> "type ${e.type}"
        }
        once("4/15") { LogBook.i("Face events (4/15): the band sent its first face event this run") }
        LogBook.i("Face event from the band: $what (${if (known == true) "a face in the list" else "a face not in the list"})")
        // A list read is under way: it may or may not have the change, so it's read again when it ends.
        if (facePages.changed()) return
        // Not read yet on this connection, and no read under way: the next read has the change.
        val faces = _faces.value ?: return
        if (e.id.isEmpty()) {
            relist()
            return
        }
        when (e.type) {
            FaceEvent.SWITCHED -> if (known == true) {
                markCurrent(e.id, "face event")
            } else {
                askFace(e.id)?.let { putFace(it.copy(current = true)) } ?: relist()
            }
            FaceEvent.REMOVED -> {
                val wasCurrent = faces.firstOrNull { it.id == e.id }?.current == true
                _faces.update { list -> list?.filterNot { it.id == e.id } }
                val next = e.nextCurrentId
                when {
                    next != null && _faces.value?.any { it.id == next } == true -> markCurrent(next, "face event")
                    next != null -> askFace(next)?.let { putFace(it.copy(current = true)) } ?: relist()
                    wasCurrent -> relist()
                }
            }
            FaceEvent.CHANGED -> askFace(e.id)?.let(::putFace) ?: relist()
            else -> relist()
        }
    }

    /** Marks [id] as the only current face, if it's in the list. */
    private fun markCurrent(id: String, why: String) {
        val before = _faces.value?.firstOrNull { it.current }?.id
        _faces.update { list -> list?.map { it.copy(current = it.id == id) } }
        if (before != id) LogBook.i("Current face changed on the band ($why); list updated")
    }

    /** Puts [face] in the list (replacing one with its ID, or at the end). A current face makes the others not current. */
    private fun putFace(face: WatchFace) {
        _faces.update { list ->
            list ?: return@update null
            val others = if (face.current) list.map { it.copy(current = false) } else list
            if (others.any { it.id == face.id }) others.map { if (it.id == face.id) face else it } else others + face
        }
    }

    /** Reads the whole face list again, for face sync: losing the link on the way just ends it. */
    private suspend fun relist() {
        try {
            refreshFaces()
        } catch (_: Stop) {
            // Not connected any more: the next connection reads the list anyway.
        }
    }

    private inline fun once(key: String, log: () -> Unit) {
        if (firstSeen.add(key)) log()
    }

    fun setCurrentFace(face: WatchFace) = job(FileStep.SWITCHING_FACE) {
        val ok = request(Watchfaces.setCurrent(face.id), "set watch face", SHORT_MS) { (it as? Incoming.FaceAnswer)?.takeIf { a -> a.subtype == Watchfaces.SUB_SET } }
        refreshFaces()
        if (ok?.ok != true) throw Stop(UiText(R.string.band_job_face_switch_failed))
        text(R.string.band_job_face_set)
    }

    fun deleteFace(face: WatchFace) = job(FileStep.DELETING_FACE) {
        if (!face.canRemove || face.current) throw Stop(UiText(R.string.band_job_face_cannot_delete))
        val ok = request(Watchfaces.delete(face.id), "delete watch face", SHORT_MS) { (it as? Incoming.FaceAnswer)?.takeIf { a -> a.subtype == Watchfaces.SUB_DELETE } }
        refreshFaces()
        if (ok?.ok != true) throw Stop(UiText(R.string.band_job_face_delete_failed))
        faceChanged(face.id)
        previews.deleteFace(face.id)
        text(R.string.band_job_face_deleted)
    }

    fun uninstallApp(app: BandApp) = job(FileStep.REMOVING_APP) {
        if (!app.canRemove) throw Stop(UiText(R.string.band_job_app_builtin))
        if (!connection.send(QuickApps.uninstall(app), "uninstall band app")) throw Stop(UiText(R.string.band_job_not_connected))
        // The band often doesn't answer; give it a moment, then check the list.
        val answered = withTimeoutOrNull(3_000) {
            replies.mapNotNull { (it as? Incoming.AppChanged)?.takeIf { c -> c.subtype == QuickApps.SUB_UNINSTALL } }.first()
        } != null
        val apps = refreshApps()
        when {
            apps?.any { it.packageName == app.packageName } == true -> throw Stop(UiText(R.string.band_job_app_still_installed))
            // No list (no answer, or an error): only the band's own answer says it's gone.
            apps == null && !answered -> throw Stop(UiText(R.string.band_job_unconfirmed_removal))
        }
        text(R.string.band_job_app_removed)
    }

    /** Installs a face file the user picked; [confirm] asks first (see [confirmFace]). */
    fun installFace(uri: Uri, confirm: ConfirmInstall? = null) = job(FileStep.READING_FILE) {
        val data = read(uri)
        confirmFace(data, confirm)
        installFaceData(data).message
    }

    /** Installs a face file that's already in memory, e.g. one opened from another app. */
    fun installFace(data: ByteArray) = job(FileStep.READING_FILE) {
        if (data.isEmpty()) throw Stop(UiText(R.string.band_job_file_empty))
        if (data.size > BandFilesFormat.MAX_BYTES) throw Stop(UiText(R.string.band_job_file_too_big))
        checkScreen(data)
        installFaceData(data).message
    }

    /**
     * Installs a face from the community store. [download] fetches and checks the file, reporting
     * 0–1 progress, inside this job so the card shows it; the file must be the face [bandId]. Once
     * it's in, [stillFits] checks the face build against the band connected then: an error for the
     * card when it no longer fits (null when it does). [onInstalled] gets the face's ID once it's
     * been uploaded to the band. Once the new face is current, the older versions in [replaces] are
     * deleted from the band, as long as it's still the band the job started with. A face the band
     * already had isn't uploaded, so it gets neither.
     */
    fun installStoreFace(
        bandId: String,
        replaces: Collection<String>,
        stillFits: () -> UiText?,
        onInstalled: (String) -> Unit,
        download: suspend (onProgress: (Float) -> Unit) -> ByteArray,
    ) = job(FileStep.DOWNLOADING) {
        val session = disconnects
        val data = downloaded(download)
        val fileId = BandFilesFormat.face(data)?.id
        if (fileId != bandId) {
            LogBook.w("Store: the file isn't the face the page asked for (${if (fileId == null) "no face ID" else "another face ID"})")
            throw Stop(UiText(R.string.band_job_store_mismatch))
        }
        if (disconnects != session || !connection.isReady) throw Stop(UiText(R.string.band_job_disconnected_download))
        stillFits()?.let { throw Stop(it) }
        // The page names the build; the file itself has to agree with the band.
        checkScreen(data)
        val installed = installFaceData(data)
        if (!installed.uploaded) return@job installed.message
        onInstalled(installed.id)
        if (replaces.isEmpty()) return@job installed.message
        if (disconnects != session) return@job installed.message
        // Old versions go only on a whole list read after the install.
        val faces = refreshFaces().conclusive ?: return@job installed.message
        if (faces.none { it.id == installed.id && it.current }) {
            LogBook.i("Store update: the new face isn't current, so the old version stays")
            return@job installed.message
        }
        val old = FaceStore.oldVersionsToRemove(replaces, faces)
        if (old.isEmpty()) return@job installed.message
        working(FileStep.REMOVING_OLD)
        var kept = 0
        for (id in old) {
            val ok = if (disconnects == session) {
                request(Watchfaces.delete(id), "delete old watch face version", SHORT_MS) { (it as? Incoming.FaceAnswer)?.takeIf { a -> a.subtype == Watchfaces.SUB_DELETE } }
            } else {
                null
            }
            if (ok?.ok == true) {
                faceChanged(id)
                previews.deleteFace(id)
            } else {
                kept++
            }
        }
        refreshFaces()
        LogBook.i("Store update: removed ${old.size - kept} of ${old.size} old versions")
        if (kept > 0) text(R.string.band_job_face_updated_old_kept, installed.message) else text(R.string.band_job_face_updated, installed.name)
    }

    /**
     * Installs a face or an app file that [download] fetches, reporting 0–1 progress, inside this
     * job. A face goes past [confirm] first.
     */
    fun installDownload(confirm: ConfirmInstall? = null, appsAllowed: Boolean = true, download: suspend (onProgress: (Float) -> Unit) -> ByteArray) =
        job(FileStep.DOWNLOADING) { installFaceOrApp(downloaded(download), confirm, appsAllowed) }

    /** Installs a face or an app file opened from another app; [confirm] asks first. */
    fun installFile(uri: Uri, confirm: ConfirmInstall? = null, appsAllowed: Boolean = true) =
        job(FileStep.READING_FILE) { installFaceOrApp(read(uri), confirm, appsAllowed) }

    /** A face, or a band app unless the band can't take them ([appsAllowed] false), after [confirm]. */
    private suspend fun installFaceOrApp(data: ByteArray, confirm: ConfirmInstall?, appsAllowed: Boolean): String = when {
        BandFilesFormat.face(data) != null -> {
            confirmFace(data, confirm)
            installFaceData(data).message
        }
        BandFilesFormat.app(data) != null -> {
            if (!appsAllowed) throw Stop(UiText(R.string.band_apps_unavailable_title))
            confirmApp(data, confirm)
            installAppData(data)
        }
        else -> throw Stop(UiText(R.string.band_job_unknown_file))
    }

    private suspend fun downloaded(download: suspend (onProgress: (Float) -> Unit) -> ByteArray): ByteArray = try {
        val job = currentCoroutineContext().job
        // Through show(), in one step: progress from a download that's being stopped (the band
        // disconnected) can't bring back a card that already ended.
        download { show(job, FileJob.Working(FileStep.DOWNLOADING, it.coerceIn(0f, 1f))) }
    } catch (e: DownloadException) {
        throw Stop(e.why)
    } catch (e: java.io.IOException) {
        LogBook.w("Download failed: ${e.message ?: e.javaClass.simpleName}")
        throw Stop(UiText(R.string.band_job_download_network))
    }

    /** [uploaded]: the file went to the band; false when the band already had a face with its ID. */
    private class Installed(val id: String, val name: String, val message: String, val uploaded: Boolean = true)

    /**
     * For a face that isn't from the store: asks [confirm] whether to go on, saying whether the face
     * runs a script, and ends the job quietly on no.
     */
    private suspend fun confirmFace(data: ByteArray, confirm: ConfirmInstall?) {
        if (BandFilesFormat.face(data) == null) return
        checkScreen(data)
        if (confirm == null) return
        val script = BandFilesFormat.faceHasScript(data)
        LogBook.i("Face from outside the store; script: ${script ?: "can't tell"}")
        ask(
            confirm,
            when (script) {
                true -> OutsideFile.FACE_WITH_SCRIPT
                false -> OutsideFile.FACE
                null -> OutsideFile.FACE_MAYBE_SCRIPT
            },
        )
    }

    /**
     * Refuses a face clearly made for a screen other than the band's. A band whose screen isn't
     * known, or a file that doesn't say, goes on: the outside-the-store question covers those.
     */
    private fun checkScreen(data: ByteArray) {
        val screen = screen() ?: return
        val why = BandFilesFormat.faceScreenMismatch(data, screen) ?: return
        LogBook.w("Face file looks made for another screen: $why")
        throw Stop(UiText(R.string.band_face_other_screen))
    }

    /** The same for a band app, which always runs code on the band. */
    private suspend fun confirmApp(data: ByteArray, confirm: ConfirmInstall?) {
        if (confirm == null || BandFilesFormat.app(data) == null) return
        LogBook.i("App from outside the store")
        ask(confirm, OutsideFile.APP)
    }

    private suspend fun ask(confirm: ConfirmInstall, file: OutsideFile) {
        working(FileStep.WAITING_CONFIRM)
        if (!confirm(file)) throw Declined()
    }

    /** The user chose not to install; the job ends with no message. */
    private class Declined : Exception()

    private suspend fun installFaceData(input: ByteArray): Installed {
        var data = input
        val file = BandFilesFormat.face(data)
        LogBook.i("Face file: ${data.size} bytes, format ${file?.format ?: "unknown"}, has id ${file?.id != null}, header ${BandFilesFormat.header(data)}")
        if (file == null) throw Stop(UiText(R.string.band_job_face_unknown))
        var id = file.id ?: throw Stop(UiText(R.string.band_job_face_no_id))
        if (BandFilesFormat.isPlaceholderId(id)) {
            // An all-zero ID would clash with any other face that has one; give this copy its own.
            id = BandFilesFormat.randomId(id.length)
            data = BandFilesFormat.withId(data, id)
            LogBook.i("Face file had a placeholder ID; gave it a new ${id.length}-digit one")
        }
        val name = file.name ?: id

        // What the list held before, so a result that doesn't name this face can be checked against a change.
        val before = _faces.value
        working(FileStep.ASKING_BAND)
        val prep = request(Watchfaces.prepare(id, data.size), "watch face install request", SHORT_MS) { facePrepared(it, id) }
            ?: throw Stop(UiText(R.string.band_job_no_answer))
        LogBook.i(
            "Band answered the face install request: status ${prep.status}, can replace ${prep.canReplace}, part size ${prep.partSize ?: "not given"}, " +
                "id ${if (prep.id == null) "not given" else "matches"}",
        )
        when {
            prep.status == Watchfaces.ALREADY_INSTALLED -> {
                val answer = request(Watchfaces.setCurrent(id), "set watch face", SHORT_MS) { (it as? Incoming.FaceAnswer)?.takeIf { a -> a.subtype == Watchfaces.SUB_SET } }
                if (!InstallCheck.isCurrent(id, answer?.ok == true, refreshFaces().conclusive)) {
                    throw Stop(UiText(R.string.band_job_face_switch_unconfirmed))
                }
                // Nothing was uploaded, so the face on the band may not be this file: its preview stays.
                return Installed(id, name, text(R.string.band_job_face_already_installed), uploaded = false)
            }
            prep.status != Watchfaces.OK -> throw Stop(faceStatusText(prep.status, prep.canReplace))
        }

        // From here the face with this ID on the band may be this file, whatever happens next.
        faceChanged(id)
        // Listen for the result from before the upload, so one that comes in as the last part goes isn't missed.
        val result = uploadThenAwait(DataUpload.TYPE_WATCHFACE, data, "watch face", prep.partSize, FACE_RESULT_MS) { faceResult(it, id) }
        LogBook.i("Face install result: ${result?.let { "code ${it.code}, id ${if (it.id.isEmpty()) "not given" else "matches"}" } ?: "none within ${FACE_RESULT_MS / 1000} s"}")
        // A 4/5 code is not a 4/4 status: only 2 and 3 have a known meaning. A failure naming this face stands.
        val named = result?.takeIf { it.id == id }
        if (named != null && named.code != Watchfaces.RESULT_INSTALLED && named.code != Watchfaces.RESULT_INSTALLED_CURRENT) {
            throw Stop(UiText(R.string.band_face_code, named.code))
        }
        if (named?.code != Watchfaces.RESULT_INSTALLED_CURRENT) request(Watchfaces.setCurrent(id), "set watch face", SHORT_MS) { it as? Incoming.FaceAnswer }
        // Only a whole list read after the install can take a result back; an error, a cut or stale
        // list, or a read begun before doesn't count either way.
        when (InstallCheck.face(id, result, before, refreshFaces().conclusive)) {
            InstallCheck.Verdict.INSTALLED -> Unit
            InstallCheck.Verdict.REFUSED -> throw Stop(UiText(R.string.band_face_code, result?.code ?: -1))
            InstallCheck.Verdict.NOT_KEPT -> throw Stop(UiText(R.string.band_job_face_not_kept))
            InstallCheck.Verdict.OTHER_VERSION, InstallCheck.Verdict.UNCONFIRMED -> throw Stop(UiText(R.string.band_job_unconfirmed))
        }
        withContext(Dispatchers.IO) { previews.saveFace(id, data) }
        return Installed(id, name, text(R.string.band_job_face_installed, name))
    }

    /** Installs a band app file the user picked; [confirm] asks first (see [confirmApp]). */
    fun installApp(uri: Uri, confirm: ConfirmInstall? = null) = job(FileStep.READING_FILE) {
        val data = read(uri)
        confirmApp(data, confirm)
        installAppData(data)
    }

    private suspend fun installAppData(data: ByteArray): String {
        val app = BandFilesFormat.app(data) ?: throw Stop(UiText(R.string.band_job_app_not_rpk))
        LogBook.i("App file: ${data.size} bytes, version code ${app.versionCode}")

        working(FileStep.ASKING_BAND)
        val prep = request(QuickApps.prepare(app.packageName, app.versionCode, data.size), "band app install request", SHORT_MS) { it as? Incoming.AppPrepared }
            ?: throw Stop(UiText(R.string.band_job_no_answer))
        LogBook.i("Band answered the app install request: status ${prep.status}, part size ${prep.partSize ?: "not given"}")
        if (prep.status != Watchfaces.OK) throw Stop(appStatusText(prep.status))
        // The list known before the upload (null when none was read), to see a change against.
        val before = _apps.value

        // Listen for the result from before the upload, so one that comes in as the last part goes isn't missed.
        val done = uploadThenAwait(DataUpload.TYPE_APP, data, "band app", prep.partSize, APP_RESULT_MS) { appResult(it, app.packageName) }
        LogBook.i(
            "App install result: " + when {
                done == null -> "none within ${APP_RESULT_MS / 1000} s"
                else -> "code ${done.code ?: "none"}, package ${if (done.packageName == null) "not given" else "matches"}"
            },
        )
        val apps = refreshApps()
        val code = done?.code
        // A failure result stands. Without a result, only a change from the list known before to the
        // version sent counts: an unchanged copy (a same-version reinstall) or no list before proves nothing.
        when (InstallCheck.app(app.packageName, app.versionCode, code, before, apps)) {
            InstallCheck.Verdict.INSTALLED -> Unit
            InstallCheck.Verdict.REFUSED -> throw Stop(appResultText(code ?: -1))
            InstallCheck.Verdict.NOT_KEPT -> throw Stop(UiText(R.string.band_job_app_not_kept))
            InstallCheck.Verdict.OTHER_VERSION -> {
                val listed = apps?.firstOrNull { it.packageName == app.packageName }?.versionCode ?: 0
                throw Stop(UiText(R.string.band_job_app_wrong_version, listed, app.versionCode))
            }
            InstallCheck.Verdict.UNCONFIRMED -> throw Stop(UiText(R.string.band_job_unconfirmed))
        }
        withContext(Dispatchers.IO) { previews.saveAppIcon(app.packageName, data) }
        return text(R.string.band_job_app_installed, app.name)
    }

    fun clearResult() {
        if (_job.value is FileJob.Done || _job.value is FileJob.Failed) _job.value = FileJob.Idle
    }

    private fun job(first: FileStep, block: suspend () -> String) {
        if (busy) return
        if (!connection.isReady) {
            _job.value = FileJob.Failed(text(R.string.band_job_not_connected))
            return
        }
        // Registered and shown in one step with the disconnect's check, so a disconnect in between
        // can't miss it; a job cancelled before its body runs still ends as failed.
        owner.start(show = { _job.value = FileJob.Working(first) }, onCancelled = ::failWorking) {
            val result = try {
                FileJob.Done(block())
            } catch (_: Declined) {
                LogBook.i("Install cancelled before sending")
                FileJob.Idle
            } catch (e: Stop) {
                LogBook.w("Face/app job: ${e.why.english(context)}")
                FileJob.Failed(e.why.text(context))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                LogBook.w("Face/app job failed", e)
                FileJob.Failed(text(R.string.band_job_failed_detail, e.javaClass.simpleName))
            } finally {
                awaitingUploadAnswer = false
            }
            show(currentCoroutineContext()[Job], result)
        }
    }

    /** A disconnect ended the job: its card says so, unless it already shows the job's end. */
    private fun failWorking() = _job.update { if (it is FileJob.Working) FileJob.Failed(text(R.string.band_job_disconnected)) else it }

    /** A step of the job under way, unless it has already ended (a disconnect fails and cancels it). */
    private suspend fun working(step: FileStep, progress: Float? = null) =
        show(currentCoroutineContext()[Job], FileJob.Working(step, progress))

    /**
     * Shows [state] for the job [owner], in one atomic step: only while that job is still running and
     * the screen still shows it working, so a late update can't replace the disconnect's failure.
     */
    private fun show(owner: Job?, state: FileJob) =
        _job.update { if (it is FileJob.Working && owner?.isActive != false) state else it }

    private suspend fun read(uri: Uri): ByteArray = withContext(Dispatchers.IO) {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(1 shl 16)
            while (true) {
                ensureActive()
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > BandFilesFormat.MAX_BYTES) throw Stop(UiText(R.string.band_job_file_too_big))
            }
            out.toByteArray()
        } ?: throw Stop(UiText(R.string.band_job_file_open_failed))
    }.also { if (it.isEmpty()) throw Stop(UiText(R.string.band_job_file_empty)) }

    /** Sends [bytes] and waits up to [timeoutMs] for the first reply [pick] accepts. */
    private suspend fun <T> request(bytes: ByteArray, label: String, timeoutMs: Long, pick: (Incoming) -> T?): T? =
        await(replies, { connection.send(bytes, label) }, timeoutMs, pick)

    /** Runs [send] and waits up to [timeoutMs] for the first of [events] that [pick] accepts; [send] returns false when not connected. */
    private suspend fun <E, T> await(events: Flow<E>, send: () -> Boolean, timeoutMs: Long, pick: (E) -> T?): T? = coroutineScope {
        val answer = async(start = CoroutineStart.UNDISPATCHED) { withTimeoutOrNull(timeoutMs) { events.mapNotNull(pick).first() } }
        if (!send()) {
            answer.cancel()
            throw Stop(UiText(R.string.band_job_not_connected))
        }
        answer.await()
    }

    /**
     * Asks for the face list from the start, unless a read is already under way: its result
     * answers this request too. The number of the read started, [JOINED] for one already under way,
     * or null when not connected.
     */
    private fun requestFaceList(): Long? {
        when (facePages.begin(SystemClock.elapsedRealtime(), SHORT_MS)) {
            FaceListPages.Begin.JOINED -> return JOINED
            FaceListPages.Begin.RESTARTED -> LogBook.w("Watch face list: the band stopped answering the last read; starting over")
            FaceListPages.Begin.STARTED -> Unit
        }
        val read = readCount.incrementAndGet()
        currentRead = read
        return read.takeIf { sendFaceListRequest(Watchfaces.listRequest(), "watch face list request") }
    }

    /** Sends a request of the list read under way and starts its timer; a request that can't go drops the read. */
    private fun sendFaceListRequest(bytes: ByteArray, label: String): Boolean {
        if (!connection.send(bytes, label)) {
            facePages.reset()
            return false
        }
        watchFaceRead()
        return true
    }

    /**
     * Ends a list read the band stopped answering on its own clock, not when someone next asks, so
     * face events aren't held back behind it. A face change it held back reads the list again, once.
     */
    private fun watchFaceRead() {
        scope.launch(owner.session) {
            delay(SHORT_MS + 100)
            val expired = facePages.expire(SystemClock.elapsedRealtime(), SHORT_MS) ?: return@launch
            LogBook.w("Watch face list: the band stopped answering the read; dropped it")
            if (expired.stale) {
                LogBook.i("A face changed on the band during that read; reading the list again")
                faceSync.withLock { relist() }
            }
        }
    }

    /** Reads the face list (or waits for the read under way); the cache follows it either way. */
    private suspend fun refreshFaces(): FaceSnapshot {
        var mine = JOINED
        val read = await(faceReads, { requestFaceList()?.also { mine = it } != null }, SHORT_MS) { it }
        return FaceSnapshot(read?.faces, read?.faces != null && read.whole && mine != JOINED && read.read == mine)
    }

    /** Reads the app list; null without one (no answer, or an error). */
    private suspend fun refreshApps(): List<BandApp>? =
        request(QuickApps.listRequest(), "band app list request", SHORT_MS) { it as? Incoming.AppList }?.takeUnless { it.failed }?.apps

    /**
     * Uploads [data] (see [upload]), then waits up to [timeoutMs] for the first reply [pick] accepts.
     * It listens from before the upload starts, so a reply that comes in as the last part goes still counts.
     */
    private suspend fun <T> uploadThenAwait(type: Int, data: ByteArray, what: String, preparedPart: Int?, timeoutMs: Long, pick: (Incoming) -> T?): T? =
        coroutineScope {
            val answer = async(start = CoroutineStart.UNDISPATCHED) { replies.mapNotNull(pick).first() }
            try {
                upload(type, data, what, preparedPart)
                working(FileStep.INSTALLING, 0.99f)
                withTimeoutOrNull(timeoutMs) { answer.await() }
            } finally {
                answer.cancel()
            }
        }

    /**
     * A 4/4 answer for the face [id] being prepared; one that names another face (a late answer to an
     * earlier install) is logged and skipped. The older status-only form names none and still counts.
     */
    private fun facePrepared(event: Incoming, id: String): Incoming.FacePrepared? {
        val p = event as? Incoming.FacePrepared ?: return null
        if (p.id != null && p.id != id) {
            LogBook.w("Face install answer for another face (status ${p.status}); still waiting for this one")
            return null
        }
        return p
    }

    /**
     * A 4/5 result for the face [id] being installed; one that names another face is logged and skipped.
     * One that names no face may still be another install's, so on its own it confirms nothing ([InstallCheck.face]).
     */
    private fun faceResult(event: Incoming, id: String): Incoming.FaceInstalled? {
        val r = event as? Incoming.FaceInstalled ?: return null
        if (r.id.isNotEmpty() && r.id != id) {
            LogBook.w("Face install result for another face (code ${r.code}); still waiting for this one")
            return null
        }
        return r
    }

    /** A 20/2 result for [packageName]; one that names another app is logged and skipped. */
    private fun appResult(event: Incoming, packageName: String): Incoming.AppChanged? {
        val r = (event as? Incoming.AppChanged)?.takeIf { it.subtype != QuickApps.SUB_UNINSTALL } ?: return null
        if (r.packageName != null && r.packageName != packageName) {
            LogBook.w("App install result for another app (code ${r.code ?: "none"}); still waiting for this one")
            return null
        }
        return r
    }

    /** Sends [data] as an upload of [type]. [preparedPart] is the part size the band gave in its 4/4 or 20/1 answer, if any. */
    private suspend fun upload(type: Int, data: ByteArray, what: String, preparedPart: Int?) {
        // Let an icon upload that's already waiting finish first.
        var waited = 0
        while (iconUploadBusy() && waited < 10_000) {
            delay(200)
            waited += 200
        }
        working(FileStep.STARTING_UPLOAD)
        bandCancelled = false
        giveUpIconUpload()
        awaitingUploadAnswer = true
        val md5 = DataUpload.md5(data)
        val ack = request(DataUpload.request(type, data), "$what upload request (${data.size} bytes)", SHORT_MS) { (it as? Incoming.UploadAnswer)?.ack }
            ?: throw Stop(UiText(R.string.band_job_upload_no_answer))
        LogBook.i("Band answered the $what upload: errno ${ack.errno}, resume ${ack.resumePosition}, chunk ${ack.chunkSize ?: "not given"}")
        if (ack.errno != 0) throw Stop(UiText(R.string.band_job_upload_refused, ack.errno))
        if (ack.md5 != null && !ack.md5.contentEquals(md5)) throw Stop(UiText(R.string.band_job_upload_mismatch))
        if (ack.resumePosition > 0) throw Stop(UiText(R.string.band_job_upload_resume))

        val partSize = DataUpload.partSize(ack.chunkSize, preparedPart)
        if (ack.chunkSize == null) LogBook.i("Upload part size: $partSize (the ack gave none; the install answer gave ${preparedPart ?: "none"})")
        val parts = DataUpload.parts(type, data, 0, partSize)
        val done = CompletableDeferred<UploadError?>()
        val job = currentCoroutineContext()[Job]
        working(FileStep.SENDING, 0f)
        val started = connection.sendBulkPaced(
            parts,
            what,
            cancelled = { bandCancelled },
            // A disconnect cancels the job: the parts left aren't sent and its result stays.
            active = { job?.isActive != false },
            onProgress = { sent, total -> show(job, FileJob.Working(FileStep.SENDING, sent.toFloat() / total * 0.98f)) },
            onDone = { done.complete(it) },
        )
        if (!started) throw Stop(UiText(R.string.band_job_not_connected))
        done.await()?.let {
            val why = when (it) {
                UploadError.CANCELLED -> R.string.band_job_upload_cancelled
                UploadError.NO_ACKS -> R.string.band_job_upload_no_acks
                UploadError.LINK_DOWN, UploadError.STOPPED -> R.string.band_job_disconnected
            }
            throw Stop(UiText(why))
        }
    }

    /**
     * What a refusal code from the band means (spec §1.6), for a face. [canReplace] is the band
     * saying it could make room by replacing a face, so storage is the problem.
     */
    private fun faceStatusText(code: Int, canReplace: Boolean): UiText = when (code) {
        Watchfaces.NO_SPACE -> UiText(if (canReplace) R.string.band_face_no_space_replace else R.string.band_face_no_space)
        Watchfaces.TOO_MANY -> UiText(R.string.band_face_too_many)
        Watchfaces.DOWNGRADE -> UiText(R.string.band_face_downgrade)
        Watchfaces.FAILED -> UiText(R.string.band_face_failed)
        else -> sharedStatusText(code) ?: if (canReplace) UiText(R.string.band_face_no_space_replace) else UiText(R.string.band_face_code, code)
    }

    /** The same codes for a quick app's 20/1 answer. */
    private fun appStatusText(code: Int): UiText = when (code) {
        Watchfaces.NO_SPACE -> UiText(R.string.band_app_no_space)
        Watchfaces.DOWNGRADE -> UiText(R.string.band_app_downgrade)
        Watchfaces.FAILED -> UiText(R.string.band_app_failed)
        else -> sharedStatusText(code) ?: UiText(R.string.band_app_code, code)
    }

    private fun sharedStatusText(code: Int): UiText? = when (code) {
        Watchfaces.BUSY -> UiText(R.string.band_install_busy)
        Watchfaces.LOW_BATTERY -> UiText(R.string.band_install_low_battery)
        Watchfaces.NOT_SUPPORTED -> UiText(R.string.band_install_not_supported)
        Watchfaces.NETWORK_ERROR -> UiText(R.string.band_install_network)
        Watchfaces.TOO_HOT -> UiText(R.string.band_install_too_hot)
        Watchfaces.TOO_COLD -> UiText(R.string.band_install_too_cold)
        else -> null
    }

    /** A quick app's 20/2 result code, when it isn't success. */
    private fun appResultText(code: Int): UiText = when (code) {
        QuickApps.INSTALL_SIGNATURE_FAILED -> UiText(R.string.band_app_signature_failed)
        QuickApps.INSTALL_FAILED -> UiText(R.string.band_app_failed)
        else -> UiText(R.string.band_app_result_code, code)
    }

    private fun text(@StringRes id: Int, vararg args: Any): String = context.getString(id, *args)

    fun report(): List<String> = listOf(
        "Watch faces: ${_faces.value?.size ?: "not read"}; apps: ${_apps.value?.size ?: "not read"}; last job: ${_job.value.javaClass.simpleName}",
    )

    private companion object {
        const val SHORT_MS = 8_000L

        /** Unanswered 4/7 requests on one connection before it stops asking. */
        const val MAX_SILENT = 2
        const val FACE_RESULT_MS = 80_000L
        const val APP_RESULT_MS = 120_000L

        /** [requestFaceList] joined a read already under way, begun before the caller asked. */
        const val JOINED = 0L
    }
}
