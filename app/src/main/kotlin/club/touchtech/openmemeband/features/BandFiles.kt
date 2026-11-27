package club.touchtech.openmemeband.features

import android.content.Context
import android.net.Uri
import club.touchtech.openmemeband.data.BandConnection
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.BandApp
import club.touchtech.openmemeband.protocol.features.BandFilesFormat
import club.touchtech.openmemeband.protocol.features.DataUpload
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Where an install or other face/app action stands, for the card. */
sealed interface FileJob {
    data object Idle : FileJob
    data class Working(val step: String, val progress: Float? = null) : FileJob
    data class Done(val message: String) : FileJob
    data class Failed(val message: String) : FileJob
}

/** How taking a preview from a picked face file went. */
enum class PreviewFromFile { ADDED, WRONG_FACE, NO_PREVIEW, NOT_A_FACE, UNREADABLE }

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

    @Volatile private var bandCancelled = false

    /** True between our 22/0 request and the band's answer, so the answer comes here and not to the icons. */
    @Volatile var awaitingUploadAnswer = false
        private set

    /** A face or app upload is under way; icon uploads wait. */
    val busy: Boolean get() = running?.isActive == true

    private class Stop(message: String) : Exception(message)

    fun refresh() {
        connection.send(Watchfaces.listRequest(), "watch face list request")
        connection.send(QuickApps.listRequest(), "band app list request")
    }

    fun onDisconnected() {
        _faces.value = null
        _apps.value = null
    }

    fun onBand(event: Incoming) {
        when (event) {
            is Incoming.FaceList -> {
                _faces.value = event.faces
                LogBook.i("Band has ${event.faces.size} watch faces (${event.faces.count { it.canRemove }} removable)")
            }
            is Incoming.AppList -> {
                _apps.value = event.apps.sortedBy { it.name.lowercase() }
                LogBook.i("Band has ${event.apps.size} apps (${event.apps.count { it.canRemove }} removable)")
            }
            is Incoming.UploadAnswer -> awaitingUploadAnswer = false
            Incoming.UploadCancelled -> {
                bandCancelled = true
                LogBook.w("Band cancelled the upload")
            }
            else -> Unit
        }
        replies.tryEmit(event)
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
        val result = withTimeoutOrNull(RESULT_MS) { replies.mapNotNull { it as? Incoming.FaceInstalled }.first() }
        LogBook.i("Face install result: ${result?.let { "code ${it.code}, same id ${it.id == id}" } ?: "none within ${RESULT_MS / 1000} s"}")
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

        _job.value = FileJob.Working("Asking the band")
        val prep = request(QuickApps.prepare(app.packageName, app.versionCode, data.size), "band app install request", SHORT_MS) { it as? Incoming.AppPrepared }
            ?: throw Stop("The band didn't answer")
        LogBook.i("Band answered the app install request: status ${prep.status}")
        if (prep.status != 0) throw Stop("The band said no (code ${prep.status}). It may be busy or out of space.")

        upload(DataUpload.TYPE_APP, data, "band app")

        _job.value = FileJob.Working("Installing on the band", 0.99f)
        val done = withTimeoutOrNull(RESULT_MS) { replies.mapNotNull { (it as? Incoming.AppChanged)?.takeIf { c -> c.subtype != QuickApps.SUB_UNINSTALL } }.first() }
        LogBook.i("App install result: ${if (done != null) "installed notice" else "none within ${RESULT_MS / 1000} s"}")
        val apps = refreshApps()
        if (apps != null && apps.none { it.packageName == app.packageName }) throw Stop("The band didn't keep the app")
        withContext(Dispatchers.IO) { previews.saveAppIcon(app.packageName, data) }
        "App installed: ${app.name}"
    }

    /**
     * Takes the preview from a face file the user picked for [face], which is already on the band.
     * Sends nothing to the band. The file must carry the same face ID; a file with a placeholder ID
     * (we gave its installed copy a fresh one) is accepted when its name matches the band's.
     */
    suspend fun addPreviewFromFile(face: WatchFace, uri: Uri): PreviewFromFile = withContext(Dispatchers.IO) {
        val data = try {
            read(uri)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            return@withContext PreviewFromFile.UNREADABLE
        }
        val file = BandFilesFormat.face(data)
        val id = file?.id
        val name = file?.name?.trim().orEmpty()
        val result = when {
            file == null -> PreviewFromFile.NOT_A_FACE
            id != face.id && !(id != null && BandFilesFormat.isPlaceholderId(id) && name.isNotEmpty() && name == face.name.trim()) -> PreviewFromFile.WRONG_FACE
            previews.saveFace(face.id, data) -> PreviewFromFile.ADDED
            else -> PreviewFromFile.NO_PREVIEW
        }
        LogBook.i("Preview from a face file: $result")
        result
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
    private suspend fun <T> request(bytes: ByteArray, label: String, timeoutMs: Long, pick: (Incoming) -> T?): T? = coroutineScope {
        val answer = async(start = CoroutineStart.UNDISPATCHED) { withTimeoutOrNull(timeoutMs) { replies.mapNotNull(pick).first() } }
        if (!connection.send(bytes, label)) {
            answer.cancel()
            throw Stop("Not connected")
        }
        answer.await()
    }

    private suspend fun refreshFaces(): List<WatchFace>? =
        request(Watchfaces.listRequest(), "watch face list request", SHORT_MS) { (it as? Incoming.FaceList)?.faces }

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

    private fun faceStatusText(code: Int, canReplace: Boolean): String = when (code) {
        Watchfaces.BUSY -> "The band is busy; try again in a moment"
        Watchfaces.NO_SPACE -> if (canReplace) "Not enough room on the band. Delete a face and try again." else "Not enough room on the band. Delete some faces and try again."
        Watchfaces.LOW_BATTERY -> "The band's battery is too low"
        Watchfaces.TOO_MANY -> "The band can't hold more faces. Delete one first."
        else -> if (canReplace) "Not enough room on the band. Delete a face and try again." else "The band couldn't install the face (code $code)"
    }

    fun report(): List<String> = listOf(
        "Watch faces: ${_faces.value?.size ?: "not read"}; apps: ${_apps.value?.size ?: "not read"}; last job: ${_job.value.javaClass.simpleName}",
    )

    private companion object {
        const val SHORT_MS = 8_000L
        const val RESULT_MS = 80_000L
    }
}
