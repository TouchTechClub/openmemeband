package club.touchtech.openmemeband.protocol.activity

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SleepInsightsTest {
    private val zone = ZoneOffset.UTC

    private fun night(
        bed: String,
        wake: String,
        asleepMin: Int? = null,
        deep: Int? = 90,
        light: Int? = 240,
        rem: Int? = 90,
        awake: Int? = 10,
        score: Int? = 82,
        hr: Int? = 56,
        spo2: Int? = 97,
        hrv: Int? = 48,
    ): SleepInsights.Night {
        val bedDt = LocalDateTime.parse(bed)
        val wakeDt = LocalDateTime.parse(wake)
        val s = bedDt.toEpochSecond(zone)
        val e = wakeDt.toEpochSecond(zone)
        val asleep = asleepMin ?: listOfNotNull(deep, light, rem).takeIf { it.isNotEmpty() }?.sum() ?: ((e - s) / 60).toInt()
        return SleepInsights.Night(
            wakeDate = wakeDt.toLocalDate(),
            bedtime = s,
            wakeTime = e,
            asleepMin = asleep,
            deepMin = deep,
            lightMin = light,
            remMin = rem,
            awakeMin = awake,
            score = score,
            avgHr = hr,
            avgSpo2 = spo2,
            hrvMs = hrv,
        )
    }

    @Test
    fun `empty period returns empty summary and null schedule window`() {
        val summary = SleepInsights.summarize(emptyList(), zone)
        assertEquals(0, summary.totalNights)
        assertEquals(0, summary.scoredNights)
        assertNull(summary.avgAsleepMin)
        assertNull(summary.avgScore)
        assertNull(summary.avgBedtimeMin)
        assertNull(summary.regularity)
        assertNull(SleepInsights.scheduleWindow(emptyList(), zone))
    }

    @Test
    fun `averages use scored nights when present and exclude unscored nights`() {
        val nights = listOf(
            night("2026-12-01T23:00:00", "2026-12-02T07:00:00", asleepMin = 450, deep = 90, light = 270, rem = 90, score = 86),
            night("2026-12-02T23:00:00", "2026-12-03T07:00:00", asleepMin = 470, deep = 110, light = 260, rem = 100, score = 90),
            // Unscored night (no stage breakdown): must not skew scored-night averages.
            night("2026-12-04T02:00:00", "2026-12-04T06:00:00", asleepMin = 240, deep = null, light = null, rem = null, awake = null, score = null),
        )
        val summary = SleepInsights.summarize(nights, zone)
        assertEquals(3, summary.totalNights)
        assertEquals(2, summary.scoredNights)
        assertTrue(summary.averagedOverScored)
        assertEquals(2, summary.averagedNights)
        assertEquals(460, summary.avgAsleepMin)
        assertEquals(88, summary.avgScore)
        assertEquals(100, summary.avgDeepMin)
        assertEquals(95, summary.avgRemMin)
        assertEquals(23 * 60, summary.avgBedtimeMin)
        assertEquals(7 * 60, summary.avgWakeMin)
    }

    @Test
    fun `falls back to all nights when no nights are scored`() {
        val nights = listOf(
            night("2026-12-01T23:00:00", "2026-12-02T06:00:00", asleepMin = 420, deep = null, light = null, rem = null, awake = null, score = null),
            night("2026-12-02T23:30:00", "2026-12-03T07:30:00", asleepMin = 480, deep = null, light = null, rem = null, awake = null, score = null),
        )
        val summary = SleepInsights.summarize(nights, zone)
        assertEquals(2, summary.totalNights)
        assertEquals(0, summary.scoredNights)
        assertFalse(summary.averagedOverScored)
        assertEquals(2, summary.averagedNights)
        assertEquals(450, summary.avgAsleepMin)
        assertNull(summary.avgScore)
        assertNull(summary.avgDeepMin)
        assertEquals(23 * 60 + 15, summary.avgBedtimeMin)
    }

    @Test
    fun `circular clock mean and earliest-latest wrap cleanly across midnight`() {
        assertEquals(0, SleepInsights.circularMeanMinute(listOf(23 * 60 + 30, 30)))
        assertEquals(23 * 60 + 15, SleepInsights.circularMeanMinute(listOf(23 * 60, 23 * 60 + 30)))
        assertEquals(30, SleepInsights.signedMinuteDiff(15, 23 * 60 + 45))
        assertEquals(-30, SleepInsights.signedMinuteDiff(23 * 60 + 15, 23 * 60 + 45))

        val nights = listOf(
            night("2026-12-01T22:45:00", "2026-12-02T06:30:00"),
            night("2026-12-02T23:30:00", "2026-12-03T07:00:00"),
            night("2026-12-04T00:15:00", "2026-12-04T07:30:00"),
        )
        val summary = SleepInsights.summarize(nights, zone)
        assertEquals(23 * 60 + 30, summary.avgBedtimeMin)
        assertEquals(22 * 60 + 45, summary.earliestBedtimeMin)
        assertEquals(15, summary.latestBedtimeMin)
        // Spread of (-45, 0, +45) is sqrt((2025 + 0 + 2025) / 3) = 36.7 -> 37 min (MODERATE).
        assertEquals(37, summary.bedtimeSpreadMin)
        assertEquals(SleepInsights.Regularity.MODERATE, summary.regularity)
    }

    @Test
    fun `regularity requires at least three nights and classifies steady, moderate, variable`() {
        val two = listOf(
            night("2026-12-01T23:00:00", "2026-12-02T07:00:00"),
            night("2026-12-02T23:05:00", "2026-12-03T07:00:00"),
        )
        assertNull(SleepInsights.summarize(two, zone).regularity)
        assertNull(SleepInsights.summarize(two, zone).bedtimeSpreadMin)

        val steady = listOf(
            night("2026-12-01T23:00:00", "2026-12-02T07:00:00"),
            night("2026-12-02T23:10:00", "2026-12-03T07:05:00"),
            night("2026-12-03T22:50:00", "2026-12-04T06:55:00"),
        )
        assertEquals(SleepInsights.Regularity.STEADY, SleepInsights.summarize(steady, zone).regularity)

        val variable = listOf(
            night("2026-12-01T22:00:00", "2026-12-02T06:00:00"),
            night("2026-12-03T01:30:00", "2026-12-03T08:30:00"),
            night("2026-12-03T22:30:00", "2026-12-04T06:30:00"),
        )
        val varSummary = SleepInsights.summarize(variable, zone)
        assertEquals(SleepInsights.Regularity.VARIABLE, varSummary.regularity)
        assertTrue((varSummary.bedtimeSpreadMin ?: 0) > SleepInsights.MODERATE_MAX_SD_MIN)
    }

    @Test
    fun `weekend vs weekday bedtime shift and duration delta`() {
        // 2026-12-03 is Thu (weekday), 2026-12-04 is Fri (weekday), 2026-12-05 is Sat (weekend), 2026-12-06 is Sun (weekend).
        val nights = listOf(
            night("2026-12-02T23:00:00", "2026-12-03T06:00:00", asleepMin = 400, score = 78),
            night("2026-12-03T23:00:00", "2026-12-04T06:00:00", asleepMin = 420, score = 80),
            night("2026-12-05T00:00:00", "2026-12-05T08:30:00", asleepMin = 480, score = 91),
            night("2026-12-06T00:00:00", "2026-12-06T08:30:00", asleepMin = 500, score = 88),
        )
        val summary = SleepInsights.summarize(nights, zone)
        assertEquals(60, summary.weekendBedtimeShiftMin)
        assertEquals(80, summary.weekendDurationDeltaMin)
        assertEquals(LocalDate.of(2026, 12, 6), summary.longestNight?.wakeDate)
        assertEquals(LocalDate.of(2026, 12, 3), summary.shortestNight?.wakeDate)
        assertEquals(LocalDate.of(2026, 12, 5), summary.bestScoredNight?.wakeDate)
    }

    @Test
    fun `period comparison computes duration, score and regularity deltas`() {
        val prev = SleepInsights.summarize(
            listOf(
                night("2026-11-24T23:00:00", "2026-11-25T06:30:00", asleepMin = 420, score = 78),
                night("2026-11-25T23:30:00", "2026-11-26T07:00:00", asleepMin = 420, score = 80),
                night("2026-11-26T22:30:00", "2026-11-27T06:00:00", asleepMin = 420, score = 82),
            ),
            zone,
        )
        val curr = SleepInsights.summarize(
            listOf(
                night("2026-12-01T23:00:00", "2026-12-02T07:00:00", asleepMin = 450, score = 84),
                night("2026-12-02T23:05:00", "2026-12-03T07:05:00", asleepMin = 450, score = 86),
                night("2026-12-03T22:55:00", "2026-12-04T06:55:00", asleepMin = 450, score = 88),
            ),
            zone,
        )
        val delta = SleepInsights.compare(curr, prev)
        assertNotNull(delta)
        assertEquals(30, delta.asleepMinDelta)
        assertEquals(6, delta.scoreDelta)
        assertTrue((delta.bedtimeSpreadDelta ?: 0) < 0)
        assertNull(SleepInsights.compare(curr, SleepInsights.Summary()))
    }

    @Test
    fun `scheduleWindow handles midnight crossing and daytime shift schedules`() {
        val overnight = listOf(
            night("2026-12-01T23:15:00", "2026-12-02T06:45:00"),
            night("2026-12-03T00:15:00", "2026-12-03T07:45:00"),
        )
        val win = SleepInsights.scheduleWindow(overnight, zone)
        assertNotNull(win)
        assertEquals(0, win.clockMinuteAt(win.topOffsetMin) % 60)
        assertEquals(0, win.clockMinuteAt(win.bottomOffsetMin) % 60)
        assertTrue(win.spanMin >= 8 * 60)
        win.barsByDate.values.forEach { bar ->
            assertTrue(bar.startOffsetMin >= win.topOffsetMin)
            assertTrue(bar.endOffsetMin <= win.bottomOffsetMin)
            assertTrue(bar.endOffsetMin > bar.startOffsetMin)
            assertTrue(win.fraction(bar.startOffsetMin) in 0f..1f)
            assertTrue(win.fraction(bar.endOffsetMin) in 0f..1f)
        }

        // Shift worker sleeping 09:00 -> 16:30.
        val daytime = listOf(
            night("2026-12-02T08:45:00", "2026-12-02T16:15:00"),
            night("2026-12-03T09:15:00", "2026-12-03T16:45:00"),
        )
        val daySummary = SleepInsights.summarize(daytime, zone)
        assertEquals(9 * 60, daySummary.avgBedtimeMin)
        assertEquals(16 * 60 + 30, daySummary.avgWakeMin)
        val dayWin = SleepInsights.scheduleWindow(daytime, zone, daySummary.avgBedtimeMin, daySummary.avgWakeMin)
        assertNotNull(dayWin)
        assertEquals(9 * 60, dayWin.clockMinuteAt(dayWin.avgBedOffsetMin))
        assertEquals(16 * 60 + 30, dayWin.clockMinuteAt(dayWin.avgWakeOffsetMin))
    }
}
