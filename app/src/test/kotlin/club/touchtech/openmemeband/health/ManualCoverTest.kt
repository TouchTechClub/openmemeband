package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.ActivityFileId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ManualCoverTest {
    private val t = 1_700_000_000L

    private fun u32(v: Long) = ByteArray(4) { (v shr (8 * it)).toByte() }

    /** A version 2 file with one heart-rate reading at each of [times]. */
    private fun file(vararg times: Long): ByteArray {
        val id = ActivityFileId(t, zoneQuarterHours = 0, version = 2, type = 0, subtype = 6, detailType = 0).toBytes()
        val body = times.fold(ByteArray(0)) { b, time -> b + u32(time) + byteArrayOf(0x11, 70) }
        return id + 0 + body + ByteArray(4)
    }

    @Test
    fun `a file covers its first to its last reading`() {
        assertEquals(t + 60..t + 7200, manualCover(file(t + 7200, t + 60, t + 600)))
        assertEquals(t + 60..t + 60, manualCover(file(t + 60)))
    }

    @Test
    fun `a damaged time does not stretch the cover`() {
        assertEquals(t + 60..t + 600, manualCover(file(5, t + 60, t + 600, 4_000_000_000)))
    }

    @Test
    fun `no readings cover nothing`() {
        assertNull(manualCover(file()))
        assertNull(manualCover(ByteArray(3)))
    }
}
