package club.touchtech.openmemeband.health

import android.content.Context
import android.os.Build
import androidx.annotation.StringRes
import androidx.core.content.edit
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.CyclingPedalingCadenceRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ElevationGainedRecord
import androidx.health.connect.client.records.ExerciseRoute
import androidx.health.connect.client.records.ExerciseRouteResult
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.SpeedRecord
import androidx.health.connect.client.records.StepsCadenceRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.Vo2MaxRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Length
import androidx.health.connect.client.units.Percentage
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.lastSeen
import club.touchtech.openmemeband.protocol.activity.ManualKind
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.devices.DeviceKind
import club.touchtech.openmemeband.protocol.devices.DeviceRegistry
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first

/**
 * Writes synced band data to Health Connect (write-only; we never read other apps' data). Every
 * record has a stable client ID, so exporting the same period again replaces rather than duplicates.
 * Steps, distance and active calories go in as 15-minute buckets from the per-minute data only, so
 * Health Connect never counts a day twice. A workout's own heart rate, speed, cadence and climb go
 * in next to its session (see [WorkoutRecords]); its steps, distance and calories are in the buckets.
 */
class HealthConnectExport(private val context: Context, private val store: HealthStore) {
    enum class Availability { AVAILABLE, NEEDS_UPDATE, UNAVAILABLE }

    data class Status(
        val lastExportMillis: Long? = null,
        val lastResult: Result? = null,
        val running: Boolean = false,
        val lastFailed: Boolean = false,
    )

    /**
     * What an export sent, and the [error] that ended it, if one did. Kept as numbers rather than
     * text, so it reads in whatever language the app is in by then.
     */
    data class Result(val counts: Map<RecordKind, Int>, val error: String? = null) {
        fun text(context: Context): String {
            val sent = counts.entries.joinToString { context.getString(it.key.labelRes, it.value) }
            return when {
                error != null && counts.isEmpty() -> context.getString(R.string.hc_result_failed, error)
                error != null -> context.getString(R.string.hc_result_failed_after, sent, error)
                counts.isEmpty() -> context.getString(R.string.hc_result_nothing)
                else -> context.getString(R.string.hc_result_exported, sent)
            }
        }

        /** The same for the log and reports, always in English. */
        override fun toString(): String {
            val sent = counts.entries.joinToString { "${it.value} ${it.key.name.lowercase()}" }.ifEmpty { "nothing" }
            return if (error == null) "exported $sent" else "failed ($error) after $sent"
        }
    }

    enum class RecordKind(@StringRes val labelRes: Int) {
        STEPS(R.string.hc_kind_steps),
        DISTANCE(R.string.hc_kind_distance),
        ACTIVE_KCAL(R.string.hc_kind_active_kcal),
        HEART_RATE(R.string.hc_kind_heart_rate),
        SPO2(R.string.hc_kind_spo2),
        RESTING_HR(R.string.hc_kind_resting_hr),
        SLEEP(R.string.hc_kind_sleep),
        WORKOUT(R.string.hc_kind_workout),
        WORKOUT_HEART_RATE(R.string.hc_kind_workout_heart_rate),
        WORKOUT_SPEED(R.string.hc_kind_workout_speed),
        WORKOUT_CADENCE(R.string.hc_kind_workout_cadence),
        WORKOUT_ELEVATION(R.string.hc_kind_workout_elevation),
        VO2MAX(R.string.hc_kind_vo2max),
        HRV(R.string.hc_kind_hrv),
    }

    private val prefs = context.getSharedPreferences("health_connect", Context.MODE_PRIVATE)
    private val _status = MutableStateFlow(
        Status(
            lastExportMillis = prefs.getLong("last", 0L).takeIf { it > 0 },
            lastResult = savedResult(),
            // Versions before the counts were kept saved only an English line.
            lastFailed = savedResult()?.let { it.error != null } ?: (prefs.getString("result", null)?.startsWith("Failed") == true),
        ),
    )
    val status: StateFlow<Status> = _status.asStateFlow()

    private fun savedResult(): Result? {
        val counts = prefs.getString("counts", null) ?: return null
        val kinds = counts.split(',').mapNotNull { entry ->
            val (name, n) = entry.split('=').takeIf { it.size == 2 } ?: return@mapNotNull null
            val kind = RecordKind.entries.firstOrNull { it.name == name } ?: return@mapNotNull null
            n.toIntOrNull()?.let { kind to it }
        }
        return Result(kinds.toMap(), prefs.getString("error", null))
    }

