package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.ActivityFileId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class StaleSleepFilesTest {
    private fun key(type: Int, subtype: Int, detail: Int = 0, version: Int = 4) =
        ActivityFileId(1_795_212_600, 4, version, type, subtype, detail).key()

    @Test
    fun `daily subtype 7 keys are found, whatever the detail type or version`() {
        assertTrue(StaleSleepFiles.isDailySubtype7(key(0, 7)))
        assertTrue(StaleSleepFiles.isDailySubtype7(key(0, 7, detail = 1, version = 6)))
        assertTrue(StaleSleepFiles.isDailySubtype7(key(0, 7).uppercase()))
    }

    @Test
    fun `real sleep files, workouts and imports are left alone`() {
        // All-day sleep was stored with the same source as subtype 7; only the key tells them apart.
        assertFalse(StaleSleepFiles.isDailySubtype7(key(0, 8)))
        assertFalse(StaleSleepFiles.isDailySubtype7(key(0, 3)))
        assertFalse(StaleSleepFiles.isDailySubtype7(key(0, 2)))
        // A sport file with subtype 7 is a workout, not a daily file.
        assertFalse(StaleSleepFiles.isDailySubtype7(key(1, 7)))
        assertFalse(StaleSleepFiles.isDailySubtype7(HealthStore.IMPORT_FILE))
        assertFalse(StaleSleepFiles.isDailySubtype7(""))
        assertFalse(StaleSleepFiles.isDailySubtype7("zz" + key(0, 7).drop(2)))
    }

    @Test
    fun `a key reads back as its file ID`() {
        val id = ActivityFileId(1_795_212_600, -20, 6, 0, 7, 0)
        assertEquals(id, StaleSleepFiles.idOf(id.key()))
        assertNull(StaleSleepFiles.idOf(id.key() + "00"))
    }
}
