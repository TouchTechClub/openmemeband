package club.touchtech.openmemeband.features

import android.content.Context
import android.util.AtomicFile
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.BandApp
import club.touchtech.openmemeband.protocol.features.BandCode
import club.touchtech.openmemeband.protocol.features.BandCodes
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

/** A code kept for the band: its text and kind (a zxing format name), and the name shown for it. */
data class SavedCode(val id: String, val name: String, val text: String, val format: String, val rev: Int = 1) {
    /** The band's picture of it; null if it no longer fits (never expected for a saved code). */
    val band: BandCode? by lazy { CodeImages.encode(text, format).getOrNull() }
}

/**
 * The codes for the QR codes band app (bandapp/qr). They're kept here in app storage, and the band
 * app keeps its own copy so they show with the phone away. Each time the app starts it says hello;
 * we send the list (ids, names, revisions) and it asks for the codes it lacks (bandapp/README.md).
 *
 * Code texts and names are never logged: logs say how many.
 */
class QrCodes(context: Context, private val link: BandAppLink, private val scope: CoroutineScope) : BandAppLink.Handler {
    private val file = AtomicFile(File(context.filesDir, "qr_codes.json"))

    /** The file is read once and written one save at a time, under this. */
    private val lock = Mutex()
    private var loaded = false

    private val _codes = MutableStateFlow<List<SavedCode>>(emptyList())
    val codes: StateFlow<List<SavedCode>> = _codes.asStateFlow()

    /** A code to open once the band app says hello. */
    @Volatile private var pendingShow: String? = null

    @Volatile private var lastHello = 0L

    @Volatile private var lastList = 0L

    private var lists = 0
    private var sent = 0
    private var asked = 0
    private var shows = 0

    init {
        link.register(APP, this)
        scope.launch(Dispatchers.IO) { lock.withLock { loadOnce() } }
    }

    fun installed(): BandApp? = link.installed(APP)

    val full: Boolean get() = _codes.value.size >= BandCodes.MAX_CODES

    /** Adds a code at the end. False when the list is full. */
    fun add(name: String, text: String, format: String): Boolean {
        if (full) return false
        val code = SavedCode(UUID.randomUUID().toString().replace("-", "").take(ID_LEN), clean(name), text, format)
        change { it + code }
        return true
    }

    fun rename(id: String, name: String) = change { list -> list.map { if (it.id == id) it.copy(name = clean(name)) else it } }

    /** Removes [id]; returns it and where it was, for Undo. */
    fun delete(id: String): Pair<SavedCode, Int>? {
        val list = _codes.value
        val i = list.indexOfFirst { it.id == id }
        if (i < 0) return null
        val code = list[i]
        change { it.filterNot { c -> c.id == id } }
        return code to i
    }

    fun restore(code: SavedCode, index: Int) = change { list ->
        if (list.any { it.id == code.id }) list else list.toMutableList().apply { add(index.coerceIn(0, size), code) }
    }

    fun reorder(ids: List<String>) = change { list ->
        val byId = list.associateBy { it.id }
        ids.mapNotNull { byId[it] } + list.filter { it.id !in ids }
    }

    /** Opens the band app on [id]. False when the app isn't on the band or the band isn't connected. */
    fun showOnBand(id: String): Boolean {
        if (installed() == null) return false
        pendingShow = id
        shows++
        if (!link.open(APP)) {
            pendingShow = null
            return false
        }
        // Already running, it won't say hello again: send the list and the code after a moment.
        scope.launch {
            delay(SHOW_FALLBACK_MS)
            if (pendingShow == id) sendList()
        }
        return true
    }

    override fun onConnected() = Unit

