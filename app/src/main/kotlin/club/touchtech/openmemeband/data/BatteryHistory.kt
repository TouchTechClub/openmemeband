package club.touchtech.openmemeband.data

import android.content.Context
import club.touchtech.openmemeband.diagnostics.LogBook
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * The band's battery readings of the last [KEEP_DAYS] days, kept on this phone in a small file: the
 * band's address on the first line, then one "time,level,charging" line per reading. Started once
 * from the Application, so it notes readings whether or not a screen is open.
 */
class BatteryHistory(context: Context, readings: Flow<BatteryReading>, private val lastSeen: LastSeenStore) {
    private val file = File(context.filesDir, "battery.csv")

    // One at a time and in order: everything below runs on this.
    @OptIn(ExperimentalCoroutinesApi::class)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    private val _samples = MutableStateFlow<List<BatterySample>?>(null)

    /** Oldest first; null until the file has been read. */
    val samples: StateFlow<List<BatterySample>?> = _samples.asStateFlow()

    /** The band the readings are of; readings of any other are ignored. Null until the first one. */
    private var owner: String? = null

    init {
        scope.launch {
            load()
            readings.collect(::add)
        }
    }

    /** Starts over, when the band at [address] is chosen instead. */
    fun forget(address: String) {
        scope.launch {
            owner = address
            _samples.value = emptyList()
            write(emptyList())
        }
    }

    private fun load() {
        val oldest = now() - KEEP_DAYS * BatteryCharges.DAY_S
        val lines = if (file.isFile) runCatching { file.readLines() }.getOrDefault(emptyList()) else null
        val kept = if (lines == null) {
            // First run with a history: the app's own log still has recent readings. It doesn't say
            // which band they were from, so only when there has only ever been one.
            if (lastSeen.switchedBands) emptyList() else runCatching { fromLog(LogBook.fileContents(), ZoneId.systemDefault()) }.getOrDefault(emptyList())
        } else {
            owner = lines.firstOrNull()?.takeIf { it.isNotBlank() }
            lines.drop(1).mapNotNull(::parse)
        }.filter { it.at >= oldest }.sortedBy { it.at }
        _samples.value = kept
        // Also drops what is too old or was cut off mid-write.
        if (lines == null || kept.size != lines.size - 1) write(kept)
    }

    private fun add(reading: BatteryReading) {
        val band = owner
        if (band != null && !band.equals(reading.address, ignoreCase = true)) return
        val sample = BatterySample(reading.at, reading.status.levelPercent.coerceIn(0, 100), reading.status.charging)
        val old = _samples.value.orEmpty()
        val last = old.lastOrNull { it.at <= sample.at }
        // A refresh by hand right after a reading that said the same.
        if (last != null && last.level == sample.level && last.charging == sample.charging && sample.at - last.at in 0 until REPEAT_S) return
        // Later readings than this one mean the phone's clock was changed; which of them are wrong
        // can't be told, so all stay, and those still in the future are left out where they're used.
        val new = if (last === old.lastOrNull()) old + sample else (old + sample).sortedBy { it.at }
        _samples.value = new
        if (band == null) {
            owner = reading.address
            write(new)
        } else {
            runCatching { file.appendText(line(sample)) }.onFailure { LogBook.w("Battery history not saved", it) }
        }
    }

    private fun write(samples: List<BatterySample>) {
        runCatching {
            val tmp = File(file.path + ".tmp")
            tmp.writeText(samples.joinToString("", prefix = "${owner.orEmpty()}\n", transform = ::line))
            if (!tmp.renameTo(file)) error("can't replace the file")
        }.onFailure { LogBook.w("Battery history not saved", it) }
    }

    companion object {
        private const val KEEP_DAYS = 90L
        private const val REPEAT_S = 600L

        private fun now() = System.currentTimeMillis() / 1000

        /** "2026-12-01 21:12:04.120 I Battery: 40%, charging", as BandConnection logs a reading. */
        private val LOG_LINE = Regex("""^(\d{4}-\d\d-\d\d) (\d\d:\d\d:\d\d)\.\d+ I Battery: (\d{1,3})%(, charging)?""")

        internal fun line(s: BatterySample): String = "${s.at},${s.level},${when (s.charging) { true -> "1"; false -> "0"; null -> "" }}\n"

        /** The reading on [line]; null when it isn't a whole one. */
        internal fun parse(line: String): BatterySample? {
            val parts = line.split(',')
            if (parts.size != 3) return null
            return BatterySample(
                at = parts[0].toLongOrNull() ?: return null,
                level = parts[1].toIntOrNull()?.takeIf { it in 0..100 } ?: return null,
                charging = when (parts[2]) { "1" -> true; "0" -> false; else -> null },
            )
        }

        /** The battery readings in the app's own log, whose times are in [zone]. */
        internal fun fromLog(log: String, zone: ZoneId): List<BatterySample> = log.lineSequence().mapNotNull { line ->
            val (date, time, level, charging) = LOG_LINE.find(line)?.destructured ?: return@mapNotNull null
            val at = runCatching { LocalDateTime.parse("${date}T$time").atZone(zone).toEpochSecond() }.getOrNull() ?: return@mapNotNull null
            BatterySample(at, level.toInt().coerceAtMost(100), if (charging.isEmpty()) null else true)
        }.toList()
    }
}
