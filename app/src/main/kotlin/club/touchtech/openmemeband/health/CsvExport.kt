package club.touchtech.openmemeband.health

import android.content.Context
import android.database.Cursor
import club.touchtech.openmemeband.protocol.activity.AlertKind
import club.touchtech.openmemeband.protocol.activity.ManualKind
import club.touchtech.openmemeband.protocol.activity.SleepStage
import java.io.File
import java.io.FileOutputStream
import java.io.Writer
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Everything the app has stored, as one CSV per table in a zip, shared through the share sheet.
 * Each file starts with a local_time column (ISO 8601 with offset) next to the raw Unix seconds.
 */
object CsvExport {
    /**
     * Table, sort order, the column holding the row's time, the column holding its zone offset, and an
     * optional column whose stored number gets a readable name in an extra "<column>_name" column.
     */
    private data class Table(val name: String, val order: String, val time: String, val zone: String?, val named: Pair<String, (Int) -> String>? = null)

    private val ALERT_KIND = "kind" to { k: Int -> AlertKind.of(k)?.name?.lowercase() ?: "" }

    private val TABLES = listOf(
        Table("summaries", "ts", "ts", "tz"),
        Table("minutes", "ts", "ts", "tz"),
        Table("manual", "ts", "ts", null, "kind" to { k: Int -> ManualKind.entries.getOrNull(k)?.name?.lowercase() ?: "" }),
        Table("sleep", "start", "start", "tz"),
        Table("sleep_stages", "session, start", "start", null, "stage" to { k: Int -> SleepStage.entries.getOrNull(k)?.name?.lowercase() ?: "" }),
        Table("workouts", "start", "start", "tz"),
        Table("workout_samples", "workout, ts", "ts", null),
        Table("route", "workout, ts", "ts", null),
        Table("vo2max", "ts", "ts", null),
        Table("hrv", "start", "start", "tz"),
        Table("health_alerts", "start, kind", "start", "tz", ALERT_KIND),
        Table("health_alert_readings", "ts, kind", "ts", null, ALERT_KIND),
    )

    private val iso = DateTimeFormatter.ISO_OFFSET_DATE_TIME

    suspend fun share(context: Context, store: HealthStore) {
        val file = withContext(Dispatchers.IO) {
            val localZone = java.time.ZoneId.systemDefault()
            File(RouteExport.sharedDir(context), "openmemeband-health-csv.zip").also { zip ->
                ZipOutputStream(FileOutputStream(zip)).use { out ->
                    TABLES.forEach { t ->
                        out.putNextEntry(ZipEntry("${t.name}.csv"))
                        val w = out.writer(Charsets.UTF_8)
                        store.dump(
                            t.name,
                            t.order,
                            header = { columns -> w.line(listOf("local_time") + columns.toList() + listOfNotNull(t.named?.let { "${it.first}_name" })) },
                        ) { c ->
                            val ts = c.getLong(c.getColumnIndexOrThrow(t.time))
                            val offset = t.zone?.let { c.getInt(c.getColumnIndexOrThrow(it)) }
                            val at = Instant.ofEpochSecond(ts)
                            val local = if (offset != null) at.atOffset(ZoneOffset.ofTotalSeconds(offset)) else at.atZone(localZone).toOffsetDateTime()
                            val name = t.named?.let { (column, label) -> label(c.getInt(c.getColumnIndexOrThrow(column))) }
                            w.line(listOf(iso.format(local)) + (0 until c.columnCount).map { c.cell(it) } + listOfNotNull(name))
                        }
                        w.flush()
                        out.closeEntry()
                    }
                }
            }
        }
        RouteExport.shareFile(context, file, "application/zip")
    }

    private fun Cursor.cell(i: Int): String = when (getType(i)) {
        Cursor.FIELD_TYPE_NULL -> ""
        Cursor.FIELD_TYPE_INTEGER -> getLong(i).toString()
        Cursor.FIELD_TYPE_FLOAT -> getDouble(i).toString()
        Cursor.FIELD_TYPE_BLOB -> ""
        else -> getString(i)
    }

    private fun Writer.line(cells: List<String>) {
        write(cells.joinToString(",") { if (it.any { ch -> ch == ',' || ch == '"' || ch == '\n' }) "\"" + it.replace("\"", "\"\"") + "\"" else it })
        write("\r\n")
    }
}
