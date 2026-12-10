package club.touchtech.openmemeband.features

import android.content.Context
import android.util.Base64
import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.core.content.edit
import club.touchtech.openmemeband.protocol.features.BandFilesFormat
import club.touchtech.openmemeband.protocol.features.StoreInstall
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/** A store download that can't be used; [message] is for the install card. */
class StoreDownloadException(message: String) : Exception(message)

/**
 * The community face store, a website shown in the app. Off until the user turns it on; turning it
 * off forgets the page's data and the random device ID the page sends with installs and likes.
 */
class CommunityStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val _enabled = MutableStateFlow(prefs.getBoolean(K_ENABLED, false))
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    fun setEnabled(on: Boolean) {
        prefs.edit {
            putBoolean(K_ENABLED, on)
            if (!on) remove(K_DEVICE)
        }
        _enabled.value = on
        if (!on) {
            WebStorage.getInstance().deleteAllData()
            CookieManager.getInstance().removeAllCookies(null)
        }
    }

    val deviceId: String
        @Synchronized get() = prefs.getString(K_DEVICE, null) ?: ByteArray(24).also(SecureRandom()::nextBytes)
            .let { Base64.encodeToString(it, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP) }
            .also { prefs.edit { putString(K_DEVICE, it) } }

    /**
     * Downloads [request]'s face file, capped at the band's file size and checked against its
     * SHA-256 when the store gave one. Throws [StoreDownloadException] for a bad file and
     * [IOException] when the network fails.
     */
    suspend fun download(request: StoreInstall, onProgress: (Float) -> Unit): ByteArray = withContext(Dispatchers.IO) {
        if (!_enabled.value) throw StoreDownloadException("The community store is turned off")
        val conn = URL(request.file).openConnection() as HttpURLConnection
        val bytes = try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", USER_AGENT)
            if (conn.responseCode != 200) throw IOException("HTTP ${conn.responseCode}")
            val total = conn.contentLengthLong
            if (total > BandFilesFormat.MAX_BYTES) throw StoreDownloadException("The face is too big for the band")
            val out = ByteArrayOutputStream(if (total > 0) total.toInt() else 1 shl 20)
            val buf = ByteArray(1 shl 16)
            val input = conn.inputStream
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > BandFilesFormat.MAX_BYTES) throw StoreDownloadException("The face is too big for the band")
                if (total > 0) onProgress(out.size().toFloat() / total)
            }
            out.toByteArray()
        } finally {
            conn.disconnect()
        }
        if (request.sha256 != null && sha256Hex(bytes) != request.sha256) {
            throw StoreDownloadException("The download didn't match the store's checksum. Try again.")
        }
        bytes
    }

    companion object {
        const val HOST = "store.omb.touchtech.club"
        const val BASE_URL = "https://$HOST"
        private const val USER_AGENT = "OpenMemeBand"
        private const val PREFS = "community_store"
        private const val K_ENABLED = "enabled"
        private const val K_DEVICE = "device_id"

        fun sha256Hex(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
