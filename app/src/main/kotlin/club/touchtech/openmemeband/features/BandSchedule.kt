package club.touchtech.openmemeband.features

import android.content.Context
import club.touchtech.openmemeband.data.BandConnection
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.BandReminder
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.Reminders
import club.touchtech.openmemeband.protocol.features.WorldClocks
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.ZoneId
import java.time.ZoneOffset

/** A world clock city: a Xiaomi city code with its zone and name (spec-worldclock-reminders.md §2.5). */
data class City(val code: String, val zone: ZoneId, val name: String)

/** The city table in assets, loaded once. */
object WorldCities {
    @Volatile private var cache: List<City>? = null

    fun all(context: Context): List<City> = cache ?: synchronized(this) {
        cache ?: load(context).also { cache = it }
    }

    fun byCode(context: Context): Map<String, City> = all(context).associateBy { it.code }

    private fun load(context: Context): List<City> =
        context.assets.open("worldclock_cities.tsv").bufferedReader().useLines { lines ->
            lines.drop(1).mapNotNull { line ->
                val parts = line.split('\t')
                if (parts.size < 3) return@mapNotNull null
                // The source has one zone id that doesn't exist.
                val zoneId = if (parts[1] == "Australia/Kiritimati") "Pacific/Kiritimati" else parts[1]
                val zone = runCatching { ZoneId.of(zoneId) }.getOrNull() ?: return@mapNotNull null
                City(parts[0], zone, parts[2])
            }.toList()
        }

    /** "+5:30" style offset from UTC right now. */
    fun offsetLabel(zone: ZoneId): String {
        val offset = zone.rules.getOffset(java.time.Instant.now())
        return if (offset == ZoneOffset.UTC) "UTC" else "UTC" + offset.id
    }
}

data class ReminderBook(val reminders: List<BandReminder>, val max: Int)

/** World clocks and event reminders as the band last reported them, plus the user's edits. */
class BandSchedule(private val connection: BandConnection) {
    private val _clocks = MutableStateFlow<List<String>?>(null)

    /** City codes on the band; null until read on this connection. */
    val clocks: StateFlow<List<String>?> = _clocks.asStateFlow()

    private val _reminders = MutableStateFlow<ReminderBook?>(null)
    val reminders: StateFlow<ReminderBook?> = _reminders.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)

    /** Short user-facing notes, e.g. "the band's clock list is full". */
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    fun refresh() {
        connection.send(WorldClocks.listRequest(), "world clock list request")
        connection.send(Reminders.listRequest(), "reminder list request")
    }

    fun onDisconnected() {
        _clocks.value = null
        _reminders.value = null
    }

    fun addClock(code: String): Boolean {
        if (_clocks.value?.contains(code) == true) return true
        return connection.send(WorldClocks.add(listOf(code)), "add world clock")
    }

    fun removeClock(code: String): Boolean = connection.send(WorldClocks.remove(listOf(code)), "remove world clock")

    fun saveReminder(r: BandReminder): Boolean {
        val zone = ZoneId.systemDefault()
        return connection.send(
            if (r.id == null) Reminders.create(r, zone) else Reminders.edit(r, zone),
            if (r.id == null) "new reminder" else "edit reminder ${r.id}",
        )
    }

    fun deleteReminder(r: BandReminder): Boolean {
        val id = r.id ?: return false
        return connection.send(Reminders.delete(listOf(id)), "delete reminder $id")
    }

    fun onBand(event: Incoming) {
        when (event) {
            is Incoming.WorldClockList -> {
                _clocks.value = event.codes
                LogBook.i("Band has ${event.codes.size} world clocks")
            }
            is Incoming.WorldClocksChanged -> {
                when (event.status) {
                    WorldClocks.STATUS_OK -> Unit
                    WorldClocks.STATUS_FULL -> _messages.tryEmit("The band can't hold more world clocks.")
                    else -> _messages.tryEmit("The band didn't take that change.")
                }
                if (event.status != WorldClocks.STATUS_OK) LogBook.w("World clock 17/${event.subtype} status ${event.status}")
                connection.send(WorldClocks.listRequest(), "world clock list request")
            }
            is Incoming.ReminderList -> {
                _reminders.value = ReminderBook(event.reminders.sortedBy { it.start }, event.max)
                LogBook.i("Band has ${event.reminders.size} reminders (max ${event.max})")
            }
            is Incoming.RemindersChanged -> {
                if (event.subtype == Reminders.SUB_CREATE && event.newId == null) {
                    LogBook.w("Band refused a new reminder (error ${event.error})")
                    _messages.tryEmit("The band didn't take the reminder.")
                }
                connection.send(Reminders.listRequest(), "reminder list request")
            }
            else -> Unit
        }
    }

    fun report(): List<String> = listOf(
        "World clocks: ${_clocks.value?.size ?: "not read"}; reminders: ${_reminders.value?.reminders?.size ?: "not read"} " +
            "(max ${_reminders.value?.max ?: "-"})",
    )
}
