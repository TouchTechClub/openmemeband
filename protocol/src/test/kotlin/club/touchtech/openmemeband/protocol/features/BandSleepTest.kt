package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.activity.ActivitySync
import club.touchtech.openmemeband.protocol.activity.NightlyHrv
import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Sleep results and nightly HRV for the band (spec-sleep-to-band.md), on made-up nights. */
class BandSleepTest {
    private val night = BandSleepNight(
        start = 1_700_000_000,
        end = 1_700_028_800,
        zoneOffsetSeconds = 19_800,
        asleepSec = 26_100,
        score = 84,
        avgHr = 55,
        avgSpo2 = 96,
        inBedSec = 29_000,
        fallAsleepSec = 600,
        efficiencyPct = 90,
    )

    private fun hex(b: ByteArray) = b.joinToString(" ") { "%02X".format(it) }

    private fun list(command: ByteArray, field: Int) =
        ProtoMessage.parse(command).message(ActivitySync.F_HEALTH)!!.message(field)!!.messages(1)

    @Test
    fun `a night encodes to the documented bytes`() {
        assertEquals(
            "08 08 10 29 52 2C AA 02 29 0A 27 " +
                "0A 02 08 2C 10 F4 CB 01 18 80 E2 CF AA 06 20 80 C3 D1 AA 06 28 37 30 60 " +
                "3A 0D 08 C8 E2 01 10 D8 04 18 54 20 5A 28 00",
            hex(BandSleep.results(listOf(night))),
        )
    }

    @Test
    fun `hrv encodes to the documented bytes`() {
        assertEquals(
            "08 08 10 71 52 17 CA 05 14 0A 12 08 80 C3 D1 AA 06 10 2A 18 09 20 29 28 30 30 29 38 23",
            hex(BandSleep.hrv(listOf(BandHrvNight(1_700_028_800, 42, 9, 41, 48, 41, 35)))),
        )
    }

    @Test
    fun `unknown and out-of-range values go out as zero or the limit`() {
        val bare = night.copy(score = null, avgHr = null, avgSpo2 = -1, inBedSec = null, fallAsleepSec = null, efficiencyPct = 400, zoneOffsetSeconds = -12_600)
        val s = list(BandSleep.results(listOf(bare)), 37).single()
        assertEquals(-14, s.message(1)!!.sint(1))
        assertEquals(0, s.int(5))
        assertEquals(0, s.int(6))
        val extra = s.message(7)!!
        assertEquals(listOf(0, 0, 0, 100, 0), (1..5).map { extra.int(it) })
    }

    @Test
    fun `sleeps go oldest first and hrv newest first`() {
        val later = night.copy(start = night.start + 86_400, end = night.end + 86_400)
        assertEquals(listOf(night.start, later.start), list(BandSleep.results(listOf(later, night)), 37).map { it.uint(3) })
        val hrv = BandHrvNight(100, 40, 5, 40, 45, 40, 35)
        assertEquals(listOf(200L, 100L), list(BandSleep.hrv(listOf(hrv, hrv.copy(time = 200))), 89).map { it.uint(1) })
    }

    @Test
    fun `the band's answer is an ack, with or without a status`() {
        for (sub in listOf(BandSleep.SUB_RESULT, BandSleep.SUB_HRV)) {
            val head = byteArrayOf(0x08, 0x08, 0x10, sub.toByte())
            assertEquals(Incoming.Ack(8, sub, 0), Incoming.parse(8, sub, head))
            // Field 100 (status) = 1, not supported.
            assertEquals(Incoming.Ack(8, sub, 1), Incoming.parse(8, sub, head + byteArrayOf(0xA0.toByte(), 0x06, 0x01)))
        }
    }

    @Test
    fun `values stay out of toString`() {
        assertEquals("BandSleepNight", night.toString())
        assertEquals("BandHrvNight", BandHrvNight(1, 2, 3, 4, 5, 6, 7).toString())
    }

    @Test
    fun `the week bit is unknown without the first word`() {
        assertEquals(true, BandCapabilities(0xf7efff3f).sleepWeek)
        assertEquals(false, BandCapabilities(0).sleepWeek)
        assertNull(BandCapabilities(null).sleepWeek)
    }

    @Test
    fun `hrv spread has the mean, sample deviation and quartiles`() {
        val s = NightlyHrv.spread(listOf(50.0, 10.0, 30.0, 20.0, 40.0))
        assertEquals(30.0, s.mean, 1e-9)
        assertEquals(15.811, s.sd, 1e-3)
        assertEquals(20.0, s.lower, 1e-9)
        assertEquals(40.0, s.upper, 1e-9)
    }
}
