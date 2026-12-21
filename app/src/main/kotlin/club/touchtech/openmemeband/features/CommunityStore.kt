package club.touchtech.openmemeband.features

import android.content.Context
import android.util.Base64
import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.core.content.edit
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.features.StoreInstall
import java.security.SecureRandom
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The community face store, a website shown in the app. Off until the user turns it on; turning it
 * off forgets the page's data. The random device ID the page sends with installs and likes stays
 * until the app's data is cleared.
 */
class CommunityStore(private val context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val _enabled = MutableStateFlow(prefs.getBoolean(K_ENABLED, false))
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    fun setEnabled(on: Boolean) {
        prefs.edit { putBoolean(K_ENABLED, on) }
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
     * Notes that the face [bandId] on the band at [address] is [slug] from the store, after this app
     * uploaded it there. A store update removes only older versions noted here for the same face on
     * the same band, so a page can't name another face for removal.
     */
    fun noteInstalled(address: String, bandId: String, slug: String) = prefs.edit { putString(key(address, bandId), slug) }

    /** The store face the face [bandId] on the band at [address] was uploaded as through this app, or null. */
    fun installedSlug(address: String, bandId: String): String? = prefs.getString(key(address, bandId), null)

    /**
     * Drops the note for the face [bandId] after it left the band at [address] or was replaced
     * there by another file. With no [address], the note goes for every band.
     */
    fun forgetInstalled(address: String?, bandId: String) = prefs.edit {
        if (address != null) {
            remove(key(address, bandId))
        } else {
            prefs.all.keys.filter { it.startsWith(K_INSTALLED) && it.endsWith("_$bandId") }.forEach(::remove)
        }
    }

    /** Downloads [request]'s face file into the cache, or reuses the cached copy; see [Downloads.fetch]. */
    suspend fun download(request: StoreInstall, onProgress: (Float) -> Unit): ByteArray {
        if (!_enabled.value) throw DownloadException(UiText(R.string.band_job_store_off))
        return Downloads.fetch(context, request.file, Downloads.fileName("store-${request.versionId}", ".face"), request.sha256, followRedirects = false, onProgress)
    }

    companion object {
        const val HOST = "store.omb.touchtech.club"
        const val BASE_URL = "https://$HOST"
        private const val PREFS = "community_store"
        private const val K_ENABLED = "enabled"
        private const val K_DEVICE = "device_id"
        private const val K_INSTALLED = "installed_"

        private fun key(address: String, bandId: String) = "$K_INSTALLED${address.uppercase()}_$bandId"
    }
}
