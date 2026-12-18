package club.touchtech.openmemeband.features

import android.content.Context
import android.graphics.Bitmap
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.FaceFileMap
import club.touchtech.openmemeband.protocol.features.FacePreview
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * What each face file that passed through this app says can be edited ([FaceFileMap]): its styles,
 * style colours and slot widgets, plus a preview PNG per style. The band doesn't list these, so the
 * face editor offers only what is here (and what the band reports for the face). Kept as small JSON
 * files under the face-preview folder, keyed by face ID; nothing here talks to the band.
 */
class FaceEditMaps(context: Context, scope: CoroutineScope) {
    private val dir = File(context.filesDir, "face-previews/edit")

    private val _maps = MutableStateFlow<Map<String, FaceFileMap>>(emptyMap())

    /** Face ID → its edit map. */
    val maps: StateFlow<Map<String, FaceFileMap>> = _maps.asStateFlow()

    private val _stylePreviews = MutableStateFlow<Map<String, Map<Int, Picture>>>(emptyMap())

    /** Face ID → style index (in its map) → that style's preview. */
    val stylePreviews: StateFlow<Map<String, Map<Int, Picture>>> = _stylePreviews.asStateFlow()

    init {
        scope.launch(Dispatchers.IO) {
            val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }.orEmpty()
            val maps = files.mapNotNull { f -> runCatching { fromJson(JSONObject(f.readText())) }.getOrNull()?.takeIf { isFaceId(it.faceId) } }
            _maps.update { maps.associateBy { it.faceId } + it }
            val pictures = dir.listFiles { f -> f.isFile && f.name.endsWith(".png") }.orEmpty().mapNotNull { f ->
                val parts = f.name.removeSuffix(".png").split('-')
                val index = parts.getOrNull(1)?.toIntOrNull()
                if (parts.size != 2 || !isFaceId(parts[0]) || index == null) null else Triple(parts[0], index, Picture(f, f.lastModified()))
            }
            _stylePreviews.update { old -> pictures.groupBy { it.first }.mapValues { (_, l) -> l.associate { it.second to it.third } } + old }
        }
    }

    /**
     * Reads the edit map in [face] (a whole face file) and keeps it for [id], replacing any older one.
     * Returns the map, or null when the file has nothing we can edit (any older map is dropped then
     * too, since it belonged to another copy). Call off the main thread.
     */
    fun save(id: String, face: ByteArray): FaceFileMap? {
        if (!isFaceId(id)) return null
        val map = FaceFileMap.parse(face)?.takeIf { it.faceId == id }
        if (map == null) {
            delete(id)
            return null
        }
        runCatching {
            dir.mkdirs()
            val tmp = File(dir, "$id.json.tmp")
            tmp.writeText(toJson(map).toString())
            val out = File(dir, "$id.json")
            if (!tmp.renameTo(out)) {
                out.delete()
                check(tmp.renameTo(out))
            }
        }.onFailure {
            LogBook.w("Couldn't save a face edit map", it)
            return null
        }
        dropPictures(id)
        val pictures = map.styles.withIndex().mapNotNull { (i, style) -> stylePicture(id, i, face, style.previewAt)?.let { i to it } }.toMap()
        _maps.update { it + (id to map) }
        _stylePreviews.update { it + (id to pictures) }
        LogBook.i(
            "Face file edit map: ${map.styles.size} styles, ${map.styles.sumOf { it.slots.size }} slots, " +
                "${map.colourTable.size} table colours, ${pictures.size} style previews",
        )
        return map
    }

    /** Forgets [id]'s map, after the face left the band. */
    fun delete(id: String) {
        if (!isFaceId(id)) return
        File(dir, "$id.json").delete()
        dropPictures(id)
        _maps.update { it - id }
        _stylePreviews.update { it - id }
    }

    private fun dropPictures(id: String) {
        dir.listFiles { f -> f.name.startsWith("$id-") && f.name.endsWith(".png") }?.forEach { it.delete() }
    }

    private fun stylePicture(id: String, index: Int, face: ByteArray, at: Int): Picture? {
        if (at <= 0) return null
        val image = FacePreview.decodeBlock(face, at) ?: return null
        return runCatching {
            val bitmap = Bitmap.createBitmap(image.argb, image.width, image.height, Bitmap.Config.ARGB_8888)
            val file = File(dir, "$id-$index.png")
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
            Picture(file)
        }.onFailure { LogBook.w("Couldn't save a style preview", it) }.getOrNull()
    }

    private companion object {
        fun isFaceId(id: String) = id.length in 1..24 && id.all { it in '0'..'9' }

        fun toJson(map: FaceFileMap): JSONObject = JSONObject()
            .put("v", 1)
            .put("id", map.faceId)
            .put("colourTable", JSONArray(map.colourTable))
            .put(
                "styles",
                JSONArray(
                    map.styles.map { s ->
                        JSONObject()
                            .put("name", s.name)
                            .put("previewAt", s.previewAt)
                            .put("colours", JSONArray(s.colours))
                            .put(
                                "slots",
                                JSONArray(
                                    s.slots.map { slot ->
                                        JSONObject().put("id", slot.slotId).put(
                                            "options",
                                            JSONArray(slot.options.map { o -> JSONObject().put("id", o.widgetId).apply { o.label?.let { put("label", it) } } }),
                                        )
                                    },
                                ),
                            )
                    },
                ),
            )

        fun fromJson(o: JSONObject): FaceFileMap? {
            if (o.optInt("v") != 1) return null
            fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }
            fun JSONArray.ints() = (0 until length()).map { getInt(it) }
            return FaceFileMap(
                faceId = o.getString("id"),
                colourTable = o.getJSONArray("colourTable").ints(),
                styles = o.getJSONArray("styles").objects().map { s ->
                    FaceFileMap.Style(
                        name = s.getString("name"),
                        previewAt = s.optInt("previewAt"),
                        colours = s.getJSONArray("colours").ints(),
                        slots = s.getJSONArray("slots").objects().map { slot ->
                            FaceFileMap.Slot(
                                slot.getString("id"),
                                slot.getJSONArray("options").objects().map { opt -> FaceFileMap.Option(opt.getString("id"), opt.optString("label").takeIf { it.isNotEmpty() }) },
                            )
                        },
                    )
                },
            )
        }
    }
}
