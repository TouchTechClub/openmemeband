package club.touchtech.openmemeband.features

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class JobOwnerTest {
    private val state = MutableStateFlow("idle")

    private fun failWorking() = state.update { if (it == "working") "failed" else it }

    /** A scope on the test's paused dispatcher: nothing runs until the test advances it. */
    private fun TestScope.paused() = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())

    @Test
    fun `a job is registered before its state is shown`() = runTest {
        val scope = paused()
        val owner = JobOwner(scope)
        var busyWhenShown = false
        owner.start(show = { busyWhenShown = owner.busy; state.value = "working" }, onCancelled = ::failWorking) { state.value = "done" }
        assertTrue(busyWhenShown, "a disconnect taking the lock once the state is shown sees the job")
        advanceUntilIdle()
        assertEquals("done", state.value)
        scope.cancel()
    }

    @Test
    fun `a disconnect before the job's body runs still ends it`() = runTest {
        val scope = paused()
        val owner = JobOwner(scope)
        var ran = false
        owner.start(show = { state.value = "working" }, onCancelled = ::failWorking) {
            ran = true
            state.value = "done"
        }
        // The job is queued on the paused dispatcher; the disconnect comes first. Even if its own
        // check did nothing, the cancelled job's end fails the card once the dispatcher gets to it.
        assertTrue(owner.busy)
        owner.end {}
        advanceUntilIdle()
        assertFalse(ran, "the body of a cancelled job never runs")
        assertEquals("failed", state.value)
        assertFalse(owner.busy, "the next action isn't blocked")
        scope.cancel()
    }

    @Test
    fun `a disconnect while the job waits fails it, and a job that finished stays finished`() = runTest {
        val scope = paused()
        val owner = JobOwner(scope)
        owner.start(show = { state.value = "working" }, onCancelled = ::failWorking) { awaitCancellation() }
        advanceUntilIdle()
        var sawBusy = false
        owner.end { sawBusy = true }
        assertTrue(sawBusy)
        advanceUntilIdle()
        assertEquals("failed", state.value)

        state.value = "idle"
        assertTrue(owner.start(show = { state.value = "working" }, onCancelled = ::failWorking) { state.value = "done" })
        advanceUntilIdle()
        owner.end { state.value = "wrongly failed" }
        assertEquals("done", state.value)
        scope.cancel()
    }

    @Test
    fun `one job at a time, even before the first one starts`() = runTest {
        val scope = paused()
        val owner = JobOwner(scope)
        assertTrue(owner.start(show = { state.value = "working" }, onCancelled = ::failWorking) { state.value = "first" })
        assertFalse(owner.start(show = { state.value = "second shown" }, onCancelled = {}) { state.value = "second" })
        advanceUntilIdle()
        assertEquals("first", state.value)
        scope.cancel()
    }
}
