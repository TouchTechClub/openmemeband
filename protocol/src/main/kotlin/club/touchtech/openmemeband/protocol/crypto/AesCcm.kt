package club.touchtech.openmemeband.protocol.crypto

import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/** Thrown when an AES-CCM tag does not verify. */
public class AuthenticationFailedException(message: String) : Exception(message)

/**
 * AES in CCM mode (NIST SP 800-38C / RFC 3610), built on the JDK's raw AES block cipher.
 *
 * The JDK has no CCM cipher and Android's bundled provider doesn't expose one, so we
 * implement it here. The band uses a 12-byte nonce and a 4-byte tag; both are parameters.
 */
public class AesCcm(key: ByteArray, private val tagLength: Int = 4) {
    private val aes: Cipher = Cipher.getInstance("AES/ECB/NoPadding").apply {
        init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))
    }

    init {
        require(key.size == 16 || key.size == 24 || key.size == 32) { "AES key must be 16, 24 or 32 bytes" }
        require(tagLength in 4..16 && tagLength % 2 == 0) { "CCM tag length must be even and in 4..16" }
    }

    /** Returns `ciphertext ‖ tag`. */
    public fun encrypt(nonce: ByteArray, plaintext: ByteArray, aad: ByteArray = EMPTY): ByteArray {
        val tag = cbcMac(nonce, plaintext, aad)
        val out = ctr(nonce, plaintext, counterStart = 1)
        val encryptedTag = xor(tag, ctrBlock(nonce, 0)).copyOf(tagLength)
        return out + encryptedTag
    }

    /** Takes `ciphertext ‖ tag`, returns the plaintext or throws [AuthenticationFailedException]. */
    public fun decrypt(nonce: ByteArray, ciphertextAndTag: ByteArray, aad: ByteArray = EMPTY): ByteArray {
        if (ciphertextAndTag.size < tagLength) throw AuthenticationFailedException("Input shorter than tag")
        val split = ciphertextAndTag.size - tagLength
        val ciphertext = ciphertextAndTag.copyOfRange(0, split)
        val receivedTag = ciphertextAndTag.copyOfRange(split, ciphertextAndTag.size)
        val plaintext = ctr(nonce, ciphertext, counterStart = 1)
        val expectedTag = xor(cbcMac(nonce, plaintext, aad), ctrBlock(nonce, 0)).copyOf(tagLength)
        if (!MessageDigest.isEqual(expectedTag, receivedTag)) {
            throw AuthenticationFailedException("CCM tag mismatch")
        }
        return plaintext
    }

    private fun lengthFieldSize(nonce: ByteArray): Int {
        require(nonce.size in 7..13) { "CCM nonce must be 7..13 bytes, was ${nonce.size}" }
        return 15 - nonce.size
    }

    /** B0 ‖ encoded AAD ‖ plaintext, CBC-MACed with a zero IV. Returns the full 16-byte MAC. */
    private fun cbcMac(nonce: ByteArray, plaintext: ByteArray, aad: ByteArray): ByteArray {
        val l = lengthFieldSize(nonce)
        val b0 = ByteArray(BLOCK)
        val flags = (if (aad.isNotEmpty()) 0x40 else 0) or (((tagLength - 2) / 2) shl 3) or (l - 1)
        b0[0] = flags.toByte()
        nonce.copyInto(b0, destinationOffset = 1)
        writeLength(b0, plaintext.size.toLong(), l)

        var mac = aes.doFinal(b0)
        if (aad.isNotEmpty()) mac = macBlocks(mac, encodeAadLength(aad.size) + aad)
        if (plaintext.isNotEmpty()) mac = macBlocks(mac, plaintext)
        return mac
    }

    private fun macBlocks(start: ByteArray, data: ByteArray): ByteArray {
        var mac = start
        var offset = 0
        while (offset < data.size) {
            val block = ByteArray(BLOCK)
            data.copyInto(block, endIndex = minOf(data.size, offset + BLOCK), startIndex = offset)
            mac = aes.doFinal(xor(mac, block))
            offset += BLOCK
        }
        return mac
    }

    private fun ctr(nonce: ByteArray, input: ByteArray, counterStart: Long): ByteArray {
        val out = ByteArray(input.size)
        var counter = counterStart
        var offset = 0
        while (offset < input.size) {
            val keystream = ctrBlock(nonce, counter++)
            val n = minOf(BLOCK, input.size - offset)
            for (i in 0 until n) out[offset + i] = (input[offset + i].toInt() xor keystream[i].toInt()).toByte()
            offset += n
        }
        return out
    }

    private fun ctrBlock(nonce: ByteArray, counter: Long): ByteArray {
        val l = lengthFieldSize(nonce)
        val a = ByteArray(BLOCK)
        a[0] = (l - 1).toByte()
        nonce.copyInto(a, destinationOffset = 1)
        writeLength(a, counter, l)
        return aes.doFinal(a)
    }

    private fun writeLength(block: ByteArray, value: Long, l: Int) {
        var v = value
        for (i in 0 until l) {
            block[BLOCK - 1 - i] = (v and 0xFF).toByte()
            v = v ushr 8
        }
        require(v == 0L) { "Length $value does not fit in $l bytes" }
    }

    private fun encodeAadLength(len: Int): ByteArray = when {
        len < 0xFF00 -> byteArrayOf((len ushr 8).toByte(), len.toByte())
        else -> byteArrayOf(
            0xFF.toByte(), 0xFE.toByte(),
            (len ushr 24).toByte(), (len ushr 16).toByte(), (len ushr 8).toByte(), len.toByte(),
        )
    }

    private fun xor(a: ByteArray, b: ByteArray): ByteArray =
        ByteArray(BLOCK) { (a[it].toInt() xor b[it].toInt()).toByte() }

    private companion object {
        const val BLOCK = 16
        val EMPTY = ByteArray(0)
    }
}
