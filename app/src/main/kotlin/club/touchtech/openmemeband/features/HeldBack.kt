package club.touchtech.openmemeband.features

import club.touchtech.openmemeband.protocol.rules.Verdict
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** One notification that didn't go to the band: which app and why, never what it said. */
data class Held(
    /** Android's key, to take the entry back once the notification is sent after all. Never shown or logged. */
    val key: String,
    val packageName: String,
    val reason: Verdict,
    val atMillis: Long,
)

/** The latest notifications that were held back, newest first. In memory only, so it's empty after a restart. */
class HeldBack {
    private val _entries = MutableStateFlow<List<Held>>(emptyList())
    val entries: StateFlow<List<Held>> = _entries.asStateFlow()

    fun add(key: String, packageName: String, reason: Verdict) =
        _entries.update { (listOf(Held(key, packageName, reason, System.currentTimeMillis())) + it).take(MAX_ENTRIES) }

    /** It was only waiting, and has now been sent. */
    fun sent(key: String) = _entries.update { list -> list.filterNot { it.key == key && it.reason in WAITING } }

    companion object {
        private const val MAX_ENTRIES = 100

        /** Reasons that end by themselves: the notification is sent later if it's still unread. */
        val WAITING = setOf(Verdict.COOLDOWN, Verdict.DISCONNECTED)
    }
}
