package club.touchtech.openmemeband.health

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class StravaSportTypeTest {
    private fun type(code: Int) = StravaSync.sportType(checkNotNull(SportCodes.byCode(code)))

    @Test
    fun `common sports get their Strava type`() {
        assertEquals("Run", type(1))
        assertEquals("Walk", type(2))
        assertEquals("Run", type(3))
        assertEquals("Hike", type(4))
        assertEquals("Ride", type(6))
        assertEquals("Swim", type(9))
        assertEquals("Elliptical", type(11))
    }

    @Test
    fun `sports that share a Health Connect type are told apart by name`() {
        assertEquals("TrailRun", type(5))
        assertEquals("StandUpPaddling", type(101))
        assertEquals("Kayaking", type(105))
        assertEquals("Kitesurf", type(113))
        assertEquals("Skateboard", type(201))
        assertEquals("InlineSkate", type(202))
        assertEquals("AlpineSki", type(709))
        assertEquals("NordicSki", type(710))
    }

    @Test
    fun `a sport Strava doesn't have is a workout`() {
        assertEquals("Workout", type(8))
        assertEquals("Workout", type(104))
        assertEquals("Workout", type(106))
    }
}
