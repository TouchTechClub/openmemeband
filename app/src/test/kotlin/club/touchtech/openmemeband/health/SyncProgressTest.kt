package club.touchtech.openmemeband.health

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SyncProgressTest {
    private fun progress(lists: Int, queued: Int, stored: Int, finished: Boolean) = SyncProgress().also {
        it.lists = lists
        it.queued = queued
        it.stored = stored
        it.finished = finished
    }

    @Test
    fun `a sync that got everything counts`() {
        val nothing = progress(lists = 2, queued = 0, stored = 0, finished = true)
        assertTrue(nothing.complete)
        assertEquals("Nothing new", nothing.result)
        val some = progress(lists = 2, queued = 3, stored = 2, finished = true)
        assertTrue(some.complete)
        assertEquals("2 of 3 files", some.result)
    }

    @Test
    fun `a sync that got only one of the two lists does not count`() {
        val empty = progress(lists = 1, queued = 0, stored = 0, finished = true)
        assertFalse(empty.complete)
        assertEquals("No file list from the band", empty.result)
        val some = progress(lists = 1, queued = 3, stored = 3, finished = true)
        assertFalse(some.complete)
        assertEquals("Cut short, 3 files stored", some.result)
    }

    @Test
    fun `a sync cut short does not count and does not say nothing is new`() {
        val unanswered = progress(lists = 0, queued = 0, stored = 0, finished = true)
        assertFalse(unanswered.complete)
        assertEquals("No file list from the band", unanswered.result)
        val dropped = progress(lists = 2, queued = 5, stored = 2, finished = false)
        assertFalse(dropped.complete)
        assertEquals("Cut short, 2 files stored", dropped.result)
        assertFalse(progress(lists = 2, queued = 5, stored = 0, finished = true).complete)
    }
}
