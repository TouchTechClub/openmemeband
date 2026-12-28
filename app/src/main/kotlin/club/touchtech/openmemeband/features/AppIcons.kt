package club.touchtech.openmemeband.features

import android.content.Context
import android.os.SystemClock
import androidx.core.graphics.drawable.toBitmap
import club.touchtech.openmemeband.data.BandConnection
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.DataUpload
import club.touchtech.openmemeband.protocol.features.Icons
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.UploadAck

/**
 * Sends app icons the band asks for, so notifications show the app's own logo. The band caches
 * them, so each app's icon goes over once. One upload at a time.
 */
class AppIcons(
    private val context: Context,
    private val connection: BandConnection,
    /** Packages we may have sent notifications for; the band's query can be cut short. */
    private val knownPackages: () -> Collection<String>,
) {
    private var offered: String? = null
    private val uploads = IconUploads(SystemClock::elapsedRealtime)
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
                if (uploads.busy) return LogBook.i("Icon upload already running; skipping $pkg")
                val data = runCatching { render(pkg, event.size, event.pixelFormat) }
                    .onFailure { LogBook.w("Couldn't draw the icon for $pkg", it) }
                    .getOrNull() ?: return
                uploads.start(IconUploads.Upload(pkg, data))
                connection.send(DataUpload.request(DataUpload.TYPE_ICON, data), "icon upload request for $pkg ($lastFormat, ${data.size} bytes)")
            }
            is Incoming.UploadAnswer -> {
                val u = uploads.answered(event.ack) ?: return LogBook.i("Band answered an upload that isn't waiting (errno ${event.ack.errno})")
                if (event.ack.errno != 0) return LogBook.w("Band refused the icon for ${u.packageName}: errno ${event.ack.errno}")
                val parts = DataUpload.parts(DataUpload.TYPE_ICON, u.data, event.ack.resumePosition, DataUpload.partSize(event.ack.chunkSize))
                if (connection.sendBulk(parts, "icon for ${u.packageName}")) sent++
                offered = null
            }
            else -> Unit
        }
    }

    /** An icon upload is waiting for the band's answer. */
    val busy: Boolean
        @Synchronized get() = uploads.busy

    /** Stops waiting for that answer: a face or app upload goes ahead. */
    @Synchronized
    fun giveUp() = uploads.giveUp()

    /** Whether [ack] is the late answer to an icon upload that was given up. */
    @Synchronized
    fun isLate(ack: UploadAck): Boolean = uploads.isLate(ack)

    /** Called when the link drops: an upload in flight won't be answered. */
    @Synchronized
    fun reset() {
        uploads.reset()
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
