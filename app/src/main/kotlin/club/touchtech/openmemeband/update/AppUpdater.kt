package club.touchtech.openmemeband.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import club.touchtech.openmemeband.BuildConfig
import club.touchtech.openmemeband.diagnostics.LogBook
import java.io.File
import java.io.FileNotFoundException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Where updates come from. Both channels are the same app, signed with the same key and numbered
 * by commit count, so moving to Nightly is an ordinary update; moving back to Stable waits for the
 * next release numbered above the installed nightly (Android won't downgrade without wiping data).
 */
enum class UpdateChannel { STABLE, NIGHTLY }

/** One build on the channel, from its release's update.json. */
data class UpdateInfo(
    val versionCode: Long,
    val versionName: String,
    val url: String,
    val sha256: String,
    val size: Long,
    val changelog: String? = null,
)

/** [latest] when it is a newer build than this one, else this one. */
internal fun UpdateInfo.orNewer(latest: UpdateInfo?): UpdateInfo = if (latest != null && latest.versionCode > versionCode) latest else this

enum class UpdateError { CHECK_FAILED, DOWNLOAD_FAILED, BAD_FILE, INSTALL_FAILED }

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data class UpToDate(val checkedAt: Long) : UpdateState

    /** The channel has no release yet. */
    data object NoRelease : UpdateState
    data class Available(val info: UpdateInfo) : UpdateState

    /** [progress] is 0..1, or null while the size is unknown. */
    data class Downloading(val info: UpdateInfo, val progress: Float?) : UpdateState

    /** Downloaded and checked; waiting for (or back from) the system's install prompt. */
    data class Ready(val info: UpdateInfo) : UpdateState
    data class Installing(val info: UpdateInfo) : UpdateState
    data class Failed(val error: UpdateError, val info: UpdateInfo?) : UpdateState
}

/** The build an [UpdateState] is about, if any. */
val UpdateState.info: UpdateInfo?
    get() = when (this) {
        is UpdateState.Available -> info
        is UpdateState.Downloading -> info
        is UpdateState.Ready -> info
        is UpdateState.Installing -> info
        is UpdateState.Failed -> info
        else -> null
    }

/**
 * Updates the app from its channel's GitHub release: reads the release's update.json, downloads
 * the APK, checks its SHA-256, package, version and signing certificate, then hands it to the
 * system installer, which asks the user. Only GitHub is contacted, and only to fetch those files.
 */
class AppUpdater(private val context: Context) {
    /** The channel this build was published on, set by CI. Local, pull-request and store builds have none. */
    val builtFor: UpdateChannel? = channelOf(BuildConfig.UPDATE_CHANNEL)

    /** False for builds without a channel; the UI then hides everything about updates. */
    val enabled = builtFor != null

