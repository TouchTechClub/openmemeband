package club.touchtech.openmemeband.protocol.fit

import club.touchtech.openmemeband.protocol.transport.Crc16
import java.io.ByteArrayOutputStream

/**
 * A small writer for Garmin's FIT file format, enough for one activity: file header, definition
 * and data messages, and the CRC. Written from the public FIT protocol description; no SDK code.
 */
public class FitWriter {
    public enum class Type(internal val id: Int, internal val size: Int, internal val invalid: Long) {
        ENUM(0x00, 1, 0xFF),
        UINT8(0x02, 1, 0xFF),
        UINT16(0x84, 2, 0xFFFF),
        SINT32(0x85, 4, 0x7FFF_FFFF),
        UINT32(0x86, 4, 0xFFFF_FFFFL),
        UINT32Z(0x8C, 4, 0),
    }

    public data class Field(val number: Int, val type: Type)

    private val body = ByteArrayOutputStream()
    private val definitions = HashMap<Int, List<Field>>()

    /** Defines local message [local] (0–15) as global message [global] with these fields. */
    public fun define(local: Int, global: Int, fields: List<Field>) {
        require(local in 0..15)
        body.write(0x40 or local)
        body.write(0) // reserved
        body.write(0) // little-endian
        le(global.toLong(), 2)
        body.write(fields.size)
        fields.forEach { body.write(it.number); body.write(it.type.size); body.write(it.type.id) }
        definitions[local] = fields
    }

    /** Writes one data message; null values are written as the type's "invalid" marker. */
    public fun write(local: Int, vararg values: Long?) {
        val fields = definitions[local] ?: error("local message $local not defined")
        require(values.size == fields.size) { "expected ${fields.size} values, got ${values.size}" }
        body.write(local)
        fields.forEachIndexed { i, f -> le(values[i] ?: f.type.invalid, f.type.size) }
    }

    /** The finished file: header, messages and the file CRC. */
    public fun bytes(): ByteArray {
        val data = body.toByteArray()
        val header = ByteArray(14)
        header[0] = 14
        header[1] = PROTOCOL_VERSION.toByte()
        header[2] = (PROFILE_VERSION and 0xFF).toByte()
        header[3] = (PROFILE_VERSION shr 8).toByte()
        for (i in 0 until 4) header[4 + i] = (data.size shr (8 * i)).toByte()
        ".FIT".forEachIndexed { i, c -> header[8 + i] = c.code.toByte() }
        val headerCrc = crc(header, 0, 12)
        header[12] = (headerCrc and 0xFF).toByte()
        header[13] = (headerCrc shr 8).toByte()
        val file = header + data
        val fileCrc = crc(file, 0, file.size)
        return file + byteArrayOf((fileCrc and 0xFF).toByte(), (fileCrc shr 8).toByte())
    }

    private fun le(value: Long, size: Int) = repeat(size) { body.write((value shr (8 * it)).toInt() and 0xFF) }

    public companion object {
        private const val PROTOCOL_VERSION = 0x10
        private const val PROFILE_VERSION = 2132

        /** Seconds between the Unix epoch and the FIT epoch (1989-12-31T00:00:00Z). */
        public const val EPOCH_OFFSET: Long = 631_065_600L

        /** CRC-16 with the reflected 0xA001 polynomial and zero start, as FIT uses. */
        public fun crc(bytes: ByteArray, from: Int, to: Int): Int = Crc16.arc(bytes.copyOfRange(from, to))
    }
}

/** One workout as a FIT activity file: what an app like Strava or Garmin Connect imports. */
public object FitActivity {
    public data class Point(
        val time: Long,
        val lat: Double? = null,
        val lon: Double? = null,
        val altitudeM: Double? = null,
        val heartRate: Int? = null,
        val distanceM: Double? = null,
        val speedMs: Double? = null,
        /** Steps a minute on foot, revolutions a minute otherwise. */
        val cadence: Int? = null,
    )

    public data class Summary(
        val start: Long,
        val end: Long,
        /** Local time offset, for the activity's local timestamp. */
        val zoneOffsetSeconds: Int,
        /** FIT sport: 0 generic, 1 running, 2 cycling, 5 swimming, 11 walking, 17 hiking, ... */
        val sport: Int,
        val timerSeconds: Int? = null,
        val distanceM: Double? = null,
        val kcal: Int? = null,
        val avgHr: Int? = null,
        val maxHr: Int? = null,
        val ascentM: Int? = null,
        val descentM: Int? = null,
    )

    /** Running, walking and hiking: FIT counts their cadence in strides, two steps each. */
    private val ON_FOOT = setOf(1, 11, 17)

