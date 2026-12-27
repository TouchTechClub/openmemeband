package club.touchtech.openmemeband.protocol.activity

/**
 * One minute of daily activity. Null means the band marked the value invalid or sent a "no reading"
 * sentinel. See docs/protocol/spec-activity-daily.md §2.
 */
public data class MinuteSample(
    val time: Long,
    val steps: Int? = null,
    val distanceM: Int? = null,
    val activeKcal: Int? = null,
    val totalKcal: Int? = null,
    val heartRate: Int? = null,
    val spo2: Int? = null,
    val stress: Int? = null,
    val bodyEnergy: Int? = null,
    val energyState: Int? = null,
    val energyChange: Int? = null,
    val activityType: Int? = null,
    val intensity: Int? = null,
    val sportType: Int? = null,
    val abnormalHr: Boolean? = null,
    val hrBeforeAbnormal: Int? = null,
    val light: Int? = null,
    val bodyMomentum: Int? = null,
)

/** The day totals and stats file. Every field is nullable: the band marks what it has worked out. */
public data class DailySummary(
    val time: Long,
    val zoneOffsetSeconds: Int,
    val steps: Long? = null,
    val activeKcal: Int? = null,
    val currentHr: Int? = null,
    val restingHr: Int? = null,
    val maxHr: Int? = null,
    val maxHrTime: Long? = null,
    val minHr: Int? = null,
    val minHrTime: Long? = null,
    val avgHr: Int? = null,
    val avgStress: Int? = null,
    val maxStress: Int? = null,
    val minStress: Int? = null,
    /** Bit h set = stood during hour h (local). */
    val standingMask: Int? = null,
    val totalKcal: Int? = null,
    val recoveryHours: Int? = null,
    val currentSpo2: Int? = null,
    val maxSpo2: Int? = null,
    val maxSpo2Time: Long? = null,
    val minSpo2: Int? = null,
    val minSpo2Time: Long? = null,
    val avgSpo2: Int? = null,
    val trainingLoadDay: Int? = null,
    val trainingLoadWeek: Int? = null,
    val trainingLoadLevel: Int? = null,
    val vitalityLow: Int? = null,
    val vitalityMedium: Int? = null,
    val vitalityHigh: Int? = null,
    val vitalityTotal: Int? = null,
    /** Slot 28: 0 none, 1 running. */
    val vitalitySuggestedType: Int? = null,
    /** Slot 29, probably minutes. */
    val vitalitySuggestedMin: Int? = null,
    /**
     * v6 slots 30–33, the band's own fitness/fatigue model (spec-hrv-vo2-load.md §4.3): training
     * stress balance or "form" (signed: fitness minus fatigue), chronic load or fitness, acute load
     * or fatigue, and training stress score. Not yet seen on hardware.
     */
    val tsb: Int? = null,
    val ctl: Int? = null,
    val atl: Int? = null,
    val tss: Int? = null,
) {
    val standingHours: Int? get() = standingMask?.let(Integer::bitCount)
}

public enum class ManualKind { HEART_RATE, SPO2, STRESS, TEMPERATURE, BLOOD_PRESSURE }

/**
 * One on-demand reading. [value] is bpm, %, the stress score, skin temperature in hundredths of a
 * degree, or systolic mmHg; [value2] is body temperature (hundredths) or diastolic.
 */
public data class ManualSample(val time: Long, val kind: ManualKind, val value: Int, val value2: Int? = null)

/**
 * A parse result plus anything worth logging (never personal data, only shapes and counts).
 * [census] is one short info line: which fields the band marked valid, packet counts and the like.
 */
public data class Parsed<T>(val value: T, val notes: List<String> = emptyList(), val census: String? = null)

/** "14 21 23" or "-" for the census lines. */
internal fun List<Int>.ids(): String = if (isEmpty()) "-" else joinToString(" ")