    /** Saves and shows the end of an export, and returns its line for the toast. */
    private fun finished(result: Result, what: String): String {
        val stamp = System.currentTimeMillis()
        prefs.edit {
            putLong("last", stamp)
            putString("counts", result.counts.entries.joinToString(",") { "${it.key.name}=${it.value}" })
            putString("error", result.error)
            remove("result")
        }
        _status.value = Status(stamp, result, running = false, lastFailed = result.error != null)
        LogBook.i("$what: $result")
        return result.text(context)
    }

    var enabled: Boolean
        get() = prefs.getBoolean("enabled", false)
        set(value) = prefs.edit().putBoolean("enabled", value).apply()

    fun availability(): Availability = when (HealthConnectClient.getSdkStatus(context)) {
        HealthConnectClient.SDK_AVAILABLE -> Availability.AVAILABLE
        HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> Availability.NEEDS_UPDATE
        else -> Availability.UNAVAILABLE
    }

    private fun client() = HealthConnectClient.getOrCreate(context)

    suspend fun granted(): Set<String> = if (availability() == Availability.AVAILABLE) {
        runCatching { client().permissionController.getGrantedPermissions() }.getOrDefault(emptySet())
    } else {
        emptySet()
    }

    /** Exports everything since the last export (with a day of overlap), or the last 30 days the first time. */
    suspend fun export(full: Boolean = false): String {
        if (availability() != Availability.AVAILABLE) return context.getString(R.string.hc_result_unavailable)
        val granted = granted()
        if (granted.isEmpty()) return context.getString(R.string.hc_result_no_permissions)
        _status.value = _status.value.copy(running = true)
        val now = System.currentTimeMillis() / 1000
        val last = sentUntil(prefs.getLong("sent", -1L).takeIf { it >= 0 }, prefs.getLong("last", 0L), _status.value.lastFailed) / 1000
        val from = if (full || last == 0L) now - FIRST_EXPORT_DAYS * 86_400 else last - 86_400
        val result = runCatching { Result(write(granted, from, now + 3600)) }.getOrElse {
            LogBook.w("Health Connect export failed", it)
            Result(emptyMap(), it.javaClass.simpleName)
        }
        return finished(result, "Health Connect")
    }

    /**
     * Sends everything the app holds, oldest first, two weeks at a time: for history imported from
     * Mi Fitness, which the normal export (last export onwards) never reaches. Records carry stable ids,
     * so anything already in Health Connect is updated, not doubled.
     */
    suspend fun exportAll(): String {
        if (availability() != Availability.AVAILABLE) return context.getString(R.string.hc_result_unavailable)
        val granted = granted()
        if (granted.isEmpty()) return context.getString(R.string.hc_result_no_permissions)
        _status.value = _status.value.copy(running = true)
        val now = System.currentTimeMillis() / 1000
        val total = linkedMapOf<RecordKind, Int>()
        val error = runCatching {
            var from = store.earliest() ?: now
            while (from < now + 3600) {
                val to = from + WINDOW
                write(granted, from, to).forEach { (k, v) -> total[k] = (total[k] ?: 0) + v }
                from = to
            }
        }.exceptionOrNull()?.let {
            LogBook.w("Health Connect full export failed", it)
            it.javaClass.simpleName
        }
        return finished(Result(total, error), "Health Connect (all history)")
    }

