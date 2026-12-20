package club.touchtech.openmemeband.diagnostics

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.FileProvider
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkState
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * Builds one text file with everything needed to debug a test run and opens the share sheet.
 * Contains no auth key and no notification contents, and no full MAC or device name: people attach
 * it to public issues, so [LogRedaction] shortens MACs and puts the model's name in place of the
 * band's own.
 */
object LogExport {

    suspend fun share(context: Context) {
        val file = withContext(Dispatchers.IO) { write(context) }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, file.name)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private suspend fun write(context: Context): File {
        val manager = context.bandManager
        val stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT).format(LocalDateTime.now())
        val dir = File(context.cacheDir, "shared").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        val file = File(dir, "openmemeband-log-$stamp.txt")
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        val features = manager.featureReport()
        val bandName = runCatching { manager.settings.settings.first().band?.name }.getOrNull()
        val text = buildString {
            appendLine("OpenMemeBand ${info.versionName} (${info.longVersionCode})")
            appendLine("Phone: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("Exported: $stamp")
            appendLine("Link: ${describe(manager.link.value)}")
            appendLine()
            appendLine("== Feature status ==")
            features.forEach { appendLine(it) }
            appendLine()
            appendLine("== Band messages not handled yet (newest first; text replaced by its length) ==")
            manager.connection.inbox.value.forEach {
                appendLine("${it.time}  ${it.type}/${it.subtype}")
                appendLine(it.redactedDump.prependIndent("    "))
            }
            appendLine()
            appendLine("== Log ==")
            append(LogBook.fileContents())
            appendLine()
            appendLine("== logcat warnings and errors (this process) ==")
            append(ownLogcat())
        }
        file.writeText(LogRedaction.redact(text, listOf(bandName)))
        return file
    }

    private fun describe(state: LinkState): String = when (state) {
        is LinkState.Connected -> "connected; ${state.info?.model} fw ${state.info?.firmware}; battery ${state.battery?.levelPercent}%"
        else -> state.toString()
    }

    private fun ownLogcat(): String = runCatching {
        // Warnings and errors only (crashes, system complaints); our own lines are already in the log above.
        val process = ProcessBuilder("logcat", "-d", "-t", "2000", "--pid=${android.os.Process.myPid()}", "*:W")
            .redirectErrorStream(true)
            .start()
        process.inputStream.bufferedReader().use { it.readText() }
    }.getOrElse { "logcat unavailable: ${it.message}" }
}
