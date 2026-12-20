package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PhoneUsageRequestTest {
    private fun command(subtype: Int) = ProtoWriter().uint(1, 23).uint(2, subtype).toByteArray()

    @Test
    fun `23-17 and 23-18 are the band asking to start and stop phone-usage stats`() {
        assertEquals(Incoming.PhoneUsageRequest(start = true), Incoming.parse(23, 17, command(17)))
        assertEquals(Incoming.PhoneUsageRequest(start = false), Incoming.parse(23, 18, command(18)))
    }

    @Test
    fun `other interconnection commands stay unhandled`() {
        assertNull(Incoming.parse(23, 0, command(0)))
        assertNull(Incoming.parse(23, 20, command(20)))
    }
}
