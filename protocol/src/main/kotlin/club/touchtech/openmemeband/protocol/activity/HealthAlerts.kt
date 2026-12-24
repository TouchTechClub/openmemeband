package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.features.HeartRateSettings

/** What the band warned about; [code] is its number in the alert file. */
public enum class AlertKind(public val code: Int) {
    HIGH_HEART_RATE(1),
    LOW_HEART_RATE(2),
    LOW_SPO2(3),
    HIGH_STRESS(4),
    IRREGULAR_BEAT(5),
    ;

    /** Whether the lowest reading, not the highest, is the one that stands out. */
    public val low: Boolean get() = this == LOW_HEART_RATE || this == LOW_SPO2

    /** Whether [value] can be a reading of this kind: a percentage or score, or a heart rate. */
    internal fun plausible(value: Int): Boolean = value in if (this == LOW_SPO2 || this == HIGH_STRESS) 1..100 else 1..254

    public companion object {
        public fun of(code: Int): AlertKind? = entries.firstOrNull { it.code == code }
    }
}

/** One reading during an alert: bpm, SpO₂ % or the stress score, by the alert's kind. */
public data class AlertReading(val time: Long, val value: Int)

/** One alert, from its first to its last reading. */
public data class HealthAlert(
    val start: Long,
    val end: Long,
    val kind: AlertKind,
    /** The limit set on the band at the time; null when it isn't known. */
    val threshold: Int?,
    val readings: List<AlertReading>,
) {
    /** The reading furthest past the limit; null when the band sent none. */
    val peak: Int? get() = if (kind.low) readings.minOfOrNull { it.value } else readings.maxOfOrNull { it.value }
}

/** The alert file (daily subtype 9): docs/protocol/spec-activity-daily.md §4a. */
public object HealthAlertParser {
    private const val EVENT_SIZE = 12
    private const val READING_SIZE = 5

    public fun supports(version: Int): Boolean = version == 2

    public fun parse(file: ActivityFile): Parsed<List<HealthAlert>>? {
        val v = file.id.version
        if (!supports(v)) return null
        val r = Reader(file.payload)
        val out = ArrayList<HealthAlert>()
        var skipped = 0
        var missing = 0
        while (missing == 0 && r.remaining >= EVENT_SIZE) {
            val start = r.u32()
            val end = r.u32()
            val kind = AlertKind.of(r.u8())
            val threshold = r.u8()
            val count = r.u16()
            val whole = minOf(count, r.remaining / READING_SIZE)
            missing = count - whole
            val readings = List(whole) { AlertReading(r.u32(), r.u8()) }
            if (kind == null || start == 0L) {
                skipped++
                continue
            }
            val usable = readings.filter { it.time > 0 && kind.plausible(it.value) }.sortedBy { it.time }
            // An alert still going on may have no end yet.
            out += HealthAlert(start, maxOf(start, end, usable.lastOrNull()?.time ?: start), kind, threshold.takeIf(kind::plausible), usable)
        }
        val notes = buildList {
            if (skipped > 0) add("alerts v$v: $skipped of an unknown kind or without a time skipped")
            if (missing > 0) add("alerts v$v: cut short, $missing readings missing")
            if (missing == 0 && r.remaining > 0) add("alerts v$v: ${r.remaining} trailing bytes")
        }
        return Parsed(out, notes)
    }
}

/** Puts the alert history together from what the band recorded. */
public object HealthAlerts {
    /** Flagged minutes this close together are one alert (the band may measure only every few minutes). */
    private const val GAP_S = 10 * 60L
    private val HIGH_FROM = HeartRateSettings.HIGH_THRESHOLDS.min()
    private val LOW_UP_TO = HeartRateSettings.LOW_THRESHOLDS.max()

    /**
     * Alerts from the minutes (time, bpm) whose heart rate the band flagged as abnormal, for bands
     * that send no alert file. The flag doesn't say high or low: the band's high limits start at
     * 100 bpm and its low ones end at 50, so a reading in between says nothing and is left out.
     */
    public fun fromFlaggedMinutes(minutes: List<Pair<Long, Int>>): List<HealthAlert> = minutes
        .mapNotNull { (time, bpm) ->
            when {
                bpm >= HIGH_FROM -> AlertKind.HIGH_HEART_RATE
                bpm in 1..LOW_UP_TO -> AlertKind.LOW_HEART_RATE
                else -> null
            }?.let { it to AlertReading(time, bpm) }
        }
        .groupBy({ it.first }, { it.second })
        .flatMap { (kind, readings) ->
            val runs = ArrayList<MutableList<AlertReading>>()
            readings.sortedBy { it.time }.forEach { reading ->
                val run = runs.lastOrNull()
                if (run != null && reading.time - run.last().time <= GAP_S) run += reading else runs += mutableListOf(reading)
            }
            runs.map { HealthAlert(it.first().time, it.last().time, kind, threshold = null, readings = it) }
        }

    /** [recorded] and [flagged] together, newest first. A flagged alert the band also recorded is left out. */
    public fun merge(recorded: List<HealthAlert>, flagged: List<HealthAlert>): List<HealthAlert> {
        val extra = flagged.filter { f ->
            recorded.none { it.kind == f.kind && it.start <= f.end + GAP_S && it.end >= f.start - GAP_S }
        }
        return (recorded + extra).sortedByDescending { it.start }
    }
}
