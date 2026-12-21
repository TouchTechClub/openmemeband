package club.touchtech.openmemeband.data

import android.content.Context
import android.net.Uri
import club.touchtech.openmemeband.protocol.keyimport.FoundKey
import club.touchtech.openmemeband.protocol.keyimport.MiFitnessLogs
import java.io.BufferedInputStream
import java.io.FileNotFoundException
import java.io.InputStream
import java.util.zip.ZipInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Pulls auth keys out of a Mi Fitness log export the user picked: the "Share logs" zip, a zip inside
 * it, or a single log file. Everything stays on the phone; nothing is written anywhere.
 */
object LogImport {

    suspend fun findKeys(context: Context, uri: Uri): List<FoundKey> = withContext(Dispatchers.IO) {
        val logs = MiFitnessLogs()
        val input = context.contentResolver.openInputStream(uri) ?: throw FileNotFoundException()
        BufferedInputStream(input).use { scan(it, logs, depth = 0) }
        logs.results()
    }

    private fun scan(input: BufferedInputStream, logs: MiFitnessLogs, depth: Int) {
        if (isZip(input)) {
            val zip = ZipInputStream(input)
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory) continue
                val inner = BufferedInputStream(NonClosing(zip))
                if (entry.name.endsWith(".zip", ignoreCase = true) && depth < MAX_DEPTH) {
                    scan(inner, logs, depth + 1)
                } else if (isText(entry.name)) {
                    logs.scan(inner.bufferedReader())
                }
            }
        } else {
            logs.scan(input.bufferedReader())
        }
    }

    private fun isZip(input: BufferedInputStream): Boolean {
        input.mark(4)
        val magic = ByteArray(4)
        val n = input.read(magic)
        input.reset()
        return n == 4 && magic[0] == 'P'.code.toByte() && magic[1] == 'K'.code.toByte()
    }

    /** Mi Fitness log files: `XiaomiFit.main.log`, rotations like `.log.bak.1`, and plain text. */
    private fun isText(name: String): Boolean {
        val lower = name.lowercase()
        return ".log" in lower || lower.endsWith(".txt")
    }

    /** Lets a reader consume one zip entry without closing the whole zip. */
    private class NonClosing(private val inner: InputStream) : InputStream() {
        override fun read(): Int = inner.read()
        override fun read(b: ByteArray, off: Int, len: Int): Int = inner.read(b, off, len)
        override fun close() = Unit
    }

    private const val MAX_DEPTH = 2
}
