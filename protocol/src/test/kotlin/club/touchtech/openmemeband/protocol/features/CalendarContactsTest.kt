package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import kotlin.test.Test
import kotlin.test.assertEquals

class CalendarContactsTest {
    @Test
    fun `calendar set sends events oldest first with all fields`() {
        val late = CalendarEntry("Dentist", 1_795_400_000, 1_795_401_800, allDay = false, notifyMinutesBefore = 15, location = "Clinic")
        val early = CalendarEntry("Holiday", 1_795_300_000, 1_795_386_400, allDay = true, notifyMinutesBefore = 0)
        val cmd = ProtoMessage.parse(CalendarSync.set(listOf(late, early)))
        assertEquals(12, cmd.int(1))
        assertEquals(1, cmd.int(2))
        val events = cmd.message(14)!!.message(2)!!.messages(1)
        assertEquals(listOf("Holiday", "Dentist"), events.map { it.string(1) })
        val d = events[1]
        assertEquals("Clinic", d.string(3))
        assertEquals(1_795_400_000L, d.uint(4))
        assertEquals(1_795_401_800L, d.uint(5))
        assertEquals(false, d.bool(6))
        assertEquals(15, d.int(7))
        assertEquals(true, events[0].bool(6))
    }

    @Test
    fun `calendar text is never cut inside an emoji`() {
        val long = "a".repeat(127) + "😀"
        val entry = CalendarEntry(long, 1, 2, allDay = false, notifyMinutesBefore = 0, location = long, description = long)
        val event = ProtoMessage.parse(CalendarSync.set(listOf(entry))).message(14)!!.message(2)!!.message(1)!!
        for (field in 1..3) assertEquals("a".repeat(127), event.string(field))
    }

    @Test
    fun `calendar disable sets the flag and no events`() {
        val list = ProtoMessage.parse(CalendarSync.disable()).message(14)!!.message(2)!!
        assertEquals(true, list.bool(2))
        assertEquals(0, list.messages(1).size)
    }

    @Test
    fun `favourites are capped at ten`() {
        val contacts = (1..12).map { BandContact("Person $it", "+1555000$it") }
        val cmd = ProtoMessage.parse(Phonebook.setFavourites(contacts))
        assertEquals(21, cmd.int(1))
        assertEquals(7, cmd.int(2))
        val list = cmd.message(23)!!.message(4)!!.messages(1)
        assertEquals(10, list.size)
        assertEquals("Person 1", list[0].string(1))
        assertEquals("+15550001", list[0].string(2))
    }

    @Test
    fun `band lookup is parsed and answered`() {
        val ask = ProtoWriter().uint(1, 21).uint(2, 2).message(23, ProtoWriter().string(2, "+15550001")).toByteArray()
        assertEquals(Incoming.ContactLookup("+15550001"), Incoming.parse(21, 2, ask))
        val reply = ProtoMessage.parse(Phonebook.lookupReply(BandContact("Person 1", "+15550001")))
        assertEquals(3, reply.int(2))
        assertEquals("Person 1", reply.message(23)!!.message(3)!!.string(1))
    }
}
