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
            remMin = rem,
            score = score,
            avgHr = hr,
            avgSpo2 = spo2,
            hrvMs = hrv,
        )
    }

    @Test
    fun `empty period returns empty summary`() {
        val summary = SleepInsights.summarize(emptyList(), zone)
        assertEquals(0, summary.totalNights)
        assertEquals(0, summary.scoredNights)
        assertNull(summary.avgAsleepMin)
        assertNull(summary.avgScore)
        assertNull(summary.avgBedtimeMin)
        assertNull(summary.bedtimes)
        assertNull(summary.regularity)
    }

    @Test
    fun `averages use scored nights when present and exclude unscored nights`() {
        val nights = listOf(
            night("2026-12-01T23:00:00", "2026-12-02T07:00:00", asleepMin = 450, deep = 90, light = 270, rem = 90, score = 86),
            night("2026-12-02T23:00:00", "2026-12-03T07:00:00", asleepMin = 470, deep = 110, light = 260, rem = 100, score = 90),
            // Unscored night (no stage breakdown): must not skew scored-night averages.
            night("2026-12-04T02:00:00", "2026-12-04T06:00:00", asleepMin = 240, deep = null, light = null, rem = null, score = null),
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
            night("2026-12-01T23:00:00", "2026-12-02T06:00:00", asleepMin = 420, deep = null, light = null, rem = null, score = null),
            night("2026-12-02T23:30:00", "2026-12-03T07:30:00", asleepMin = 480, deep = null, light = null, rem = null, score = null),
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
        assertEquals(22 * 60 + 45, summary.bedtimes?.earliestMin)
        assertEquals(15, summary.bedtimes?.latestMin)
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
    fun `best scored night needs two scores and prefers the later of equals`() {
        val nights = listOf(
            night("2026-12-02T23:00:00", "2026-12-03T06:00:00", score = 91),
            night("2026-12-03T23:00:00", "2026-12-04T06:00:00", score = 80),
            night("2026-12-05T00:00:00", "2026-12-05T08:30:00", score = 91),
        )
        assertEquals(LocalDate.of(2026, 12, 5), SleepInsights.summarize(nights, zone).bestScoredNight?.wakeDate)
        assertNull(SleepInsights.summarize(nights.take(1), zone).bestScoredNight)
    }

    @Test
    fun `period comparison computes duration and score deltas`() {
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
        assertNull(SleepInsights.compare(curr, SleepInsights.Summary()))
    }

    @Test
    fun `clock range places times from earliest to latest across midnight`() {
        // 22:45, 23:30 and 00:15: average 23:30, spread 37 min.
        val range = assertNotNull(SleepInsights.clockRange(listOf(23 * 60 + 30, 15, 22 * 60 + 45)))
        assertEquals(22 * 60 + 45, range.earliestMin)
        assertEquals(15, range.latestMin)
        assertEquals(37, range.spreadMin)
        assertEquals(0f, range.fraction(22 * 60 + 45))
        assertEquals(0.5f, range.fraction(23 * 60 + 30))
        assertEquals(1f, range.fraction(15))
        val usual = assertNotNull(range.usual)
        assertEquals(8f / 90, usual.first, 0.001f)
        assertEquals(82f / 90, usual.second, 0.001f)
    }

    @Test
    fun `clock range works for daytime sleep`() {
        val daytime = listOf(
            night("2026-12-02T08:45:00", "2026-12-02T16:15:00"),
            night("2026-12-03T09:15:00", "2026-12-03T16:45:00"),
        )
        val summary = SleepInsights.summarize(daytime, zone)
        assertEquals(9 * 60, summary.avgBedtimeMin)
        assertEquals(16 * 60 + 30, summary.avgWakeMin)
        assertEquals(8 * 60 + 45, summary.bedtimes?.earliestMin)
        assertEquals(16 * 60 + 45, summary.wakeUps?.latestMin)
    }

    @Test
    fun `clock range without enough nights or without a range`() {
        val two = assertNotNull(SleepInsights.clockRange(listOf(23 * 60, 23 * 60 + 20)))
        assertTrue(two.hasRange)
        assertNull(two.spreadMin)
        assertNull(two.usual)

        // The same time every night: steady, but nothing to draw a scale between.
        val same = assertNotNull(SleepInsights.clockRange(listOf(1380, 1380, 1380)))
        assertFalse(same.hasRange)
        assertEquals(0, same.spreadMin)
        assertNull(same.usual)
        assertEquals(0.5f, same.fraction(1380))

        assertNull(SleepInsights.clockRange(emptyList()))
    }
}
