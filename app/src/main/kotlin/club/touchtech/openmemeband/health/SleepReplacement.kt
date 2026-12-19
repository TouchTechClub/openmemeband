package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.mifitness.MiFitnessExport

/**
 * Which stored sleeps a new one replaces, so a nap and a night never both count for the same time.
 * Kept apart from [HealthStore] so the rule can be tested without a database.
 */
internal object SleepReplacement {
    /** A stored sleep overlapping the new one. */
    data class Stored(val start: Long, val source: Int, val nap: Boolean)

    /**
     * The starts of the stored sleeps [overlapping] that the new sleep [start]–[end] replaces, or
     * null when it must not be stored: a stronger sleep already covers that time (see [strength]),
     * or it has no length. A sleep without length never deletes anything, whatever its source.
     */
    fun replaced(start: Long, end: Long, source: Int, nap: Boolean, overlapping: List<Stored>): List<Long>? {
        if (end <= start) return null
        val mine = strength(source, nap)
        if (overlapping.any { strength(it.source, it.nap) > mine }) return null
        return overlapping.map { it.start }
    }

    private fun rank(source: Int) = when (source) {
        3 -> 3
        2 -> 2
        MiFitnessExport.SLEEP_SOURCE -> 0
        else -> 1
    }

    /**
     * Which of two overlapping sleeps to keep: the band's over an import, then a main sleep over a
     * nap (a nap file must not displace the night an all-day file found), then by [rank].
     */
    fun strength(source: Int, nap: Boolean) = when {
        source == MiFitnessExport.SLEEP_SOURCE -> 0
        nap -> rank(source)
        else -> 10 + rank(source)
    }
}
