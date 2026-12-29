package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.SleepStage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SleepScoresTest {
    private val bed = 1_795_213_800L // 2026-11-20 22:30 UTC

    private fun sleep(
        start: Long = bed,
        durationMin: Int = 440,
        deep: Int? = 100,
        light: Int? = 240,
        rem: Int? = 100,
        awake: Int? = 10,
        score: Int? = null,
        nap: Boolean = false,
    ) = HealthStore.Sleep(
        start = start,
        end = start + durationMin * 60L,
        tz = 0,
        deepMin = deep,
        lightMin = light,
        remMin = rem,
        awakeMin = awake,
        score = score,
        avgHr = 56,
        avgSpo2 = 97,
        nap = nap,
    )

    @Test
    fun `short sleeps under 3 hours are treated as naps and receive no score`() {
        val shortUnflagged = sleep(durationMin = 150, deep = 40, light = 90, rem = 20, score = 72, nap = false)
        assertTrue(SleepScores.isNap(shortUnflagged))
        assertNull(SleepScores.of(shortUnflagged, emptyList(), emptyList()))

        val edgeShort = sleep(durationMin = 179, deep = 49, light = 100, rem = 30, nap = false)
        assertTrue(SleepScores.isNap(edgeShort))
        assertNull(SleepScores.of(edgeShort, emptyList(), emptyList()))
    }

    @Test
    fun `sleeps of 3 hours or more are scored when stages or band score are present`() {
        val threeHour = sleep(durationMin = 180, deep = 50, light = 90, rem = 40, nap = false)
        assertFalse(SleepScores.isNap(threeHour))
        val est = SleepScores.of(threeHour, emptyList(), emptyList())
        assertNotNull(est)
        assertTrue(est!!.estimated)

        val bandScored = sleep(score = 88, nap = false)
        assertEquals(NightScore(88, estimated = false), SleepScores.of(bandScored, emptyList(), emptyList()))

        val unstaged = sleep(deep = null, light = null, rem = null, awake = null, score = null, nap = false)
        assertFalse(SleepScores.isNap(unstaged))
        assertNull(SleepScores.of(unstaged, emptyList(), emptyList()))
    }

    @Test
    fun `explicit nap flag is preserved even for long sessions`() {
        val longNap = sleep(durationMin = 210, deep = 50, light = 120, rem = 40, score = 75, nap = true)
        assertTrue(SleepScores.isNap(longNap))
        assertNull(SleepScores.of(longNap, emptyList(), emptyList()))
    }

    @Test
    fun `wake-ups count transitions from asleep to awake inside the sleep`() {
        val stages = listOf(
            HealthStore.Stage(bed, bed + 3600, SleepStage.LIGHT),
            HealthStore.Stage(bed + 3600, bed + 3900, SleepStage.AWAKE),
            HealthStore.Stage(bed + 3900, bed + 7200, SleepStage.DEEP),
            HealthStore.Stage(bed + 7200, bed + 7500, SleepStage.AWAKE),
            HealthStore.Stage(bed + 7500, bed + 10800, SleepStage.REM),
        )
        assertEquals(2, SleepScores.wakeUps(stages))
    }
}
