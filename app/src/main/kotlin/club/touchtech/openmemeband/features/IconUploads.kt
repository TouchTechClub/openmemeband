package club.touchtech.openmemeband.features

import club.touchtech.openmemeband.protocol.features.DataUpload
import club.touchtech.openmemeband.protocol.features.UploadAck

/**
 * The icon upload waiting for the band's answer, one at a time. One left unanswered for
 * [GIVE_UP_MS] no longer holds up other uploads, and an answer that still comes to it isn't taken
 * for theirs. [now] is a clock that never goes back, in milliseconds.
 */
internal class IconUploads(private val now: () -> Long) {
    class Upload(val packageName: String, val data: ByteArray) {
        val md5: ByteArray = DataUpload.md5(data)
    }

    private var waiting: Upload? = null
    private var since = 0L

    /** The md5s of uploads given up on this connection. */
    private val givenUp = mutableListOf<ByteArray>()

    val busy: Boolean get() = waiting != null && now() - since < GIVE_UP_MS

    /** Makes [upload] the one waiting; false while another still is. */
    fun start(upload: Upload): Boolean {
        if (busy) return false
        giveUp()
        givenUp.removeAll { it.contentEquals(upload.md5) }
        waiting = upload
        since = now()
        return true
    }

    /** Stops waiting for the answer. */
    fun giveUp() {
        waiting?.let { givenUp += it.md5 }
        waiting = null
    }

    /** Whether [ack] names an upload that was given up. */
    fun isLate(ack: UploadAck): Boolean = givenUp.any { it.contentEquals(ack.md5) }

    /** The upload [ack] answers, which then no longer waits; null when it isn't for the one waiting. */
    fun answered(ack: UploadAck): Upload? {
        val upload = waiting ?: return null
        if (ack.md5 != null && !ack.md5.contentEquals(upload.md5)) return null
        waiting = null
        // An answer that names no upload could be a late one: drop both rather than send this one unasked.
        if (ack.md5 == null && givenUp.isNotEmpty()) {
            givenUp.clear()
            return null
        }
        return upload
    }

    /** The link dropped: nothing will be answered any more. */
    fun reset() {
        waiting = null
        givenUp.clear()
    }

    companion object {
        /** Well over the 8 s an answer may take, so a slow band isn't given up on. */
        const val GIVE_UP_MS = 30_000L
    }
}
