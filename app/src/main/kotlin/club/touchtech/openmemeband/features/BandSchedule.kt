package club.touchtech.openmemeband.features

import android.content.Context
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.BandConnection
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.BandTask
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.TaskDraft
import club.touchtech.openmemeband.protocol.features.TaskRepeat
import club.touchtech.openmemeband.protocol.features.Tasks
import club.touchtech.openmemeband.protocol.features.WorldClocks
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** A world clock city: the band's city code with its zone and name (spec-worldclock-reminders.md §2.5). */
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
                // Phones with tz data older than 2022 know Kyiv only by its old ID.
                val zone = runCatching { ZoneId.of(parts[1]) }.getOrNull()
                    ?: OLD_IDS[parts[1]]?.let { runCatching { ZoneId.of(it) }.getOrNull() }
                    ?: return@mapNotNull null
                City(parts[0], zone, parts[2])
            }.toList()
        }

    private val OLD_IDS = mapOf("Europe/Kyiv" to "Europe/Kiev")
}

/**
 * The band's task list as it last sent it. [tickable] is true when the band keeps a done state for
 * every entry: it has the to-do capability bit, or (no capability word) some entry already carries
 * a done state. Otherwise only entries that carry one can be ticked.
 */
data class TaskBook(val tasks: List<BandTask>, val max: Int, val tickable: Boolean) {
    fun canTick(t: BandTask): Boolean = tickable || t.hasStatus
}

/**
 * Tasks that are copies of one another: the same text (ignoring case and spacing), the same time
 * of day and the same repeat. What "the same date" means depends on the repeat:
 * - once: the same date;
 * - daily: any date;
 * - weekly: the same weekdays, any start date;
 * - monthly: the same day of the month; yearly: the same day and month;
 * - no time: the text alone;
 * - a repeat set in another app: the same date and raw repeat value, as we can't tell what it does.
 *
 * For repeating ones the start date only says when the first ring is. The copy that starts first
 * rings on every day a later copy would, so that's the one kept; the others can go. A copy that's
 * done is only a copy of another done one.
 */
object TaskDuplicates {
    /** Each set of copies (two or more), the one to keep first. */
    fun groups(list: List<BandTask>, zone: ZoneId): List<List<BandTask>> =
        list.groupBy { key(it, zone) }
            .values
            .filter { it.size > 1 }
            .map { group -> group.sortedWith(compareBy<BandTask>({ it.start ?: Instant.MAX }, { it.id })) }

    /** The copies to delete: every one but the first of each group. */
    fun extras(list: List<BandTask>, zone: ZoneId): List<BandTask> = groups(list, zone).flatMap { it.drop(1) }

    private val spaces = Regex("\\s+")

    private fun key(r: BandTask, zone: ZoneId): List<Any?> {
        val title = r.title.trim().replace(spaces, " ").lowercase(Locale.ROOT)
        val t = r.start?.atZone(zone) ?: return listOf(title, r.repeat, r.rawRepeat, r.done)
        val day: Any? = when (r.repeat) {
            TaskRepeat.ONCE -> t.toLocalDate()
            TaskRepeat.DAILY, TaskRepeat.NO_TIME -> null
            TaskRepeat.WEEKLY -> r.days and 0x7F
            TaskRepeat.MONTHLY -> t.dayOfMonth
            TaskRepeat.YEARLY -> t.monthValue * 100 + t.dayOfMonth
            TaskRepeat.OTHER -> listOf(t.toLocalDate(), r.days)
        }
        return listOf(title, r.repeat, r.rawRepeat, r.done, t.hour, t.minute, day)
    }
}

/**
 * World clocks and the band's task list, as the band last reported them, plus the user's edits.
 * The band is the only store: every change is sent, then the list is read back. Logs ids, counts
 * and codes only, never task text.
 */
