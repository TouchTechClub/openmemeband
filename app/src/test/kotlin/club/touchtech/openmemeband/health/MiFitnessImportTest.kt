package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.health.SleepIngest.toStore
import club.touchtech.openmemeband.protocol.mifitness.ExportRecord
import club.touchtech.openmemeband.protocol.mifitness.MiFitnessExport
import club.touchtech.openmemeband.ui.workouts.HeartZoneMath
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import net.lingala.zip4j.io.outputstream.ZipOutputStream
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.EncryptionMethod

class MiFitnessImportTest {
    @Test
    fun `encrypted zip can put daily supplements before the sleep CSV`() {
        val bytes = ByteArrayOutputStream()
        val password = "test".toCharArray()
        ZipOutputStream(bytes, password).use { zip ->
            fun csv(name: String, contents: String) {
                zip.putNextEntry(
                    ZipParameters().apply {
                        fileNameInZip = "example_$name.csv"
                        isEncryptFiles = true
                        encryptionMethod = EncryptionMethod.ZIP_STANDARD
                    },
                )
                zip.write(contents.trimIndent().toByteArray())
                zip.closeEntry()
            }
            csv(
                "hlth_center_aggregated_fitness_data",
                """
                Tag,Key,Time,Value
                daily_report,sleep,1767225600,"{""sleep_score"":85,""segment_details"":[{""bedtime"":1767221400,""duration"":430,""breath_quality"":88}]}"
                """,
            )
            csv("user_member_profile", "ignored")
            csv(
                "hlth_center_fitness_data",
                """
                Key,Time,Value
                sleep,1767221400,"{""bedtime"":1767221400,""wake_up_time"":1767247500,""avg_hrv"":48,""avg_breath_rate"":14.5,""sleep_efficiency"":92}"
                """,
            )
        }
        val rows = mutableListOf<ExportRecord>()
        MiFitnessImport.readZip(bytes.toByteArray().inputStream(), password) { table, input ->
            MiFitnessExport.read(table, input, 1_767_400_000L, MiFitnessExport.Stats()) { rows += it }
        }
        assertEquals(3, rows.size)
        assertEquals(88, (rows[0] as ExportRecord.SleepDetails).breathingQuality)
        assertEquals(ExportRecord.SleepScore(1767221400, 85), rows[1])
        val sleep = (rows[2] as ExportRecord.Sleep).session.toStore()
        assertEquals(48, sleep.bandHrvAvg)
        assertEquals(14.5, sleep.breathingRate)
        assertEquals(92, sleep.efficiencyPct)
        assertNull(sleep.bandHrvMedian)
    }

    @Test
    fun `zone backfill preserves zero and the detail view reverses the order once`() {
        val old = HealthStore.Workout(
            start = 1000, end = 1600, tz = 0, sport = 1, fileSubtype = 1, durationS = 600, distanceM = null, kcal = null,
            avgHr = null, maxHr = null, minHr = null, steps = null, avgPaceS = null, avgCadence = null, ascentM = null, descentM = null,
            load = null, effect = null, hrZones = listOf(0, 20, null, null, null),
        )
        val fresh = listOf(30, 50, 200, 100, 45)
        val merged = old.fillZones(fresh)
        assertEquals(merged, merged.fillZones(fresh))
        assertEquals(old, old.fillZones(listOf(null, null, 600, null, null)))
        fun shown(seconds: List<Int?>?) = HeartZoneMath.build(seconds, null, null, emptyList(), null)?.zones?.map { it.seconds }
        assertNull(shown(old.hrZones))
        assertEquals(listOf(45, 100, 200, 20, 0), shown(merged.hrZones))
        assertEquals(List(5) { 0 }, shown(List(5) { 0 }))
    }
}