    private val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)

    private val _channel = MutableStateFlow(channelOf(prefs.getString(K_CHANNEL, null)) ?: builtFor ?: UpdateChannel.STABLE)

    /** The channel the user follows; starts as the one the installed build came from. */
    val channel: StateFlow<UpdateChannel> = _channel.asStateFlow()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val dir = File(context.cacheDir, "updates")
    private var job: Job? = null

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private val _autoCheck = MutableStateFlow(prefs.getBoolean(K_AUTO, true))
    val autoCheck: StateFlow<Boolean> = _autoCheck.asStateFlow()

    private val dismissed = MutableStateFlow(prefs.getLong(K_DISMISSED, 0L))

    /** The version whose Today card was closed; Settings still offers it. */
    val dismissedVersion: StateFlow<Long> = dismissed.asStateFlow()

    /** The system's install prompt, for the UI to open; see [confirmShown]. */
    private val _confirm = MutableStateFlow<Intent?>(null)
    val confirm: StateFlow<Intent?> = _confirm.asStateFlow()

    init {
        if (enabled) scope.launch { restoreDownload() }
    }

    /** Follows [to] from now on and checks it straight away. */
    fun setChannel(to: UpdateChannel) {
        if (to == _channel.value || busy) return
        job?.cancel()
        prefs.edit().putString(K_CHANNEL, to.name.lowercase()).remove(K_DISMISSED).apply()
        _channel.value = to
        dismissed.value = 0L
        dir.listFiles()?.forEach { it.delete() }
        _state.value = UpdateState.Idle
        check()
    }

    /** Downloading or installing: the channel can't change until that's done. */
    val busy: Boolean
        get() = _state.value is UpdateState.Downloading || _state.value is UpdateState.Installing

    fun setAutoCheck(on: Boolean) {
        prefs.edit().putBoolean(K_AUTO, on).apply()
        _autoCheck.value = on
    }

    fun dismiss(versionCode: Long) {
        prefs.edit().putLong(K_DISMISSED, versionCode).apply()
        dismissed.value = versionCode
    }

    /** Checks when automatic checks are on and the last one was long enough ago. */
    fun checkIfDue() {
        if (!enabled || !_autoCheck.value) return
        if (System.currentTimeMillis() - prefs.getLong(K_LAST_CHECK, 0L) < CHECK_EVERY_MS) return
        check()
    }

    fun check() {
        if (!enabled || job?.isActive == true) return
        val before = _state.value
        if (before is UpdateState.Ready || before is UpdateState.Installing) return
        val following = _channel.value
        job = scope.launch {
            _state.value = UpdateState.Checking
            val result = runCatching { fetchLatest(following) }
            // The answer is for the channel asked about; a switch meanwhile starts its own check.
            if (_channel.value != following) return@launch
            _state.value = result.fold(
                onSuccess = { info ->
                    prefs.edit().putLong(K_LAST_CHECK, System.currentTimeMillis()).apply()
                    when {
                        info == null -> UpdateState.NoRelease
                        info.versionCode > BuildConfig.VERSION_CODE -> UpdateState.Available(info)
                        else -> UpdateState.UpToDate(System.currentTimeMillis())
                    }
                },
                onFailure = {
                    LogBook.w("Update check failed", it)
                    UpdateState.Failed(UpdateError.CHECK_FAILED, null)
                },
            )
            (_state.value as? UpdateState.Available)?.let { LogBook.i("Update available: ${it.info.versionCode} (installed ${BuildConfig.VERSION_CODE})") }
        }
    }

    /** Downloads (unless already done) and installs the channel's newest build. Needs the install permission. */
    fun downloadAndInstall() {
        val offered = _state.value.info ?: return
        if (job?.isActive == true) return
        job = scope.launch {
            var info = offered
            if (!apkFile(info).isFile) {
                _state.value = UpdateState.Downloading(info, null)
                // The offer can be days old, and a new nightly deletes the file of the one before it.
                info = info.orNewer(runCatching { fetchLatest(_channel.value) }.getOrNull())
                _state.value = UpdateState.Downloading(info, null)
                val ok = runCatching { download(info) }.onFailure { LogBook.w("Update download failed", it) }
                if (ok.isFailure) {
                    val error = if (ok.exceptionOrNull() is BadFile) UpdateError.BAD_FILE else UpdateError.DOWNLOAD_FAILED
                    _state.value = UpdateState.Failed(error, info)
                    return@launch
                }
            }
            _state.value = UpdateState.Ready(info)
            runCatching { install(apkFile(info), info) }.onFailure {
                LogBook.w("Update install failed", it)
                _state.value = UpdateState.Failed(UpdateError.INSTALL_FAILED, info)
            }
        }
    }

    fun confirmShown() {
        _confirm.value = null
    }

    /** From [InstallResultReceiver]. On success the app is replaced, so that case never arrives. */
    internal fun onInstallStatus(status: Int, confirmIntent: Intent?) {
        val info = _state.value.info
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> _confirm.value = confirmIntent
            PackageInstaller.STATUS_SUCCESS -> Unit
            PackageInstaller.STATUS_FAILURE_ABORTED -> _state.value = info?.let { UpdateState.Ready(it) } ?: UpdateState.Idle
            else -> {
                LogBook.w("Update install failed: status $status")
                _state.value = UpdateState.Failed(UpdateError.INSTALL_FAILED, info)
            }
        }
    }

    // ------------------------------------------------------------------ Network

    /** The channel's newest build, or null when it has no release yet. */
    private fun fetchLatest(channel: UpdateChannel): UpdateInfo? {
        val text = try {
            get(manifestUrl(channel)).use { it.inputStream.bufferedReader().readText() }
        } catch (_: FileNotFoundException) {
            return null
        }
        return parse(text)
    }

    private fun manifestUrl(channel: UpdateChannel) = when (channel) {
        UpdateChannel.STABLE -> "$REPO/releases/latest/download/update.json"
        else -> "$REPO/releases/download/nightly/update.json"
    }

    private fun download(info: UpdateInfo) {
        dir.listFiles()?.forEach { it.delete() }
        dir.mkdirs()
        val part = File(dir, "download.apk")
        val digest = MessageDigest.getInstance("SHA-256")
        get(info.url).use { conn ->
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: info.size
            conn.inputStream.use { input ->
                part.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    var shown = -1
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        digest.update(buf, 0, n)
                        done += n
                        if (done > MAX_APK_BYTES) throw BadFile("too large")
                        val percent = if (total > 0) (done * 100 / total).toInt() else -1
                        if (percent != shown) {
                            shown = percent
                            _state.value = UpdateState.Downloading(info, if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else null)
                        }
                    }
                }
            }
        }
        val hash = digest.digest().joinToString("") { "%02x".format(it) }
        if (!hash.equals(info.sha256, ignoreCase = true)) {
            part.delete()
            throw BadFile("hash")
        }
        verifyArchive(part, info)
        part.renameTo(apkFile(info))
        File(dir, "update.json").writeText(info.toJson())
    }

    private fun get(url: String): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 30_000
        conn.setRequestProperty("User-Agent", "OpenMemeBand")
        val code = conn.responseCode
        if (code == 404) {
            conn.disconnect()
            throw FileNotFoundException()
        }
        if (code != 200) {
            conn.disconnect()
            error("HTTP $code")
        }
        return conn
    }

    private inline fun <T> HttpURLConnection.use(block: (HttpURLConnection) -> T): T = try {
        block(this)
    } finally {
        disconnect()
    }

    // ------------------------------------------------------------------ Checks

    /** The file must be this app, the advertised version, and signed with the installed app's key. */
    @Suppress("DEPRECATION") // the PackageInfoFlags overloads are API 33+
    private fun verifyArchive(file: File, info: UpdateInfo) {
        val pm = context.packageManager
        val archive = pm.getPackageArchiveInfo(file.path, PackageManager.GET_SIGNING_CERTIFICATES) ?: throw BadFile("unreadable")
        if (archive.packageName != context.packageName) throw BadFile("package")
        if (archive.longVersionCode != info.versionCode) throw BadFile("version")
        val installed = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        val theirs = archive.signingInfo?.apkContentsSigners?.toSet()
        val ours = installed.signingInfo?.apkContentsSigners?.toSet()
        // Android refuses a differently signed update anyway; this just says so before the prompt.
        if (theirs != null && ours != null && theirs != ours) throw BadFile("signature")
    }

    // ------------------------------------------------------------------ Install

    private fun install(apk: File, info: UpdateInfo) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(apk.length())
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("base.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val intent = Intent(context, InstallResultReceiver::class.java).setPackage(context.packageName)
            // Mutable so the installer can add the status and the confirm intent; explicit, so that's safe.
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val pending = PendingIntent.getBroadcast(context, id, intent, flags)
            _state.value = UpdateState.Installing(info)
            session.commit(pending.intentSender)
        }
    }

    // ------------------------------------------------------------------ Cache

    private fun apkFile(info: UpdateInfo) = File(dir, "update-${info.versionCode}.apk")

    /** A build downloaded before the app was closed (e.g. while granting the permission) is offered again. */
    private fun restoreDownload() {
        val info = runCatching { parse(File(dir, "update.json").readText()) }.getOrNull()
        if (info == null || info.versionCode <= BuildConfig.VERSION_CODE || !apkFile(info).isFile) {
            dir.listFiles()?.forEach { it.delete() }
            return
        }
        if (_state.value == UpdateState.Idle) _state.value = UpdateState.Ready(info)
    }

    private class BadFile(what: String) : Exception(what)

    companion object {
        const val REPO = "https://github.com/TouchTechClub/openmemeband"
        private const val ASSET_PREFIX = "$REPO/releases/download/"
        private const val CHECK_EVERY_MS = 20 * 60 * 60 * 1000L
        private const val MAX_APK_BYTES = 200L * 1024 * 1024
        private const val K_AUTO = "auto_check"
        private const val K_LAST_CHECK = "last_check"
        private const val K_DISMISSED = "dismissed_version"
        private const val K_CHANNEL = "channel"

        private fun channelOf(name: String?) = when (name) {
            "stable" -> UpdateChannel.STABLE
            "nightly" -> UpdateChannel.NIGHTLY
            else -> null
        }

        internal fun parse(text: String): UpdateInfo {
            val j = JSONObject(text)
            val info = UpdateInfo(
                versionCode = j.getLong("versionCode"),
                versionName = j.getString("versionName"),
                url = j.getString("url"),
                sha256 = j.getString("sha256"),
                size = j.optLong("size", 0L),
                changelog = j.optString("changelog", "").trim().ifEmpty { null },
            )
            // Only this repository's release files.
            require(info.url.startsWith(ASSET_PREFIX) && ".." !in info.url) { "unexpected URL" }
            require(info.sha256.length == 64) { "bad hash" }
            return info
        }

        private fun UpdateInfo.toJson() = JSONObject()
            .put("versionCode", versionCode)
            .put("versionName", versionName)
            .put("url", url)
            .put("sha256", sha256)
            .put("size", size)
            .apply { if (changelog != null) put("changelog", changelog) }
            .toString()
    }
}
