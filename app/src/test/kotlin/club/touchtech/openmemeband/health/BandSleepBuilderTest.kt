package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.BandHrv
import club.touchtech.openmemeband.protocol.activity.HrvSpread
import club.touchtech.openmemeband.protocol.features.BandHrvNight
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BandSleepBuilderTest {
    private fun at(day: Int, hour: Int, minute: Int = 0) = LocalDateTime.of(2026, 3, day, hour, minute).toEpochSecond(ZoneOffset.UTC)

    private fun sleep(start: Long, end: Long, nap: Boolean = false, deep: Int? = 60, light: Int? = 240, rem: Int? = 60) =
        HealthStore.Sleep(start, end, tz = 0, deep, light, rem, awakeMin = 5, score = null, avgHr = 55, avgSpo2 = null, nap = nap)

    private fun night(day: Int) = sleep(at(day, 0), at(day, 7))

    private fun days(sleeps: List<HealthStore.Sleep>, days: Int, now: Long, settle: Long = BandSleepSource.SETTLE_S) =
        BandSleepBuilder.days(sleeps, days, now, ZoneOffset.UTC, settle)

    @Test
    fun `takes the last wake-up days, today included`() {
        val all = (1..10).map(::night)
        assertEquals((4..10).map { LocalDate.of(2026, 3, it) }, days(all, 7, at(10, 12)).map { it.date })
        assertEquals(listOf(night(10)), days(all, 1, at(10, 12)).map { it.main })
        // Not slept yet today: a one-day band gets nothing new.
        assertTrue(days(all, 1, at(11, 1)).isEmpty())
        assertTrue(days(emptyList(), 7, at(10, 12)).isEmpty())
    }

    @Test
    fun `a sleep that just ended waits`() {
        val all = listOf(night(9), night(10))
        assertEquals(1, days(all, 7, at(10, 7, 29)).size)
        assertEquals(2, days(all, 7, at(10, 7, 30)).size)
        assertEquals(2, days(all, 7, at(10, 7, 1), settle = 0).size)
    }

    @Test
    fun `a nap stays with its day`() {
        val nap = sleep(at(10, 14), at(10, 15), nap = true, deep = 0, light = 55, rem = 0)
        val day = days(listOf(nap, night(10)), 1, at(10, 20)).single()
        assertEquals(night(10), day.main)
        assertEquals(listOf(nap), day.extras)
    }

    @Test
    fun `time asleep falls back to the whole sleep`() {
        assertEquals(360 * 60, BandSleepBuilder.night(night(10), 80, null).asleepSec)
        val plain = BandSleepBuilder.night(sleep(at(10, 0), at(10, 7), deep = null, light = null, rem = null), null, null)
        assertEquals(7 * 3600, plain.asleepSec)
        assertNull(plain.score)
        assertNull(plain.efficiencyPct)
    }

    @Test
    fun `hrv from the band or the app, or none`() {
        val band = BandHrv(average = 42, standardDeviation = 8, median = 41, lowerPercentile = 35, upperPercentile = 48, time = 500)
        assertEquals(BandHrvNight(500, 42, 8, 41, 48, 41, 35), BandSleepBuilder.hrv(band, sleepEnd = 900))
        assertEquals(BandHrvNight(900, 42, 0, 42, 42, 42, 42), BandSleepBuilder.hrv(BandHrv(average = 42), sleepEnd = 900))
        assertNull(BandSleepBuilder.hrv(BandHrv(median = 41), sleepEnd = 900))

        val spread = HrvSpread(mean = 44.6, sd = 9.4, lower = 35.2, upper = 50.7)
        assertEquals(BandHrvNight(900, 45, 9, 41, 51, 41, 35), BandSleepBuilder.hrv(41.3, spread, sleepEnd = 900))
        assertNull(BandSleepBuilder.hrv(null, null, sleepEnd = 900))
    }
}
