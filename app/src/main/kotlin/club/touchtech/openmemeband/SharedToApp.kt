package club.touchtech.openmemeband

import android.content.Intent
import android.net.Uri
import android.os.Build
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
 * opens the screen, and the screen consumes it.
 */
object SharedToApp {
    private val _pending = MutableStateFlow<Shared?>(null)
    val pending: StateFlow<Shared?> = _pending.asStateFlow()

    /** Reads a share intent; false when [intent] isn't one. */
    fun take(intent: Intent?): Boolean {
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

    private fun stream(intent: Intent): Uri? =
        if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }
}
