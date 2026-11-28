package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import kotlin.test.Test
import kotlin.test.assertEquals

class WorldClocksTest {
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
}
