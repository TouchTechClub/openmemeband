package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Notifications, calls, find band/phone and phone silent mode: what the phone sends.
 * What the band sends is decoded by [Incoming]. See docs/protocol/spec-notifications-calls-find.md.
 */
public data class BandNotification(
    /** Our own handle, positive and unique while the notification is live. The band echoes it back. */
    val id: Int,
    val packageName: String,
    val appName: String,
    val title: String,
    val body: String,
    val postedAt: LocalDateTime,
    /** Android's StatusBarNotification key; enables "Open on phone" when [openOnPhone] is set. */
    val key: String? = null,
    val openOnPhone: Boolean = false,
    /**
     * Offers the band's quick replies (field 11). Known for calls; for other notifications the
     * Band 10's behaviour is being tested (spec §1.6).
     */
    val repliesAllowed: Boolean = false,
)

/** Identifies a notification shown on the band. [packageName] may come back truncated from the band. */
public data class NotificationRef(val id: Int, val packageName: String, val key: String? = null)

public object Alerts {
    /** Limits we apply ourselves; the band's own are unknown (spec §1.3). */
    public const val MAX_TITLE_BYTES: Int = 64
    public const val MAX_BODY_BYTES: Int = 512

    /** Package and id the band uses for the call screen. */
    public const val CALL_PACKAGE: String = "phone"
    public const val CALL_ID: Int = 0

    private val STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss", Locale.ROOT)

    /** 7/0: shows a notification. */
    public fun notify(n: BandNotification): ByteArray {
        val inner = ProtoWriter()
            .string(1, n.packageName)
            .string(2, clip(n.appName.ifBlank { "UNKNOWN" }, MAX_TITLE_BYTES))
            .string(3, clip(n.title, MAX_TITLE_BYTES))
            .string(4, "")
            .string(5, clip(n.body, MAX_BODY_BYTES))
            .string(6, STAMP.format(n.postedAt))
            .uint(7, n.id)
        if (n.repliesAllowed) inner.bool(11, true)
        if (n.key != null) {
            inner.string(12, n.key)
            if (n.openOnPhone) inner.bool(13, true)
        }
        return notificationCommand(SUB_SEND) { message(F_NOTIFICATION2, ProtoWriter().message(1, inner)) }
    }

    /** 7/0 with the call flag: the band shows its call screen with reject and mute. */
    public fun incomingCall(callerName: String?, number: String?, postedAt: LocalDateTime, repliesAllowed: Boolean): ByteArray {
        val inner = ProtoWriter()
            .string(1, CALL_PACKAGE)
            .string(2, CALL_PACKAGE)
            .string(3, clip(callerName?.takeIf { it.isNotBlank() } ?: number?.takeIf { it.isNotBlank() } ?: "?", MAX_TITLE_BYTES))
            .string(4, "")
            .string(5, number?.takeIf { it.isNotBlank() } ?: "?")
            .string(6, STAMP.format(postedAt))
            .uint(7, CALL_ID)
            .bool(8, true)
        if (repliesAllowed) inner.bool(11, true)
        return notificationCommand(SUB_SEND) { message(F_NOTIFICATION2, ProtoWriter().message(1, inner)) }
    }

    /** 7/1 for the call: answered, ended or missed on the phone. Closes the band's call screen. */
    public fun callEnded(): ByteArray = dismiss(listOf(NotificationRef(CALL_ID, CALL_PACKAGE)))

    /** 7/1: removes notifications from the band. */
    public fun dismiss(refs: List<NotificationRef>): ByteArray {
        val list = ProtoWriter()
        refs.forEach { ref ->
            val id = ProtoWriter().uint(1, ref.id).string(2, ref.packageName)
            if (ref.key != null) id.string(4, ref.key)
            list.message(1, id)
        }
        return notificationCommand(SUB_DISMISS) { message(F_DISMISS, list) }
    }

    /** 7/14: answers the band's SMS quick reply (7/13). */
    public fun smsReplyResult(sent: Boolean): ByteArray =
        notificationCommand(SUB_REPLY_ACK) { uint(F_REPLY_STATUS, if (sent) 0 else 1) }

    /** 7/9: asks for the call quick replies and how many the band takes. */
    public fun cannedRepliesRequest(): ByteArray =
        notificationCommand(SUB_CANNED_GET) { uint(F_CANNED_REQUEST, 1) }

    /** 7/12: replaces the call quick replies. The caller keeps the count within the band's min/max. */
    public fun setCannedReplies(replies: List<String>, min: Int, max: Int): ByteArray {
        val msg = ProtoWriter().uint(1, min)
        replies.forEach { msg.string(2, clip(it, MAX_TITLE_BYTES)) }
        msg.uint(3, max)
        return notificationCommand(SUB_CANNED_SET) { message(F_CANNED, msg) }
    }

