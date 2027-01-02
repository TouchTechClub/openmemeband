package club.touchtech.openmemeband.protocol.mifitness

import club.touchtech.openmemeband.protocol.activity.BandHrv
import club.touchtech.openmemeband.protocol.activity.ManualKind
import club.touchtech.openmemeband.protocol.activity.SleepDays
import club.touchtech.openmemeband.protocol.activity.SleepParsers
import club.touchtech.openmemeband.protocol.activity.SleepSegment
import club.touchtech.openmemeband.protocol.activity.SleepSession
import club.touchtech.openmemeband.protocol.activity.SleepStage
import java.io.InputStream
import kotlin.math.roundToInt

/** What the importer takes out of a Mi Fitness export. Times are Unix seconds (UTC instants). */
public sealed interface ExportRecord {
    /** One minute of per-minute data; a row fills only the fields its key carries. */
    public data class Minute(
        val time: Long,
        val steps: Int? = null,
        val distanceM: Int? = null,
        val kcal: Int? = null,
        val heartRate: Int? = null,
        val spo2: Int? = null,
        val stress: Int? = null,
    ) : ExportRecord

    public data class Manual(val time: Long, val kind: ManualKind, val value: Int) : ExportRecord

    /** A night's score from a `daily_report/sleep` row, for the session that starts at [bedtime]. */
    public data class SleepScore(val bedtime: Long, val score: Int) : ExportRecord

    /** A daily segment can supplement an existing session even when it lacks a wake time. */
    public data class SleepDetails(
        val bedtime: Long,
        val bandHrv: BandHrv? = null,
        val breathingRate: Double? = null,
        val breathingQuality: Int? = null,
        val bedTime: Long? = null,
        val outOfBedTime: Long? = null,
        val efficiencyPct: Int? = null,
    ) : ExportRecord

    /** A day's figures from one `daily_report` row; [dayAnchor] is the row's `Time`. */
    public data class Daily(
        val dayAnchor: Long,
        val steps: Int? = null,
        val distanceM: Int? = null,
        val kcal: Int? = null,
        val avgHr: Int? = null,
        val minHr: Int? = null,
        val maxHr: Int? = null,
        val restingHr: Int? = null,
        val avgStress: Int? = null,
        val minStress: Int? = null,
        val maxStress: Int? = null,
        val avgSpo2: Int? = null,
        val minSpo2: Int? = null,
        val maxSpo2: Int? = null,
        val standHours: Int? = null,
        val loadDay: Int? = null,
        val loadWeek: Int? = null,
        /** 1 low, 2 optimal, 3 high, 4 very high. */
        val loadLevel: Int? = null,
        val vitalityTotal: Int? = null,
        val vitalityLow: Int? = null,
        val vitalityMedium: Int? = null,
        val vitalityHigh: Int? = null,
        val vitalitySuggestedType: Int? = null,
        val vitalitySuggestedMin: Int? = null,
    ) : ExportRecord

    /** One VO₂ max estimate (mL/kg/min) from the `vo2_max` key. */
    public data class Vo2Max(val time: Long, val value: Int, val level: Int?) : ExportRecord

    /** [zoneKnown] is false when the row had no time zone; the session's offset is then 0. */
    public data class Sleep(val session: SleepSession, val zoneKnown: Boolean) : ExportRecord

    public data class Workout(
        val start: Long,
        val end: Long,
        val zoneOffsetSeconds: Int?,
        val sport: Int,
        val protoType: Int?,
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
        val vo2max: Int? = null,
        val vo2maxLevel: Int? = null,
        val recoveryHours: Int? = null,
        val anaerobicEffect: Double? = null,
        val loadLevel: Int? = null,
        /** Seconds, extreme first as in WorkoutSummary. Missing zones stay null. */
        val hrZones: List<Int?>? = null,
    ) : ExportRecord
}

/**
 * Reads the health tables of a Mi Fitness personal-data export (docs/protocol/spec-mi-fitness-export.md).
 * Only three tables are read; everything else in the zip (profile, settings, feedback) is never opened.
 * Columns are found by header name. The account ID column is never read.
 */
public object MiFitnessExport {
    /** Sleep source code for imported sessions: ranks below anything synced from the band. */
    public const val SLEEP_SOURCE: Int = 100

    public enum class Table(public val suffix: String) {
        FITNESS_DATA("hlth_center_fitness_data"),
        DAILY("hlth_center_aggregated_fitness_data"),
        WORKOUTS("hlth_center_sport_record"),
    }

