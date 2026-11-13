package club.touchtech.openmemeband.protocol.crypto

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** HKDF with HMAC-SHA256, as specified in RFC 5869. */
public object Hkdf {
    private const val ALGORITHM = "HmacSHA256"
    private const val HASH_LEN = 32

    /** Extract-then-expand: returns [length] bytes of output keying material. */
    public fun sha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray =
        expand(extract(salt, ikm), info, length)

    /** HKDF-Extract: `PRK = HMAC(salt, ikm)`. An empty salt means 32 zero bytes. */
    public fun extract(salt: ByteArray, ikm: ByteArray): ByteArray {
        val key = if (salt.isEmpty()) ByteArray(HASH_LEN) else salt
        return mac(key).doFinal(ikm)
    }

    /** HKDF-Expand: `T(i) = HMAC(PRK, T(i-1) ‖ info ‖ i)`, concatenated and truncated. */
    public fun expand(prk: ByteArray, info: ByteArray, length: Int): ByteArray {
        require(length in 0..255 * HASH_LEN) { "HKDF output length out of range: $length" }
        val mac = mac(prk)
        val out = ByteArray(length)
        var previous = ByteArray(0)
        var offset = 0
        var counter = 1
        while (offset < length) {
            mac.update(previous)
            mac.update(info)
            mac.update(counter.toByte())
            previous = mac.doFinal()
            val n = minOf(previous.size, length - offset)
            previous.copyInto(out, destinationOffset = offset, endIndex = n)
            offset += n
            counter++
        }
        return out
    }

    private fun mac(key: ByteArray): Mac =
        Mac.getInstance(ALGORITHM).apply { init(SecretKeySpec(key, ALGORITHM)) }
}

/** HMAC-SHA256 of the concatenation of [parts]. */
public fun hmacSha256(key: ByteArray, vararg parts: ByteArray): ByteArray {
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(SecretKeySpec(key, "HmacSHA256"))
    parts.forEach(mac::update)
    return mac.doFinal()
}
