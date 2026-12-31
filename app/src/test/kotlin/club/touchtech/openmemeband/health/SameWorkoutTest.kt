package club.touchtech.openmemeband.health

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SameWorkoutTest {
    private val start = 1_795_213_800L

    private fun same(from: Int, to: Int, bandFrom: Int, bandTo: Int) =
        HealthStore.sameWorkout(start + from * 60L, start + to * 60L, start + bandFrom * 60L, start + bandTo * 60L)

    @Test
    fun `an import of the same recording is a copy`() {
        assertTrue(same(0, 40, 0, 40))
        assertTrue(same(1, 38, 0, 40))
        // The import leaves out a long pause at the end.
        assertTrue(same(0, 25, 0, 40))
    }

    @Test
    fun `a band file with a wrong end time doesn't take other workouts with it`() {
        val day = 24 * 60
        assertFalse(same(180, 240, 0, day))
        assertFalse(same(600, 645, 0, 30 * day))
    }

    @Test
    fun `workouts that only touch or overlap a little stay apart`() {
        assertFalse(same(40, 80, 0, 40))
        assertFalse(same(35, 80, 0, 40))
        assertFalse(same(60, 90, 0, 40))
    }
}
