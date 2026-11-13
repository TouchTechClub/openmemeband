package club.touchtech.openmemeband.protocol.crypto

import club.touchtech.openmemeband.protocol.hex
import club.touchtech.openmemeband.protocol.toHex
import org.bouncycastle.crypto.engines.AESEngine
import org.bouncycastle.crypto.modes.CCMBlockCipher
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.KeyParameter
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class AesCcmTest {
    private val nistKey = hex("404142434445464748494a4b4c4d4e4f")

    @Test
    fun `NIST SP 800-38C example 1 (4-byte tag)`() {
        val ccm = AesCcm(nistKey, tagLength = 4)
        val out = ccm.encrypt(nonce = hex("10111213141516"), plaintext = hex("20212223"), aad = hex("0001020304050607"))
        assertEquals("7162015b4dac255d", out.toHex())
    }

    @Test
    fun `NIST SP 800-38C example 2 (6-byte tag)`() {
        val ccm = AesCcm(nistKey, tagLength = 6)
        val out = ccm.encrypt(
            nonce = hex("1011121314151617"),
            plaintext = hex("202122232425262728292a2b2c2d2e2f"),
            aad = hex("000102030405060708090a0b0c0d0e0f"),
        )
        assertEquals("d2a1f0e051ea5f62081a7792073d593d1fc64fbfaccd", out.toHex())
    }

    @Test
    fun `matches BouncyCastle with the band's parameters`() {
        val random = Random(42)
        repeat(200) {
            val key = random.nextBytes(16)
            val nonce = random.nextBytes(12)
            val plaintext = random.nextBytes(random.nextInt(0, 300))
            val aad = if (random.nextBoolean()) random.nextBytes(random.nextInt(1, 40)) else ByteArray(0)

            val ours = AesCcm(key, tagLength = 4).encrypt(nonce, plaintext, aad)
            assertEquals(bouncyCastle(key, nonce, plaintext, aad, encrypt = true).toHex(), ours.toHex())
            assertContentEquals(plaintext, AesCcm(key, tagLength = 4).decrypt(nonce, ours, aad))
        }
    }

    @Test
    fun `rejects a tampered ciphertext`() {
        val ccm = AesCcm(ByteArray(16) { it.toByte() })
        val nonce = ByteArray(12)
        val sealed = ccm.encrypt(nonce, "hello band".toByteArray())
        sealed[0] = (sealed[0].toInt() xor 1).toByte()
        assertFailsWith<AuthenticationFailedException> { ccm.decrypt(nonce, sealed) }
    }

    private fun bouncyCastle(key: ByteArray, nonce: ByteArray, input: ByteArray, aad: ByteArray, encrypt: Boolean): ByteArray {
        val cipher = CCMBlockCipher.newInstance(AESEngine.newInstance())
        cipher.init(encrypt, AEADParameters(KeyParameter(key), 32, nonce, aad))
        val out = ByteArray(cipher.getOutputSize(input.size))
        val n = cipher.processBytes(input, 0, input.size, out, 0)
        cipher.doFinal(out, n)
        return out
    }
}
