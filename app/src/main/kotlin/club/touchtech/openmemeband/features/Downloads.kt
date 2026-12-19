package club.touchtech.openmemeband.features

import android.content.Context
import club.touchtech.openmemeband.protocol.features.BandFilesFormat
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A download that can't be used; [message] is for the install card. */
class DownloadException(message: String) : Exception(message)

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
     * [DownloadException] for a bad file and [IOException] when the network fails.
     */
    suspend fun fetch(context: Context, url: String, name: String, sha256: String?, followRedirects: Boolean, onProgress: (Float) -> Unit): ByteArray =
        withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, DIR).apply { mkdirs() }
            val target = File(dir, name)
            dir.listFiles { f -> f.name.endsWith(PART) }?.forEach { it.delete() }
            if (sha256 != null && target.isFile && target.length() > 0 && target.inputStream().use { sha256(it, null) }.equals(sha256, ignoreCase = true)) {
                target.setLastModified(System.currentTimeMillis())
                onProgress(1f)
                return@withContext target.readBytes()
            }
            val part = File(dir, name + PART)
            try {
                val hash = download(url, part, followRedirects, onProgress)
                // Checked before the cached copy is replaced, so an empty answer can't overwrite it.
                if (part.length() == 0L) throw DownloadException("The file is empty")
                if (sha256 != null && !hash.equals(sha256, ignoreCase = true)) throw DownloadException("The download didn't match its checksum. Try again.")
                if (!part.renameTo(target)) throw IOException("Couldn't save the download")
            } finally {
                part.delete()
            }
            prune(dir, target)
            target.readBytes()
        }

    private fun download(url: String, to: File, followRedirects: Boolean, onProgress: (Float) -> Unit): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            conn.instanceFollowRedirects = followRedirects
            conn.setRequestProperty("User-Agent", USER_AGENT)
            if (conn.responseCode != HttpURLConnection.HTTP_OK) throw DownloadException("The server answered HTTP ${conn.responseCode}")
            val total = conn.contentLengthLong
            if (total > BandFilesFormat.MAX_BYTES) throw DownloadException(TOO_BIG)
            var size = 0L
            return conn.inputStream.use { input ->
                to.outputStream().use { out ->
                    sha256(input) { buf, n ->
                        size += n
                        if (size > BandFilesFormat.MAX_BYTES) throw DownloadException(TOO_BIG)
                        out.write(buf, 0, n)
                        if (total > 0) onProgress(size.toFloat() / total)
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun prune(dir: File, keep: File) {
        val now = System.currentTimeMillis()
        dir.listFiles()?.filter { it != keep }?.sortedByDescending { it.lastModified() }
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

    private const val TOO_BIG = "The file is too big for the band"
}
