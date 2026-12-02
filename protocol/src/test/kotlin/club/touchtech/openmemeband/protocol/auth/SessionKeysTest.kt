package club.touchtech.openmemeband.protocol.auth

import club.touchtech.openmemeband.protocol.toHex
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.engines.AESEngine
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.macs.HMac
import org.bouncycastle.crypto.modes.CCMBlockCipher
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.params.KeyParameter

/**
 * Plays the band's side of the handshake with an independent implementation (BouncyCastle)
 * and checks our phone side agrees on every derived value.
 */
class SessionKeysTest {
    private val random = Random(7)
    private val authKey = AuthKey.fromBytes(random.nextBytes(16))
    private val phoneNonce = random.nextBytes(16)
    private val bandNonce = random.nextBytes(16)
    private val session = SessionKeys.derive(authKey, phoneNonce, bandNonce)

    /** The band's view of the 64-byte HKDF output. */
    private val okm = ByteArray(64).also {
        HKDFBytesGenerator(SHA256Digest()).apply {
            init(HKDFParameters(authKey.toByteArray(), phoneNonce + bandNonce, "miwear-auth".toByteArray()))
            generateBytes(it, 0, 64)
        }
    }
    private val phoneDecKey = okm.copyOfRange(0, 16)
    private val phoneEncKey = okm.copyOfRange(16, 32)

    @Test
    fun `accepts the band's proof and rejects a wrong one`() {
        val bandHmac = bcHmac(phoneDecKey, bandNonce + phoneNonce)
        assertTrue(session.verifyBand(bandHmac))
        assertFalse(session.verifyBand(bandHmac.copyOf().also { it[0] = (it[0] + 1).toByte() }))
    }

    @Test
    fun `app confirmation is HMAC of phone nonce then band nonce`() {
        assertEquals(bcHmac(phoneEncKey, phoneNonce + bandNonce).toHex(), session.appConfirmation().toHex())
    }

    @Test
    fun `encrypts with the expected key and nonce layout`() {
        val payload = "set time".toByteArray()
        val counter = 3
        val expectedNonce = okm.copyOfRange(36, 40) + byteArrayOf(0, 0, 0, 0) + byteArrayOf(3, 0, 0, 0)
        val expected = bcCcm(phoneEncKey, expectedNonce, payload, encrypt = true)
        assertEquals(expected.toHex(), session.encrypt(payload, counter).toHex())
    }

    @Test
    fun `decrypts what the band sends`() {
        val payload = "battery 87%".toByteArray()
        val bandNonceBytes = okm.copyOfRange(32, 36) + ByteArray(8)
        val fromBand = bcCcm(phoneDecKey, bandNonceBytes, payload, encrypt = true)
        assertContentEquals(payload, session.decrypt(fromBand))
    }

    private fun bcHmac(key: ByteArray, data: ByteArray): ByteArray {
        val mac = HMac(SHA256Digest())
        mac.init(KeyParameter(key))
        mac.update(data, 0, data.size)
        return ByteArray(32).also { mac.doFinal(it, 0) }
    }

    private fun bcCcm(key: ByteArray, nonce: ByteArray, input: ByteArray, encrypt: Boolean): ByteArray {
        val cipher = CCMBlockCipher.newInstance(AESEngine.newInstance())
        cipher.init(encrypt, AEADParameters(KeyParameter(key), 32, nonce))
        val out = ByteArray(cipher.getOutputSize(input.size))
        val n = cipher.processBytes(input, 0, input.size, out, 0)
        cipher.doFinal(out, n)
        return out
    }
}
