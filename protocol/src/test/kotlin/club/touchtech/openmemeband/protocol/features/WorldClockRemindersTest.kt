package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals

class WorldClockRemindersTest {
    private val india = ZoneId.of("Asia/Kolkata")

    @Test
    fun `world clock add and remove carry only the given codes`() {
        val add = ProtoMessage.parse(WorldClocks.add(listOf("C173")))
        assertEquals(17, add.int(1))
        assertEquals(11, add.int(2))
        assertEquals(listOf("C173"), add.message(19)!!.message(11)!!.strings(1))
        val remove = ProtoMessage.parse(WorldClocks.remove(listOf("C151", "C1")))
        assertEquals(13, remove.int(2))
        assertEquals(listOf("C151", "C1"), remove.message(19)!!.message(11)!!.strings(1))
    }

    @Test
    fun `world clock list and status replies are read`() {
        val list = ProtoWriter().uint(1, 17).uint(2, 10)
            .message(19, ProtoWriter().message(11, ProtoWriter().string(1, "C173").string(1, "C151"))).toByteArray()
        assertEquals(Incoming.WorldClockList(listOf("C173", "C151")), Incoming.parse(17, 10, list))
        val full = ProtoWriter().uint(1, 17).uint(2, 11).message(19, ProtoWriter().uint(13, 2)).toByteArray()
        assertEquals(Incoming.WorldClocksChanged(11, 2), Incoming.parse(17, 11, full))
    }

    @Test
    fun `reminder date and time go out as UTC`() {
        // 09:00 in India on Wed 25 Nov 2026 is 03:30 UTC the same day.
        val start = ZonedDateTime.of(2026, 11, 25, 9, 0, 0, 0, india).toInstant()
        val d = ProtoMessage.parse(Reminders.create(BandReminder(null, start, ReminderRepeat.ONCE, 0, "Call mum"), india))
            .message(19)!!.message(14)!!
        assertEquals(listOf(2026, 11, 25), d.message(1)!!.let { listOf(it.int(1), it.int(2), it.int(3)) })
        assertEquals(listOf(3, 30), d.message(2)!!.let { listOf(it.int(1), it.int(2)) })
        assertEquals(0, d.int(3))
        assertEquals(1 shl 2, d.int(4)) // Wednesday, the UTC start date's weekday
        assertEquals("Call mum", d.string(5))
    }

    @Test
    fun `weekly days shift when the UTC date is the day before`() {
        // 01:00 on Monday in India is 19:30 UTC on Sunday.
        val start = ZonedDateTime.of(2026, 11, 23, 1, 0, 0, 0, india).toInstant()
        val monWed = 1 or (1 shl 2)
        val r = BandReminder(null, start, ReminderRepeat.WEEKLY, monWed, "Gym")
        val d = ProtoMessage.parse(Reminders.create(r, india)).message(19)!!.message(14)!!
        assertEquals(5, d.int(3))
        assertEquals((1 shl 6) or (1 shl 1), d.int(4)) // Sunday and Tuesday in UTC
        assertEquals(22, d.message(1)!!.int(3))

        // Reading it back gives the local days again.
        val info = ProtoWriter().uint(1, 7).message(2, ProtoWriter()
            .message(1, ProtoWriter().uint(1, 2026).uint(2, 11).uint(3, 22))
            .message(2, ProtoWriter().uint(1, 19).uint(2, 30))
            .uint(3, 5).uint(4, d.int(4)!!).string(5, "Gym"))
        val reply = ProtoWriter().message(10, ProtoWriter().message(1, info).uint(2, 50))
        val (list, max) = Reminders.parseList(ProtoMessage.parse(reply.toByteArray()), india)
        assertEquals(50, max)
        assertEquals(r.copy(id = 7), list.single())
    }

    @Test
    fun `create reply carries the new id and to-do requests are ignored`() {
        val ok = ProtoWriter().uint(1, 17).uint(2, 15).message(19, ProtoWriter().uint(4, 12)).toByteArray()
        assertEquals(Incoming.RemindersChanged(15, 12, null), Incoming.parse(17, 15, ok))
        val todo = ProtoWriter().uint(1, 17).uint(2, 21).toByteArray()
        assertEquals(Incoming.Ignored(17, 21), Incoming.parse(17, 21, todo))
    }

    @Test
    fun `rotate wraps around the week`() {
        assertEquals(1, Reminders.rotate(1 shl 6, 1))
        assertEquals(1 shl 6, Reminders.rotate(1, -1))
        assertEquals(0x7F, Reminders.rotate(0x7F, 3))
    }
}
