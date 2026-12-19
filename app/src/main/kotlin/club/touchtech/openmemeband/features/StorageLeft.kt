package club.touchtech.openmemeband.features

import club.touchtech.openmemeband.data.BandConnection
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.BandStorage
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.StorageSpace
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * How much room the band has left for faces and apps (2/62, spec-watchfaces-apps.md §1.9). Not
 * yet confirmed on hardware, so it's only read when the faces page opens and after an install or
 * delete, never in a loop, and [space] stays null (the page hides the line) until the band answers.
 * After [MAX_MISSES] unanswered reads on one connection it stops asking until the next one.
 *
 * [afterConnectReads] waits until the reads sent at connect are done: the band drops a second
 * System (type 2) request that comes in a burst.
 */
class StorageLeft(
    private val connection: BandConnection,
    private val scope: CoroutineScope,
    private val afterConnectReads: suspend () -> Unit,
) {
    private val _space = MutableStateFlow<StorageSpace?>(null)

    /** The last answer on this connection, or null. */
    val space: StateFlow<StorageSpace?> = _space.asStateFlow()

    private val answer = MutableStateFlow<Incoming.Storage?>(null)
    private var reading: Job? = null
    private var misses = 0
    private var reads = 0

    /** Logged once per run each, so the log shows whether this band answers 2/62 at all. */
    @Volatile private var answerLogged = false

    @Volatile private var silenceLogged = false

    /** Reads the band's storage once, unless a read is already on its way or the band has ignored it too often. */
    fun refresh(reason: String) {
        if (!connection.isReady || reading?.isActive == true || misses >= MAX_MISSES) return
        reading = scope.launch {
            afterConnectReads()
            delay(SPACING_MS)
            answer.value = null
            if (!connection.send(BandStorage.request(), "storage info request ($reason)")) return@launch
            reads++
            // A state flow keeps the answer, so one that comes in before this starts waiting still counts.
            val got = withTimeoutOrNull(ANSWER_MS) { answer.first { it != null } }
            if (got == null) {
                misses++
                if (!silenceLogged) {
                    silenceLogged = true
                    LogBook.i("Storage info (2/62): the band didn't answer within ${ANSWER_MS / 1000} s; the free-space line stays hidden. Logged once per run.")
                }
            }
        }
    }

    /** Re-reads after something changed what's on the band, but only for a band that has answered before on this connection. */
    fun refreshAfterChange() {
        if (_space.value != null) refresh("after a change")
    }

    fun onBand(event: Incoming.Storage) {
        answer.value = event
        val space = event.space
        if (!answerLogged) {
            answerLogged = true
            LogBook.i(
                "Storage info (2/62): first answer this run: " +
                    (space?.let { "${it.free} of ${it.total} bytes free" } ?: "no usable storage block (status ${event.status ?: "none"})"),
            )
        }
        if (space != null) {
            misses = 0
            _space.value = space
        } else {
            // A refusal, or numbers that can't be used: an earlier answer may be out of date now, so
            // drop it, and don't ask again on this connection.
            misses = MAX_MISSES
            _space.value = null
        }
    }

    fun onDisconnected() {
        reading?.cancel()
        _space.value = null
        answer.value = null
        misses = 0
    }

    fun report(): List<String> = listOf(
        "Storage: ${_space.value?.let { "${it.free} of ${it.total} bytes free" } ?: "not known"}; reads $reads, unanswered in a row $misses",
    )

    private companion object {
        const val ANSWER_MS = 8_000L
        const val SPACING_MS = 500L
        const val MAX_MISSES = 2
    }
}
