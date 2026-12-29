package club.touchtech.openmemeband.health

/** How far one activity sync got. */
internal class SyncProgress {
    /** How many of the band's two file lists (today's and earlier) came. */
    var lists = 0
    private val listed get() = lists == 2

    /** Files to fetch, and files stored so far. */
    var queued = 0
    var stored = 0

    /** Every listed file was asked for. */
    var finished = false

    /** Whether it counts as a sync: the band was asked for all it has, and sent something if there was anything. */
    val complete: Boolean get() = finished && listed && (queued == 0 || stored > 0)

    val result: String
        get() = when {
            !listed && stored == 0 -> "No file list from the band"
            !listed || !finished -> "Cut short, $stored files stored"
            queued == 0 -> "Nothing new"
            else -> "$stored of $queued files"
        }
}
