package club.touchtech.openmemeband.protocol.activity

/** Sleep stages as Health Connect knows them. */
public enum class SleepStage { AWAKE, LIGHT, DEEP, REM, SLEEPING, OUT_OF_BED }

public data class SleepSegment(val start: Long, val end: Long, val stage: SleepStage)

/**
 * The band's own HRV summary of a sleep (all-day sleep v6, docs/protocol/spec-activity-sleep-workouts.md
 * §2.4). How the band works it out isn't known, so it isn't RMSSD; the unit is probably ms. Each value
 * is null when the band marked it invalid.
 */
public data class BandHrv(
    val average: Int? = null,
    val standardDeviation: Int? = null,
    val median: Int? = null,
    val lowerPercentile: Int? = null,
    val upperPercentile: Int? = null,
    val middlePercentile: Int? = null,
    /** When the band worked the summary out, Unix seconds. */
    val time: Long? = null,
    val max: Int? = null,
    val min: Int? = null,
    /** The band's usual range for this person. */
    val baselineMax: Int? = null,
    val baselineMin: Int? = null,
)

/**
 * One sleep, from a night-sleep, nap or all-day sleep file. [source] is the file subtype
 * (3 night, 2 nap, 8 all-day): a night file wins over an all-day file covering the same time.
 */
public data class SleepSession(
    val start: Long,
    val end: Long,
    val zoneOffsetSeconds: Int,
    val source: Int,
    val nap: Boolean,
    val segments: List<SleepSegment>,
    val score: Int? = null,
    val deepMin: Int? = null,
    val lightMin: Int? = null,
    val remMin: Int? = null,
    val awakeMin: Int? = null,
    val avgHr: Int? = null,
    val avgSpo2: Int? = null,
    /** All-day sleep v4+: how well you breathed during the sleep, 40–100. */
    val breathingQuality: Int? = null,
    /** All-day sleep v5+: the share of the time in bed spent asleep, %. */
    val efficiencyPct: Int? = null,
    /** All-day sleep v5+: how long it took to fall asleep, seconds. */
    val fallAsleepSec: Int? = null,
    /** All-day sleep v5+: time in bed, seconds. */
    val inBedSec: Int? = null,
    /** All-day sleep v5+: when you got into and out of bed, Unix seconds. */
    val bedTime: Long? = null,
    val outOfBedTime: Long? = null,
    /** All-day sleep v6: the band's HRV summary. */
    val bandHrv: BandHrv? = null,
) {
    /** Minutes in each stage, from the segments when the report didn't say. */
    public fun minutes(stage: SleepStage): Int = segments.filter { it.stage == stage }.sumOf { (it.end - it.start).toInt() } / 60
}

/**
 * Beat-to-beat (RR) intervals from the all-day sleep file's 0x01 packets, one entry per beat, oldest
 * first. Only beats that could be placed in time are included.
 */
public class RrIntervals(
    /** When each beat ended (its interval's end), Unix milliseconds. */
    public val timesMs: LongArray,
    /** Each beat's interval in milliseconds (the band sends 10 ms units). */
    public val intervalsMs: IntArray,
) {
    init {
        require(timesMs.size == intervalsMs.size)
    }

    public val size: Int get() = intervalsMs.size
}

private typealias Packet = Triple<Int, Long, ByteArray>

/** Sleep files: docs/protocol/spec-activity-sleep-workouts.md §2. */
public object SleepParsers {
    public const val SUB_NAP: Int = 2
    public const val SUB_NIGHT: Int = 3
    public const val SUB_ALL_DAY: Int = 8

    /** Whether [parse] reads this subtype and version: night v1–2, nap v2, all-day (8) v1–6. */
    public fun supports(subtype: Int, version: Int): Boolean = when (subtype) {
        SUB_NIGHT -> version in 1..2
        SUB_NAP -> version == 2
        SUB_ALL_DAY -> version in 1..6
        else -> false
    }

    public fun parse(file: ActivityFile): Parsed<List<SleepSession>>? = when (file.id.subtype) {
        SUB_NIGHT -> night(file)
        SUB_NAP -> nap(file)
        SUB_ALL_DAY -> allDay(file)
        else -> null
    }

    // --- night sleep (subtype 3, v1 and v2) ---

    private val NIGHT_FIELDS = intArrayOf(1, 1, 1, 1, 1, 2, 4, 4, 1, 1, 1, 2, 2, 2, 2, 1)

