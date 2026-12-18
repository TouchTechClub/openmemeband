package club.touchtech.openmemeband.features

import android.content.Context
import androidx.core.graphics.drawable.toBitmap
import club.touchtech.openmemeband.data.BandConnection
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.DataUpload
import club.touchtech.openmemeband.protocol.features.Icons
import club.touchtech.openmemeband.protocol.features.Incoming

/**
 * Sends app icons the band asks for, so notifications show the app's own logo. The band caches
 * them, so each app's icon goes over once. One upload at a time.
 */
class AppIcons(
    private val context: Context,
    private val connection: BandConnection,
    /** Packages we may have sent notifications for; the band's query can be cut short. */
    private val knownPackages: () -> Collection<String>,
    /** The experimental "Resumable uploads" setting. */
    private val resumableUploads: () -> Boolean = { false },
) {
    private class Upload(val packageName: String, val data: ByteArray, val md5: ByteArray)

    private var offered: String? = null
    private var upload: Upload? = null
    private var sent = 0
    private var lastFormat: String? = null

    @Synchronized
    fun onBand(event: Incoming) {
        when (event) {
            is Incoming.IconQuery -> {
                val pkg = resolve(event.packageName) ?: return LogBook.i("Band asked for an icon we can't match (${event.packageName.length} chars)")
                if (!hasIcon(pkg)) return LogBook.i("No icon for $pkg")
                offered = pkg
                connection.send(Icons.available(pkg), "icon available for $pkg")
            }
            is Incoming.IconRequest -> {
                lastFormat = "format ${event.pixelFormat}, ${event.size}px"
                val pkg = offered ?: return LogBook.i("Band asked for icon pixels, but we offered none")
                if (!event.ok) return LogBook.i("Band declined the icon for $pkg")
                if (!Icons.isSupported(event.pixelFormat) || event.size !in 8..512) {
                    return LogBook.w("Band wants an icon in an unknown shape ($lastFormat)")
                }
                if (upload != null) return LogBook.i("Icon upload already running; skipping $pkg")
                val data = runCatching { render(pkg, event.size, event.pixelFormat) }
                    .onFailure { LogBook.w("Couldn't draw the icon for $pkg", it) }
                    .getOrNull() ?: return
                upload = Upload(pkg, data, DataUpload.md5(data))
                connection.send(DataUpload.request(DataUpload.TYPE_ICON, data), "icon upload request for $pkg ($lastFormat, ${data.size} bytes)")
            }
            is Incoming.UploadAnswer -> {
                val u = upload ?: return LogBook.i("Band answered an upload we didn't start (errno ${event.ack.errno})")
                upload = null
                if (event.ack.errno != 0) return LogBook.w("Band refused the icon for ${u.packageName}: errno ${event.ack.errno}")
                if (event.ack.md5 != null && !event.ack.md5.contentEquals(u.md5)) return LogBook.w("Band acked a different upload; dropped")
                if (event.ack.resumePosition > 0) {
                    if (!resumableUploads() || event.ack.resumePosition >= u.data.size) {
                        return LogBook.w("Band wanted to resume the icon for ${u.packageName} from byte ${event.ack.resumePosition} of ${u.data.size}; skipped")
                    }
                    LogBook.i("Resuming the icon for ${u.packageName} from byte ${event.ack.resumePosition} of ${u.data.size}")
                }
                val parts = DataUpload.parts(DataUpload.TYPE_ICON, u.data, event.ack.resumePosition, event.ack.chunkSize)
                if (connection.sendBulk(parts, "icon for ${u.packageName}")) sent++
                offered = null
            }
            else -> Unit
        }
    }

    /** An icon upload is waiting for the band's answer. */
    val busy: Boolean
        @Synchronized get() = upload != null

    /** Called when the link drops: an upload in flight won't be answered. */
    @Synchronized
    fun reset() {
        upload = null
        offered = null
    }

    private fun resolve(query: String): String? {
        val candidates = knownPackages() + context.packageName
        candidates.firstOrNull { it == query }?.let { return it }
        // The band may cut long package names; take the known one it is a prefix of.
        candidates.filter { it.startsWith(query) }.takeIf { it.size == 1 }?.let { return it.single() }
        return query.takeIf { hasIcon(it) }
    }

    private fun hasIcon(pkg: String) = runCatching { context.packageManager.getApplicationInfo(pkg, 0) }.isSuccess

    private fun render(pkg: String, size: Int, format: Int): ByteArray {
        val bitmap = context.packageManager.getApplicationIcon(pkg).toBitmap(size, size)
        val pixels = IntArray(size * size)
        bitmap.getPixels(pixels, 0, size, 0, 0, size, size)
        return Icons.encode(pixels, format)
    }

    fun report(): List<String> = listOf("Icons sent since start: $sent; band's icon shape: ${lastFormat ?: "not asked yet"}")
}
