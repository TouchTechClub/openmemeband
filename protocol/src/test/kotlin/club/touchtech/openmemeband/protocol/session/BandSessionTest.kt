package club.touchtech.openmemeband.protocol.session

import club.touchtech.openmemeband.protocol.auth.AuthKey
import club.touchtech.openmemeband.protocol.hex
import club.touchtech.openmemeband.protocol.messages.BatteryStatus
import club.touchtech.openmemeband.protocol.messages.DeviceInfo
import club.touchtech.openmemeband.protocol.messages.PhoneInfo
import club.touchtech.openmemeband.protocol.transport.FrameType
import club.touchtech.openmemeband.protocol.transport.SppV1
import club.touchtech.openmemeband.protocol.transport.SppV2Frame
import club.touchtech.openmemeband.protocol.transport.SppV2Reader
import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.engines.AESEngine
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.macs.HMac
import org.bouncycastle.crypto.modes.CCMBlockCipher
import org.bouncycastle.crypto.modes.SICBlockCipher
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.crypto.params.ParametersWithIV

class BandSessionTest {
    private val key = Random(1).nextBytes(16)
    private val phone = PhoneInfo(apiLevel = 36, model = "A142", region = "EN")

    @Test
    fun `logs in, then reads battery and device info`() {
        val h = Harness(bandKey = key)
        h.session.start()
        h.pump()

        assertEquals(
            listOf(Stage.VERSION, Stage.SESSION, Stage.AUTH_NONCE, Stage.AUTH_CONFIRM, Stage.READY),
            h.stages,
        )
        assertEquals(phone, h.band.phoneSeen)
        assertEquals(listOf(BandEvent.Capabilities(0x30040, 5, 0x4001000)), h.events.filterIsInstance<BandEvent.Capabilities>())

        h.session.requestBattery()
        h.session.requestDeviceInfo()
        h.pump()

        assertEquals(listOf(BatteryStatus(87, charging = true)), h.events.filterIsInstance<BandEvent.Battery>().map { it.status })
        assertEquals(
            listOf(DeviceInfo(model = "M2507B1", firmware = "3.1.42", serialNumber = "63269/DY0000000065")),
            h.events.filterIsInstance<BandEvent.Info>().map { it.info },
        )
        // Every data frame the band sent was acknowledged.
        assertEquals(h.band.dataSent, h.band.acksReceived)
    }

    @Test
    fun `reads when the band was last charged, unless it wasn't since pairing`() {
        fun lastCharge(state: Int, at: Int): Long? {
            val h = Harness(bandKey = key)
            h.band.lastCharge = state to at
            h.session.start()
            h.pump()
            h.session.requestBattery()
            h.pump()
            return h.events.filterIsInstance<BandEvent.Battery>().single().status.lastChargeAt
        }
        assertEquals(1_777_888_800L, lastCharge(state = 2, at = 1_777_888_800))
        assertEquals(1_777_888_800L, lastCharge(state = 3, at = 1_777_888_800))
        assertEquals(null, lastCharge(state = 1, at = 1_777_888_800))
        assertEquals(null, lastCharge(state = 2, at = 0))
    }

    @Test
    fun `passes on the band going on and off the charger`() {
        val h = Harness(bandKey = key)
        h.session.start()
        h.pump()
        listOf(1, 2, 3, null).forEach { h.band.sendState(charging = it) }
        h.pump()
        assertEquals(listOf(true, false, false), h.events.filterIsInstance<BandEvent.Charging>().map { it.charging })
        // A state that says nothing about charging stays unhandled, for the inspector.
        assertEquals(1, h.events.filterIsInstance<BandEvent.Unhandled>().count { it.type == 2 && it.subtype == 79 })
    }

