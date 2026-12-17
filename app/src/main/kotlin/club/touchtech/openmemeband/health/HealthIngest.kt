package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.activity.ActivityCoverage
import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.activity.ActivityKind
import club.touchtech.openmemeband.protocol.activity.DailyDetailsParser
import club.touchtech.openmemeband.protocol.activity.DailySummaryParser
import club.touchtech.openmemeband.protocol.activity.ManualSamplesParser
import club.touchtech.openmemeband.protocol.activity.Parsed

/** Turns a stored raw file into table rows. Failures are recorded on the raw file, never thrown. */
class HealthIngest(private val store: HealthStore) {
    private val notParsed = java.util.concurrent.ConcurrentSkipListSet<String>()

    /** File kinds (type, subtype, version) no parser reads yet, seen since the app started. */
    val notParsedYet: Set<String> get() = notParsed.toSortedSet()

    fun ingest(file: ActivityFile) {
        val id = file.id
        val result: Parsed<*>? = runCatching {
            when (id.kind) {
                ActivityKind.DAILY_DETAILS -> DailyDetailsParser.parse(file)?.also { store.putMinutes(id.zoneOffsetSeconds, it.value) }
                ActivityKind.DAILY_SUMMARY -> DailySummaryParser.parse(file)?.also {
                    store.putSummary(it.value, store.receivedAt(id) ?: System.currentTimeMillis() / 1000)
                }
                ActivityKind.MANUAL_SAMPLES -> ManualSamplesParser.parse(file)?.also { store.putManual(it.value) }
                ActivityKind.SLEEP_DETAILS, ActivityKind.SLEEP_STAGES -> SleepIngest.ingest(store, file)
                ActivityKind.WORKOUT_SUMMARY, ActivityKind.WORKOUT_DETAILS, ActivityKind.WORKOUT_GPS -> WorkoutIngest.ingest(store, file)
                ActivityKind.OTHER -> null
            }
        }.getOrElse {
            LogBook.w("Activity: parsing ${id.kind.label} v${id.version} failed", it)
            store.markParsed(id, ok = false, note = "${it.javaClass.simpleName}: ${it.message}")
            return
        }
        if (result == null) {
            // The note stays "no parser" either way: the device report's file census counts by it.
            val unknown = ActivityCoverage.notParsedYet(id)
            if (unknown != null) {
                notParsed += unknown
                LogBook.i("Activity: $unknown not parsed yet; kept raw")
            } else {
                LogBook.i("Activity: ${ActivityCoverage.label(id)} has a parser but gave nothing; kept raw")
            }
            store.markParsed(id, ok = false, note = "no parser")
            return
        }
        result.notes.forEach { LogBook.w("Activity: $it") }
        result.census?.let { LogBook.i("Activity: $it") }
        val count = (result.value as? Collection<*>)?.size
        LogBook.i("Activity: parsed ${id.kind.label} v${id.version}${count?.let { ", $it records" } ?: ""}")
        store.markParsed(id, ok = true, note = result.notes.joinToString("; ").ifEmpty { null })
    }
}
