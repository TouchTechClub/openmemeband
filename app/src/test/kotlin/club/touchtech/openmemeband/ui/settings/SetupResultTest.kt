package club.touchtech.openmemeband.ui.settings

import club.touchtech.openmemeband.data.LinkError
import club.touchtech.openmemeband.data.LinkState
import kotlin.test.Test
import kotlin.test.assertEquals

class SetupResultTest {
    /** What first-run setup shows for each error the connection stops on for good. */
    private val fatal = mapOf(
        LinkError.WRONG_KEY to SetupResult.WRONG_KEY,
        LinkError.REJECTED to SetupResult.WRONG_KEY,
        LinkError.NOT_BOUND to SetupResult.NOT_BOUND,
        LinkError.UNSUPPORTED to SetupResult.UNSUPPORTED,
        LinkError.NO_PERMISSION to SetupResult.NO_PERMISSION,
    )

    @Test
    fun `every fatal error has its own result, never the didn't-answer one`() {
        // A new fatal error has to be added here, with the page it should get.
        assertEquals(LinkError.entries.filter { it.isFatal }.toSet(), fatal.keys)
        for ((error, result) in fatal) assertEquals(result, setupResult(LinkState.Failed(error)), "$error")
    }

    @Test
    fun `an unpaired band is told to pair, not to close Mi Fitness`() {
        assertEquals(SetupResult.NOT_BOUND, setupResult(LinkState.Failed(LinkError.NOT_BOUND)))
    }

    @Test
    fun `errors the connection retries on read as not reached`() {
        assertEquals(SetupResult.CANT_REACH, setupResult(LinkState.Waiting(LinkError.TIMEOUT, null)))
        assertEquals(SetupResult.BLUETOOTH_OFF, setupResult(LinkState.Waiting(LinkError.BLUETOOTH_OFF, null)))
        assertEquals(SetupResult.CONNECTING, setupResult(LinkState.Waiting(null, null)))
    }
}