    @Test
    fun `sets the clock with local time and the zone in quarter hours`() {
        val h = Harness(bandKey = key)
        h.session.start()
        h.pump()

        h.session.setClock(ZonedDateTime.of(2026, 11, 13, 22, 7, 43, 250_000_000, ZoneId.of("Asia/Kolkata")), is24Hour = true)
        h.pump()
        assertEquals(Clock(2026, 11, 13, 22, 7, 43, 250, zone = 22, dst = 0, "Asia/Kolkata", not24h = false), h.band.clocks.last())

        // London in summer: UTC+1 of which 1 h is daylight saving.
        h.session.setClock(ZonedDateTime.of(2026, 7, 1, 9, 30, 0, 0, ZoneId.of("Europe/London")), is24Hour = false)
        h.pump()
        assertEquals(Clock(2026, 7, 1, 9, 30, 0, 0, zone = 0, dst = 4, "Europe/London", not24h = true), h.band.clocks.last())
    }

    @Test
    fun `survives the socket delivering one byte at a time`() {
        val h = Harness(bandKey = key, chunkSize = 1)
        h.session.start()
        h.pump()
        h.session.requestBattery()
        h.pump()
        assertEquals(Stage.READY, h.session.stage)
        assertEquals(1, h.events.filterIsInstance<BandEvent.Battery>().size)
    }

    @Test
    fun `keeps the third capability word, all 64 bits, and null when the band leaves it out`() {
        val wide = Harness(bandKey = key, capV3 = 0x8000_0000_0400_0000UL.toLong())
        wide.session.start()
        wide.pump()
        assertEquals(0x8000_0000_0400_0000UL.toLong(), wide.events.filterIsInstance<BandEvent.Capabilities>().single().v3)

        val none = Harness(bandKey = key, capV3 = null)
        none.session.start()
        none.pump()
        assertEquals(BandEvent.Capabilities(0x30040, 5, null), none.events.filterIsInstance<BandEvent.Capabilities>().single())
    }

    @Test
    fun `wrong key is detected before we answer the band`() {
        val h = Harness(bandKey = Random(2).nextBytes(16))
        h.session.start()
        h.pump()
        assertEquals(BandEvent.Failed(Failure.WrongKey), h.events.filterIsInstance<BandEvent.Failed>().single())
        assertEquals(Stage.FAILED, h.session.stage)
        assertEquals(null, h.band.phoneSeen)
    }

    @Test
    fun `unbound band is reported`() {
        val h = Harness(bandKey = key, bound = false)
        h.session.start()
        h.pump()
        assertEquals(BandEvent.Failed(Failure.NotBound), h.events.filterIsInstance<BandEvent.Failed>().single())
    }

    @Test
    fun `v1-only band is reported as unsupported`() {
        val h = Harness(bandKey = key, transportVersion = 1)
        h.session.start()
        h.pump()
        assertEquals(BandEvent.Failed(Failure.UnsupportedTransport(1)), h.events.filterIsInstance<BandEvent.Failed>().single())
    }

    @Test
    fun `resends unacknowledged frames when the band asks`() {
        val h = Harness(bandKey = key)
        h.session.start()
        h.pump()
        h.band.dropNextFromPhone = true
        h.session.requestBattery() // lost on the way
        h.band.sendNack()
        h.pump()
        assertEquals(1, h.events.filterIsInstance<BandEvent.Battery>().size)
    }

    private inner class Harness(
        bandKey: ByteArray,
        bound: Boolean = true,
        transportVersion: Int = 2,
        val chunkSize: Int = 1 shl 20,
        capV3: Long? = 0x4001000,
    ) {
        val band = FakeBand(bandKey, bound, transportVersion, capV3)
        val events = mutableListOf<BandEvent>()
        val stages get() = events.filterIsInstance<BandEvent.StageChanged>().map { it.stage }
        val session = BandSession(
            authKey = AuthKey.fromBytes(key),
            phone = phone,
            send = band::fromPhone,
            onEvent = { events += it },
            randomBytes = { Random(3).nextBytes(it) },
        )

        fun pump() {
            while (true) {
                val bytes = band.takeOutput() ?: return
                bytes.toList().chunked(chunkSize).forEach { session.onBytes(it.toByteArray()) }
            }
        }
    }
}

/**
 * The band's side of the protocol, written against the documented wire format with
 * BouncyCastle for all crypto, so it doesn't share code paths with what it's testing.
 */
