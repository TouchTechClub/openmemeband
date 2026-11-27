package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import java.time.Instant
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EmergencyTodosTest {
    private fun contact(name: String, number: String) = ProtoWriter().string(1, name).string(2, number)

    private fun setupReply(): ByteArray {
        val setup = ProtoWriter()
            .bool(1, true)
            .message(2, contact("A", "+100"))
            .bool(3, false)
            .message(4, contact("B", "200"))
            .uint(5, 2)
            .bool(6, true)
            .uint(7, 1)
            .uint(99, 7)
        return ProtoWriter().uint(1, 21).uint(2, 0).message(23, ProtoWriter().message(1, setup)).toByteArray()
    }

    private fun currentSetup() = assertIs<Incoming.EmergencyInfo>(Incoming.parse(21, 0, setupReply())).setup!!

    @Test
    fun `sos setup is read with its contacts in order`() {
        val s = currentSetup()
        assertTrue(s.sosOn)
        assertEquals(listOf(BandContact("A", "+100"), BandContact("B", "200")), s.contacts)
        assertEquals(2, s.fallDetection)
        assertEquals(1, s.textWithLocation)
        assertTrue(s.callEmergencyServices)
        assertFalse(s.toString().contains("100"))
    }

    @Test
    fun `a band without an sos setup answers with none`() {
        val empty = ProtoWriter().uint(1, 21).uint(2, 0).toByteArray()
        assertEquals(Incoming.EmergencyInfo(null), Incoming.parse(21, 0, empty))
    }

    @Test
    fun `writing sos replaces only the switch and contacts`() {
        val contacts = listOf(BandContact("C", "3"), BandContact("D", "4"), BandContact("E", "5"), BandContact("F", "6"))
        val out = ProtoMessage.parse(EmergencySos.write(currentSetup(), sosOn = false, contacts = contacts))
        assertEquals(21, out.int(1))
        assertEquals(1, out.int(2))
        val s = out.message(23)!!.message(1)!!
        assertEquals(false, s.bool(1))
        assertEquals("C", s.message(2)!!.string(1))
        assertEquals("3", s.message(2)!!.string(2))
        assertEquals(listOf("4", "5"), s.messages(4).map { it.string(2) }) // three at most
        assertEquals(false, s.bool(3))
        assertEquals(2, s.int(5))
        assertEquals(true, s.bool(6))
        assertEquals(1, s.int(7))
        assertEquals(7, s.int(99))
    }

    @Test
    fun `writing no contacts leaves both contact fields out`() {
        val s = ProtoMessage.parse(EmergencySos.write(currentSetup(), true, emptyList())).message(23)!!.message(1)!!
        assertFalse(s.has(2))
        assertFalse(s.has(4))
        assertEquals(true, s.bool(1))
    }

    @Test
    fun `sos help request is reduced to a count`() {
        val help = ProtoWriter().uint(1, 21).uint(2, 10)
            .message(23, ProtoWriter().message(7, ProtoWriter().string(1, "1").string(1, "2").uint(2, 1))).toByteArray()
        assertEquals(Incoming.SosHelp(2, true), Incoming.parse(21, 10, help))
        assertEquals(Incoming.Ignored(21, 8), Incoming.parse(21, 8, ProtoWriter().uint(1, 21).uint(2, 8).toByteArray()))
        assertEquals(Incoming.SosHelpEnded, Incoming.parse(21, 11, ProtoWriter().uint(1, 21).uint(2, 11).toByteArray()))
    }

    @Test
    fun `numbers keep what a phone dials`() {
        assertEquals("+4412345", EmergencySos.cleanNumber(" +44 (12) 3-45 "))
        assertEquals("112", EmergencySos.cleanNumber("112"))
        assertEquals("*31#5", EmergencySos.cleanNumber("*31# 5"))
    }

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
        list.uint(2, 50)
        return ProtoWriter().uint(1, 17).uint(2, 14).message(19, ProtoWriter().message(10, list)).toByteArray()
    }

    private fun todoOf(raw: ProtoWriter, id: Int = 9) =
        assertIs<Incoming.ReminderList>(Incoming.parse(17, 14, listReply(id to raw))).todos.single()

    @Test
    fun `to-dos are split from event reminders`() {
        val reply = listReply(
            1 to details("Dentist", null),
            2 to details("Milk", 2, 1, 1_700_000_000, mode = 15).message(10, ProtoWriter().uint(1, 0)),
            3 to details("Notes", 1, 2, 5),
        )
        val list = assertIs<Incoming.ReminderList>(Incoming.parse(17, 14, reply))
        assertEquals(listOf(1), list.reminders.map { it.id })
        assertEquals(listOf(2, 3), list.todos.map { it.id })
        val milk = list.todos.first()
        assertEquals("Milk", milk.title)
        assertFalse(milk.done)
        assertEquals(2, milk.source)
        assertEquals(1_700_000_000L, milk.lastModified)
        assertNull(milk.remindAt)
        assertEquals(1, milk.checklistItems)
        assertTrue(list.todos[1].done)
        assertFalse(milk.toString().contains("Milk"))
    }

    @Test
    fun `a new to-do goes out in the band's format`() {
        val stamp = ZonedDateTime.of(2026, 11, 27, 23, 30, 0, 0, ZoneOffset.ofHours(-5)).toEpochSecond()
        val d = ProtoMessage.parse(Todos.create(TodoContent("Buy milk", done = false, remindAt = null), stamp)).message(19)!!.message(14)!!
        assertEquals(15, d.int(3)) // no alarm
        assertEquals(listOf(2026, 11, 28), d.message(1)!!.let { listOf(it.int(1), it.int(2), it.int(3)) }) // UTC date
        assertEquals(1 shl 5, d.int(4)) // Saturday in UTC
        assertEquals("Buy milk", d.string(5))
        assertEquals(2, d.int(7))
        assertEquals(1, d.int(8))
        assertEquals(stamp, d.uint(9))

        val at = Instant.parse("2026-12-01T09:15:00Z")
        val timed = ProtoMessage.parse(Todos.create(TodoContent("x".repeat(40), true, at), stamp)).message(19)!!.message(14)!!
        assertEquals(0, timed.int(3))
        assertEquals(listOf(9, 15), timed.message(2)!!.let { listOf(it.int(1), it.int(2)) })
        assertEquals(30, timed.string(5)!!.length)
        assertEquals(2, timed.int(8))
    }

    @Test
    fun `editing a to-do keeps its checklist, repeat and unknown fields`() {
        val raw = details("Gym", 3, 1, 10, mode = 6).message(10, ProtoWriter().uint(1, 0).string(3, "shoes")).uint(77, 5)
        val out = ProtoMessage.parse(Todos.edit(todoOf(raw), TodoContent("Gym!", true, null), 99)).message(19)!!.message(15)!!
        assertEquals(9, out.int(1))
        val d = out.message(2)!!
        assertEquals("Gym!", d.string(5))
        assertEquals(2, d.int(8))
        assertEquals(99L, d.uint(9))
        assertEquals(6, d.int(3)) // a weekly repeat set elsewhere stays
        assertEquals(27, d.message(1)!!.int(3))
        assertEquals(3, d.int(7))
        assertEquals("shoes", d.message(10)!!.string(3))
        assertEquals(5, d.int(77))
    }

    @Test
    fun `editing a one-off to-do can set and clear its alarm`() {
        val at = Instant.parse("2026-12-02T18:05:00Z")
        val set = ProtoMessage.parse(Todos.edit(todoOf(details("A", 2, 1, 1, mode = 15)), TodoContent("A", false, at), 5))
            .message(19)!!.message(15)!!.message(2)!!
        assertEquals(0, set.int(3))
        assertEquals(listOf(18, 5), set.message(2)!!.let { listOf(it.int(1), it.int(2)) })
        val cleared = ProtoMessage.parse(Todos.edit(todoOf(details("A", 2, 1, 1, mode = 0)), TodoContent("A", false, null), 5))
            .message(19)!!.message(15)!!.message(2)!!
        assertEquals(15, cleared.int(3))
    }

    @Test
    fun `ticking goes out as 17-20 and comes back the same way`() {
        val todo = todoOf(details("A", 2, 1, 1), id = 4)
        val out = ProtoMessage.parse(Todos.mark(todo, true, 1234))
        assertEquals(17, out.int(1))
        assertEquals(20, out.int(2))
        val m = out.message(19)!!.message(18)!!
        assertEquals(listOf(4, 2, 2), listOf(m.int(1), m.int(2), m.int(3)))
        assertEquals(1234L, m.uint(4))
        val fromBand = ProtoWriter().uint(1, 17).uint(2, 20)
            .message(19, ProtoWriter().message(18, ProtoWriter().uint(1, 4).uint(2, 2).uint(3, 1).uint(4, 77L))).toByteArray()
        assertEquals(Incoming.TodoMarked(Todos.Mark(4, 2, false, 77)), Incoming.parse(17, 20, fromBand))
    }
}
