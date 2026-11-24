package club.touchtech.openmemeband.protocol.features

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ManeuversTest {
    private fun lht(s: String) = Maneuvers.match(s, leftHandTraffic = true)
    private fun rht(s: String) = Maneuvers.match(s, leftHandTraffic = false)

    @Test fun turns() {
        assertEquals("turn-left", lht("Turn left onto Main Road"))
        assertEquals("turn-right", lht("Turn right"))
        assertEquals("turn-left", lht("Use the left 2 lanes to turn left onto Ring Road"))
        assertEquals("slight-right", lht("Slight right toward the flyover"))
        assertEquals("slight-left", lht("Turn slightly left"))
        assertEquals("sharp-left", lht("Sharp left onto Park Street"))
        assertEquals("sharp-right", lht("Turn sharp right"))
        assertEquals("straight", lht("Continue straight"))
        assertEquals("straight", lht("Continue onto NH 48"))
        assertEquals("depart", lht("Head north on Park Street"))
    }

    @Test fun uturnSideFollowsTraffic() {
        assertEquals("uturn-right", lht("Make a U-turn"))
        assertEquals("uturn-left", rht("Make a U-turn"))
        assertEquals("uturn-left", lht("Make a U-turn to the left"))
    }

    @Test fun keepForkRampMerge() {
        assertEquals("keep-left", lht("Keep left to continue on NH 48"))
        assertEquals("fork-right", lht("Keep right at the fork"))
        assertEquals("fork-left", lht("At the fork, keep left toward Gurugram"))
        assertEquals("ramp-right", lht("Keep right to take exit 12 toward the airport"))
        assertEquals("ramp-left", lht("Take the exit on the left toward Noida"))
        assertNull(rht("Take the exit toward Newark"))
        assertEquals("merge", lht("Merge onto the expressway"))
    }

    @Test fun roundabouts() {
        assertEquals("roundabout-cw-exit-2", lht("At the roundabout, take the 2nd exit onto MG Road"))
        assertEquals("roundabout-ccw-exit-3", rht("At the traffic circle, take the third exit"))
        assertEquals("roundabout-cw-straight", lht("At the roundabout, continue straight"))
        assertEquals("roundabout-cw-left", lht("At the roundabout, turn left onto Ring Road"))
        assertEquals("roundabout-ccw-uturn", rht("At the roundabout, make a U-turn"))
        assertNull(lht("At the roundabout, take the 11th exit"))
        assertNull(lht("Enter the roundabout"))
    }

    @Test fun onlyTheStepAtHand() {
        assertEquals("turn-left", lht("Turn left, then turn right onto MG Road"))
        assertEquals("slight-right", lht("Slight right then keep left"))
    }

    @Test fun arrival() {
        assertEquals("destination", lht("Your destination is on the left"))
        assertEquals("destination", lht("Arrive at Home"))
    }

    @Test fun unknown() {
        assertNull(lht(""))
        assertNull(lht("Take the ferry"))
        assertNull(lht("Main Road"))
    }
}
