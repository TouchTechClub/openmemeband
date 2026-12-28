package club.touchtech.openmemeband.ui.health

import android.os.SystemClock
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * What a day pager shows per day, kept for the days last looked at so that going back to a day, or
 * on to one that was read ahead, shows it at once. Each entry remembers the store version it was
 * loaded at ([versions]) and is loaded again once the store has moved on, or once it is over a
 * minute old: some of what a day shows counts from the clock (hours of recovery left), not only
 * from what is stored. Today's page is read again every minute while it is watched, for the same
 * reason. [cached] still gives the old entry meanwhile. For entries that cover more than one day,
 * keyed by their first, [holdsToday] says which of them today is part of.
 */
internal class DayCache<T : Any>(
    private val versions: StateFlow<Long>,
    private val load: (LocalDate) -> T,
    private val holdsToday: (LocalDate) -> Boolean = { it == LocalDate.now() },
) {
    private class Entry<T>(val version: Long, val loadedAt: Long, val value: T)

    private val cache = object : LinkedHashMap<LocalDate, Entry<T>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<LocalDate, Entry<T>>?) = size > KEPT
    }

    /**
     * Held while a day loads, so two screens on the same day share one load. Days next to each other
     * never share a lock, so they still load side by side.
     */
    private val loading = Array(LOCKS) { Mutex() }

    /** What's cached for [date], possibly from before the last sync; null if never loaded. */
    fun cached(date: LocalDate): T? = synchronized(cache) { cache[date]?.value }

    /** The day, loaded again whenever the store changes, and every minute while it is (or holds) today. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun flow(date: LocalDate): Flow<T> = versions.flatMapLatest { version ->
        kotlinx.coroutines.flow.flow {
            emit(at(date, version))
            while (holdsToday(date)) {
                delay(FRESH_MS)
                emit(at(date, version))
            }
        }
    }.flowOn(Dispatchers.IO)

    /** Loads [date] now if it isn't there yet, so a page that opens on it has something to show. */
    suspend fun warm(date: LocalDate) {
        withContext(Dispatchers.IO) { at(date, versions.value) }
    }

    private suspend fun at(date: LocalDate, version: Long): T = loading[date.toEpochDay().mod(LOCKS)].withLock {
        // Read once the lock is held: whoever had it may have just loaded this day.
        val now = SystemClock.elapsedRealtime()
        synchronized(cache) { cache[date] }?.takeIf { it.version == version && now - it.loadedAt < FRESH_MS }?.let { return it.value }
        val loaded = load(date)
        synchronized(cache) {
            // A slower load from before a sync must not replace what was read after it.
            val have = cache[date]
            if (have == null || have.version <= version) cache[date] = Entry(version, now, loaded)
        }
        loaded
    }

    private companion object {
        const val KEPT = 24
        const val LOCKS = 8
        const val FRESH_MS = 60_000L
    }
}
