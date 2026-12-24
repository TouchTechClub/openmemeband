package club.touchtech.openmemeband.backup

import android.content.Context
import android.content.Intent
import android.net.Uri
import club.touchtech.openmemeband.BuildConfig
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.health.HealthStore
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.json.JSONObject

/**
 * Backs up the app's own data to one zip file, and restores it into this or another install (for
 * example from a test build into the release app). A backup holds the health database, QR codes,
 * cycle data, watch-face previews and the app's settings.
 *
 * Left out on purpose: the band and its auth key (sealed by this phone's Keystore, so unreadable
 * anywhere else; set the band up again after restoring), update settings, and logs.
 *
 * Restoring replaces the data in two steps: [stageRestore] checks the file and unpacks it to a
 * staging folder; once the user confirms, [confirmAndRestart] marks it ready and restarts the app,
 * and [applyPending] moves it into place before anything opens the database or reads settings.
 * An unconfirmed staging folder is thrown away at the next start.
 */
object AppBackup {
    private const val FORMAT = 1
    private const val MANIFEST = "openmemeband-backup.json"

    /** Paths under the app's data folder that a backup covers; entries ending in "/" are folders. */
    private val PATHS = listOf(
        "databases/health.db",
        "databases/health.db-wal",
        "files/datastore/features.preferences_pb",
        "files/qr_codes.json",
        "files/cycle.json",
        "files/face-previews/",
        "shared_prefs/activity_sync.xml",
        "shared_prefs/band_card.xml",
        "shared_prefs/band_sleep.xml",
        "shared_prefs/band_support.xml",
        "shared_prefs/calendar_feed.xml",
        "shared_prefs/health_connect.xml",
        "shared_prefs/make_it_yours.xml",
        "shared_prefs/phone_gps.xml",
        "shared_prefs/star_nudge.xml",
    )

    /** What's in a backup, from its manifest. */
    data class Summary(val createdAt: Long, val versionName: String, val files: Int)

    sealed interface RestoreResult {
        data class Staged(val summary: Summary) : RestoreResult

        /** Not a backup from this app, or damaged. */
        data object NotABackup : RestoreResult

        /** Made by a newer version whose database this one can't read; update the app first. */
        data object TooNew : RestoreResult
    }

