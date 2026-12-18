package club.touchtech.openmemeband.features

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.annotation.StringRes
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.BandConnection
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.AppFile
import club.touchtech.openmemeband.protocol.features.BandApp
import club.touchtech.openmemeband.protocol.features.BandFilesFormat
import club.touchtech.openmemeband.protocol.features.DataUpload
import club.touchtech.openmemeband.protocol.features.FaceEdit
import club.touchtech.openmemeband.protocol.features.FaceEditChoices
import club.touchtech.openmemeband.protocol.features.FaceEditResult
import club.touchtech.openmemeband.protocol.features.FaceEvent
import club.touchtech.openmemeband.protocol.features.FaceListPages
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
    /** The experimental "Resumable uploads" setting: resume a stopped upload and send big files in rounds. */
    private val resumableUploads: () -> Boolean = { false },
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

    /**
     * Sends one change to face [face] (4/11, spec §1.10), after the user tapped for it. Not yet
     * confirmed on hardware, so it reads the face again first and checks [edit] against that fresh
     * report and the face file's map ([FaceEditChoices]): the band only gets a style, colour or
     * widget it already reported or listed for this face. Then it waits for the answer, reads the
     * face once more and says what happened. Request, answer and the face before and after go to
     * the log.
     */
    fun editFace(face: WatchFace, edit: FaceEdit) = job(text(R.string.fe_step_checking)) {
        val map = previews.edits.maps.value[face.id] ?: throw Stop(text(R.string.fe_no_map))
        val before = readFace(face.id) ?: throw Stop(text(R.string.fe_face_unread))
        LogBook.i("Face before the edit: ${editState(before)}")
        val choices = FaceEditChoices.of(before, map)
        choices.problem(edit)?.let {
            LogBook.w("Face edit not sent: $it (notes: ${choices.notes.joinToString("; ").ifEmpty { "none" }})")
            throw Stop(text(R.string.fe_changed_on_band))
        }
        val bytes = choices.request(edit)
        LogBook.i("Face edit request (4/11): ${choices.describe(edit)}")

        _job.value = FileJob.Working(text(R.string.fe_step_sending))
        val answer = request(bytes, "face edit request", EDIT_MS) { it as? Incoming.FaceEdited }
        LogBook.i(
            "Face edit answer: " + when (answer) {
                null -> "none within ${EDIT_MS / 1000} s"
                else -> "code ${FaceEditResult.name(answer.code)}, id " + when (answer.id) {
                    null -> "not given"
                    face.id -> "same"
                    else -> "different"
                }
            },
        )

        _job.value = FileJob.Working(text(R.string.fe_step_reading))
        val after = readFace(face.id)
        LogBook.i("Face after the edit: ${after?.let(::editState) ?: "couldn't read it"}")
        val applied = after?.let { applied(it, edit) }
        if (after != null) LogBook.i("Face edit check: the face ${if (applied == true) "shows" else "doesn't show"} the change")
        val code = answer?.code
        when (code) {
            FaceEditResult.SUCCESS -> if (applied == false) text(R.string.fe_done_unseen) else text(R.string.fe_done)
            FaceEditResult.SUCCESS_LOW_STORAGE -> text(R.string.fe_done_low_storage)
            FaceEditResult.FAILED_LOW_STORAGE -> throw Stop(text(R.string.fe_failed_low_storage))
            FaceEditResult.INVALID_PARAM -> throw Stop(text(R.string.fe_failed_invalid))
            FaceEditResult.FAILED -> throw Stop(text(R.string.fe_failed))
            null -> when {
                applied == true -> text(R.string.fe_done_no_answer)
                answer == null -> throw Stop(text(R.string.fe_no_answer))
                else -> throw Stop(text(R.string.fe_unclear))
            }
            else -> throw Stop(text(R.string.fe_failed_code, code))
        }
    }

    /**
     * The edit sheet for [id] opened: read that face again (4/14, or the list), so the sheet shows
     * the band's latest style and slots. A read only, never repeated on its own.
     */
    fun onEditOpen(id: String) {
        if (!connection.isReady || busy) return
        scope.launch {
            faceSync.withLock {
                try {
                    readFace(id)
                } catch (_: Stop) {
                    // Not connected any more.
                }
            }
        }
    }

    /**
     * The face as the band has it now: 4/14, or the whole list when 4/14 gets no answer. The list
     * is updated with it. Null when the band has no such face or doesn't answer.
     */
    private suspend fun readFace(id: String): WatchFace? {
        askFace(id)?.let { face ->
            putFace(face)
            return face
        }
        return refreshFaces()?.firstOrNull { it.id == id }
    }

    /** What the band reports about editing [face], for the log: style names and IDs only. */
    private fun editState(face: WatchFace): String =
        "face ${face.id}, current ${face.current}, canEdit ${face.canEdit}, style ${face.style?.let { "\"$it\"" } ?: "none"}, " +
            "styleColorIndex ${face.styleColorIndex ?: "none"}, slots [" + face.slots.joinToString(", ") { "${it.slotId}=${it.widgetId}" + (it.posIndex?.let { p -> " @$p" } ?: "") } + "]"

    private fun applied(face: WatchFace, edit: FaceEdit): Boolean = when (edit) {
        is FaceEdit.Style -> face.style == edit.name
        is FaceEdit.StyleColour -> face.styleColorIndex == edit.index
        is FaceEdit.Slots -> edit.items.all { item -> face.slots.any { it.slotId == item.slotId && it.widgetId == item.widgetId } }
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

    fun installFace(uri: Uri) = job("Reading the file") {
        var data = read(uri)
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

        _job.value = FileJob.Working("Asking the band")
        val prep = request(Watchfaces.prepare(id, data.size), "watch face install request", SHORT_MS) { it as? Incoming.FacePrepared }
            ?: throw Stop("The band didn't answer")
        LogBook.i("Band answered the face install request: status ${prep.status}, can replace ${prep.canReplace}")
        when {
            prep.status == Watchfaces.ALREADY_INSTALLED -> {
                request(Watchfaces.setCurrent(id), "set watch face", SHORT_MS) { it as? Incoming.FaceAnswer }
                refreshFaces()
                withContext(Dispatchers.IO) { previews.saveFace(id, data) }
                return@job "That face was already on the band; it's now the current one"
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
        "Face installed: ${file.name ?: id}"
    }

    fun installApp(uri: Uri) = job("Reading the file") {
        val data = read(uri)
        val app = BandFilesFormat.app(data) ?: throw Stop("This isn't a band app (.rpk) file")
        LogBook.i("App file: ${data.size} bytes, version code ${app.versionCode}")

        prepareApp(app, data)
        val before = _apps.value?.firstOrNull { it.packageName == app.packageName }

        upload(DataUpload.TYPE_APP, data, "band app")

        awaitAppInstalled(app, data, before)
    }

    /**
     * Checks that the band resumes a stopped upload, before the "Resumable uploads" setting is
     * trusted (not yet confirmed on hardware). Reinstalls [bundled], one of the band apps that come
     * with this app: sends about half of it and stops, then installs it again and expects the band to
     * ask only for the rest. Whatever happens the second go sends the whole remainder, so the app
     * ends up installed as normal.
     */
    fun testResume(bundled: BundledApp) = job(text(R.string.resume_test_step_reading)) {
        val data = withContext(Dispatchers.IO) { context.assets.open(bundled.asset).use { it.readBytes() } }
        val app = bundled.manifest
        LogBook.i("Resume test: ${app.packageName} version code ${app.versionCode}, ${data.size} bytes")
        val before = _apps.value?.firstOrNull { it.packageName == app.packageName }

        prepareApp(app, data)
        val first = upload(DataUpload.TYPE_APP, data, "band app (resume test, first half)", resume = true, stopAt = 0.5f)
        LogBook.i("Resume test: stopped after ${first.sent} of ${data.size} bytes (started from ${first.from})")

        _job.value = FileJob.Working(text(R.string.resume_test_step_pause))
        val meanwhile = withTimeoutOrNull(RESUME_PAUSE_MS) {
            replies.mapNotNull { e -> e.takeIf { it is Incoming.UploadCancelled || it is Incoming.AppChanged } }.first()
        }
        LogBook.i("Resume test: while stopped the band sent ${meanwhile?.let { it::class.simpleName } ?: "nothing"}")

        // The band may still be holding the stopped upload for a moment.
        prepareApp(app, data, busyRetries = 3)
        val kept = first.from + first.sent
        val second = upload(DataUpload.TYPE_APP, data, "band app (resume test, rest)", resume = true, resumeAtMost = kept)
        LogBook.i("Resume test: the band asked to resume from ${second.from} (we had sent up to $kept)")
        val installed = awaitAppInstalled(app, data, before)
        LogBook.i("Resume test: $installed")
        if (second.from == 0) throw Stop(text(R.string.resume_test_started_over))
        text(R.string.resume_test_passed, kb(second.from), kb(data.size))
    }

    /**
     * Sends the 20/1 install request for [app] and stops unless the band says go. A busy answer is
     * asked again up to [busyRetries] times, 2 s apart.
     */
    private suspend fun prepareApp(app: AppFile, data: ByteArray, busyRetries: Int = 0) {
        _job.value = FileJob.Working("Asking the band")
        var tries = 0
        while (true) {
            val prep = request(QuickApps.prepare(app.packageName, app.versionCode, data.size), "band app install request", SHORT_MS) { it as? Incoming.AppPrepared }
                ?: throw Stop("The band didn't answer")
            LogBook.i("Band answered the app install request: status ${prep.status}")
            if (prep.status == Watchfaces.OK) return
            if (prep.status != Watchfaces.BUSY || tries++ >= busyRetries) throw Stop(appStatusText(prep.status))
            delay(2_000)
        }
    }

    /** After the upload: waits for the band's install result and checks the app list. [before] is the copy that was there. */
    private suspend fun awaitAppInstalled(app: AppFile, data: ByteArray, before: BandApp?): String {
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

    /** Where an upload started ([from], the band's resume point) and how many file bytes went this time. */
    private class Sent(val from: Int, val sent: Int)

    /**
     * Sends [data] over the 22/0 upload. With [resume] (the experimental setting, off by default)
     * a band that already has the start of this file gets only the rest, and files over 10 MiB go
     * in rounds; off, an upload the band wants to resume is refused as before. [stopAt] (resume
     * test only) stops after that share of the parts; [resumeAtMost] refuses a resume point past
     * what we know we sent.
     */
    private suspend fun upload(
        type: Int,
        data: ByteArray,
        what: String,
        resume: Boolean = resumableUploads(),
        stopAt: Float? = null,
        resumeAtMost: Int = data.size - 1,
    ): Sent {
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
        val from = when {
            ack.resumePosition <= 0 -> 0
            !resume -> throw Stop("The band wanted to resume an earlier upload; try again in a minute")
            ack.resumePosition > resumeAtMost -> throw Stop(text(R.string.upload_resume_bad_point, ack.resumePosition, data.size))
            else -> ack.resumePosition.also { LogBook.i("Resuming the $what upload from byte $it of ${data.size}") }
        }

        val parts = DataUpload.parts(type, data, from, ack.chunkSize, if (resume) DataUpload.ROUND_BYTES else 0)
        val sending = stopAt?.let { share ->
            if (parts.size < 2) throw Stop(text(R.string.resume_test_too_small))
            parts.subList(0, (parts.size * share).toInt().coerceIn(1, parts.size - 1))
        } ?: parts
        if (resume && data.size - from > DataUpload.ROUND_BYTES) LogBook.i("Sending the $what in rounds of ${DataUpload.ROUND_BYTES / (1024 * 1024)} MiB")
        // Progress counts the bytes the band already had.
        val already = from.toFloat() / data.size
        val done = CompletableDeferred<String?>()
        _job.value = FileJob.Working("Sending", already * 0.98f)
        val started = connection.sendBulkPaced(
            sending,
            what,
            cancelled = { bandCancelled },
            onProgress = { sent, _ -> _job.value = FileJob.Working("Sending", (already + (1 - already) * sent.toFloat() / parts.size) * 0.98f) },
            onDone = { done.complete(it) },
        )
        if (!started) throw Stop("Not connected")
        done.await()?.let { throw Stop(if (resume) text(R.string.upload_stopped_resumable, it) else "Sending stopped: $it") }
        val blobBytes = sending.sumOf { it.size - 4 }
        return Sent(from, (blobBytes - DataUpload.HEADER_BYTES).coerceIn(0, data.size - from))
    }

    private fun kb(bytes: Int): String = "%.1f".format(java.util.Locale.ROOT, bytes / 1024f)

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

        /** How long to wait for the band's answer to a face edit. */
        const val EDIT_MS = 10_000L

        /** Unanswered 4/7 requests on one connection before it stops asking. */
        const val MAX_SILENT = 2
        const val FACE_RESULT_MS = 80_000L
        const val APP_RESULT_MS = 120_000L

        /** How long the resume test waits between stopping and starting again. */
        const val RESUME_PAUSE_MS = 3_000L
    }
}