    private fun night(file: ActivityFile): Parsed<List<SleepSession>>? {
        val v = file.id.version
        if (v !in 1..2) return null
        val p = file.payload
        val count = if (v == 2) 16 else 15
        val headerSize = 2 + (0 until count).sumOf { NIGHT_FIELDS[it] }
        if (p.size < headerSize) return Parsed(emptyList(), listOf("night sleep v$v: ${p.size} bytes, header needs $headerSize"))
        val r = Reader(p)
        val validity = r.bytes(2)
        val values = LongArray(count)
        val valid = BooleanArray(count)
        for (i in 0 until count) {
            values[i] = when (NIGHT_FIELDS[i]) {
                1 -> r.u8().toLong()
                2 -> r.u16().toLong()
                else -> r.u32()
            }
            valid[i] = bit(validity, i)
        }
        val records = stateRecords(r)
        fun v(i: Int) = if (i < count && valid[i]) values[i] else null
        val bed = v(6)?.takeIf { it > 0 } ?: records.firstOrNull()?.first ?: return Parsed(emptyList(), listOf("night sleep without times"))
        val wake = v(7)?.takeIf { it > bed } ?: records.lastOrNull()?.first ?: return Parsed(emptyList(), listOf("night sleep without an end"))
        // A sleep that doesn't end after it starts has no length: storing it could replace a real one.
        if (wake <= bed) return Parsed(emptyList(), listOf("night sleep ends at or before its start"))
        val segments = segments(records, bed, wake, ::nightStage)
        val deepMin = v(11)?.toInt()
        val lightMin = v(12)?.toInt()
        val remMin = v(13)?.toInt()
        val awakeMin = v(14)?.toInt()
        val stagedAsleep = listOfNotNull(deepMin, lightMin, remMin).takeIf { it.isNotEmpty() }?.sum()
            ?: segments.filter { it.stage != SleepStage.AWAKE && it.stage != SleepStage.OUT_OF_BED }
                .takeIf { it.isNotEmpty() }
                ?.sumOf { (it.end - it.start).toInt() }
                ?.div(60)
        val asleepMin = stagedAsleep ?: ((wake - bed) / 60).toInt()
        val session = SleepSession(
            start = bed,
            end = wake,
            zoneOffsetSeconds = file.id.zoneOffsetSeconds,
            source = SUB_NIGHT,
            nap = SleepDays.isNap(false, asleepMin),
            segments = segments,
            score = (v(15) ?: v(0))?.toInt()?.takeIf { it in 1..100 },
            deepMin = deepMin,
            lightMin = lightMin,
            remMin = remMin,
            awakeMin = awakeMin,
        )
        val notes = buildList {
            val asleep = v(5)?.toInt()
            val staged = session.minutes(SleepStage.DEEP) + session.minutes(SleepStage.LIGHT) + session.minutes(SleepStage.REM)
            if (asleep != null && segments.isNotEmpty() && kotlin.math.abs(asleep - staged) > 5) add("night sleep: report says $asleep min asleep, stages add up to $staged")
        }
        return Parsed(listOf(session), notes)
    }

    // --- nap (subtype 2, v2) ---

    private fun nap(file: ActivityFile): Parsed<List<SleepSession>>? {
        if (file.id.version != 2) return null
        val p = file.payload
        if (p.size < 3) return Parsed(emptyList(), listOf("nap v2: ${p.size} bytes, header needs 3"))
        val r = Reader(p)
        r.skip(1)
        val minutes = r.u16()
        val records = stateRecords(r)
        if (records.size < 2) return Parsed(emptyList(), listOf("nap without stage records ($minutes min)"))
        val start = records.first().first
        val end = records.last().first
        if (end <= start) return Parsed(emptyList(), listOf("nap without length ($minutes min)"))
        return Parsed(
            listOf(SleepSession(start, end, file.id.zoneOffsetSeconds, SUB_NAP, nap = true, segments = segments(records, start, end, ::nightStage))),
        )
    }

    private fun stateRecords(r: Reader): List<Pair<Long, Int>> {
        val out = ArrayList<Pair<Long, Int>>()
        while (r.remaining >= 5) out += r.u32() to r.u8()
        return out.sortedBy { it.first }
    }

    internal fun nightStage(code: Int): SleepStage = when (code) {
        0 -> SleepStage.OUT_OF_BED
        2 -> SleepStage.DEEP
        3 -> SleepStage.LIGHT
        4 -> SleepStage.REM
        5 -> SleepStage.AWAKE
        else -> SleepStage.SLEEPING
    }

