package club.touchtech.openmemeband.health

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.lastSeen
import club.touchtech.openmemeband.protocol.devices.DeviceRegistry
import club.touchtech.openmemeband.protocol.fit.FitActivity
import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** GPX, TCX and FIT files for one workout, shared through the share sheet. */
object RouteExport {
    enum class Format(val extension: String, val mime: String) {
        GPX("gpx", "application/gpx+xml"),
        TCX("tcx", "application/vnd.garmin.tcx+xml"),
        FIT("fit", "application/vnd.ant.fit"),
    }

    suspend fun share(context: Context, store: HealthStore, workoutStart: Long, format: Format) {
        val bandName = context.bandManager.settings.settings.first().band?.name
        val file = withContext(Dispatchers.IO) {
            val w = store.workout(workoutStart) ?: return@withContext null
            // Indoor and strength workouts never carry a route, even if points were recorded.
            val route = if (Sports.hasRoute(w)) store.route(w.start) else emptyList()
            val samples = store.samples(w.start)
            val bytes = when (format) {
                Format.GPX -> gpx(w, route, samples).toByteArray()
                Format.TCX -> tcx(w, route, samples, deviceName(context.lastSeen.value.value.model, bandName)).toByteArray()
                Format.FIT -> fit(w, route, samples)
            }
            File(sharedDir(context), "workout-${stamp(w)}.${format.extension}").apply { writeBytes(bytes) }
        } ?: return
        shareFile(context, file, format.mime)
    }

    /** All raw activity files as one zip, for debugging parsers. Health data, so only on the user's request. */
    suspend fun shareRawFiles(context: Context, store: HealthStore) {
        val file = withContext(Dispatchers.IO) {
            File(sharedDir(context), "openmemeband-activity-files.zip").also { zip ->
                ZipOutputStream(FileOutputStream(zip)).use { out ->
                    store.rawFiles().forEach { f ->
                        out.putNextEntry(ZipEntry("${f.id.timestamp}-${f.id.kind.name.lowercase()}-v${f.id.version}-${f.id.key()}.bin"))
                        out.write(f.raw)
                        out.closeEntry()
                    }
                }
            }
        }
        shareFile(context, file, "application/zip")
    }

    private fun stamp(w: HealthStore.Workout) =
        DateTimeFormatter.ofPattern("yyyyMMdd-HHmm", Locale.ROOT).format(Instant.ofEpochSecond(w.start).atOffset(ZoneOffset.ofTotalSeconds(w.tz)))

    internal fun sharedDir(context: Context) = File(context.cacheDir, "shared").apply { mkdirs(); listFiles()?.forEach { it.delete() } }

