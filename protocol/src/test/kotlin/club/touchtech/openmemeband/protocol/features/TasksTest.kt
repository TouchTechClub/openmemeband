package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TasksTest {
    private val india = ZoneId.of("Asia/Kolkata")

    private fun details(title: String, source: Int?, status: Int? = null, modified: Long? = null, mode: Int = 0): ProtoWriter {
        val w = ProtoWriter()
            .message(1, ProtoWriter().uint(1, 2026).uint(2, 11).uint(3, 27))
            .message(2, ProtoWriter().uint(1, 8).uint(2, 30))
            .uint(3, mode)
            .uint(4, 16)
            .string(5, title)
        if (source != null) w.uint(7, source)
        if (status != null) w.uint(8, status)
        if (modified != null) w.uint(9, modified)
        return w
    }

    private fun listReply(vararg items: Pair<Int, ProtoWriter>): ByteArray {
        val list = ProtoWriter()
        items.forEach { (id, d) -> list.message(1, ProtoWriter().uint(1, id).message(2, d)) }
        list.uint(2, 40)
        return ProtoWriter().uint(1, 17).uint(2, 14).message(19, ProtoWriter().message(10, list)).toByteArray()
    }

    private fun taskOf(raw: ProtoWriter, id: Int = 9) =
        assertIs<Incoming.TaskList>(Incoming.parse(17, 14, listReply(id to raw))).tasks.single()

    private fun sent(bytes: ByteArray, field: Int) = ProtoMessage.parse(bytes).message(19)!!.message(field)!!

    @Test
    fun `every entry is listed, reminders and tasks alike`() {
        val reply = listReply(
            1 to details("Dentist", null),
            2 to details("Milk", 2, 1, 1_700_000_000, mode = 15).message(10, ProtoWriter().uint(1, 0)),
            3 to details("Notes", 1, 2, 5),
        )
        val list = assertIs<Incoming.TaskList>(Incoming.parse(17, 14, reply))
        assertEquals(40, list.max)
        assertEquals(listOf(1, 2, 3), list.tasks.map { it.id })
        val (dentist, milk, notes) = list.tasks
        assertNull(dentist.status)
        assertFalse(dentist.hasStatus)
        assertEquals(TaskRepeat.NO_TIME, milk.repeat)
        assertNull(milk.start)
        assertFalse(milk.done)
        assertEquals(1, milk.checklistItems)
        assertTrue(notes.done)
        assertEquals(1, notes.source)
        assertFalse(milk.toString().contains("Milk"))
    }

    @Test
    fun `a title is never cut inside an emoji`() {
        fun draft(letters: Int) = TaskDraft("a".repeat(letters) + "😀", null, TaskRepeat.NO_TIME, 0)
        assertEquals("a".repeat(24), sent(Tasks.create(draft(24), india, asTask = false, stamp = 1), 14).string(5))
        assertEquals("a".repeat(29), sent(Tasks.create(draft(29), india, asTask = true, stamp = 1), 14).string(5))
        assertEquals("a".repeat(28) + "😀", sent(Tasks.create(draft(28), india, asTask = true, stamp = 1), 14).string(5))

        val task = taskOf(details("Milk", 2))
        val edited = sent(Tasks.edit(task, draft(29), india, stamp = 1, stampIt = false), 15).message(2)!!
        assertEquals("a".repeat(29), edited.string(5))
    }

    @Test
    fun `a new reminder goes out in UTC`() {
        // 09:00 in India on Wed 25 Nov 2026 is 03:30 UTC the same day.
        val start = ZonedDateTime.of(2026, 11, 25, 9, 0, 0, 0, india).toInstant()
        val d = sent(Tasks.create(TaskDraft("Call mum", start, TaskRepeat.ONCE, 0), india, asTask = false, stamp = 1), 14)
        assertEquals(listOf(2026, 11, 25), d.message(1)!!.let { listOf(it.int(1), it.int(2), it.int(3)) })
        assertEquals(listOf(3, 30), d.message(2)!!.let { listOf(it.int(1), it.int(2)) })
        assertEquals(0, d.int(3))
        assertEquals(1 shl 2, d.int(4)) // Wednesday, the UTC start date's weekday
        assertEquals("Call mum", d.string(5))
        assertFalse(d.has(7))
        assertFalse(d.has(8))
        assertFalse(d.has(9))
    }

    @Test
    fun `a new task goes out as an open, stamped to-do`() {
        val stamp = ZonedDateTime.of(2026, 11, 27, 23, 30, 0, 0, ZoneOffset.ofHours(-5)).toEpochSecond()
        val d = sent(Tasks.create(TaskDraft("Buy milk", null, TaskRepeat.NO_TIME, 0), india, asTask = true, stamp = stamp), 14)
        assertEquals(15, d.int(3))
        assertEquals(listOf(2026, 11, 28), d.message(1)!!.let { listOf(it.int(1), it.int(2), it.int(3)) }) // UTC date of the stamp
        assertEquals(1 shl 5, d.int(4)) // Saturday in UTC
        assertEquals(listOf(2, 1), listOf(d.int(7), d.int(8)))
        assertEquals(stamp, d.uint(9))

        val long = sent(Tasks.create(TaskDraft("x".repeat(40), Instant.parse("2026-12-01T09:15:00Z"), TaskRepeat.ONCE, 0), india, true, stamp), 14)
        assertEquals(30, long.string(5)!!.length)
        val short = sent(Tasks.create(TaskDraft("x".repeat(40), Instant.parse("2026-12-01T09:15:00Z"), TaskRepeat.ONCE, 0), india, false, stamp), 14)
        assertEquals(25, short.string(5)!!.length)
    }

    @Test
    fun `weekly days shift when the UTC date is the day before`() {
        // 01:00 on Monday in India is 19:30 UTC on Sunday.
        val start = ZonedDateTime.of(2026, 11, 23, 1, 0, 0, 0, india).toInstant()
        val monWed = 1 or (1 shl 2)
        val d = sent(Tasks.create(TaskDraft("Gym", start, TaskRepeat.WEEKLY, monWed), india, false, 1), 14)
        assertEquals(5, d.int(3))
        assertEquals((1 shl 6) or (1 shl 1), d.int(4)) // Sunday and Tuesday in UTC
        assertEquals(22, d.message(1)!!.int(3))

        // Reading it back gives the local days again.
        val raw = ProtoWriter()
            .message(1, ProtoWriter().uint(1, 2026).uint(2, 11).uint(3, 22))
            .message(2, ProtoWriter().uint(1, 19).uint(2, 30))
            .uint(3, 5).uint(4, d.int(4)!!).string(5, "Gym")
        val back = Tasks.parse(7, raw.toByteArray(), india)
        assertEquals(TaskDraft("Gym", start, TaskRepeat.WEEKLY, monWed), back.draft)
    }

    @Test
    fun `weekly-on-start repeat reads as weekly on that day`() {
        // 27 Nov 2026 08:30 UTC is a Friday in India too.
        val t = taskOf(details("Gym", 2, 1, 10, mode = 6))
        assertEquals(TaskRepeat.WEEKLY, t.repeat)
        assertEquals(1 shl 4, Tasks.parse(t.id, ProtoWriter().message(1, ProtoWriter().uint(1, 2026).uint(2, 11).uint(3, 27))
            .message(2, ProtoWriter().uint(1, 8).uint(2, 30)).uint(3, 6).toByteArray(), india).days)
    }

    @Test
    fun `renaming a task keeps its schedule, done state, checklist and unknown fields`() {
        val raw = details("Gym", 3, 2, 10, mode = 6).message(10, ProtoWriter().uint(1, 0).string(3, "shoes")).uint(77, 5).bool(6, true)
        val task = taskOf(raw)
        val out = sent(Tasks.edit(task, task.draft.copy(title = "Gym!"), india, stamp = 99, stampIt = true), 15)
        assertEquals(9, out.int(1))
        val d = out.message(2)!!
        assertEquals("Gym!", d.string(5))
        assertFalse(d.has(6)) // the "text was cut" flag goes with the old text
        assertEquals(2, d.int(8))
        assertEquals(99L, d.uint(9))
        assertEquals(6, d.int(3)) // a weekly repeat set elsewhere stays
        assertEquals(16, d.int(4))
        assertEquals(27, d.message(1)!!.int(3))
        assertEquals(3, d.int(7))
        assertEquals("shoes", d.message(10)!!.string(3))
        assertEquals(5, d.int(77))
    }

    @Test
    fun `an unchanged reminder edit touches nothing but a stamp it already has`() {
        val plain = taskOf(details("A", null))
        val out = sent(Tasks.edit(plain, plain.draft, india, 5, stampIt = false), 15).message(2)!!
        assertFalse(out.has(9))
        assertFalse(out.has(8))
        assertEquals(listOf(8, 30), out.message(2)!!.let { listOf(it.int(1), it.int(2)) })
    }

    @Test
    fun `editing the time can set and clear a task's alarm`() {
        val at = Instant.parse("2026-12-02T18:05:00Z")
        val noTime = taskOf(details("A", 2, 1, 1, mode = 15))
        val set = sent(Tasks.edit(noTime, TaskDraft("A", at, TaskRepeat.ONCE, 0), india, 5, true), 15).message(2)!!
        assertEquals(0, set.int(3))
        assertEquals(listOf(18, 5), set.message(2)!!.let { listOf(it.int(1), it.int(2)) })
        assertEquals(1 shl 2, set.int(4))
        assertEquals(1, set.int(8))
        val timed = taskOf(details("A", 2, 1, 1, mode = 0))
        val cleared = sent(Tasks.edit(timed, TaskDraft("A", null, TaskRepeat.ONCE, 0), india, 5, true), 15).message(2)!!
        assertEquals(15, cleared.int(3))
    }

    @Test
    fun `ticking goes out as 17-20 and comes back the same way`() {
        val task = taskOf(details("A", 2, 1, 1), id = 4)
        val out = ProtoMessage.parse(Tasks.mark(task, true, 1234))
        assertEquals(listOf(17, 20), listOf(out.int(1), out.int(2)))
        val m = out.message(19)!!.message(18)!!
        assertEquals(listOf(4, 2, 2), listOf(m.int(1), m.int(2), m.int(3)))
        assertEquals(1234L, m.uint(4))
        // A plain reminder has no source, so field 2 stays out.
        assertFalse(sent(Tasks.mark(taskOf(details("B", null)), true, 1), 18).has(2))

        val fromBand = ProtoWriter().uint(1, 17).uint(2, 20)
            .message(19, ProtoWriter().message(18, ProtoWriter().uint(1, 4).uint(2, 2).uint(3, 1).uint(4, 77L))).toByteArray()
        assertEquals(Incoming.TaskMarked(Tasks.Mark(4, 2, false, 77)), Incoming.parse(17, 20, fromBand))
    }

    @Test
    fun `the edit fallback changes only the done state and stamp`() {
        val task = taskOf(details("A", 2, 1, 1).uint(77, 3))
        val d = sent(Tasks.editDone(task, true, 50), 15).message(2)!!
        assertEquals(2, d.int(8))
        assertEquals(50L, d.uint(9))
        assertEquals("A", d.string(5))
        assertEquals(3, d.int(77))
    }

    @Test
    fun `undo puts back the exact details`() {
        val task = taskOf(details("A", 2, 2, 1).uint(77, 3))
        val d = sent(Tasks.restore(task), 14)
        assertEquals("A", d.string(5))
        assertEquals(2, d.int(8))
        assertEquals(3, d.int(77))
    }

    @Test
    fun `create reply carries the new id and MIUI requests are ignored`() {
        val ok = ProtoWriter().uint(1, 17).uint(2, 15).message(19, ProtoWriter().uint(4, 12)).toByteArray()
        assertEquals(Incoming.TasksChanged(15, 12, null), Incoming.parse(17, 15, ok))
        val miui = ProtoWriter().uint(1, 17).uint(2, 21).toByteArray()
        assertEquals(Incoming.Ignored(17, 21), Incoming.parse(17, 21, miui))
    }

    @Test
    fun `delete lists every id`() {
        val d = sent(Tasks.delete(listOf(3, 5)), 17)
        assertEquals(listOf(3, 5), d.ints(1))
    }

    @Test
    fun `rotate wraps around the week`() {
        assertEquals(1, Tasks.rotate(1 shl 6, 1))
        assertEquals(1 shl 6, Tasks.rotate(1, -1))
        assertEquals(0x7F, Tasks.rotate(0x7F, 3))
    }

    @Test
    fun `capability bits`() {
        val c = BandCapabilities(0x30000)
        assertEquals(true, c.alwaysOnDisplay)
        assertEquals(true, c.tasks)
        assertEquals(false, BandCapabilities(0x8040).tasks)
    }
}
