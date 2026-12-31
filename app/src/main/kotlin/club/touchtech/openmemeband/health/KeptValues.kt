package club.touchtech.openmemeband.health

/**
 * Carries imported values over a re-read of the band's files.
 *
 * An import also fills fields the band left empty in its own rows, and nothing marks those values.
 * So every field an import can fill (see [HealthStore.ImportWriter]) is set aside before the rows
 * go, and put back after the re-read where the band's files left it empty; where they have a value,
 * that one stands. The copies are ordinary tables, so they outlast the app being stopped partway.
 */
internal object KeptValues {
    private class Fields(val table: String, val key: String, val names: List<String>, val where: String = "1")

    /** No minute from the band is older: a file's first one is its own time, rounded down. */
    private const val FIRST_FILE = "(SELECT MIN(ts) - 60 FROM raw_files)"

    private val ALL = listOf(
        // Import-only rows too: a file can hold the same minute without a reading.
        Fields("minutes", "ts", listOf("steps", "distance", "active_kcal", "hr", "spo2", "stress"), "ts >= $FIRST_FILE"),
        Fields(
            "summaries",
            "ts",
            listOf(
                "steps", "active_kcal", "resting_hr", "avg_hr", "min_hr", "max_hr", "avg_stress", "min_stress", "max_stress",
                "avg_spo2", "min_spo2", "max_spo2", "standing_mask", "load_day", "load_week", "load_level", "vitality_total",
                "vitality_low", "vitality_medium", "vitality_high", "vitality_today", "vitality_suggest_type", "vitality_suggest_min",
            ),
        ),
        Fields("sleep", "start", listOf("score")),
    )

    /**
     * Whether the store holds anything only an import can have written. Without an import nothing is
     * set aside: every value is the band's, and an old one may be the misreading a re-read is for.
     */
    const val IMPORTED = "SELECT EXISTS (SELECT 1 FROM sleep WHERE file = '${HealthStore.IMPORT_FILE}') " +
        "OR EXISTS (SELECT 1 FROM workouts WHERE file = '${HealthStore.IMPORT_FILE}') OR EXISTS (SELECT 1 FROM vo2max) " +
        "OR EXISTS (SELECT 1 FROM summaries WHERE updated_at IS NULL) OR EXISTS (SELECT 1 FROM minutes WHERE ts < $FIRST_FILE)"

    /** Whether a re-read that set values aside hasn't put them back yet. */
    const val PENDING = "SELECT EXISTS (SELECT 1 FROM sqlite_master WHERE name = 'kept_sleep')"

    private fun Fields.putBack() = "UPDATE $table SET (${names.joinToString()}) = " +
        "(SELECT ${names.joinToString { "COALESCE($table.$it, k.$it)" }} FROM kept_$table k WHERE k.$key = $table.$key) " +
        "WHERE $key IN (SELECT $key FROM kept_$table)"

    /** Run before the rows are deleted. What an unfinished re-read set aside is kept along with it. */
    val setAside: List<String> = ALL.flatMap {
        val columns = it.names.joinToString()
        listOf(
            "CREATE TABLE IF NOT EXISTS kept_${it.table} (${it.key} INTEGER PRIMARY KEY, $columns)",
            it.putBack(),
            "INSERT OR REPLACE INTO kept_${it.table} SELECT ${it.key}, $columns FROM ${it.table} WHERE ${it.where} AND COALESCE($columns, NULL) IS NOT NULL",
        )
    }

    /** Run once every file is read again. */
    val putBack: List<String> = ALL.flatMap { listOf(it.putBack(), "DROP TABLE kept_${it.table}") }
}
