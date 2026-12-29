package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter

/**
 * Commands for pulling activity files off the band (type 8). See docs/protocol/spec-activity-sync.md §4.
 * The band answers 8/1 and 8/2 with packed ID lists; files then stream on channel 5.
 */
public object ActivitySync {
    public const val TYPE: Int = 8
    public const val SUB_TODAY: Int = 1
    public const val SUB_PAST: Int = 2
    public const val SUB_REQUEST: Int = 3
    public const val SUB_ACK: Int = 5
    public const val SUB_REALTIME_START: Int = 45
    public const val SUB_REALTIME_STOP: Int = 46
    public const val SUB_REALTIME: Int = 47
    internal const val F_HEALTH = 10

    /** 8/1: today's files. [background] marks an automatic sync. */
    public fun todayIds(background: Boolean): ByteArray = health(SUB_TODAY, ProtoWriter().message(5, ProtoWriter().uint(1, if (background) 1 else 0)))

    /** 8/2: files from earlier days. */
    public fun pastIds(): ByteArray = ProtoWriter().uint(1, TYPE).uint(2, SUB_PAST).toByteArray()

    /** 8/3: send me these files (one at a time works best). */
    public fun request(ids: List<ActivityFileId>): ByteArray =
        health(SUB_REQUEST, ProtoWriter().bytes(2, ids.fold(ByteArray(0)) { acc, id -> acc + id.toBytes() }))

    /** 8/5: this file is stored; the band may drop it. */
    public fun ack(id: ActivityFileId): ByteArray = health(SUB_ACK, ProtoWriter().bytes(3, id.toBytes()))

    /** 8/45 or 8/46: start or stop the live steps/HR stream. */
    public fun realtime(start: Boolean): ByteArray =
        ProtoWriter().uint(1, TYPE).uint(2, if (start) SUB_REALTIME_START else SUB_REALTIME_STOP).toByteArray()

    internal fun health(subtype: Int, body: ProtoWriter) = ProtoWriter().uint(1, TYPE).uint(2, subtype).message(F_HEALTH, body).toByteArray()

    /**
     * The IDs in an 8/1 or 8/2 reply: a packed list in Health.2, or a single ID in Health.3. Returns
     * null when the list is malformed (not a multiple of 7 bytes). All-zero IDs are dropped.
     */
    internal fun parseIds(cmd: ProtoMessage): List<ActivityFileId>? {
        val health = cmd.message(F_HEALTH) ?: return emptyList()
        val packed = health.bytes(2) ?: health.bytes(3)?.takeIf { it.size == ActivityFileId.SIZE } ?: return emptyList()
        if (packed.size % ActivityFileId.SIZE != 0) return null
        return ActivityFileId.parseList(packed).filterNot { it.timestamp == 0L && it.version == 0 }.distinct()
    }

    internal fun parseRealtime(cmd: ProtoMessage): RealtimeStats? {
        val s = cmd.message(F_HEALTH)?.message(39) ?: return null
        return RealtimeStats(steps = s.int(1), calories = s.int(2), heartRate = s.int(4)?.takeIf { it > 10 }, standingHours = s.int(6))
    }
}

/** One 8/47 update. [heartRate] is null while the band is still measuring. */
public data class RealtimeStats(val steps: Int?, val calories: Int?, val heartRate: Int?, val standingHours: Int?)

/**
 * Joins decrypted channel-5 chunks (`total u16, index u16 (1-based), data`) into whole files and
 * checks their CRC. Strict about order: anything out of sequence drops the partial file.
 */
public class ActivityFileAssembler {
    public sealed interface Result {
        public data class Progress(val index: Int, val total: Int) : Result
        public class Complete(public val file: ActivityFile) : Result
        public data class Error(val reason: String) : Result
    }

    private var total = 0
    private var last = 0
    private var parts = ArrayList<ByteArray>()

    public fun reset() {
        total = 0
        last = 0
        parts = ArrayList()
    }

    public fun feed(chunk: ByteArray): Result {
        if (chunk.size < 4) return Result.Error("chunk of ${chunk.size} bytes").also { reset() }
        val total = Bytes.u16(chunk, 0)
        val index = Bytes.u16(chunk, 2)
        if (index == 1) {
            reset()
            this.total = total
        } else if (this.total == 0 || total != this.total || index != last + 1 || index > total) {
            val why = "chunk $index/$total after $last/${this.total}"
            reset()
            return Result.Error(why)
        }
        if (total == 0 || index > total) return Result.Error("chunk $index/$total").also { reset() }
        last = index
        parts += chunk.copyOfRange(4, chunk.size)
        if (index < total) return Result.Progress(index, total)
        val bytes = ByteArray(parts.sumOf { it.size })
        var at = 0
        for (p in parts) {
            p.copyInto(bytes, at)
            at += p.size
        }
        reset()
        if (bytes.size < ActivityFile.SIZE_PREFIX + 4) return Result.Error("file of ${bytes.size} bytes")
        if (!ActivityFile.checkCrc(bytes)) return Result.Error("bad CRC on ${bytes.size}-byte file")
        return Result.Complete(ActivityFile.parse(bytes))
    }
}
