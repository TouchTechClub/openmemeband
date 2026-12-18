package club.touchtech.openmemeband.features

import android.content.Context
import android.graphics.Bitmap
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.BandFilesFormat
import club.touchtech.openmemeband.protocol.features.FacePreview
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A saved PNG; [version] changes whenever it is rewritten. */
data class Picture(val file: File, val version: Long = System.nanoTime())

/**
 * Pictures for faces and band apps, kept as PNGs under the app's files dir. The band can't send
 * them (docs/protocol/face-previews.md), so they come only from files that pass through this app:
 * the preview inside a face .bin, keyed by face ID, and the icon inside an .rpk, keyed by package.
 * Nothing here talks to the band or the network.
 */
class FacePreviews(context: Context, scope: CoroutineScope) {
    private val faceDir = File(context.filesDir, "face-previews")
    private val appDir = File(faceDir, "apps")

    private val _faces = MutableStateFlow<Map<String, Picture>>(emptyMap())

    /** Face ID → its preview PNG. A saved picture gets a new [Picture.version], so the UI reloads it. */
    val faces: StateFlow<Map<String, Picture>> = _faces.asStateFlow()

    private val _apps = MutableStateFlow<Map<String, Picture>>(emptyMap())

    /** Package → its icon PNG. */
    val apps: StateFlow<Map<String, Picture>> = _apps.asStateFlow()

    /** What each face file says can be edited, read from the same files as the previews. */
    val edits = FaceEditMaps(context, scope)

    init {
        scope.launch(Dispatchers.IO) {
            val faces = scan(faceDir) { isFaceId(it) }
            _faces.update { faces + it }
            val apps = scan(appDir) { isPackage(it) }
            _apps.update { apps + it }
        }
    }

    /**
     * Decodes the preview in [face] (a whole .bin) and saves it for [id], with the file's edit map
     * ([edits]). Returns false when the file has no preview we can read. Call off the main thread.
     */
    fun saveFace(id: String, face: ByteArray): Boolean {
        if (!isFaceId(id)) return false
        edits.save(id, face)
        val image = FacePreview.decode(face)
        if (image == null) {
            LogBook.i("Face file has no preview we can read")
            return false
        }
        val bitmap = Bitmap.createBitmap(image.argb, image.width, image.height, Bitmap.Config.ARGB_8888)
        val file = write(faceDir, id) { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        if (file == null) return false
        LogBook.i("Saved a face preview, ${image.width}×${image.height}")
        _faces.update { it + (id to Picture(file)) }
        return true
    }

    /** Saves the icon inside [rpk] for [packageName]; false when it has none. Call off the main thread. */
    fun saveAppIcon(packageName: String, rpk: ByteArray): Boolean {
        if (!isPackage(packageName)) return false
        val png = BandFilesFormat.appIcon(rpk) ?: return false
        val file = write(appDir, packageName) { it.write(png) } ?: return false
        _apps.update { it + (packageName to Picture(file)) }
        return true
    }

    fun hasAppIcon(packageName: String): Boolean = packageName in _apps.value

    /** Forgets the preview for [id], after the face left the band. */
    fun deleteFace(id: String) {
        if (!isFaceId(id)) return
        File(faceDir, "$id.png").delete()
        _faces.update { it - id }
        edits.delete(id)
    }

    private inline fun write(dir: File, key: String, body: (java.io.OutputStream) -> Unit): File? = runCatching {
        dir.mkdirs()
        val tmp = File(dir, "$key.png.tmp")
        tmp.outputStream().use(body)
        val out = File(dir, "$key.png")
        if (!tmp.renameTo(out)) {
            out.delete()
            check(tmp.renameTo(out))
        }
        out
    }.onFailure { LogBook.w("Couldn't save a picture", it) }.getOrNull()

    private fun scan(dir: File, valid: (String) -> Boolean): Map<String, Picture> =
        dir.listFiles { f -> f.isFile && f.name.endsWith(".png") }.orEmpty()
            .associate { it.name.removeSuffix(".png") to Picture(it, it.lastModified()) }
            .filterKeys(valid)

    private companion object {
        // Keys become file names: only plain digits for faces and a Java-style package for apps.
        fun isFaceId(id: String) = id.length in 1..24 && id.all { it in '0'..'9' }
        fun isPackage(p: String) = p.length in 1..128 && !p.startsWith('.') && p.all { (it.isLetterOrDigit() && it.code < 128) || it == '.' || it == '_' || it == '-' }
    }
}