    private suspend fun write(granted: Set<String>, from: Long, to: Long): Map<RecordKind, Int> {
        val version = System.currentTimeMillis()
        val device = device(context.lastSeen.value.value.model, context.bandManager.settings.settings.first().band?.name)
        fun meta(id: String) = Metadata.autoRecorded(device, "omb-$id", version)
        fun can(kind: kotlin.reflect.KClass<out Record>) = HealthPermission.getWritePermission(kind) in granted
        val records = ArrayList<Record>()
        val counts = linkedMapOf<RecordKind, Int>()
        fun add(kind: RecordKind, r: Record) {
            records += r
            counts[kind] = (counts[kind] ?: 0) + 1
        }

        val minutes = store.minutes(from, to)
        // 15-minute buckets for the additive types.
        minutes.groupBy { it.time / BUCKET * BUCKET }.forEach { (start, mins) ->
            val zone = offset(mins.first().tz)
            val s = Instant.ofEpochSecond(start)
            val e = Instant.ofEpochSecond(start + BUCKET)
            val steps = mins.sumOf { it.steps ?: 0 }
            val dist = mins.sumOf { it.distance ?: 0 }
            val kcal = mins.sumOf { it.activeKcal ?: 0 }
            if (steps > 0 && can(StepsRecord::class)) add(RecordKind.STEPS, StepsRecord(s, zone, e, zone, steps.toLong(), meta("steps-$start")))
            if (dist > 0 && can(DistanceRecord::class)) add(RecordKind.DISTANCE, DistanceRecord(s, zone, e, zone, Length.meters(dist.toDouble()), meta("dist-$start")))
            if (kcal > 0 && can(ActiveCaloriesBurnedRecord::class)) {
                add(RecordKind.ACTIVE_KCAL, ActiveCaloriesBurnedRecord(s, zone, e, zone, Energy.kilocalories(kcal.toDouble()), meta("kcal-$start")))
            }
        }
        if (can(HeartRateRecord::class)) {
            minutes.filter { it.hr != null }.groupBy { it.time / 3600 * 3600 }.forEach { (hour, mins) ->
                val zone = offset(mins.first().tz)
                val samples = mins.map { HeartRateRecord.Sample(Instant.ofEpochSecond(it.time), it.hr!!.toLong()) }
                add(RecordKind.HEART_RATE, HeartRateRecord(Instant.ofEpochSecond(hour), zone, Instant.ofEpochSecond(mins.last().time + 1), zone, samples, meta("hr-$hour")))
            }
        }
        if (can(OxygenSaturationRecord::class)) {
            minutes.filter { it.spo2 != null }.forEach {
                add(RecordKind.SPO2, OxygenSaturationRecord(Instant.ofEpochSecond(it.time), offset(it.tz), Percentage(it.spo2!!.toDouble()), meta("spo2-${it.time}")))
            }
        }
        val manualZone = minutes.lastOrNull()?.tz
        store.manual(from, to).forEach { m ->
            val at = Instant.ofEpochSecond(m.time)
            val zone = offset(manualZone ?: currentOffset())
            when (m.kind) {
                ManualKind.HEART_RATE -> if (can(HeartRateRecord::class)) {
                    add(RecordKind.HEART_RATE, HeartRateRecord(at, zone, at.plusSeconds(1), zone, listOf(HeartRateRecord.Sample(at, m.value.toLong())), meta("hrm-${m.time}")))
                }
                ManualKind.SPO2 -> if (can(OxygenSaturationRecord::class)) {
                    add(RecordKind.SPO2, OxygenSaturationRecord(at, zone, Percentage(m.value.toDouble()), meta("spo2m-${m.time}")))
                }
                else -> Unit
            }
        }
        if (can(RestingHeartRateRecord::class)) {
            var day = from / 86_400 * 86_400 - 86_400
            while (day < to) {
                store.summary(day, day + 86_400)?.let { s ->
                    s.restingHr?.let { add(RecordKind.RESTING_HR, RestingHeartRateRecord(Instant.ofEpochSecond(s.time), offset(s.tz), it.toLong(), meta("rhr-${s.time}"))) }
                }
                day += 86_400
            }
        }
        if (can(SleepSessionRecord::class)) {
            // A sleep without length (stored by an earlier build) isn't a sleep Health Connect accepts.
            store.sleeps(from, to).filter { it.end > it.start }.forEach { sl ->
                val zone = offset(sl.tz)
                val stages = store.stages(sl.start).map {
                    SleepSessionRecord.Stage(Instant.ofEpochSecond(it.start), Instant.ofEpochSecond(it.end), it.stage.hc())
                }
                add(
                    RecordKind.SLEEP,
                    SleepSessionRecord(
                        Instant.ofEpochSecond(sl.start), zone, Instant.ofEpochSecond(sl.end), zone,
                        meta("sleep-${sl.start}"), if (SleepScores.isNap(sl)) "Nap" else null, null, stages,
                    ),
                )
            }
        }
        val workouts = store.workoutsBetween(from, to)
        if (can(ExerciseSessionRecord::class)) {
            val routeOk = HealthPermission.PERMISSION_WRITE_EXERCISE_ROUTE in granted
            workouts.forEach { w ->
                val zone = offset(w.tz)
                val end = w.end.coerceAtLeast(w.start + 1)
                // Health Connect refuses a route with a point before the start or at/after the end.
                val points = if (routeOk && Sports.hasRoute(w)) store.route(w.start).filter { it.time >= w.start && it.time < end } else emptyList()
                val samples = store.samples(w.start)
                // A track without heights takes them from the band's altimeter, when it has one.
                val heights = if (points.any { it.alt == null }) samples.associate { it.time to it.alt } else emptyMap()
                val route = points.takeIf { it.size >= 2 }?.let { pts ->
                    ExerciseRoute(
                        pts.map {
                            ExerciseRoute.Location(
                                Instant.ofEpochSecond(it.time), it.lat, it.lon,
                                it.accuracy?.let(Length::meters), null, (it.alt ?: heights[it.time])?.let(Length::meters),
                            )
                        },
                    )
                }
                val sport = Sports.of(w)
                val extra = WorkoutRecords(w, end, samples, store.segments(w.start), ::meta)
                // One bad record must not sink the whole export.
                runCatching {
                    ExerciseSessionRecord(
                        Instant.ofEpochSecond(w.start), zone, Instant.ofEpochSecond(end), zone,
                        meta("workout-${w.start}"), sport.healthConnect, sport.name, null, extra.pauses(), extra.laps(), route,
                    )
                }.onSuccess { add(RecordKind.WORKOUT, it) }.onFailure { LogBook.w("Health Connect: skipped a workout", it) }
                fun addAll(kind: RecordKind, build: () -> List<Record>) = runCatching(build)
                    .onSuccess { list -> list.forEach { add(kind, it) } }
                    .onFailure { LogBook.w("Health Connect: skipped a workout's records (${kind.name.lowercase()})", it) }
                if (can(HeartRateRecord::class)) addAll(RecordKind.WORKOUT_HEART_RATE, extra::heartRate)
                if (can(SpeedRecord::class)) addAll(RecordKind.WORKOUT_SPEED, extra::speed)
                if (can(StepsCadenceRecord::class)) addAll(RecordKind.WORKOUT_CADENCE, extra::stepsCadence)
                if (can(CyclingPedalingCadenceRecord::class)) addAll(RecordKind.WORKOUT_CADENCE, extra::pedallingCadence)
                if (can(ElevationGainedRecord::class)) addAll(RecordKind.WORKOUT_ELEVATION) { listOfNotNull(extra.elevationGained()) }
            }
        }
        if (can(Vo2MaxRecord::class)) {
            workouts.forEach { w ->
                val vo2 = w.vo2max ?: return@forEach
                add(
                    RecordKind.VO2MAX,
                    Vo2MaxRecord(Instant.ofEpochSecond(w.end), offset(w.tz), meta("vo2-${w.start}"), vo2.toDouble(), Vo2MaxRecord.MEASUREMENT_METHOD_OTHER),
                )
            }
        }
        if (can(HeartRateVariabilityRmssdRecord::class)) {
            // One RMSSD per night, timed at the end of the sleep. Health Connect takes 1–200 ms.
            store.hrv(from, to).forEach { h ->
                if (h.rmssd !in 1.0..200.0) return@forEach
                add(RecordKind.HRV, HeartRateVariabilityRmssdRecord(Instant.ofEpochSecond(h.end), offset(h.tz), h.rmssd, meta("hrv-${h.start}")))
            }
        }
        val client = client()
        batches(records, CHUNK, SAMPLES_PER_BATCH, ::samplesIn).forEach { client.insertRecords(it) }
        // All sent, up to now: the next export starts here. A failed one never gets this far.
        if (to * 1000 > version) prefs.edit().putLong("sent", version).apply()
        return counts
    }

