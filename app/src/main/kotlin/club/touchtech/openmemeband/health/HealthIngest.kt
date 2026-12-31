package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.activity.ActivityCoverage
import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.activity.ActivityFileId
import club.touchtech.openmemeband.protocol.activity.ActivityKind
import club.touchtech.openmemeband.protocol.activity.DailyDetailsParser
import club.touchtech.openmemeband.protocol.activity.DailySummaryParser
import club.touchtech.openmemeband.protocol.activity.HealthAlertParser
import club.touchtech.openmemeband.protocol.activity.HrRecoveryParser
import club.touchtech.openmemeband.protocol.activity.ManualSamplesParser
import club.touchtech.openmemeband.protocol.activity.Parsed

/** Turns a stored raw file into table rows. Failures are recorded on the raw file, never thrown. */
class HealthIngest(private val store: HealthStore) {
    private val notParsed = java.util.concurrent.ConcurrentSkipListSet<String>()

    /** File kinds (type, subtype, version) no parser reads yet, seen since the app started. */
    val notParsedYet: Set<String> get() = notParsed.toSortedSet()

    /**
     * Parses [file] into the tables and records the result on the raw file. A [IngestOutcome.FAILED]
     * file is marked unparsed, so a later replay can try it again.
     */
    fun ingest(file: ActivityFile): IngestOutcome {
        val id = file.id
        val result: Parsed<*>? = runCatching {
            when (id.kind) {
                ActivityKind.DAILY_DETAILS -> DailyDetailsParser.parse(file)?.also { store.putMinutes(id.zoneOffsetSeconds, it.value) }
                ActivityKind.DAILY_SUMMARY -> DailySummaryParser.parse(file)?.also {
                    store.putSummary(it.value, store.receivedAt(id) ?: System.currentTimeMillis() / 1000)
                }
                ActivityKind.MANUAL_SAMPLES -> ManualSamplesParser.parse(file)?.also { store.putManual(it.value) }
                ActivityKind.SLEEP_DETAILS, ActivityKind.SLEEP_STAGES, ActivityKind.SLEEP_NAP -> SleepIngest.ingest(store, file)
                ActivityKind.WORKOUT_SUMMARY, ActivityKind.WORKOUT_DETAILS, ActivityKind.WORKOUT_GPS -> WorkoutIngest.ingest(store, file)
                // Read again from the raw file when it's shown (see WorkoutRecovery); parsed here to log what it held.
                ActivityKind.WORKOUT_HR_RECOVERY -> HrRecoveryParser.parse(file)
                ActivityKind.HEALTH_ALERTS -> HealthAlertParser.parse(file)?.also { store.putAlerts(id.zoneOffsetSeconds, it.value, id.key()) }
                ActivityKind.OTHER -> null
            }
        }.getOrElse {
            LogBook.w("Activity: parsing ${id.kind.label} v${id.version} failed", it)
            mark(id, ok = false, note = "${it.javaClass.simpleName}: ${it.message}")
            return IngestOutcome.FAILED
        }
        if (result == null) {
            val unknown = ActivityCoverage.notParsedYet(id)
            if (unknown != null) {
                notParsed += unknown
                LogBook.i("Activity: $unknown not parsed yet; kept raw")
            } else {
                LogBook.i("Activity: ${ActivityCoverage.label(id)} has a parser but gave nothing; kept raw")
            }
            return if (mark(id, ok = false, note = "no parser")) IngestOutcome.NOT_PARSED else IngestOutcome.FAILED
        }
        result.notes.forEach { LogBook.w("Activity: $it") }
        result.census?.let { LogBook.i("Activity: $it") }
        val count = (result.value as? Collection<*>)?.size
        LogBook.i("Activity: parsed ${id.kind.label} v${id.version}${count?.let { ", $it records" } ?: ""}")
        if (!mark(id, ok = true, note = result.notes.joinToString("; ").ifEmpty { null })) return IngestOutcome.FAILED
        return if (count == 0 && result.notes.isNotEmpty()) IngestOutcome.MALFORMED else IngestOutcome.PARSED
    }

    /** Records the result on the raw file; false when the database refused. */
    private fun mark(id: ActivityFileId, ok: Boolean, note: String?): Boolean = runCatching { store.markParsed(id, ok, note) }
        .onFailure { LogBook.w("Activity: recording the result for ${id.kind.label} failed", it) }
        .isSuccess
}