    /** Each record but the last starts a segment that runs to the next one; the last is only an end marker. */
    private fun segments(records: List<Pair<Long, Int>>, start: Long, end: Long, stage: (Int) -> SleepStage): List<SleepSegment> {
        val raw = records.zipWithNext { a, b -> SleepSegment(a.first.coerceIn(start, end), b.first.coerceIn(start, end), stage(a.second)) }
        return merge(raw)
    }

    private fun merge(raw: List<SleepSegment>): List<SleepSegment> {
        val out = ArrayList<SleepSegment>()
        for (s in raw) {
            if (s.end <= s.start) continue
            val last = out.lastOrNull()
            if (last != null && last.stage == s.stage && last.end == s.start) out[out.size - 1] = last.copy(end = s.end) else out += s
        }
        return out
    }

    // --- all-day sleep (subtype 8) ---

    private val MAGIC = byteArrayOf(0xFB.toByte(), 0xFA.toByte(), 0xFC.toByte(), 0xFF.toByte())

    /**
     * The parts of an all-day sleep file the parsers use; [packets] are the sleep-algorithm packets
     * (§2.5). [bed] and [wake] are null when the band marked them invalid.
     */
    private class AllDay(
        val finished: Int,
        val bed: Long?,
        val wake: Long?,
        val header: AllDayHeader,
        val series: List<Series>?,
        val packets: List<Packet>,
        val notes: List<String>,
    )

    /** The all-day file's header fields after bed and wake-up time (v4+), each null when invalid or absent. */
    private class AllDayHeader(
        val quality: Int? = null,
        val efficiency: Int? = null,
        val fallAsleep: Int? = null,
        val inBed: Int? = null,
        val goBed: Long? = null,
        val leaveBed: Long? = null,
        val hrv: BandHrv? = null,
    )

    /**
     * Reads the header fields after the wake-up time. Validity bits (§1.3): bed 0, wake 1, quality 2,
     * the five v5 fields 3–7, the eleven v6 HRV summary fields 8–18. A field takes its bytes even
     * when its bit is clear.
     */
    private fun readHeader(r: Reader, validity: ByteArray, v: Int): AllDayHeader {
        fun valid(i: Int) = bit(validity, i)
        val quality = if (v >= 4) r.u8().takeIf { valid(2) && it in 40..100 } else null
        if (v < 5) return AllDayHeader(quality)
        val efficiency = r.u8().takeIf { valid(3) && it in 1..100 }
        val fallAsleep = r.u32().takeIf { valid(4) && it < 86_400 }?.toInt()
        val inBed = r.u32().takeIf { valid(5) && it in 1 until 86_400 }?.toInt()
        val goBed = r.u32().takeIf { valid(6) && it > 0 }
        val leaveBed = r.u32().takeIf { valid(7) && it > 0 }
        val hrv = if (v >= 6) {
            fun value(i: Int, min: Int = 1) = r.u16().takeIf { valid(i) && it in min..0xFFFE }
            val average = value(8)
            // A spread of 0 is real (every observation equal); a 0 average or bound is not.
            val sd = value(9, min = 0)
            val median = value(10)
            val lower = value(11)
            val upper = value(12)
            val middle = value(13)
            val time = r.u32().takeIf { valid(14) && it > 0 }
            val max = value(15)
            val min = value(16)
            val baseMax = value(17)
            val baseMin = value(18)
            BandHrv(average, sd, median, lower, upper, middle, time, max, min, baseMax, baseMin).takeIf { it != BandHrv() }
        } else {
            null
        }
        return AllDayHeader(quality, efficiency, fallAsleep, inBed, goBed, leaveBed, hrv)
    }

    /** Validity, finished flag, bed and wake-up time, then the v4+ header fields (§2.4). */
    private fun allDayHeaderSize(v: Int): Int {
        val validity = when { v >= 6 -> 3; v >= 5 -> 2; else -> 1 }
        return validity + 9 + (if (v >= 4) 1 else 0) + (if (v >= 5) 17 else 0) + (if (v >= 6) 24 else 0)
    }

