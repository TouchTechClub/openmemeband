package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * World clocks, Schedule type 17 (docs/protocol/spec-worldclock-reminders.md §2). Only Xiaomi city
 * codes ("C173") go on the wire; the band knows their zones. 17/11 *adds* codes, 17/13 removes them.
 */
public object WorldClocks {
    /** Our limit; the band answers status [STATUS_FULL] when it's full. */
    public const val MAX: Int = 20
    public const val STATUS_OK: Int = 0
    public const val STATUS_FULL: Int = 2

    /** 17/10 */
    public fun listRequest(): ByteArray = schedule(SUB_LIST) {}

    /** 17/11 with only the codes being added. */
    public fun add(codes: List<String>): ByteArray = schedule(SUB_ADD) { message(F_CLOCKS, codes(codes)) }

    /** 17/13 */
    public fun remove(codes: List<String>): ByteArray = schedule(SUB_REMOVE) { message(F_CLOCKS, codes(codes)) }

    private fun codes(codes: List<String>) = ProtoWriter().apply { codes.forEach { string(1, it) } }

    internal fun parseList(schedule: ProtoMessage?): List<String> = schedule?.message(F_CLOCKS)?.strings(1).orEmpty()

    internal const val SUB_LIST = 10
    internal const val SUB_ADD = 11
    internal const val SUB_REMOVE = 13
    internal const val F_CLOCKS = 11
    internal const val F_STATUS = 13
}

/** How a reminder repeats. [OTHER] is a to-do mode set elsewhere; we keep its raw value. */
public enum class ReminderRepeat(internal val wire: Int) {
    ONCE(0),
    DAILY(1),
    WEEKLY(5),
    MONTHLY(7),
    YEARLY(8),
    OTHER(-1),
    ;

    internal companion object {
        fun of(wire: Int?): ReminderRepeat = entries.firstOrNull { it.wire == wire && it != OTHER } ?: if (wire == null) ONCE else OTHER
    }
}

/**
 * An event reminder on the band. [start] is the first time it fires. [days] is the weekday mask for
 * [ReminderRepeat.WEEKLY] in the phone's local time: bit 0 Monday … bit 6 Sunday.
 */
public data class BandReminder(
    val id: Int?,
    val start: Instant,
    val repeat: ReminderRepeat,
    val days: Int,
    val title: String,
    val rawRepeat: Int = repeat.wire,
)

/**
 * Event reminders, Schedule type 17 (spec-worldclock-reminders.md §3). Date and time are sent as
 * UTC wall-clock values, and so is the weekday mask, so it's shifted when the UTC date differs.
 */
public object Reminders {
    /** Title length limit. */
    public const val TITLE_MAX: Int = 25

    /** Used when the band doesn't say. */
    public const val DEFAULT_MAX: Int = 50

    /** 17/14 */
    public fun listRequest(): ByteArray = schedule(SUB_LIST) {}

    /** 17/15: the reply carries the band's new id, or an error code. */
    public fun create(r: BandReminder, zone: ZoneId): ByteArray = schedule(SUB_CREATE) { message(F_DETAILS, details(r, zone)) }

    /** 17/17: replaces the whole reminder. */
    public fun edit(r: BandReminder, zone: ZoneId): ByteArray = schedule(SUB_EDIT) {
        message(F_INFO, ProtoWriter().uint(1, requireNotNull(r.id) { "Editing needs the band's id" }).message(2, details(r, zone)))
    }

    /** 17/18 */
    public fun delete(ids: List<Int>): ByteArray = schedule(SUB_DELETE) { message(F_DELETE, ProtoWriter().apply { ids.forEach { uint(1, it) } }) }

    private fun details(r: BandReminder, zone: ZoneId): ProtoWriter {
        val utc = r.start.atOffset(ZoneOffset.UTC).toLocalDateTime()
        val shift = dayShift(r.start, zone)
        val mask = when (r.repeat) {
            ReminderRepeat.WEEKLY -> rotate(r.days, shift)
            ReminderRepeat.OTHER -> r.days
            // Field 4 is always filled; for other modes it's the start date's weekday.
            else -> 1 shl (utc.dayOfWeek.value - 1)
        }
        val w = ProtoWriter()
            .message(1, ProtoWriter().uint(1, utc.year).uint(2, utc.monthValue).uint(3, utc.dayOfMonth))
            .message(2, ProtoWriter().uint(1, utc.hour).uint(2, utc.minute))
            .uint(3, if (r.repeat == ReminderRepeat.OTHER) r.rawRepeat else r.repeat.wire)
        if (mask != 0) w.uint(4, mask)
        val title = r.title.trim().take(TITLE_MAX)
        if (title.isNotEmpty()) w.string(5, title)
        return w
    }

    internal fun parseList(schedule: ProtoMessage?, zone: ZoneId): Pair<List<BandReminder>, Int> {
        val list = schedule?.message(F_LIST) ?: return emptyList<BandReminder>() to DEFAULT_MAX
        val reminders = list.messages(1).mapNotNull { info ->
            val d = info.message(2) ?: return@mapNotNull null
            // To-dos share this list; they have their own screen, and editing one here would drop its to-do fields.
            if (Todos.isTodo(d)) return@mapNotNull null
            val date = d.message(1)
            val time = d.message(2)
            val start = runCatching {
                LocalDateTime.of(
                    LocalDate.of(date?.int(1) ?: return@mapNotNull null, date.int(2) ?: 1, date.int(3) ?: 1),
                    java.time.LocalTime.of((time?.int(1) ?: 0).coerceIn(0, 23), (time?.int(2) ?: 0).coerceIn(0, 59)),
                ).toInstant(ZoneOffset.UTC)
            }.getOrNull() ?: return@mapNotNull null
            val raw = d.int(3) ?: 0
            val repeat = ReminderRepeat.of(raw)
            val mask = d.int(4) ?: 0
            BandReminder(
                id = info.int(1),
                start = start,
                repeat = repeat,
                days = if (repeat == ReminderRepeat.WEEKLY) rotate(mask, -dayShift(start, zone)) else mask,
                title = d.string(5).orEmpty(),
                rawRepeat = raw,
            )
        }
        return reminders to (list.int(2)?.takeIf { it > 0 } ?: DEFAULT_MAX)
    }

    /** UTC date minus local date for [t]: -1, 0 or 1. */
    internal fun dayShift(t: Instant, zone: ZoneId): Int =
        (t.atOffset(ZoneOffset.UTC).toLocalDate().toEpochDay() - t.atZone(zone).toLocalDate().toEpochDay()).toInt()

    /** Moves each weekday bit by [by] days, wrapping Sunday to Monday. */
    internal fun rotate(mask: Int, by: Int): Int {
        val m = mask and 0x7F
        val n = Math.floorMod(by, 7)
        return ((m shl n) or (m ushr (7 - n))) and 0x7F
    }

    internal const val SUB_LIST = 14
    public const val SUB_CREATE: Int = 15
    internal const val SUB_EDIT = 17
    internal const val SUB_DELETE = 18
    internal const val F_ACK_ID = 4
    internal const val F_ERROR = 8
    private const val F_LIST = 10
    private const val F_DETAILS = 14
    private const val F_INFO = 15
    private const val F_DELETE = 17
}

private inline fun schedule(subtype: Int, body: ProtoWriter.() -> Unit): ByteArray =
    ProtoWriter().uint(1, Alarms.TYPE).uint(2, subtype).message(Alarms.F_COMMAND, ProtoWriter().apply(body)).toByteArray()
