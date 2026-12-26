package club.touchtech.openmemeband.protocol.activity

import java.util.zip.CRC32

/**
 * The 7-byte ID the band uses to list, send and acknowledge activity files: Unix seconds (u32 LE),
 * zone offset in 15-minute units (i8), version, and a flags byte packing type (bit 7: 0 daily,
 * 1 sport), subtype (bits 6..2) and detail type (bits 1..0). See docs/protocol/spec-activity-daily.md §1.
 */
public data class ActivityFileId(
    val timestamp: Long,
    val zoneQuarterHours: Int,
    val version: Int,
    val type: Int,
    val subtype: Int,
    val detailType: Int,
) {
    val zoneOffsetSeconds: Int get() = zoneQuarterHours * 900
    val flags: Int get() = (type shl 7) or (subtype shl 2) or detailType

    val kind: ActivityKind get() = ActivityKind.of(type, subtype, detailType)

    public fun toBytes(): ByteArray = byteArrayOf(
        (timestamp and 0xFF).toByte(),
        (timestamp shr 8 and 0xFF).toByte(),
        (timestamp shr 16 and 0xFF).toByte(),
        (timestamp shr 24 and 0xFF).toByte(),
        zoneQuarterHours.toByte(),
        version.toByte(),
        flags.toByte(),
    )

    /** Stable text form for storage and logs (no personal data in it). */
    public fun key(): String = toBytes().joinToString("") { "%02x".format(it) }

    override fun toString(): String = "${kind.label} v$version @$timestamp"

    public companion object {
        public const val SIZE: Int = 7

        public fun parse(b: ByteArray, at: Int = 0): ActivityFileId {
            require(b.size - at >= SIZE) { "File ID needs $SIZE bytes" }
            val ts = (b[at].toLong() and 0xFF) or
                ((b[at + 1].toLong() and 0xFF) shl 8) or
                ((b[at + 2].toLong() and 0xFF) shl 16) or
                ((b[at + 3].toLong() and 0xFF) shl 24)
            val flags = b[at + 6].toInt() and 0xFF
            return ActivityFileId(
                timestamp = ts,
                zoneQuarterHours = b[at + 4].toInt(), // signed
                version = b[at + 5].toInt() and 0xFF,
                type = flags shr 7,
                subtype = (flags shr 2) and 0x1F,
                detailType = flags and 0x03,
            )
        }

        /** IDs come packed back to back in the band's lists. */
        public fun parseList(b: ByteArray): List<ActivityFileId> = (0 until b.size / SIZE).map { parse(b, it * SIZE) }
    }
}

/**
 * What a file holds, from its type/subtype/detail type. Sleep: [SLEEP_DETAILS] is all-day sleep
 * (subtype 8), [SLEEP_STAGES] night sleep (3), [SLEEP_NAP] daytime sleep (2). Subtype 7 has no known
 * layout, so it stays [OTHER] and is kept raw.
 */
public enum class ActivityKind(public val label: String) {
    DAILY_DETAILS("daily details"),
    DAILY_SUMMARY("daily summary"),
    MANUAL_SAMPLES("manual samples"),
    SLEEP_DETAILS("sleep details"),
    SLEEP_STAGES("sleep stages"),
    SLEEP_NAP("nap sleep"),
    WORKOUT_SUMMARY("workout summary"),
    WORKOUT_DETAILS("workout details"),
    WORKOUT_GPS("workout GPS"),
    WORKOUT_HR_RECOVERY("workout HR recovery"),
    HEALTH_ALERTS("health alerts"),
    OTHER("other"),
    ;

