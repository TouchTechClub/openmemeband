package club.touchtech.openmemeband.ui.band

import android.app.Application
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.communityStore
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features.CatalogState
import club.touchtech.openmemeband.features.FileJob
import club.touchtech.openmemeband.features.Picture
import club.touchtech.openmemeband.protocol.features.FaceStore
import club.touchtech.openmemeband.protocol.features.StoreFace
import club.touchtech.openmemeband.protocol.features.StoreReportReason
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** The Community faces screens: the store's catalogue, matched against the faces on the band. */
class CommunityViewModel(application: Application) : BandScreenViewModel(application) {
    private val store = application.communityStore

    val enabled: StateFlow<Boolean> = store.enabled
    val catalog: StateFlow<CatalogState> = store.catalog
    val job: StateFlow<FileJob> = hub.files.job

    /** IDs of the faces on the band, or null until the list has been read on this connection. */
    val onBand: StateFlow<Set<String>?> = hub.files.faces.map { faces -> faces?.map { it.id }?.toSet() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), hub.files.faces.value?.map { it.id }?.toSet())

    /** The name of the face being installed, for the progress card; kept only in memory. */
    private val _fileName = MutableStateFlow<String?>(null)
    val fileName: StateFlow<String?> = _fileName.asStateFlow()

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    private val _tag = MutableStateFlow<String?>(null)
    val tag: StateFlow<String?> = _tag.asStateFlow()

    /** The catalogue's faces, featured first then newest, narrowed by the search and tag. */
    val visible: StateFlow<List<StoreFace>> = combine(catalog, _query, _tag) { c, q, t ->
        FaceStore.sorted(c.catalog?.faces.orEmpty()).filter { FaceStore.matches(it, q, t) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val tags: StateFlow<List<String>> = catalog.map { FaceStore.topTags(it.catalog?.faces.orEmpty()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        store.refresh()
        if (hub.files.faces.value == null && manager.link.value is LinkState.Connected) hub.files.refresh()
    }

    fun setEnabled(on: Boolean) = store.setEnabled(on)
    fun refresh() = store.refresh(force = true)
    fun setQuery(q: String) {
        _query.value = q
    }

    fun setTag(t: String?) {
        _tag.value = t
    }

    fun face(slug: String): StoreFace? = catalog.value.catalog?.faces?.firstOrNull { it.slug == slug }

    /** Downloads [face], checks it, installs it, and deletes the older version it replaces. */
    fun install(face: StoreFace) {
        if (job.value is FileJob.Working) return
        _fileName.value = face.name
        hub.files.installStoreFace(face.previousBandIds) { progress -> store.downloadFace(face, progress) }
    }

    fun clearResult() {
        hub.files.clearResult()
        _fileName.value = null
    }

    fun report(face: StoreFace, reason: StoreReportReason, note: String) {
        viewModelScope.launch {
            say(if (store.report(face.versionId, reason, note)) R.string.store_report_sent else R.string.store_report_failed)
        }
    }

    /** A store preview from the phone's cache (downloaded on first use); null when it can't be had. */
    suspend fun preview(url: String): Picture? = store.preview(url)?.let { Picture(it, version = 0L) }
}
