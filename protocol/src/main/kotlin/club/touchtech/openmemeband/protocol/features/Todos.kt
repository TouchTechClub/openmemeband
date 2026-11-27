package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoPatch
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneOffset

/**
 * A to-do on the band. To-dos live in the band's reminder list (17/14) and are told apart by their
 * source field (spec-sos-todo-cycle.md §2). [lastModified] is Unix seconds and decides which side's
 * change is newer. [remindAt] is null for a to-do without an alarm. [raw] is the band's details
 * message, so an edit keeps the fields we don't touch (repeat, checklist items, unknown ones).
 */
public class BandTodo internal constructor(
    public val id: Int,
    public val title: String,
    public val done: Boolean,
    public val source: Int,
    public val lastModified: Long,
    public val remindAt: Instant?,
    /** The band's repeat mode; anything but once or "no time" is kept as it is. */
    public val repeat: Int,
    public val checklistItems: Int,
    internal val raw: ByteArray,
) {
    override fun equals(other: Any?): Boolean = other is BandTodo && other.id == id && other.raw.contentEquals(raw)
    override fun hashCode(): Int = id * 31 + raw.contentHashCode()

    // No title: to-do text is private.
    override fun toString(): String = "BandTodo(id=$id, done=$done, source=$source)"
}

/** A to-do as the phone wants it on the band. */
public data class TodoContent(val title: String, val done: Boolean, val remindAt: Instant?) {
    override fun toString(): String = "TodoContent(done=$done, alarm=${remindAt != null})"
}

/**
 * To-dos, Schedule type 17 (spec-sos-todo-cycle.md §2), as the band expects them:
 * create with 17/15, edit with 17/17, tick with 17/20, delete with 17/18 (Reminders.delete).
 */
public object Todos {
    /** To-do text length limit. */
    public const val TITLE_MAX: Int = 30

    /** Most unfinished to-dos kept on the band. */
    public const val MAX_OPEN: Int = 20

    public const val SOURCE_MIUI: Int = 1
    public const val SOURCE_MI_FITNESS: Int = 2
    public const val SOURCE_ASSISTANT: Int = 3

    internal const val STATUS_OPEN = 1
    internal const val STATUS_DONE = 2
    internal const val REPEAT_ONCE = 0
    internal const val REPEAT_NO_TIME = 15

    /** True for a reminder-list entry that is a to-do rather than an event reminder. */
    internal fun isTodo(details: ProtoMessage): Boolean = (details.int(F_SOURCE) ?: 0) in SOURCE_MIUI..SOURCE_ASSISTANT

    /** 17/15 for a new to-do. [stamp] is its last-modified time; the band echoes it, which is how we find it again. */
    public fun create(todo: TodoContent, stamp: Long): ByteArray = schedule(Reminders.SUB_CREATE) {
        message(F_DETAILS, ProtoWriter().apply {
            val (date, time, mode, day) = whenFields(todo.remindAt, stamp)
            bytes(1, date)
            bytes(2, time)
            uint(3, mode)
            uint(4, day)
            string(5, todo.title.trim().take(TITLE_MAX))
            uint(F_SOURCE, SOURCE_MI_FITNESS)
            uint(F_STATUS, if (todo.done) STATUS_DONE else STATUS_OPEN)
            uint(F_MODIFIED, stamp)
        })
    }

    /**
     * 17/17: [todo] as the band has it, with the text, state and stamp replaced. The alarm is
     * replaced only when [todo] repeats once or has no time; a repeating one keeps its schedule.
     */
    public fun edit(todo: BandTodo, content: TodoContent, stamp: Long): ByteArray = schedule(SUB_EDIT) {
        val title = content.title.trim().take(TITLE_MAX)
        val patch = ProtoPatch(todo.raw)
            .uint(F_STATUS, if (content.done) STATUS_DONE else STATUS_OPEN)
            .ulong(F_MODIFIED, stamp)
        // A new text replaces the "text was cut" flag a MIUI to-do may carry.
        if (title != todo.title) patch.string(5, title).remove(F_TRUNCATED)
        if (todo.repeat == REPEAT_ONCE || todo.repeat == REPEAT_NO_TIME) {
            val (date, time, mode, day) = whenFields(content.remindAt, stamp)
            patch.bytes(1, date).bytes(2, time).uint(3, mode).uint(4, day)
        }
        message(F_INFO, ProtoWriter().uint(1, todo.id).bytes(2, patch.toByteArray()))
    }