    /** Null for a version we don't read or a file too short for its fixed header. */
    private fun readAllDay(file: ActivityFile): AllDay? {
        val v = file.id.version
        if (v !in 1..6) return null
        val p = file.payload
        if (p.size < allDayHeaderSize(v)) return null
        val validitySize = when { v >= 6 -> 3; v >= 5 -> 2; else -> 1 }
        val validity = p.copyOfRange(0, validitySize)
        val r = Reader(p, validitySize)
        // The finished flag has no validity bit in any version; bit 0 is the bed time, bit 1 the
        // wake-up time. Both take their bytes even when their bit is clear.
        val finished = r.u8()
        val bed = r.u32().takeIf { bit(validity, 0) && it > 0 }
        val wake = r.u32().takeIf { bit(validity, 1) && it > 0 }
        val header = readHeader(r, validity, v)
        val seriesStart = r.pos
        val notes = ArrayList<String>()

        // The series flags follow the header fields' bits: bed and wake (bits 0–1), + quality from v4,
        // + five v5 header fields, + eleven v6 HRV summary fields (v5 confirmed on a Band 10). In case
        // a firmware differs, a later bit is tried when the series don't line up with the packets.
        val base = when { v >= 6 -> 19; v >= 5 -> 8; v >= 4 -> 3; else -> 2 }
        val candidates = (listOf(base, base + 1) + (base + 2..base + 7)).distinct()
        var series: List<Series>? = null
        var packetsAt = -1
        for (k in candidates) {
            val attempt = readSeries(p, seriesStart, validity, k, v) ?: continue
            series = attempt.first
            packetsAt = attempt.second
            if (k != base) notes += "all-day sleep v$v: series flags at bit $k"
            break
        }
        if (series == null) {
            notes += "all-day sleep v$v: series layout not recognised"
            packetsAt = indexOf(p, MAGIC, seriesStart)
        }
        val packets = if (packetsAt >= 0) packets(p, packetsAt) else emptyList()
        return AllDay(finished, bed, wake, header, series, packets, notes)
    }

    private fun allDay(file: ActivityFile): Parsed<List<SleepSession>>? {
        val v = file.id.version
        if (v !in 1..6) return null
        val d = readAllDay(file)
            ?: return Parsed(emptyList(), listOf("all-day sleep v$v: ${file.payload.size} bytes, header needs ${allDayHeaderSize(v)}"))
        val series = d.series
        val notes = d.notes
        val finished = d.finished
        val bed = d.bed
        val wake = d.wake
        val hr = series?.firstOrNull { it.kind == 0 }?.values?.filter { it in 25..230 }
        val spo2 = series?.firstOrNull { it.kind == 1 }?.values?.filter { it in 50..100 }
        val avgHr = hr?.takeIf { it.isNotEmpty() }?.average()?.toInt()
        val avgSpo2 = spo2?.takeIf { it.isNotEmpty() }?.average()?.toInt()

        val sessions = ArrayList<SleepSession>()
        val all = d.packets
        if (all.isNotEmpty()) {
            all.forEach { (type, ts, payload) ->
                if (type != 0x11) return@forEach
                var t = ts
                val segs = ArrayList<SleepSegment>()
                var i = 0
                while (i + 1 < payload.size) {
                    val e = ((payload[i].toInt() and 0xFF) shl 8) or (payload[i + 1].toInt() and 0xFF)
                    val minutes = e and 0xFFF
                    val stage = when (e ushr 12) {
                        0 -> SleepStage.AWAKE
                        1 -> SleepStage.LIGHT
                        2 -> SleepStage.DEEP
                        3 -> SleepStage.REM
                        else -> SleepStage.OUT_OF_BED
                    }
                    segs += SleepSegment(t, t + minutes * 60L, stage)
                    t += minutes * 60L
                    i += 2
                }
                val merged = merge(segs).dropWhile { it.stage == SleepStage.OUT_OF_BED }.dropLastWhile { it.stage == SleepStage.OUT_OF_BED }
                if (merged.isEmpty()) return@forEach
                val start = merged.first().start
                val end = merged.last().end
                val deep = merged.minutesOf(SleepStage.DEEP)
                val light = merged.minutesOf(SleepStage.LIGHT)
                val rem = merged.minutesOf(SleepStage.REM)
                val awake = merged.minutesOf(SleepStage.AWAKE)
                val nap = SleepDays.isNap(false, deep + light + rem)
                sessions += SleepSession(
                    start, end, file.id.zoneOffsetSeconds, SUB_ALL_DAY, nap, merged,
                    deepMin = deep, lightMin = light,
                    remMin = rem, awakeMin = awake,
                    avgHr = avgHr, avgSpo2 = avgSpo2,
                )
            }
        }
        // Without stage packets, the bed–wake window is the sleep, but only when the band marked both valid.
        if (sessions.isEmpty() && finished == 1 && bed != null && wake != null && wake > bed && wake - bed < 20 * 3600) {
            val nap = SleepDays.isNap(false, ((wake - bed) / 60).toInt())
            sessions += SleepSession(bed, wake, file.id.zoneOffsetSeconds, SUB_ALL_DAY, nap = nap, segments = emptyList(), avgHr = avgHr, avgSpo2 = avgSpo2)
        }
        withHeader(sessions, d)
        return Parsed(sessions, notes, census(v, all))
    }