    override fun onMessage(payload: ByteArray) {
        val msg = runCatching { JSONObject(payload.decodeToString()) }.getOrNull() ?: return
        when (msg.optString("t")) {
            "hello" -> {
                lastHello = System.currentTimeMillis()
                // The app repeats hello until it's welcomed; one list is enough.
                if (lastHello - lastList > HELLO_DEBOUNCE_MS || pendingShow != null) sendList()
            }
            "need" -> {
                val ids = msg.optJSONArray("i") ?: return
                val wanted = (0 until ids.length()).map { ids.optString(it) }.toSet()
                asked += wanted.size
                LogBook.i("QR codes band app asks for ${wanted.size} codes")
                scope.launch { sendCodes(wanted) }
            }
        }
    }

    private fun sendList() {
        val list = _codes.value
        val c = JSONArray()
        list.forEach { c.put(JSONObject().put("i", it.id).put("n", it.name).put("r", it.rev)) }
        if (link.send(APP, JSONObject().put("t", "list").put("c", c).toString())) {
            lastList = System.currentTimeMillis()
            lists++
            LogBook.i("QR codes: sent the list of ${list.size} to the band app")
        }
        pendingShow?.let { id ->
            if (list.any { it.id == id }) link.send(APP, JSONObject().put("t", "show").put("i", id).toString())
            pendingShow = null
        }
    }

    private suspend fun sendCodes(ids: Set<String>) {
        _codes.value.filter { it.id in ids }.forEach { code ->
            val band = code.band ?: return@forEach
            val msg = JSONObject()
                .put("t", "code").put("i", code.id).put("r", code.rev)
                .put("k", band.kind.wire).put("w", band.width).put("h", band.height).put("g", band.hex)
            if (CodeImages.isBarcode(code.format)) msg.put("x", code.text)
            if (link.send(APP, msg.toString())) sent++
            delay(CODE_GAP_MS)
        }
    }

    private fun change(edit: (List<SavedCode>) -> List<SavedCode>) {
        _codes.update(edit)
        scope.launch(Dispatchers.IO) {
            lock.withLock {
                loadOnce()
                // The list as it is by now: saves can get here in another order than their edits.
                save(_codes.value)
            }
        }
        // The band app is probably still open: send it the change now rather than at its next start.
        if (System.currentTimeMillis() - lastHello < LIVE_MS) sendList()
    }

    /** Puts the saved codes before any added while they were still being read. Call holding [lock]. */
    private fun loadOnce() {
        if (loaded) return
        val saved = load()
        _codes.update { added -> saved + added }
        loaded = true
    }

    private fun load(): List<SavedCode> = runCatching {
        if (!file.baseFile.exists()) return emptyList()
        val arr = JSONObject(file.readFully().decodeToString()).getJSONArray("codes")
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            SavedCode(o.getString("id"), o.optString("name"), o.getString("text"), o.getString("format"), o.optInt("rev", 1))
        }
    }.onFailure { LogBook.w("QR codes: couldn't read the saved list", it) }.getOrDefault(emptyList())

    private fun save(list: List<SavedCode>) {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("id", it.id).put("name", it.name).put("text", it.text).put("format", it.format).put("rev", it.rev)) }
        val out = file.startWrite()
        try {
            out.write(JSONObject().put("codes", arr).toString().encodeToByteArray())
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
            LogBook.w("QR codes: couldn't save the list", e)
        }
    }

    private fun clean(name: String) = name.trim().replace(Regex("\\s+"), " ").take(BandCodes.NAME_MAX)

    fun report(): List<String> = listOf(
        "QR codes: ${_codes.value.size} saved, band app ${if (installed() != null) "installed" else "not installed"}; $lists lists sent, $asked asked for, $sent codes sent, $shows shows",
    )

    companion object {
        const val APP = "${BandAppLink.OUR_PREFIX}.qr"
        private const val ID_LEN = 10
        private const val HELLO_DEBOUNCE_MS = 1_500L
        private const val SHOW_FALLBACK_MS = 2_500L
        private const val CODE_GAP_MS = 150L
        private const val LIVE_MS = 10 * 60_000L
    }
}