    private fun samplesIn(r: Record): Int = when (r) {
        is HeartRateRecord -> r.samples.size
        is SpeedRecord -> r.samples.size
        is StepsCadenceRecord -> r.samples.size
        is CyclingPedalingCadenceRecord -> r.samples.size
        is ExerciseSessionRecord -> (r.exerciseRouteResult as? ExerciseRouteResult.Data)?.exerciseRoute?.route?.size ?: 1
        else -> 1
    }

    private fun SleepStage.hc() = when (this) {
        SleepStage.AWAKE -> SleepSessionRecord.STAGE_TYPE_AWAKE
        SleepStage.LIGHT -> SleepSessionRecord.STAGE_TYPE_LIGHT
        SleepStage.DEEP -> SleepSessionRecord.STAGE_TYPE_DEEP
        SleepStage.REM -> SleepSessionRecord.STAGE_TYPE_REM
        SleepStage.SLEEPING -> SleepSessionRecord.STAGE_TYPE_SLEEPING
        SleepStage.OUT_OF_BED -> SleepSessionRecord.STAGE_TYPE_OUT_OF_BED
    }

    private fun offset(seconds: Int) = ZoneOffset.ofTotalSeconds(seconds.coerceIn(-18 * 3600, 18 * 3600))

    private fun currentOffset() = java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 1000