public object DailyDetailsParser {
    private val HEADER = intArrayOf(0, 4, 4, 5, 6)
    private val SIZE = intArrayOf(2, 1, 1, 2, 1, 1, 2, 1, 1, 2, 2)
    private val MIN_VERSION = intArrayOf(2, 2, 2, 2, 2, 2, 2, 3, 3, 4, 4)
    private const val MAX_RECORDS = 1440

    public fun supports(version: Int): Boolean = version in 1..4

    public fun parse(file: ActivityFile): Parsed<List<MinuteSample>>? {
        val v = file.id.version
        if (!supports(v)) return null
        val p = file.payload
        val headerSize = HEADER[v]
        if (p.size < headerSize) return null
        // One per group; older versions have fewer, and the missing ones read as absent.
        val nibbles = IntArray(maxOf(headerSize * 2, SIZE.size)) { i ->
            if (i < headerSize * 2) (Bytes.u8(p, i / 2) shr if (i % 2 == 0) 4 else 0) and 0xF else 0
        }
        val r = Reader(p, headerSize)
        val start = file.id.timestamp / 60 * 60
        val out = ArrayList<MinuteSample>()
        var notes = emptyList<String>()
        while (r.remaining > 0 && out.size < MAX_RECORDS) {
            val mark = r.pos
            try {
                val minute = if (v == 1) recordV1(r, nibbles, start + 60L * out.size) else record(r, nibbles, v, start + 60L * out.size)
                if (r.pos == mark) {
                    notes = listOf("details v$v: no groups present, ${r.remaining} bytes left")
                    break
                }
                out += minute
            } catch (_: IndexOutOfBoundsException) {
                notes = listOf("details v$v: ${p.size - mark} trailing bytes after ${out.size} records")
                break
            }
        }
        return Parsed(out, notes)
    }

    private fun record(r: Reader, nib: IntArray, v: Int, time: Long): MinuteSample {
        var s = MinuteSample(time)
        var abnormal = false
        for (g in SIZE.indices) {
            val n = nib[g]
            val present = n and 8 != 0 && v >= MIN_VERSION[g]
            if (present) {
                val raw = if (SIZE[g] == 2) r.u16() else r.u8()
                val a = n and 4 != 0
                val b = n and 2 != 0
                val c = n and 1 != 0
                s = when (g) {
                    // Bit 15 (flag A) is unused up to v4; v5, which we don't read, uses it for "in daylight".
                    0 -> {
                        abnormal = b && (raw shr 14 and 1) == 1
                        s.copy(abnormalHr = if (b) abnormal else null, steps = if (c) raw and 0x3FFF else null)
                    }
                    1 -> s.copy(activityType = (raw shr 6).takeIf { a }, activeKcal = (raw and 0x3F).takeIf { b })
                    2 -> s.copy(intensity = (raw shr 5).takeIf { a && v >= 3 }, sportType = (raw and 0x1F).takeIf { b })
                    3 -> s.copy(distanceM = raw.takeIf { a })
                    4 -> s.copy(heartRate = raw.takeIf { a && it != 0 && it != 255 })
                    5 -> s.copy(bodyEnergy = raw.takeIf { a && it in 1..100 })
                    6 -> s.copy(
                        totalKcal = (raw shr 10).takeIf { a },
                        energyState = (raw shr 8 and 3).takeIf { b },
                        energyChange = signMagnitude(raw and 0xFF, 7).takeIf { c },
                    )
                    7 -> s.copy(spo2 = raw.takeIf { a && it in 1..100 })
                    8 -> s.copy(stress = raw.takeIf { a && it in 1..100 })
                    9 -> s.copy(light = raw.takeIf { a })
                    else -> s.copy(bodyMomentum = raw.takeIf { a })
                }
            }
            if (g == 8 && abnormal) s = s.copy(hrBeforeAbnormal = r.u8().takeIf { it != 0 })
        }
        return s
    }

