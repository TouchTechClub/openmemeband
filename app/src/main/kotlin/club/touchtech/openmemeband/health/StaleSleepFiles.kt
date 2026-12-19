package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.ActivityFileId

/**
 * Tells which stored rows came from files an earlier build parsed by mistake. Sleep and HRV rows
 * keep the key of the raw file they came from ([ActivityFileId.key]), and the key holds the file's
 * type and subtype, so the file is identified by its own ID rather than by the source stored on
 * the row (an all-day file and a subtype 7 file were both stored as source 8).
 */
internal object StaleSleepFiles {
    /** Whether [key] is the ID of a daily (type 0) subtype 7 file. A Mi Fitness import or any other text isn't. */
    fun isDailySubtype7(key: String): Boolean {
        val id = idOf(key) ?: return false
        return id.type == 0 && id.subtype == 7
    }

    /** The file ID a stored key names, or null when it isn't one. */
    fun idOf(key: String): ActivityFileId? {
        if (key.length != ActivityFileId.SIZE * 2) return null
        val bytes = ByteArray(ActivityFileId.SIZE)
        for (i in bytes.indices) {
            val hi = Character.digit(key[2 * i], 16)
            val lo = Character.digit(key[2 * i + 1], 16)
            if (hi < 0 || lo < 0) return null
            bytes[i] = ((hi shl 4) or lo).toByte()
        }
        return ActivityFileId.parse(bytes)
    }
}
