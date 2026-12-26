package club.touchtech.openmemeband.ui.band

import android.app.Application
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.communityStore
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.features.CommunityStore
import club.touchtech.openmemeband.features.FileJob
import club.touchtech.openmemeband.features.FileStep
import club.touchtech.openmemeband.features.UiText
import club.touchtech.openmemeband.protocol.features.FaceStore
import club.touchtech.openmemeband.protocol.features.StoreInstall
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.json.JSONObject

/** An `omb:install` event for the store page. */
data class StoreInstallEvent(val versionId: String, val state: String, val progress: Float? = null, val error: String? = null) {
    fun json(): String = JSONObject().put("versionId", versionId).put("state", state).apply {
        progress?.let { put("progress", it.toDouble()) }
        error?.let { put("error", it) }
    }.toString()
}

/** What the store page may know about the band, and the installs it asks for. */
class StoreViewModel(application: Application) : BandScreenViewModel(application) {
    private val store = application.communityStore

    val enabled: StateFlow<Boolean> = store.enabled
    val deviceId: String get() = store.deviceId
    val connected: Boolean get() = link.value is LinkState.Connected
    val bandIds: List<String> get() = hub.files.faces.value?.map { it.id }.orEmpty()

    private val linked = link.map { it is LinkState.Connected }.distinctUntilChanged()

    /** The saved band's face build (null when none fits it) and its name (null when no band is saved). */
    fun faceTarget(): Pair<String?, String?> = hub.support.profile.value.let { p -> p?.faceTarget to p?.retailName }

    /** Emits when the connection, the faces on the band or the band itself change. */
    val bandChanges: Flow<Unit> = combine(linked, hub.files.faces, hub.support.profile) { _, _, _ -> }.drop(1)

    // Dropping the oldest when full keeps the newest, so a finished or failed install always gets through.
    private val _installs = MutableSharedFlow<StoreInstallEvent>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val installs: SharedFlow<StoreInstallEvent> = _installs

    private val claimed = AtomicReference<String?>(null)
    private var installing: StoreInstall? = null

    /** A note for after an install, shown once as a snackbar. */
    private val _note = MutableStateFlow<String?>(null)
    val note: StateFlow<String?> = _note.asStateFlow()

    fun noteShown() {
        _note.value = null
    }

    init {
        viewModelScope.launch {
            linked.collect { if (it && hub.files.faces.value == null) hub.files.refresh() }
        }
        viewModelScope.launch { hub.files.job.collect(::track) }
    }

    fun setEnabled(on: Boolean) = store.setEnabled(on)

    /**
     * Accepts the install the page asked for, [json] being its `InstallRequest`, and returns the
     * page's answer: `{"ok":true}` once the install is under way, or why it can't start. Safe to
     * call from any thread; the download and install then run on the main thread's job.
     */
    fun install(json: String): String {
        val app = getApplication<Application>()
        val request = FaceStore.parseInstall(json, CommunityStore.HOST)
        if (request == null) {
            LogBook.w("Store: ignored an install request that didn't check out")
            return answer(app.getString(R.string.store_install_invalid))
        }
        if (!connected) return answer(app.getString(R.string.store_not_connected))
        val (target, device) = faceTarget()
        if (target == null) {
            LogBook.w("Store: no face build is known for this band; refused ${request.build}")
            return answer(app.getString(R.string.store_no_build))
        }
        if (request.build != target) {
            LogBook.w("Store: refused a ${request.build} face for a $target band")
            return answer(app.getString(R.string.store_wrong_build, device))
        }
        // Notes are kept per band, so without the band's address no older version counts as this face.
        val address = (link.value as? LinkState.Connected)?.address
        if (hub.files.busy || !claimed.compareAndSet(null, request.versionId)) return answer(app.getString(R.string.store_busy))
        viewModelScope.launch {
            if (hub.files.busy) {
                claimed.set(null)
                _installs.tryEmit(StoreInstallEvent(request.versionId, FAILED, error = app.getString(R.string.store_busy)))
                return@launch
            }
            hub.files.clearResult()
            installing = request
            // Only older versions this app uploaded to this band as the same store face are removed;
            // any other stays for the user to delete.
            val replaces = if (address == null) emptyList() else request.previousBandIds.filter { store.installedSlug(address, it) == request.slug }
            if (replaces.size < request.previousBandIds.size) LogBook.i("Store update: ${request.previousBandIds.size - replaces.size} older versions weren't installed on this band as this face, so they stay")
            hub.files.installStoreFace(
                bandId = request.bandId,
                replaces = replaces,
                stillFits = { stillFits(request) },
                onInstalled = { id -> address?.let { store.noteInstalled(it, id, request.slug) } },
            ) { progress -> store.download(request, progress) }
        }
        return answer(null)
    }

    /** The same checks as [install], against the band connected once the file is in: why not, or null. */
    private fun stillFits(request: StoreInstall): UiText? {
        if (!connected) return UiText(R.string.store_not_connected)
        val (target, device) = faceTarget()
        return when {
            target == null -> UiText(R.string.store_no_build)
            request.build != target -> UiText(R.string.store_wrong_build, device.orEmpty()).also {
                LogBook.w("Store: the band changed during the download; refused a ${request.build} face for a $target band")
            }
            else -> null
        }
    }

    private fun track(job: FileJob) {
        val request = installing ?: return
        val versionId = request.versionId
        val event = when (job) {
            FileJob.Idle -> return
            is FileJob.Working -> StoreInstallEvent(versionId, if (job.step == FileStep.DOWNLOADING) "downloading" else "sending", job.progress)
            is FileJob.Done -> StoreInstallEvent(versionId, "done")
            is FileJob.Failed -> StoreInstallEvent(versionId, FAILED, error = job.message)
        }
        _installs.tryEmit(event)
        if (job is FileJob.Done) noteOlderVersions(request)
        if (job is FileJob.Done || job is FileJob.Failed) {
            installing = null
            claimed.set(null)
            hub.files.clearResult()
        }
    }

    /**
     * After an update: an older version that stayed on the band (one this app didn't install as this
     * face, or one the band didn't delete) gets a note, so it isn't left there unnoticed.
     */
    private fun noteOlderVersions(request: StoreInstall) {
        val onBand = hub.files.faces.value?.map { it.id }?.toSet() ?: return
        val left = request.previousBandIds.count { it != request.bandId && it in onBand }
        if (left == 0) return
        LogBook.i("Store update: $left older version${if (left == 1) "" else "s"} still on the band")
        _note.value = getApplication<Application>().getString(R.string.store_old_version_kept)
    }

    private companion object {
        const val FAILED = "failed"

        fun answer(error: String?): String = JSONObject().put("ok", error == null).apply { error?.let { put("error", it) } }.toString()
    }
}
