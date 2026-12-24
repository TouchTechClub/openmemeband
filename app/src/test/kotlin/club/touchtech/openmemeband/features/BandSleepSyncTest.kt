package club.touchtech.openmemeband.features

import club.touchtech.openmemeband.data.BandLink
import club.touchtech.openmemeband.data.LinkOwner
import club.touchtech.openmemeband.health.BandSleepSource
import club.touchtech.openmemeband.protocol.features.BandHrvNight
import club.touchtech.openmemeband.protocol.features.BandSleep
import club.touchtech.openmemeband.protocol.features.BandSleepNight
import club.touchtech.openmemeband.protocol.features.Incoming
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BandSleepSyncTest {
    private val band = LinkOwner("AA:BB:CC:DD:EE:01", 1)
    private val bandAgain = LinkOwner("AA:BB:CC:DD:EE:01", 2)
    private val other = LinkOwner("AA:BB:CC:DD:EE:02", 3)

    /** How the fake band reacts to a message: a status, no answer, or a lost link. */
    private sealed interface Reaction {
        data class Status(val code: Int) : Reaction
        data object Silent : Reaction
        data object Drop : Reaction
    }

    private class FakeLink(var current: LinkOwner?) : BandLink {
        override val owner: LinkOwner? get() = current
        override val isReady: Boolean get() = current != null
        val sent = mutableListOf<Int>()
        var onSend: (Int) -> Unit = {}

        /** The link went away between picking the nights and sending them. */
        var refuses = false

        override fun send(bytes: ByteArray, label: String, quiet: Boolean, to: LinkOwner?): Boolean {
            val now = current ?: return false
            if (refuses || (to != null && to != now)) return false
            // Command: 08 <type> 10 <subtype>, and both subtypes fit one byte.
            sent += bytes[3].toInt()
            onSend(bytes[3].toInt())
            return true
        }
    }

    private class FakeSupport : BandMemory {
        override val known = MutableStateFlow<Map<String, Boolean>>(emptyMap())
        override fun never(key: String): Boolean = false
        override fun record(key: String, offered: Boolean, from: LinkOwner) {
            known.value += key to offered
        }
        override val legacyLanguageCodes: Boolean = false
    }

    private class FakeMemory : BandSleepMemory {
        val kept = mutableMapOf<String, BandSleepKept>()
        override fun load(address: String) = kept[address] ?: BandSleepKept()
        override fun save(address: String, kept: BandSleepKept) {
            this.kept[address] = kept
        }
    }

    private class FakeSource : BandSleepSource {
        var nights = listOf(night(1))
        var hrv = listOf(BandHrvNight(1_000, 40, 5, 40, 45, 40, 35))
        val asked = mutableListOf<Pair<Int, Boolean>>()
        var bandOnly: Boolean? = null
        override suspend fun nights(days: Int, settled: Boolean): List<BandSleepNight> {
            asked += days to settled
            return nights
        }
        override suspend fun hrv(bandOnly: Boolean): List<BandHrvNight> {
            this.bandOnly = bandOnly
            return hrv
        }
    }

    private inner class Rig(scope: TestScope) {
        val link = FakeLink(band)
        val support = FakeSupport()
        val memory = FakeMemory()
        val source = FakeSource()
        val reactions = mutableMapOf<Int, Reaction>()
        var week = true
        var ownHrv = false
        var busy = false
        val sync = BandSleepSync(
            link, scope.backgroundScope, support, source, memory, MutableStateFlow(band.address),
            keepsWeek = { week }, hasOwnHrv = { ownHrv }, busy = { busy },
        )

        init {
            link.onSend = { subtype ->
                when (val r = reactions[subtype] ?: Reaction.Status(0)) {
                    is Reaction.Status -> sync.onBand(Incoming.Ack(8, subtype, r.code), link.current!!)
                    Reaction.Silent -> Unit
                    Reaction.Drop -> {
                        link.current = null
                        sync.onDisconnected()
                    }
                }
            }
        }

        val status get() = sync.state.value.status
        val kept get() = memory.load(band.address)

        /** What went out since the last call. */
        fun sent(): List<Int> = link.sent.toList().also { link.sent.clear() }
    }

    private fun TestScope.settle() {
        advanceTimeBy(30_000)
        runCurrent()
    }

    private fun TestScope.synced(rig: Rig): List<Int> {
        rig.sync.onSynced()
        settle()
        return rig.sent()
    }

    private fun TestScope.switchedOn(change: Rig.() -> Unit = {}): Rig = Rig(this).apply {
        change()
        assertTrue(sync.setEnabled(true))
        settle()
    }

    @Test
    fun `nothing goes out until it is switched on`() = runTest {
        val rig = Rig(this)
        assertEquals(emptyList<Int>(), synced(rig))
        assertTrue(rig.sync.state.value.offered)
        assertFalse(rig.sync.state.value.enabled)
    }

    @Test
    fun `switching on sends sleep, then hrv, and each night once`() = runTest {
        val rig = switchedOn()
        assertEquals(BOTH, rig.sent())
        assertEquals(BandSleepStatus.SENT, rig.status)
        assertEquals(emptyList<Int>(), synced(rig))

        // A night that left the window is no reason to send.
        rig.source.nights = listOf(night(1), night(2))
        rig.source.hrv += rig.source.hrv.first().copy(time = 2_000)
        assertEquals(BOTH, synced(rig))
        rig.source.nights = listOf(night(2))
        assertEquals(emptyList<Int>(), synced(rig))

        // One whose score changed is.
        rig.source.nights = listOf(night(2).copy(score = 60))
        assertEquals(listOf(BandSleep.SUB_RESULT), synced(rig))
    }

    @Test
    fun `automatic sends wait for a sleep to settle, a tap does not`() = runTest {
        val rig = switchedOn { week = false }
        synced(rig)
        assertEquals(listOf(1 to false, 1 to true), rig.source.asked)
    }

    @Test
    fun `not supported switches it off and hides it from the next connection`() = runTest {
        val rig = switchedOn { reactions[BandSleep.SUB_RESULT] = Reaction.Status(1) }
        assertEquals(listOf(BandSleep.SUB_RESULT), rig.sent())
        assertEquals(BandSleepState(offered = true, enabled = false, status = BandSleepStatus.REFUSED), rig.sync.state.value)
        assertEquals(emptyList<Int>(), synced(rig))
        rig.sync.onDisconnected()
        runCurrent()
        assertFalse(rig.sync.state.value.offered)
    }

    @Test
    fun `another error keeps the switch on and remembers no refusal`() = runTest {
        val rig = switchedOn { reactions[BandSleep.SUB_RESULT] = Reaction.Status(3) }
        assertEquals(listOf(BandSleep.SUB_RESULT), rig.sent())
        assertEquals(BandSleepStatus.FAILED, rig.status)
        assertTrue(rig.kept.enabled)
        assertTrue(rig.support.known.value.isEmpty())
        assertEquals(emptyList<Int>(), synced(rig))
    }

    @Test
    fun `refused hrv leaves the sleeps alone`() = runTest {
        val rig = switchedOn { reactions[BandSleep.SUB_HRV] = Reaction.Status(1) }
        assertEquals(BOTH, rig.sent())
        assertEquals(BandSleepStatus.SENT, rig.status)
        rig.source.nights += night(2)
        assertEquals(listOf(BandSleep.SUB_RESULT), synced(rig))
    }

    @Test
    fun `a silent band gets each night once`() = runTest {
        val rig = switchedOn { reactions[BandSleep.SUB_RESULT] = Reaction.Silent }
        assertEquals(BOTH, rig.sent())
        assertEquals(BandSleepStatus.NO_ANSWER, rig.status)
        assertEquals(0, rig.kept.drops)
        rig.link.current = bandAgain
        assertEquals(emptyList<Int>(), synced(rig))
    }

    @Test
    fun `a dropped link never repeats a night, and two in a row pause it`() = runTest {
        val rig = switchedOn { reactions[BandSleep.SUB_RESULT] = Reaction.Drop }
        assertEquals(listOf(BandSleep.SUB_RESULT), rig.sent())
        assertEquals(BandSleepStatus.FAILED, rig.status)

        rig.link.current = bandAgain
        assertEquals(emptyList<Int>(), synced(rig))
        rig.source.nights += night(2)
        assertEquals(listOf(BandSleep.SUB_RESULT), synced(rig))
        assertEquals(BandSleepStatus.PAUSED, rig.status)

        rig.link.current = bandAgain
        rig.source.nights += night(3)
        assertEquals(emptyList<Int>(), synced(rig))

        // A tap tries again, and an answer clears the pause.
        rig.reactions.clear()
        rig.sync.sendNow()
        settle()
        assertEquals(BOTH, rig.sent())
        assertEquals(BandSleepStatus.SENT, rig.status)
        assertEquals(0, rig.kept.drops)
    }

    @Test
    fun `a night that never left the phone goes out next time`() = runTest {
        val rig = switchedOn()
        rig.sent()
        rig.source.nights += night(2)
        rig.link.refuses = true
        val before = rig.kept
        assertEquals(emptyList<Int>(), synced(rig))
        assertEquals(BandSleepStatus.FAILED, rig.status)
        assertEquals(before, rig.kept)
        rig.link.refuses = false
        assertEquals(listOf(BandSleep.SUB_RESULT), synced(rig))
    }

    @Test
    fun `an answer from another login is not taken`() = runTest {
        val rig = Rig(this)
        rig.link.onSend = { rig.sync.onBand(Incoming.Ack(8, it, 0), other) }
        rig.sync.setEnabled(true)
        settle()
        assertEquals(BandSleepStatus.NO_ANSWER, rig.status)
    }

    @Test
    fun `no sleep yet sends nothing`() = runTest {
        val rig = switchedOn { source.nights = emptyList() }
        assertEquals(emptyList<Int>(), rig.sent())
        assertEquals(BandSleepStatus.NOTHING, rig.status)
    }

    @Test
    fun `an upload holds automatic sends back`() = runTest {
        val rig = switchedOn()
        rig.sent()
        rig.source.nights += night(2)
        rig.busy = true
        assertEquals(emptyList<Int>(), synced(rig))
        rig.busy = false
        assertEquals(listOf(BandSleep.SUB_RESULT), synced(rig))
    }

    @Test
    fun `the switch belongs to one band and needs a connection`() = runTest {
        val rig = switchedOn { ownHrv = true }
        assertEquals(true, rig.source.bandOnly)
        rig.sent()
        rig.link.current = other
        rig.source.nights += night(2)
        assertEquals(emptyList<Int>(), synced(rig))
        rig.link.current = null
        assertFalse(rig.sync.setEnabled(true))
    }

    private companion object {
        val BOTH = listOf(BandSleep.SUB_RESULT, BandSleep.SUB_HRV)

        fun night(day: Int) = BandSleepNight(
            start = 1_700_000_000L + day * 86_400,
            end = 1_700_028_800L + day * 86_400,
            zoneOffsetSeconds = 0,
            asleepSec = 26_000,
            score = 80,
        )
    }
}
