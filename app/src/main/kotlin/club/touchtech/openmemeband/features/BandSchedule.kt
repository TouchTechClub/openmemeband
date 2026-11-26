package club.touchtech.openmemeband.features

import android.content.Context
import club.touchtech.openmemeband.data.BandConnection
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.BandReminder
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.ReminderRepeat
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
import java.util.Locale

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

/**
 * Reminders that are copies of one another: the same title (ignoring case and spacing), the same
 * time of day and the same repeat. What "the same date" means depends on the repeat:
 * - once: the same date;
 * - daily: any start date;
 * - weekly: the same weekdays, any start date;
 * - monthly: the same day of the month; yearly: the same day and month;
 * - a repeat set in another app: the same date and raw repeat value, as we can't tell what it does.
 *
 * For repeating ones the start date only says when the first ring is. The copy that starts first
 * rings on every day a later copy would, so that's the one kept; the others can go.
 */
object ReminderDuplicates {
    /** Each set of copies (two or more), the one to keep first. */
    fun groups(list: List<BandReminder>, zone: ZoneId): List<List<BandReminder>> =
        list.filter { it.id != null }
            .groupBy { key(it, zone) }
            .values
            .filter { it.size > 1 }
            .map { group -> group.sortedWith(compareBy<BandReminder>({ it.start }, { it.id })) }

    /** The copies to delete: every one but the first of each group. */
    fun extras(list: List<BandReminder>, zone: ZoneId): List<BandReminder> = groups(list, zone).flatMap { it.drop(1) }

    private val spaces = Regex("\\s+")

    private fun key(r: BandReminder, zone: ZoneId): List<Any?> {
        val t = r.start.atZone(zone)
        val title = r.title.trim().replace(spaces, " ").lowercase(Locale.ROOT)
        val day: Any? = when (r.repeat) {
            ReminderRepeat.ONCE -> t.toLocalDate()
            ReminderRepeat.DAILY -> null
            ReminderRepeat.WEEKLY -> r.days and 0x7F
            ReminderRepeat.MONTHLY -> t.dayOfMonth
            ReminderRepeat.YEARLY -> t.monthValue * 100 + t.dayOfMonth
            ReminderRepeat.OTHER -> listOf(t.toLocalDate(), r.days)
        }
        return listOf(title, r.repeat, r.rawRepeat, t.hour, t.minute, day)
    }
}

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

    /** Deletes several reminders in one 17/18 (the band takes a list of ids). */
    fun deleteReminders(ids: List<Int>): Boolean {
        if (ids.isEmpty()) return true
        return connection.send(Reminders.delete(ids), "delete ${ids.size} reminders")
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
