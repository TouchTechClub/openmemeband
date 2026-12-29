package club.touchtech.openmemeband.health

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class HealthConnectStartTest {
    @Test
    fun `a failed try does not move the start of the next export`() {
        assertEquals(1_000L, sentUntil(sent = 1_000, lastTry = 9_000, lastResult = "Failed: IOException"))
        assertEquals(0L, sentUntil(sent = 0, lastTry = 9_000, lastResult = "Failed: IOException"))
    }

    @Test
    fun `without a stored start point the last try counts only when it worked`() {
        assertEquals(9_000L, sentUntil(sent = null, lastTry = 9_000, lastResult = "Exported 3 steps"))
        assertEquals(0L, sentUntil(sent = null, lastTry = 9_000, lastResult = "Failed after Nothing to export: IOException"))
        assertEquals(0L, sentUntil(sent = null, lastTry = 0, lastResult = null))
    }
}
