package club.touchtech.openmemeband.health

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.activity.ActivityFileId
import club.touchtech.openmemeband.protocol.activity.AlertKind
import club.touchtech.openmemeband.protocol.activity.AlertReading
import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.protocol.activity.DailyTotals
import club.touchtech.openmemeband.protocol.activity.HealthAlert
import club.touchtech.openmemeband.protocol.activity.ManualKind
import club.touchtech.openmemeband.protocol.activity.ManualSample
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.activity.WorkoutSegment
import club.touchtech.openmemeband.protocol.mifitness.ExportRecord
import club.touchtech.openmemeband.protocol.mifitness.MiFitnessExport
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Everything synced off the band, kept only on this phone. Raw files are kept so a better parser
 * can redo the tables later; the tables are derived and can be rebuilt from them.
 */
class HealthStore private constructor(context: Context) : SQLiteOpenHelper(context, "health.db", null, VERSION) {
    private val _changes = MutableStateFlow(0L)

    /** Bumps whenever data changes, so screens can reload. */
    val changes: StateFlow<Long> = _changes.asStateFlow()

    fun notifyChanged() {
        _changes.value = System.currentTimeMillis()
    }

    /**
     * Copies the database file (and its write-ahead log, if any) into [dir] as a consistent
     * snapshot for a backup: the log is folded in first, then the copy is made inside an exclusive
     * transaction, so no other write can land halfway through.
     */
    fun snapshotTo(dir: File) {
        val db = writableDatabase
        runCatching { db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() } }
        dir.mkdirs()
        db.beginTransaction()
        try {
            val main = File(db.path)
            main.copyTo(File(dir, "health.db"), overwrite = true)
            val wal = File(db.path + "-wal")
            if (wal.isFile && wal.length() > 0) wal.copyTo(File(dir, "health.db-wal"), overwrite = true)
        } finally {
            db.endTransaction()
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE raw_files (key TEXT PRIMARY KEY, ts INTEGER, tz INTEGER, version INTEGER, type INTEGER, " +
                "subtype INTEGER, detail INTEGER, bytes BLOB, received_at INTEGER, parsed INTEGER, note TEXT)",
        )
        db.execSQL(
            "CREATE TABLE minutes (ts INTEGER PRIMARY KEY, tz INTEGER, steps INTEGER, distance INTEGER, active_kcal INTEGER, " +
                "total_kcal INTEGER, hr INTEGER, spo2 INTEGER, stress INTEGER, energy INTEGER, intensity INTEGER, abnormal INTEGER)",
        )
        db.execSQL(
            "CREATE TABLE summaries (ts INTEGER PRIMARY KEY, tz INTEGER, steps INTEGER, active_kcal INTEGER, total_kcal INTEGER, " +
                "resting_hr INTEGER, max_hr INTEGER, min_hr INTEGER, avg_hr INTEGER, avg_stress INTEGER, max_stress INTEGER, " +
                "min_stress INTEGER, standing_mask INTEGER, max_spo2 INTEGER, min_spo2 INTEGER, avg_spo2 INTEGER, " +
                "vitality_total INTEGER, vitality_today INTEGER, load_day INTEGER, load_week INTEGER, $SUMMARY_V2, $SUMMARY_V4)",
        )
        db.execSQL("CREATE TABLE manual (ts INTEGER, kind INTEGER, value INTEGER, value2 INTEGER, PRIMARY KEY (ts, kind))")
        db.execSQL(
            "CREATE TABLE sleep (start INTEGER PRIMARY KEY, end_ts INTEGER, tz INTEGER, deep_min INTEGER, light_min INTEGER, " +
                "rem_min INTEGER, awake_min INTEGER, score INTEGER, avg_hr INTEGER, avg_spo2 INTEGER, is_nap INTEGER, file TEXT, source INTEGER, $SLEEP_V6, $SLEEP_V8)",
        )
        db.execSQL("CREATE TABLE sleep_stages (session INTEGER, start INTEGER, end_ts INTEGER, stage INTEGER, PRIMARY KEY (session, start))")
        db.execSQL(
            "CREATE TABLE workouts (start INTEGER PRIMARY KEY, end_ts INTEGER, tz INTEGER, sport INTEGER, file_subtype INTEGER, " +
                "duration_s INTEGER, distance_m INTEGER, kcal INTEGER, avg_hr INTEGER, max_hr INTEGER, min_hr INTEGER, " +
                "steps INTEGER, avg_pace_s INTEGER, avg_cadence INTEGER, ascent_m INTEGER, descent_m INTEGER, " +
                "load INTEGER, effect REAL, file TEXT, phone_gps INTEGER DEFAULT 0, $WORKOUT_V2, $WORKOUT_V7, $WORKOUT_V8)",
        )
        db.execSQL(
            "CREATE TABLE workout_samples (workout INTEGER, ts INTEGER, hr INTEGER, speed REAL, cadence INTEGER, $SAMPLE_V7, " +
                "PRIMARY KEY (workout, ts))",
        )
        db.execSQL(SEGMENTS_TABLE)
        db.execSQL(
            "CREATE TABLE route (workout INTEGER, ts INTEGER, lat REAL, lon REAL, alt REAL, accuracy REAL, source INTEGER, " +
                "PRIMARY KEY (workout, ts, source))",
        )
        db.execSQL(VO2_TABLE)
        db.execSQL(HRV_TABLE)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            // Training metrics the parsers read but the tables dropped; ActivitySyncer backfills them from raw files.
            SUMMARY_V2.split(", ").forEach { db.execSQL("ALTER TABLE summaries ADD COLUMN $it") }
            WORKOUT_V2.split(", ").forEach { db.execSQL("ALTER TABLE workouts ADD COLUMN $it") }
            db.execSQL(VO2_TABLE)
        }
        if (oldVersion < 3) {
            // Nightly HRV computed from the sleep files' RR intervals; ActivitySyncer backfills it from raw files.
            db.execSQL(HRV_TABLE)
        }
        if (oldVersion < 4) {
            // Pre-reset daily totals and last raw band counters so mid-day band resets don't wipe the day.
            SUMMARY_V4.split(", ").forEach { db.execSQL("ALTER TABLE summaries ADD COLUMN $it") }
        }
        if (oldVersion < 5) {
            // Clear false reset offsets written by the overly sensitive v4 reset check when the band's
            // raw counters already account for the day's recorded per-minute activity.
            db.execSQL(
                "UPDATE summaries SET " +
                    "steps = COALESCE(steps_band, steps), " +
                    "active_kcal = COALESCE(kcal_band, active_kcal), " +
                    "steps_offset = 0, kcal_offset = 0 " +
                    "WHERE (steps_offset > 0 OR kcal_offset > 0) AND steps_band IS NOT NULL " +
                    "AND (SELECT COALESCE(SUM(steps), 0) FROM minutes WHERE ts >= summaries.ts AND ts < summaries.ts + 86400) <= steps_band + 50 " +
                    "AND (kcal_band IS NULL OR kcal_band * 3 >= " +
                    "(SELECT COALESCE(SUM(CASE WHEN active_kcal > 1 THEN active_kcal - 1 ELSE 0 END), 0) " +
                    "FROM minutes WHERE ts >= summaries.ts AND ts < summaries.ts + 86400) * 2)",
            )
        }
        if (oldVersion < 6) {
            // All-day sleep v5 details (efficiency, latency, time in bed, bed times) and v6 band HRV; ActivitySyncer backfills them from raw files.
            SLEEP_V6.split(", ").forEach { db.execSQL("ALTER TABLE sleep ADD COLUMN $it") }
        }
        if (oldVersion < 7) {
            // Floors, power, altitude and distance of workouts, and their laps; ActivitySyncer fills them from raw files.
            WORKOUT_V7.split(", ").forEach { db.execSQL("ALTER TABLE workouts ADD COLUMN $it") }
            SAMPLE_V7.split(", ").forEach { db.execSQL("ALTER TABLE workout_samples ADD COLUMN $it") }
            db.execSQL(SEGMENTS_TABLE)
        }
        if (oldVersion < 8) {
            SLEEP_V8.split(", ").forEach { db.execSQL("ALTER TABLE sleep ADD COLUMN $it") }
            WORKOUT_V8.split(", ").forEach { db.execSQL("ALTER TABLE workouts ADD COLUMN $it") }
        }
    }

    /** Version of a database last opened by a newer build, until [onOpen] puts it back. */
    private var newerVersion: Int? = null

    /**
     * Going back to an older build (say, from a test build) must not crash or lose data. Schema changes only
     * add columns and tables, so a newer database works as it is. Its version is kept, so the newer build
     * doesn't try to add the same columns again.
     */
    override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        LogBook.w("Health: database is version $oldVersion, this build uses $newVersion; keeping it as it is")
        newerVersion = oldVersion
    }

    override fun onOpen(db: SQLiteDatabase) {
        // The helper stamps its own version after onDowngrade.
        newerVersion?.let { db.version = it }
        newerVersion = null
        // Tables of their own need no schema step: made when missing, whichever build opened the file before.
        if (!db.isReadOnly) ALERT_TABLES.forEach { db.execSQL(it) }
    }

    // --- raw files ---

    fun putRaw(file: ActivityFile) {
        val id = file.id
        writableDatabase.insertWithOnConflict(
            "raw_files",
            null,
            ContentValues().apply {
                put("key", id.key())
                put("ts", id.timestamp)
                put("tz", id.zoneOffsetSeconds)
                put("version", id.version)
                put("type", id.type)
                put("subtype", id.subtype)
                put("detail", id.detailType)
                put("bytes", file.raw)
                put("received_at", System.currentTimeMillis())
                put("parsed", 0)
            },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
    }

    fun markParsed(id: ActivityFileId, ok: Boolean, note: String?) {
        writableDatabase.update(
            "raw_files",
            ContentValues().apply {
                put("parsed", if (ok) 1 else -1)
                put("note", note)
            },
            "key = ?",
            arrayOf(id.key()),
        )
    }

    /**
     * Raw files, oldest first, each loaded only when it is reached. Which files is settled by the
     * call: one replaced since then comes with its new bytes, one removed since then is left out.
     */
    fun rawFiles(): Sequence<ActivityFile> {
        val keys = readableDatabase.rawQuery("SELECT key FROM raw_files ORDER BY ts, detail DESC", null).use { c -> c.map { it.getString(0) } }
        return keys.asSequence().mapNotNull { key ->
            readableDatabase.rawQuery("SELECT bytes FROM raw_files WHERE key = ?", arrayOf(key)).use { c ->
                if (c.moveToFirst()) ActivityFile.parse(c.getBlob(0)) else null
            }
        }
    }

    /**
     * Raw night, nap and all-day sleep files not parsed yet, oldest first, picked in the query so
     * other kinds are never loaded. Null for a stored file too short to be one.
     */
    fun unparsedSleepRawFiles(): List<ActivityFile?> = sleepRawFiles("parsed != 1")

    /** Raw night, nap and all-day sleep files whose file time is in [from, to), like [unparsedSleepRawFiles]. */
    fun sleepRawFiles(from: Long, to: Long): List<ActivityFile?> = sleepRawFiles("ts >= ? AND ts < ?", from.toString(), to.toString())

    /** Raw health alert and heart-rate recovery files not parsed yet, oldest first. Null for one too short to be a file. */
    fun unparsedAlertRawFiles(): List<ActivityFile?> = readableDatabase.rawQuery(
        "SELECT bytes FROM raw_files WHERE parsed != 1 AND ((type = 0 AND subtype = 9) OR (type = 1 AND detail = 3)) ORDER BY ts",
        null,
    ).use { c -> c.map { runCatching { ActivityFile.parse(it.getBlob(0)) }.getOrNull() } }

    /** The band's heart-rate recovery files by the start of their workout. */
    fun recoveryFiles(): Map<Long, ActivityFile> =
        readableDatabase.rawQuery("SELECT bytes FROM raw_files WHERE type = 1 AND detail = 3", null)
            .use { c -> c.map { runCatching { ActivityFile.parse(it.getBlob(0)) }.getOrNull() } }
            .filterNotNull().associateBy { it.id.timestamp }

    private fun sleepRawFiles(where: String, vararg args: String): List<ActivityFile?> =
        readableDatabase.rawQuery(
            "SELECT bytes FROM raw_files WHERE $where AND type = 0 AND subtype IN (2, 3, 8) ORDER BY ts, detail DESC",
            args,
        ).use { c -> c.map { runCatching { ActivityFile.parse(it.getBlob(0)) }.getOrNull() } }

    /**
     * Removes the sleeps and nightly HRV that an earlier build derived from daily subtype 7 files,
     * which it wrongly read as all-day sleep, and marks those files as kept raw. Rows are picked by
     * the file key they were stored with (see [StaleSleepFiles]), never by their source. Returns
     * the removed sleeps' windows (start to end), so what they displaced can be parsed again.
     */
    fun dropDailySubtype7Sleep(): List<Pair<Long, Long>> {
        val removed = ArrayList<Pair<Long, Long>>()
        tx { db ->
            val sleeps = db.rawQuery("SELECT start, end_ts, file FROM sleep WHERE file IS NOT NULL", null)
                .use { c -> c.map { Triple(it.getLong(0), it.getLong(1), it.getString(2)) } }
                .filter { StaleSleepFiles.isDailySubtype7(it.third) }
            sleeps.forEach { (start, end, _) ->
                db.delete("sleep", "start = ?", arrayOf(start.toString()))
                db.delete("sleep_stages", "session = ?", arrayOf(start.toString()))
                removed += start to end
            }
            db.rawQuery("SELECT start, file FROM hrv WHERE file IS NOT NULL", null)
                .use { c -> c.map { it.getLong(0) to it.getString(1) } }
                .filter { StaleSleepFiles.isDailySubtype7(it.second) }
                .forEach { (start, _) -> db.delete("hrv", "start = ?", arrayOf(start.toString())) }
            db.execSQL("UPDATE raw_files SET parsed = -1, note = 'no parser' WHERE type = 0 AND subtype = 7 AND parsed = 1")
        }
        return removed
    }

    /** Raw all-day sleep files (the ones with RR intervals), oldest first. */
    fun allDaySleepRawFiles(): List<ActivityFile> =
        readableDatabase.rawQuery("SELECT bytes FROM raw_files WHERE type = 0 AND subtype = 8 ORDER BY ts", null)
            .use { c -> c.map { ActivityFile.parse(it.getBlob(0)) } }

    /** The keys of every raw workout file, oldest first; read them one at a time with [rawFile]: details files are large. */
    fun workoutRawKeys(): List<String> =
        readableDatabase.rawQuery("SELECT key FROM raw_files WHERE type = 1 ORDER BY ts, detail DESC", null).use { c -> c.map { it.getString(0) } }

    /** A raw file by its key, or null when it's gone or too short to be one. */
    fun rawFile(key: String): ActivityFile? = readableDatabase.rawQuery("SELECT bytes FROM raw_files WHERE key = ?", arrayOf(key))
        .use { c -> if (c.moveToFirst()) runCatching { ActivityFile.parse(c.getBlob(0)) }.getOrNull() else null }

    /** Raw daily summaries, workout summaries and all-day sleep files, oldest first, with when each arrived (Unix s). */
    fun trainingRawFiles(): List<Pair<ActivityFile, Long>> =
        readableDatabase.rawQuery(
            "SELECT bytes, received_at FROM raw_files WHERE (type = 0 AND subtype = 0 AND detail = 1) OR (type = 1 AND detail = 1) " +
                "OR (type = 0 AND subtype = 8) ORDER BY ts",
            null,
        ).use { c -> c.map { ActivityFile.parse(it.getBlob(0)) to it.getLong(1) / 1000 } }

    /** When a raw file arrived (Unix s), or null if it isn't stored. */
    fun receivedAt(id: ActivityFileId): Long? =
        readableDatabase.rawQuery("SELECT received_at FROM raw_files WHERE key = ?", arrayOf(id.key())).use { c ->
            if (c.moveToFirst()) c.getLong(0) / 1000 else null
        }

    /**
     * Raw files stored but not read into the tables yet, oldest first, each loaded only when it is
     * reached: what's left of a re-read or a sync when the app was stopped partway.
     */
    fun unreadRawFiles(): Sequence<ActivityFile> {
        val keys = readableDatabase.rawQuery("SELECT key FROM raw_files WHERE parsed = 0 ORDER BY ts, detail DESC", null)
            .use { c -> c.map { it.getString(0) } }
        return keys.asSequence().mapNotNull { key ->
            readableDatabase.rawQuery("SELECT bytes FROM raw_files WHERE key = ?", arrayOf(key))
                .use { c -> if (c.moveToFirst()) runCatching { ActivityFile.parse(c.getBlob(0)) }.getOrNull() else null }
        }
    }

    /** The raw file a stored sleep came from, if the band sent it (not a Mi Fitness import). */
    fun sleepRawFile(start: Long): ActivityFile? = readableDatabase.rawQuery(
        "SELECT r.bytes FROM sleep s JOIN raw_files r ON r.key = s.file WHERE s.start = ?",
        arrayOf(start.toString()),
    ).use { c -> if (c.moveToFirst()) runCatching { ActivityFile.parse(c.getBlob(0)) }.getOrNull() else null }

    /** The band's summary file for a workout, for zone limits and the band's calculation method. */
    fun workoutSummaryFile(start: Long): ActivityFile? = readableDatabase.rawQuery(
        "SELECT r.bytes FROM workouts w JOIN raw_files r ON r.key = w.file WHERE w.start = ?",
        arrayOf(start.toString()),
    ).use { c -> if (c.moveToFirst()) runCatching { ActivityFile.parse(c.getBlob(0)) }.getOrNull() else null }

    /**
     * Writes imported history in one transaction. Band data always wins: imported values only fill
     * fields that are empty, except step-like counts, where the larger number is kept.
     */
    fun importBatch(block: (ImportWriter) -> Unit) = tx { db -> block(ImportWriter(db)) }

    /** A field filled in here belongs in [KeptValues] too, or a re-read loses it. */
    inner class ImportWriter internal constructor(private val db: SQLiteDatabase) {
        private val minuteInsert = db.compileStatement("INSERT OR IGNORE INTO minutes (ts, tz) VALUES (?, ?)")
        private val minuteUpdate = db.compileStatement(
            "UPDATE minutes SET steps = COALESCE(MAX(steps, ?2), steps, ?2), distance = COALESCE(MAX(distance, ?3), distance, ?3), " +
                "active_kcal = COALESCE(MAX(active_kcal, ?4), active_kcal, ?4), hr = COALESCE(hr, ?5), spo2 = COALESCE(spo2, ?6), " +
                "stress = COALESCE(stress, ?7) WHERE ts = ?1",
        )
        private val dayInsert = db.compileStatement("INSERT OR IGNORE INTO summaries (ts, tz) VALUES (?, ?)")
        private val dayUpdate = db.compileStatement(
            "UPDATE summaries SET steps = COALESCE(MAX(steps, ?2), steps, ?2), active_kcal = COALESCE(MAX(active_kcal, ?3), active_kcal, ?3), " +
                "resting_hr = COALESCE(resting_hr, ?4), avg_hr = COALESCE(avg_hr, ?5), min_hr = COALESCE(min_hr, ?6), max_hr = COALESCE(max_hr, ?7), " +
                "avg_stress = COALESCE(avg_stress, ?8), min_stress = COALESCE(min_stress, ?9), max_stress = COALESCE(max_stress, ?10), " +
                "avg_spo2 = COALESCE(avg_spo2, ?11), min_spo2 = COALESCE(min_spo2, ?12), max_spo2 = COALESCE(max_spo2, ?13), " +
                "standing_mask = COALESCE(standing_mask, ?14) WHERE ts = ?1",
        )
        private val trainingUpdate = db.compileStatement(
            "UPDATE summaries SET load_day = COALESCE(load_day, ?2), load_week = COALESCE(load_week, ?3), load_level = COALESCE(load_level, ?4), " +
                "vitality_total = COALESCE(vitality_total, ?5), vitality_low = COALESCE(vitality_low, ?6), " +
                "vitality_medium = COALESCE(vitality_medium, ?7), vitality_high = COALESCE(vitality_high, ?8), " +
                "vitality_today = COALESCE(vitality_today, ?9), vitality_suggest_type = COALESCE(vitality_suggest_type, ?10), " +
                "vitality_suggest_min = COALESCE(vitality_suggest_min, ?11) WHERE ts = ?1",
        )
        private val manualInsert = db.compileStatement("INSERT OR IGNORE INTO manual (ts, kind, value, value2) VALUES (?, ?, ?, NULL)")
        private val vo2Insert = db.compileStatement("INSERT OR IGNORE INTO vo2max (ts, value, level) VALUES (?, ?, ?)")

        private fun android.database.sqlite.SQLiteStatement.bind(i: Int, v: Int?) = if (v == null) bindNull(i) else bindLong(i, v.toLong())

        fun minute(ts: Long, tz: Int, steps: Int?, distance: Int?, kcal: Int?, hr: Int?, spo2: Int?, stress: Int?) {
            minuteInsert.bindLong(1, ts)
            minuteInsert.bindLong(2, tz.toLong())
            minuteInsert.executeInsert()
            minuteUpdate.bindLong(1, ts)
            minuteUpdate.bind(2, steps)
            minuteUpdate.bind(3, distance)
            minuteUpdate.bind(4, kcal)
            minuteUpdate.bind(5, hr)
            minuteUpdate.bind(6, spo2)
            minuteUpdate.bind(7, stress)
            minuteUpdate.executeUpdateDelete()
        }

        /** [ts] is local midnight, like the band's own daily summaries. */
        fun day(ts: Long, tz: Int, values: List<Int?>) {
            require(values.size == 13)
            dayInsert.bindLong(1, ts)
            dayInsert.bindLong(2, tz.toLong())
            dayInsert.executeInsert()
            dayUpdate.bindLong(1, ts)
            values.forEachIndexed { i, v -> dayUpdate.bind(i + 2, v) }
            dayUpdate.executeUpdateDelete()
        }

        /**
         * A day's training load and Vitality, filling only what the band left empty. [values] is load day,
         * load week, load level, Vitality total, low, medium, high, suggested type and minutes.
         */
        fun dayTraining(ts: Long, tz: Int, values: List<Int?>) {
            require(values.size == 9)
            if (values.all { it == null }) return
            dayInsert.bindLong(1, ts)
            dayInsert.bindLong(2, tz.toLong())
            dayInsert.executeInsert()
            trainingUpdate.bindLong(1, ts)
            val today = values.subList(4, 7).filterNotNull().takeIf { it.isNotEmpty() }?.sum()
            (values.take(7) + today + values.drop(7)).forEachIndexed { i, v -> trainingUpdate.bind(i + 2, v) }
            trainingUpdate.executeUpdateDelete()
        }

        /** An imported VO₂ max estimate. Returns whether it was new. */
        fun vo2(ts: Long, value: Int, level: Int?): Boolean {
            vo2Insert.bindLong(1, ts)
            vo2Insert.bindLong(2, value.toLong())
            vo2Insert.bind(3, level)
            return vo2Insert.executeInsert() != -1L
        }

        fun manual(ts: Long, kind: ManualKind, value: Int) {
            manualInsert.bindLong(1, ts)
            manualInsert.bindLong(2, kind.ordinal.toLong())
            manualInsert.bindLong(3, value.toLong())
            manualInsert.executeInsert()
        }

        /** Only an exact repeat of an import can fill gaps. Mere overlap still blocks insertion. */
        fun workout(w: Workout): Boolean {
            val old = db.rawQuery(
                "SELECT $WORKOUT_COLUMNS FROM workouts WHERE start = ?1 OR (start < ?2 AND end_ts > ?1) ORDER BY start = ?1 DESC LIMIT 1",
                arrayOf(w.start.toString(), w.end.toString()),
            ).use { if (it.moveToFirst()) readWorkout(it) else null }
            if (old == null) {
                putWorkout(w, IMPORT_FILE)
                return true
            }
            if (old.start != w.start || old.sport != w.sport) return false
            val merged = old.fillZones(w.hrZones)
            if (merged == old) return false
            return db.update("workouts", zoneValues(merged), "start = ? AND file = ?", arrayOf(w.start.toString(), IMPORT_FILE)) > 0
        }

        fun sleep(s: Sleep, stages: List<Stage>): Boolean {
            val old = db.rawQuery(
                "SELECT $SLEEP_COLUMNS FROM sleep WHERE start = ?1 OR (start < ?2 AND end_ts > ?1) ORDER BY start = ?1 DESC LIMIT 1",
                arrayOf(s.start.toString(), s.end.toString()),
            ).use { if (it.moveToFirst()) readSleep(it) else null }
            if (old == null) {
                putSleep(s, stages, IMPORT_FILE)
                return true
            }
            return updateSleep(old, s)
        }

        fun sleepDetails(d: ExportRecord.SleepDetails): Boolean {
            val old = db.rawQuery("SELECT $SLEEP_COLUMNS FROM sleep WHERE start = ?", arrayOf(d.bedtime.toString()))
                .use { if (it.moveToFirst()) readSleep(it) else null } ?: return false
            return updateSleep(
                old,
                old.copy(
                    bandHrvAvg = d.bandHrv?.average,
                    bandHrvMin = d.bandHrv?.min,
                    bandHrvMax = d.bandHrv?.max,
                    breathingRate = d.breathingRate,
                    breathingQuality = d.breathingQuality,
                    efficiencyPct = d.efficiencyPct,
                    bedTime = d.bedTime,
                    outOfBedTime = d.outOfBedTime,
                ),
            )
        }

        private fun updateSleep(old: Sleep, incoming: Sleep): Boolean {
            val merged = SleepDetails.mergeImport(old, incoming)
            if (merged == old) return false
            val values = sleepDetailValues(merged).apply { putOrNull("score", merged.score) }
            return db.update("sleep", values, "start = ? AND file = ?", arrayOf(old.start.toString(), IMPORT_FILE)) > 0
        }

        private val scoreUpdate = db.compileStatement("UPDATE sleep SET score = ?1 WHERE start = ?2 AND score IS NULL")

        /** Fills in a night's score if that session has none. Returns whether one was set. */
        fun sleepScore(start: Long, score: Int): Boolean {
            scoreUpdate.bindLong(1, score.toLong())
            scoreUpdate.bindLong(2, start)
            return scoreUpdate.executeUpdateDelete() > 0
        }
    }

    /**
     * Streams every row of a derived table, oldest first, for the CSV export. [header] runs even when the table is empty.
     *
     * A cursor starts its query over each time its 2 MB window runs out, so the rows are read in pages that fit one
     * window, each picking up after the last key. [orderBy] is completed with the primary key, so no two rows tie.
     */
    fun dump(table: String, orderBy: String, header: (columns: Array<String>) -> Unit, row: (Cursor) -> Unit) {
        require(table in EXPORT_TABLES)
        val pageRows = 2000
        val primary = readableDatabase.rawQuery("PRAGMA table_info($table)", null).use { c -> c.map { it.getInt(5) to it.getString(1) } }
            .filter { (position, _) -> position > 0 }.sortedBy { it.first }.map { it.second }
        val key = (orderBy.split(", ") + primary).distinct()
        val order = key.joinToString()
        var after = ""
        var args = emptyArray<String>()
        var skip = 0
        var read = 0
        while (true) {
            readableDatabase.rawQuery("SELECT * FROM $table $after ORDER BY $order LIMIT $pageRows OFFSET $skip", args).use { c ->
                if (read == 0) header(c.columnNames)
                while (c.moveToNext()) row(c)
                if (c.count < pageRows) return
                read += c.count
                c.moveToLast()
                val last = key.mapNotNull { c.getString(c.getColumnIndexOrThrow(it)) }
                // Nothing compares as after a NULL, which composite keys allow: go on by position then.
                val comparable = last.size == key.size
                after = if (comparable) "WHERE ($order) > (${key.joinToString { "?" }})" else ""
                args = if (comparable) last.toTypedArray() else emptyArray()
                skip = if (comparable) 0 else read
            }
        }
    }

    /** The oldest time anything was recorded, or null when the store is empty. */
    fun earliest(): Long? = readableDatabase.rawQuery(
        "SELECT MIN(t) FROM (SELECT MIN(ts) AS t FROM minutes UNION ALL SELECT MIN(start) FROM sleep UNION ALL SELECT MIN(start) FROM workouts " +
            "UNION ALL SELECT MIN(ts) FROM manual UNION ALL SELECT MIN(ts) FROM summaries)",
        null,
    ).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }

    fun counts(): Map<String, Int> = listOf("raw_files", "minutes", "summaries", "manual", "sleep", "workouts", "route", "vo2max", "hrv", "health_alerts").associateWith { t ->
        readableDatabase.rawQuery("SELECT COUNT(*) FROM $t", null).use { it.moveToFirst(); it.getInt(0) }
    }

    /** The row counts in the Settings summary line. [counts] reads every table, which is slow with a long history. */
    fun summaryCounts(): Map<String, Int> = countRows("raw_files", "sleep", "workouts")

    /** The row counts on the Synced data page. */
    fun syncedDataCounts(): Map<String, Int> = countRows("raw_files", "minutes", "sleep", "workouts")

    /** Table names go straight into the SQL, so only pass fixed ones. */
    private fun countRows(vararg tables: String): Map<String, Int> = tables.associateWith { t ->
        readableDatabase.rawQuery("SELECT COUNT(*) FROM $t", null).use { it.moveToFirst(); it.getInt(0) }
    }

    // --- daily ---

    fun putMinutes(tz: Int, samples: List<MinuteSample>) = tx { db ->
        samples.forEach { s ->
            db.insertWithOnConflict(
                "minutes",
                null,
                ContentValues().apply {
                    put("ts", s.time)
                    put("tz", tz)
                    putOrNull("steps", s.steps)
                    putOrNull("distance", s.distanceM)
                    putOrNull("active_kcal", s.activeKcal)
                    putOrNull("total_kcal", s.totalKcal)
                    putOrNull("hr", s.heartRate)
                    putOrNull("spo2", s.spo2)
                    putOrNull("stress", s.stress)
                    putOrNull("energy", s.bodyEnergy)
                    putOrNull("intensity", s.intensity)
                    putOrNull("abnormal", s.abnormalHr?.let { if (it) 1 else 0 })
                },
                SQLiteDatabase.CONFLICT_REPLACE,
            )
        }
    }

    private class ExistingSummary(
        val steps: Int?,
        val activeKcal: Int?,
        val totalKcal: Int?,
        val restingHr: Int?,
        val maxHr: Int?,
        val minHr: Int?,
        val avgHr: Int?,
        val avgStress: Int?,
        val maxStress: Int?,
        val minStress: Int?,
        val standingMask: Int?,
        val maxSpo2: Int?,
        val minSpo2: Int?,
        val avgSpo2: Int?,
        val vitalityTotal: Int?,
        val vitalityToday: Int?,
        val loadDay: Int?,
        val loadWeek: Int?,
        val recoveryHours: Int?,
        val updatedAt: Long?,
        val loadLevel: Int?,
        val vitalityLow: Int?,
        val vitalityMedium: Int?,
        val vitalityHigh: Int?,
        val vitalitySuggestType: Int?,
        val vitalitySuggestMin: Int?,
        // Summary slots 30–33; the column names (fitness_status … training_stress) predate the labels.
        val tsb: Int?,
        val ctl: Int?,
        val atl: Int?,
        val tss: Int?,
        val stepsOffset: Int,
        val stepsBand: Int?,
        val kcalOffset: Int,
        val kcalBand: Int?,
    )

    private fun existingSummary(db: SQLiteDatabase, ts: Long): ExistingSummary? = db.rawQuery(
        "SELECT steps, active_kcal, total_kcal, resting_hr, max_hr, min_hr, avg_hr, avg_stress, max_stress, min_stress, " +
            "standing_mask, max_spo2, min_spo2, avg_spo2, vitality_total, vitality_today, load_day, load_week, " +
            "recovery_hours, updated_at, load_level, vitality_low, vitality_medium, vitality_high, vitality_suggest_type, " +
            "vitality_suggest_min, fitness_status, fitness_level, fatigue_level, training_stress, " +
            "steps_offset, steps_band, kcal_offset, kcal_band FROM summaries WHERE ts = ?",
        arrayOf(ts.toString()),
    ).use { c ->
        if (!c.moveToFirst()) return@use null
        ExistingSummary(
            steps = c.int(0), activeKcal = c.int(1), totalKcal = c.int(2), restingHr = c.int(3),
            maxHr = c.int(4), minHr = c.int(5), avgHr = c.int(6), avgStress = c.int(7),
            maxStress = c.int(8), minStress = c.int(9), standingMask = c.int(10), maxSpo2 = c.int(11),
            minSpo2 = c.int(12), avgSpo2 = c.int(13), vitalityTotal = c.int(14), vitalityToday = c.int(15),
            loadDay = c.int(16), loadWeek = c.int(17), recoveryHours = c.int(18),
            updatedAt = if (c.isNull(19)) null else c.getLong(19), loadLevel = c.int(20),
            vitalityLow = c.int(21), vitalityMedium = c.int(22), vitalityHigh = c.int(23),
            vitalitySuggestType = c.int(24), vitalitySuggestMin = c.int(25), tsb = c.int(26),
            ctl = c.int(27), atl = c.int(28), tss = c.int(29),
            stepsOffset = c.int(30) ?: 0, stepsBand = c.int(31), kcalOffset = c.int(32) ?: 0, kcalBand = c.int(33),
        )
    }

    /** [receivedAt] is when this copy came off the band (Unix s): the time its recovery hours are "as of". */
    fun putSummary(s: DailySummary, receivedAt: Long) = tx { db ->
        val old = existingSummary(db, s.time)
        val newSteps = s.steps?.toInt()
        val newKcal = s.activeKcal
        val merged = if (old?.updatedAt != null) {
            DailyTotals.mergeSummary(
                DailyTotals.SummaryCounters(old.steps, old.activeKcal, old.stepsOffset, old.stepsBand, old.kcalOffset, old.kcalBand),
                newSteps = newSteps,
                newKcal = newKcal,
            ).also { if (it.reset) LogBook.i("Summary: band counters dropped, read as a mid-day reset") }
        } else {
            DailyTotals.MergedCounters(
                steps = newSteps ?: old?.steps,
                activeKcal = newKcal ?: old?.activeKcal,
                stepsOffset = 0,
                stepsBand = newSteps,
                kcalOffset = 0,
                kcalBand = newKcal,
                reset = false,
            )
        }
        val newStandingMask = s.standingMask
        val standingMask = when {
            old?.standingMask != null && newStandingMask != null -> old.standingMask or newStandingMask
            else -> newStandingMask ?: old?.standingMask
        }
        fun keepMax(a: Int?, b: Int?) = listOfNotNull(a?.takeIf { it > 0 }, b?.takeIf { it > 0 }).maxOrNull() ?: b ?: a
        fun keepMin(a: Int?, b: Int?) = listOfNotNull(a?.takeIf { it > 0 }, b?.takeIf { it > 0 }).minOrNull() ?: b ?: a
        val totalKcal = if (merged.reset) listOfNotNull(old?.totalKcal, s.totalKcal).maxOrNull() else s.totalKcal ?: old?.totalKcal
        val today = listOfNotNull(s.vitalityLow, s.vitalityMedium, s.vitalityHigh).takeIf { it.isNotEmpty() }?.sum()
        db.insertWithOnConflict(
            "summaries",
            null,
            ContentValues().apply {
                put("ts", s.time)
                put("tz", s.zoneOffsetSeconds)
                putOrNull("steps", merged.steps)
                putOrNull("active_kcal", merged.activeKcal)
                putOrNull("total_kcal", totalKcal)
                putOrNull("resting_hr", s.restingHr?.takeIf { it > 0 } ?: old?.restingHr)
                putOrNull("max_hr", keepMax(old?.maxHr, s.maxHr))
                putOrNull("min_hr", keepMin(old?.minHr, s.minHr))
                putOrNull("avg_hr", s.avgHr ?: old?.avgHr)
                putOrNull("avg_stress", s.avgStress ?: old?.avgStress)
                putOrNull("max_stress", keepMax(old?.maxStress, s.maxStress))
                putOrNull("min_stress", keepMin(old?.minStress, s.minStress))
                putOrNull("standing_mask", standingMask)
                putOrNull("max_spo2", keepMax(old?.maxSpo2, s.maxSpo2))
                putOrNull("min_spo2", keepMin(old?.minSpo2, s.minSpo2))
                putOrNull("avg_spo2", s.avgSpo2 ?: old?.avgSpo2)
                putOrNull("vitality_total", s.vitalityTotal ?: old?.vitalityTotal)
                putOrNull("vitality_today", today ?: old?.vitalityToday)
                putOrNull("load_day", s.trainingLoadDay ?: old?.loadDay)
                putOrNull("load_week", s.trainingLoadWeek ?: old?.loadWeek)
                putOrNull("recovery_hours", s.recoveryHours ?: old?.recoveryHours)
                // A past day's copy is final at the end of that day.
                put("updated_at", minOf(receivedAt, s.time + 86_400))
                putOrNull("load_level", s.trainingLoadLevel ?: old?.loadLevel)
                putOrNull("vitality_low", s.vitalityLow ?: old?.vitalityLow)
                putOrNull("vitality_medium", s.vitalityMedium ?: old?.vitalityMedium)
                putOrNull("vitality_high", s.vitalityHigh ?: old?.vitalityHigh)
                putOrNull("vitality_suggest_type", s.vitalitySuggestedType ?: old?.vitalitySuggestType)
                putOrNull("vitality_suggest_min", s.vitalitySuggestedMin ?: old?.vitalitySuggestMin)
                putOrNull("fitness_status", s.tsb ?: old?.tsb)
                putOrNull("fitness_level", s.ctl ?: old?.ctl)
                putOrNull("fatigue_level", s.atl ?: old?.atl)
                putOrNull("training_stress", s.tss ?: old?.tss)
                put("steps_offset", merged.stepsOffset)
                putOrNull("steps_band", merged.stepsBand)
                put("kcal_offset", merged.kcalOffset)
                putOrNull("kcal_band", merged.kcalBand)
            },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
    }

    /** Only the columns added in schema 2, so a backfill keeps what an import filled in. */
    private fun trainingValues(s: DailySummary, receivedAt: Long) = ContentValues().apply {
        putOrNull("recovery_hours", s.recoveryHours)
        // A past day's copy is final at the end of that day.
        put("updated_at", minOf(receivedAt, s.time + 86_400))
        putOrNull("load_level", s.trainingLoadLevel)
        putOrNull("vitality_low", s.vitalityLow)
        putOrNull("vitality_medium", s.vitalityMedium)
        putOrNull("vitality_high", s.vitalityHigh)
        putOrNull("vitality_suggest_type", s.vitalitySuggestedType)
        putOrNull("vitality_suggest_min", s.vitalitySuggestedMin)
        putOrNull("fitness_status", s.tsb)
        putOrNull("fitness_level", s.ctl)
        putOrNull("fatigue_level", s.atl)
        putOrNull("training_stress", s.tss)
    }

    /** Fills the schema-2 columns of a stored day from its raw summary. */
    fun backfillSummary(s: DailySummary, receivedAt: Long) {
        writableDatabase.update("summaries", trainingValues(s, receivedAt), "ts = ?", arrayOf(s.time.toString()))
    }

    fun putManual(samples: List<ManualSample>) = tx { db ->
        samples.forEach { s ->
            db.insertWithOnConflict(
                "manual",
                null,
                ContentValues().apply {
                    put("ts", s.time)
                    put("kind", s.kind.ordinal)
                    put("value", s.value)
                    putOrNull("value2", s.value2)
                },
                SQLiteDatabase.CONFLICT_REPLACE,
            )
        }
    }

    data class Minute(
        val time: Long,
        val tz: Int,
        val steps: Int?,
        val distance: Int?,
        val activeKcal: Int?,
        val totalKcal: Int?,
        val hr: Int?,
        val spo2: Int?,
        val stress: Int?,
    )

    fun minutes(from: Long, to: Long): List<Minute> = readableDatabase.rawQuery(
        "SELECT ts, tz, steps, distance, active_kcal, total_kcal, hr, spo2, stress FROM minutes WHERE ts >= ? AND ts < ? ORDER BY ts",
        arrayOf(from.toString(), to.toString()),
    ).use { c ->
        c.map {
            Minute(it.getLong(0), it.getInt(1), it.int(2), it.int(3), it.int(4), it.int(5), it.int(6), it.int(7), it.int(8))
        }
    }

    /**
     * The per-minute data in [from, to) added up, with sums and counts apart so other readings can
     * still join an average. Totals, minimums and maximums are null where nothing was recorded.
     */
    data class MinuteSums(
        val steps: Int?,
        val activeKcal: Int?,
        val activeKcalFloor: Int?,
        val distance: Int?,
        val hrSum: Long,
        val hrCount: Int,
        val hrMin: Int?,
        val hrMax: Int?,
        val stressSum: Long,
        val stressCount: Int,
        val spo2Sum: Long,
        val spo2Count: Int,
        val spo2Min: Int?,
    )

    // In SQL, SUM, MIN and MAX of only NULLs are NULL, and so is MAX(NULL - 1, 0).
    fun minuteSums(from: Long, to: Long): MinuteSums = readableDatabase.rawQuery(
        "SELECT SUM(steps), SUM(active_kcal), SUM(MAX(active_kcal - 1, 0)), SUM(distance), " +
            "SUM(hr), COUNT(hr), MIN(hr), MAX(hr), SUM(stress), COUNT(stress), SUM(spo2), COUNT(spo2), MIN(spo2) " +
            "FROM minutes WHERE ts >= ? AND ts < ?",
        arrayOf(from.toString(), to.toString()),
    ).use { c ->
        c.moveToFirst()
        MinuteSums(
            c.int(0), c.int(1), c.int(2), c.int(3),
            c.getLong(4), c.getInt(5), c.int(6), c.int(7), c.getLong(8), c.getInt(9), c.getLong(10), c.getInt(11), c.int(12),
        )
    }

    data class Summary(
        val time: Long,
        val tz: Int,
        val steps: Int?,
        val activeKcal: Int?,
        val totalKcal: Int?,
        val restingHr: Int?,
        val maxHr: Int?,
        val minHr: Int?,
        val avgHr: Int?,
        val avgStress: Int?,
        val standingHours: Int?,
        val avgSpo2: Int?,
        val vitalityTotal: Int?,
        val vitalityToday: Int?,
        val loadDay: Int? = null,
        val loadWeek: Int? = null,
        /** 1 low, 2 optimal, 3 high, 4 very high. */
        val loadLevel: Int? = null,
        val recoveryHours: Int? = null,
        /** When the band's copy with [recoveryHours] arrived (Unix s). */
        val updatedAt: Long? = null,
        val vitalityLow: Int? = null,
        val vitalityMedium: Int? = null,
        val vitalityHigh: Int? = null,
        val stepsOffset: Int = 0,
        val stepsBand: Int? = null,
        val kcalOffset: Int = 0,
        val kcalBand: Int? = null,
    ) {
        fun toSummaryCounters(): DailyTotals.SummaryCounters =
            DailyTotals.SummaryCounters(steps, activeKcal, stepsOffset, stepsBand, kcalOffset, kcalBand)
    }

    /** The summary whose day starts in [from, to). */
    fun summary(from: Long, to: Long): Summary? = readableDatabase.rawQuery(
        "SELECT ts, tz, steps, active_kcal, total_kcal, resting_hr, max_hr, min_hr, avg_hr, avg_stress, standing_mask, avg_spo2, " +
            "vitality_total, vitality_today, load_day, load_week, load_level, recovery_hours, updated_at, vitality_low, vitality_medium, " +
            "vitality_high, steps_offset, steps_band, kcal_offset, kcal_band FROM summaries WHERE ts >= ? AND ts < ? ORDER BY ts DESC LIMIT 1",
        arrayOf(from.toString(), to.toString()),
    ).use { c ->
        c.map {
            Summary(
                it.getLong(0), it.getInt(1), it.int(2), it.int(3), it.int(4), it.int(5), it.int(6), it.int(7), it.int(8), it.int(9),
                it.int(10)?.let(Integer::bitCount), it.int(11), it.int(12), it.int(13), it.int(14), it.int(15), it.int(16), it.int(17),
                if (it.isNull(18)) null else it.getLong(18), it.int(19), it.int(20), it.int(21),
                it.int(22) ?: 0, it.int(23), it.int(24) ?: 0, it.int(25),
            )
        }.firstOrNull()
    }

    /** Every daily summary's time and the day's training load (null when the band didn't give one), oldest first. */
    fun dayLoads(): List<Pair<Long, Int?>> = readableDatabase.rawQuery("SELECT ts, load_day FROM summaries ORDER BY ts", null)
        .use { c -> c.map { it.getLong(0) to it.int(1) } }

    /** Each daily summary's time and resting heart rate for days that have one, with ts in [from, to), oldest first. */
    fun restingHrs(from: Long, to: Long): List<Pair<Long, Int>> = readableDatabase.rawQuery(
        "SELECT ts, resting_hr FROM summaries WHERE ts >= ? AND ts < ? AND resting_hr > 0 ORDER BY ts",
        arrayOf(from.toString(), to.toString()),
    ).use { c -> c.map { it.getLong(0) to it.getInt(1) } }

    /** Each workout's start and its own training load, for days whose summary has none. */
    fun workoutLoads(): List<Pair<Long, Int>> = readableDatabase.rawQuery("SELECT start, load FROM workouts WHERE load IS NOT NULL", null)
        .use { c -> c.map { it.getLong(0) to it.getInt(1) } }

    /** Start times from [from] (inclusive) to [to] (exclusive), among the newest [limit] workouts. In no set order. */
    fun workoutStarts(from: Long, to: Long, limit: Int): List<Long> = readableDatabase.rawQuery(
        "SELECT start FROM (SELECT start FROM workouts ORDER BY start DESC LIMIT $limit) WHERE start >= ? AND start < ?",
        arrayOf(from.toString(), to.toString()),
    ).use { c -> c.map { it.getLong(0) } }

    data class Vo2(val time: Long, val value: Int)

    /** The latest VO₂ max at or before [before]: from a band workout or an imported estimate. */
    fun latestVo2(before: Long): Vo2? = readableDatabase.rawQuery(
        "SELECT t, v FROM (SELECT end_ts AS t, vo2_max AS v FROM workouts WHERE vo2_max IS NOT NULL " +
            "UNION ALL SELECT ts, value FROM vo2max) WHERE t <= ? ORDER BY t DESC LIMIT 1",
        arrayOf(before.toString()),
    ).use { c -> c.map { Vo2(it.getLong(0), it.getInt(1)) }.firstOrNull() }

    data class Manual(val time: Long, val kind: ManualKind, val value: Int, val value2: Int?)

    fun manual(from: Long, to: Long): List<Manual> = readableDatabase.rawQuery(
        "SELECT ts, kind, value, value2 FROM manual WHERE ts >= ? AND ts < ? ORDER BY ts",
        arrayOf(from.toString(), to.toString()),
    ).use { c -> c.map { Manual(it.getLong(0), ManualKind.entries[it.getInt(1)], it.getInt(2), it.int(3)) } }

    /** Totals and averages over the per-minute data in [from, to); null fields where nothing was recorded. */
    data class Aggregate(
        val steps: Int?,
        val activeKcal: Int?,
        val activeKcalFloor: Int?,
        val distance: Int?,
        val avgHr: Int?,
        val avgStress: Int?,
        val avgSpo2: Int?,
    )

    fun aggregate(from: Long, to: Long): Aggregate = readableDatabase.rawQuery(
        "SELECT SUM(steps), COUNT(steps), SUM(active_kcal), COUNT(active_kcal), " +
            "SUM(CASE WHEN active_kcal > 1 THEN active_kcal - 1 ELSE 0 END), " +
            "SUM(distance), COUNT(distance), AVG(hr), AVG(stress), AVG(spo2) " +
            "FROM minutes WHERE ts >= ? AND ts < ?",
        arrayOf(from.toString(), to.toString()),
    ).use { c ->
        c.moveToFirst()
        fun sum(i: Int) = if (c.getInt(i + 1) > 0) c.getInt(i) else null
        fun avg(i: Int) = if (c.isNull(i)) null else Math.round(c.getDouble(i)).toInt()
        val kcalFloor = if (c.getInt(3) > 0) c.getInt(4) else null
        Aggregate(sum(0), sum(2), kcalFloor, sum(5), avg(7), avg(8), avg(9))
    }

    // --- alerts ---

    /**
     * Stores the band's alerts. The band sends today's file again as it grows, so a copy that is
     * already there is replaced, readings and all.
     */
    fun putAlerts(tz: Int, alerts: List<HealthAlert>, file: String) = tx { db ->
        alerts.forEach { a ->
            val key = arrayOf(a.start.toString(), a.kind.code.toString())
            db.delete("health_alert_readings", "alert_start = ? AND kind = ?", key)
            db.insertWithOnConflict(
                "health_alerts",
                null,
                ContentValues().apply {
                    put("start", a.start)
                    put("kind", a.kind.code)
                    put("end_ts", a.end)
                    put("tz", tz)
                    putOrNull("threshold", a.threshold)
                    putOrNull("peak", a.peak)
                    put("file", file)
                },
                SQLiteDatabase.CONFLICT_REPLACE,
            )
            a.readings.forEach { r ->
                db.insertWithOnConflict(
                    "health_alert_readings",
                    null,
                    ContentValues().apply {
                        put("alert_start", a.start)
                        put("kind", a.kind.code)
                        put("ts", r.time)
                        put("value", r.value)
                    },
                    SQLiteDatabase.CONFLICT_REPLACE,
                )
            }
        }
    }

    /** Every alert the band recorded, with its readings, oldest first. */
    fun alerts(): List<HealthAlert> {
        val readings = readableDatabase.rawQuery("SELECT alert_start, kind, ts, value FROM health_alert_readings ORDER BY ts", null)
            .use { c -> c.map { (it.getLong(0) to it.getInt(1)) to AlertReading(it.getLong(2), it.getInt(3)) } }
            .groupBy({ it.first }, { it.second })
        return readableDatabase.rawQuery("SELECT start, kind, end_ts, threshold FROM health_alerts ORDER BY start", null).use { c ->
            c.map { row ->
                val start = row.getLong(0)
                val code = row.getInt(1)
                AlertKind.of(code)?.let { HealthAlert(start, row.getLong(2), it, row.int(3), readings[start to code].orEmpty()) }
            }
        }.filterNotNull()
    }

    /** The minutes (time, bpm) whose heart rate the band flagged as abnormal, oldest first. */
    fun flaggedHeartRates(): List<Pair<Long, Int>> =
        readableDatabase.rawQuery("SELECT ts, hr FROM minutes WHERE abnormal = 1 AND hr IS NOT NULL ORDER BY ts", null)
            .use { c -> c.map { it.getLong(0) to it.getInt(1) } }

    // --- sleep ---

    data class Sleep(
        val start: Long,
        val end: Long,
        val tz: Int,
        val deepMin: Int?,
        val lightMin: Int?,
        val remMin: Int?,
        val awakeMin: Int?,
        val score: Int?,
        val avgHr: Int?,
        val avgSpo2: Int?,
        val nap: Boolean,
        /** File subtype it came from: 3 night beats 2 nap beats 8 all-day. */
        val source: Int = 3,
        val efficiencyPct: Int? = null,
        val fallAsleepSec: Int? = null,
        val inBedSec: Int? = null,
        val bedTime: Long? = null,
        val outOfBedTime: Long? = null,
        val bandHrvAvg: Int? = null,
        val bandHrvMedian: Int? = null,
        val bandHrvMin: Int? = null,
        val bandHrvMax: Int? = null,
        val bandHrvBaselineMin: Int? = null,
        val bandHrvBaselineMax: Int? = null,
        val breathingRate: Double? = null,
        val breathingQuality: Int? = null,
    )

    data class Stage(val start: Long, val end: Long, val stage: SleepStage)

    /**
     * Stores a sleep unless a stronger one already covers that time; replaces weaker overlapping
     * ones (see [SleepReplacement]), so a nap and a night never both count for the same time. A
     * sleep that doesn't end after it starts is never stored and never replaces anything.
     */
    fun putSleep(s: Sleep, stages: List<Stage>, file: String) = tx { db ->
        if (s.end <= s.start) return@tx
        val overlappingRows = db.rawQuery(
            "SELECT $SLEEP_COLUMNS FROM sleep WHERE start < ? AND end_ts > ?",
            arrayOf(s.end.toString(), s.start.toString()),
        ).use { c -> c.map(::readSleep) }
        val overlapping = overlappingRows.map { SleepReplacement.Stored(it.start, it.source, it.nap) }
        val replaced = SleepReplacement.replaced(s.start, s.end, s.source, s.nap, overlapping)
        if (replaced == null) {
            // A stronger sleep (e.g. a night file) already covers this window: still copy over any
            // v5/v6 details from an all-day file into the stored main sleep's empty detail columns.
            if (!s.nap && SleepDetails.hasAnyDetails(s)) {
                val target = overlappingRows.filter { !it.nap }
                    .maxByOrNull { minOf(it.end, s.end) - maxOf(it.start, s.start) }
                if (target != null) {
                    val merged = SleepDetails.mergeDetails(target, s)
                    if (merged != target) db.update("sleep", sleepDetailValues(merged), "start = ?", arrayOf(target.start.toString()))
                }
            }
            return@tx
        }
        val stored = if (!s.nap) {
            // Only other band files can supply details when a band session replaces an import.
            val donor = overlappingRows.filter { !it.nap && it.source != MiFitnessExport.SLEEP_SOURCE && SleepDetails.hasAnyDetails(it) }
                .maxByOrNull { minOf(it.end, s.end) - maxOf(it.start, s.start) }
            if (donor != null) SleepDetails.mergeDetails(s, donor) else s
        } else {
            s
        }
        replaced.forEach { old ->
            db.delete("sleep", "start = ?", arrayOf(old.toString()))
            db.delete("sleep_stages", "session = ?", arrayOf(old.toString()))
        }
        // A sleep without length, which a database may still hold, overlaps nothing but takes this start.
        db.delete("sleep", "start = ?", arrayOf(s.start.toString()))
        db.delete("sleep_stages", "session = ?", arrayOf(s.start.toString()))
        db.insertOrThrow(
            "sleep",
            null,
            ContentValues().apply {
                put("start", stored.start)
                put("end_ts", stored.end)
                put("tz", stored.tz)
                putOrNull("deep_min", stored.deepMin)
                putOrNull("light_min", stored.lightMin)
                putOrNull("rem_min", stored.remMin)
                putOrNull("awake_min", stored.awakeMin)
                putOrNull("score", stored.score)
                putOrNull("avg_hr", stored.avgHr)
                putOrNull("avg_spo2", stored.avgSpo2)
                put("is_nap", if (stored.nap) 1 else 0)
                put("file", file)
                put("source", stored.source)
                putAll(sleepDetailValues(stored))
            },
        )
        stages.forEach { st ->
            db.insertWithOnConflict(
                "sleep_stages",
                null,
                ContentValues().apply {
                    put("session", stored.start)
                    put("start", st.start)
                    put("end_ts", st.end)
                    put("stage", st.stage.ordinal)
                },
                SQLiteDatabase.CONFLICT_REPLACE,
            )
        }
    }

    private fun sleepDetailValues(s: Sleep) = ContentValues().apply {
        putOrNull("efficiency_pct", s.efficiencyPct)
        putOrNull("fall_asleep_sec", s.fallAsleepSec)
        putOrNull("in_bed_sec", s.inBedSec)
        putOrNull("bed_time", s.bedTime)
        putOrNull("out_of_bed_time", s.outOfBedTime)
        putOrNull("band_hrv_avg", s.bandHrvAvg)
        putOrNull("band_hrv_median", s.bandHrvMedian)
        putOrNull("band_hrv_min", s.bandHrvMin)
        putOrNull("band_hrv_max", s.bandHrvMax)
        putOrNull("band_hrv_baseline_min", s.bandHrvBaselineMin)
        putOrNull("band_hrv_baseline_max", s.bandHrvBaselineMax)
        put("breathing_rate", s.breathingRate)
        putOrNull("breathing_quality", s.breathingQuality)
    }

    /** Fills the sleep detail columns on a stored sleep from a raw all-day file. Returns whether a row changed. */
    fun backfillSleepDetails(s: Sleep): Boolean {
        if (!SleepDetails.hasAnyDetails(s)) return false
        var updated = false
        tx { db ->
            val exact = db.rawQuery("SELECT $SLEEP_COLUMNS FROM sleep WHERE start = ?", arrayOf(s.start.toString()))
                .use { c -> c.map(::readSleep).firstOrNull() }
            if (exact != null) {
                val merged = SleepDetails.mergeDetails(exact, s)
                if (merged != exact) {
                    db.update("sleep", sleepDetailValues(merged), "start = ?", arrayOf(exact.start.toString()))
                    updated = true
                }
            } else if (!s.nap) {
                val target = db.rawQuery(
                    "SELECT $SLEEP_COLUMNS FROM sleep WHERE start < ? AND end_ts > ? AND is_nap = 0",
                    arrayOf(s.end.toString(), s.start.toString()),
                ).use { c -> c.map(::readSleep) }
                    .maxByOrNull { minOf(it.end, s.end) - maxOf(it.start, s.start) }
                if (target != null) {
                    val merged = SleepDetails.mergeDetails(target, s)
                    if (merged != target) {
                        db.update("sleep", sleepDetailValues(merged), "start = ?", arrayOf(target.start.toString()))
                        updated = true
                    }
                }
            }
        }
        return updated
    }

    fun sleeps(from: Long, to: Long): List<Sleep> = readableDatabase.rawQuery(
        "SELECT $SLEEP_COLUMNS FROM sleep WHERE end_ts > ? AND start < ? ORDER BY start DESC",
        arrayOf(from.toString(), to.toString()),
    ).use { c -> c.map(::readSleep) }

    private fun readSleep(c: Cursor) = Sleep(
        start = c.getLong(0),
        end = c.getLong(1),
        tz = c.getInt(2),
        deepMin = c.int(3),
        lightMin = c.int(4),
        remMin = c.int(5),
        awakeMin = c.int(6),
        score = c.int(7),
        avgHr = c.int(8),
        avgSpo2 = c.int(9),
        nap = c.getInt(10) == 1,
        source = c.getInt(11),
        efficiencyPct = c.int(12),
        fallAsleepSec = c.int(13),
        inBedSec = c.int(14),
        bedTime = c.long(15),
        outOfBedTime = c.long(16),
        bandHrvAvg = c.int(17),
        bandHrvMedian = c.int(18),
        bandHrvMin = c.int(19),
        bandHrvMax = c.int(20),
        bandHrvBaselineMin = c.int(21),
        bandHrvBaselineMax = c.int(22),
        breathingRate = c.dbl(23),
        breathingQuality = c.int(24),
    )

    fun stages(session: Long): List<Stage> = readableDatabase.rawQuery(
        "SELECT start, end_ts, stage FROM sleep_stages WHERE session = ? ORDER BY start",
        arrayOf(session.toString()),
    ).use { c -> c.map { Stage(it.getLong(0), it.getLong(1), SleepStage.entries[it.getInt(2)]) } }

    // --- nightly HRV ---

    /**
     * One night's RMSSD (ms) over the sleep [start]–[end] it was computed for. Kept apart from the
     * sleep row: a night file can replace the all-day file's session the RR intervals came from.
     */
    data class Hrv(val start: Long, val end: Long, val tz: Int, val rmssd: Double, val windows: Int, val used: Int)

    /** Stores a night's HRV, replacing any computed for an overlapping sleep (a re-synced, longer file). */
    fun putHrv(h: Hrv, file: String) = tx { db ->
        val overlap = arrayOf(h.end.toString(), h.start.toString())
        // A broken-up night can come as several overlapping sessions: keep the one with the most
        // usable windows, whichever order they come in.
        val best = db.rawQuery("SELECT MAX(used) FROM hrv WHERE start < ? AND end_ts > ?", overlap).use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getInt(0) else null
        }
        if (best != null && best > h.used) return@tx
        db.delete("hrv", "start < ? AND end_ts > ?", overlap)
        db.insert(
            "hrv",
            null,
            ContentValues().apply {
                put("start", h.start)
                put("end_ts", h.end)
                put("tz", h.tz)
                put("rmssd", h.rmssd)
                put("windows", h.windows)
                put("used", h.used)
                put("file", file)
            },
        )
    }

    /** Nights whose sleep ended in [from, to), oldest first. */
    fun hrv(from: Long, to: Long): List<Hrv> = readableDatabase.rawQuery(
        "SELECT start, end_ts, tz, rmssd, windows, used FROM hrv WHERE end_ts >= ? AND end_ts < ? ORDER BY end_ts",
        arrayOf(from.toString(), to.toString()),
    ).use { c -> c.map { Hrv(it.getLong(0), it.getLong(1), it.getInt(2), it.getDouble(3), it.getInt(4), it.getInt(5)) } }

    /** The HRV of the night overlapping [start, end) the most, if any. */
    fun hrvFor(start: Long, end: Long): Double? = readableDatabase.rawQuery(
        "SELECT start, end_ts, rmssd FROM hrv WHERE start < ? AND end_ts > ?",
        arrayOf(end.toString(), start.toString()),
    ).use { c -> c.map { Triple(it.getLong(0), it.getLong(1), it.getDouble(2)) } }
        .maxByOrNull { (s, e, _) -> minOf(e, end) - maxOf(s, start) }?.third

    // --- workouts ---

    data class Workout(
        val start: Long,
        val end: Long,
        val tz: Int,
        val sport: Int,
        val fileSubtype: Int,
        val durationS: Int?,
        val distanceM: Int?,
        val kcal: Int?,
        val avgHr: Int?,
        val maxHr: Int?,
        val minHr: Int?,
        val steps: Int?,
        val avgPaceS: Int?,
        val avgCadence: Int?,
        val ascentM: Int?,
        val descentM: Int?,
        val load: Int?,
        val effect: Double?,
        val phoneGps: Boolean = false,
        val vo2max: Int? = null,
        val vo2maxLevel: Int? = null,
        val recoveryHours: Int? = null,
        val anaerobicEffect: Double? = null,
        val aerobicLevel: Int? = null,
        val anaerobicLevel: Int? = null,
        val loadLevel: Int? = null,
        val vitalityGain: Int? = null,
        val floors: Int? = null,
        /** Cycling or running power, W. */
        val avgPower: Int? = null,
        val maxPower: Int? = null,
        /** Seconds, extreme to warm-up, in WorkoutSummary order. */
        val hrZones: List<Int?>? = null,
    ) {
        internal fun fillZones(incoming: List<Int?>?): Workout {
            if (incoming == null) return this
            val merged = incoming.mapIndexed { i, seconds -> hrZones?.get(i) ?: seconds }
            if (merged.sumOf { it?.toLong() ?: 0L } > end - start) return this
            return copy(hrZones = merged)
        }
    }

    fun putWorkout(w: Workout, file: String?) {
        val phoneGps = workout(w.start)?.phoneGps ?: w.phoneGps
        if (file != IMPORT_FILE) {
            // The band's own copy replaces the one imported while its file couldn't be read yet.
            writableDatabase.rawQuery(
                "SELECT start, end_ts FROM workouts WHERE file = ? AND start < ? AND end_ts > ?",
                arrayOf(IMPORT_FILE, w.end.toString(), w.start.toString()),
            ).use { c -> c.map { it.getLong(0) to it.getLong(1) } }
                .filter { (start, end) -> sameWorkout(start, end, w.start, w.end) }
                .forEach { (start, _) -> writableDatabase.delete("workouts", "file = ? AND start = ?", arrayOf(IMPORT_FILE, start.toString())) }
        }
        writableDatabase.insertWithOnConflict(
            "workouts",
            null,
            ContentValues().apply {
                put("start", w.start)
                put("end_ts", w.end)
                put("tz", w.tz)
                put("sport", w.sport)
                put("file_subtype", w.fileSubtype)
                putOrNull("duration_s", w.durationS)
                putOrNull("distance_m", w.distanceM)
                putOrNull("kcal", w.kcal)
                putOrNull("avg_hr", w.avgHr)
                putOrNull("max_hr", w.maxHr)
                putOrNull("min_hr", w.minHr)
                putOrNull("steps", w.steps)
                putOrNull("avg_pace_s", w.avgPaceS)
                putOrNull("avg_cadence", w.avgCadence)
                putOrNull("ascent_m", w.ascentM)
                putOrNull("descent_m", w.descentM)
                putOrNull("load", w.load)
                w.effect?.let { put("effect", it) } ?: putNull("effect")
                put("file", file)
                put("phone_gps", if (phoneGps) 1 else 0)
                putAll(trainingValues(w))
                putOrNull("floors", w.floors)
                putOrNull("avg_power", w.avgPower)
                putOrNull("max_power", w.maxPower)
                putAll(zoneValues(w))
            },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
    }

    private fun zoneValues(w: Workout) = ContentValues().apply {
        ZONE_COLUMNS.forEachIndexed { i, column -> putOrNull(column, w.hrZones?.get(i)) }
    }

    private fun trainingValues(w: Workout) = ContentValues().apply {
        putOrNull("vo2_max", w.vo2max)
        putOrNull("vo2_max_level", w.vo2maxLevel)
        putOrNull("recovery_hours", w.recoveryHours)
        w.anaerobicEffect?.let { put("anaerobic_effect", it) } ?: putNull("anaerobic_effect")
        putOrNull("aerobic_level", w.aerobicLevel)
        putOrNull("anaerobic_level", w.anaerobicLevel)
        putOrNull("load_level", w.loadLevel)
        putOrNull("vitality_gain", w.vitalityGain)
    }

    /** Fills the schema-2 columns of a stored workout from its raw summary. */
    fun backfillWorkout(w: Workout) {
        writableDatabase.update("workouts", trainingValues(w), "start = ?", arrayOf(w.start.toString()))
    }

    fun workouts(limit: Int = 100): List<Workout> = readableDatabase.rawQuery(
        "SELECT $WORKOUT_COLUMNS FROM workouts ORDER BY start DESC LIMIT $limit",
        null,
    ).use { c -> c.map(::readWorkout) }

    /** Every workout that overlaps [from, to), newest first. */
    fun workoutsBetween(from: Long, to: Long): List<Workout> = readableDatabase.rawQuery(
        "SELECT $WORKOUT_COLUMNS FROM workouts WHERE end_ts > ? AND start < ? ORDER BY start DESC",
        arrayOf(from.toString(), to.toString()),
    ).use { c -> c.map(::readWorkout) }

    fun workout(start: Long): Workout? = readableDatabase.rawQuery(
        "SELECT $WORKOUT_COLUMNS FROM workouts WHERE start = ?",
        arrayOf(start.toString()),
    ).use { c -> c.map(::readWorkout).firstOrNull() }

    private fun readWorkout(c: Cursor) = Workout(
        c.getLong(0), c.getLong(1), c.getInt(2), c.getInt(3), c.getInt(4), c.int(5), c.int(6), c.int(7), c.int(8), c.int(9), c.int(10),
        c.int(11), c.int(12), c.int(13), c.int(14), c.int(15), c.int(16), c.dbl(17), c.getInt(18) == 1,
        c.int(19), c.int(20), c.int(21), c.dbl(22), c.int(23), c.int(24), c.int(25), c.int(26), c.int(27), c.int(28), c.int(29),
        hrZones = ZONE_COLUMNS.indices.map { c.int(30 + it) }.takeIf { zones -> zones.any { it != null } },
    )

    /** One second of a workout: [speed] in m/s, [alt] in m, [distance] in m since the start, [power] in W. */
    data class Sample(
        val time: Long,
        val hr: Int?,
        val speed: Double?,
        val cadence: Int?,
        val alt: Double? = null,
        val distance: Double? = null,
        val power: Int? = null,
    )

    fun putSamples(workout: Long, samples: List<Sample>) = tx { db ->
        samples.forEach { s ->
            db.insertWithOnConflict(
                "workout_samples",
                null,
                ContentValues().apply {
                    put("workout", workout)
                    put("ts", s.time)
                    putOrNull("hr", s.hr)
                    s.speed?.let { put("speed", it) } ?: putNull("speed")
                    putOrNull("cadence", s.cadence)
                    s.alt?.let { put("alt", it) } ?: putNull("alt")
                    s.distance?.let { put("distance", it) } ?: putNull("distance")
                    putOrNull("power", s.power)
                },
                SQLiteDatabase.CONFLICT_REPLACE,
            )
        }
    }

    fun samples(workout: Long): List<Sample> = readableDatabase.rawQuery(
        "SELECT ts, hr, speed, cadence, alt, distance, power FROM workout_samples WHERE workout = ? ORDER BY ts",
        arrayOf(workout.toString()),
    ).use { c -> c.map { Sample(it.getLong(0), it.int(1), it.dbl(2), it.int(3), it.dbl(4), it.dbl(5), it.int(6)) } }

    /** Replaces a workout's segments: the stretches between its pauses and laps. */
    fun putSegments(workout: Long, segments: List<WorkoutSegment>) = tx { db ->
        db.delete("workout_segments", "workout = ?", arrayOf(workout.toString()))
        segments.forEachIndexed { i, s ->
            db.insert(
                "workout_segments",
                null,
                ContentValues().apply {
                    put("workout", workout)
                    put("idx", i)
                    put("start", s.start)
                    put("end_ts", s.end)
                    putOrNull("type", s.type)
                    putOrNull("ends_lap", s.endsLap?.let { if (it) 1 else 0 })
                    putOrNull("distance_m", s.distanceM)
                    putOrNull("floors", s.floors)
                },
            )
        }
    }

    /** A workout's segments in order; empty for an import or a file without details. */
    fun segments(workout: Long): List<WorkoutSegment> = readableDatabase.rawQuery(
        "SELECT start, end_ts, type, ends_lap, distance_m, floors FROM workout_segments WHERE workout = ? ORDER BY idx",
        arrayOf(workout.toString()),
    ).use { c -> c.map { WorkoutSegment(it.getLong(0), it.getLong(1), it.int(2), it.int(3)?.let { v -> v == 1 }, it.int(4), it.int(5)) } }

    /** The workout's own heart rate (time, bpm) in [from, to]. */
    fun workoutHeartRates(workout: Long, from: Long, to: Long): List<Pair<Long, Int>> = readableDatabase.rawQuery(
        "SELECT ts, hr FROM workout_samples WHERE workout = ? AND ts >= ? AND ts <= ? AND hr > 0 ORDER BY ts",
        arrayOf(workout.toString(), from.toString(), to.toString()),
    ).use { c -> c.map { it.getLong(0) to it.getInt(1) } }

    /** When the first workout after the one that started at [start] began. */
    fun nextWorkoutStart(start: Long): Long? =
        readableDatabase.rawQuery("SELECT MIN(start) FROM workouts WHERE start > ?", arrayOf(start.toString()))
            .use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }

    data class Point(val time: Long, val lat: Double, val lon: Double, val alt: Double?, val accuracy: Double?)

    /** [source] 0 = from the band's GPS file, 1 = recorded by this phone during the workout. */
    fun putRoute(workout: Long, points: List<Point>, source: Int) = tx { db ->
        points.forEach { p ->
            db.insertWithOnConflict(
                "route",
                null,
                ContentValues().apply {
                    put("workout", workout)
                    put("ts", p.time)
                    put("lat", p.lat)
                    put("lon", p.lon)
                    p.alt?.let { put("alt", it) } ?: putNull("alt")
                    p.accuracy?.let { put("accuracy", it) } ?: putNull("accuracy")
                    put("source", source)
                },
                SQLiteDatabase.CONFLICT_REPLACE,
            )
        }
    }

    /** The route for a workout: the band's own track if it has one, else what the phone recorded. */
    fun route(workout: Long): List<Point> {
        fun bySource(source: Int) = readableDatabase.rawQuery(
            "SELECT ts, lat, lon, alt, accuracy FROM route WHERE workout = ? AND source = ? ORDER BY ts",
            arrayOf(workout.toString(), source.toString()),
        ).use { c -> c.map { Point(it.getLong(0), it.getDouble(1), it.getDouble(2), it.dbl(3), it.dbl(4)) } }
        return bySource(0).ifEmpty { bySource(1) }
    }

    /**
     * Phone-recorded points are stored under workout 0 until the band's summary arrives; then the
     * ones inside the workout move to it.
     */
    fun attachPhoneRoute(workout: Long, end: Long) {
        writableDatabase.execSQL(
            "UPDATE OR REPLACE route SET workout = ? WHERE workout = 0 AND source = 1 AND ts >= ? AND ts <= ?",
            arrayOf(workout, workout - 60, end + 60),
        )
        val hasRoute = writableDatabase.rawQuery(
            "SELECT 1 FROM route WHERE workout = ? AND source IN (0, 1) LIMIT 1",
            arrayOf(workout.toString()),
        ).use { it.moveToFirst() }
        if (hasRoute) markPhoneGps(workout)
    }

    /** Marks the workout's route as the phone's, if the phone recorded one: the band may have its own GPS. */
    fun markPhoneGps(start: Long) {
        writableDatabase.execSQL(
            "UPDATE workouts SET phone_gps = 1 WHERE start = ? AND EXISTS (SELECT 1 FROM route WHERE workout = workouts.start AND source = 1)",
            arrayOf(start),
        )
    }

    /**
     * Removes what the band's files produced and marks the files unread, so they can be read again.
     * History imported from Mi Fitness has no raw file to come back from, so it stays: sleeps name
     * their source, and other rows go only when an import can't have written them (it never fills
     * these columns) or a manual file covers their time. What it filled in elsewhere is set aside
     * for [putBackKept].
     */
    fun clearDerived() = tx { db ->
        if (db.isTrue(KeptValues.IMPORTED)) KeptValues.setAside.forEach { db.execSQL(it) }
        listOf("workout_samples", "workout_segments", "hrv", "health_alerts", "health_alert_readings").forEach { db.delete(it, null, null) }
        db.delete("minutes", "total_kcal IS NOT NULL OR energy IS NOT NULL OR intensity IS NOT NULL OR abnormal IS NOT NULL", null)
        db.delete("summaries", "updated_at IS NOT NULL", null)
        db.delete("manual", "kind IN (${ManualKind.TEMPERATURE.ordinal}, ${ManualKind.BLOOD_PRESSURE.ordinal})", null)
        db.rawQuery("SELECT bytes FROM raw_files WHERE type = 0 AND subtype = 6 AND detail = 0", null)
            .use { c -> c.map { manualCover(it.getBlob(0)) } }
            .filterNotNull()
            .forEach { db.delete("manual", "ts BETWEEN ? AND ?", arrayOf(it.first.toString(), it.last.toString())) }
        db.delete("sleep", "file IS NOT ?", arrayOf(IMPORT_FILE))
        db.delete("sleep_stages", "session NOT IN (SELECT start FROM sleep)", null)
        db.delete("route", "source = 0", null)
        db.execSQL("UPDATE raw_files SET parsed = 0, note = NULL")
    }

    /** Puts back what [clearDerived] set aside, once every file is read again. False when there was nothing. */
    fun putBackKept(): Boolean {
        if (!readableDatabase.isTrue(KeptValues.PENDING)) return false
        tx { db -> KeptValues.putBack.forEach { db.execSQL(it) } }
        return true
    }

    private inline fun tx(block: (SQLiteDatabase) -> Unit) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            block(db)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    companion object {
        private const val VERSION = 8

        /** The database schema this build reads; a backup from a newer one can't be restored. */
        const val SCHEMA_VERSION = VERSION
        private const val SLEEP_COLUMNS = "start, end_ts, tz, deep_min, light_min, rem_min, awake_min, score, avg_hr, avg_spo2, " +
            "is_nap, source, efficiency_pct, fall_asleep_sec, in_bed_sec, bed_time, out_of_bed_time, band_hrv_avg, " +
            "band_hrv_median, band_hrv_min, band_hrv_max, band_hrv_baseline_min, band_hrv_baseline_max, breathing_rate, breathing_quality"
        private const val SLEEP_V8 = "breathing_rate REAL, breathing_quality INTEGER"
        private val ZONE_COLUMNS = listOf("hrm_extreme_duration", "hrm_anaerobic_duration", "hrm_aerobic_duration", "hrm_fat_burning_duration", "hrm_warm_up_duration")
        private val WORKOUT_V8 = ZONE_COLUMNS.joinToString { "$it INTEGER" }
        private val WORKOUT_COLUMNS = "start, end_ts, tz, sport, file_subtype, duration_s, distance_m, kcal, avg_hr, max_hr, " +
            "min_hr, steps, avg_pace_s, avg_cadence, ascent_m, descent_m, load, effect, phone_gps, vo2_max, vo2_max_level, " +
            "recovery_hours, anaerobic_effect, aerobic_level, anaerobic_level, load_level, vitality_gain, floors, avg_power, max_power, " + ZONE_COLUMNS.joinToString()

        /** Columns added in schema 6: all-day sleep v5 timing/efficiency details and v6 band HRV summary. */
        private const val SLEEP_V6 = "efficiency_pct INTEGER, fall_asleep_sec INTEGER, in_bed_sec INTEGER, " +
            "bed_time INTEGER, out_of_bed_time INTEGER, band_hrv_avg INTEGER, band_hrv_median INTEGER, " +
            "band_hrv_min INTEGER, band_hrv_max INTEGER, band_hrv_baseline_min INTEGER, band_hrv_baseline_max INTEGER"

        /** Columns added in schema 2 (spec-hrv-vo2-load.md §8.1). */
        private const val SUMMARY_V2 = "recovery_hours INTEGER, updated_at INTEGER, load_level INTEGER, vitality_low INTEGER, " +
            "vitality_medium INTEGER, vitality_high INTEGER, vitality_suggest_type INTEGER, vitality_suggest_min INTEGER, " +
            "fitness_status INTEGER, fitness_level INTEGER, fatigue_level INTEGER, training_stress INTEGER"
        private const val WORKOUT_V2 = "vo2_max INTEGER, vo2_max_level INTEGER, recovery_hours INTEGER, anaerobic_effect REAL, " +
            "aerobic_level INTEGER, anaerobic_level INTEGER, load_level INTEGER, vitality_gain INTEGER"

        /** VO₂ max estimates imported from Mi Fitness (band values live on their workouts). */
        private const val VO2_TABLE = "CREATE TABLE IF NOT EXISTS vo2max (ts INTEGER PRIMARY KEY, value INTEGER, level INTEGER)"

        /** Schema 3: nightly HRV, one row per sleep it was computed for (keyed by that sleep's start). */
        private const val HRV_TABLE = "CREATE TABLE IF NOT EXISTS hrv (start INTEGER PRIMARY KEY, end_ts INTEGER, tz INTEGER, " +
            "rmssd REAL, windows INTEGER, used INTEGER, file TEXT)"

        /** Columns added in schema 4: pre-reset offsets and last raw band counters on daily summaries. */
        private const val SUMMARY_V4 = "steps_offset INTEGER, steps_band INTEGER, kcal_offset INTEGER, kcal_band INTEGER"

        /** Added in schema 7 (6 is taken by the sleep details): workout floors and power, per-second height, distance and power, and laps. */
        private const val WORKOUT_V7 = "floors INTEGER, avg_power INTEGER, max_power INTEGER"
        private const val SAMPLE_V7 = "alt REAL, distance REAL, power INTEGER"
        private const val SEGMENTS_TABLE = "CREATE TABLE IF NOT EXISTS workout_segments (workout INTEGER, idx INTEGER, start INTEGER, " +
            "end_ts INTEGER, type INTEGER, ends_lap INTEGER, distance_m INTEGER, floors INTEGER, PRIMARY KEY (workout, idx))"

        /**
         * The band's health alerts, keyed by start and [AlertKind.code], and their readings. The index
         * finds the few minutes with an abnormal heart rate without reading them all.
         */
        private val ALERT_TABLES = listOf(
            "CREATE TABLE IF NOT EXISTS health_alerts (start INTEGER, kind INTEGER, end_ts INTEGER, tz INTEGER, threshold INTEGER, " +
                "peak INTEGER, file TEXT, PRIMARY KEY (start, kind))",
            "CREATE TABLE IF NOT EXISTS health_alert_readings (alert_start INTEGER, kind INTEGER, ts INTEGER, value INTEGER, " +
                "PRIMARY KEY (alert_start, kind, ts))",
            "CREATE INDEX IF NOT EXISTS minutes_abnormal ON minutes (ts) WHERE abnormal = 1",
        )

        @Volatile private var instance: HealthStore? = null

        /** The `file` value on sleeps and workouts that came from a Mi Fitness export. */
        const val IMPORT_FILE = "mifitness-export"

        val EXPORT_TABLES = setOf(
            "summaries", "minutes", "manual", "sleep", "sleep_stages", "workouts", "workout_samples", "workout_segments", "route", "vo2max", "hrv",
            "health_alerts", "health_alert_readings",
        )

        /**
         * Whether two workouts are copies of one: they share at least half of the longer one's time. A
         * band file with a wrong end time covers other workouts whole, and those must stay.
         */
        internal fun sameWorkout(start: Long, end: Long, otherStart: Long, otherEnd: Long): Boolean {
            val shared = minOf(end, otherEnd) - maxOf(start, otherStart)
            return shared > 0 && shared * 2 >= maxOf(end - start, otherEnd - otherStart)
        }

        fun get(context: Context): HealthStore = instance ?: synchronized(this) {
            instance ?: HealthStore(context.applicationContext).also { instance = it }
        }
    }
}

private fun ContentValues.putOrNull(key: String, value: Int?) = if (value == null) putNull(key) else put(key, value)

private fun ContentValues.putOrNull(key: String, value: Long?) = if (value == null) putNull(key) else put(key, value)

private fun Cursor.int(i: Int): Int? = if (isNull(i)) null else getInt(i)

private fun Cursor.long(i: Int): Long? = if (isNull(i)) null else getLong(i)

private fun Cursor.dbl(i: Int): Double? = if (isNull(i)) null else getDouble(i)

private fun SQLiteDatabase.isTrue(query: String): Boolean = rawQuery(query, null).use { it.moveToFirst() && it.getInt(0) != 0 }

private inline fun <T> Cursor.map(read: (Cursor) -> T): List<T> {
    val out = ArrayList<T>(count.coerceAtLeast(0))
    while (moveToNext()) out += read(this)
    return out
}
