package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.activity.ActivityKind
import club.touchtech.openmemeband.protocol.activity.NightlyHrv
import club.touchtech.openmemeband.protocol.activity.Parsed
import club.touchtech.openmemeband.protocol.activity.SleepParsers
import club.touchtech.openmemeband.protocol.activity.SleepSession
import club.touchtech.openmemeband.protocol.activity.WorkoutParsers
import club.touchtech.openmemeband.protocol.activity.WorkoutSummary

internal object SleepIngest {
    fun SleepSession.toStore() = HealthStore.Sleep(
        start = start,
        end = end,
        tz = zoneOffsetSeconds,
        deepMin = deepMin,
        lightMin = lightMin,
        remMin = remMin,
        awakeMin = awakeMin,
        score = score,
        avgHr = avgHr,
        avgSpo2 = avgSpo2,
        nap = nap,
        source = source,
        efficiencyPct = efficiencyPct,
        fallAsleepSec = fallAsleepSec,
        inBedSec = inBedSec,
        bedTime = bedTime,
        outOfBedTime = outOfBedTime,
        bandHrvAvg = bandHrv?.average,
        bandHrvMedian = bandHrv?.median,
        bandHrvMin = bandHrv?.min,
        bandHrvMax = bandHrv?.max,
        bandHrvBaselineMin = bandHrv?.baselineMin,
        bandHrvBaselineMax = bandHrv?.baselineMax,
        breathingRate = breathingRate,
        breathingQuality = breathingQuality,
    )

    fun ingest(store: HealthStore, file: ActivityFile): Parsed<*>? {
        val parsed = SleepParsers.parse(file) ?: return null
        parsed.value.forEach { s ->
            store.putSleep(
                s.toStore(),
                s.segments.map { HealthStore.Stage(it.start, it.end, it.stage) },
                file.id.key(),
            )
        }
        hrv(store, file, parsed.value)
        return parsed
    }

    /**
     * Computes and stores the nightly HRV of each main sleep (not naps) from the file's RR intervals.
     * Logs counts only, never the value. Returns how many nights got a value.
     */
    fun hrv(store: HealthStore, file: ActivityFile, sessions: List<SleepSession>): Int = runCatching {
        val rr = SleepParsers.rrIntervals(file)?.takeIf { it.size > 0 } ?: return@runCatching 0
        sessions.filter { !it.nap }.count { s ->
            val night = NightlyHrv.compute(rr, s.start, s.end, s.segments)
            LogBook.i("HRV: night beats ${night.beats} of ${rr.size}, clean ${night.clean}; windows ${night.windows} used ${night.used}")
            val value = night.rmssdMs ?: return@count false
            store.putHrv(HealthStore.Hrv(s.start, s.end, s.zoneOffsetSeconds, value, night.windows, night.used), file.id.key())
            true
        }
    }.getOrElse {
        LogBook.w("HRV: computing failed", it)
        0
    }
}

/** Workout files are keyed by the file timestamp, which the summary, details and GPS files share. */
internal object WorkoutIngest {
    /** The table row for a parsed summary; [start] is the file timestamp the workout's files share. */
    fun WorkoutSummary.toStore(start: Long) = HealthStore.Workout(
        start = start,
        end = end,
        tz = zoneOffsetSeconds,
        sport = sport,
        fileSubtype = fileSubtype,
        durationS = durationS,
        distanceM = distanceM,
        kcal = totalKcal ?: activeKcal,
        avgHr = avgHr,
        maxHr = maxHr,
        minHr = minHr,
        steps = steps,
        avgPaceS = avgPaceS,
        avgCadence = avgCadence,
        ascentM = ascentM?.toInt(),
        descentM = descentM?.toInt(),
        load = trainingLoad,
        effect = aerobicEffect?.toDouble(),
        vo2max = vo2max,
        vo2maxLevel = vo2maxLevel,
        recoveryHours = recoveryHours,
        anaerobicEffect = anaerobicEffect?.toDouble(),
        aerobicLevel = aerobicLevel,
        anaerobicLevel = anaerobicLevel,
        loadLevel = trainingLoadLevel,
        vitalityGain = vitalityGain,
        floors = floors,
        avgPower = avgPowerW,
        maxPower = maxPowerW,
        hrZones = hrZones,
    )

    fun ingest(store: HealthStore, file: ActivityFile): Parsed<*>? {
        val key = file.id.timestamp
        return when (file.id.kind) {
            ActivityKind.WORKOUT_SUMMARY -> WorkoutParsers.summary(file)?.also { (w, _) ->
                store.putWorkout(w.toStore(key), file.id.key())
                // A phone-recorded route made while the band ran this workout belongs to it, but
                // only if it is a GPS sport: a strength workout overlapping a walk gets nothing.
                if (Sports.hasRoute(w.fileSubtype, w.sport)) store.attachPhoneRoute(key, w.end)
            }
            ActivityKind.WORKOUT_DETAILS -> WorkoutParsers.details(file)?.also { (d, _) ->
                store.putSamples(
                    key,
                    d.segments.flatten().map { HealthStore.Sample(it.time, it.heartRate, it.speed, it.cadence, it.altitudeM, it.distanceM, it.powerW) },
                )
                store.putSegments(key, d.headers)
            }
            ActivityKind.WORKOUT_GPS -> WorkoutParsers.gps(file)?.also { (points, _) ->
                store.putRoute(
                    key,
                    points.map { HealthStore.Point(it.time, it.lat, it.lon, it.altitudeM?.toDouble(), it.accuracyM?.toDouble()) },
                    source = 0,
                )
            }
            else -> null
        }
    }
}