    companion object {
        private const val BUCKET = 900L
        private const val CHUNK = 1000

        /** Health Connect also limits how much data one insert may hold, and workout records are big. */
        private const val SAMPLES_PER_BATCH = 20_000
        private const val FIRST_EXPORT_DAYS = 30L
        private const val WINDOW = 14 * 86_400L

        /**
         * The band the data came from, identified like everywhere else in the app: by the model code
         * it last reported, else by its Bluetooth [name]. "Xiaomi" and "Smart Band 10" for a Band 10.
         * An unknown model goes in as its raw code, and a watch as a watch.
         */
        internal fun device(modelCode: String?, name: String?): Device {
            val profile = DeviceRegistry.known(modelCode, name)
            val type = if (profile?.kind == DeviceKind.WATCH) Device.TYPE_WATCH else Device.TYPE_FITNESS_BAND
            val model = profile?.retailName?.removePrefix("Xiaomi ") ?: modelCode?.trim()?.ifEmpty { null }
            return Device(type, "Xiaomi", model)
        }

        /** Splits [items], in order, into lists of at most [maxItems] whose [weight]s add up to at most [maxWeight]; a heavier item goes alone. */
        internal fun <T> batches(items: List<T>, maxItems: Int, maxWeight: Int, weight: (T) -> Int): List<List<T>> {
            val out = ArrayList<List<T>>()
            var batch = ArrayList<T>()
            var total = 0
            items.forEach { item ->
                val w = weight(item)
                if (batch.isNotEmpty() && (batch.size >= maxItems || total + w > maxWeight)) {
                    out += batch
                    batch = ArrayList()
                    total = 0
                }
                batch += item
                total += w
            }
            if (batch.isNotEmpty()) out += batch
            return out
        }

        /** Step cadence is covered by the steps permission, and cycling cadence by the exercise one. */
        val PERMISSIONS: Set<String> = setOf(
            HealthPermission.getWritePermission(StepsRecord::class),
            HealthPermission.getWritePermission(DistanceRecord::class),
            HealthPermission.getWritePermission(ActiveCaloriesBurnedRecord::class),
            HealthPermission.getWritePermission(HeartRateRecord::class),
            HealthPermission.getWritePermission(RestingHeartRateRecord::class),
            HealthPermission.getWritePermission(OxygenSaturationRecord::class),
            HealthPermission.getWritePermission(SleepSessionRecord::class),
            HealthPermission.getWritePermission(ExerciseSessionRecord::class),
            HealthPermission.PERMISSION_WRITE_EXERCISE_ROUTE,
            HealthPermission.getWritePermission(SpeedRecord::class),
            HealthPermission.getWritePermission(ElevationGainedRecord::class),
            HealthPermission.getWritePermission(Vo2MaxRecord::class),
            HealthPermission.getWritePermission(HeartRateVariabilityRmssdRecord::class),
        )

        fun permissionContract() = PermissionController.createRequestPermissionResultContract()

        /** Health Connect is built into Android 14+; older phones need the app from the Play Store. */
        val builtIn: Boolean get() = Build.VERSION.SDK_INT >= 34
    }
}

/**
 * Up to when everything is in Health Connect (ms), 0 for never: [sent] when it's stored. An install without
 * it has only the time of the [lastTry], which counts unless that one failed ([lastFailed]).
 */
internal fun sentUntil(sent: Long?, lastTry: Long, lastFailed: Boolean): Long =
    sent ?: if (lastFailed) 0L else lastTry
