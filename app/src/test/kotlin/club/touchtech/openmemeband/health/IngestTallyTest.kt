package club.touchtech.openmemeband.health

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class IngestTallyTest {
    private fun tally(vararg outcomes: IngestOutcome) = IngestTally().apply { outcomes.forEach { this += it } }

    @Test
    fun `a batch is complete when nothing failed`() {
        assertTrue(IngestTally().complete)
        // Damaged and unknown files are permanent: trying again won't change them.
        val t = tally(IngestOutcome.PARSED, IngestOutcome.MALFORMED, IngestOutcome.NOT_PARSED)
        t.unreadable()
        assertTrue(t.complete)
        assertEquals("1 parsed, 2 malformed, 1 not parsed, 0 failed", t.toString())
    }

    @Test
    fun `one failure keeps the batch open`() {
        val t = tally(IngestOutcome.PARSED, IngestOutcome.FAILED, IngestOutcome.PARSED)
        assertFalse(t.complete)
        assertEquals(2, t.parsed)
        assertEquals(1, t.failed)
    }
}
