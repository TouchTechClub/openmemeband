package club.touchtech.openmemeband.protocol.auth

import club.touchtech.openmemeband.protocol.bcCcm
import club.touchtech.openmemeband.protocol.bcHkdf
import club.touchtech.openmemeband.protocol.bcHmac
import club.touchtech.openmemeband.protocol.toHex
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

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
    private val okm = bcHkdf(authKey.toByteArray(), phoneNonce + bandNonce, "miwear-auth".toByteArray(), 64)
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
}
