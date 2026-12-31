package club.touchtech.openmemeband.features

import club.touchtech.openmemeband.data.BandLink
import club.touchtech.openmemeband.data.LinkOwner
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.SettingKind
import java.util.Locale
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BandSettingsSyncTest {
    private val bandA = LinkOwner("AA:BB:CC:DD:EE:01", 1)

    /** The same band after a reconnect. */
    private val bandAAgain = LinkOwner("AA:BB:CC:DD:EE:01", 2)
    private val bandB = LinkOwner("AA:BB:CC:DD:EE:02", 3)

    private val notifyKind = SettingKind.SCREEN_ON_NOTIFICATIONS
    private val off = byteArrayOf(0x08, 0x00)
    private val on = byteArrayOf(0x08, 0x01)

    private class FakeLink(var current: LinkOwner?) : BandLink {
        override val owner: LinkOwner? get() = current
        override val isReady: Boolean get() = current != null

        /** Each send: the login it went out on, and its label. */
        val sent = mutableListOf<Pair<LinkOwner, String>>()

        /** Runs once, right after the next send goes out. */
        var afterSend: (() -> Unit)? = null

        override fun send(bytes: ByteArray, label: String, quiet: Boolean, to: LinkOwner?): Boolean {
            val now = current ?: return false
            if (to != null && to != now) return false
            sent += now to label
            afterSend?.also { afterSend = null }?.invoke()
            return true
        }
    }

    private class FakeMemory(known: Map<String, Boolean> = emptyMap()) : BandMemory {
        override val known = MutableStateFlow(known)
        val records = mutableListOf<Triple<String, Boolean, LinkOwner>>()
        override fun never(key: String): Boolean = false
        override fun record(key: String, offered: Boolean, from: LinkOwner) {
            records += Triple(key, offered, from)
        }
        override val legacyLanguageCodes: Boolean = false
    }

    private fun TestScope.sync(link: FakeLink, memory: FakeMemory) = BandSettingsSync(link, backgroundScope, memory)

    private fun TestScope.settle() {
        advanceTimeBy(30_000)
        runCurrent()
    }

    @Test
    fun `a disconnect right after the send keeps the read's timer off the next connection`() = runTest {
        val heartRate = BandSupport.setting(SettingKind.HEART_RATE)
        val link = FakeLink(bandA)
        // Refused before: the one read this session is the last try, so its timeout would store a refusal.
        val memory = FakeMemory(mapOf(heartRate to false))
        val sync = sync(link, memory)
        link.afterSend = {
            link.current = null
            sync.onDisconnected()
            link.current = bandAAgain
        }

        sync.refresh(SettingKind.HEART_RATE)
        settle()

        assertEquals(listOf(bandA), link.sent.map { it.first }, "no retry went out on the next connection")
        assertTrue(sync.noAnswer.value.isEmpty(), "the next connection isn't marked silent")
        assertTrue(memory.records.isEmpty(), "no refusal stored")

        // The new connection's own read still times out as it should.
        sync.refresh(SettingKind.HEART_RATE)
        settle()
        assertEquals(setOf(SettingKind.HEART_RATE), sync.noAnswer.value)
        assertEquals(listOf(Triple(heartRate, false, bandAAgain)), memory.records)
    }

    @Test
    fun `a reply from an ended connection is dropped`() = runTest {
        val link = FakeLink(bandB)
        val memory = FakeMemory(mapOf(BandSupport.setting(notifyKind) to true))
        val sync = sync(link, memory)

        sync.onBand(Incoming.Setting(notifyKind, on), bandA)
        sync.onBand(Incoming.Ack(7, 6, 1), bandAAgain)
        runCurrent()
        assertFalse(notifyKind in sync.values.value)
        assertTrue(memory.records.isEmpty())

        sync.onBand(Incoming.Setting(notifyKind, off), bandB)
        assertArrayEquals(off, sync.values.value[notifyKind])
        assertEquals(listOf(Triple(BandSupport.setting(notifyKind), true, bandB)), memory.records)
    }

    @Test
    fun `a refused write goes back, and a refused read-back hides the setting`() = runTest {
        val link = FakeLink(bandA)
        val sync = sync(link, FakeMemory(mapOf(BandSupport.setting(notifyKind) to true)))
        sync.onBand(Incoming.Setting(notifyKind, off), bandA)

        assertTrue(sync.write(notifyKind, on))
        assertArrayEquals(on, sync.values.value[notifyKind])

        sync.onBand(Incoming.Ack(7, 7, 2), bandA)
        assertArrayEquals(off, sync.values.value[notifyKind], "back to what the band reported")
        assertTrue(link.sent.last().second.startsWith("read"), "the band is asked what it kept")

        sync.onBand(Incoming.Ack(7, 6, 1), bandA)
        runCurrent()
        assertFalse(notifyKind in sync.values.value)
        assertTrue(notifyKind in sync.unsupported.value)
    }

    @Test
    fun `a write the band never confirms goes back to the last reported value`() = runTest {
        val link = FakeLink(bandA)
        val sync = sync(link, FakeMemory(mapOf(BandSupport.setting(notifyKind) to true)))
        sync.onBand(Incoming.Setting(notifyKind, off), bandA)

        sync.write(notifyKind, on)
        sync.onBand(Incoming.Ack(7, 7, 0), bandA)
        settle()

        assertArrayEquals(off, sync.values.value[notifyKind])
    }

    @Test
    fun `a write without any acknowledgement goes back too`() = runTest {
        val link = FakeLink(bandA)
        val sync = sync(link, FakeMemory(mapOf(BandSupport.setting(notifyKind) to true)))
        sync.onBand(Incoming.Setting(notifyKind, off), bandA)

        sync.write(notifyKind, on)
        settle()

        assertArrayEquals(off, sync.values.value[notifyKind])
    }

    @Test
    fun `a write whose read-back can't be read goes back`() = runTest {
        val link = FakeLink(bandA)
        val sync = sync(link, FakeMemory(mapOf(BandSupport.setting(notifyKind) to true)))
        sync.onBand(Incoming.Setting(notifyKind, off), bandA)

        sync.write(notifyKind, on)
        sync.onBand(Incoming.Setting(notifyKind, byteArrayOf(0x08)), bandA) // cut short: a field without its value
        settle()

        assertArrayEquals(off, sync.values.value[notifyKind])
    }

    @Test
    fun `a confirmed write stays`() = runTest {
        val link = FakeLink(bandA)
        val sync = sync(link, FakeMemory(mapOf(BandSupport.setting(notifyKind) to true)))
        sync.onBand(Incoming.Setting(notifyKind, off), bandA)

        sync.write(notifyKind, on)
        sync.onBand(Incoming.Ack(7, 7, 0), bandA)
        sync.onBand(Incoming.Setting(notifyKind, on), bandA)
        settle()

        assertArrayEquals(on, sync.values.value[notifyKind])
    }

    @Test
    fun `band language sync respects phone vs app language toggle`() = runTest {
        val link = FakeLink(bandA)
        val phoneLocale = Locale.Builder().setLanguage("en").setRegion("US").build()
        val appLocale = Locale.Builder().setLanguage("pl").setRegion("PL").build()
        val sync = BandSettingsSync(link, backgroundScope, FakeMemory()) { matchApp ->
            if (matchApp) appLocale else phoneLocale
        }

        assertEquals("en_us", sync.matchBandLanguage(matchAppLanguage = false))
        assertEquals("pl_pl", sync.matchBandLanguage(matchAppLanguage = true))
        assertEquals(listOf("language en_us", "language pl_pl"), link.sent.map { it.second })
    }
}
