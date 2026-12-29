package club.touchtech.openmemeband.protocol.activity

/**
 * Which activity files the parsers read, so a file they don't can be named in the log instead of
 * going unnoticed. It only asks each parser what it supports; it never widens what they accept.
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
            ActivityKind.SLEEP_DETAILS, ActivityKind.SLEEP_STAGES, ActivityKind.SLEEP_NAP -> SleepParsers.supports(id.subtype, v)
            ActivityKind.WORKOUT_SUMMARY -> WorkoutParsers.supportsSummary(id.subtype, v)
            ActivityKind.WORKOUT_DETAILS -> WorkoutParsers.supportsDetails(id.subtype, v)
            ActivityKind.WORKOUT_GPS -> WorkoutParsers.supportsGps(id.subtype, v)
            ActivityKind.WORKOUT_HR_RECOVERY -> HrRecoveryParser.supports(v)
            ActivityKind.HEALTH_ALERTS -> HealthAlertParser.supports(v)
            ActivityKind.OTHER -> false
        }
        return if (parsed) null else label(id)
    }

    /**
     * Whether [id] is a sleep file (night, nap or all-day) the parsers read: a stored one that an
     * earlier build couldn't read is worth parsing again.
     */
    public fun readableSleep(id: ActivityFileId): Boolean =
        id.kind in setOf(ActivityKind.SLEEP_DETAILS, ActivityKind.SLEEP_STAGES, ActivityKind.SLEEP_NAP) && notParsedYet(id) == null

    /** The same for the health alert and heart-rate recovery files, which earlier builds only kept raw. */
    public fun readableAlert(id: ActivityFileId): Boolean =
        id.kind in setOf(ActivityKind.HEALTH_ALERTS, ActivityKind.WORKOUT_HR_RECOVERY) && notParsedYet(id) == null

    /** "sleep details (type 0, subtype 8, v6)": enough to tell file kinds apart in the log. */
    public fun label(id: ActivityFileId): String = "${id.kind.label} (type ${id.type}, subtype ${id.subtype}, v${id.version})"
}
