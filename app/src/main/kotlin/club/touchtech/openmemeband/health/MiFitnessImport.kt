package club.touchtech.openmemeband.health

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.health.SleepIngest.toStore
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.mifitness.ExportRecord
import club.touchtech.openmemeband.protocol.mifitness.MiFitnessExport
import java.io.BufferedInputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.lingala.zip4j.exception.ZipException
import net.lingala.zip4j.io.inputstream.ZipInputStream

/**
 * Imports history from a Mi Fitness personal-data export (docs/protocol/spec-mi-fitness-export.md):
 * the password-protected zip(s), or CSVs the user already unzipped. Everything is read from the files
 * the user picks; nothing is fetched (the export's route links point at a Xiaomi server, so routes are
 * left out). The log gets structure only: member names, encryption, row and key counts. Never values.
 */
class MiFitnessImport(private val context: Context, private val store: HealthStore, private val scope: CoroutineScope) {
    data class State(
        val running: Boolean = false,
        val step: String? = null,
        val records: Int = 0,
        val result: String? = null,
        val error: String? = null,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()
    private var job: Job? = null

    private class Counts {
        var minutes = 0
        var days = 0
        var manual = 0
        val sleeps = mutableSetOf<Long>()
        val dailyDetails = mutableListOf<ExportRecord.SleepDetails>()
        val dailyScores = mutableListOf<ExportRecord.SleepScore>()
        var workouts = 0
        var workoutsSkipped = 0
        var scores = 0
        var vo2 = 0
        var tables = 0
    }

    /** Starts an import of [uris]. [password] is used for this run only and wiped afterwards. */
    fun start(uris: List<Uri>, password: CharArray, afterImport: suspend () -> Unit) {
        if (job?.isActive == true) {
            password.fill(' ')
            return
        }
        job = scope.launch(Dispatchers.IO) {
            _state.value = State(running = true, step = context.getString(R.string.import_step_opening))
            val counts = Counts()
            val stats = MiFitnessExport.Stats()
            val zone = ZoneId.systemDefault()
            try {
                for (uri in uris) {
                    val name = displayName(uri) ?: "file"
                    val table = MiFitnessExport.tableOf(name)
                    if (name.lowercase().endsWith(".csv")) {
                        if (table == null) {
                            LogBook.i("Import: skipped a CSV that isn't one of the health tables")
                            continue
                        }
                        context.contentResolver.openInputStream(uri)?.use { readTable(table, it, zone, counts, stats) }
                    } else {
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            readZip(input, password) { member, csv -> readTable(member, csv, zone, counts, stats) }
                        }
                    }
                }
                // ZIP members and separately picked CSVs can arrive in either order.
                if (counts.dailyDetails.isNotEmpty() || counts.dailyScores.isNotEmpty()) {
                    store.importBatch { w ->
                        counts.dailyDetails.forEach { if (w.sleepDetails(it)) counts.sleeps += it.bedtime }
                        counts.dailyScores.forEach {
                            if (w.sleepScore(it.bedtime, it.score)) {
                                counts.sleeps += it.bedtime
                                counts.scores++
                            }
                        }
                    }
                }
                store.notifyChanged()
                LogBook.i("Import: $stats")
                val res = context.resources
                val summary = buildList {
                    if (counts.minutes > 0) add(res.getQuantityString(R.plurals.import_count_minutes, counts.minutes, counts.minutes))
                    if (counts.days > 0) add(res.getQuantityString(R.plurals.import_count_days, counts.days, counts.days))
                    if (counts.sleeps.isNotEmpty()) {
                        add(
                            if (counts.scores > 0) {
                                res.getQuantityString(R.plurals.import_count_sleeps_scored, counts.sleeps.size, counts.sleeps.size, counts.scores)
                            } else {
                                res.getQuantityString(R.plurals.import_count_sleeps, counts.sleeps.size, counts.sleeps.size)
                            },
                        )
                    }
                    if (counts.workouts > 0) add(res.getQuantityString(R.plurals.import_count_workouts, counts.workouts, counts.workouts))
                    if (counts.manual > 0) add(res.getQuantityString(R.plurals.import_count_manual, counts.manual, counts.manual))
                    if (counts.vo2 > 0) add(res.getQuantityString(R.plurals.import_count_vo2, counts.vo2, counts.vo2))
                }
                val result = when {
                    counts.tables == 0 -> context.getString(R.string.import_result_no_tables)
                    summary.isEmpty() -> context.getString(R.string.import_result_nothing)
                    counts.workoutsSkipped > 0 -> context.getString(
                        R.string.import_result_imported_skipped,
                        summary.joinToString(),
                        res.getQuantityString(R.plurals.import_count_workouts_skipped, counts.workoutsSkipped, counts.workoutsSkipped),
                    )
                    else -> context.getString(R.string.import_result_imported, summary.joinToString())
                }
                LogBook.i("Import: ${counts.tables} tables, ${counts.minutes} min, ${counts.days} days, ${counts.sleeps.size} sleeps, ${counts.workouts} workouts (${counts.workoutsSkipped} skipped)")
                _state.value = State(result = result)
                runCatching { afterImport() }.onFailure { LogBook.w("After-import step failed", it) }
            } catch (e: ZipException) {
                val wrong = e.type == ZipException.Type.WRONG_PASSWORD || e.type == ZipException.Type.CHECKSUM_MISMATCH
                LogBook.w("Import: zip error ${e.type}")
                if (counts.tables > 0) store.notifyChanged()
                _state.value = State(
                    error = if (wrong) context.getString(R.string.import_err_wrong_password) else context.getString(R.string.import_err_zip, e.type.name),
                )
            } catch (e: Exception) {
                LogBook.w("Import failed", e)
                if (counts.tables > 0) store.notifyChanged()
                _state.value = State(error = context.getString(R.string.import_err_failed, e.javaClass.simpleName))
            } finally {
                password.fill(' ')
            }
        }
    }

