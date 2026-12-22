package club.touchtech.openmemeband.protocol.activity

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SleepDaysTest {
    private val zone = ZoneOffset.UTC

    private fun entry(id: String, start: String, end: String, asleepMin: Int? = null, nap: Boolean = false): SleepDays.Entry<String> {
        val s = LocalDateTime.parse(start).toEpochSecond(zone)
        val e = LocalDateTime.parse(end).toEpochSecond(zone)
        return SleepDays.Entry(id, s, e, asleepMin ?: ((e - s) / 60).toInt(), nap)
    }

    @Test
    fun mainNightAndDaytimeNapShareOneDay() {
        val days = SleepDays.group(
            listOf(
                entry("night", "2026-12-01T23:00:00", "2026-12-02T06:30:00"),
                entry("nap", "2026-12-02T14:00:00", "2026-12-02T14:40:00", nap = true),
            ),
            zone,
        )
        assertEquals(1, days.size)
        assertEquals(LocalDate.of(2026, 12, 2), days[0].date)
        assertEquals("night", days[0].main)
        assertEquals(listOf("nap"), days[0].extras)
    }

    @Test
    fun splitNightWithTwoNonNapSessionsMergesIntoOneDay() {
        val days = SleepDays.group(
            listOf(
                entry("part1", "2026-12-01T23:00:00", "2026-12-02T03:30:00", nap = false),
                entry("part2", "2026-12-02T04:15:00", "2026-12-02T07:00:00", nap = false),
            ),
            zone,
        )
        assertEquals(1, days.size)
        assertEquals(LocalDate.of(2026, 12, 2), days[0].date)
        assertEquals("part1", days[0].main)
        assertEquals(listOf("part2"), days[0].extras)
    }

    @Test
    fun lateEveningNapBeforeMidnightAttachesToFollowingMainNight() {
        val days = SleepDays.group(
            listOf(
                entry("prevNight", "2026-11-30T23:00:00", "2026-12-01T06:30:00"),
                entry("preSleep", "2026-12-01T22:15:00", "2026-12-01T23:15:00", nap = false),
                entry("mainNight", "2026-12-02T00:05:00", "2026-12-02T06:45:00", nap = false),
            ),
            zone,
        )
        assertEquals(2, days.size)
        assertEquals(LocalDate.of(2026, 12, 1), days[0].date)
        assertEquals("prevNight", days[0].main)
        assertEquals(emptyList(), days[0].extras)

        assertEquals(LocalDate.of(2026, 12, 2), days[1].date)
        assertEquals("mainNight", days[1].main)
        assertEquals(listOf("preSleep"), days[1].extras)
    }

    @Test
    fun napOnlyDayUsesLongestNapAsMain() {
        val days = SleepDays.group(
            listOf(
                entry("short", "2026-12-02T13:00:00", "2026-12-02T13:25:00", nap = true),
                entry("longer", "2026-12-02T16:00:00", "2026-12-02T17:10:00", nap = true),
            ),
            zone,
        )
        assertEquals(1, days.size)
        assertEquals("longer", days[0].main)
        assertEquals(listOf("short"), days[0].extras)
    }

    @Test
    fun shortSleepsUnderThreeHoursAreTreatedAsNaps() {
        assertTrue(SleepDays.isNap(nap = false, asleepMin = 179))
        assertFalse(SleepDays.isNap(nap = false, asleepMin = 180))
        assertTrue(SleepDays.isNap(nap = true, asleepMin = 240))

        val days = SleepDays.group(
            listOf(
                entry("shortNight", "2026-12-02T01:00:00", "2026-12-02T03:00:00", asleepMin = 120, nap = false),
                entry("mainNight", "2026-12-02T04:00:00", "2026-12-02T09:00:00", asleepMin = 300, nap = false),
            ),
            zone,
        )
        assertEquals(1, days.size)
        assertEquals("mainNight", days[0].main)
        assertEquals(listOf("shortNight"), days[0].extras)
    }
}
