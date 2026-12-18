package club.touchtech.openmemeband.protocol.activity

/**
 * Which activity files the parsers read, so a file they don't can be named in the log and in a
 * device report instead of going unnoticed. It only asks each parser what it supports; it never
 * widens what they accept.
 */
public object ActivityCoverage {
    /**
     * A short label such as "sleep details (type 0, subtype 8, v6)" when no parser reads [id]'s
     * kind, subtype or version yet; null when one does (it may still find the file damaged).
     */
    public fun notParsedYet(id: ActivityFileId): String? {
        val v = id.version
        val parsed = when (id.kind) {
            ActivityKind.DAILY_DETAILS -> DailyDetailsParser.supports(v)
            ActivityKind.DAILY_SUMMARY -> DailySummaryParser.supports(v)
            ActivityKind.MANUAL_SAMPLES -> ManualSamplesParser.supports(v)
            ActivityKind.SLEEP_DETAILS, ActivityKind.SLEEP_STAGES -> SleepParsers.supports(id.subtype, v)
            ActivityKind.WORKOUT_SUMMARY -> WorkoutParsers.supportsSummary(id.subtype, v)
            ActivityKind.WORKOUT_DETAILS -> WorkoutParsers.supportsDetails(id.subtype, v)
            ActivityKind.WORKOUT_GPS -> WorkoutParsers.supportsGps(v)
            ActivityKind.OTHER -> false
        }
        return if (parsed) null else label(id)
    }

    /** "sleep details (type 0, subtype 8, v6)": what a device report needs to tell file kinds apart. */
    public fun label(id: ActivityFileId): String = "${id.kind.label} (type ${id.type}, subtype ${id.subtype}, v${id.version})"
}
