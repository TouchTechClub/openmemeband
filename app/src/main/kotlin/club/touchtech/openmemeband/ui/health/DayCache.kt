package club.touchtech.openmemeband.ui.health

import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * What a day pager shows per day, kept for the days last looked at so that going back to a day, or
 * on to one that was read ahead, shows it at once. Each entry remembers the store version it was
 * loaded at ([versions]) and is loaded again once the store has moved on.
 */
internal class DayCache<T : Any>(private val versions: StateFlow<Long>, private val load: (LocalDate) -> T) {
    private val cache = object : LinkedHashMap<LocalDate, Pair<Long, T>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<LocalDate, Pair<Long, T>>?) = size > KEPT
    }

    /** What's cached for [date], possibly from before the last sync; null if never loaded. */
    fun cached(date: LocalDate): T? = synchronized(cache) { cache[date]?.second }

    /** The day, loaded again whenever the store changes. */
    fun flow(date: LocalDate): Flow<T> = versions.map { version -> at(date, version) }.flowOn(Dispatchers.IO)

    /** Loads [date] now if it isn't there yet, so a page that opens on it has something to show. */
    suspend fun warm(date: LocalDate) {
        withContext(Dispatchers.IO) { at(date, versions.value) }
    }

    private fun at(date: LocalDate, version: Long): T =
        synchronized(cache) { cache[date] }?.takeIf { it.first == version }?.second
            ?: load(date).also { synchronized(cache) { cache[date] = version to it } }

    private companion object {
        const val KEPT = 24
    }
}
