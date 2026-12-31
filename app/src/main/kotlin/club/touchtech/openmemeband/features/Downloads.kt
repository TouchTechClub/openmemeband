package club.touchtech.openmemeband.features

import android.content.Context
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.features.BandFilesFormat
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A download that can't be used; [why] is for the install card. */
class DownloadException(val why: UiText) : Exception()

/**
 * Face and app files downloaded for the band, kept in the app's cache: at most [KEEP] files, none
 * older than [MAX_AGE_MS]. One download at a time, as the band takes one install at a time.
 */
object Downloads {
    private const val DIR = "downloads"
    private const val PART = ".part"
    private const val KEEP = 5
    private const val MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000
    private const val USER_AGENT = "OpenMemeBand"

    /** [text] as an https URL with a host, or null. */
    fun httpsUrl(text: String): String? = text.trim().takeIf { runCatching { URI(it) }.getOrNull()?.let { u -> u.scheme == "https" && !u.host.isNullOrEmpty() } == true }

    /** A cache file name for [id], keeping only safe characters. */
    fun fileName(id: String, extension: String): String = id.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(64) + extension

    /**
     * Downloads [url] into the cache as [name], capped at the band's file size and checked against
     * [sha256] when given; a cached copy that matches [sha256] is used without downloading. Throws
     * [DownloadException] for a bad file and [IOException] when the network fails. Cancelling the
     * caller stops the download at the next chunk and closes the connection.
     */
    suspend fun fetch(context: Context, url: String, name: String, sha256: String?, followRedirects: Boolean, onProgress: (Float) -> Unit): ByteArray =
        withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, DIR).apply { mkdirs() }
            val target = File(dir, name)
            // Parts left behind by a download that was cut off (the app stopped, say). One still being
            // written is fresh, and each download writes its own, so a retry can't take another's.
            val now = System.currentTimeMillis()
            dir.listFiles { f -> f.name.endsWith(PART) && now - f.lastModified() > STALE_PART_MS }?.forEach { it.delete() }
            if (sha256 != null && target.isFile && target.length() > 0 && target.inputStream().use { sha256(it, null) }.equals(sha256, ignoreCase = true)) {
                target.setLastModified(System.currentTimeMillis())
                onProgress(1f)
                return@withContext target.readBytes()
            }
            val part = File.createTempFile(name.take(48) + ".", PART, dir)
            try {
                val hash = download(url, part, followRedirects, onProgress)
                // Checked before the cached copy is replaced, so an empty answer can't overwrite it.
                if (part.length() == 0L) throw DownloadException(UiText(R.string.band_job_file_empty))
                if (sha256 != null && !hash.equals(sha256, ignoreCase = true)) throw DownloadException(UiText(R.string.band_job_download_damaged))
                // A cancelled download never takes the cached copy's place.
                ensureActive()
                if (!part.renameTo(target)) throw IOException("Couldn't save the download")
            } finally {
                part.delete()
            }
            prune(dir, target)
            target.readBytes()
        }

    /** Streams [url] into [to]; cancelling the caller closes the connection, which ends a read that's waiting. */
    private suspend fun download(url: String, to: File, followRedirects: Boolean, onProgress: (Float) -> Unit): String = coroutineScope {
        val conn = URL(url).openConnection() as HttpURLConnection
        val closer = launch {
            try {
                awaitCancellation()
            } finally {
                conn.disconnect()
            }
        }
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            conn.instanceFollowRedirects = followRedirects
            conn.setRequestProperty("User-Agent", USER_AGENT)
            if (conn.responseCode != HttpURLConnection.HTTP_OK) throw DownloadException(UiText(R.string.band_job_download_http, conn.responseCode))
            val total = conn.contentLengthLong
            if (total > BandFilesFormat.MAX_BYTES) throw DownloadException(UiText(R.string.band_job_file_too_big))
            var size = 0L
            conn.inputStream.use { input ->
                to.outputStream().use { out ->
                    sha256(input) { buf, n ->
                        ensureActive()
                        size += n
                        if (size > BandFilesFormat.MAX_BYTES) throw DownloadException(UiText(R.string.band_job_file_too_big))
                        out.write(buf, 0, n)
                        if (total > 0) onProgress(size.toFloat() / total)
                    }
                }
            }
        } finally {
            closer.cancel()
            conn.disconnect()
        }
    }

    private fun prune(dir: File, keep: File) {
        val now = System.currentTimeMillis()
        dir.listFiles()?.filter { it != keep }?.sortedByDescending { it.lastModified() }
            ?.filterNot { it.name.endsWith(PART) }
            ?.filterIndexed { i, f -> i >= KEEP - 1 || now - f.lastModified() > MAX_AGE_MS }
            ?.forEach { it.delete() }
    }

    /** Reads [input] to the end, passing each chunk to [onChunk]; returns its SHA-256 in hex. */
    private fun sha256(input: InputStream, onChunk: ((ByteArray, Int) -> Unit)?): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(1 shl 16)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            digest.update(buf, 0, n)
            onChunk?.invoke(buf, n)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** A part not written to for this long belongs to no download still running (reads time out after 30 s). */
    private const val STALE_PART_MS = 10L * 60 * 1000
}
