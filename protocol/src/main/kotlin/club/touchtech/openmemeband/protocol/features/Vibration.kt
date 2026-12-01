package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter

/** One event type (call, notification, alarm…) and the vibration pattern the band uses for it; 0 is the band's default. */
public data class VibrationAssignment(
    val eventType: Int,
    val patternId: Int,
    /** Field 3, meaning unknown; kept so an entry could be echoed back unchanged. */
    val unknown3: Long? = null,
)

/** A pattern stored on the band (built-in or user-made). The band never sends its on/off segments back. */
public data class StoredVibration(val id: Int, val name: String, val eventType: Int?) {
    val builtIn: Boolean get() = id in Vibration.BUILT_IN_IDS
}

/** The band's answer to 2/46 (System.38). */
public data class VibrationSettings(
    val assignments: List<VibrationAssignment>,
    /** Field 2; treat a missing value as 50. */
    val maxPatterns: Int?,
    val patterns: List<StoredVibration>,
    /** Field 4, meaning unknown. */
    val unknown4: Long?,
    /** Field numbers beyond the four the spec knows, for the log. */
    val otherFields: List<Int> = emptyList(),
) {
    val builtInIds: List<Int> get() = patterns.filter { it.builtIn }.map { it.id }
    val customIds: List<Int> get() = patterns.filterNot { it.builtIn }.map { it.id }
}

/**
 * Vibration patterns (System commands, type 2). Only the read (2/46) and "play now, store nothing"
 * (2/59) are encoded here; assignment, create, rename and delete (2/47, 2/58, 2/60, 2/61) change
 * band settings and are deliberately left out. See docs/protocol/spec-vibration.md.
 */
public object Vibration {
    /** 2/46: an empty request; the band answers 2/46 with System.38. */
    public fun request(): ByteArray = ProtoWriter().uint(1, Alerts.TYPE_SYSTEM).uint(2, SUB_LIST).toByteArray()

    /**
     * 2/59: plays [durationsMs] on the band now, nothing stored. Durations alternate motor on, off,
     * on… starting with on. The strength field is left out (its meaning is unknown).
     *
     * Only hard limits are enforced (≤ [MAX_SEGMENTS] segments, each 1..[MAX_SEGMENT_MS] ms, ≤
     * [MAX_TOTAL_MS] in all). A 100 ms step and minimum may apply; that is not confirmed on the
     * band, so shorter or odd durations are sent as given.
     */
    public fun play(durationsMs: List<Int>): ByteArray {
        require(durationsMs.isNotEmpty()) { "No segments" }
        require(durationsMs.size <= MAX_SEGMENTS) { "More than $MAX_SEGMENTS segments" }
        require(durationsMs.all { it in 1..MAX_SEGMENT_MS }) { "Segment outside 1..$MAX_SEGMENT_MS ms" }
        require(durationsMs.sum() <= MAX_TOTAL_MS) { "Longer than $MAX_TOTAL_MS ms" }
        val play = ProtoWriter()
        durationsMs.forEachIndexed { i, ms ->
            // The bool is written for pauses too.
            play.message(F_SEGMENTS, ProtoWriter().bool(F_SEGMENT_ON, i % 2 == 0).uint(F_SEGMENT_MS, ms))
        }
        return ProtoWriter()
            .uint(1, Alerts.TYPE_SYSTEM)
            .uint(2, SUB_PLAY)
            .message(Alerts.F_COMMAND_SYSTEM, ProtoWriter().message(F_PLAY, play))
            .toByteArray()
    }

    /** System.38 from a 2/46 answer, or null when the System message carries none. */
    internal fun parse(system: ProtoMessage?): VibrationSettings? {
        val list = system?.message(F_LIST) ?: return null
        return VibrationSettings(
            assignments = list.messages(F_ASSIGNMENTS).map {
                VibrationAssignment(eventType = it.int(1) ?: 0, patternId = it.int(2) ?: 0, unknown3 = it.uint(3))
            },
            maxPatterns = list.int(F_MAX),
            patterns = list.messages(F_PATTERNS).map {
                StoredVibration(id = it.int(1) ?: 0, name = it.string(2).orEmpty(), eventType = it.int(4))
            },
            unknown4 = list.uint(F_UNKNOWN_4),
            otherFields = (list.fieldNumbers - setOf(F_ASSIGNMENTS, F_MAX, F_PATTERNS, F_UNKNOWN_4)).sorted(),
        )
    }

    /** System.43 field 1: 0 OK, 1 limit reached, 2 id doesn't exist. */
    internal fun ack(system: ProtoMessage?): Int? = system?.message(F_ACK)?.let { it.int(1) ?: 0 }

    /** Band 10 built-ins: 250 Good day, 251 Beeper, 252 Toybox, 253 Iced latte, 254 Jump, 255 Wave (not yet confirmed on hardware). */
    public val BUILT_IN_IDS: IntRange = 250..255

    public const val MAX_SEGMENTS: Int = 50
    public const val MAX_SEGMENT_MS: Int = 5_000
    public const val MAX_TOTAL_MS: Int = 10_000

    internal const val SUB_LIST = 46
    internal const val SUB_PLAY = 59
    private const val F_LIST = 38
    private const val F_PLAY = 41
    private const val F_ACK = 43
    private const val F_ASSIGNMENTS = 1
    private const val F_MAX = 2
    private const val F_PATTERNS = 3
    private const val F_UNKNOWN_4 = 4
    private const val F_SEGMENTS = 1
    private const val F_SEGMENT_ON = 1
    private const val F_SEGMENT_MS = 2
}
