package club.touchtech.openmemeband.backup

import java.io.File

/**
 * Moves a confirmed restore from [staging] into the app's data folder [base]. The app can be killed
 * after any step ([step] lets a test do that): the next [apply] picks up there, and nothing is
 * deleted that isn't still in staging or already replaced.
 *
 * [paths] are the paths a backup covers; entries ending in "/" are folders.
 */
internal class StagedRestore(
    private val staging: File,
    private val base: File,
    private val paths: List<String>,
    private val step: () -> Unit = {},
) {
    private val ready = File(staging, READY)

    /** Replaces [ready] once the old data is gone, so that is never done twice. */
    private val moving = File(staging, MOVING)

    val confirmed: Boolean get() = ready.isFile || moving.isFile

    fun confirm() = ready.writeText(MARK)

    /** Returns how many files were moved, or null when some couldn't be; those stay staged for the next start. */
    fun apply(): Int? {
        if (!moving.isFile) {
            // Everything a backup covers is replaced, so data the backup didn't have doesn't linger.
            // An older version may have moved some in already, and those are nowhere else.
            if (ready.readText() == MARK) {
                (paths + DATABASE_SIDE_FILES).forEach {
                    File(base, it.trimEnd('/')).deleteRecursively()
                    step()
                }
            }
            if (!ready.renameTo(moving)) return null
            step()
        }
        // In order of name, so the database goes before its write-ahead log.
        val files = staging.walkTopDown().filter { it.isFile && it != moving }.sorted().toList()
        for (file in files) {
            val path = file.relativeTo(staging).invariantSeparatorsPath
            if (path == DATABASE) {
                // When an earlier try failed here, the app has made a database of its own since.
                DATABASE_SIDE_FILES.forEach {
                    File(base, it).delete()
                    step()
                }
            }
            if (!move(file, File(base, path))) {
                // The database and its log go in together or not at all.
                if (path == "$DATABASE-wal") File(base, DATABASE).renameTo(File(staging, DATABASE))
                return null
            }
            step()
        }
        moving.delete()
        step()
        staging.deleteRecursively()
        return files.size
    }

    private fun move(file: File, target: File): Boolean {
        target.parentFile?.mkdirs()
        if (file.renameTo(target)) return true
        // Copied under another name first, so a copy cut short never passes for the file.
        val copy = File("${target.path}.restoring")
        if (runCatching { file.copyTo(copy, overwrite = true) }.isSuccess && copy.renameTo(target)) return file.delete()
        copy.delete()
        return false
    }

    companion object {
        const val DATABASE = "databases/health.db"
        private const val READY = ".ready"

        /** What [confirm] writes. Older versions wrote "1" and moved files without [MOVING]. */
        private const val MARK = "2"
        private const val MOVING = ".moving"
        private val DATABASE_SIDE_FILES = listOf("$DATABASE-wal", "$DATABASE-shm", "$DATABASE-journal")
    }
}
