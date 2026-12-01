package club.touchtech.openmemeband.features

import android.content.Context
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.AppFile
import club.touchtech.openmemeband.protocol.features.BandFilesFormat
import java.io.File
import java.io.FileNotFoundException

/** A band app shipped inside the APK, ready to install. */
class BundledApp(val asset: String, val manifest: AppFile)

/**
 * Band apps that come inside the APK. CI builds them first and copies the signed .rpk into the
 * app's assets (see .github/workflows/build.yml); a local build without them simply has none.
 */
object BundledApps {
    /** Navigate (bandapp/nav). */
    const val NAV_ASSET = "bandapps/omb-nav.rpk"

    /** QR codes (bandapp/qr). */
    const val QR_ASSET = "bandapps/omb-qr.rpk"

    /** Messages (bandapp/msg). */
    const val MSG_ASSET = "bandapps/omb-msg.rpk"

    private val loaded = java.util.concurrent.ConcurrentHashMap<String, Result<BundledApp?>>()

    /** The bundled Navigate, or null when this build has none. Reads the asset once; call off the main thread. */
    fun nav(context: Context): BundledApp? = get(context, NAV_ASSET)

    /** The bundled QR codes app, or null when this build has none. Call off the main thread. */
    fun qr(context: Context): BundledApp? = get(context, QR_ASSET)

    /** The bundled Messages app, or null when this build has none. Call off the main thread. */
    fun msg(context: Context): BundledApp? = get(context, MSG_ASSET)

    private fun get(context: Context, asset: String): BundledApp? =
        loaded.getOrPut(asset) { runCatching { load(context, asset) } }.getOrNull()

    private fun load(context: Context, asset: String): BundledApp? {
        val data = try {
            context.assets.open(asset).use { it.readBytes() }
        } catch (_: FileNotFoundException) {
            return null
        }
        val manifest = BandFilesFormat.app(data)
        if (manifest == null) {
            LogBook.w("Bundled band app $asset isn't a readable .rpk")
            return null
        }
        LogBook.i("Bundled band app: ${manifest.packageName} version code ${manifest.versionCode}")
        return BundledApp(asset, manifest)
    }

    /** Copies [app] to the cache, for the install path that reads from a file. */
    fun toCacheFile(context: Context, app: BundledApp): File {
        val dir = File(context.cacheDir, "bandapps").apply { mkdirs() }
        val out = File(dir, app.asset.substringAfterLast('/'))
        context.assets.open(app.asset).use { input -> out.outputStream().use { input.copyTo(it) } }
        return out
    }
}
