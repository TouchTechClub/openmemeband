package club.touchtech.openmemeband.backup

import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class StagedRestoreTest {
    private class Killed : RuntimeException()

    @TempDir
    lateinit var dir: File

    private val paths = listOf("databases/health.db", "databases/health.db-wal", "files/qr_codes.json", "files/cycle.json", "files/face-previews/")
    private val backup = mapOf(
        "databases/health.db" to "new db",
        "databases/health.db-wal" to "new log",
        "files/face-previews/a.png" to "new face",
        "files/qr_codes.json" to "new codes",
    )

    private fun File.fill(files: Map<String, String>) = files.forEach { (path, text) ->
        File(this, path).apply { parentFile?.mkdirs() }.writeText(text)
    }

    private fun File.content() = walkTopDown().filter { it.isFile }.associate { it.relativeTo(this).invariantSeparatorsPath to it.readText() }

    /** An app folder with data of its own, and a confirmed restore of [backup] next to it. */
    private fun setUp(name: String): Pair<File, File> {
        val base = File(dir, "$name/data")
        base.fill(
            mapOf(
                "databases/health.db" to "old db",
                "databases/health.db-shm" to "old index",
                "files/cycle.json" to "old cycle",
                "files/face-previews/b.png" to "old face",
                "files/other.json" to "not in backups",
            ),
        )
        val staging = File(dir, "$name/restore")
        staging.fill(backup)
        StagedRestore(staging, base, paths).confirm()
        return staging to base
    }

    private val restored = backup + ("files/other.json" to "not in backups")

    @Test
    fun `a restore replaces everything a backup covers`() {
        val (staging, base) = setUp("plain")
        assertEquals(backup.size, StagedRestore(staging, base, paths).apply())
        assertEquals(restored, base.content())
        assertFalse(staging.exists())
    }

    @Test
    fun `a restore killed after any step is finished by the next start`() {
        var steps = 0
        setUp("count").let { (staging, base) -> StagedRestore(staging, base, paths) { steps++ }.apply() }
        assertTrue(steps > backup.size)
        for (first in 1..steps) {
            val (staging, base) = setUp("kill$first")
            var left = first
            runCatching { StagedRestore(staging, base, paths) { if (--left == 0) throw Killed() }.apply() }
            assertEquals(0, left)
            // Without the marker only the empty staging folder is left to clear.
            val again = StagedRestore(staging, base, paths)
            if (again.confirmed) again.apply()
            assertEquals(restored, base.content(), "killed after step $first")
        }
    }

    @Test
    fun `a restore an older version left halfway keeps what it already moved`() {
        for (moved in listOf(emptySet(), setOf("databases/health.db"), setOf("databases/health.db", "databases/health.db-wal", "files/qr_codes.json"))) {
            val (staging, base) = setUp("older${moved.size}")
            File(staging, ".ready").writeText("1")
            if (moved.isNotEmpty()) base.deleteRecursively()
            moved.forEach {
                File(base, it).parentFile?.mkdirs()
                assertTrue(File(staging, it).renameTo(File(base, it)))
            }
            assertEquals(backup.size - moved.size, StagedRestore(staging, base, paths).apply())
            assertEquals(backup, base.content().filterKeys { it in backup })
            assertFalse(File(base, "databases/health.db-shm").exists())
            assertFalse(staging.exists())
        }
    }

    @Test
    fun `a file that can't be moved stays staged and goes in later`() {
        val (staging, base) = setUp("stuck")
        // A folder with something in it can't be replaced by a file.
        val blocker = File(base, "databases/health.db-wal/x")
        val blocked = StagedRestore(staging, base, paths) {
            if (File(base, "databases/health.db").isFile && File(staging, ".moving").isFile) blocker.apply { parentFile?.mkdirs() }.writeText("x")
        }
        assertNull(blocked.apply())
        assertEquals("new db", File(staging, "databases/health.db").readText())
        assertEquals("new log", File(staging, "databases/health.db-wal").readText())
        assertFalse(File(base, "databases/health.db").exists())

        // Meanwhile the app made itself a new database and log.
        blocker.parentFile?.deleteRecursively()
        base.fill(mapOf("databases/health.db" to "empty db", "databases/health.db-journal" to "its log"))
        assertEquals(backup.size, StagedRestore(staging, base, paths).apply())
        assertEquals(restored, base.content())
    }
}