    private fun displayName(uri: Uri): String? =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }

    private fun readTable(table: MiFitnessExport.Table, input: InputStream, zone: ZoneId, counts: Counts, stats: MiFitnessExport.Stats) {
        counts.tables++
        _state.update { it.copy(step = context.getString(R.string.import_step_reading, label(table))) }
        val now = System.currentTimeMillis() / 1000
        val batch = ArrayList<ExportRecord>(BATCH)
        fun flush() {
            if (batch.isEmpty()) return
            store.importBatch { w -> batch.forEach { write(w, it, zone, counts) } }
            batch.clear()
            _state.update { it.copy(records = stats.records) }
        }
        MiFitnessExport.read(table, input, now, stats) { r ->
            batch += r
            if (batch.size >= BATCH) flush()
        }
        flush()
    }

    private fun label(table: MiFitnessExport.Table): String = context.getString(
        when (table) {
            MiFitnessExport.Table.FITNESS_DATA -> R.string.import_table_fitness
            MiFitnessExport.Table.DAILY -> R.string.import_table_daily
            MiFitnessExport.Table.WORKOUTS -> R.string.import_table_workouts
        },
    )

    private fun offset(zone: ZoneId, t: Long) = zone.rules.getOffset(Instant.ofEpochSecond(t)).totalSeconds

    /**
     * A daily row's Time is most likely local midnight; if it falls exactly on a UTC midnight, read it
     * as a UTC date instead (spec §3 rule 3, unconfirmed). Returns local midnight of that date here.
     */
    private fun dayStart(anchor: Long, zone: ZoneId): Long {
        val date = if (Math.floorMod(anchor, 86_400L) == 0L) {
            Instant.ofEpochSecond(anchor).atOffset(ZoneOffset.UTC).toLocalDate()
        } else {
            Instant.ofEpochSecond(anchor).atZone(zone).toLocalDate()
        }
        return date.atStartOfDay(zone).toEpochSecond()
    }

    private fun write(w: HealthStore.ImportWriter, r: ExportRecord, zone: ZoneId, counts: Counts) {
        when (r) {
            is ExportRecord.Minute -> {
                w.minute(r.time, offset(zone, r.time), r.steps, r.distanceM, r.kcal, r.heartRate, r.spo2, r.stress)
                counts.minutes++
            }
            is ExportRecord.Manual -> {
                w.manual(r.time, r.kind, r.value)
                counts.manual++
            }
            is ExportRecord.SleepScore -> counts.dailyScores += r
            is ExportRecord.SleepDetails -> counts.dailyDetails += r
            is ExportRecord.Vo2Max -> if (w.vo2(r.time, r.value, r.level)) counts.vo2++
            is ExportRecord.Daily -> {
                val start = dayStart(r.dayAnchor, zone)
                val standing = r.standHours?.let { if (it >= 24) 0xFFFFFF else (1 shl it) - 1 }
                w.day(
                    start,
                    offset(zone, start),
                    listOf(
                        r.steps, r.kcal, r.restingHr, r.avgHr, r.minHr, r.maxHr, r.avgStress, r.minStress, r.maxStress,
                        r.avgSpo2, r.minSpo2, r.maxSpo2, standing,
                    ),
                )
                w.dayTraining(
                    start,
                    offset(zone, start),
                    listOf(
                        r.loadDay, r.loadWeek, r.loadLevel, r.vitalityTotal, r.vitalityLow, r.vitalityMedium, r.vitalityHigh,
                        r.vitalitySuggestedType, r.vitalitySuggestedMin,
                    ),
                )
                counts.days++
            }
            is ExportRecord.Sleep -> {
                val s = r.session
                val tz = if (r.zoneKnown) s.zoneOffsetSeconds else offset(zone, s.start)
                val sleep = s.toStore().copy(
                    tz = tz,
                    deepMin = s.deepMin ?: s.segments.minutesOf(SleepStage.DEEP),
                    lightMin = s.lightMin ?: s.segments.minutesOf(SleepStage.LIGHT),
                    remMin = s.remMin ?: s.segments.minutesOf(SleepStage.REM),
                    awakeMin = s.awakeMin ?: s.segments.minutesOf(SleepStage.AWAKE),
                )
                if (w.sleep(sleep, s.segments.map { HealthStore.Stage(it.start, it.end, it.stage) })) counts.sleeps += s.start
            }
            is ExportRecord.Workout -> {
                val added = w.workout(
                    HealthStore.Workout(
                        start = r.start,
                        end = r.end,
                        tz = r.zoneOffsetSeconds ?: offset(zone, r.start),
                        sport = r.sport,
                        fileSubtype = r.protoType ?: 0,
                        durationS = r.durationS,
                        distanceM = r.distanceM,
                        kcal = r.kcal,
                        avgHr = r.avgHr,
                        maxHr = r.maxHr,
                        minHr = r.minHr,
                        steps = r.steps,
                        avgPaceS = r.avgPaceS,
                        avgCadence = r.avgCadence,
                        ascentM = r.ascentM,
                        descentM = r.descentM,
                        load = r.load,
                        effect = r.effect,
                        vo2max = r.vo2max,
                        vo2maxLevel = r.vo2maxLevel,
                        recoveryHours = r.recoveryHours,
                        anaerobicEffect = r.anaerobicEffect,
                        loadLevel = r.loadLevel,
                        hrZones = r.hrZones,
                    ),
                )
                if (added) counts.workouts++ else counts.workoutsSkipped++
            }
        }
    }

    private fun List<club.touchtech.openmemeband.protocol.activity.SleepSegment>.minutesOf(stage: SleepStage): Int? =
        filter { it.stage == stage }.takeIf { it.isNotEmpty() }?.sumOf { (it.end - it.start).toInt() }?.div(60)

    companion object {
        private const val BATCH = 5_000

        internal fun readZip(input: InputStream, password: CharArray, readTable: (MiFitnessExport.Table, InputStream) -> Unit) {
            ZipInputStream(BufferedInputStream(input, 1 shl 16), password.takeIf { it.isNotEmpty() }).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.isDirectory) continue
                    val table = MiFitnessExport.tableOf(entry.fileName) ?: continue
                    LogBook.i("Import: reading ${table.suffix} (encrypted ${entry.isEncrypted}, ${entry.encryptionMethod})")
                    // The CSV reader closes what it reads; keep the zip open for the next member.
                    readTable(table, object : FilterInputStream(zip) { override fun close() = Unit })
                }
            }
        }
    }
}
