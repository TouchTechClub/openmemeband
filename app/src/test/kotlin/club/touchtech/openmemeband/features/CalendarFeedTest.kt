package club.touchtech.openmemeband.features

import java.time.Instant
import java.time.ZoneId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class CalendarFeedTest {
    @Test
    fun `an all-day event starts and ends at midnight where the phone is`() {
        val end = Instant.parse("2026-12-27T00:00:00Z").toEpochMilli()
        assertEquals(Instant.parse("2026-12-26T18:30:00Z").epochSecond, localMidnight(end, ZoneId.of("Asia/Kolkata")))
        assertEquals(Instant.parse("2026-12-27T05:00:00Z").epochSecond, localMidnight(end, ZoneId.of("America/New_York")))
        assertEquals(end / 1000, localMidnight(end, ZoneId.of("UTC")))
    }
}
