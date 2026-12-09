package club.touchtech.openmemeband.protocol.session

import club.touchtech.openmemeband.protocol.hex
import club.touchtech.openmemeband.protocol.messages.PhoneInfo
import club.touchtech.openmemeband.protocol.transport.FrameType
import club.touchtech.openmemeband.protocol.transport.SppV1
import club.touchtech.openmemeband.protocol.transport.SppV2Frame
import club.touchtech.openmemeband.protocol.transport.SppV2Reader
import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import javax.crypto.KeyAgreement
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.engines.AESEngine
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.macs.HMac
import org.bouncycastle.crypto.modes.CCMBlockCipher
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.params.KeyParameter

class BindSessionTest {
    private val phone = PhoneInfo(apiLevel = 36, model = "A142", region = "EN")

    @Test
    fun `button mode binds and both sides derive the same key`() {
        val h = Harness(BindBand(oobMode = 3))
        h.session.start()
        h.pump()

        assertEquals(
            listOf(BindStage.VERSION, BindStage.SESSION, BindStage.BIND_INFO, BindStage.VERIFY, BindStage.CONFIRM, BindStage.RESULT, BindStage.DONE),
            h.stages,
        )
        assertTrue(h.events.contains(BindEvent.ConfirmOnBand))
        val bound = h.events.filterIsInstance<BindEvent.Bound>().single()
        assertContentEquals(h.band.authKey, bound.key.toByteArray())
        assertEquals("user-1", h.band.userIdSeen)
        assertEquals("A142", h.band.phoneModelSeen)
        assertContentEquals(md5("user-1"), h.band.userIdMd5Seen)
        assertEquals(md5Hex("AA:BB:CC:DD:EE:FFuser-1"), h.band.appDeviceIdSeen)
    }

    @Test
    fun `code mode asks for the code and checks it locally`() {
        val h = Harness(BindBand(oobMode = 2, code = "4821"))
        h.session.start()
        h.pump()
        assertEquals(BindStage.NEED_CODE, h.session.stage)

        h.session.submitCode("1111")
        h.pump()
        assertTrue(h.events.contains(BindEvent.WrongCode))
        assertEquals(BindStage.NEED_CODE, h.session.stage)

        h.session.submitCode(" 4821 ")
        h.pump()
        assertEquals(BindStage.DONE, h.session.stage)
        assertContentEquals(h.band.authKey, h.events.filterIsInstance<BindEvent.Bound>().single().key.toByteArray())
    }

    @Test
    fun `an already bound band stops the bind`() {
        val h = Harness(BindBand(oobMode = 3, alreadyBound = true))
        h.session.start()
        h.pump()
        assertEquals(BindFailure.AlreadyBound, h.events.filterIsInstance<BindEvent.Failed>().single().failure)
    }

    @Test
    fun `a server-signed bind is reported, not attempted`() {
        val h = Harness(BindBand(oobMode = 3, verifyMode = 1))
        h.session.start()
        h.pump()
        val failure = assertIs<BindFailure.UnsupportedMode>(h.events.filterIsInstance<BindEvent.Failed>().single().failure)
        assertEquals(1, failure.info.verifyMode)
        assertEquals(0, h.band.verifyRequests)
    }

    @Test
    fun `cancelled on the band`() {
        val h = Harness(BindBand(oobMode = 3, cancelOnBand = true))
        h.session.start()
        h.pump()
        assertEquals(BindFailure.CancelledOnBand, h.events.filterIsInstance<BindEvent.Failed>().single().failure)
    }

    private inner class Harness(val band: BindBand) {
        val events = mutableListOf<BindEvent>()
        val stages get() = events.filterIsInstance<BindEvent.StageChanged>().map { it.stage }
        val session = BindSession(
            userId = "user-1",
            phone = phone,
            send = band::fromPhone,
            onEvent = { events += it },
            randomBytes = { Random(7).nextBytes(it) },
        )

        fun pump() {
            while (true) session.onBytes(band.takeOutput() ?: return)
        }
    }
}

private fun md5(s: String) = MessageDigest.getInstance("MD5").digest(s.toByteArray())
private fun md5Hex(s: String) = md5(s).joinToString("") { "%02x".format(it) }

