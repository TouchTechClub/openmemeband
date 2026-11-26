package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.activity.ActivityKind
import club.touchtech.openmemeband.protocol.activity.Parsed
import club.touchtech.openmemeband.protocol.activity.SleepParsers
import club.touchtech.openmemeband.protocol.activity.WorkoutParsers

internal object SleepIngest {
    fun ingest(store: HealthStore, file: ActivityFile): Parsed<*>? {
        val parsed = SleepParsers.parse(file) ?: return null
        parsed.value.forEach { s ->
            store.putSleep(
                HealthStore.Sleep(
                    start = s.start,
                    end = s.end,
                    tz = s.zoneOffsetSeconds,
                    deepMin = s.deepMin,
                    lightMin = s.lightMin,
                    remMin = s.remMin,
                    awakeMin = s.awakeMin,
                    score = s.score,
                    avgHr = s.avgHr,
                    avgSpo2 = s.avgSpo2,
                    nap = s.nap,
                    source = s.source,
                ),
                s.segments.map { HealthStore.Stage(it.start, it.end, it.stage) },
                file.id.key(),
            )
        }
        return parsed
    }
}

/** Workout files are keyed by the file timestamp, which the summary, details and GPS files share. */
internal object WorkoutIngest {
    fun ingest(store: HealthStore, file: ActivityFile): Parsed<*>? {
        val key = file.id.timestamp
        return when (file.id.kind) {
            ActivityKind.WORKOUT_SUMMARY -> WorkoutParsers.summary(file)?.also { (w, _) ->
                store.putWorkout(
                    HealthStore.Workout(
                        start = key,
                        end = w.end,
                        tz = w.zoneOffsetSeconds,
                        sport = w.sport,
                        fileSubtype = w.fileSubtype,
                        durationS = w.durationS,
                        distanceM = w.distanceM,
                        kcal = w.totalKcal ?: w.activeKcal,
                        avgHr = w.avgHr,
                        maxHr = w.maxHr,
                        minHr = w.minHr,
                        steps = w.steps,
                        avgPaceS = w.avgPaceS,
                        avgCadence = w.avgCadence,
                        ascentM = w.ascentM?.toInt(),
                        descentM = w.descentM?.toInt(),
                        load = w.trainingLoad,
                        effect = w.aerobicEffect?.toDouble(),
                    ),
                    file.id.key(),
                )
                // A phone-recorded route made while the band ran this workout belongs to it, but
                // only if it is a GPS sport: a strength workout overlapping a walk gets nothing.
                if (Sports.hasRoute(w.fileSubtype, w.sport)) store.attachPhoneRoute(key, w.end)
            }
            ActivityKind.WORKOUT_DETAILS -> WorkoutParsers.details(file)?.also { (d, _) ->
                store.putSamples(
                    key,
                    d.segments.flatten().map { HealthStore.Sample(it.time, it.heartRate, it.speed, it.cadence) },
                )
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