    /**
     * The header describes one sleep: the session that overlaps its bed–wake window most, or the
     * longest one when the window is missing or invalid. When the window is valid but no session
     * overlaps it, the header describes a sleep that isn't in the packets, so no session gets it.
     */
    private fun withHeader(sessions: MutableList<SleepSession>, d: AllDay) {
        val h = d.header
        if (sessions.isEmpty() || listOf(h.quality, h.efficiency, h.fallAsleep, h.inBed, h.goBed, h.leaveBed, h.hrv).all { it == null }) return
        val bed = d.bed
        val wake = d.wake
        val best = if (bed != null && wake != null && wake > bed) {
            fun overlap(s: SleepSession) = minOf(s.end, wake) - maxOf(s.start, bed)
            sessions.indices.filter { overlap(sessions[it]) > 0 }
                .maxWithOrNull(compareBy<Int>({ overlap(sessions[it]) }, { sessions[it].end - sessions[it].start })) ?: return
        } else {
            sessions.indices.maxBy { sessions[it].end - sessions[it].start }
        }
        sessions[best] = sessions[best].copy(
            breathingQuality = h.quality,
            efficiencyPct = h.efficiency,
            fallAsleepSec = h.fallAsleep,
            inBedSec = h.inBed,
            bedTime = h.goBed,
            outOfBedTime = h.leaveBed,
            bandHrv = h.hrv,
        )
    }

    /**
     * Packet counts per type and, for RR packets (0x01: one u8 per beat, 10 ms units), the number of
     * beats and their summed length in minutes. No intervals or other values (spec-hrv-vo2-load.md §8.2).
     */
    private fun census(v: Int, packets: List<Packet>): String {
        val counts = packets.groupingBy { it.first }.eachCount().toSortedMap()
        val rr = packets.filter { it.first == 0x01 }.map { it.third }
        val beats = rr.sumOf { it.size }
        val minutes = rr.sumOf { b -> b.sumOf { it.toLong() and 0xFF } } * 10 / 60_000
        val types = if (counts.isEmpty()) "none" else counts.entries.joinToString(" ") { "0x%02x:%d".format(it.key, it.value) }
        return "all-day sleep v$v census: packets $types; rr ${if (rr.isEmpty()) "none" else "$beats beats, $minutes min"}"
    }

    /**
     * The RR intervals in an all-day sleep file (spec-hrv-vo2-load.md §2.1), or null for other files.
     * Each 0x01 packet holds one u8 per beat in 10 ms units; its header time (nanoseconds) marks about
     * where the group starts. Beat times come from a running clock that adds each interval, resynced
     * to the header when the two drift apart by more than [RR_RESYNC_MS], so short header jitter
     * doesn't break up a continuous run of beats. Beats before the first usable header time are dropped.
     */
    public fun rrIntervals(file: ActivityFile): RrIntervals? {
        if (file.id.subtype != SUB_ALL_DAY) return null
        val packets = readAllDay(file)?.packets ?: return null
        val rr = packets.filter { it.first == 0x01 }
        val times = LongArray(rr.sumOf { it.third.size })
        val intervals = IntArray(times.size)
        var n = 0
        var clock: Long? = null
        for ((_, ts, payload) in rr) {
            val header = epochMillis(ts)
            if (header != null && (clock == null || kotlin.math.abs(header - clock) > RR_RESYNC_MS)) clock = header
            var t = clock ?: continue
            for (b in payload) {
                val ms = (b.toInt() and 0xFF) * 10
                t += ms
                times[n] = t
                intervals[n] = ms
                n++
            }
            clock = t
        }
        return RrIntervals(times.copyOf(n), intervals.copyOf(n))
    }