    private fun recordV1(r: Reader, nib: IntArray, time: Long): MinuteSample {
        var s = MinuteSample(time)
        var abnormal = false
        for (g in 0..7) {
            val n = nib[g]
            if (n and 8 == 0) continue
            val a = n and 4 != 0
            val b = n and 2 != 0
            val c = n and 1 != 0
            if (g == 7) {
                if (a && abnormal) s = s.copy(hrBeforeAbnormal = r.u8().takeIf { it != 0 })
                continue
            }
            val raw = if (SIZE[g] == 2) r.u16() else r.u8()
            s = when (g) {
                0 -> {
                    abnormal = b && (raw shr 14 and 1) == 1
                    s.copy(abnormalHr = if (b) abnormal else null, steps = if (c) raw and 0x3FFF else null)
                }
                1 -> s.copy(activityType = (raw shr 4).takeIf { a }, activeKcal = (raw and 0xF).takeIf { b })
                2 -> s.copy(sportType = (raw and 0x1F).takeIf { b })
                3 -> s.copy(distanceM = raw.takeIf { a })
                4 -> s.copy(heartRate = raw.takeIf { a && it != 0 && it != 255 })
                5 -> s.copy(bodyEnergy = raw.takeIf { a && it in 1..100 })
                else -> s.copy(energyState = (raw shr 11 and 3).takeIf { b }, energyChange = signMagnitude(raw and 0x7FF, 10).takeIf { c })
            }
        }
        return s
    }

    /** Bit [signBit] set = positive, the bits below it are the magnitude. */
    private fun signMagnitude(raw: Int, signBit: Int): Int {
        val magnitude = raw and ((1 shl signBit) - 1)
        return if (raw shr signBit and 1 == 1) magnitude else -magnitude
    }
}

public object DailySummaryParser {
    private val HEADER = intArrayOf(0, 2, 2, 3, 3, 4, 5)
    private val SLOTS_BY_VERSION = intArrayOf(0, 13, 15, 21, 24, 30, 34)
    private val CENSUS_SLOTS = listOf(14, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 33)
    private val SLOT_SIZE = intArrayOf(4, 2, 1, 1, 1, 4, 1, 4, 1, 1, 1, 1, 3, 2, 2, 1, 1, 4, 1, 4, 1, 2, 2, 1, 1, 1, 1, 2, 1, 1, 2, 2, 2, 2)

    public fun supports(version: Int): Boolean = version in 1..6