    internal fun shareFile(context: Context, file: File, mime: String) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND)
            .setType(mime)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, file.name)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun time(seconds: Long) = DateTimeFormatter.ISO_INSTANT.format(Instant.ofEpochSecond(seconds))

    private fun f(value: Double, digits: Int) = String.format(Locale.ROOT, "%.${digits}f", value)

    /** Heart rate for one export, read forward once: [samples] and the times asked for must both be oldest first. */
    private class HrCursor(private val samples: List<HealthStore.Sample>) {
        private var next = 0
        private var latest: HealthStore.Sample? = null

        /** The heart rate at or just before [t], if a sample is within a minute. */
        fun at(t: Long): Int? {
            while (next < samples.size && samples[next].time <= t) {
                val s = samples[next++]
                if (s.hr != null) latest = s
            }
            return latest?.takeIf { t - it.time <= 60 }?.hr
        }
    }

    internal fun gpx(w: HealthStore.Workout, route: List<HealthStore.Point>, samples: List<HealthStore.Sample>): String = buildString {
        val sport = Sports.of(w)
        val hr = HrCursor(samples)
        appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        appendLine(
            """<gpx version="1.1" creator="OpenMemeBand" xmlns="http://www.topografix.com/GPX/1/1" """ +
                """xmlns:gpxtpx="http://www.garmin.com/xmlschemas/TrackPointExtension/v1">""",
        )
        appendLine("  <metadata><time>${time(w.start)}</time></metadata>")
        appendLine("  <trk>")
        appendLine("    <name>${sport.name}</name>")
        appendLine("    <type>${sport.gpxType}</type>")
        appendLine("    <trkseg>")
        route.forEach { p ->
            append("""      <trkpt lat="${f(p.lat, 7)}" lon="${f(p.lon, 7)}">""")
            p.alt?.let { append("<ele>${f(it, 1)}</ele>") }
            append("<time>${time(p.time)}</time>")
            hr.at(p.time)?.let { append("<extensions><gpxtpx:TrackPointExtension><gpxtpx:hr>$it</gpxtpx:hr></gpxtpx:TrackPointExtension></extensions>") }
            appendLine("</trkpt>")
        }
        appendLine("    </trkseg>")
        appendLine("  </trk>")
        appendLine("</gpx>")
    }

    /**
     * The band's retail name ("Xiaomi Smart Band 10"), by the model code it last reported or else its
     * Bluetooth [name]; else the raw code.
     */
    internal fun deviceName(modelCode: String?, name: String?): String =
        DeviceRegistry.known(modelCode, name)?.retailName ?: modelCode?.trim()?.ifEmpty { null } ?: DeviceRegistry.UNRECOGNISED.retailName

    /** [s] safe inside an XML element: a model code comes from the band. */
    private fun xml(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    internal fun tcx(
        w: HealthStore.Workout,
        route: List<HealthStore.Point>,
        samples: List<HealthStore.Sample>,
        deviceName: String,
    ): String = buildString {
        val sport = Sports.of(w)
        val seconds = w.durationS ?: (w.end - w.start).toInt()
        appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        appendLine("""<TrainingCenterDatabase xmlns="http://www.garmin.com/xmlschemas/TrainingCenterDatabase/v2">""")
        appendLine("  <Activities>")
        appendLine("""    <Activity Sport="${sport.tcxSport}">""")
        appendLine("      <Id>${time(w.start)}</Id>")
        appendLine("""      <Lap StartTime="${time(w.start)}">""")
        appendLine("        <TotalTimeSeconds>$seconds</TotalTimeSeconds>")
        appendLine("        <DistanceMeters>${w.distanceM ?: 0}</DistanceMeters>")
        appendLine("        <Calories>${w.kcal ?: 0}</Calories>")
        w.avgHr?.let { appendLine("        <AverageHeartRateBpm><Value>$it</Value></AverageHeartRateBpm>") }
        w.maxHr?.let { appendLine("        <MaximumHeartRateBpm><Value>$it</Value></MaximumHeartRateBpm>") }
        appendLine("        <Intensity>Active</Intensity>")
        appendLine("        <TriggerMethod>Manual</TriggerMethod>")
        appendLine("        <Track>")
        // Points from the route, with heart rate filled in; with no route, heart rate alone.
        val times = (route.map { it.time } + samples.filter { it.hr != null }.map { it.time }).distinct().sorted()
        val byTime = route.associateBy { it.time }
        val hr = HrCursor(samples)
        var distance = 0.0
        var previous: HealthStore.Point? = null
        times.forEach { t ->
            val p = byTime[t]
            append("          <Trackpoint><Time>${time(t)}</Time>")
            if (p != null) {
                previous?.let { distance += metres(it, p) }
                previous = p
                append("<Position><LatitudeDegrees>${f(p.lat, 7)}</LatitudeDegrees><LongitudeDegrees>${f(p.lon, 7)}</LongitudeDegrees></Position>")
                p.alt?.let { append("<AltitudeMeters>${f(it, 1)}</AltitudeMeters>") }
                append("<DistanceMeters>${f(distance, 1)}</DistanceMeters>")
            }
            hr.at(t)?.let { append("<HeartRateBpm><Value>$it</Value></HeartRateBpm>") }
            appendLine("</Trackpoint>")
        }
        appendLine("        </Track>")
        appendLine("      </Lap>")
        appendLine("      <Creator xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\" xsi:type=\"Device_t\"><Name>${xml(deviceName)}</Name>" +
            "<UnitId>0</UnitId><ProductID>0</ProductID><Version><VersionMajor>0</VersionMajor><VersionMinor>0</VersionMinor></Version></Creator>")
        appendLine("    </Activity>")
        appendLine("  </Activities>")
        appendLine("</TrainingCenterDatabase>")
    }

    /** FIT sport for a workout, from its GPX type. */
    private fun fitSport(sport: Sports.Sport) = when (sport.gpxType) {
        "running" -> 1
        "cycling" -> 2
        "swimming" -> 5
        "walking" -> 11
        "hiking" -> 17
        else -> 0
    }

    /** A FIT activity: route points and heart-rate samples merged by time, distance accumulated along the route. */
    internal fun fit(w: HealthStore.Workout, route: List<HealthStore.Point>, samples: List<HealthStore.Sample>): ByteArray {
        val byTime = route.associateBy { it.time }
        val sampleAt = samples.associateBy { it.time }
        val times = (route.map { it.time } + samples.map { it.time }).distinct().sorted()
        val hr = HrCursor(samples)
        var distance = 0.0
        var previous: HealthStore.Point? = null
        val points = times.map { t ->
            val p = byTime[t]
            if (p != null) {
                previous?.let { distance += metres(it, p) }
                previous = p
            }
            val s = sampleAt[t]
            FitActivity.Point(
                time = t,
                lat = p?.lat,
                lon = p?.lon,
                altitudeM = p?.alt,
                heartRate = s?.hr ?: hr.at(t),
                distanceM = if (route.isNotEmpty()) distance else null,
                speedMs = s?.speed,
                cadence = s?.cadence,
            )
        }
        val summary = FitActivity.Summary(
            start = w.start,
            end = w.end,
            zoneOffsetSeconds = w.tz,
            sport = fitSport(Sports.of(w)),
            timerSeconds = w.durationS,
            distanceM = w.distanceM?.toDouble() ?: distance.takeIf { it > 0 },
            kcal = w.kcal,
            avgHr = w.avgHr,
            maxHr = w.maxHr,
            ascentM = w.ascentM,
            descentM = w.descentM,
        )
        return FitActivity.encode(summary, points)
    }

    /** Great-circle distance in metres. */
    fun metres(a: HealthStore.Point, b: HealthStore.Point): Double {
        val r = 6_371_000.0
        val dLat = Math.toRadians(b.lat - a.lat)
        val dLon = Math.toRadians(b.lon - a.lon)
        val h = Math.sin(dLat / 2).let { it * it } +
            Math.cos(Math.toRadians(a.lat)) * Math.cos(Math.toRadians(b.lat)) * Math.sin(dLon / 2).let { it * it }
        return 2 * r * Math.asin(Math.sqrt(h.coerceIn(0.0, 1.0)))
    }
}