private class FakeBand(
    private val authKey: ByteArray,
    private val bound: Boolean,
    private val transportVersion: Int,
    private val capV3: Long?,
) {
    private val out = ArrayDeque<ByteArray>()
    private val reader = SppV2Reader()
    private var versionDone = false
    private var seq = 0
    private var phoneNonce = ByteArray(0)
    private val bandNonce = Random(4).nextBytes(16)
    private var okm = ByteArray(0)
    private var expectedFromPhone = 0

    var phoneSeen: PhoneInfo? = null
    val clocks = mutableListOf<Clock>()
    var dataSent = 0
    var acksReceived = 0
    var dropNextFromPhone = false
    var lastCharge: Pair<Int, Int>? = null

    /** The state the band sends on its own; without [charging] it only says how it's worn. */
    fun sendState(charging: Int?) = reply(2, 79, encrypt = true) {
        message(4, ProtoWriter().message(49, ProtoWriter().apply { if (charging != null) uint(1, charging) }.uint(2, 1)))
    }

    fun takeOutput(): ByteArray? = out.removeFirstOrNull()

    fun fromPhone(bytes: ByteArray) {
        if (dropNextFromPhone) {
            dropNextFromPhone = false
            return
        }
        if (!versionDone) {
            assertContentEquals(SppV1.versionRequest(), bytes)
            versionDone = true
            val payload = byteArrayOf(transportVersion.toByte(), 0, 0)
            out += hex("badcfe 00 80") + byteArrayOf((payload.size + 3).toByte(), 0) + hex("00 00 00") + payload + hex("ef")
            return
        }
        reader.feed(bytes).forEach(::onFrame)
    }

    fun sendNack() {
        out += SppV2Frame(FrameType.NACK, expectedFromPhone, ByteArray(0)).encode()
    }

    private fun onFrame(frame: SppV2Frame) {
        when (frame.type) {
            FrameType.SESSION_CONFIG -> {
                assertEquals(1, frame.payload[0].toInt())
                out += SppV2Frame(FrameType.SESSION_CONFIG, 0, hex("02 0103000100 00")).encode()
            }
            FrameType.ACK -> acksReceived++
            FrameType.NACK -> error("phone shouldn't NACK")
            FrameType.DATA -> {
                assertEquals(expectedFromPhone, frame.sequence, "phone frames must be in order")
                expectedFromPhone = (expectedFromPhone + 1) and 0xFF
                out += SppV2Frame(FrameType.ACK, frame.sequence, ByteArray(0)).encode()
                val channel = frame.payload[0].toInt()
                val encrypted = frame.payload[1].toInt() == 2
                assertEquals(1, channel)
                val body = frame.payload.copyOfRange(2, frame.payload.size)
                onCommand(ProtoMessage.parse(if (encrypted) ctr(phoneEncKey(), body) else body))
            }
        }
    }

    private fun onCommand(cmd: ProtoMessage) {
        val type = cmd.int(1)
        val subtype = cmd.int(2)
        when (type to subtype) {
            1 to 26 -> {
                phoneNonce = cmd.message(3)!!.message(30)!!.bytes(1)!!
                if (!bound) return reply(1, 26, encrypt = false) { message(3, ProtoWriter().uint(8, 4)) }
                okm = ByteArray(64).also {
                    HKDFBytesGenerator(SHA256Digest()).apply {
                        init(HKDFParameters(authKey, phoneNonce + bandNonce, "miwear-auth".toByteArray()))
                        generateBytes(it, 0, 64)
                    }
                }
                val proof = hmac(phoneDecKey(), bandNonce + phoneNonce)
                reply(1, 26, encrypt = false) {
                    message(3, ProtoWriter().message(31, ProtoWriter().bytes(1, bandNonce).bytes(2, proof)))
                }
            }
            1 to 27 -> {
                val confirm = cmd.message(3)!!.message(32)!!
                assertContentEquals(hmac(phoneEncKey(), phoneNonce + bandNonce), confirm.bytes(1))
                val nonce = okm.copyOfRange(36, 40) + ByteArray(8)
                val info = ProtoMessage.parse(ccmDecrypt(phoneEncKey(), nonce, confirm.bytes(2)!!))
                assertEquals(0, info.int(1), "device type must be sent explicitly")
                phoneSeen = PhoneInfo(
                    apiLevel = Float.fromBits(info.bytes(2)!!.leInt()).toInt(),
                    model = info.string(3)!!,
                    region = info.string(5)!!,
                )
                reply(1, 27, encrypt = false) {
                    val confirm = ProtoWriter().bool(1, true).uint(2, 0x30040).uint(3, 5)
                    capV3?.let { confirm.uint(4, it) }
                    message(3, ProtoWriter().message(33, confirm))
                }
            }
            2 to 3 -> {
                val c = cmd.message(4)!!.message(4)!!
                val date = c.message(1)!!
                val time = c.message(2)!!
                val tz = c.message(3)!!
                clocks += Clock(
                    date.int(1)!!, date.int(2)!!, date.int(3)!!,
                    time.int(1)!!, time.int(2)!!, time.int(3)!!, time.int(4)!!,
                    zone = tz.sint(1)!!, dst = tz.sint(2)!!, name = tz.string(3)!!, not24h = c.bool(4)!!,
                )
            }
            2 to 1 -> reply(2, 1, encrypt = true) {
                val battery = ProtoWriter().uint(1, 87).uint(2, 1)
                lastCharge?.let { (state, at) -> battery.message(3, ProtoWriter().uint(1, state).uint(2, at)) }
                message(4, ProtoWriter().message(2, ProtoWriter().message(1, battery)))
            }
            2 to 2 -> reply(2, 2, encrypt = true) {
                message(
                    4,
                    ProtoWriter().message(
                        3,
                        ProtoWriter().string(1, "63269/DY0000000065").string(2, "3.1.42").string(3, "").string(4, "M2507B1"),
                    ),
                )
            }
            else -> error("unexpected command $type/$subtype")
        }
    }

    private fun reply(type: Int, subtype: Int, encrypt: Boolean, body: ProtoWriter.() -> Unit) {
        val command = ProtoWriter().uint(1, type).uint(2, subtype).apply(body).toByteArray()
        val payload = byteArrayOf(1, if (encrypt) 2 else 1) + (if (encrypt) ctr(phoneDecKey(), command) else command)
        out += SppV2Frame(FrameType.DATA, seq, payload).encode()
        seq = (seq + 1) and 0xFF
        dataSent++
    }

    // The phone decrypts with okm[0:16] and encrypts with okm[16:32].
    private fun phoneDecKey() = okm.copyOfRange(0, 16)
    private fun phoneEncKey() = okm.copyOfRange(16, 32)

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray {
        val mac = HMac(SHA256Digest())
        mac.init(KeyParameter(key))
        mac.update(data, 0, data.size)
        return ByteArray(32).also { mac.doFinal(it, 0) }
    }

    private fun ctr(key: ByteArray, data: ByteArray): ByteArray {
        val cipher = SICBlockCipher.newInstance(AESEngine.newInstance())
        cipher.init(true, ParametersWithIV(KeyParameter(key), key))
        return ByteArray(data.size).also { cipher.processBytes(data, 0, data.size, it, 0) }
    }

    private fun ccmDecrypt(key: ByteArray, nonce: ByteArray, data: ByteArray): ByteArray {
        val cipher = CCMBlockCipher.newInstance(AESEngine.newInstance())
        cipher.init(false, AEADParameters(KeyParameter(key), 32, nonce))
        val outBuf = ByteArray(cipher.getOutputSize(data.size))
        val n = cipher.processBytes(data, 0, data.size, outBuf, 0)
        cipher.doFinal(outBuf, n)
        assertTrue(outBuf.isNotEmpty())
        return outBuf
    }
}

data class Clock(
    val year: Int, val month: Int, val day: Int,
    val hour: Int, val minute: Int, val second: Int, val millis: Int,
    val zone: Int, val dst: Int, val name: String, val not24h: Boolean,
)

private fun ByteArray.leInt(): Int =
    (this[0].toInt() and 0xFF) or ((this[1].toInt() and 0xFF) shl 8) or
        ((this[2].toInt() and 0xFF) shl 16) or ((this[3].toInt() and 0xFF) shl 24)
