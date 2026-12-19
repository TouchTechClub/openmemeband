package club.touchtech.openmemeband.features

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.annotation.StringRes
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.BandConnection
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.BandApp
import club.touchtech.openmemeband.protocol.features.BandFilesFormat
import club.touchtech.openmemeband.protocol.features.DataUpload
import club.touchtech.openmemeband.protocol.features.FaceEvent
import club.touchtech.openmemeband.protocol.features.FaceListPages
import club.touchtech.openmemeband.protocol.features.FaceStore
import club.touchtech.openmemeband.protocol.features.Incoming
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.update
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

/** Where an install or other face/app action stands, for the card. */
sealed interface FileJob {
    data object Idle : FileJob
    data class Working(val step: String, val progress: Float? = null) : FileJob
    data class Done(val message: String, override val at: Long = SystemClock.elapsedRealtime()) : FileJob, Finished
    data class Failed(val message: String, override val at: Long = SystemClock.elapsedRealtime()) : FileJob, Finished

    /** A result; [at] is when it came in (elapsed realtime), so its card's timer runs from then, not from when it's shown. */
    sealed interface Finished {
        val at: Long
    }

    companion object {
        const val DOWNLOADING = "Downloading"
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
    private val iconUploadBusy: () -> Boolean,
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
    private var running: Job? = null

    /** Joins a face list the band sends in pages; a band that doesn't page passes straight through. */
    private val facePages = FaceListPages()

    /** When the last face-list page came in (elapsed realtime), so a page that never comes can't block new requests. */
    @Volatile private var facePageAt = 0L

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
    val busy: Boolean get() = running?.isActive == true

    private class Stop(message: String) : Exception(message)

    fun refresh() {
        requestFaceList()
        connection.send(QuickApps.listRequest(), "band app list request")
    }

    fun onDisconnected() {
        disconnects++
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
        scope.launch {
            faceSync.withLock {
                if (connection.capabilities.value?.faceEvents == true) askCurrent("faces page opened") else relist()
            }
        }
    }

    fun onBand(event: Incoming) {
        when (event) {
            is Incoming.FaceList -> {
                facePageAt = SystemClock.elapsedRealtime()
                when (val step = facePages.onPage(event)) {
                    is FaceListPages.Step.More -> {
                        LogBook.i("Watch face list continues from ${step.startIndex}")
                        connection.send(Watchfaces.listRequest(step.startIndex), "watch face list request (from ${step.startIndex})")
                        return
                    }
                    is FaceListPages.Step.Done -> {
                        if (step.cut) LogBook.w("Watch face list cut short: the band kept paging")
                        _faces.value = step.faces
                        LogBook.i("Band has ${step.faces.size} watch faces (${step.faces.count { it.canRemove }} removable)")
                        replies.tryEmit(Incoming.FaceList(step.faces))
                        if (!currentAsked) {
                            currentAsked = true
                            onFirstFaceList()
                        }
                        return
                    }
                }
            }
            is Incoming.AppList -> {
                _apps.value = event.apps.sortedBy { it.name.lowercase() }
                LogBook.i("Band has ${event.apps.size} apps (${event.apps.count { it.canRemove }} removable)")
            }
            is Incoming.FaceChanged -> scope.launch { faceSync.withLock { onFaceEvent(event.event) } }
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
        scope.launch { faceSync.withLock { askCurrent("after connecting") } }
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
        // Not read yet on this connection: the list on its way has the change already.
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

    fun setCurrentFace(face: WatchFace) = job("Switching face") {
        val ok = request(Watchfaces.setCurrent(face.id), "set watch face", SHORT_MS) { (it as? Incoming.FaceAnswer)?.takeIf { a -> a.subtype == Watchfaces.SUB_SET } }
        refreshFaces()
        if (ok?.ok != true) throw Stop("The band didn't switch faces")
        "Face set"
    }

    fun deleteFace(face: WatchFace) = job("Deleting face") {
        if (!face.canRemove || face.current) throw Stop("This face can't be deleted")
        val ok = request(Watchfaces.delete(face.id), "delete watch face", SHORT_MS) { (it as? Incoming.FaceAnswer)?.takeIf { a -> a.subtype == Watchfaces.SUB_DELETE } }
        refreshFaces()
        if (ok?.ok != true) throw Stop("The band didn't delete the face")
        previews.deleteFace(face.id)
        "Face deleted"
    }

    fun uninstallApp(app: BandApp) = job("Removing app") {
        if (!app.canRemove) throw Stop("This app comes with the band and can't be removed")
        if (!connection.send(QuickApps.uninstall(app), "uninstall band app")) throw Stop("Not connected")
        // The band often doesn't answer; give it a moment, then check the list.
        withTimeoutOrNull(3_000) { replies.mapNotNull { it as? Incoming.AppChanged }.first() }
        val apps = refreshApps()
        if (apps?.any { it.packageName == app.packageName } == true) throw Stop("The app is still on the band")
        "App removed"
    }

    /** Installs a face file the user picked; [confirm] asks first (see [confirmFace]). */
    fun installFace(uri: Uri, confirm: ConfirmInstall? = null) = job("Reading the file") {
        val data = read(uri)
        confirmFace(data, confirm)
        installFaceData(data).message
    }

    /** Installs a face file that's already in memory, e.g. one opened from another app. */
    fun installFace(data: ByteArray) = job("Reading the file") {
        if (data.isEmpty()) throw Stop("The file is empty")
        if (data.size > BandFilesFormat.MAX_BYTES) throw Stop("The file is too big")
        installFaceData(data).message
    }

    /**
     * Installs a face from the community store. [download] fetches and checks the file, reporting
     * 0–1 progress, inside this job so the card shows it; the file must be the face [bandId]. Once
     * it's in, [stillFits] checks the face build against the band connected then: an error for the
     * card when it no longer fits (null when it does). [onInstalled] gets the face's ID once it's on
     * the band. Once the new face is current, the older versions in [replaces] are deleted from the
     * band, as long as it's still the band the job started with.
     */
    fun installStoreFace(
        bandId: String,
        replaces: Collection<String>,
        stillFits: () -> String?,
        onInstalled: (String) -> Unit,
        download: suspend (onProgress: (Float) -> Unit) -> ByteArray,
    ) = job(FileJob.DOWNLOADING) {
        val session = disconnects
        val data = downloaded(download)
        val fileId = BandFilesFormat.face(data)?.id
        if (fileId != bandId) {
            LogBook.w("Store: the file isn't the face the page asked for (${if (fileId == null) "no face ID" else "another face ID"})")
            throw Stop("The store sent a different face from the one you picked, so it wasn't installed")
        }
        if (disconnects != session || !connection.isReady) throw Stop("The band disconnected during the download. Try again.")
        stillFits()?.let { throw Stop(it) }
        val installed = installFaceData(data)
        onInstalled(installed.id)
        if (replaces.isEmpty()) return@job installed.message
        if (disconnects != session) return@job installed.message
        val faces = refreshFaces() ?: return@job installed.message
        if (faces.none { it.id == installed.id && it.current }) {
            LogBook.i("Store update: the new face isn't current, so the old version stays")
            return@job installed.message
        }
        val old = FaceStore.oldVersionsToRemove(replaces, faces)
        if (old.isEmpty()) return@job installed.message
        _job.value = FileJob.Working("Removing the old version")
        var kept = 0
        for (id in old) {
            val ok = if (disconnects == session) {
                request(Watchfaces.delete(id), "delete old watch face version", SHORT_MS) { (it as? Incoming.FaceAnswer)?.takeIf { a -> a.subtype == Watchfaces.SUB_DELETE } }
            } else {
                null
            }
            if (ok?.ok == true) previews.deleteFace(id) else kept++
        }
        refreshFaces()
        LogBook.i("Store update: removed ${old.size - kept} of ${old.size} old versions")
        if (kept > 0) "${installed.message}. The old version is still on the band; delete it from the list." else "Face updated: ${installed.name}"
    }

    /**
     * Installs a face or an app file that [download] fetches, reporting 0–1 progress, inside this
     * job. A face goes past [confirm] first.
     */
    fun installDownload(confirm: ConfirmInstall? = null, appsAllowed: Boolean = true, download: suspend (onProgress: (Float) -> Unit) -> ByteArray) =
        job(FileJob.DOWNLOADING) { installFaceOrApp(downloaded(download), confirm, appsAllowed) }

    /** Installs a face or an app file opened from another app; [confirm] asks first. */
    fun installFile(uri: Uri, confirm: ConfirmInstall? = null, appsAllowed: Boolean = true) =
        job("Reading the file") { installFaceOrApp(read(uri), confirm, appsAllowed) }

    /** A face, or a band app unless the band can't take them ([appsAllowed] false), after [confirm]. */
    private suspend fun installFaceOrApp(data: ByteArray, confirm: ConfirmInstall?, appsAllowed: Boolean): String = when {
        BandFilesFormat.face(data) != null -> {
            confirmFace(data, confirm)
            installFaceData(data).message
        }
        BandFilesFormat.app(data) != null -> {
            if (!appsAllowed) throw Stop(text(R.string.band_apps_unavailable_title))
            confirmApp(data, confirm)
            installAppData(data)
        }
        else -> throw Stop("This isn't a watch face or band app file")
    }

    private suspend fun downloaded(download: suspend (onProgress: (Float) -> Unit) -> ByteArray): ByteArray = try {
        download { _job.value = FileJob.Working(FileJob.DOWNLOADING, it.coerceIn(0f, 1f)) }
    } catch (e: DownloadException) {
        throw Stop(e.message ?: "The download failed")
    } catch (e: java.io.IOException) {
        LogBook.w("Download failed: ${e.message ?: e.javaClass.simpleName}")
        throw Stop("Couldn't download the file. Check your internet connection and try again.")
    }

    private class Installed(val id: String, val name: String, val message: String)

    /**
     * For a face that isn't from the store: asks [confirm] whether to go on, saying whether the face
     * runs a script, and ends the job quietly on no.
     */
    private suspend fun confirmFace(data: ByteArray, confirm: ConfirmInstall?) {
        if (confirm == null || BandFilesFormat.face(data) == null) return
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

    /** The same for a band app, which always runs code on the band. */
    private suspend fun confirmApp(data: ByteArray, confirm: ConfirmInstall?) {
        if (confirm == null || BandFilesFormat.app(data) == null) return
        LogBook.i("App from outside the store")
        ask(confirm, OutsideFile.APP)
    }

    private suspend fun ask(confirm: ConfirmInstall, file: OutsideFile) {
        _job.value = FileJob.Working("Waiting for your OK")
        if (!confirm(file)) throw Declined()
    }

    /** The user chose not to install; the job ends with no message. */
    private class Declined : Exception()

    private suspend fun installFaceData(input: ByteArray): Installed {
        var data = input
        val file = BandFilesFormat.face(data)
        LogBook.i("Face file: ${data.size} bytes, format ${file?.format ?: "unknown"}, has id ${file?.id != null}, header ${BandFilesFormat.header(data)}")
        if (file == null) throw Stop("This isn't a watch face file the band knows")
        var id = file.id ?: throw Stop("This face file has no face ID (newer format), so it can't be installed yet")
        if (BandFilesFormat.isPlaceholderId(id)) {
            // An all-zero ID would clash with any other face that has one; give this copy its own.
            id = BandFilesFormat.randomId(id.length)
            data = BandFilesFormat.withId(data, id)
            LogBook.i("Face file had a placeholder ID; gave it a new ${id.length}-digit one")
        }
        val name = file.name ?: id

        _job.value = FileJob.Working("Asking the band")
        val prep = request(Watchfaces.prepare(id, data.size), "watch face install request", SHORT_MS) { it as? Incoming.FacePrepared }
            ?: throw Stop("The band didn't answer")
        LogBook.i("Band answered the face install request: status ${prep.status}, can replace ${prep.canReplace}")
        when {
            prep.status == Watchfaces.ALREADY_INSTALLED -> {
                request(Watchfaces.setCurrent(id), "set watch face", SHORT_MS) { it as? Incoming.FaceAnswer }
                refreshFaces()
                withContext(Dispatchers.IO) { previews.saveFace(id, data) }
                return Installed(id, name, "That face was already on the band; it's now the current one")
            }
            prep.status != Watchfaces.OK -> throw Stop(faceStatusText(prep.status, prep.canReplace))
        }

        upload(DataUpload.TYPE_WATCHFACE, data, "watch face")

        _job.value = FileJob.Working("Installing on the band", 0.99f)
        val result = withTimeoutOrNull(FACE_RESULT_MS) { replies.mapNotNull { it as? Incoming.FaceInstalled }.first() }
        LogBook.i("Face install result: ${result?.let { "code ${it.code}, same id ${it.id == id}" } ?: "none within ${FACE_RESULT_MS / 1000} s"}")
        if (result != null && result.code !in 2..3) throw Stop(faceStatusText(result.code, false))
        if (result?.code != 3) request(Watchfaces.setCurrent(id), "set watch face", SHORT_MS) { it as? Incoming.FaceAnswer }
        val faces = refreshFaces()
        if (faces != null && faces.none { it.id == id }) throw Stop("The band didn't keep the face")
        withContext(Dispatchers.IO) { previews.saveFace(id, data) }
        return Installed(id, name, "Face installed: $name")
    }

    /** Installs a band app file the user picked; [confirm] asks first (see [confirmApp]). */
    fun installApp(uri: Uri, confirm: ConfirmInstall? = null) = job("Reading the file") {
        val data = read(uri)
        confirmApp(data, confirm)
        installAppData(data)
    }

    private suspend fun installAppData(data: ByteArray): String {
        val app = BandFilesFormat.app(data) ?: throw Stop("This isn't a band app (.rpk) file")
        LogBook.i("App file: ${data.size} bytes, version code ${app.versionCode}")

        _job.value = FileJob.Working("Asking the band")
        val prep = request(QuickApps.prepare(app.packageName, app.versionCode, data.size), "band app install request", SHORT_MS) { it as? Incoming.AppPrepared }
            ?: throw Stop("The band didn't answer")
        LogBook.i("Band answered the app install request: status ${prep.status}")
        if (prep.status != Watchfaces.OK) throw Stop(appStatusText(prep.status))
        val before = _apps.value?.firstOrNull { it.packageName == app.packageName }

        upload(DataUpload.TYPE_APP, data, "band app")

        _job.value = FileJob.Working("Installing on the band", 0.99f)
        val done = withTimeoutOrNull(APP_RESULT_MS) { replies.mapNotNull { (it as? Incoming.AppChanged)?.takeIf { c -> c.subtype != QuickApps.SUB_UNINSTALL } }.first() }
        LogBook.i(
            "App install result: " + when {
                done == null -> "none within ${APP_RESULT_MS / 1000} s"
                else -> "code ${done.code ?: "none"}, same package ${done.packageName?.let { it == app.packageName } ?: "not given"}"
            },
        )
        val apps = refreshApps()
        val now = apps?.firstOrNull { it.packageName == app.packageName }
        val code = done?.code
        if (code != null && code != QuickApps.INSTALL_OK) {
            // The result code isn't yet confirmed on a Band 10, so a list that plainly shows the new
            // copy wins over it. The same copy as before (or none) means the code stands.
            val replaced = now != null && now.versionCode == app.versionCode && before?.versionCode != app.versionCode
            if (!replaced) throw Stop(appResultText(code))
            LogBook.w("App install result code $code, but the band lists the new version")
        }
        if (apps != null && now == null) throw Stop("The band didn't keep the app")
        withContext(Dispatchers.IO) { previews.saveAppIcon(app.packageName, data) }
        return "App installed: ${app.name}"
    }

    fun clearResult() {
        if (_job.value is FileJob.Done || _job.value is FileJob.Failed) _job.value = FileJob.Idle
    }

    private fun job(first: String, block: suspend () -> String) {
        if (busy) return
        if (!connection.isReady) {
            _job.value = FileJob.Failed("Not connected")
            return
        }
        _job.value = FileJob.Working(first)
        running = scope.launch {
            _job.value = try {
                FileJob.Done(block())
            } catch (_: Declined) {
                LogBook.i("Install cancelled before sending")
                FileJob.Idle
            } catch (e: Stop) {
                FileJob.Failed(e.message ?: "Failed")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                LogBook.w("Face/app job failed", e)
                FileJob.Failed("Failed: ${e.javaClass.simpleName}")
            } finally {
                awaitingUploadAnswer = false
            }
            (_job.value as? FileJob.Failed)?.let { LogBook.w("Face/app job: ${it.message}") }
        }
    }

    private suspend fun read(uri: Uri): ByteArray = withContext(Dispatchers.IO) {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > BandFilesFormat.MAX_BYTES) throw Stop("The file is too big")
            }
            out.toByteArray()
        } ?: throw Stop("Couldn't open the file")
    }.also { if (it.isEmpty()) throw Stop("The file is empty") }

    /** Sends [bytes] and waits up to [timeoutMs] for the first reply [pick] accepts. */
    private suspend fun <T> request(bytes: ByteArray, label: String, timeoutMs: Long, pick: (Incoming) -> T?): T? =
        request({ connection.send(bytes, label) }, timeoutMs, pick)

    /** Runs [send] and waits up to [timeoutMs] for the first reply [pick] accepts; [send] returns false when not connected. */
    private suspend fun <T> request(send: () -> Boolean, timeoutMs: Long, pick: (Incoming) -> T?): T? = coroutineScope {
        val answer = async(start = CoroutineStart.UNDISPATCHED) { withTimeoutOrNull(timeoutMs) { replies.mapNotNull(pick).first() } }
        if (!send()) {
            answer.cancel()
            throw Stop("Not connected")
        }
        answer.await()
    }

    /**
     * Asks for the face list from the start, unless a paged list is already coming in: its
     * result answers this request too. False when not connected.
     */
    private fun requestFaceList(): Boolean {
        if (facePages.inProgress) {
            if (SystemClock.elapsedRealtime() - facePageAt < SHORT_MS) return true
            LogBook.w("Watch face list: the next page never came; starting over")
            facePages.reset()
        }
        return connection.send(Watchfaces.listRequest(), "watch face list request")
    }

    private suspend fun refreshFaces(): List<WatchFace>? =
        request(::requestFaceList, SHORT_MS) { (it as? Incoming.FaceList)?.faces }

    private suspend fun refreshApps(): List<BandApp>? =
        request(QuickApps.listRequest(), "band app list request", SHORT_MS) { (it as? Incoming.AppList)?.apps }

    private suspend fun upload(type: Int, data: ByteArray, what: String) {
        // Let an icon upload that's already waiting finish first.
        var waited = 0
        while (iconUploadBusy() && waited < 10_000) {
            delay(200)
            waited += 200
        }
        _job.value = FileJob.Working("Starting the upload")
        bandCancelled = false
        awaitingUploadAnswer = true
        val md5 = DataUpload.md5(data)
        val ack = request(DataUpload.request(type, data), "$what upload request (${data.size} bytes)", SHORT_MS) { (it as? Incoming.UploadAnswer)?.ack }
            ?: throw Stop("The band didn't answer the upload")
        LogBook.i("Band answered the $what upload: errno ${ack.errno}, resume ${ack.resumePosition}, chunk ${ack.chunkSize}")
        if (ack.errno != 0) throw Stop("The band refused the upload (error ${ack.errno})")
        if (ack.md5 != null && !ack.md5.contentEquals(md5)) throw Stop("The band answered a different upload")
        if (ack.resumePosition > 0) throw Stop("The band wanted to resume an earlier upload; try again in a minute")

        val parts = DataUpload.parts(type, data, 0, ack.chunkSize)
        val done = CompletableDeferred<String?>()
        _job.value = FileJob.Working("Sending", 0f)
        val started = connection.sendBulkPaced(
            parts,
            what,
            cancelled = { bandCancelled },
            onProgress = { sent, total -> _job.value = FileJob.Working("Sending", sent.toFloat() / total * 0.98f) },
            onDone = { done.complete(it) },
        )
        if (!started) throw Stop("Not connected")
        done.await()?.let { throw Stop("Sending stopped: $it") }
    }

    /**
     * What a refusal code from the band means (spec §1.6), for a face. [canReplace] is the band
     * saying it could make room by replacing a face, so storage is the problem.
     */
    private fun faceStatusText(code: Int, canReplace: Boolean): String = when (code) {
        Watchfaces.NO_SPACE -> text(if (canReplace) R.string.band_face_no_space_replace else R.string.band_face_no_space)
        Watchfaces.TOO_MANY -> text(R.string.band_face_too_many)
        Watchfaces.DOWNGRADE -> text(R.string.band_face_downgrade)
        Watchfaces.FAILED -> text(R.string.band_face_failed)
        else -> sharedStatusText(code) ?: if (canReplace) text(R.string.band_face_no_space_replace) else text(R.string.band_face_code, code)
    }

    /** The same codes for a quick app's 20/1 answer. */
    private fun appStatusText(code: Int): String = when (code) {
        Watchfaces.NO_SPACE -> text(R.string.band_app_no_space)
        Watchfaces.DOWNGRADE -> text(R.string.band_app_downgrade)
        Watchfaces.FAILED -> text(R.string.band_app_failed)
        else -> sharedStatusText(code) ?: text(R.string.band_app_code, code)
    }

    private fun sharedStatusText(code: Int): String? = when (code) {
        Watchfaces.BUSY -> text(R.string.band_install_busy)
        Watchfaces.LOW_BATTERY -> text(R.string.band_install_low_battery)
        Watchfaces.NOT_SUPPORTED -> text(R.string.band_install_not_supported)
        Watchfaces.NETWORK_ERROR -> text(R.string.band_install_network)
        Watchfaces.TOO_HOT -> text(R.string.band_install_too_hot)
        Watchfaces.TOO_COLD -> text(R.string.band_install_too_cold)
        else -> null
    }

    /** A quick app's 20/2 result code, when it isn't success. */
    private fun appResultText(code: Int): String = when (code) {
        QuickApps.INSTALL_SIGNATURE_FAILED -> text(R.string.band_app_signature_failed)
        QuickApps.INSTALL_FAILED -> text(R.string.band_app_failed)
        else -> text(R.string.band_app_result_code, code)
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
    }
}
