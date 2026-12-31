package club.touchtech.openmemeband.protocol

import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.engines.AESEngine
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.macs.HMac
import org.bouncycastle.crypto.modes.CCMBlockCipher
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.params.KeyParameter

// BouncyCastle's versions of the band's crypto, to check ours against. They must not use the main code.

internal fun bcHkdf(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray = ByteArray(length).also {
    HKDFBytesGenerator(SHA256Digest()).apply {
        init(HKDFParameters(ikm, salt, info))
        generateBytes(it, 0, length)
    }
}

internal fun bcHmac(key: ByteArray, data: ByteArray): ByteArray {
    val mac = HMac(SHA256Digest())
    mac.init(KeyParameter(key))
    mac.update(data, 0, data.size)
    return ByteArray(32).also { mac.doFinal(it, 0) }
}

/** AES-CCM with a 4-byte tag. */
internal fun bcCcm(key: ByteArray, nonce: ByteArray, input: ByteArray, encrypt: Boolean, aad: ByteArray = ByteArray(0)): ByteArray {
    val cipher = CCMBlockCipher.newInstance(AESEngine.newInstance())
    cipher.init(encrypt, AEADParameters(KeyParameter(key), 32, nonce, aad))
    val out = ByteArray(cipher.getOutputSize(input.size))
    val n = cipher.processBytes(input, 0, input.size, out, 0)
    cipher.doFinal(out, n)
    return out
}
