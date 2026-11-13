package club.touchtech.openmemeband.protocol.auth

import club.touchtech.openmemeband.protocol.crypto.AesCcm
import club.touchtech.openmemeband.protocol.crypto.Hkdf
import club.touchtech.openmemeband.protocol.crypto.hmacSha256
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Keys for one encrypted session, derived during the per-connection handshake.
 *
 * Handshake (see docs/protocol/pairing-and-auth.md §1):
 * 1. The phone sends a 16-byte random `phoneNonce`.
 * 2. The band answers with `bandNonce` and an HMAC proving it knows the auth key.
 * 3. Both sides run HKDF-SHA256(ikm = authKey, salt = phoneNonce ‖ bandNonce, info = "miwear-auth")
 *    and split the 64-byte output into the keys and nonce prefixes below.
 * 4. The phone proves itself with [appConfirmation]. On the v2 serial transport later commands use
 * [encryptStream]/[decryptStream] (AES-CTR); AES-CCM ([encrypt]) protects the phone info in step 4.
 */
public class SessionKeys private constructor(
    private val decryptionKey: ByteArray,
    private val encryptionKey: ByteArray,
    private val decryptionNoncePrefix: ByteArray,
    private val encryptionNoncePrefix: ByteArray,
    private val phoneNonce: ByteArray,
    private val bandNonce: ByteArray,
) {
    private val encryptor = AesCcm(encryptionKey, TAG_LENGTH)
    private val decryptor = AesCcm(decryptionKey, TAG_LENGTH)

    /** True if the band's HMAC over `bandNonce ‖ phoneNonce` matches, i.e. it holds the same auth key. */
    public fun verifyBand(bandHmac: ByteArray): Boolean =
        MessageDigest.isEqual(hmacSha256(decryptionKey, bandNonce, phoneNonce), bandHmac)

    /** The phone's proof for the confirm step: HMAC over `phoneNonce ‖ bandNonce`. */
    public fun appConfirmation(): ByteArray = hmacSha256(encryptionKey, phoneNonce, bandNonce)

    /** Encrypts an outgoing payload; [counter] is the per-packet sequence number. */
    public fun encrypt(plaintext: ByteArray, counter: Int): ByteArray =
        encryptor.encrypt(nonce(encryptionNoncePrefix, counter), plaintext)

    /** Decrypts an incoming payload. Incoming packets use a zero counter. */
    public fun decrypt(ciphertextAndTag: ByteArray): ByteArray =
        decryptor.decrypt(nonce(decryptionNoncePrefix, 0), ciphertextAndTag)

    /**
     * Encrypts an outgoing command on the v2 serial transport: AES-128-CTR keyed with the
     * encryption key, with the key itself as the initial counter block. There is no MAC; the
     * handshake HMACs are what prove both sides hold the auth key.
     */
    public fun encryptStream(plaintext: ByteArray): ByteArray = ctr(encryptionKey, plaintext)

    /** Decrypts an incoming v2 command; same scheme as [encryptStream] with the decryption key. */
    public fun decryptStream(ciphertext: ByteArray): ByteArray = ctr(decryptionKey, ciphertext)

    private fun ctr(key: ByteArray, data: ByteArray): ByteArray =
        Cipher.getInstance("AES/CTR/NoPadding").run {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(key))
            doFinal(data)
        }

    public companion object {
        public const val NONCE_SIZE: Int = 16
        private const val TAG_LENGTH = 4
        private val INFO = "miwear-auth".toByteArray(Charsets.US_ASCII)

        public fun derive(authKey: AuthKey, phoneNonce: ByteArray, bandNonce: ByteArray): SessionKeys {
            require(phoneNonce.size == NONCE_SIZE && bandNonce.size == NONCE_SIZE) { "Nonces must be 16 bytes" }
            val okm = Hkdf.sha256(
                ikm = authKey.toByteArray(),
                salt = phoneNonce + bandNonce,
                info = INFO,
                length = 64,
            )
            return SessionKeys(
                decryptionKey = okm.copyOfRange(0, 16),
                encryptionKey = okm.copyOfRange(16, 32),
                decryptionNoncePrefix = okm.copyOfRange(32, 36),
                encryptionNoncePrefix = okm.copyOfRange(36, 40),
                phoneNonce = phoneNonce.copyOf(),
                bandNonce = bandNonce.copyOf(),
            )
        }

        /** 12-byte CCM nonce: 4-byte prefix ‖ int32 0 ‖ int32 counter, little-endian. */
        internal fun nonce(prefix: ByteArray, counter: Int): ByteArray =
            ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
                .put(prefix)
                .putInt(0)
                .putInt(counter)
                .array()
    }
}
