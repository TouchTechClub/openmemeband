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
 * A number is only shown while it is current: a change on the band (an install or delete) makes it
 * unknown until the band answers again, and so does a read the band leaves unanswered. A refresh
 * asked for while a read is on its way is kept, and one more read follows it.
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

    /** The last answer on this connection, while it is current; null when unknown. */
    val space: StateFlow<StorageSpace?> = _space.asStateFlow()

    private val answer = MutableStateFlow<Incoming.Storage?>(null)
    private val lock = Any()

    /** The read under way (its follow-up included); null when none is. */
    private var reading: Job? = null

    /** Why a refresh was asked for while a read was on its way: one more read follows it. */
    private var again: String? = null
    private var misses = 0
    private var reads = 0

    /** The band answered with usable numbers on this connection, so a change is worth a re-read. */
    private var answered = false

    /** Changes on the band so far, and how many there had been when the last request went out. */
    private var changes = 0
    private var changesAtSend = 0

    /** Logged once per run each, so the log shows whether this band answers 2/62 at all. */
    @Volatile private var answerLogged = false

    @Volatile private var silenceLogged = false

    /** Reads the band's storage once (or once more after the read on its way), unless the band has ignored it too often. */
    fun refresh(reason: String) {
        synchronized(lock) {
            if (!connection.isReady || misses >= MAX_MISSES) return
            if (reading != null) {
                again = reason
                return
            }
            reading = scope.launch {
                val me = coroutineContext[Job]
                var why: String? = reason
                while (why != null) {
                    readOnce(why)
                    why = synchronized(lock) {
                        // A read a disconnect replaced leaves the next connection's state alone.
                        if (reading !== me) return@synchronized null
                        val next = again?.takeIf { misses < MAX_MISSES && connection.isReady }
                        again = null
                        if (next == null) reading = null
                        next
                    }
                }
            }
        }
    }

    private suspend fun readOnce(reason: String) {
        afterConnectReads()
        delay(SPACING_MS)
        answer.value = null
        synchronized(lock) { changesAtSend = changes }
        if (!connection.send(BandStorage.request(), "storage info request ($reason)")) return
        synchronized(lock) { reads++ }
        // A state flow keeps the answer, so one that comes in before this starts waiting still counts.
        val got = withTimeoutOrNull(ANSWER_MS) { answer.first { it != null } }
        if (got == null) {
            synchronized(lock) { misses++ }
            // The number shown may be out of date by now: unknown, rather than an old figure.
            _space.value = null
            if (!silenceLogged) {
                silenceLogged = true
                LogBook.i("Storage info (2/62): the band didn't answer within ${ANSWER_MS / 1000} s; the free-space line stays hidden. Logged once per run.")
            }
        }
    }

    /**
     * Something changed what's on the band: the number shown is out of date, so it is dropped, and
     * read again, but only for a band that has answered before on this connection.
     */
    fun refreshAfterChange() {
        val ask = synchronized(lock) {
            changes++
            answered
        }
        _space.value = null
        if (ask) refresh("after a change")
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
        synchronized(lock) {
            if (space != null) {
                misses = 0
                answered = true
                // An answer to a request sent before the latest change may not have it: the follow-up read gives the number.
                _space.value = space.takeIf { changesAtSend == changes }
            } else {
                // A refusal, or numbers that can't be used: an earlier answer may be out of date now, so
                // drop it, and don't ask again on this connection.
                misses = MAX_MISSES
                _space.value = null
            }
        }
    }

    fun onDisconnected() {
        synchronized(lock) {
            reading?.cancel()
            reading = null
            again = null
            _space.value = null
            answer.value = null
            misses = 0
            answered = false
        }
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
