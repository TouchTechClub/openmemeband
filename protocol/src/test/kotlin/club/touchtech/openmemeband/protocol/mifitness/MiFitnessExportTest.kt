package club.touchtech.openmemeband.protocol.mifitness

import club.touchtech.openmemeband.protocol.activity.BandHrv
import club.touchtech.openmemeband.protocol.activity.ManualKind
import club.touchtech.openmemeband.protocol.activity.SleepStage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Rows are the invented examples from docs/protocol/spec-mi-fitness-export.md §11. */
class MiFitnessExportTest {
    private val now = 1_767_400_000L

    private fun read(table: MiFitnessExport.Table, text: String): Pair<List<ExportRecord>, MiFitnessExport.Stats> {
        val out = ArrayList<ExportRecord>()
        val stats = MiFitnessExport.Stats()
        MiFitnessExport.read(table, ("﻿" + text.trimIndent()).byteInputStream(), now, stats) { out += it }
        return out to stats
    }

    @Test
    fun `member names map to tables by suffix`() {
        assertEquals(MiFitnessExport.Table.FITNESS_DATA, MiFitnessExport.tableOf("20260101_123_MiFitness_hlth_center_fitness_data.csv"))
        assertEquals(MiFitnessExport.Table.DAILY, MiFitnessExport.tableOf("20260101_123_MiFitness_hlth_center_aggregated_fitness_data.csv"))
        assertEquals(MiFitnessExport.Table.WORKOUTS, MiFitnessExport.tableOf("x/20260101_123_MiFitness_hlth_center_sport_record.csv"))
        assertNull(MiFitnessExport.tableOf("20260101_123_MiFitness_user_member_profile.csv"))
        assertNull(MiFitnessExport.tableOf("20260101_123_MiFitness_hlth_center_sport_track_data.csv"))
        assertNull(MiFitnessExport.tableOf("MiFitness_data_copy_guide.pdf"))
    }

    @Test
    fun `csv handles doubled quotes and wrapped lines`() {
        assertEquals(listOf("a", "{\"x\":1}", "b"), CsvReader.parse("a,\"{\"\"x\"\":1}\",b"))
        assertEquals(listOf("Uid", "Sid", "Key"), CsvReader.parse("\"Uid,Sid,Key\""))
        assertEquals(
            listOf("100", "200", "heart_rate", "{\"time\":1}", "5"),
            CsvReader.parse("\"100,200,heart_rate,\"{\"\"time\"\":1}\",5\""),
        )
        assertEquals(listOf("", "x", ""), CsvReader.parse(",x,"))
    }

    @Test
    fun `json reads nested values`() {
        val v = Json.obj("""{"a":1.5,"b":[{"c":"d\"e"},null,true],"f":-2e1}""")!!
        assertEquals(1.5, v["a"])
        assertEquals(listOf(mapOf("c" to "d\"e"), null, true), v["b"])
        assertEquals(-20.0, v["f"])
        assertNull(Json.obj("not json"))
    }

