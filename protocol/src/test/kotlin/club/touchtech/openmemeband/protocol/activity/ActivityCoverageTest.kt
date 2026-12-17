package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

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
    }

    @Test
    fun `newer versions and unknown kinds are named`() {
        assertEquals("daily details (type 0, subtype 0, v5)", ActivityCoverage.notParsedYet(id(5, 0, 0, 0)))
        assertEquals("daily summary (type 0, subtype 0, v7)", ActivityCoverage.notParsedYet(id(7, 0, 0, 1)))
        assertEquals("sleep stages (type 0, subtype 3, v3)", ActivityCoverage.notParsedYet(id(3, 0, 3, 0)))
        assertEquals("sleep details (type 0, subtype 8, v7)", ActivityCoverage.notParsedYet(id(7, 0, 8, 0)))
        assertEquals("workout GPS (type 1, subtype 1, v4)", ActivityCoverage.notParsedYet(id(4, 1, 1, 2)))
        assertEquals("other (type 0, subtype 9, v1)", ActivityCoverage.notParsedYet(id(1, 0, 9, 0)))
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
