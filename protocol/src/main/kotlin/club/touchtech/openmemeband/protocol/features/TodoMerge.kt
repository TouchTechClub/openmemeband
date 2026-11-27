package club.touchtech.openmemeband.protocol.features

import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * A to-do as the phone keeps it. [bandId] links it to the band's copy once one exists. [modified]
 * is Unix seconds of the newest change on either side; [dirty] means the phone changed it since the
 * band last matched. A [deleted] one is a tombstone kept until the band's copy is gone.
 * [repeat], [source] and [checklistItems] mirror the band's copy (set in another app).
 */
public data class PhoneTodo(
    val key: String,
    val title: String,
    val done: Boolean = false,
    val remindAt: Instant? = null,
    val modified: Long,
    val bandId: Int? = null,
    val dirty: Boolean = true,
    val deleted: Boolean = false,
    val repeat: Int = Todos.REPEAT_ONCE,
    val source: Int = Todos.SOURCE_MI_FITNESS,
    val checklistItems: Int = 0,
) {
    val content: TodoContent get() = TodoContent(title, done, remindAt)

    /** True when the alarm can be edited here (not a repeat set in another app). */
    val alarmEditable: Boolean get() = repeat == Todos.REPEAT_ONCE || repeat == Todos.REPEAT_NO_TIME

    // No title: to-do text is private.
    override fun toString(): String = "PhoneTodo(linked=${bandId != null}, done=$done, dirty=$dirty, deleted=$deleted)"
}

/** One change to make on the band. */
public sealed interface TodoAction {
    /** A short key that's the same for the same change, so a caller can avoid sending it twice. */
    public val signature: String

    public data class Create(val key: String, val content: TodoContent, val stamp: Long) : TodoAction {
        override val signature: String get() = "c:$key:$stamp:${content.done}"
    }

    public data class Edit(val band: BandTodo, val content: TodoContent, val stamp: Long) : TodoAction {
        override val signature: String get() = "e:${band.id}:$stamp"
    }

    public data class Mark(val band: BandTodo, val done: Boolean, val stamp: Long) : TodoAction {
        override val signature: String get() = "m:${band.id}:$stamp:$done"
    }

    public data class Delete(val id: Int) : TodoAction {
        override val signature: String get() = "d:$id"
    }
}

/** The phone's list after a merge, what to send, and whether new to-dos were held back because the band is full. */
public data class TodoPlan(val todos: List<PhoneTodo>, val actions: List<TodoAction>, val heldBack: Int)

/**
 * Two-way to-do sync against the band's list (spec-sos-todo-cycle.md §2.4). MIUI
 * to-dos (source 1) are left out on both sides.
 *
 * - A phone change wins when it is at least as new as the band's copy; otherwise the band's wins.
 * - A copy that matches (text, done, and the alarm when it's editable) just clears "dirty".
 * - Gone from the band: a clean phone copy goes too; a changed one is created again.
 * - On the band only: taken onto the phone.
 * - Deleted on the phone: deleted on the band, tombstone kept until the band's copy is gone.
 * - A new phone to-do is found again by the stamp it went out with, or else by its text.
 */
public object TodoMerge {
    public fun plan(phone: List<PhoneTodo>, band: List<BandTodo>, newKey: () -> String): TodoPlan {
        val mine = band.filter { it.source != Todos.SOURCE_MIUI }
        val byId = mine.associateBy { it.id }
        val claimed = HashSet<Int>()
        val out = ArrayList<PhoneTodo>()
        val actions = ArrayList<TodoAction>()
        val creates = ArrayList<TodoAction.Create>()

        // Linked ones first, so an unlinked one can't claim a band copy that's already someone's.
        phone.filter { it.bandId != null && byId.containsKey(it.bandId) }.forEach { claimed += it.bandId!! }

        for (p in phone) {
            if (p.deleted) {
                val id = p.bandId
                if (id != null && byId.containsKey(id)) {
                    actions += TodoAction.Delete(id)
                    out += p
                }
                continue
            }
            var todo = p
            if (todo.bandId == null) {
                val text = clip(todo.title)
                val free = mine.filter { it.id !in claimed && it.title == text }
                val match = free.firstOrNull { it.lastModified == todo.modified } ?: free.firstOrNull()
                if (match == null) {
                    creates += TodoAction.Create(todo.key, todo.content, todo.modified)
                    out += todo
                    continue
                }
                claimed += match.id
                todo = todo.copy(bandId = match.id)
            }
            val b = byId[todo.bandId]
            if (b == null) {
                if (todo.dirty) {
                    val again = todo.copy(bandId = null)
                    creates += TodoAction.Create(again.key, again.content, again.modified)
                    out += again
                }
                continue
            }
            out += when {
                same(todo, b) -> todo.copy(dirty = false, modified = maxOf(todo.modified, b.lastModified)).mirror(b)
                todo.dirty && todo.modified >= b.lastModified -> {
                    val onlyDone = clip(todo.title) == b.title && sameAlarm(todo, b)
                    actions += if (onlyDone) TodoAction.Mark(b, todo.done, todo.modified) else TodoAction.Edit(b, todo.content, todo.modified)
                    todo.mirror(b)
                }
                else -> todo.copy(title = b.title, done = b.done, remindAt = b.remindAt, modified = b.lastModified, dirty = false).mirror(b)
            }
        }

        for (b in mine) {
            if (b.id in claimed || phone.any { it.bandId == b.id }) continue
            out += PhoneTodo(
                key = newKey(),
                title = b.title,
                done = b.done,
                remindAt = b.remindAt,
                modified = b.lastModified,
                bandId = b.id,
                dirty = false,
            ).mirror(b)
        }

        // The band holds a limited number of unfinished to-dos; finished ones always fit.
        val deleting = actions.filterIsInstance<TodoAction.Delete>().map { it.id }.toSet()
        var open = mine.count { !it.done && it.id !in deleting }
        var heldBack = 0
        for (c in creates) {
            if (!c.content.done) {
                if (open >= Todos.MAX_OPEN) {
                    heldBack++
                    continue
                }
                open++
            }
            actions += c
        }
        return TodoPlan(out, actions, heldBack)
    }

    private fun clip(title: String) = title.trim().take(Todos.TITLE_MAX)

    private fun same(p: PhoneTodo, b: BandTodo) = clip(p.title) == b.title && p.done == b.done && sameAlarm(p, b)

    private fun sameAlarm(p: PhoneTodo, b: BandTodo): Boolean {
        if (b.repeat != Todos.REPEAT_ONCE && b.repeat != Todos.REPEAT_NO_TIME) return true
        return p.remindAt?.truncatedTo(ChronoUnit.MINUTES) == b.remindAt
    }

    private fun PhoneTodo.mirror(b: BandTodo) = copy(repeat = b.repeat, source = b.source, checklistItems = b.checklistItems)
}
