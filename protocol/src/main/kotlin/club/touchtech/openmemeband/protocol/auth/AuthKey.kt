package club.touchtech.openmemeband.protocol.auth

/**
 * The 16-byte per-band secret created when the band is bound to an account.
 *
 * Users paste it as 32 hex characters, optionally prefixed with `0x`, and often with stray
 * spaces or colons from copying, so [parse] is forgiving about formatting.
 */
public class AuthKey private constructor(private val bytes: ByteArray) {

    /** A copy of the raw key bytes. */
    public fun toByteArray(): ByteArray = bytes.copyOf()

    /** Lower-case 32-character hex, the format other apps export and accept. */
    public fun toHex(): String = bytes.joinToString("") { "%02x".format(it) }

    override fun equals(other: Any?): Boolean = other is AuthKey && bytes.contentEquals(other.bytes)
    override fun hashCode(): Int = bytes.contentHashCode()

    /** Never print the secret by accident. */
    override fun toString(): String = "AuthKey(****${toHex().takeLast(4)})"

    public companion object {
        public const val SIZE_BYTES: Int = 16

        /** Parses a hex key, or returns a [ParseResult.Invalid] with a user-facing reason. */
        public fun parse(input: String): ParseResult {
            val cleaned = input.trim()
                .removePrefix("0x").removePrefix("0X")
                .filterNot { it.isWhitespace() || it == ':' || it == '-' }
            if (cleaned.isEmpty()) return ParseResult.Invalid(InvalidReason.EMPTY)
            if (!cleaned.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) {
                return ParseResult.Invalid(InvalidReason.NOT_HEX)
            }
            if (cleaned.length != SIZE_BYTES * 2) {
                return ParseResult.Invalid(InvalidReason.WRONG_LENGTH, cleaned.length)
            }
            val bytes = ByteArray(SIZE_BYTES) { i -> cleaned.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
            return ParseResult.Valid(AuthKey(bytes))
        }

        public fun fromBytes(bytes: ByteArray): AuthKey {
            require(bytes.size == SIZE_BYTES) { "Auth key must be $SIZE_BYTES bytes, was ${bytes.size}" }
            return AuthKey(bytes.copyOf())
        }
    }

    public sealed interface ParseResult {
        public data class Valid(val key: AuthKey) : ParseResult
        public data class Invalid(val reason: InvalidReason, val hexDigits: Int = 0) : ParseResult
    }

    public enum class InvalidReason { EMPTY, NOT_HEX, WRONG_LENGTH }
}
