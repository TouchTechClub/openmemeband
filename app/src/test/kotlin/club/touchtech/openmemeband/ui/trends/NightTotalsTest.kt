package club.touchtech.openmemeband.ui.trends

import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.protocol.activity.SleepStage
import java.time.ZoneOffset
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class NightTotalsTest {
    private val evening = 1_795_213_800L // 2026-11-20 22:30 UTC

    private fun sleep(afterMin: Int, lengthMin: Int, deep: Int? = null, nap: Boolean = false) = HealthStore.Sleep(
        start = evening + afterMin * 60L,
        end = evening + (afterMin + lengthMin) * 60L,
        tz = 0,
        deepMin = deep,
        lightMin = deep?.let { lengthMin - it },
        remMin = null,
        awakeMin = null,
        score = null,
        avgHr = null,
        avgSpo2 = null,
        nap = nap,
    )

    private fun stretches(vararg sleeps: HealthStore.Sleep) =
        SleepViewModel.nightStretches(SleepViewModel.groupSleeps(sleeps.toList(), ZoneOffset.UTC).single())

    @Test
    fun `a night split in two counts both halves but no nap`() {
        val first = sleep(0, 210, deep = 50)
        val second = sleep(270, 240, deep = 60)
        val nap = sleep(900, 60, deep = 10, nap = true)
        val night = stretches(nap, second, first)
        assertEquals(listOf(first, second), night)
        assertEquals(450, SleepViewModel.nightMin(night))
        assertEquals(110, SleepViewModel.nightStageMin(night, { emptyList() }, SleepStage.DEEP))
    }

    @Test
    fun `a day with only naps has no night`() {
        val night = stretches(sleep(900, 60, deep = 10, nap = true), sleep(1000, 120, deep = 20))
        assertEquals(emptyList<HealthStore.Sleep>(), night)
        assertNull(SleepViewModel.nightMin(night))
        assertNull(SleepViewModel.nightStageMin(night, { emptyList() }, SleepStage.DEEP))
    }
}
