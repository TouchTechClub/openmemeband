package club.touchtech.openmemeband.protocol.auth

import club.touchtech.openmemeband.protocol.crypto.AesCcm
import club.touchtech.openmemeband.protocol.crypto.Hkdf
import club.touchtech.openmemeband.protocol.crypto.hmacSha256
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import javax.crypto.KeyAgreement

/**
 * The phone's side of the local (offline) bind, docs/protocol/pairing-and-auth.md §2b.
 *
 * The phone and band agree on a secret with P-256 ECDH, prove it to each other with HMACs, and
 * derive the 16-byte [AuthKey] from it with HKDF. No server is involved.
 */
public class LocalBindKeys private constructor(private val pair: KeyPair) {

    /** Our public key as the band expects it: raw X‖Y, 32 bytes each. */
    public val publicKey: ByteArray = rawPoint(pair.public as ECPublicKey)

    /** The ECDH result with the band's key, after [agree]. */
    private var shared: ByteArray? = null

    /** Runs ECDH with the band's raw X‖Y public key. */
    public fun agree(bandPublicKey: ByteArray) {
        require(bandPublicKey.size == POINT_SIZE * 2) { "Band public key is ${bandPublicKey.size} bytes, expected 64" }
        val params = (pair.public as ECPublicKey).params
        val point = ECPoint(
            BigInteger(1, bandPublicKey.copyOfRange(0, POINT_SIZE)),
            BigInteger(1, bandPublicKey.copyOfRange(POINT_SIZE, POINT_SIZE * 2)),
        )
        val bandKey = KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(point, params))
        shared = KeyAgreement.getInstance("ECDH").run {
            init(pair.private)
            doPhase(bandKey, true)
            generateSecret()
        }
    }

    /** True if the band's signature over `deviceRandom ‖ oob` checks out, i.e. it holds the same secret. */
    public fun verifyBand(deviceRandom: ByteArray, deviceSign: ByteArray, oob: String): Boolean =
        MessageDigest.isEqual(hmacSha256(secret(), deviceRandom, oob.toByteArray(Charsets.UTF_8)), deviceSign)

    /** Our proof for the confirm step: HMAC over `appRandom ‖ oob`. */
    public fun appSign(appRandom: ByteArray, oob: String): ByteArray =
        hmacSha256(secret(), appRandom, oob.toByteArray(Charsets.UTF_8))

    /** Derives the bind keys from the shared secret and both randoms. */
    public fun derive(appRandom: ByteArray, deviceRandom: ByteArray): Derived {
        val okm = Hkdf.sha256(ikm = secret(), salt = appRandom + deviceRandom, info = INFO, length = 64)
        return Derived(
            encryptionKey = okm.copyOfRange(16, 32),
            authKey = AuthKey.fromBytes(okm.copyOfRange(40, 56)),
        )
    }

    private fun secret(): ByteArray = checkNotNull(shared) { "agree() first" }

    public class Derived internal constructor(private val encryptionKey: ByteArray, public val authKey: AuthKey) {
        /** Encrypts the bind result for the band: AES-CCM, 4-byte tag, fixed nonce, aad "bind-data". */
        public fun sealBindData(plaintext: ByteArray): ByteArray =
            AesCcm(encryptionKey, 4).encrypt(BIND_DATA_NONCE, plaintext, BIND_DATA_AAD)
    }

    public companion object {
        private const val POINT_SIZE = 32
        private val INFO = "miwear-bind".toByteArray(Charsets.US_ASCII)
        internal val BIND_DATA_NONCE = ByteArray(12) { (16 + it).toByte() }
        internal val BIND_DATA_AAD = "bind-data".toByteArray(Charsets.US_ASCII)

        /** A fresh P-256 key pair. */
        public fun generate(): LocalBindKeys = LocalBindKeys(
            KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair(),
        )

        /** `MD5(MAC upper-case ‖ userId)` as lower-case hex: how the phone names itself to the band. */
        public fun appDeviceId(mac: String, userId: String): String =
            MessageDigest.getInstance("MD5").digest((mac.uppercase() + userId).toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }

        internal fun rawPoint(key: ECPublicKey): ByteArray =
            unsigned(key.w.affineX) + unsigned(key.w.affineY)

        private fun unsigned(n: BigInteger): ByteArray {
            val b = n.toByteArray()
            return when {
                b.size == POINT_SIZE -> b
                b.size > POINT_SIZE -> b.copyOfRange(b.size - POINT_SIZE, b.size)
                else -> ByteArray(POINT_SIZE - b.size) + b
            }
        }
    }
}