    /** 17/20: ticks or unticks a to-do; the band doesn't answer. */
    public fun mark(todo: BandTodo, done: Boolean, stamp: Long): ByteArray = schedule(SUB_MARK) {
        message(F_MARK, ProtoWriter().uint(1, todo.id).uint(2, todo.source).uint(3, if (done) STATUS_DONE else STATUS_OPEN).uint(4, stamp))
    }

    private data class When(val date: ByteArray, val time: ByteArray, val mode: Int, val dayBit: Int)

    /** Date and time go out as UTC wall-clock values, like event reminders (spec-worldclock-reminders.md §3.3). */
    private fun whenFields(remindAt: Instant?, stamp: Long): When {
        val at = (remindAt ?: Instant.ofEpochSecond(stamp)).atOffset(ZoneOffset.UTC)
        return When(
            date = ProtoWriter().uint(1, at.year).uint(2, at.monthValue).uint(3, at.dayOfMonth).toByteArray(),
            time = ProtoWriter().uint(1, at.hour).uint(2, at.minute).toByteArray(),
            mode = if (remindAt == null) REPEAT_NO_TIME else REPEAT_ONCE,
            dayBit = 1 shl (at.dayOfWeek.value - 1),
        )
    }

    /** The to-dos in a 17/14 reply. MIUI-sourced ones are included; callers decide what to show. */
    internal fun parseList(schedule: ProtoMessage?): List<BandTodo> {
        val list = schedule?.message(F_LIST) ?: return emptyList()
        return list.messages(1).mapNotNull { info ->
            val id = info.int(1) ?: return@mapNotNull null
            val raw = info.bytes(2) ?: return@mapNotNull null
            val d = ProtoMessage.parse(raw)
            if (!isTodo(d)) return@mapNotNull null
            val mode = d.int(3) ?: 0
            val remindAt = if (mode == REPEAT_NO_TIME) {
                null
            } else {
                runCatching {
                    val date = d.message(1)!!
                    val time = d.message(2)
                    LocalDateTime.of(
                        LocalDate.of(date.int(1)!!, date.int(2) ?: 1, date.int(3) ?: 1),
                        LocalTime.of((time?.int(1) ?: 0).coerceIn(0, 23), (time?.int(2) ?: 0).coerceIn(0, 59)),
                    ).toInstant(ZoneOffset.UTC)
                }.getOrNull()
            }
            BandTodo(
                id = id,
                title = d.string(5).orEmpty(),
                done = d.int(F_STATUS) == STATUS_DONE,
                source = d.int(F_SOURCE) ?: 0,
                lastModified = d.uint(F_MODIFIED) ?: 0L,
                remindAt = remindAt,
                repeat = mode,
                checklistItems = d.messages(F_CHECKLIST).size,
                raw = raw,
            )
        }
    }

    /** A 17/20 from the band: the user ticked or unticked a to-do there. */
    public data class Mark(val id: Int, val source: Int, val done: Boolean, val time: Long)

    internal fun parseMark(schedule: ProtoMessage?): Mark? {
        val m = schedule?.message(F_MARK) ?: return null
        val id = m.int(1) ?: return null
        return Mark(id, m.int(2) ?: 0, m.int(3) == STATUS_DONE, m.uint(4) ?: 0L)
    }

    internal const val SUB_EDIT = 17
    internal const val SUB_MARK = 20
    private const val F_LIST = 10
    private const val F_DETAILS = 14
    private const val F_INFO = 15
    private const val F_MARK = 18
    private const val F_TRUNCATED = 6
    private const val F_SOURCE = 7
    private const val F_STATUS = 8
    private const val F_MODIFIED = 9
    private const val F_CHECKLIST = 10
}

private inline fun schedule(subtype: Int, body: ProtoWriter.() -> Unit): ByteArray =
    ProtoWriter().uint(1, Alarms.TYPE).uint(2, subtype).message(Alarms.F_COMMAND, ProtoWriter().apply(body)).toByteArray()
