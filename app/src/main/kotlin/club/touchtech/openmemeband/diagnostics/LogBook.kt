package club.touchtech.openmemeband.diagnostics

import android.content.Context
import android.util.Log
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Executors

/**
 * The app's own log: a file that survives restarts and crashes, so a shared log covers the whole
 * night, not just since the last launch.
 *
 * Never log secrets (the auth key) or message contents (notification text); log sizes and ids instead.
 */
object LogBook {
    private const val TAG = "OpenMemeBand"
    private const val MAX_FILE_BYTES = 1_500_000L

    private val writer = Executors.newSingleThreadExecutor { Thread(it, "logbook").apply { isDaemon = true } }
    private var file: File? = null
    private val LONG: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS", Locale.ROOT)

    fun init(context: Context) {
        file = File(context.filesDir, "logs/app.log").also { it.parentFile?.mkdirs() }
        installCrashHandler()
    }

    fun i(line: String) = write("I", line)

    fun w(line: String, error: Throwable? = null) =
        write("W", if (error != null) "$line: ${error.javaClass.simpleName}: ${error.message}" else line)

    private fun write(level: String, line: String) {
        if (level == "W") Log.w(TAG, line) else Log.i(TAG, line)
        val stamped = "${LONG.format(LocalDateTime.now())} $level $line\n"
        val target = file ?: return
        writer.execute {
            runCatching {
                if (target.length() > MAX_FILE_BYTES) {
                    // Keep one previous generation so a rotation never loses the recent past.
                    target.copyTo(File(target.parentFile, "app.1.log"), overwrite = true)
                    target.writeText("")
                }
                target.appendText(stamped)
            }
        }
    }

    /** Both generations, oldest first. */
    fun fileContents(): String {
        val dir = file?.parentFile ?: return ""
        return listOf("app.1.log", "app.log").map { File(dir, it) }.filter { it.exists() }
            .joinToString("") { runCatching { it.readText() }.getOrDefault("") }
    }

    private fun installCrashHandler() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            // Written synchronously: the process is about to die.
            runCatching {
                file?.appendText(
                    "${LONG.format(LocalDateTime.now())} E CRASH in ${thread.name}: ${Log.getStackTraceString(error)}\n",
                )
            }
            previous?.uncaughtException(thread, error)
        }
    }
}
