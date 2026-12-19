package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter

/** How much of the band's storage is in use, in bytes. */
public data class StorageSpace(val used: Long, val total: Long) {
    /** What's left; never below 0. */
    public val free: Long get() = (total - used).coerceAtLeast(0)
}

/**
 * The band's storage (System.44, 2/62): how much room faces and apps have left.
 * See docs/protocol/spec-watchfaces-apps.md §1.9. Not yet confirmed on hardware.
 */
public object BandStorage {
    /** 2/62: only type and subtype, no body. The band answers 2/62 with System.44. */
    public fun request(): ByteArray = ProtoWriter().uint(1, Alerts.TYPE_SYSTEM).uint(2, SUB_GET).toByteArray()

    /**
     * System.44 `{1: used u64, 2: total u64}`, or null when the reply has none, leaves either
     * number out (both are required, so a missing one is unknown, not 0), or makes no sense (more
     * used than there is).
     */
    internal fun parse(system: ProtoMessage?): StorageSpace? {
        val s = system?.message(F_STORAGE) ?: return null
        val total = s.uint(2) ?: return null
        val used = s.uint(1) ?: return null
        if (total <= 0 || used < 0 || used > total) return null
        return StorageSpace(used, total)
    }

    internal const val SUB_GET = 62
    internal const val F_STORAGE = 44
}
