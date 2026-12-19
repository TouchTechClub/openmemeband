package club.touchtech.openmemeband.ui.band

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.drawable.toBitmap
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.features.CommunityStore
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Icons for the AI apps on the "Design your own face" sheet. None ship with the app: an installed
 * app shows its own icon from the phone; one that isn't installed shows its icon from the store,
 * only while the store is turned on; otherwise the sheet draws a letter.
 */
internal object AgentIcons {
    /** Icon files on the store, one per [AiAgent.key]. */
    fun storeUrl(key: String) = "${CommunityStore.BASE_URL}/app-icons/$key.webp"

    private const val MAX_BYTES = 256 * 1024
    private const val MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000
    private const val SIZE_PX = 192

    private val installed = ConcurrentHashMap<String, ImageBitmap>()
    private val remote = ConcurrentHashMap<String, ImageBitmap>()

    /** An icon already loaded this run, without asking the phone or the store. */
    fun loaded(packageName: String, key: String, storeOn: Boolean): ImageBitmap? = installed[packageName] ?: remote[key]?.takeIf { storeOn }

    /** The app's own icon when it's installed, else null. Asks the package manager: call off the main thread. */
    fun fromPhone(context: Context, packageName: String): ImageBitmap? = installed[packageName] ?: try {
        context.packageManager.getApplicationIcon(packageName).toBitmap(SIZE_PX, SIZE_PX).asImageBitmap().also { installed[packageName] = it }
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    /**
     * The icon from the store, cached for a week; null when it can't be had. Call off the main
     * thread. The disk copy is only a help: when it can't be read or written, the icon still loads.
     */
    fun fromStore(context: Context, key: String): ImageBitmap? {
        remote[key]?.let { return it }
        val file = File(File(context.cacheDir, "app-icons"), key.filter { it.isLetterOrDigit() || it == '-' }.take(40) + ".webp")
        val fresh = runCatching { file.isFile && System.currentTimeMillis() - file.lastModified() < MAX_AGE_MS }.getOrDefault(false)
        val cached = runCatching { file.takeIf { it.isFile }?.readBytes()?.takeIf(::isWebp) }.getOrNull()
        val bytes = cached?.takeIf { fresh } ?: download(storeUrl(key))?.also { save(file, it) } ?: cached
        return bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }?.asImageBitmap()?.also { remote[key] = it }
    }

    private fun save(file: File, bytes: ByteArray) {
        runCatching {
            file.parentFile?.mkdirs()
            file.writeBytes(bytes)
        }.onFailure { LogBook.w("Couldn't keep an app icon from the store", it) }
    }

    private fun download(url: String): ByteArray? = try {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 15_000
            conn.instanceFollowRedirects = false
            val type = conn.contentType.orEmpty().substringBefore(';').trim()
            if (conn.responseCode != HttpURLConnection.HTTP_OK || !type.equals("image/webp", ignoreCase = true) || conn.contentLengthLong > MAX_BYTES) {
                null
            } else {
                conn.inputStream.use { readUpTo(it, MAX_BYTES + 1) }.takeIf { it.size <= MAX_BYTES && isWebp(it) }
            }
        } finally {
            conn.disconnect()
        }
    } catch (e: Exception) {
        LogBook.w("Couldn't load an app icon from the store", e)
        null
    }

    /** A RIFF/WEBP header, so an error page is never cached as an icon. */
    internal fun isWebp(bytes: ByteArray): Boolean = bytes.size > 12 &&
        String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF" &&
        String(bytes, 8, 4, Charsets.US_ASCII) == "WEBP"

    /** At most [limit] bytes of [input]. */
    private fun readUpTo(input: InputStream, limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (out.size() < limit) {
            val n = input.read(buf, 0, minOf(buf.size, limit - out.size()))
            if (n < 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }
}

/**
 * [agent]'s icon: from the phone, else from the store while it's on, else null (draw a letter).
 * Both are looked up off the main thread; an icon loaded before shows straight away.
 */
@Composable
internal fun rememberAgentIcon(agent: AiAgent, storeOn: Boolean): ImageBitmap? {
    val context = LocalContext.current.applicationContext
    val icon by produceState(AgentIcons.loaded(agent.packageName, agent.key, storeOn), agent, storeOn) {
        value = withContext(Dispatchers.IO) {
            AgentIcons.fromPhone(context, agent.packageName) ?: if (storeOn) AgentIcons.fromStore(context, agent.key) else null
        }
    }
    return icon
}