    /** The table a zip member holds, by the end of its name; null for members we never read. */
    public fun tableOf(memberName: String): Table? {
        val name = memberName.substringAfterLast('/').lowercase()
        if (!name.endsWith(".csv")) return null
        return Table.entries.firstOrNull { name.endsWith("_${it.suffix}.csv") || name == "${it.suffix}.csv" }
    }

    /** Counts for the log: structure only, never values. */
    public class Stats {
        public var rows: Int = 0
        public var records: Int = 0
        public var badRows: Int = 0
        public var dropped: Int = 0
        public val keys: MutableMap<String, Int> = sortedMapOf()
        public val unknownKeys: MutableMap<String, Int> = sortedMapOf()

        override fun toString(): String =
            "$rows rows, $records records, $badRows bad, $dropped dropped; keys ${keys.entries.joinToString { "${it.key} ${it.value}" }}" +
                if (unknownKeys.isEmpty()) "" else "; skipped ${unknownKeys.entries.joinToString { "${it.key} ${it.value}" }}"
    }

    private const val BED_MARGIN_S = 12 * 3600L
    private const val EARLIEST = 1_388_534_400L // 2014-01-01

    /** Streams [input] (one table's CSV) into [sink]. [now] bounds timestamps from the future. */
    public fun read(table: Table, input: InputStream, now: Long, stats: Stats, sink: (ExportRecord) -> Unit) {
        CsvReader(input.reader(Charsets.UTF_8)).use { csv ->
            val header = csv.next()?.map { it.trim().lowercase() } ?: return
            fun col(name: String) = header.indexOf(name)
            val keyCol = col("key")
            val timeCol = col("time")
            val valueCol = col("value")
            val tagCol = col("tag")
            if (keyCol < 0 || valueCol < 0) return
            fun ok(t: Long?) = t != null && t in EARLIEST..(now + 86_400)
            while (true) {
                val row = csv.next() ?: break
                stats.rows++
                if (row.size <= maxOf(keyCol, valueCol)) {
                    stats.badRows++
                    continue
                }
                val key = row[keyCol]
                val tag = if (tagCol >= 0) row.getOrNull(tagCol) else null
                val time = if (timeCol >= 0) row.getOrNull(timeCol)?.trim()?.toLongOrNull() else null
                val emitted = ArrayList<ExportRecord>(1)
                val known = when (table) {
                    Table.FITNESS_DATA -> fitness(key, time, row[valueCol], emitted, stats)
                    Table.DAILY -> if (tag != "daily_report") false else daily(key, time, row[valueCol], emitted, stats)
                    Table.WORKOUTS -> workout(key, time, row[valueCol], emitted, stats)
                }
                val label = if (tag != null) "$tag/$key" else key
                if (!known) {
                    stats.unknownKeys.merge(label, 1, Int::plus)
                    continue
                }
                stats.keys.merge(label, 1, Int::plus)
                emitted.forEach { r ->
                    if (ok(timeOf(r))) {
                        stats.records++
                        sink(r)
                    } else {
                        stats.dropped++
                    }
                }
            }
        }
    }

    private fun timeOf(r: ExportRecord): Long = when (r) {
        is ExportRecord.Minute -> r.time
        is ExportRecord.Manual -> r.time
        is ExportRecord.Daily -> r.dayAnchor
        is ExportRecord.SleepScore -> r.bedtime
        is ExportRecord.SleepDetails -> r.bedtime
        is ExportRecord.Sleep -> r.session.start
        is ExportRecord.Workout -> r.start
        is ExportRecord.Vo2Max -> r.time
    }

    // --- value helpers ---

    private fun Map<String, Any?>.num(k: String): Double? = when (val v = this[k]) {
        is Double -> v
        is String -> v.toDoubleOrNull()
        else -> null
    }

    private fun Map<String, Any?>.int(k: String): Int? = num(k)?.takeIf { it in Int.MIN_VALUE.toDouble()..Int.MAX_VALUE.toDouble() }?.roundToInt()

    private fun Map<String, Any?>.reading(range: IntRange, vararg names: String): Double? =
        names.firstNotNullOfOrNull { key -> num(key)?.takeIf { it >= range.first && it <= range.last } }

    private fun Map<String, Any?>.long(k: String): Long? = num(k)?.toLong()

    /** A count that may be 0 (a rest day's load); negatives are "no value". */
    private fun Map<String, Any?>.count(k: String): Int? = int(k)?.takeIf { it >= 0 }

    /** A positive reading; 0 and negatives are the export's "no value". */
    private fun Map<String, Any?>.pos(k: String): Int? = int(k)?.takeIf { it > 0 }