    /** Header drift beyond which the running beat clock jumps to the packet time. */
    public const val RR_RESYNC_MS: Long = 30_000

    /**
     * A packet time as Unix ms. The spec says nanoseconds for RR packets; the unit is picked by size
     * (ns, µs, ms or s since 1970) so another firmware's choice still lands on the right day.
     */
    internal fun epochMillis(ts: Long): Long? = when {
        ts <= 0 -> null
        ts >= 100_000_000_000_000_000L -> ts / 1_000_000
        ts >= 100_000_000_000_000L -> ts / 1_000
        ts >= 100_000_000_000L -> ts
        ts >= 100_000_000L -> ts * 1000
        else -> null
    }

    private fun List<SleepSegment>.minutesOf(stage: SleepStage) = filter { it.stage == stage }.sumOf { (it.end - it.start).toInt() } / 60

    /** [kind]: 0 HR, 1 SpO2, 2 snore, 3 HRV. */
    private class Series(val kind: Int, val values: List<Int>)

    /** The series in file order, as (kind, bytes per value): HR, SpO2, then HRV from v6, then snore from v3. */
    private fun seriesLayout(v: Int): List<Pair<Int, Int>> = when {
        v >= 6 -> listOf(0 to 1, 1 to 1, 3 to 2, 2 to 4)
        v >= 3 -> listOf(0 to 1, 1 to 1, 2 to 4)
        else -> listOf(0 to 1, 1 to 1)
    }

    /** Reads the series whose flags start at [bit]; null if the bytes don't line up. */
    private fun readSeries(p: ByteArray, at: Int, validity: ByteArray, bit: Int, v: Int): Pair<List<Series>, Int>? {
        val layout = seriesLayout(v)
        if (bit + layout.size - 1 >= validity.size * 8) return null
        val r = Reader(p, at)
        val out = ArrayList<Series>()
        try {
            for ((i, kindSize) in layout.withIndex()) {
                val (k, size) = kindSize
                if (!bit(validity, bit + i)) continue
                val interval = r.u16()
                val count = r.u16()
                if (count > 20_000 || (count > 0 && interval !in 1..3600)) return null
                // The first sample's time (v2+) is only there when the series has samples.
                if (v >= 2 && count > 0) r.u32()
                if (count * size > r.remaining) return null
                val values = when (size) {
                    1 -> List(count) { r.u8() }
                    2 -> List(count) { r.u16() }
                    else -> List(count) { r.skip(size); 0 }
                }
                out += Series(k, values)
            }
        } catch (_: IndexOutOfBoundsException) {
            return null
        }
        val ok = r.remaining == 0 || (r.remaining >= 4 && (0 until 4).all { p[r.pos + it] == MAGIC[it] })
        return if (ok) out to r.pos else null
    }

    /** Packet types that carry no payload: their length field holds flags, not a byte count. */
    private val MARKERS = setOf(0x02, 0x03, 0x09, 0x0C, 0x0D, 0x0E, 0x0F, 0x12)

    /** Reads packets from [from], skipping to the next magic when the bytes in between don't line up. */
    private fun packets(p: ByteArray, from: Int): List<Packet> {
        val out = ArrayList<Packet>()
        var at = indexOf(p, MAGIC, from)
        while (at >= 0 && at + 17 <= p.size) {
            val headerLength = Bytes.u8(p, at + 4).coerceAtLeast(17)
            val ts = Bytes.u32(p, at + 5) or (Bytes.u32(p, at + 9) shl 32)
            val type = Bytes.u8(p, at + 14)
            val length = if (type in MARKERS) 0 else (Bytes.u8(p, at + 15) shl 8) or Bytes.u8(p, at + 16)
            val start = at + headerLength
            if (start + length > p.size) break
            out += Triple(type, ts, p.copyOfRange(start, start + length))
            val next = start + length
            at = if (next + 4 <= p.size && (0 until 4).all { p[next + it] == MAGIC[it] }) next else indexOf(p, MAGIC, next)
        }
        return out
    }

    private fun indexOf(p: ByteArray, needle: ByteArray, from: Int): Int {
        for (i in maxOf(from, 0)..p.size - needle.size) if (needle.indices.all { p[i + it] == needle[it] }) return i
        return -1
    }

    internal fun bit(bitmap: ByteArray, i: Int): Boolean = i / 8 < bitmap.size && (bitmap[i / 8].toInt() shr (7 - i % 8)) and 1 == 1
}
