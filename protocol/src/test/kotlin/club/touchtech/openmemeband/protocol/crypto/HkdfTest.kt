package club.touchtech.openmemeband.protocol.crypto

import club.touchtech.openmemeband.protocol.hex
import club.touchtech.openmemeband.protocol.toHex
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.params.HKDFParameters
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

class HkdfTest {

    @Test
    fun `RFC 5869 test case 1`() {
        val okm = Hkdf.sha256(
            ikm = hex("0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b"),
            salt = hex("000102030405060708090a0b0c"),
            info = hex("f0f1f2f3f4f5f6f7f8f9"),
            length = 42,
        )
        assertEquals(
            "3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865",
            okm.toHex(),
        )
    }

    @Test
    fun `matches BouncyCastle for random inputs`() {
        val random = Random(1234)
        repeat(50) {
            val ikm = random.nextBytes(random.nextInt(1, 64))
            val salt = random.nextBytes(random.nextInt(1, 64))
            val info = random.nextBytes(random.nextInt(0, 32))
            val length = random.nextInt(1, 128)

            val expected = ByteArray(length)
            HKDFBytesGenerator(SHA256Digest()).apply {
                init(HKDFParameters(ikm, salt, info))
                generateBytes(expected, 0, length)
            }
            assertEquals(expected.toHex(), Hkdf.sha256(ikm, salt, info, length).toHex())
        }
    }
}