    /** Parses the JSON value; counts and returns null when it isn't an object. */
    private fun value(text: String, stats: Stats): Map<String, Any?>? = Json.obj(text).also { if (it == null) stats.badRows++ }

    // --- hlth_center_fitness_data ---

    private val FITNESS_KEYS = setOf(
        "heart_rate", "single_heart_rate", "resting_heart_rate", "steps", "calories", "spo2", "single_spo2",
        "stress", "single_stress", "sleep", "watch_night_sleep", "watch_daytime_sleep", "training_load", "vitality", "vo2_max",
    )

    private fun fitness(key: String, rowTime: Long?, text: String, out: MutableList<ExportRecord>, stats: Stats): Boolean {
        if (key !in FITNESS_KEYS) return false
        val v = value(text, stats) ?: return true
        val t = v.long("time") ?: rowTime
        when (key) {
            "heart_rate" -> v.int("bpm")?.takeIf { it in 20..250 }?.let { if (t != null) out += ExportRecord.Minute(minute(t), heartRate = it) }
            "single_heart_rate" -> v.int("bpm")?.takeIf { it in 20..250 }?.let { if (t != null) out += ExportRecord.Manual(t, ManualKind.HEART_RATE, it) }
            "resting_heart_rate" -> v.int("bpm")?.takeIf { it in 20..250 }?.let { bpm ->
                (v.long("date_time") ?: rowTime)?.let { out += ExportRecord.Daily(it, restingHr = bpm) }
            }
            "steps" -> if (t != null) {
                val steps = v.int("steps")
                val distance = v.int("distance")
                val kcal = v.int("calories")
                if ((steps ?: 0) > 0 || (distance ?: 0) > 0 || (kcal ?: 0) > 0) out += ExportRecord.Minute(minute(t), steps, distance, kcal)
            }
            "calories" -> v.pos("calories")?.let { if (t != null) out += ExportRecord.Minute(minute(t), kcal = it) }
            "spo2" -> v.int("spo2")?.takeIf { it in 50..100 }?.let { if (t != null) out += ExportRecord.Minute(minute(t), spo2 = it) }
            "single_spo2" -> v.int("spo2")?.takeIf { it in 50..100 }?.let { if (t != null) out += ExportRecord.Manual(t, ManualKind.SPO2, it) }
            "stress" -> v.int("stress")?.takeIf { it in 1..100 }?.let { if (t != null) out += ExportRecord.Minute(minute(t), stress = it) }
            "single_stress" -> v.int("stress")?.takeIf { it in 1..100 }?.let { if (t != null) out += ExportRecord.Manual(t, ManualKind.STRESS, it) }
            // One row per day, keyed by date_time (UTC midnight in the user's export).
            "training_load" -> (v.long("date_time") ?: rowTime)?.let { day ->
                out += ExportRecord.Daily(
                    day,
                    loadDay = v.count("current_day_train_load"),
                    loadWeek = v.count("wtl_sum"),
                    loadLevel = v.int("current_train_load_level")?.takeIf { it in 1..4 },
                )
            }
            "vitality" -> (v.long("date_time") ?: rowTime)?.let { day ->
                out += ExportRecord.Daily(
                    day,
                    vitalityTotal = v.count("latest_accumulated_vitality"),
                    vitalityLow = v.count("daily_low_intensity_vitality"),
                    vitalityMedium = v.count("daily_medium_intensity_vitality"),
                    vitalityHigh = v.count("daily_high_intensity_vitality"),
                    vitalitySuggestedType = v.count("suggested_activity_type"),
                    vitalitySuggestedMin = v.count("suggested_activity_duration"),
                )
            }
            "vo2_max" -> v.int("vo2_max")?.takeIf { it in 10..100 }?.let { if (t != null) out += ExportRecord.Vo2Max(t, it, v.pos("vo2_max_level")) }
            else -> {
                // Sleep: one flat session, or an all-day aggregate with the sessions in segment_details.
                v.sessions().forEach { s ->
                    val zone = s.int("timezone") ?: v.int("timezone")
                    sleep(s, key == "watch_daytime_sleep", zone)?.let { out += ExportRecord.Sleep(it, zoneKnown = zone != null) }
                }
            }
        }
        return true
    }

    private fun minute(t: Long) = t - Math.floorMod(t, 60L)

    /** Stage codes: the band's own (2 deep, 3 light, 4 REM, 5 awake, 6 asleep), plus the 22xxx scheme. */
    private fun stage(code: Int): SleepStage = when (code) {
        22001, 22103 -> SleepStage.DEEP
        22002, 22101, 22105 -> SleepStage.LIGHT
        22102 -> SleepStage.REM
        22003, 22104, 22106, 22107 -> SleepStage.AWAKE
        else -> SleepParsers.nightStage(code)
    }

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.sessions() =
        (this["segment_details"] as? List<*>)?.mapNotNull { it as? Map<String, Any?> }?.ifEmpty { null } ?: listOf(this)

