package club.touchtech.openmemeband.protocol.activity

/** Labels for the band's training numbers (docs/protocol/spec-hrv-vo2-load.md §3, §6). */
public object Training {
    /**
     * Training-effect level 1–6 (none, minor, maintaining, improving, highly improving, overreaching).
     * The band's own level wins; when it is missing or out of range, take the value's whole-number
     * bucket: below 1 is 1, 1.x is 2, … 4.x is 5, 5.0 is 6.
     */
    public fun effectLevel(value: Double?, bandLevel: Int?): Int? {
        if (bandLevel != null && bandLevel in 1..6) return bandLevel
        if (value == null || value < 0) return null
        return (value.toInt() + 1).coerceIn(1, 6)
    }

    public enum class Vo2Rating { POOR, FAIR, GOOD, EXCELLENT, SUPERIOR }

    /*
     * Lower bounds of fair, good, excellent and superior in mL/kg/min: the Cooper Institute's 40th,
     * 60th, 80th and 95th percentiles by age and sex, as reprinted in ACSM's Guidelines for Exercise
     * Testing and Prescription and in Garmin's "VO2 Max. Standard Ratings" table. Rows are ages
     * 20–29, 30–39, 40–49, 50–59, 60–69 and 70–79.
     */
    private val MEN = arrayOf(
        doubleArrayOf(41.7, 45.4, 51.1, 55.4),
        doubleArrayOf(40.5, 44.0, 48.3, 54.0),
        doubleArrayOf(38.5, 42.4, 46.4, 52.5),
        doubleArrayOf(35.6, 39.2, 43.4, 48.9),
        doubleArrayOf(32.3, 35.5, 39.5, 45.7),
        doubleArrayOf(29.4, 32.3, 36.7, 42.1),
    )
    private val WOMEN = arrayOf(
        doubleArrayOf(36.1, 39.5, 43.9, 49.6),
        doubleArrayOf(34.4, 37.8, 42.4, 47.4),
        doubleArrayOf(33.0, 36.3, 39.7, 45.3),
        doubleArrayOf(30.1, 33.0, 36.7, 41.1),
        doubleArrayOf(27.5, 30.0, 33.0, 37.8),
        doubleArrayOf(25.9, 28.1, 30.9, 36.7),
    )

    /** [sex] 1 male, 2 female, as in UserProfile. Ages outside 20–79 use the nearest row. */
    public fun vo2Rating(vo2: Int, ageYears: Int, sex: Int): Vo2Rating {
        val row = (if (sex == 2) WOMEN else MEN)[((ageYears - 20) / 10).coerceIn(0, 5)]
        val above = row.count { vo2 >= it }
        return Vo2Rating.entries[above]
    }
}
