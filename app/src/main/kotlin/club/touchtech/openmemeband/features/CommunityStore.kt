package club.touchtech.openmemeband.features

import android.content.Context
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.BandFilesFormat
import club.touchtech.openmemeband.protocol.features.FaceStore
import club.touchtech.openmemeband.protocol.features.StoreCatalog
import club.touchtech.openmemeband.protocol.features.StoreFace
import club.touchtech.openmemeband.protocol.features.StoreReportReason
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** A store download that can't be used; [message] is for the install card. */
class StoreDownloadException(message: String) : Exception(message)

/** The catalogue as the Community screen sees it. [catalog] may be a saved copy while [loading] or after [failed]. */
data class CatalogState(val catalog: StoreCatalog? = null, val loading: Boolean = false, val failed: Boolean = false)

/**
 * The community face store (docs/community-store.md). Off until the user turns it on. It only makes
 * anonymous GETs for the catalogue, previews and face files, plus a report the user sends; no IDs
 * or account details go with them.
 */
class CommunityStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val dir = File(context.cacheDir, "store")
    private val imageDir = File(dir, "previews")
    private val indexFile = File(dir, "index.json")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _enabled = MutableStateFlow(prefs.getBoolean(K_ENABLED, false))
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val _catalog = MutableStateFlow(CatalogState())
    val catalog: StateFlow<CatalogState> = _catalog.asStateFlow()

    private var fetch: Job? = null
    private var fetchedAt = 0L
    private val imageLocks = ConcurrentHashMap<String, Mutex>()

    fun setEnabled(on: Boolean) {
        prefs.edit().putBoolean(K_ENABLED, on).apply()
        _enabled.value = on
        if (on) {
            refresh(force = true)
        } else {
            // Nothing from the store stays on the phone once it's off.
            fetch?.cancel()
            fetchedAt = 0L
            _catalog.value = CatalogState()
            scope.launch { dir.deleteRecursively() }
        }
    }

    /** Fetches the catalogue, unless it was fetched in the last few minutes and [force] is false. */
    fun refresh(force: Boolean = false) {
        if (!_enabled.value || fetch?.isActive == true) return
        if (!force && _catalog.value.catalog != null && System.currentTimeMillis() - fetchedAt < FRESH_MS) return
        fetch = scope.launch {
            if (_catalog.value.catalog == null) {
                runCatching { FaceStore.parseIndex(indexFile.readText()) }.getOrNull()?.let { saved -> _catalog.update { it.copy(catalog = saved) } }
            }
            _catalog.update { it.copy(loading = true, failed = false) }
            val fresh = runCatching {
                val text = get(INDEX_URL).use { it.inputStream.readCapped(INDEX_MAX) }.toString(Charsets.UTF_8)
                FaceStore.parseIndex(text)?.also {
                    dir.mkdirs()
                    indexFile.writeText(text)
                } ?: error("not a catalogue this app reads")
            }.onFailure { LogBook.w("Couldn't load the community store: ${it.message ?: it.javaClass.simpleName}") }.getOrNull()
            if (fresh != null) {
                fetchedAt = System.currentTimeMillis()
                LogBook.i("Community store: ${fresh.faces.size} faces")
            }
            _catalog.update { CatalogState(fresh ?: it.catalog, loading = false, failed = fresh == null) }
        }
    }

    /** The picture at [url], from the cache or downloaded into it; null when it can't be had. */
    suspend fun preview(url: String): File? = withContext(Dispatchers.IO) {
        if (!_enabled.value || !url.startsWith("https://")) return@withContext null
        val file = File(imageDir, sha256Hex(url.toByteArray()).take(32) + ".png")
        if (file.isFile) return@withContext file
        imageLocks.getOrPut(url) { Mutex() }.withLock {
            if (file.isFile) return@withLock file
            runCatching {
                val bytes = get(url).use { it.inputStream.readCapped(PREVIEW_MAX) }
                imageDir.mkdirs()
                val part = File(imageDir, file.name + ".part")
                part.writeBytes(bytes)
                part.renameTo(file)
                file
            }.onFailure { LogBook.w("Couldn't load a store preview: ${it.message ?: it.javaClass.simpleName}") }.getOrNull()
        }
    }

    /**
     * Downloads [face]'s file and checks it against the catalogue's SHA-256 and size. Throws
     * [StoreDownloadException] for a bad file and [IOException] when the network fails.
     */
    suspend fun downloadFace(face: StoreFace, onProgress: (Float) -> Unit): ByteArray = withContext(Dispatchers.IO) {
        if (!_enabled.value) throw StoreDownloadException("The community store is turned off")
        val bytes = get(face.file).use { conn ->
            val total = face.size
            val out = ByteArrayOutputStream(total.toInt().coerceAtMost(BandFilesFormat.MAX_BYTES))
            val buf = ByteArray(1 shl 16)
            val input = conn.inputStream
            var shown = -1
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > total) throw StoreDownloadException("The download is bigger than the store said")
                val percent = (out.size() * 100L / total).toInt()
                if (percent != shown) {
                    shown = percent
                    onProgress(out.size().toFloat() / total)
                }
            }
            out.toByteArray()
        }
        if (bytes.size.toLong() != face.size || sha256Hex(bytes) != face.sha256) {
            LogBook.w("Store face ${face.slug}: got ${bytes.size} bytes, expected ${face.size}; hash mismatch")
            throw StoreDownloadException("The download didn't match the store's checksum. Try again.")
        }
        bytes
    }

    /** Sends a report about [versionId]; false when it didn't go through. */
    suspend fun report(versionId: String, reason: StoreReportReason, note: String?): Boolean = withContext(Dispatchers.IO) {
        if (!_enabled.value) return@withContext false
        runCatching {
            val conn = URL(REPORTS_URL).openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = 15_000
                conn.readTimeout = 30_000
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.setRequestProperty("User-Agent", USER_AGENT)
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(FaceStore.reportBody(versionId, reason, note).toByteArray()) }
                conn.responseCode in 200..299
            } finally {
                conn.disconnect()
            }
        }.onFailure { LogBook.w("Couldn't send a store report: ${it.message ?: it.javaClass.simpleName}") }.getOrDefault(false)
    }

    private fun get(url: String): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 30_000
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", USER_AGENT)
        val code = conn.responseCode
        if (code != 200) {
            conn.disconnect()
            throw IOException("HTTP $code")
        }
        return conn
    }

    private inline fun <T> HttpURLConnection.use(block: (HttpURLConnection) -> T): T = try {
        block(this)
    } finally {
        disconnect()
    }

    private fun InputStream.readCapped(max: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(1 shl 14)
        while (true) {
            val n = read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > max) throw IOException("too big")
        }
        return out.toByteArray()
    }

    companion object {
        /** The store's API (docs/community-store.md §4). */
        const val BASE_URL = "https://store.omb.touchtech.club"
        const val HOST = "store.omb.touchtech.club"
        private const val INDEX_URL = "$BASE_URL/v1/index"
        private const val REPORTS_URL = "$BASE_URL/v1/reports"
        private const val USER_AGENT = "OpenMemeBand"
        private const val PREFS = "community_store"
        private const val K_ENABLED = "enabled"
        private const val FRESH_MS = 5 * 60_000L
        private const val INDEX_MAX = 8 * 1024 * 1024
        private const val PREVIEW_MAX = 4 * 1024 * 1024

        fun sha256Hex(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
