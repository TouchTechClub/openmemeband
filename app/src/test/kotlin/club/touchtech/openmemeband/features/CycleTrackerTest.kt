package club.touchtech.openmemeband.features

import android.content.Context
import android.content.ContextWrapper
import club.touchtech.openmemeband.data.BandLink
import club.touchtech.openmemeband.data.LinkOwner
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

@OptIn(ExperimentalCoroutinesApi::class)
class CycleTrackerTest {
    @TempDir
    lateinit var folder: File

    private class SilentBand : BandLink {
        override val owner = LinkOwner("AA:BB:CC:DD:EE:01", 1)
        override val isReady = true
        val sent = mutableListOf<String>()

        override fun send(bytes: ByteArray, label: String, quiet: Boolean, to: LinkOwner?): Boolean = sent.add(label)
    }

    private val band = SilentBand()

    private val context: Context = object : ContextWrapper(null) {
        override fun getFilesDir() = folder
    }

    /** Tracking is on with a logged period, and the band hasn't answered the records request yet. */
    private fun TestScope.waitingForTheBand() = CycleTracker(context, band, backgroundScope) { true }.apply {
        periodStarted(LocalDate.now())
        setEnabled(true)
        assertEquals(listOf(REQUEST), band.sent)
    }

    private fun TestScope.waitOut() {
        advanceTimeBy(10_000)
        runCurrent()
    }

    @Test
    fun `a band that keeps no history gets the day table`() = runTest {
        waitingForTheBand()
        waitOut()
        assertEquals(listOf(REQUEST, "cycle day table"), band.sent)
    }

    @Test
    fun `nothing is sent once tracking is switched off, even while the band is being asked`() = runTest {
        val cycle = waitingForTheBand()
        cycle.setEnabled(false)
        waitOut()
        assertEquals(listOf(REQUEST), band.sent)
        assertEquals(CycleBandStatus.NOT_SENT, cycle.status.value)
    }

    @Test
    fun `nothing is sent once everything is cleared`() = runTest {
        val cycle = waitingForTheBand()
        cycle.clearAll()
        waitOut()
        assertEquals(listOf(REQUEST), band.sent)
    }

    private companion object {
        const val REQUEST = "cycle records request"
    }
}
