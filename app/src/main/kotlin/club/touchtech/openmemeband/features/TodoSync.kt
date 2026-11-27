package club.touchtech.openmemeband.features

import android.content.Context
import club.touchtech.openmemeband.data.BandConnection
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.PhoneTodo
import club.touchtech.openmemeband.protocol.features.Reminders
import club.touchtech.openmemeband.protocol.features.TodoAction
import club.touchtech.openmemeband.protocol.features.TodoMerge
import club.touchtech.openmemeband.protocol.features.Todos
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.util.UUID

/** The phone's to-dos (tombstones left out) and whether the band's list has been read on this connection. */
data class TodoBook(val items: List<PhoneTodo>, val bandRead: Boolean)

/**
 * The in-app to-do list, kept in a small JSON file and synced both ways with the band's to-dos
 * (spec-sos-todo-cycle.md §2). Every change re-reads the band's list and merges ([TodoMerge]).
 * Logs counts only, never to-do text.
 */
class TodoSync(
    context: Context,
    private val connection: BandConnection,
    private val scope: CoroutineScope,
    /** The connected band's serial number, to notice a different band. */
    private val bandSerial: () -> String?,
) {
    private val file = File(context.filesDir, "todos.json")
    private val lock = Mutex()
    private var all: List<PhoneTodo> = emptyList()
    private var serial: String? = null
    private var loaded = false

    /** Changes already sent on this connection, so a band that ignores one isn't sent it again and again. */
    private val sent = HashSet<String>()
    private var bandRead = false
    private var lastStamp = 0L
    private var reread: Job? = null
    private var merges = 0
    private var lastActions = 0
    private var miui = 0

    private val _book = MutableStateFlow(TodoBook(emptyList(), false))
    val book: StateFlow<TodoBook> = _book.asStateFlow()

    private val _full = MutableSharedFlow<Int>(extraBufferCapacity = 2)

    /** Emits how many new to-dos wait because the band already holds [Todos.MAX_OPEN] unfinished ones. */
    val full: SharedFlow<Int> = _full.asSharedFlow()

    fun start() {
        scope.launch { lock.withLock { ensureLoaded() } }
    }

    fun onDisconnected() {
        bandRead = false
        sent.clear()
        publish()
    }

    /** The band's list arrives after login with the reminders (BandSchedule asks for it). */
    fun onBand(event: Incoming) {
        when (event) {
            is Incoming.ReminderList -> scope.launch { merge(event) }
            is Incoming.TodoMarked -> scope.launch { marked(event) }
            else -> Unit
        }
    }

    fun add(title: String, remindAt: Instant?) = change { list ->
        list + PhoneTodo(key = UUID.randomUUID().toString(), title = title.trim().take(Todos.TITLE_MAX), remindAt = remindAt, modified = stamp())
    }

    fun edit(key: String, title: String, done: Boolean, remindAt: Instant?) = change { list ->
        list.map {
            if (it.key != key) it else it.copy(title = title.trim().take(Todos.TITLE_MAX), done = done, remindAt = remindAt, modified = stamp(), dirty = true)
        }
    }

    fun setDone(key: String, done: Boolean) = change { list ->
        list.map { if (it.key == key && it.done != done) it.copy(done = done, modified = stamp(), dirty = true) else it }
    }

    /** Deletes [key]; a to-do that's on the band stays as a tombstone until the band's copy is gone. */
    fun delete(key: String) = change { list ->
        list.mapNotNull {
            when {
                it.key != key -> it
                it.bandId == null -> null
                else -> it.copy(deleted = true, modified = stamp(), dirty = true)
            }
        }
    }

    /** Puts back a to-do deleted with [delete] (the snackbar's Undo). */
    fun restore(todo: PhoneTodo) = change { list ->
        list.filter { it.key != todo.key } + todo.copy(deleted = false, dirty = true, modified = stamp())
    }

    /** Asks the band for its list; the answer merges. */
    fun refresh() {
        if (connection.isReady) connection.send(Reminders.listRequest(), "to-do list request")
    }

    private fun change(edit: (List<PhoneTodo>) -> List<PhoneTodo>) {
        scope.launch {
            lock.withLock {
                ensureLoaded()
                all = edit(all)
                save()
                publish()
            }
            rereadSoon(0)
        }
    }

    private suspend fun merge(event: Incoming.ReminderList) = lock.withLock {
        ensureLoaded()
        bandRead = true
        miui = event.todos.count { it.source == Todos.SOURCE_MIUI }
        val current = bandSerial()
        if (current != null && serial != null && current != serial) {
            // A different band: everything goes to it as new; the old band's ids mean nothing here.
            LogBook.i("To-dos: a different band, re-sending ${all.count { !it.deleted }}")
            all = all.filter { !it.deleted }.map { it.copy(bandId = null, dirty = true) }
            sent.clear()
        }
        if (current != null) serial = current
        val plan = TodoMerge.plan(all, event.todos) { UUID.randomUUID().toString() }
        all = plan.todos
        save()
        publish()
        merges++
        val fresh = plan.actions.filter { sent.add(it.signature) }
        lastActions = fresh.size
        if (fresh.isNotEmpty() || plan.heldBack > 0) {
            LogBook.i("To-dos: band ${event.todos.size}, phone ${all.size}; sending ${fresh.size} changes, ${plan.heldBack} held back")
        }
        if (plan.heldBack > 0) _full.tryEmit(plan.heldBack)
        send(fresh)
    }

    private fun send(actions: List<TodoAction>) {
        if (actions.isEmpty()) return
        val deletes = actions.filterIsInstance<TodoAction.Delete>().map { it.id }
        if (deletes.isNotEmpty()) connection.send(Reminders.delete(deletes), "delete ${deletes.size} to-dos")
        var marked = false
        actions.forEach { a ->
            when (a) {
                is TodoAction.Create -> connection.send(Todos.create(a.content, a.stamp), "new to-do")
                is TodoAction.Edit -> connection.send(Todos.edit(a.band, a.content, a.stamp), "edit to-do ${a.band.id}")
                is TodoAction.Mark -> {
                    connection.send(Todos.mark(a.band, a.done, a.stamp), "tick to-do ${a.band.id}")
                    marked = true
                }
                is TodoAction.Delete -> Unit
            }
        }
        // Creates, edits and deletes are answered, and the band's list is read again then; a tick isn't.
        if (marked) rereadSoon(MARK_SETTLE_MS)
    }

    private suspend fun marked(event: Incoming.TodoMarked) {
        val m = event.mark
        lock.withLock {
            ensureLoaded()
            val time = if (m.time > 0) m.time else stamp()
            all = all.map {
                if (it.bandId == m.id && !it.deleted && (!it.dirty || time >= it.modified)) it.copy(done = m.done, modified = time, dirty = false) else it
            }
            save()
            publish()
        }
        LogBook.i("To-do ticked on the band")
        rereadSoon(MARK_SETTLE_MS)
    }

    private fun rereadSoon(afterMs: Long) {
        reread?.cancel()
        reread = scope.launch {
            delay(afterMs + DEBOUNCE_MS)
            refresh()
        }
    }

    /** Unix seconds, never the same twice: a new to-do is found again on the band by its stamp. */
    private fun stamp(): Long {
        val now = System.currentTimeMillis() / 1000
        lastStamp = maxOf(now, lastStamp + 1)
        return lastStamp
    }

    private fun publish() {
        _book.value = TodoBook(all.filter { !it.deleted }, bandRead)
    }

    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        runCatching { if (file.exists()) read(JSONObject(file.readText())) }.onFailure { LogBook.w("Reading the to-do list failed", it) }
        lastStamp = all.maxOfOrNull { it.modified } ?: 0L
        publish()
    }

    private fun read(json: JSONObject) {
        serial = json.optString("band").takeIf { it.isNotEmpty() }
        val items = json.optJSONArray("items") ?: JSONArray()
        all = (0 until items.length()).mapNotNull { i ->
            val o = items.optJSONObject(i) ?: return@mapNotNull null
            PhoneTodo(
                key = o.optString("key").ifEmpty { return@mapNotNull null },
                title = o.optString("title"),
                done = o.optBoolean("done"),
                remindAt = if (o.has("remindAt")) Instant.ofEpochSecond(o.getLong("remindAt")) else null,
                modified = o.optLong("modified"),
                bandId = if (o.has("bandId")) o.getInt("bandId") else null,
                dirty = o.optBoolean("dirty", true),
                deleted = o.optBoolean("deleted"),
                repeat = o.optInt("repeat", 0),
                source = o.optInt("source", Todos.SOURCE_MI_FITNESS),
                checklistItems = o.optInt("checklist"),
            )
        }
    }

    private fun save() {
        val items = JSONArray()
        all.forEach { t ->
            items.put(
                JSONObject()
                    .put("key", t.key)
                    .put("title", t.title)
                    .put("done", t.done)
                    .apply { t.remindAt?.let { put("remindAt", it.epochSecond) } }
                    .put("modified", t.modified)
                    .apply { t.bandId?.let { put("bandId", it) } }
                    .put("dirty", t.dirty)
                    .put("deleted", t.deleted)
                    .put("repeat", t.repeat)
                    .put("source", t.source)
                    .put("checklist", t.checklistItems),
            )
        }
        val json = JSONObject().put("items", items).apply { serial?.let { put("band", it) } }
        runCatching {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(json.toString())
            if (!tmp.renameTo(file)) file.writeText(json.toString())
        }.onFailure { LogBook.w("Saving the to-do list failed", it) }
    }

    fun report(): List<String> {
        val items = _book.value.items
        return listOf(
            "To-dos: ${items.size} on phone (${items.count { it.bandId == null }} not on band yet, ${items.count { it.dirty }} changed); " +
                "band read: $bandRead; merges: $merges, last sent: $lastActions; MIUI to-dos left alone: $miui",
        )
    }

    private companion object {
        const val DEBOUNCE_MS = 400L
        const val MARK_SETTLE_MS = 1_200L
    }
}
