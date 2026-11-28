package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoPatch
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * How a task's reminder repeats. [NO_TIME] is a task without a reminder time (wire 15). [OTHER] is
 * a repeat set in another app that we keep as it is (2, 3 and 4: MIUI's workday modes).
 */
public enum class TaskRepeat(internal val wire: Int) {
    ONCE(0),
    DAILY(1),
    WEEKLY(5),
    MONTHLY(7),
    YEARLY(8),
    NO_TIME(15),
    OTHER(-1),
    ;

    internal companion object {
        /** 6 is "weekly on the start date's weekday": shown and edited as weekly. */
        fun of(wire: Int): TaskRepeat =
            if (wire == WEEKLY_ON_START) WEEKLY else entries.firstOrNull { it.wire == wire && it != OTHER } ?: OTHER

        const val WEEKLY_ON_START = 6
    }
}

/**
 * What the editor changes: the text and when the band buzzes. [start] is the first ring (null with
 * [TaskRepeat.NO_TIME]); [days] is the weekday mask for [TaskRepeat.WEEKLY] in local time, bit 0 Monday.
 */
public data class TaskDraft(val title: String, val start: Instant?, val repeat: TaskRepeat, val days: Int) {
    /** A task without a time is [TaskRepeat.NO_TIME]; a timed one never is. Masks only matter for weekly and other repeats. */
    internal fun schedule(): Triple<Instant?, TaskRepeat, Int> = when {
        start == null -> Triple(null, TaskRepeat.NO_TIME, 0)
        repeat == TaskRepeat.NO_TIME -> Triple(start, TaskRepeat.ONCE, 0)
        repeat == TaskRepeat.WEEKLY || repeat == TaskRepeat.OTHER -> Triple(start, repeat, days and 0x7F)
        else -> Triple(start, repeat, 0)
    }

    /** Whether saving this over [other] would change anything on the band. */
    public fun sameAs(other: TaskDraft): Boolean = title.trim() == other.title.trim() && schedule() == other.schedule()

    // No title: task text is private.
    override fun toString(): String = "TaskDraft(repeat=$repeat, timed=${start != null})"
}

/**
 * One entry of the band's task list (17/14). On a band with the to-do capability this list
 * is "Tasks" and every entry can be ticked (spec-worldclock-reminders.md §3,
 * spec-sos-todo-cycle.md §2). [raw] is the band's details message: every edit starts from it, so
 * fields we don't show (checklist items, the source, unknown fields) stay as the band had them.
 */
public class BandTask internal constructor(
    public val id: Int,
    public val title: String,
    /** The first ring; null for a task without a reminder time, or one whose date we can't read. */
    public val start: Instant?,
    public val repeat: TaskRepeat,
    /** For [TaskRepeat.WEEKLY], the local weekday mask (bit 0 Monday); otherwise the raw mask. */
    public val days: Int,
    public val rawRepeat: Int,
    /** 0 a plain reminder, 1 MIUI Notes, 2 Mi Fitness, 3 Xiao AI. */
    public val source: Int,
    /** Field 8 as the band sent it: 1 open, 2 done, null when it's left out (read as open). */
    public val status: Int?,
    public val checklistItems: Int,
    internal val raw: ByteArray,
) {
    public val done: Boolean get() = status == Tasks.STATUS_DONE

    public val draft: TaskDraft get() = TaskDraft(title, start, repeat, days)

    /** The details carry a completion state of their own. */
    public val hasStatus: Boolean get() = status != null

    override fun equals(other: Any?): Boolean = other is BandTask && other.id == id && other.raw.contentEquals(raw)
    override fun hashCode(): Int = id * 31 + raw.contentHashCode()

    // No title: task text is private.
    override fun toString(): String = "BandTask(id=$id, repeat=$repeat, source=$source, status=$status)"
}

/**
 * The band's task list, Schedule type 17: 17/14 list, 17/15 create, 17/17 edit, 17/18 delete,
 * 17/20 tick (both ways). Dates and times go out as UTC wall-clock values, and so does the
 * weekday mask, so it's shifted when the UTC date differs (spec-worldclock-reminders.md §3.3).
 */
public object Tasks {
    /** Text limit for tasks. */
    public const val TITLE_MAX: Int = 30

    /** Text limit on bands that only have event reminders. */
    public const val REMINDER_TITLE_MAX: Int = 25

    /** Used when the band doesn't say. */
    public const val DEFAULT_MAX: Int = 50

    /** Field 7 (source) of a to-do task (0 is a plain reminder, 1 MIUI Notes, 3 Xiao AI). */
    internal const val SOURCE_MI_FITNESS = 2
    internal const val STATUS_OPEN = 1
    internal const val STATUS_DONE = 2

    /** 17/14 */
    public fun listRequest(): ByteArray = schedule(SUB_LIST) {}

    /**
     * 17/15 for a new entry. [asTask] makes it a to-do (source 2, open, stamped), for bands with
     * the to-do capability; otherwise a plain event reminder.
     */
    public fun create(draft: TaskDraft, zone: ZoneId, asTask: Boolean, stamp: Long): ByteArray = schedule(SUB_CREATE) {
        val w = ProtoWriter()
        val f = whenFields(draft, zone, stamp, TaskRepeat.ONCE.wire)
        w.bytes(1, f.date).bytes(2, f.time).uint(3, f.mode)
        if (f.mask != 0) w.uint(4, f.mask)
        val title = draft.title.trim().take(if (asTask) TITLE_MAX else REMINDER_TITLE_MAX)
        if (title.isNotEmpty()) w.string(5, title)
        if (asTask) w.uint(F_SOURCE, SOURCE_MI_FITNESS).uint(F_STATUS, STATUS_OPEN).uint(F_MODIFIED, stamp)
        message(F_DETAILS, w)
    }

    /** 17/15 with [task]'s own details, to put back a task that was just deleted, exactly as it was. */
    public fun restore(task: BandTask): ByteArray = schedule(SUB_CREATE) { bytes(F_DETAILS, task.raw) }

    /**
     * 17/17: [task] as the band has it, with only what [draft] changes. The text is replaced when it
     * changed (dropping MIUI's "text was cut" flag), the date, time, repeat and days only when the
     * schedule changed. Done state, source, checklist items and unknown fields stay. A task (or an
     * entry that already carries a stamp) gets [stamp] as its last-modified time.
     */
    public fun edit(task: BandTask, draft: TaskDraft, zone: ZoneId, stamp: Long, stampIt: Boolean): ByteArray = schedule(SUB_EDIT) {
        val patch = ProtoPatch(task.raw)
        val title = draft.title.trim()
        if (title != task.title.trim()) {
            val cut = title.take(TITLE_MAX)
            if (cut.isEmpty()) patch.remove(5) else patch.string(5, cut)
            patch.remove(F_TRUNCATED)
        }
        if (draft.schedule() != task.draft.schedule()) {
            // A repeat set in another app keeps its own mode value.
            val f = whenFields(draft, zone, stamp, task.rawRepeat)
            patch.bytes(1, f.date).bytes(2, f.time).uint(3, f.mode)
            if (f.mask != 0) patch.uint(4, f.mask) else patch.remove(4)
        }
        if (stampIt || ProtoMessage.parse(task.raw).has(F_MODIFIED)) patch.ulong(F_MODIFIED, stamp)
        message(F_INFO, ProtoWriter().uint(1, task.id).bytes(2, patch.toByteArray()))
    }

    /** 17/17 that changes only the done state (and the stamp): the fallback when a band ignores 17/20. */
    public fun editDone(task: BandTask, done: Boolean, stamp: Long): ByteArray = schedule(SUB_EDIT) {
        val patch = ProtoPatch(task.raw).uint(F_STATUS, if (done) STATUS_DONE else STATUS_OPEN).ulong(F_MODIFIED, stamp)
        message(F_INFO, ProtoWriter().uint(1, task.id).bytes(2, patch.toByteArray()))
    }

    /** 17/18 */
    public fun delete(ids: List<Int>): ByteArray = schedule(SUB_DELETE) { message(F_DELETE, ProtoWriter().apply { ids.forEach { uint(1, it) } }) }

    /** 17/20: ticks or unticks [task]; the band doesn't answer. */
    public fun mark(task: BandTask, done: Boolean, stamp: Long): ByteArray = schedule(SUB_MARK) {
        val m = ProtoWriter().uint(1, task.id)
        if (task.source != 0) m.uint(2, task.source)
        m.uint(3, if (done) STATUS_DONE else STATUS_OPEN).uint(4, stamp)
        message(F_MARK, m)
    }

    private class When(val date: ByteArray, val time: ByteArray, val mode: Int, val mask: Int)

    private fun whenFields(draft: TaskDraft, zone: ZoneId, stamp: Long, otherWire: Int): When {
        val (start, repeat, days) = draft.schedule()
        // A task without a time still carries a date, taken from [stamp].
        val at = start ?: Instant.ofEpochSecond(stamp)
        val utc = at.atOffset(ZoneOffset.UTC)
        val dayBit = 1 shl (utc.dayOfWeek.value - 1)
        val mask = when (repeat) {
            TaskRepeat.WEEKLY -> rotate(days, dayShift(at, zone)).takeIf { it != 0 } ?: dayBit
            TaskRepeat.OTHER -> days
            // Field 4 is always filled; for the other modes it's the start date's weekday.
            else -> dayBit
        }
        return When(
            date = ProtoWriter().uint(1, utc.year).uint(2, utc.monthValue).uint(3, utc.dayOfMonth).toByteArray(),
            time = ProtoWriter().uint(1, utc.hour).uint(2, utc.minute).toByteArray(),
            mode = if (repeat == TaskRepeat.OTHER) otherWire else repeat.wire,
            mask = mask,
        )
    }

    internal fun parseList(schedule: ProtoMessage?, zone: ZoneId): Pair<List<BandTask>, Int> {
        val list = schedule?.message(F_LIST) ?: return emptyList<BandTask>() to DEFAULT_MAX
        val tasks = list.messages(1).mapNotNull { info ->
            val id = info.int(1) ?: return@mapNotNull null
            val raw = info.bytes(2) ?: return@mapNotNull null
            parse(id, raw, zone)
        }
        return tasks to (list.int(2)?.takeIf { it > 0 } ?: DEFAULT_MAX)
    }

    internal fun parse(id: Int, raw: ByteArray, zone: ZoneId): BandTask {
        val d = ProtoMessage.parse(raw)
        val mode = d.int(3) ?: 0
        val repeat = TaskRepeat.of(mode)
        val start = if (repeat == TaskRepeat.NO_TIME) null else readStart(d)
        val mask = d.int(4) ?: 0
        val days = when {
            repeat != TaskRepeat.WEEKLY || start == null -> mask
            mode == TaskRepeat.WEEKLY_ON_START -> 1 shl (start.atZone(zone).dayOfWeek.value - 1)
            else -> rotate(mask, -dayShift(start, zone))
        }
        return BandTask(
            id = id,
            title = d.string(5).orEmpty(),
            start = start,
            repeat = repeat,
            days = days,
            rawRepeat = mode,
            source = d.int(F_SOURCE) ?: 0,
            status = d.int(F_STATUS),
            checklistItems = d.messages(F_CHECKLIST).size,
            raw = raw,
        )
    }

    private fun readStart(d: ProtoMessage): Instant? = runCatching {
        val date = d.message(1) ?: return null
        val time = d.message(2)
        LocalDateTime.of(
            LocalDate.of(date.int(1) ?: return null, date.int(2) ?: 1, date.int(3) ?: 1),
            LocalTime.of((time?.int(1) ?: 0).coerceIn(0, 23), (time?.int(2) ?: 0).coerceIn(0, 59)),
        ).toInstant(ZoneOffset.UTC)
    }.getOrNull()

    /** A 17/20 from the band: the user ticked or unticked a task there. */
    public data class Mark(val id: Int, val source: Int, val done: Boolean, val time: Long)

    internal fun parseMark(schedule: ProtoMessage?): Mark? {
        val m = schedule?.message(F_MARK) ?: return null
        val id = m.int(1) ?: return null
        return Mark(id, m.int(2) ?: 0, m.int(3) == STATUS_DONE, m.uint(4) ?: 0L)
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
    internal const val SUB_MARK = 20
    internal const val F_ACK_ID = 4
    internal const val F_ERROR = 8
    private const val F_LIST = 10
    private const val F_DETAILS = 14
    private const val F_INFO = 15
    private const val F_DELETE = 17
    private const val F_MARK = 18
    private const val F_TRUNCATED = 6
    private const val F_SOURCE = 7
    private const val F_STATUS = 8
    private const val F_MODIFIED = 9
    private const val F_CHECKLIST = 10
}

private inline fun schedule(subtype: Int, body: ProtoWriter.() -> Unit): ByteArray =
    ProtoWriter().uint(1, Alarms.TYPE).uint(2, subtype).message(Alarms.F_COMMAND, ProtoWriter().apply(body)).toByteArray()