    @Test
    fun `fitness data`() {
        val (records, stats) = read(
            MiFitnessExport.Table.FITNESS_DATA,
            """
            Uid,Sid,Key,Time,Value,UpdateTime
            100,200,heart_rate,1767254400,"{""time"":1767254400,""bpm"":61,""type"":0}",1767258000
            100,200,heart_rate,1767254460,"{""time"":1767254460,""bpm"":0,""type"":0}",1767258000
            100,200,steps,1767254460,"{""time"":1767254460,""steps"":42,""distance"":30,""calories"":1.5}",1767258000
            100,200,steps,1767254460,"{""time"":1767254460,""steps"":88,""distance"":63,""calories"":3}",1767258000
            100,200,spo2,1767254700,"{""time"":1767254700,""spo2"":97}",1767258000
            100,200,stress,1767254700,"{""time"":1767254700,""stress"":28}",1767258000
            100,200,single_heart_rate,1767254800,"{""time"":1767254800,""bpm"":70,""timezone"":4}",1767258000
            100,200,resting_heart_rate,1767225600,"{""date_time"":1767225600,""bpm"":53,""timezone"":4}",1767258000
            100,200,watch_night_sleep,1767221400,"{""bedtime"":1767221400,""wake_up_time"":1767247500,""timezone"":4,""duration"":430,""sleep_deep_duration"":90,""sleep_light_duration"":240,""sleep_rem_duration"":100,""sleep_awake_duration"":5,""avg_hr"":55,""items"":[{""start_time"":1767221400,""end_time"":1767226800,""state"":3},{""start_time"":1767226800,""end_time"":1767232200,""state"":2},{""start_time"":1767232200,""end_time"":1767238200,""state"":4},{""start_time"":1767238200,""end_time"":1767238500,""state"":5},{""start_time"":1767238500,""end_time"":1767247500,""state"":3}]}",1767250000
            100,200,some_future_key,1767254700,"{""x"":1}",1767258000
            100,200,heart_rate,1767254760,not json,1767258000
            100,200,heart_rate,946684800,"{""time"":946684800,""bpm"":61}",1767258000
            """,
        )
        val minutes = records.filterIsInstance<ExportRecord.Minute>()
        assertEquals(listOf(61), minutes.mapNotNull { it.heartRate })
        // Both step rows come through; the store keeps the larger per minute.
        assertEquals(listOf(42, 88), minutes.mapNotNull { it.steps })
        assertEquals(97, minutes.single { it.spo2 != null }.spo2)
        assertEquals(28, minutes.single { it.stress != null }.stress)
        assertEquals(ExportRecord.Manual(1767254800, ManualKind.HEART_RATE, 70), records.filterIsInstance<ExportRecord.Manual>().single())
        assertEquals(53, records.filterIsInstance<ExportRecord.Daily>().single().restingHr)

        val sleep = records.filterIsInstance<ExportRecord.Sleep>().single()
        assertTrue(sleep.zoneKnown)
        assertEquals(3600, sleep.session.zoneOffsetSeconds)
        assertEquals(MiFitnessExport.SLEEP_SOURCE, sleep.session.source)
        assertFalse(sleep.session.nap)
        assertEquals(listOf(SleepStage.LIGHT, SleepStage.DEEP, SleepStage.REM, SleepStage.AWAKE, SleepStage.LIGHT), sleep.session.segments.map { it.stage })
        assertEquals(90, sleep.session.deepMin)

        assertEquals(mapOf("some_future_key" to 1), stats.unknownKeys)
        assertEquals(1, stats.badRows)
        assertEquals(1, stats.dropped, "the year-2000 reading is out of range")
    }

    @Test
    fun `short sleeps under three hours import as naps regardless of hour`() {
        val (records, _) = read(
            MiFitnessExport.Table.FITNESS_DATA,
            """
            Uid,Sid,Key,Time,Value,UpdateTime
            100,200,sleep,1767221400,"{""bedtime"":1767221400,""wake_up_time"":1767228600,""timezone"":4,""sleep_deep_duration"":30,""sleep_light_duration"":90,""sleep_rem_duration"":0,""sleep_awake_duration"":0}",1767250000
            100,200,sleep,1767272400,"{""bedtime"":1767272400,""wake_up_time"":1767283200,""timezone"":4,""sleep_deep_duration"":60,""sleep_light_duration"":90,""sleep_rem_duration"":30,""sleep_awake_duration"":0}",1767290000
            """,
        )
        val sleeps = records.filterIsInstance<ExportRecord.Sleep>().map { it.session }
        assertEquals(2, sleeps.size)
        // 120 min at 23:50 local -> nap.
        assertTrue(sleeps[0].nap)
        // 180 min at 14:00 local -> main sleep (>= 3 hours).
        assertFalse(sleeps[1].nap)
    }

    @Test
    fun `training load, vitality and vo2 max`() {
        val (records, stats) = read(
            MiFitnessExport.Table.FITNESS_DATA,
            """
            Uid,Sid,Key,Time,Value,UpdateTime
            100,200,training_load,1767225600,"{""date_time"":1767225600,""current_day_train_load"":0,""current_train_load_level"":2,""wtl_sum"":310}",1767258000
            100,200,vitality,1767225600,"{""date_time"":1767225600,""latest_accumulated_vitality"":64,""daily_low_intensity_vitality"":2,""daily_medium_intensity_vitality"":5,""daily_high_intensity_vitality"":0,""suggested_activity_type"":1,""suggested_activity_duration"":30}",1767258000
            100,200,vo2_max,1767254400,"{""time"":1767254400,""vo2_max"":44,""vo2_max_level"":3}",1767258000
            """,
        )
        assertTrue(stats.unknownKeys.isEmpty())
        val (load, vitality) = records.filterIsInstance<ExportRecord.Daily>()
        assertEquals(1767225600, load.dayAnchor)
        assertEquals(0, load.loadDay, "a rest day's load is 0, not missing")
        assertEquals(310, load.loadWeek)
        assertEquals(2, load.loadLevel)
        assertEquals(64, vitality.vitalityTotal)
        assertEquals(5, vitality.vitalityMedium)
        assertEquals(0, vitality.vitalityHigh)
        assertEquals(30, vitality.vitalitySuggestedMin)
        assertEquals(ExportRecord.Vo2Max(1767254400, 44, 3), records.filterIsInstance<ExportRecord.Vo2Max>().single())
    }

