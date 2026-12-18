package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SleepScoreTest {
    private val utc = 0

    /** 2026-11-20 22:30 UTC. */
    private val bed = 1_795_213_800L

    private fun night(
        deep: Int = 100,
        light: Int = 240,
        rem: Int = 100,
        awake: Int = 10,
        wakes: Int = 0,
        bedtime: Long = bed,
        zone: Int = utc,
        last: SleepStage? = SleepStage.REM,
        previous: Long? = bed - 86_400,
    ) = SleepScore.Night(deep, light, rem, awake, wakes, bedtime, zone, last, previous)

    @Test
    fun `a textbook night scores 100`() {
        // 440 min asleep: deep 23 %, light 54 %, REM 23 %; bed 22:30 as the night before; no wake-ups; woke from REM.
        assertEquals(100, SleepScore.score(night()))
    }

    @Test
    fun `the band's own night file scores close to our estimate`() {
        // Night report from the sleep-parser fixture: the band said 82. Bed 23:10 at UTC+1, 435 min, one wake-up.
        val n = SleepScore.Night(95, 270, 70, 5, 1, 0x6B00C538L, 3600, SleepStage.LIGHT, null)
        // deep 24 + light 9 + REM 22 + bedtime 16 + one wake-up 4 + light ending 3.5 + no previous 5.5 = 84
        assertEquals(84, SleepScore.score(n))
    }

    @Test
    fun `short nights are scaled down and very short ones get no score`() {
        // 360 min: factor 1 - 60/750 = 0.92 of 100.
        assertEquals(92, SleepScore.score(night(deep = 82, light = 196, rem = 82)))
        assertNull(SleepScore.score(night(deep = 40, light = 100, rem = 39)))
    }

    @Test
    fun `long nights lose a little`() {
        assertEquals(0.97, SleepScore.durationFactor(541))
        assertEquals(0.94, SleepScore.durationFactor(601))
        assertEquals(0.91, SleepScore.durationFactor(721))
        assertEquals(1.0, SleepScore.durationFactor(420))
    }

    @Test
    fun `stage shares use the table bands`() {
        assertEquals(9.0, SleepScore.deepPoints(5))
        assertEquals(14.0, SleepScore.deepPoints(10))
        assertEquals(24.0, SleepScore.deepPoints(21))
        assertEquals(19.0, SleepScore.deepPoints(61))
        assertEquals(12.0, SleepScore.lightPoints(55))
        assertEquals(6.0, SleepScore.lightPoints(66))
        assertEquals(20.0, SleepScore.remPoints(10))
        assertEquals(22.0, SleepScore.remPoints(11))
        assertEquals(22.0, SleepScore.remPoints(20))
        assertEquals(24.0, SleepScore.remPoints(25))
        assertEquals(22.0, SleepScore.remPoints(26))
        assertEquals(22.0, SleepScore.remPoints(35))
        assertEquals(20.0, SleepScore.remPoints(36))
    }

    @Test
    fun `bedtime uses the local clock`() {
        // 22:30 UTC is 00:30 at UTC+2.
        assertEquals(19.0, SleepScore.bedtimePoints(bed, 0))
        assertEquals(13.0, SleepScore.bedtimePoints(bed, 7200))
        // West of UTC works too: 22:30 UTC is 17:30 at UTC-5.
        assertEquals(14.0, SleepScore.bedtimePoints(bed, -5 * 3600))
    }

    @Test
    fun `regularity compares with the night before`() {
        assertEquals(9.5, SleepScore.regularityPoints(bed, bed - 86_400 + 25 * 60))
        assertEquals(8.5, SleepScore.regularityPoints(bed, bed - 86_400 - 30 * 60))
        assertEquals(1.5, SleepScore.regularityPoints(bed, bed - 86_400 - 2 * 3600))
        assertEquals(5.5, SleepScore.regularityPoints(bed, null))
    }

    @Test
    fun `wake-ups and minutes awake cost points`() {
        assertEquals(7.0, SleepScore.wakeCountPoints(0))
        assertEquals(-10.0, SleepScore.wakeCountPoints(9))
        assertEquals(0.0, SleepScore.awakePoints(30))
        assertEquals(-4.0, SleepScore.awakePoints(31))
        assertEquals(-10.0, SleepScore.awakePoints(61))
    }

    @Test
    fun `percentages always add up to 100`() {
        assertEquals(Triple(22, 62, 16), SleepScore.percentages(95, 270, 70))
        assertEquals(Triple(34, 33, 33), SleepScore.percentages(1, 1, 1))
        assertEquals(Triple(0, 0, 0), SleepScore.percentages(0, 0, 0))
    }
}
