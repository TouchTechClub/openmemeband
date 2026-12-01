package club.touchtech.openmemeband.protocol.features

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BandChatsTest {
    @Test
    fun clipKeepsShortTextAndAddsEllipsis() {
        assertEquals("hello", BandChats.clip("hello", 5))
        assertEquals("hell…", BandChats.clip("hello!", 5))
        assertEquals("hello", BandChats.clip("hello!", 5, ellipsis = false))
    }

    @Test
    fun clipNeverSplitsASurrogatePair() {
        val text = "ab😀cd" // a b 😀 c d
        assertEquals("ab", BandChats.clip(text, 3, ellipsis = false))
        assertEquals("ab😀", BandChats.clip(text, 4, ellipsis = false))
    }

    @Test
    fun previewIsOneLine() {
        assertEquals("See you at 6", BandChats.preview("See you\n  at 6 "))
        val long = "x".repeat(100)
        val p = BandChats.preview(long)
        assertEquals(BandChats.PREVIEW_CHARS, p.length)
        assertTrue(p.endsWith("…"))
    }

    @Test
    fun suggestionsKeepOrderAndDropRepeats() {
        val out = BandChats.suggestions(
            smart = listOf("Sounds good", "On my way"),
            choices = listOf("sounds good", "Yes"),
            quick = listOf("Answer call", "Yes", "-", " ", "Call you later"),
            skip = setOf("Answer call", "-"),
        )
        assertEquals(listOf("Sounds good", "On my way", "Yes", "Call you later"), out)
    }

    @Test
    fun suggestionsAreCutAndCapped() {
        val many = (1..20).map { "Reply $it" }
        assertEquals(BandChats.MAX_REPLIES, BandChats.suggestions(many, emptyList(), emptyList()).size)
        val long = BandChats.suggestions(listOf("a".repeat(80)), emptyList(), emptyList()).single()
        assertEquals(BandChats.REPLY_CHARS, long.length)
        assertTrue(!long.endsWith("…"))
    }

    @Test
    fun chatKeepsTheLastLinesShaped() {
        val lines = (1..8).map { ChatLine("Sam", "Message $it\nsecond line") }
        val chat = BandChats.chat(lines + ChatLine("", "   "), listOf("Ok"))
        assertEquals(BandChats.MAX_LINES, chat.lines.size)
        assertEquals("Message 4 second line", chat.lines.first().text)
        assertEquals("Message 8 second line", chat.lines.last().text)
        assertEquals(listOf("Ok"), chat.replies)
    }

    @Test
    fun chatCutsLongLines() {
        val chat = BandChats.chat(listOf(ChatLine("Sam", "y".repeat(500), own = true)), emptyList())
        assertEquals(BandChats.LINE_CHARS, chat.lines.single().text.length)
        assertTrue(chat.lines.single().own)
    }

    @Test
    fun chatStaysWithinTheByteBudget() {
        // Three bytes a character: five full lines are 3000 bytes, over the budget.
        val wide = "語".repeat(BandChats.LINE_CHARS)
        val lines = (1..5).map { ChatLine("A", wide + it) }
        val replies = (1..10).map { "語".repeat(50) }
        val chat = BandChats.chat(lines, replies)
        val size = chat.lines.sumOf { (it.sender + it.text).encodeToByteArray().size } + chat.replies.sumOf { it.encodeToByteArray().size }
        assertTrue(size <= BandChats.CHAT_TEXT_BYTES)
        // The newest line always stays.
        assertTrue(chat.lines.last().text.startsWith("語"))
        assertEquals(1, chat.lines.size)
    }

    @Test
    fun minutesAgoRoundsDownAndNeverGoesNegative() {
        assertEquals(0, BandChats.minutesAgo(1_000, 0))
        assertEquals(2, BandChats.minutesAgo(0, 179_000))
    }
}