    /** Writes a backup to [uri]. Returns how many files it holds. */
    fun backup(context: Context, uri: Uri): Int {
        val base = context.dataDir
        val tmp = File(context.cacheDir, "backup").apply {
            deleteRecursively()
            mkdirs()
        }
        try {
            // A consistent copy of the database (and its write-ahead log) while nothing writes to it.
            HealthStore.get(context).snapshotTo(File(tmp, "databases"))
            val files = PATHS.filterNot { it.startsWith("databases/") }.flatMap { expand(base, it) } +
                listOf("databases/health.db", "databases/health.db-wal").filter { File(tmp, it).isFile }
            val out = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("can't write")
            ZipOutputStream(out.buffered()).use { zip ->
                zip.putNextEntry(ZipEntry(MANIFEST))
                zip.write(manifest(files.size).toString(2).toByteArray())
                zip.closeEntry()
                for (path in files) {
                    val source = if (path.startsWith("databases/")) File(tmp, path) else File(base, path)
                    zip.putNextEntry(ZipEntry(path))
                    source.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
            LogBook.i("Backup written: ${files.size} files")
            return files.size
        } finally {
            tmp.deleteRecursively()
        }
    }

    /** Checks the backup at [uri] and unpacks it to the staging folder; nothing changes until [confirmAndRestart]. */
    fun stageRestore(context: Context, uri: Uri): RestoreResult {
        val staging = staging(context).apply {
            deleteRecursively()
            mkdirs()
        }
        var manifest: JSONObject? = null
        var count = 0
        try {
            val input = context.contentResolver.openInputStream(uri) ?: return RestoreResult.NotABackup
            ZipInputStream(input.buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val name = entry.name
                    when {
                        entry.isDirectory -> Unit
                        name == MANIFEST -> manifest = runCatching { JSONObject(zip.readBytes().toString(Charsets.UTF_8)) }.getOrNull()
                        // Only the known paths, so a crafted file can't write anywhere else.
                        covered(name) -> {
                            val target = File(staging, name)
                            target.parentFile?.mkdirs()
                            target.outputStream().use { zip.copyTo(it) }
                            count++
                        }
                    }
                }
            }
        } catch (e: IOException) {
            LogBook.w("Restore: unreadable file", e)
            staging.deleteRecursively()
            return RestoreResult.NotABackup
        }
        val m = manifest
        if (m == null || m.optString("app") != "OpenMemeBand" || m.optInt("format") != FORMAT || count == 0) {
            staging.deleteRecursively()
            return RestoreResult.NotABackup
        }
        if (m.optInt("databaseVersion") > HealthStore.SCHEMA_VERSION) {
            staging.deleteRecursively()
            return RestoreResult.TooNew
        }
        LogBook.i("Restore staged: $count files")
        return RestoreResult.Staged(Summary(m.optLong("createdAt"), m.optString("versionName"), count))
    }

    /** Puts a staged restore in place. Call first thing at startup, before any data is opened. */
    fun applyPending(context: Context) {
        val staging = staging(context)
        if (!File(staging, READY).isFile) {
            if (staging.exists()) staging.deleteRecursively()
            return
        }
        val base = context.dataDir
        // Everything a backup covers is replaced, so data the backup didn't have doesn't linger.
        for (path in PATHS) File(base, path.trimEnd('/')).deleteRecursively()
        File(base, "databases/health.db-shm").delete()
        File(base, "databases/health.db-journal").delete()
        var moved = 0
        staging.walkTopDown().filter { it.isFile && it.name != READY }.forEach { file ->
            val path = file.relativeTo(staging).invariantSeparatorsPath
            if (!covered(path)) return@forEach
            val target = File(base, path)
            target.parentFile?.mkdirs()
            if (file.renameTo(target) || runCatching { file.copyTo(target, overwrite = true) }.isSuccess) moved++
        }
        staging.deleteRecursively()
        LogBook.i("Restore applied: $moved files")
    }

    /** Drops a staged restore the user decided against. */
    fun cancelStaged(context: Context) {
        staging(context).deleteRecursively()
    }

    /** The user confirmed: marks the staged restore for [applyPending] and restarts the app into it. */
    fun confirmAndRestart(context: Context) {
        val staging = staging(context)
        if (!staging.isDirectory) return
        File(staging, READY).writeText("1")
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return
        context.startActivity(Intent.makeRestartActivityTask(launch.component))
        Runtime.getRuntime().exit(0)
    }

    private const val READY = ".ready"

    private fun staging(context: Context) = File(context.noBackupFilesDir, "restore")

    private fun covered(path: String): Boolean {
        if (".." in path || path.startsWith("/") || "\\" in path) return false
        return PATHS.any { if (it.endsWith("/")) path.startsWith(it) && path.length > it.length else path == it }
    }

    /** The files a covered path stands for: itself if it exists, or a folder's files. */
    private fun expand(base: File, path: String): List<String> {
        val file = File(base, path.trimEnd('/'))
        return when {
            path.endsWith("/") -> file.walkTopDown().filter { it.isFile }.map { it.relativeTo(base).invariantSeparatorsPath }.toList()
            file.isFile -> listOf(path)
            else -> emptyList()
        }
    }

    private fun manifest(files: Int) = JSONObject()
        .put("app", "OpenMemeBand")
        .put("format", FORMAT)
        .put("versionName", BuildConfig.VERSION_NAME)
        .put("versionCode", BuildConfig.VERSION_CODE)
        .put("databaseVersion", HealthStore.SCHEMA_VERSION)
        .put("createdAt", System.currentTimeMillis())
        .put("files", files)
}