    internal companion object {
        fun of(type: Int, subtype: Int, detail: Int): ActivityKind = when {
            type == 0 && subtype == 0 && detail == 0 -> DAILY_DETAILS
            type == 0 && subtype == 0 && detail == 1 -> DAILY_SUMMARY
            type == 0 && subtype == 6 && detail == 0 -> MANUAL_SAMPLES
            type == 0 && subtype == 8 -> SLEEP_DETAILS
            type == 0 && subtype == 3 -> SLEEP_STAGES
            type == 0 && subtype == 2 -> SLEEP_NAP
            type == 1 && detail == 1 -> WORKOUT_SUMMARY
            type == 1 && detail == 0 -> WORKOUT_DETAILS
            type == 1 && detail == 2 -> WORKOUT_GPS
            type == 1 && detail == 3 -> WORKOUT_HR_RECOVERY
            type == 0 && subtype == 9 -> HEALTH_ALERTS
            else -> OTHER
        }
    }
}

/**
 * A whole file as reassembled from the band: ID, the encryption/compression mode byte (0, plain, on
 * every file seen), then header + body, then CRC-32 (LE).
 */
public class ActivityFile(public val id: ActivityFileId, public val raw: ByteArray) {
    /** Everything between the mode byte and the CRC. */
    public val payload: ByteArray get() = raw.copyOfRange(SIZE_PREFIX, raw.size - 4)

    public val crcOk: Boolean get() = checkCrc(raw)

    public companion object {
        /** ID + mode byte. */
        public const val SIZE_PREFIX: Int = ActivityFileId.SIZE + 1

        public fun parse(raw: ByteArray): ActivityFile {
            require(raw.size >= SIZE_PREFIX + 4) { "File too short (${raw.size} bytes)" }
            return ActivityFile(ActivityFileId.parse(raw), raw)
        }

        public fun checkCrc(raw: ByteArray): Boolean {
            if (raw.size < 4) return false
            val crc = CRC32().apply { update(raw, 0, raw.size - 4) }.value
            return crc == Bytes.u32(raw, raw.size - 4)
        }
    }
}

/** Little-endian readers with bounds checks. */
internal object Bytes {
    fun u8(b: ByteArray, at: Int): Int = b[at].toInt() and 0xFF
    fun u16(b: ByteArray, at: Int): Int = u8(b, at) or (u8(b, at + 1) shl 8)
    fun i16(b: ByteArray, at: Int): Int = u16(b, at).toShort().toInt()
    fun u24(b: ByteArray, at: Int): Int = u16(b, at) or (u8(b, at + 2) shl 16)
    fun u32(b: ByteArray, at: Int): Long = (u16(b, at).toLong()) or (u16(b, at + 2).toLong() shl 16)
    fun i32(b: ByteArray, at: Int): Int = u32(b, at).toInt()
    fun f32(b: ByteArray, at: Int): Float = Float.fromBits(i32(b, at))
    fun f64(b: ByteArray, at: Int): Double = Double.fromBits(u32(b, at) or (u32(b, at + 4) shl 32))
}

/** A cursor over a byte array; reads past the end throw [IndexOutOfBoundsException]. */
internal class Reader(val b: ByteArray, var pos: Int = 0, val end: Int = b.size) {
    val remaining: Int get() = end - pos
    fun u8(): Int = check(1) { Bytes.u8(b, pos) }
    fun u16(): Int = check(2) { Bytes.u16(b, pos) }
    fun i16(): Int = check(2) { Bytes.i16(b, pos) }
    fun u24(): Int = check(3) { Bytes.u24(b, pos) }
    fun u32(): Long = check(4) { Bytes.u32(b, pos) }
    fun i32(): Int = check(4) { Bytes.i32(b, pos) }
    fun f32(): Float = check(4) { Bytes.f32(b, pos) }
    fun f64(): Double = check(8) { Bytes.f64(b, pos) }
    fun skip(n: Int) { check(n) { } }
    fun bytes(n: Int): ByteArray = check(n) { b.copyOfRange(pos, pos + n) }

    private inline fun <T> check(n: Int, read: () -> T): T {
        if (pos + n > end) throw IndexOutOfBoundsException("Need $n bytes at $pos, end $end")
        return read().also { pos += n }
    }
}
