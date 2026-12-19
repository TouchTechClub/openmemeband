package club.touchtech.openmemeband.diagnostics

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class LogRedactionTest {
    @Test
    fun `a full mac keeps only its last two bytes`() {
        assertEquals("Opening serial link to **:C3:07", LogRedaction.redact("Opening serial link to D4:3B:04:2A:C3:07"))
        assertEquals("address **:c3:07 lost", LogRedaction.redact("address d4:3b:04:2a:c3:07 lost"))
    }

    @Test
    fun `times, short macs and protocol numbers stay`() {
        val line = "2026-12-19 10:11:12.345 I Clock synced; mac 4A:81; reply 4/0 in 12:34:56"
        assertEquals(line, LogRedaction.redact(line, listOf("Xiaomi Smart Band 10 4A81")))
    }

    @Test
    fun `the chosen band's name becomes its model's name`() {
        val text = "Band chosen: true (Xiaomi Smart Band 10 4A81)\nOpening serial link to Xiaomi Smart Band 10 4A81\n"
        assertEquals(
            "Band chosen: true (Xiaomi Smart Band 10)\nOpening serial link to Xiaomi Smart Band 10\n",
            LogRedaction.redact(text, listOf("Xiaomi Smart Band 10 4A81")),
        )
    }

    @Test
    fun `a renamed band becomes band`() {
        val text = "Band chosen: true (Alex's tracker)\nI Opening serial link to Alex's tracker\nW Lost Alex's tracker after login\n"
        val out = LogRedaction.redact(text, listOf("Alex's tracker"))
        assertFalse("Alex" in out)
        assertEquals("Band chosen: true (band)\nI Opening serial link to band\nW Lost band after login\n", out)
    }

    @Test
    fun `an earlier band's name in an older line goes too`() {
        val text = "I Opening serial link to Sam's band 2\nI Opening serial link to Xiaomi Smart Band 11 C307\n"
        assertEquals(
            "I Opening serial link to band\nI Opening serial link to Xiaomi Smart Band 11\n",
            LogRedaction.redact(text, listOf("Xiaomi Smart Band 11 C307")),
        )
    }

    @Test
    fun `no band chosen leaves the report line as it is`() {
        assertEquals("Band chosen: false (-)", LogRedaction.redact("Band chosen: false (-)", listOf(null)))
    }
}