    private fun sleepDetails(s: Map<String, Any?>, start: Long, end: Long?): ExportRecord.SleepDetails {
        val avg = s.reading(5..300, "avg_hrv", "avgHrv")?.roundToInt()
        val min = s.reading(5..300, "min_hrv", "minHrv")?.roundToInt()
        val max = s.reading(5..300, "max_hrv", "maxHrv")?.roundToInt()
        val reversed = min != null && max != null && min > max
        val hrv = BandHrv(
            average = avg,
            min = min?.takeUnless { reversed || (avg != null && it > avg) },
            max = max?.takeUnless { reversed || (avg != null && it < avg) },
        )
        val latestWake = end ?: (start + 86_400)
        return ExportRecord.SleepDetails(
            bedtime = start,
            bandHrv = hrv.takeUnless { it == BandHrv() },
            breathingRate = s.reading(6..40, "avg_breath", "avg_breath_rate", "avgBreathRate", "breath_rate", "respiratory_rate", "avg_respiratory_rate"),
            breathingQuality = s.reading(1..100, "breath_quality", "breathQuality", "sleep_breath_quality", "breathing_score", "breath_score")?.roundToInt(),
            bedTime = s.long("bed_timestamp")?.takeIf { it in (start - BED_MARGIN_S)..start },
            outOfBedTime = s.long("out_bed_timestamp")?.takeIf { it in (end ?: start)..(latestWake + BED_MARGIN_S) },
            efficiencyPct = s.reading(1..100, "sleep_efficiency")?.roundToInt(),
        )
    }

    private fun sleep(s: Map<String, Any?>, daytime: Boolean, zoneQuarterHours: Int?): SleepSession? {
        val start = s.long("bedtime") ?: return null
        val end = s.long("wake_up_time")?.takeIf { it > start } ?: return null
        if (end - start > 24 * 3600) return null
        val zone = (zoneQuarterHours ?: 0) * 900
        val segments = (s["items"] as? List<*>).orEmpty().mapNotNull { item ->
            val m = item as? Map<*, *> ?: return@mapNotNull null
            fun n(vararg keys: String) = keys.firstNotNullOfOrNull { (m[it] as? Double)?.toLong() }
            val a = n("start_time", "start") ?: return@mapNotNull null
            val b = n("end_time", "end")?.takeIf { it > a } ?: return@mapNotNull null
            val state = n("state")?.toInt() ?: return@mapNotNull null
            SleepSegment(a, b, stage(state))
        }.sortedBy { it.start }
        val deepMin = s.int("sleep_deep_duration")
        val lightMin = s.int("sleep_light_duration")
        val remMin = s.int("sleep_rem_duration")
        val awakeMin = s.int("sleep_awake_duration")
        val stagedAsleep = listOfNotNull(deepMin, lightMin, remMin).takeIf { it.isNotEmpty() }?.sum()
            ?: segments.filter { it.stage != SleepStage.AWAKE && it.stage != SleepStage.OUT_OF_BED }
                .takeIf { it.isNotEmpty() }
                ?.sumOf { (it.end - it.start).toInt() }
                ?.div(60)
        val asleepMin = stagedAsleep ?: ((end - start) / 60).toInt()
        val details = sleepDetails(s, start, end)
        return SleepSession(
            start = start,
            end = end,
            zoneOffsetSeconds = zone,
            source = SLEEP_SOURCE,
            nap = SleepDays.isNap(daytime, asleepMin),
            segments = segments,
            score = (s.int("total_score") ?: s.int("sleep_score"))?.takeIf { it in 1..100 },
            deepMin = deepMin,
            lightMin = lightMin,
            remMin = remMin,
            awakeMin = awakeMin,
            avgHr = s.pos("avg_hr"),
            avgSpo2 = s.pos("avg_spo2"),
            bandHrv = details.bandHrv,
            breathingRate = details.breathingRate,
            breathingQuality = details.breathingQuality,
            bedTime = details.bedTime,
            outOfBedTime = details.outOfBedTime,
            efficiencyPct = details.efficiencyPct,
        )
    }

    // --- hlth_center_aggregated_fitness_data ---