    private fun single(table: MiFitnessExport.Table, key: String, json: String): List<ExportRecord> =
        read(table, "Tag,Key,Time,Value\ndaily_report,$key,1767221400,\"${json.replace("\"", "\"\"")}\"").first

    private fun sleep(fields: String) = (single(
        MiFitnessExport.Table.FITNESS_DATA,
        "sleep",
        """{"bedtime":1767221400,"wake_up_time":1767247500,$fields}""",
    ).single() as ExportRecord.Sleep).session

    @Test
    fun `sleep uses device HRV and explicit bed times independently of sleep times`() {
        val s = sleep(
            """"avg_hrv":52,"min_hrv":20,"max_hrv":98,"avg_breath":14.5,"breath_quality":83,"bed_timestamp":1767221100,"out_bed_timestamp":1767248100,"sleep_efficiency":93""",
        )
        assertEquals(1767221400L, s.start)
        assertEquals(1767247500L, s.end)
        assertEquals(1767221100L, s.bedTime)
        assertEquals(1767248100L, s.outOfBedTime)
        assertEquals(93, s.efficiencyPct)
        assertEquals(14.5, s.breathingRate)
        assertEquals(83, s.breathingQuality)
        assertEquals(BandHrv(average = 52, min = 20, max = 98), s.bandHrv)
    }

    @Test
    fun `invalid readings do not mask valid aliases or fabricate missing details`() {
        val s = sleep(
            """"avg_hrv":0,"avgHrv":"52","minHrv":5,"maxHrv":300,"avg_breath":255,"avgBreathRate":"15.2","breath_quality":-1,"breathQuality":100""",
        )
        assertEquals(BandHrv(average = 52, min = 5, max = 300), s.bandHrv)
        assertEquals(15.2, s.breathingRate)
        assertEquals(100, s.breathingQuality)
        val bad = sleep(
            """"avg_hrv":4.9,"min_hrv":0,"max_hrv":300.1,"avg_breath_rate":"NaN","respiratory_rate":40.1,"breath_score":255,"bed_timestamp":1767221401,"out_bed_timestamp":1767247499,"sleep_efficiency":101""",
        )
        assertNull(bad.bandHrv)
        assertNull(bad.breathingRate)
        assertNull(bad.breathingQuality)
        assertNull(bad.efficiencyPct)
        assertNull(bad.bedTime)
        assertNull(bad.outOfBedTime)
        assertNull(sleep(""""min_hrv":70,"max_hrv":20""").bandHrv)
        assertNull(sleep(""""bed_timestamp":1767178199""").bedTime)
        assertNull(sleep(""""out_bed_timestamp":1767290701""").outOfBedTime)
    }

    @Test
    fun `daily supplements are per segment even without a score or wake time`() {
        val json = """{"avg_hrv":99,"segment_details":[{"bedtime":1767221400,"wake_up_time":1767247500,"avg_hrv":48,"breath_rate":13,"sleep_breath_quality":90},{"bedtime":1767264600,"avg_respiratory_rate":16,"breathing_score":61},{"bedtime":1767268200,"avg_hrv":0}]}"""
        val daily = single(MiFitnessExport.Table.DAILY, "sleep", json)
        assertEquals(
            listOf(
                ExportRecord.SleepDetails(1767221400, BandHrv(average = 48), breathingRate = 13.0, breathingQuality = 90),
                ExportRecord.SleepDetails(1767264600, breathingRate = 16.0, breathingQuality = 61),
            ),
            daily,
        )
        val wrapped = single(MiFitnessExport.Table.FITNESS_DATA, "watch_night_sleep", json).single() as ExportRecord.Sleep
        assertEquals(48, wrapped.session.bandHrv?.average)
        assertEquals(90, wrapped.session.breathingQuality)
    }

    @Test
    fun `zone seconds keep zeros and missing values distinct in band order`() {
        fun zones(fields: String) = (single(
            MiFitnessExport.Table.WORKOUTS,
            "outdoor_running",
            """{"duration":600,$fields}""",
        ).single() as ExportRecord.Workout).hrZones

        assertEquals(
            listOf(0, 40, 300, 120, 30),
            zones(""""hrm_warm_up_duration":30,"hrm_fat_burning_duration":"120","hrm_aerobic_duration":300,"hrm_anaerobic_duration":40,"hrm_extreme_duration":0"""),
        )
        assertEquals(
            listOf(null, null, 0, null, null),
            zones(""""hrm_extreme_duration":-0.1,"hrm_anaerobic_duration":601,"hrm_aerobic_duration":0,"hrm_warm_up_duration":4294967296"""),
        )
        assertNull(zones(""""hrm_extreme_duration":400,"hrm_aerobic_duration":201"""))
        assertNull(zones(""""hrm_extreme_duration":-1"""))
        assertNull(zones(""""steps":200"""))
    }

    @Test
    fun `daily aggregates`() {
        val (records, _) = read(
            MiFitnessExport.Table.DAILY,
            """
            Uid,Sid,Tag,Key,Time,Value,UpdateTime
            100,200,daily_report,steps,1767222000,"{""steps"":8412,""distance"":6050,""calories"":310}",1767308400
            100,200,daily_report,heart_rate,1767222000,"{""avg_hr"":72,""min_hr"":51,""max_hr"":148,""avg_rhr"":53}",1767308400
            100,200,daily_report,valid_stand,1767222000,"{""count"":9}",1767308400
            100,200,daily_mark,steps,1767222000,"{""steps"":1}",1767308400
            100,200,daily_report,sleep,1767225600,"{""sleep_score"":81,""segment_details"":[{""bedtime"":1767200000,""duration"":40},{""bedtime"":1767221400,""duration"":430}]}",1767308400
            """,
        )
        assertEquals(listOf(ExportRecord.SleepScore(1767221400, 81)), records.filterIsInstance<ExportRecord.SleepScore>())
        val days = records.filterIsInstance<ExportRecord.Daily>()
        assertEquals(3, days.size)
        assertEquals(8412, days[0].steps)
        assertEquals(6050, days[0].distanceM)
        assertEquals(53, days[1].restingHr)
        assertEquals(148, days[1].maxHr)
        assertEquals(9, days[2].standHours)
    }

    @Test
    fun `workouts, with the column order of the sport table`() {
        val (records, _) = read(
            MiFitnessExport.Table.WORKOUTS,
            """
            Uid,Sid,Key,Time,Category,Value,UpdateTime
            100,200,outdoor_running,1767276000,running,"{""time"":1767276000,""timezone"":4,""version"":4,""sport_type"":1,""proto_type"":1,""start_time"":1767276000,""end_time"":1767278100,""duration"":2040,""distance"":5230,""calories"":356,""total_cal"":402,""avg_hrm"":148,""max_hrm"":171,""min_hrm"":98,""max_pace"":330,""min_pace"":450,""steps"":5400,""train_effect"":3.1,""anaerobic_train_effect"":1.2,""train_load"":96,""train_load_level"":3,""recover_time"":28,""vo2_max"":46,""vo2_max_level"":4}",1767278500
            100,200,dumbbell_training,1767283200,dumbbell_training,"{""time"":1767283200,""timezone"":4,""sport_type"":313,""proto_type"":8,""start_time"":1767283200,""end_time"":1767285000,""duration"":1800,""calories"":150,""avg_hrm"":112}",1767285500
            """,
        )
        val (run, dumbbell) = records.filterIsInstance<ExportRecord.Workout>()
        assertEquals(1, run.sport)
        assertEquals(1767278100, run.end)
        assertEquals(3600, run.zoneOffsetSeconds)
        assertEquals(5230, run.distanceM)
        assertEquals(171, run.maxHr)
        assertEquals(1.2, run.anaerobicEffect)
        assertEquals(3, run.loadLevel)
        assertEquals(28, run.recoveryHours)
        assertEquals(46, run.vo2max)
        assertEquals(4, run.vo2maxLevel)
        assertNull(dumbbell.vo2max)
        assertEquals(313, dumbbell.sport)
        assertNull(dumbbell.distanceM)
    }
}