class BandSchedule(
    private val connection: BandConnection,
    private val scope: CoroutineScope,
    /** The to-do capability bit, or null when the band didn't send its capabilities. */
    private val tasksCapable: () -> Boolean?,
    /** The saved band has no world clocks (its model never offers them): their list isn't read. */
    private val clocksNever: () -> Boolean,
) {
    private val _clocks = MutableStateFlow<List<String>?>(null)

    /** City codes on the band; null until read on this connection. */
    val clocks: StateFlow<List<String>?> = _clocks.asStateFlow()

    private val _tasks = MutableStateFlow<TaskBook?>(null)

    /** Null until read on this connection. */
    val tasks: StateFlow<TaskBook?> = _tasks.asStateFlow()

    private val _messages = MutableSharedFlow<Int>(extraBufferCapacity = 4)

    /** Short user-facing string resource IDs, e.g. "the band's clock list is full". */
    val messages: SharedFlow<Int> = _messages.asSharedFlow()

    /** A tick sent and not yet seen in the band's list. */
    private class PendingTick(val done: Boolean, val sentAt: Long, val viaEdit: Boolean)

    private val ticks = ConcurrentHashMap<Int, PendingTick>()
    private var reread: Job? = null
    private var ticksByMark = 0
    private var ticksByEdit = 0
    private var bandTicks = 0

    fun refresh() {
        if (!clocksNever()) connection.send(WorldClocks.listRequest(), "world clock list request")
        refreshTasks()
    }

    private fun refreshTasks() = connection.send(Tasks.listRequest(), "task list request")

    fun onDisconnected() {
        _clocks.value = null
        _tasks.value = null
        ticks.clear()
        reread?.cancel()
    }

    fun addClock(code: String): Boolean {
        if (_clocks.value?.contains(code) == true) return true
        return connection.send(WorldClocks.add(listOf(code)), "add world clock")
    }

    fun removeClock(code: String): Boolean = connection.send(WorldClocks.remove(listOf(code)), "remove world clock")

    /** A new entry ([task] null) or an edit of [task] as the band last sent it. */
    fun saveTask(task: BandTask?, draft: TaskDraft): Boolean {
        val zone = ZoneId.systemDefault()
        val asTask = _tasks.value?.tickable ?: (tasksCapable() == true)
        return if (task == null) {
            connection.send(Tasks.create(draft, zone, asTask, now()), "new task")
        } else {
            connection.send(Tasks.edit(task, draft, zone, now(), stampIt = asTask), "edit task ${task.id}")
        }
    }

    /** Puts a just-deleted task back exactly as the band had it (under a new id). */
    fun restoreTask(task: BandTask): Boolean = connection.send(Tasks.restore(task), "restore task")

    /** Deletes several tasks in one 17/18 (the band takes a list of ids). */
    fun deleteTasks(ids: List<Int>): Boolean {
        if (ids.isEmpty()) return true
        return connection.send(Tasks.delete(ids), "delete ${ids.size} tasks")
    }

    /**
     * Ticks or unticks [task] with 17/20, then reads the list back. If the band
     * kept the old state, the same change goes once more as an edit (17/17 with only field 8 and
     * the stamp changed).
     */
    fun setDone(task: BandTask, done: Boolean): Boolean {
        if (!connection.send(Tasks.mark(task, done, now()), "tick task ${task.id} (${if (done) "done" else "open"})")) return false
        ticksByMark++
        ticks[task.id] = PendingTick(done, System.currentTimeMillis(), viaEdit = false)
        rereadSoon()
        return true
    }

    private fun rereadSoon() {
        reread?.cancel()
        reread = scope.launch {
            delay(TICK_SETTLE_MS)
            refreshTasks()
        }
    }

    /** Matches pending ticks against a fresh list: done, retried as an edit, or given up. */
    private fun checkTicks(book: TaskBook) {
        val now = System.currentTimeMillis()
        for ((id, tick) in ticks.entries.toList()) {
            if (now - tick.sentAt < TICK_SETTLE_MS) continue
            val task = book.tasks.firstOrNull { it.id == id }
            when {
                task == null || task.done == tick.done -> ticks.remove(id)
                !tick.viaEdit -> {
                    LogBook.i("Band kept task $id as it was after 17/20; sending the change as an edit")
                    if (connection.send(Tasks.editDone(task, tick.done, now()), "tick task $id by edit")) {
                        ticksByEdit++
                        ticks[id] = PendingTick(tick.done, now, viaEdit = true)
                    } else {
                        ticks.remove(id)
                    }
                }
                else -> {
                    ticks.remove(id)
                    LogBook.w("Band kept task $id as it was after 17/20 and 17/17")
                    _messages.tryEmit(R.string.band_schedule_rejected)
                }
            }
        }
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
                    WorldClocks.STATUS_FULL -> _messages.tryEmit(R.string.band_clocks_full)
                    else -> _messages.tryEmit(R.string.band_schedule_rejected)
                }
                if (event.status != WorldClocks.STATUS_OK) LogBook.w("World clock 17/${event.subtype} status ${event.status}")
                connection.send(WorldClocks.listRequest(), "world clock list request")
            }
            is Incoming.TaskList -> {
                val book = TaskBook(event.tasks, event.max, tasksCapable() ?: event.tasks.any { it.hasStatus })
                _tasks.value = book
                LogBook.i(
                    "Band has ${event.tasks.size} tasks (max ${event.max}): ${event.tasks.count { it.done }} done, " +
                        "${event.tasks.count { it.status == null }} without a done state, sources ${event.tasks.groupingBy { it.source }.eachCount()}",
                )
                checkTicks(book)
                if (ticks.isNotEmpty()) rereadSoon()
            }
            is Incoming.TasksChanged -> {
                if (event.subtype == Tasks.SUB_CREATE && event.newId == null) {
                    LogBook.w("Band refused a new task (error ${event.error})")
                    _messages.tryEmit(R.string.band_task_rejected)
                }
                refreshTasks()
            }
            is Incoming.TaskMarked -> {
                // Ticked on the band: its list has the new state, so just read it again.
                bandTicks++
                LogBook.i("Band ticked task ${event.mark.id} (${if (event.mark.done) "done" else "open"})")
                rereadSoon()
            }
            else -> Unit
        }
    }

    private fun now() = System.currentTimeMillis() / 1000

    fun report(): List<String> {
        val book = _tasks.value
        return listOf(
            "World clocks: ${_clocks.value?.size ?: "not read"}; tasks: ${book?.tasks?.size ?: "not read"} (max ${book?.max ?: "-"}, " +
                "done ${book?.tasks?.count { it.done } ?: "-"}, to-do bit: ${tasksCapable() ?: "unknown"}, tick for all: ${book?.tickable ?: "-"}); ticks sent $ticksByMark, " +
                "by edit $ticksByEdit, from the band $bandTicks",
        )
    }

    private companion object {
        const val TICK_SETTLE_MS = 1_500L
    }
}
