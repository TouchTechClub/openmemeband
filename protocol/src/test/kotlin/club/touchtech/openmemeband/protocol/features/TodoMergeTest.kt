package club.touchtech.openmemeband.protocol.features

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class TodoMergeTest {
    private var keys = 0
    private val newKey = { "k${++keys}" }

    private fun band(id: Int, title: String, done: Boolean = false, modified: Long = 100, source: Int = 2, repeat: Int = 15, remindAt: Instant? = null) =
        BandTodo(id, title, done, source, modified, remindAt, repeat, 0, ByteArray(0))

    @Test
    fun `band-only to-dos come to the phone, MIUI ones don't`() {
        val plan = TodoMerge.plan(emptyList(), listOf(band(1, "Milk"), band(2, "Notes", source = 1)), newKey)
        assertEquals(listOf("Milk"), plan.todos.map { it.title })
        assertEquals(1, plan.todos.single().bandId)
        assertEquals(false, plan.todos.single().dirty)
        assertTrue(plan.actions.isEmpty())
    }

    @Test
    fun `a new phone to-do is created, then found again by its stamp`() {
        val mine = PhoneTodo("a", "Call", modified = 500)
        val first = TodoMerge.plan(listOf(mine), emptyList(), newKey)
        assertEquals(listOf(TodoAction.Create("a", mine.content, 500)), first.actions)
        val again = TodoMerge.plan(first.todos, listOf(band(7, "Other", modified = 500), band(8, "Call", modified = 500)), newKey)
        val linked = again.todos.single { it.key == "a" }
        assertEquals(8, linked.bandId)
        assertEquals(false, linked.dirty)
        assertTrue(again.actions.isEmpty())
        assertEquals(2, again.todos.size) // "Other" imported
    }

    @Test
    fun `a newer phone change goes out, ticking alone as a mark`() {
        val b = band(3, "Gym", modified = 100)
        val ticked = PhoneTodo("a", "Gym", done = true, modified = 200, bandId = 3)
        assertEquals(listOf(TodoAction.Mark(b, true, 200)), TodoMerge.plan(listOf(ticked), listOf(b), newKey).actions)
        val renamed = PhoneTodo("a", "Gym at 6", modified = 200, bandId = 3)
        assertIs<TodoAction.Edit>(TodoMerge.plan(listOf(renamed), listOf(b), newKey).actions.single())
    }

    @Test
    fun `a newer band change wins`() {
        val b = band(3, "Gym", done = true, modified = 300)
        val plan = TodoMerge.plan(listOf(PhoneTodo("a", "Gym!", modified = 200, bandId = 3)), listOf(b), newKey)
        assertTrue(plan.actions.isEmpty())
        val t = plan.todos.single()
        assertEquals("Gym", t.title)
        assertEquals(true, t.done)
        assertEquals(300L, t.modified)
    }

    @Test
    fun `deletions go both ways`() {
        val gone = TodoMerge.plan(listOf(PhoneTodo("a", "A", modified = 1, bandId = 4, dirty = false)), emptyList(), newKey)
        assertTrue(gone.todos.isEmpty())
        val tomb = PhoneTodo("b", "B", modified = 1, bandId = 5, dirty = true, deleted = true)
        val plan = TodoMerge.plan(listOf(tomb), listOf(band(5, "B")), newKey)
        assertEquals(listOf(TodoAction.Delete(5)), plan.actions)
        assertEquals(listOf(tomb), plan.todos)
        assertTrue(TodoMerge.plan(listOf(tomb), emptyList(), newKey).todos.isEmpty())
    }

    @Test
    fun `a changed to-do deleted on the band is created again`() {
        val plan = TodoMerge.plan(listOf(PhoneTodo("a", "A", modified = 9, bandId = 4, dirty = true)), emptyList(), newKey)
        assertIs<TodoAction.Create>(plan.actions.single())
        assertEquals(null, plan.todos.single().bandId)
    }

    @Test
    fun `new open to-dos wait while the band is full`() {
        val full = (1..20).map { band(it, "t$it") }
        val plan = TodoMerge.plan(listOf(PhoneTodo("a", "x", modified = 1), PhoneTodo("b", "y", done = true, modified = 1)), full, newKey)
        assertEquals(1, plan.heldBack)
        assertEquals(listOf("b"), plan.actions.filterIsInstance<TodoAction.Create>().map { it.key })
    }

    @Test
    fun `a repeating to-do's alarm isn't compared or touched`() {
        val b = band(3, "Bins", modified = 100, repeat = 6, remindAt = Instant.parse("2026-11-30T07:00:00Z"))
        val plan = TodoMerge.plan(listOf(PhoneTodo("a", "Bins", modified = 50, bandId = 3, dirty = false)), listOf(b), newKey)
        assertTrue(plan.actions.isEmpty())
        assertEquals(6, plan.todos.single().repeat)
        assertEquals(false, plan.todos.single().alarmEditable)
    }
}