    // Global message numbers and enum values from the FIT profile.
    private const val FILE_ID = 0
    private const val SESSION = 18
    private const val LAP = 19
    private const val RECORD = 20
    private const val EVENT = 21
    private const val ACTIVITY = 34
    private const val TIMESTAMP = 253
    private const val EVENT_TIMER = 0L
    private const val EVENT_ACTIVITY = 26L
    private const val TYPE_START = 0L
    private const val TYPE_STOP = 1L
    private const val TYPE_STOP_ALL = 4L
    private const val FILE_ACTIVITY = 4L
    private const val MANUFACTURER_DEVELOPMENT = 255L

    public fun encode(s: Summary, points: List<Point>): ByteArray {
        val w = FitWriter()
        fun t(unix: Long) = unix - FitWriter.EPOCH_OFFSET
        fun semicircles(deg: Double?) = deg?.let { Math.round(it * (2_147_483_648.0 / 180.0)) }
        val timer = (s.timerSeconds ?: (s.end - s.start).toInt()).toLong()
        val elapsed = s.end - s.start
        val e = FitWriter.Type.ENUM
        val u8 = FitWriter.Type.UINT8
        val u16 = FitWriter.Type.UINT16
        val s32 = FitWriter.Type.SINT32
        val u32 = FitWriter.Type.UINT32
        fun f(n: Int, type: FitWriter.Type) = FitWriter.Field(n, type)

        w.define(0, FILE_ID, listOf(f(0, e), f(1, u16), f(2, u16), f(3, FitWriter.Type.UINT32Z), f(4, u32)))
        w.write(0, FILE_ACTIVITY, MANUFACTURER_DEVELOPMENT, 0, s.start, t(s.start))

        w.define(1, EVENT, listOf(f(TIMESTAMP, u32), f(0, e), f(1, e)))
        w.write(1, t(s.start), EVENT_TIMER, TYPE_START)

        w.define(2, RECORD, listOf(f(TIMESTAMP, u32), f(0, s32), f(1, s32), f(2, u16), f(3, u8), f(4, u8), f(5, u32), f(6, u16)))
        points.sortedBy { it.time }.forEach { p ->
            val hasFix = p.lat != null && p.lon != null
            w.write(
                2,
                t(p.time),
                if (hasFix) semicircles(p.lat) else null,
                if (hasFix) semicircles(p.lon) else null,
                p.altitudeM?.let { Math.round((it + 500) * 5).coerceIn(0, 0xFFFE) },
                p.heartRate?.toLong()?.coerceIn(0, 254),
                p.cadence?.let { if (s.sport in ON_FOOT) it / 2 else it }?.toLong()?.coerceIn(0, 254),
                p.distanceM?.let { Math.round(it * 100) },
                p.speedMs?.let { Math.round(it * 1000).coerceIn(0, 0xFFFE) },
            )
        }

        w.write(1, t(s.end), EVENT_TIMER, TYPE_STOP_ALL)

        // start_time, total elapsed and timer time (ms), distance (cm), calories, avg/max HR, ascent, descent, sport
        val totals = listOf(f(2, u32), f(7, u32), f(8, u32), f(9, u32), f(11, u16), f(15, u8), f(16, u8), f(21, u16), f(22, u16))
        val lapSport = f(25, e)
        val sessionSport = f(5, e)
        fun totalValues() = arrayOf(
            t(s.start), elapsed * 1000, timer * 1000, s.distanceM?.let { Math.round(it * 100) }, s.kcal?.toLong(),
            s.avgHr?.toLong(), s.maxHr?.toLong(), s.ascentM?.toLong(), s.descentM?.toLong(),
        )
        w.define(3, LAP, listOf(f(TIMESTAMP, u32), f(0, e), f(1, e)) + totals + lapSport)
        w.write(3, t(s.end), EVENT_TIMER, TYPE_STOP, *totalValues(), s.sport.toLong())

        // Same values, but the session numbers heart rate and ascent/descent one higher than the lap.
        val sessionTotals = listOf(f(2, u32), f(7, u32), f(8, u32), f(9, u32), f(11, u16), f(16, u8), f(17, u8), f(22, u16), f(23, u16))
        w.define(4, SESSION, listOf(f(TIMESTAMP, u32), f(0, e), f(1, e)) + sessionTotals + listOf(sessionSport, f(6, e), f(25, u16), f(26, u16)))
        w.write(4, t(s.end), EVENT_TIMER, TYPE_STOP, *totalValues(), s.sport.toLong(), 0, 0, 1)

        w.define(5, ACTIVITY, listOf(f(TIMESTAMP, u32), f(0, u32), f(1, u16), f(2, e), f(3, e), f(4, e), f(5, u32)))
        w.write(5, t(s.end), timer * 1000, 1, 0, EVENT_ACTIVITY, TYPE_STOP, t(s.end + s.zoneOffsetSeconds))
        return w.bytes()
    }
}