/** A factory-reset band's side of the local bind, with JDK ECDH and BouncyCastle HKDF/HMAC/CCM. */
private class BindBand(
    private val oobMode: Int,
    private val verifyMode: Int = 2,
    private val code: String = "",
    private val alreadyBound: Boolean = false,
    private val cancelOnBand: Boolean = false,
) {
    private val out = ArrayDeque<ByteArray>()
    private val reader = SppV2Reader()
    private var versionDone = false
    private var seq = 0
    private val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    private val deviceRandom = Random(9).nextBytes(16)
    private var shared = ByteArray(0)
    private var encKey = ByteArray(0)

    var authKey = ByteArray(0)
    var userIdSeen: String? = null
    var userIdMd5Seen: ByteArray? = null
    var appDeviceIdSeen: String? = null
    var phoneModelSeen: String? = null
    var verifyRequests = 0

    fun takeOutput(): ByteArray? = out.removeFirstOrNull()

    fun fromPhone(bytes: ByteArray) {
        if (!versionDone) {
            assertContentEquals(SppV1.versionRequest(), bytes)
            versionDone = true
            val payload = byteArrayOf(2, 0, 0)
            out += hex("badcfe 00 80") + byteArrayOf((payload.size + 3).toByte(), 0) + hex("00 00 00") + payload + hex("ef")
            return
        }
        reader.feed(bytes).forEach(::onFrame)
    }

    private fun onFrame(frame: SppV2Frame) {
        when (frame.type) {
            FrameType.SESSION_CONFIG -> out += SppV2Frame(FrameType.SESSION_CONFIG, 0, hex("02 0103000100 00")).encode()
            FrameType.ACK, FrameType.NACK -> Unit
            FrameType.DATA -> {
                out += SppV2Frame(FrameType.ACK, frame.sequence, ByteArray(0)).encode()
                assertEquals(1, frame.payload[1].toInt(), "bind traffic is plaintext")
                onCommand(ProtoMessage.parse(frame.payload.copyOfRange(2, frame.payload.size)))
            }
        }
    }

    private fun onCommand(cmd: ProtoMessage) {
        assertEquals(1, cmd.int(1))
        val account = cmd.message(3)!!
        when (cmd.int(2)) {
            17 -> {
                userIdMd5Seen = account.message(11)!!.bytes(2)
                if (alreadyBound) return reply(17) { uint(3, 1) }
                reply(17) {
                    message(
                        12,
                        ProtoWriter().uint(1, verifyMode).string(2, "63269/X").string(3, "AA:BB:CC:DD:EE:FF")
                            .string(4, "M2459B1").uint(5, oobMode).string(7, "123456"),
                    )
                }
            }
            18 -> {
                verifyRequests++
                val req = account.message(17)!!
                appDeviceIdSeen = req.string(1)
                val phoneKey = req.bytes(2)!!
                assertEquals(64, phoneKey.size)
                val params = (pair.public as ECPublicKey).params
                val point = ECPoint(BigInteger(1, phoneKey.copyOfRange(0, 32)), BigInteger(1, phoneKey.copyOfRange(32, 64)))
                shared = KeyAgreement.getInstance("ECDH").run {
                    init(pair.private)
                    doPhase(KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(point, params)), true)
                    generateSecret()
                }
                val sign = hmac(shared, deviceRandom + code.toByteArray())
                reply(18) { message(18, ProtoWriter().bytes(1, raw(pair.public as ECPublicKey)).bytes(2, deviceRandom).bytes(3, sign)) }
            }
            19 -> {
                if (cancelOnBand) return reply(19) { uint(3, 6) }
                val req = account.message(19)!!
                val appRandom = req.bytes(1)!!
                assertContentEquals(hmac(shared, appRandom + code.toByteArray()), req.bytes(2))
                val okm = ByteArray(64).also {
                    HKDFBytesGenerator(SHA256Digest()).apply {
                        init(HKDFParameters(shared, appRandom + deviceRandom, "miwear-bind".toByteArray()))
                        generateBytes(it, 0, 64)
                    }
                }
                encKey = okm.copyOfRange(16, 32)
                authKey = okm.copyOfRange(40, 56)
                reply(19) { message(20, ProtoWriter().bool(1, true)) }
            }
            25 -> {
                val sealed = account.message(29)!!.bytes(1)!!
                val nonce = ByteArray(12) { (16 + it).toByte() }
                val ccm = CCMBlockCipher.newInstance(AESEngine.newInstance())
                ccm.init(false, AEADParameters(KeyParameter(encKey), 32, nonce, "bind-data".toByteArray()))
                val plain = ByteArray(ccm.getOutputSize(sealed.size))
                ccm.doFinal(plain, ccm.processBytes(sealed, 0, sealed.size, plain, 0))
                val data = ProtoMessage.parse(plain)
                userIdSeen = data.string(1)
                phoneModelSeen = data.message(2)!!.string(3)
                reply(25) {}
            }
        }
    }

    private fun reply(subtype: Int, account: ProtoWriter.() -> Unit) {
        val body = ProtoWriter().uint(1, 1).uint(2, subtype).message(3, ProtoWriter().apply(account)).toByteArray()
        out += SppV2Frame(FrameType.DATA, seq++ and 0xFF, byteArrayOf(1, 1) + body).encode()
    }

    private fun raw(key: ECPublicKey): ByteArray {
        fun u(n: BigInteger) = n.toByteArray().let { if (it.size > 32) it.copyOfRange(it.size - 32, it.size) else ByteArray(32 - it.size) + it }
        return u(key.w.affineX) + u(key.w.affineY)
    }

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray {
        val mac = HMac(SHA256Digest())
        mac.init(KeyParameter(key))
        mac.update(data, 0, data.size)
        return ByteArray(32).also { mac.doFinal(it, 0) }
    }
}
