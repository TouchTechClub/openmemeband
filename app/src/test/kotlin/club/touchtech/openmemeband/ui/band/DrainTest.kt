package club.touchtech.openmemeband.ui.band

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.MotionDurationScale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext

@OptIn(ExperimentalCoroutinesApi::class)
class DrainTest {
    private class Scale(override val scaleFactor: Float) : MotionDurationScale

    /** Frames every 16 ms of the test's virtual time. */
    private class Frames(private val scope: TestScope) : MonotonicFrameClock {
        override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
            delay(16)
            return onFrame(scope.currentTime * 1_000_000)
        }
    }

    private fun assertTakesSixSeconds(scale: Float) = runTest {
        withContext(Frames(this) + Scale(scale)) { drain(Animatable(1f), 6_000) }
        assertEquals(6_000, currentTime)
    }

    @Test
    fun `a result stays up for its whole time with animations off`() = assertTakesSixSeconds(scale = 0f)

    @Test
    fun `slowed animations do not keep a result up longer`() = assertTakesSixSeconds(scale = 10f)
}
