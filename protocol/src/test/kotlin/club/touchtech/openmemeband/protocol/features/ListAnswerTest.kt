package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ListAnswerTest {
    private fun statusOnly(type: Int, subtype: Int, status: Int) = ProtoWriter().uint(1, type).uint(2, subtype).uint(100, status).toByteArray()

    @Test
    fun `a list read answered with only a status keeps the status`() {
        assertEquals(Incoming.AlarmList(emptyList(), 0, 1), Incoming.parse(17, 0, statusOnly(17, 0, 1)))
        assertEquals(Incoming.WorldClockList(emptyList(), 1), Incoming.parse(17, 10, statusOnly(17, 10, 1)))
        assertEquals(Incoming.TaskList(emptyList(), 50, 1), Incoming.parse(17, 14, statusOnly(17, 14, 1)))
        assertEquals(Incoming.AppList(emptyList(), 1), Incoming.parse(20, 0, statusOnly(20, 0, 1)))
    }

    @Test
    fun `a list without a status reads as before`() {
        val empty = ProtoWriter().uint(1, 17).uint(2, 0).toByteArray()
        assertEquals(Incoming.AlarmList(emptyList(), 0), Incoming.parse(17, 0, empty))
        assertNull((Incoming.parse(20, 0, ProtoWriter().uint(1, 20).uint(2, 0).toByteArray()) as Incoming.AppList).status)
    }

    @Test
    fun `only not supported with no list counts as a refusal`() {
        assertEquals(true, Incoming.listAnswer(null, empty = true))
        assertEquals(true, Incoming.listAnswer(0, empty = true))
        assertEquals(false, Incoming.listAnswer(1, empty = true))
        assertNull(Incoming.listAnswer(1, empty = false))
        assertNull(Incoming.listAnswer(2, empty = true))
        assertNull(Incoming.listAnswer(-1, empty = true))
    }
}
