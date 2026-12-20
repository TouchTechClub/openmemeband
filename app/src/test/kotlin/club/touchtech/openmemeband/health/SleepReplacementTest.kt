package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.mifitness.MiFitnessExport
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class SleepReplacementTest {
    private val t = 1_700_000_000L
    private val nap = SleepReplacement.Stored(t - 600, source = 2, nap = true)
    private val night = SleepReplacement.Stored(t - 3600, source = 3, nap = false)
    private val imported = SleepReplacement.Stored(t - 3600, source = MiFitnessExport.SLEEP_SOURCE, nap = false)

    @Test
    fun `a sleep without length replaces nothing`() {
        // An equal-rank nap or an import would give way to a real sleep, but not to one of zero length.
        assertNull(SleepReplacement.replaced(t, t, source = 2, nap = true, listOf(nap)))
        assertNull(SleepReplacement.replaced(t, t, source = 3, nap = false, listOf(imported)))
        assertNull(SleepReplacement.replaced(t, t - 60, source = 8, nap = false, listOf(nap)))
        assertNull(SleepReplacement.replaced(t, t, source = 8, nap = false, emptyList()))
    }

    @Test
    fun `a sleep replaces weaker or equal overlapping ones`() {
        assertEquals(listOf(nap.start), SleepReplacement.replaced(t, t + 1200, source = 2, nap = true, listOf(nap)))
        assertEquals(listOf(imported.start, nap.start), SleepReplacement.replaced(t, t + 1200, source = 8, nap = false, listOf(imported, nap)))
        assertEquals(emptyList<Long>(), SleepReplacement.replaced(t, t + 1200, source = 2, nap = true, emptyList()))
    }

    @Test
    fun `a stronger stored sleep keeps the new one out`() {
        assertNull(SleepReplacement.replaced(t, t + 1200, source = 2, nap = true, listOf(night)))
        assertNull(SleepReplacement.replaced(t, t + 1200, source = 8, nap = false, listOf(nap, night)))
        assertNull(SleepReplacement.replaced(t, t + 1200, source = MiFitnessExport.SLEEP_SOURCE, nap = false, listOf(nap)))
    }
}
