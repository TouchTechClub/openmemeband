package club.touchtech.openmemeband.diagnostics

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Executors

/**
 * The app's own log: a short in-memory tail for the UI, plus a file that survives restarts and
 * crashes so a shared log covers the whole night, not just since the last launch.
 *
 * Never log secrets (the auth key) or message contents (notification text); log sizes and ids instead.
 */
object LogBook {
    private const val TAG = "OpenMemeBand"
    private const val UI_LINES = 200
    private const val MAX_FILE_BYTES = 1_500_000L

    private val _tail = MutableStateFlow<List<String>>(emptyList())
    val tail: StateFlow<List<String>> = _tail.asStateFlow()

    private val writer = Executors.newSingleThreadExecutor { Thread(it, "logbook").apply { isDaemon = true } }
    private var file: File? = null
    private val SHORT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT)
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
        _tail.update { (it + "${SHORT.format(LocalTime.now())}  $line").takeLast(UI_LINES) }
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

    fun clearTail() = _tail.update { emptyList() }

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
