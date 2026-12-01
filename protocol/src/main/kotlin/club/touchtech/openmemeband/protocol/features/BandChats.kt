package club.touchtech.openmemeband.protocol.features

/** One message in a chat as the Messages band app shows it. [own]: the user wrote it. */
public data class ChatLine(val sender: String, val text: String, val own: Boolean = false)

/** A chat ready for the band: its last messages and the replies to offer. */
public data class BandChat(val lines: List<ChatLine>, val replies: List<String>)

/**
 * Text shaping for the Messages band app (bandapp/msg): how much of each chat the band gets, and
 * which replies it offers. The band's memory is small, so everything is capped here.
 */
public object BandChats {
    /** Chats in the band's list. */
    public const val MAX_CHATS: Int = 10

    /** Messages shown for one chat. */
    public const val MAX_LINES: Int = 5

    /** Suggested replies for one chat. */
    public const val MAX_REPLIES: Int = 10

    public const val REPLY_CHARS: Int = 60
    public const val PREVIEW_CHARS: Int = 60
    public const val LINE_CHARS: Int = 200
    public const val TITLE_CHARS: Int = 60
    public const val SENDER_CHARS: Int = 40
    public const val APP_CHARS: Int = 20

    /**
     * Most UTF-8 bytes of message and reply text in one `chat` message. The largest messages tried
     * on the band so far (QR codes, Navigate's arrow) are under 1 KB; this keeps a chat near that.
     */
    public const val CHAT_TEXT_BYTES: Int = 1500

    private val SPACE = Regex("\\s+")
    private const val ELLIPSIS = "…"

    /** Line breaks and runs of spaces become single spaces. */
    public fun oneLine(text: String): String = text.replace(SPACE, " ").trim()

    /**
     * At most [max] characters, never splitting a surrogate pair; with [ellipsis], a cut text
     * ends in "…" (counted in [max]).
     */
    public fun clip(text: String, max: Int, ellipsis: Boolean = true): String {
        if (text.length <= max) return text
        val room = if (ellipsis) max - ELLIPSIS.length else max
        var end = room.coerceAtLeast(0)
        if (end > 0 && Character.isHighSurrogate(text[end - 1])) end--
        val cut = text.substring(0, end).trimEnd()
        return if (ellipsis) cut + ELLIPSIS else cut
    }

    /** The one-line preview under a chat's name in the list. */
    public fun preview(text: String): String = clip(oneLine(text), PREVIEW_CHARS)

    /** Whole minutes from [postedAt] to [now], never negative. */
    public fun minutesAgo(postedAt: Long, now: Long): Int = ((now - postedAt).coerceAtLeast(0) / 60_000).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

    /**
     * The replies to offer, in order: the system's smart replies, the app's own choices, then the
     * user's quick replies. Each on one line and cut to [REPLY_CHARS] (no ellipsis: it's sent as
     * shown); blanks, [skip] entries and repeats (ignoring case) dropped; at most [MAX_REPLIES].
     */
    public fun suggestions(smart: List<String>, choices: List<String>, quick: List<String>, skip: Set<String> = emptySet()): List<String> {
        val seen = HashSet<String>()
        val out = ArrayList<String>()
        for (raw in smart + choices + quick) {
            if (out.size >= MAX_REPLIES) break
            val text = clip(oneLine(raw), REPLY_CHARS, ellipsis = false)
            if (text.isEmpty() || text in skip) continue
            if (seen.add(text.lowercase())) out.add(text)
        }
        return out
    }

    /**
     * A chat for the band: the last [MAX_LINES] messages, each on one line and cut to
     * [LINE_CHARS], senders to [SENDER_CHARS]. If the text is still over [CHAT_TEXT_BYTES], older
     * messages go first (the newest always stays), then replies from the end.
     */
    public fun chat(lines: List<ChatLine>, replies: List<String>): BandChat {
        val shaped = lines.mapNotNull { line ->
            val text = clip(oneLine(line.text), LINE_CHARS)
            if (text.isEmpty()) null else ChatLine(clip(oneLine(line.sender), SENDER_CHARS), text, line.own)
        }.takeLast(MAX_LINES).toMutableList()
        val kept = replies.take(MAX_REPLIES).toMutableList()
        fun size() = shaped.sumOf { bytes(it.sender) + bytes(it.text) } + kept.sumOf { bytes(it) }
        while (size() > CHAT_TEXT_BYTES && shaped.size > 1) shaped.removeAt(0)
        while (size() > CHAT_TEXT_BYTES && kept.isNotEmpty()) kept.removeAt(kept.lastIndex)
        return BandChat(shaped, kept)
    }

    private fun bytes(text: String): Int = text.encodeToByteArray().size
}
