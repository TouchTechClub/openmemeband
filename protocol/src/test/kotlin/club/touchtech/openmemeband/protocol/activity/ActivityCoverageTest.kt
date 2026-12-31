package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ActivityCoverageTest {
    private fun id(version: Int, type: Int, subtype: Int, detail: Int) = ActivityFileId(1_700_000_000L, 0, version, type, subtype, detail)

    @Test
    fun `files the parsers read are not flagged`() {
        assertNull(ActivityCoverage.notParsedYet(id(4, 0, 0, 0)))
        assertNull(ActivityCoverage.notParsedYet(id(6, 0, 0, 1)))
        assertNull(ActivityCoverage.notParsedYet(id(2, 0, 6, 0)))
        assertNull(ActivityCoverage.notParsedYet(id(2, 0, 3, 0)))
        assertNull(ActivityCoverage.notParsedYet(id(6, 0, 8, 0)))
        assertNull(ActivityCoverage.notParsedYet(id(3, 1, 1, 2)))
        assertNull(ActivityCoverage.notParsedYet(id(14, 1, 8, 1)))
        assertNull(ActivityCoverage.notParsedYet(id(6, 1, 8, 0)))
        assertNull(ActivityCoverage.notParsedYet(id(9, 1, 22, 0)))
        assertNull(ActivityCoverage.notParsedYet(id(5, 1, 22, 2)))
        assertNull(ActivityCoverage.notParsedYet(id(4, 1, 23, 2)))
        assertNull(ActivityCoverage.notParsedYet(id(3, 1, 11, 0)))
        assertNull(ActivityCoverage.notParsedYet(id(1, 1, 15, 1)))
        assertNull(ActivityCoverage.notParsedYet(id(2, 0, 9, 0)))
        assertNull(ActivityCoverage.notParsedYet(id(1, 1, 22, 3)))
    }

    @Test
    fun `newer versions and unknown kinds are named`() {
        assertEquals("daily details (type 0, subtype 0, v5)", ActivityCoverage.notParsedYet(id(5, 0, 0, 0)))
        assertEquals("daily summary (type 0, subtype 0, v7)", ActivityCoverage.notParsedYet(id(7, 0, 0, 1)))
        assertEquals("sleep stages (type 0, subtype 3, v3)", ActivityCoverage.notParsedYet(id(3, 0, 3, 0)))
        assertEquals("sleep details (type 0, subtype 8, v7)", ActivityCoverage.notParsedYet(id(7, 0, 8, 0)))
        assertEquals("workout GPS (type 1, subtype 1, v4)", ActivityCoverage.notParsedYet(id(4, 1, 1, 2)))
        assertEquals("workout GPS (type 1, subtype 23, v5)", ActivityCoverage.notParsedYet(id(5, 1, 23, 2)))
        assertEquals("workout summary (type 1, subtype 8, v15)", ActivityCoverage.notParsedYet(id(15, 1, 8, 1)))
        assertEquals("workout summary (type 1, subtype 9, v9)", ActivityCoverage.notParsedYet(id(9, 1, 9, 1)))
        assertEquals("workout summary (type 1, subtype 18, v5)", ActivityCoverage.notParsedYet(id(5, 1, 18, 1)))
        assertEquals("workout details (type 1, subtype 22, v10)", ActivityCoverage.notParsedYet(id(10, 1, 22, 0)))
        assertEquals("workout details (type 1, subtype 8, v7)", ActivityCoverage.notParsedYet(id(7, 1, 8, 0)))
        // The older elliptical details have a layout we don't know.
        assertEquals("workout details (type 1, subtype 11, v2)", ActivityCoverage.notParsedYet(id(2, 1, 11, 0)))
        assertEquals("health alerts (type 0, subtype 9, v1)", ActivityCoverage.notParsedYet(id(1, 0, 9, 0)))
        assertEquals("workout HR recovery (type 1, subtype 22, v2)", ActivityCoverage.notParsedYet(id(2, 1, 22, 3)))
        assertEquals("other (type 0, subtype 10, v1)", ActivityCoverage.notParsedYet(id(1, 0, 10, 0)))
    }

    @Test
    fun `nap files reach the sleep parser, subtype 7 stays raw`() {
        assertEquals(ActivityKind.SLEEP_NAP, id(2, 0, 2, 0).kind)
        assertEquals(ActivityKind.OTHER, id(5, 0, 7, 0).kind)
        assertEquals(ActivityKind.OTHER, id(5, 0, 7, 1).kind)
        assertNull(ActivityCoverage.notParsedYet(id(2, 0, 2, 0)))
        assertEquals("other (type 0, subtype 7, v5)", ActivityCoverage.notParsedYet(id(5, 0, 7, 0)))
        assertFalse(SleepParsers.supports(7, 5))
        assertEquals("nap sleep (type 0, subtype 2, v1)", ActivityCoverage.notParsedYet(id(1, 0, 2, 0)))
    }

    @Test
    fun `stored sleep files worth parsing again`() {
        assertTrue(ActivityCoverage.readableSleep(id(6, 0, 8, 1)))
        assertTrue(ActivityCoverage.readableSleep(id(2, 0, 2, 0)))
        assertFalse(ActivityCoverage.readableSleep(id(4, 0, 7, 0)))
        assertTrue(ActivityCoverage.readableSleep(id(2, 0, 3, 0)))
        assertFalse(ActivityCoverage.readableSleep(id(7, 0, 8, 0)))
        assertFalse(ActivityCoverage.readableSleep(id(4, 0, 0, 0)))
        assertFalse(ActivityCoverage.readableSleep(id(4, 1, 8, 0)))
    }

    @Test
    fun `stored alert and recovery files worth parsing again`() {
        assertTrue(ActivityCoverage.readableAlert(id(2, 0, 9, 0)))
        assertTrue(ActivityCoverage.readableAlert(id(1, 1, 8, 3)))
        assertFalse(ActivityCoverage.readableAlert(id(1, 0, 9, 0)))
        assertFalse(ActivityCoverage.readableAlert(id(2, 0, 8, 1)))
    }

    @Test
    fun `sleep support matches what the parser returns`() {
        val empty = ByteArray(64)
        for (subtype in listOf(2, 3, 7, 8, 9)) {
            for (version in 0..7) {
                val fileId = id(version, 0, subtype, 0)
                val file = ActivityFile(fileId, fileId.toBytes() + byteArrayOf(0) + empty + ByteArray(4))
                val parsed = runCatching { SleepParsers.parse(file) }.getOrNull()
                if (!SleepParsers.supports(subtype, version)) assertNull(parsed, "subtype $subtype v$version")
            }
        }
    }
}
