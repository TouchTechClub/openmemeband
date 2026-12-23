package club.touchtech.openmemeband.ui.band

import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class BatteryAxisTest {
    private val zone = ZoneId.of("Europe/London")

    private fun at(text: String) = LocalDateTime.parse(text).atZone(zone).toEpochSecond()

    private fun ticks(from: String, to: String) =
        axisTicks(at(from), at(to), zone).map { java.time.Instant.ofEpochSecond(it).atZone(zone).toLocalDateTime().toString() }

    @Test
    fun `hours under a day, days under a week`() {
        assertEquals(listOf("2026-05-04T08:00", "2026-05-04T10:00", "2026-05-04T12:00"), ticks("2026-05-04T07:10", "2026-05-04T13:30"))
        assertEquals(listOf("2026-05-04T12:00", "2026-05-04T18:00", "2026-05-05T00:00", "2026-05-05T06:00"), ticks("2026-05-04T10:00", "2026-05-05T10:00"))
        assertEquals(listOf("2026-05-05T00:00", "2026-05-06T00:00", "2026-05-07T00:00"), ticks("2026-05-04T10:00", "2026-05-07T10:00"))
    }

    @Test
    fun `weeks back from today under a month, at midnight on both sides of a clock change`() {
        assertEquals(
            listOf("2026-03-11T00:00", "2026-03-18T00:00", "2026-03-25T00:00", "2026-04-01T00:00", "2026-04-08T00:00"),
            ticks("2026-03-09T09:00", "2026-04-08T09:00"),
        )
    }
}