    public fun parse(file: ActivityFile): Parsed<DailySummary>? {
        val v = file.id.version
        if (!supports(v)) return null
        val p = file.payload
        val headerSize = HEADER[v]
        if (p.size < headerSize) return null
        val r = Reader(p, headerSize)
        val values = arrayOfNulls<Long>(SLOTS_BY_VERSION[v])
        var decoded = 0
        for (i in values.indices) {
            val size = SLOT_SIZE[i]
            if (r.remaining < size) break
            val raw = r.uint(size)
            if (Bytes.u8(p, i / 8) shr (7 - i % 8) and 1 == 1) values[i] = raw
            decoded++
        }
        val notes = buildList {
            if (decoded < values.size) add("summary v$v: only $decoded of ${values.size} slots present")
            if (r.remaining > 0) add("summary v$v: ${r.remaining} extra bytes")
        }
        fun int(i: Int) = values.getOrNull(i)?.toInt()
        fun reading(i: Int) = int(i)?.takeIf { it in 1..254 }
        fun pct(i: Int) = int(i)?.takeIf { it in 1..100 }
        fun time(i: Int) = values.getOrNull(i)?.takeIf { it > 0 }
        // Census of the training slots (spec-hrv-vo2-load.md §8.2): validity only, never values.
        val watched = CENSUS_SLOTS.filter { it < values.size }
        val census = "summary v$v census: valid ${watched.filter { it < decoded && values[it] != null }.ids()}; " +
            "invalid ${watched.filter { it < decoded && values[it] == null }.ids()}" +
            watched.filter { it >= decoded }.let { if (it.isEmpty()) "" else "; absent ${it.ids()}" }
        return Parsed(
            DailySummary(
                time = file.id.timestamp,
                zoneOffsetSeconds = file.id.zoneOffsetSeconds,
                steps = values.getOrNull(0),
                activeKcal = int(1),
                currentHr = reading(2),
                restingHr = reading(3),
                maxHr = reading(4),
                maxHrTime = time(5),
                minHr = reading(6),
                minHrTime = time(7),
                avgHr = reading(8),
                avgStress = pct(9),
                maxStress = pct(10),
                minStress = pct(11),
                standingMask = int(12),
                totalKcal = int(13),
                recoveryHours = int(14),
                currentSpo2 = pct(15),
                maxSpo2 = pct(16),
                maxSpo2Time = time(17),
                minSpo2 = pct(18),
                minSpo2Time = time(19),
                avgSpo2 = pct(20),
                trainingLoadDay = int(21),
                trainingLoadWeek = int(22),
                // 0 is "unknown": keep it null.
                trainingLoadLevel = int(23)?.takeIf { it in 1..4 },
                vitalityLow = int(24),
                vitalityMedium = int(25),
                vitalityHigh = int(26),
                vitalityTotal = int(27),
                vitalitySuggestedType = int(28),
                vitalitySuggestedMin = int(29),
                tsb = values.getOrNull(30)?.toInt()?.toShort()?.toInt(),
                ctl = int(31),
                atl = int(32),
                tss = int(33),
            ),
            notes,
            census,
        )
    }
}

public object ManualSamplesParser {
    public fun supports(version: Int): Boolean = version in 1..2

    public fun parse(file: ActivityFile): Parsed<List<ManualSample>>? {
        val v = file.id.version
        if (!supports(v)) return null
        val p = file.payload
        val r = Reader(p, if (v == 1) 1 else 0)
        val out = ArrayList<ManualSample>()
        var skipped = 0
        while (r.remaining >= 5) {
            val time = r.u32()
            val tag = r.u8()
            val type = if (v == 1) tag else tag and 0xF
            val length = if (v == 1) {
                when (type) { 1, 2, 3 -> 1; 4 -> 4; 5 -> 6; else -> break }
            } else {
                tag shr 4
            }
            if (length > r.remaining) break
            val at = r.pos
            r.skip(length)
            val sample = decode(time, type, p, at, length)
            if (sample != null) out += sample else skipped++
        }
        val notes = if (skipped > 0) listOf("manual v$v: $skipped empty or unknown readings skipped") else emptyList()
        return Parsed(out, notes)
    }

    private fun decode(time: Long, type: Int, b: ByteArray, at: Int, length: Int): ManualSample? {
        fun small() = when (length) { 1 -> Bytes.u8(b, at); 2 -> Bytes.u16(b, at); else -> 0 }
        return when (type) {
            1 -> small().takeIf { it in 1..254 }?.let { ManualSample(time, ManualKind.HEART_RATE, it) }
            2 -> small().takeIf { it in 1..100 }?.let { ManualSample(time, ManualKind.SPO2, it) }
            3 -> small().takeIf { it in 1..100 }?.let { ManualSample(time, ManualKind.STRESS, it) }
            4 -> if (length < 4) {
                null
            } else {
                val skin = Bytes.u16(b, at)
                val body = Bytes.u16(b, at + 2)
                if (skin == 0 && body == 0) null else ManualSample(time, ManualKind.TEMPERATURE, skin, body.takeIf { it != 0 })
            }
            5 -> if (length < 4) null else ManualSample(time, ManualKind.BLOOD_PRESSURE, Bytes.u16(b, at), Bytes.u16(b, at + 2))
            else -> null
        }
    }
}