    private fun daily(key: String, time: Long?, text: String, out: MutableList<ExportRecord>, stats: Stats): Boolean {
        if (key !in setOf("steps", "calories", "heart_rate", "spo2", "stress", "valid_stand", "sleep")) return false
        val v = value(text, stats) ?: return true
        if (key == "sleep") {
            // Only the score belongs to the longest session. Other readings stay with their segment.
            val longest = v.sessions().mapNotNull { s ->
                val start = s.long("bedtime") ?: return@mapNotNull null
                val end = s.long("wake_up_time")
                if (end != null && end - start !in 1..86_400L) return@mapNotNull null
                val details = sleepDetails(s, start, end)
                if (details != ExportRecord.SleepDetails(start)) out += details
                start to (s.int("duration") ?: 0)
            }.maxByOrNull { it.second }
            val score = v.reading(1..100, "sleep_score")?.roundToInt()
            if (longest != null && score != null) out += ExportRecord.SleepScore(longest.first, score)
            return true
        }
        val day = time ?: return true
        out += when (key) {
            "steps" -> ExportRecord.Daily(day, steps = v.int("steps"), distanceM = v.int("distance"), kcal = v.int("calories"))
            "calories" -> ExportRecord.Daily(day, kcal = v.int("calories"))
            "heart_rate" -> ExportRecord.Daily(day, avgHr = v.pos("avg_hr"), minHr = v.pos("min_hr"), maxHr = v.pos("max_hr"), restingHr = v.pos("avg_rhr"))
            "spo2" -> ExportRecord.Daily(day, avgSpo2 = v.pos("avg_spo2"), minSpo2 = v.pos("min_spo2"), maxSpo2 = v.pos("max_spo2"))
            "stress" -> ExportRecord.Daily(day, avgStress = v.pos("avg_stress"), minStress = v.pos("min_stress"), maxStress = v.pos("max_stress"))
            else -> ExportRecord.Daily(day, standHours = v.int("count")?.takeIf { it in 0..24 })
        }
        return true
    }

    // --- hlth_center_sport_record ---

    /** Sport codes for the export's Key strings, used only when `sport_type` is missing. */
    private val SPORT_KEYS = mapOf(
        "outdoor_running" to 1, "outdoor_walking" to 2, "indoor_running" to 3, "climbing" to 4, "cross_hiking" to 5,
        "outdoor_riding" to 6, "indoor_riding" to 7, "free_training" to 8, "pool_swimming" to 9, "open_swimming" to 10,
        "elliptical_trainer" to 11, "yoga" to 12, "rowing_machine" to 13, "rope_skipping" to 14, "outdoor_hiking" to 15,
        "high_interval_training" to 16, "indoor_walking" to 333,
    )

    private val ZONES = listOf("extreme", "anaerobic", "aerobic", "fat_burning", "warm_up")

    private fun workout(key: String, rowTime: Long?, text: String, out: MutableList<ExportRecord>, stats: Stats): Boolean {
        val v = value(text, stats) ?: return true
        val start = v.long("start_time") ?: v.long("time") ?: v.long("timestamp") ?: rowTime ?: return true
        val duration = v.pos("duration")
        val end = v.long("end_time")?.takeIf { it > start } ?: duration?.let { start + it } ?: return true
        val elapsed = (end - start).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val zones = ZONES.map { v.reading(0..elapsed, "hrm_${it}_duration")?.roundToInt() }
        out += ExportRecord.Workout(
            start = start,
            end = end,
            zoneOffsetSeconds = (v.int("timezone") ?: v.int("time_zone"))?.let { it * 900 },
            sport = v.int("sport_type") ?: SPORT_KEYS[key] ?: 0,
            protoType = v.int("proto_type"),
            durationS = duration,
            distanceM = v.pos("distance"),
            kcal = v.pos("calories"),
            avgHr = v.pos("avg_hrm"),
            maxHr = v.pos("max_hrm"),
            minHr = v.pos("min_hrm"),
            steps = v.pos("steps"),
            avgPaceS = v.pos("avg_pace"),
            avgCadence = v.pos("avg_cadence"),
            ascentM = v.int("rise_height"),
            descentM = v.int("fall_height"),
            load = v.pos("train_load"),
            effect = v.num("train_effect")?.takeIf { it > 0 },
            vo2max = v.int("vo2_max")?.takeIf { it in 10..100 },
            vo2maxLevel = v.pos("vo2_max_level"),
            recoveryHours = v.pos("recover_time"),
            anaerobicEffect = v.num("anaerobic_train_effect")?.takeIf { it > 0 && it <= 5.5 },
            loadLevel = v.pos("train_load_level"),
            hrZones = zones.takeIf { it.any { seconds -> seconds != null } && it.sumOf { seconds -> seconds?.toLong() ?: 0L } <= elapsed },
        )
        return true
    }
}
