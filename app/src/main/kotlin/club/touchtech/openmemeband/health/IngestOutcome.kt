package club.touchtech.openmemeband.health

/** What became of one stored raw file when it was parsed into the tables. */
enum class IngestOutcome {
    /** Read and stored. */
    PARSED,

    /** A parser read it but found nothing it could use (damaged or empty). Trying again won't help. */
    MALFORMED,

    /** No parser reads this kind or version yet; it stays raw. */
    NOT_PARSED,

    /** An exception or a database error: it may work next time, so the file stays unparsed. */
    FAILED,
}

/** Counts of [IngestOutcome]s over a batch, e.g. one replay of stored files. */
class IngestTally {
    var parsed = 0
        private set
    var malformed = 0
        private set
    var notParsed = 0
        private set
    var failed = 0
        private set

    operator fun plusAssign(outcome: IngestOutcome) {
        when (outcome) {
            IngestOutcome.PARSED -> parsed++
            IngestOutcome.MALFORMED -> malformed++
            IngestOutcome.NOT_PARSED -> notParsed++
            IngestOutcome.FAILED -> failed++
        }
    }

    /** A stored file that can't even be read as a file: as permanent as a damaged one. */
    fun unreadable() {
        malformed++
    }

    /** Whether the batch is done for good: nothing failed for a reason that may pass. */
    val complete: Boolean get() = failed == 0

    override fun toString(): String = "$parsed parsed, $malformed malformed, $notParsed not parsed, $failed failed"
}
