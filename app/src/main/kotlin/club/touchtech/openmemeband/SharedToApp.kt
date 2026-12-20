package club.touchtech.openmemeband

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.Build
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.features.CommunityStore
import club.touchtech.openmemeband.protocol.features.FaceStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Something another app shared to "Add to band QR codes": a picture to read, or text. */
sealed interface Shared {
    data class Picture(val uri: Uri) : Shared
    data class Text(val text: String) : Shared
}

/**
 * Holds what was shared until the QR codes screen takes it. MainActivity puts it here, AppShell
 * opens the screen, and the screen consumes it. A watch face file opened or shared from another
 * app waits in [faceFile] for Faces & apps instead, and a store link's path in [storeLink] for the store.
 */
object SharedToApp {
    private val _pending = MutableStateFlow<Shared?>(null)
    val pending: StateFlow<Shared?> = _pending.asStateFlow()

    private val _faceFile = MutableStateFlow<Uri?>(null)
    val faceFile: StateFlow<Uri?> = _faceFile.asStateFlow()

    private val _storeLink = MutableStateFlow<String?>(null)
    val storeLink: StateFlow<String?> = _storeLink.asStateFlow()

    /** Reads a share or open intent; false when [intent] isn't one. */
    fun take(intent: Intent?): Boolean {
        if (takeStoreLink(intent) || takeFaceFile(intent)) return true
        if (intent?.action != Intent.ACTION_SEND) return false
        val type = intent.type.orEmpty()
        val shared = when {
            type.startsWith("image/") -> stream(intent)?.let { Shared.Picture(it) }
            type == "text/plain" -> intent.getStringExtra(Intent.EXTRA_TEXT)?.trim()?.takeIf { it.isNotEmpty() }?.let { Shared.Text(it) }
            else -> null
        } ?: return false
        _pending.value = shared
        return true
    }

    fun consume(): Shared? = _pending.value.also { _pending.value = null }

    fun consumeFaceFile(): Uri? = _faceFile.value.also { _faceFile.value = null }

    fun consumeStoreLink(): String? = _storeLink.value.also { _storeLink.value = null }

    /**
     * A store page: the App Link `https://store.omb.touchtech.club<path>`, or the fallback deep
     * link `openmemeband://store<path>` that the website uses when the App Link doesn't open us
     * (dev and debug builds aren't verified for it). Only the pages [FaceStore.storePage] accepts
     * open the store; any other link to us is taken and ignored, so it can't fall through to a face file.
     */
    private fun takeStoreLink(intent: Intent?): Boolean {
        val uri = intent?.takeIf { it.action == Intent.ACTION_VIEW }?.data ?: return false
        val ours = (uri.scheme == "https" && uri.host == CommunityStore.HOST) || uri.scheme == DEEP_LINK_SCHEME
        if (!ours) return false
        FaceStore.storePage(uri.toString(), CommunityStore.HOST)?.let { _storeLink.value = it }
        return true
    }

    private const val DEEP_LINK_SCHEME = "openmemeband"

    /**
     * A .face/.bin opened with, or shared to, "Install on band" (any binary file; Faces & apps
     * checks it). Only another app's content: never a file path, nor one of this app's own files.
     */
    private fun takeFaceFile(intent: Intent?): Boolean {
        val uri = when (intent?.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> if (intent.type == FACE_MIME) stream(intent) else null
            else -> null
        } ?: return false
        // An authority may start with a user ID ("0@…"), which Android drops when it finds the provider.
        val authority = uri.authority.orEmpty().substringAfterLast('@').lowercase()
        val own = BuildConfig.APPLICATION_ID.lowercase()
        if (uri.scheme != ContentResolver.SCHEME_CONTENT || authority == own || authority.startsWith("$own.")) {
            LogBook.w("Ignored a file opened from another app: not content another app shares")
            return true
        }
        _faceFile.value = uri
        return true
    }

    private const val FACE_MIME = "application/octet-stream"

    private fun stream(intent: Intent): Uri? =
        if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }
}