    /** 7/6: asks whether the band lights its screen for notifications. */
    public fun screenOnRequest(): ByteArray = notificationCommand(SUB_SCREEN_ON_GET) {}

    /** 7/15: "yes, I have an icon for this package". The band then asks for pixels. */
    public fun iconAvailable(packageName: String): ByteArray =
        notificationCommand(SUB_ICON) { message(F_ICON_REPLY, ProtoWriter().string(1, packageName)) }

    /** 2/18: makes the band vibrate until [stop] or the user taps it. */
    public fun findBand(start: Boolean): ByteArray =
        systemCommand(SYS_FIND_BAND) { uint(SYS_FIND_DEVICE, if (start) 0 else 1) }

    /** 2/17 from the phone: the user found the phone, so the band closes its "finding phone" screen. */
    public fun findPhoneStopped(): ByteArray = systemCommand(SYS_FIND_PHONE) { uint(SYS_FIND_DEVICE, 1) }

    /** 2/44: tells the band whether the phone's ringer is silenced. */
    public fun phoneSilentMode(silent: Boolean): ByteArray = systemCommand(SYS_SILENT_FROM_PHONE) {
        message(SYS_SILENT_SET, ProtoWriter().message(1, ProtoWriter().bool(1, silent)))
    }

    /** Cuts [text] to at most [maxBytes] UTF-8 bytes without splitting a character; strips control characters. */
    public fun clip(text: String, maxBytes: Int): String {
        val clean = text.replace(Regex("[\\p{Cntrl}&&[^\\n]]"), " ").trim()
        if (clean.toByteArray(Charsets.UTF_8).size <= maxBytes) return clean
        val out = StringBuilder()
        var used = 0
        var i = 0
        val ellipsis = "…"
        val budget = maxBytes - ellipsis.toByteArray(Charsets.UTF_8).size
        while (i < clean.length) {
            val cp = clean.codePointAt(i)
            val n = String(Character.toChars(cp)).toByteArray(Charsets.UTF_8).size
            if (used + n > budget) break
            out.appendCodePoint(cp)
            used += n
            i += Character.charCount(cp)
        }
        return out.toString().trimEnd() + ellipsis
    }

    /** `Command{type 7, subtype, 9: Notification{body}}`. The Notification field is always present. */
    private inline fun notificationCommand(subtype: Int, body: ProtoWriter.() -> Unit): ByteArray =
        ProtoWriter().uint(1, TYPE_NOTIFICATION).uint(2, subtype).message(F_COMMAND_NOTIFICATION, ProtoWriter().apply(body)).toByteArray()

    private inline fun systemCommand(subtype: Int, body: ProtoWriter.() -> Unit): ByteArray =
        ProtoWriter().uint(1, TYPE_SYSTEM).uint(2, subtype).message(F_COMMAND_SYSTEM, ProtoWriter().apply(body)).toByteArray()

    internal const val TYPE_SYSTEM = 2
    internal const val TYPE_NOTIFICATION = 7
    internal const val F_COMMAND_SYSTEM = 4
    internal const val F_COMMAND_NOTIFICATION = 9

    // Notification subtypes
    internal const val SUB_SEND = 0
    internal const val SUB_DISMISS = 1
    internal const val SUB_CALL_REJECT = 2
    internal const val SUB_CALL_MUTE = 5
    internal const val SUB_SCREEN_ON_GET = 6
    internal const val SUB_OPEN_ON_PHONE = 8
    internal const val SUB_CANNED_GET = 9
    internal const val SUB_CANNED_SET = 12
    internal const val SUB_SMS_REPLY = 13
    internal const val SUB_REPLY_ACK = 14
    internal const val SUB_ICON = 15
    internal const val SUB_ICON_QUERY = 16

    // Notification fields
    internal const val F_OPEN_ON_PHONE = 2
    internal const val F_NOTIFICATION2 = 3
    internal const val F_DISMISS = 4
    internal const val F_SCREEN_ON = 7
    internal const val F_CANNED_REQUEST = 8
    internal const val F_CANNED = 9
    internal const val F_SMS_REPLY = 12
    internal const val F_REPLY_STATUS = 13
    internal const val F_ICON_REPLY = 14
    internal const val F_ICON_REQUEST = 15
    internal const val F_ICON_QUERY = 16

    // System subtypes and fields
    internal const val SYS_FIND_PHONE = 17
    internal const val SYS_FIND_BAND = 18
    internal const val SYS_SILENT_QUERY = 43
    internal const val SYS_SILENT_FROM_PHONE = 44
    internal const val SYS_SILENT_FROM_BAND = 45
    internal const val SYS_FIND_DEVICE = 5
    internal const val SYS_SILENT_GET = 36
    internal const val SYS_SILENT_SET = 37
}
