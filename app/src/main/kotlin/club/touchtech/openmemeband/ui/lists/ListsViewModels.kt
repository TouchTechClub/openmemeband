package club.touchtech.openmemeband.ui.lists

import android.app.Application
import android.net.Uri
import android.provider.ContactsContract
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.features.CycleBandStatus
import club.touchtech.openmemeband.features.CycleData
import club.touchtech.openmemeband.features.SosRead
import club.touchtech.openmemeband.features.TodoBook
import club.touchtech.openmemeband.protocol.cycle.CycleSettings
import club.touchtech.openmemeband.protocol.cycle.Period
import club.touchtech.openmemeband.protocol.features.BandContact
import club.touchtech.openmemeband.protocol.features.EmergencySos
import club.touchtech.openmemeband.protocol.features.PhoneTodo
import club.touchtech.openmemeband.protocol.features.Todos
import club.touchtech.openmemeband.ui.band.BandMessage
import club.touchtech.openmemeband.ui.band.BandScreenViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate

private fun undo(text: Int, args: List<Any> = emptyList(), onUndo: () -> Unit) =
    BandMessage(text, args, action = R.string.band_undo, long = true, onAction = onUndo)

/** Emergency SOS: the band's switch and up to three contacts. Never logs names or numbers. */
class SosViewModel(application: Application) : BandScreenViewModel(application) {
    val state: StateFlow<SosRead?> = hub.sos.state

    init {
        viewModelScope.launch { hub.sos.refused.collect { say(BandMessage(R.string.sos_refused, listOf(it))) } }
    }

    fun refresh() = hub.sos.refresh()

    /** SOS needs someone to call. */
    fun needContact() = say(R.string.sos_add_first)

    private fun contacts() = state.value?.setup?.contacts.orEmpty()

    fun setOn(on: Boolean) {
        val setup = state.value?.setup ?: return
        sendAndConfirm(state, if (on) R.string.sos_on_saved else R.string.sos_off_saved, R.string.band_save_no_answer) {
            hub.sos.save(on, setup.contacts)
        }
    }

    fun add(contact: BandContact) {
        val setup = state.value?.setup ?: return
        val number = EmergencySos.cleanNumber(contact.number)
        if (number.isEmpty()) return say(R.string.sos_no_number)
        val list = contacts()
        if (list.any { EmergencySos.cleanNumber(it.number) == number }) return say(R.string.sos_already)
        if (list.size >= EmergencySos.MAX_CONTACTS) return say(BandMessage(R.string.sos_full, listOf(EmergencySos.MAX_CONTACTS)))
        val added = BandContact(contact.name.trim().ifEmpty { number }, number)
        sendAndConfirm(state, R.string.sos_contact_saved, R.string.band_save_no_answer) { hub.sos.save(setup.sosOn, list + added) }
    }

    fun remove(contact: BandContact) {
        val setup = state.value?.setup ?: return
        val list = contacts()
        val index = list.indexOf(contact).takeIf { it >= 0 } ?: return
        val rest = list - contact
        sendAndConfirm(state, undo(R.string.sos_contact_removed) { putBack(contact, index) }, R.string.band_save_no_answer) {
            hub.sos.save(setup.sosOn, rest)
        }
    }

    private fun putBack(contact: BandContact, index: Int) {
        val setup = state.value?.setup ?: return
        val list = contacts().toMutableList()
        if (list.size >= EmergencySos.MAX_CONTACTS || contact in list) return
        list.add(index.coerceAtMost(list.size), contact)
        sendAndConfirm(state, R.string.sos_contact_saved, R.string.band_save_no_answer) { hub.sos.save(setup.sosOn, list) }
    }

    /** Adds the contact picked in the phone's contacts app ([uri] points at one phone number). */
    fun addPicked(uri: Uri) {
        viewModelScope.launch {
            val picked = withContext(Dispatchers.IO) {
                runCatching {
                    getApplication<Application>().contentResolver.query(
                        uri,
                        arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
                        null, null, null,
                    )?.use { c -> if (c.moveToFirst()) BandContact(c.getString(0).orEmpty(), c.getString(1).orEmpty()) else null }
                }.onFailure { LogBook.w("Reading the picked contact failed", it) }.getOrNull()
            }
            if (picked == null) say(R.string.sos_no_number) else add(picked)
        }
    }
}

/** The in-app to-do list; the band follows through [club.touchtech.openmemeband.features.TodoSync]. */
class TodoViewModel(application: Application) : BandScreenViewModel(application) {
    val book: StateFlow<TodoBook> = hub.todos.book

    init {
        viewModelScope.launch { hub.todos.full.collect { say(BandMessage(R.plurals.todo_held_back, listOf(it, Todos.MAX_OPEN), quantity = it)) } }
    }

    fun refresh() = hub.todos.refresh()

    fun add(title: String, remindAt: Instant?) {
        val open = book.value.items.count { !it.done }
        if (open >= Todos.MAX_OPEN) say(BandMessage(R.string.todo_full, listOf(Todos.MAX_OPEN)))
        hub.todos.add(title, remindAt)
    }

    fun edit(todo: PhoneTodo, title: String, done: Boolean, remindAt: Instant?) = hub.todos.edit(todo.key, title, done, remindAt)

    fun setDone(todo: PhoneTodo, done: Boolean) = hub.todos.setDone(todo.key, done)

    fun delete(todo: PhoneTodo) {
        hub.todos.delete(todo.key)
        say(undo(R.string.todo_deleted) { hub.todos.restore(todo) })
    }

    /** Deletes every finished to-do, with one Undo for all. */
    fun clearDone() {
        val done = book.value.items.filter { it.done }
        if (done.isEmpty()) return
        done.forEach { hub.todos.delete(it.key) }
        say(BandMessage(R.plurals.todo_cleared, listOf(done.size), action = R.string.band_undo, quantity = done.size, long = true) {
            done.forEach { hub.todos.restore(it) }
        })
    }
}

/** Cycle tracking: logging, settings and what's sent to the band. Never logs dates or lengths. */
class CycleViewModel(application: Application) : BandScreenViewModel(application) {
    val data: StateFlow<CycleData> = hub.cycle.data
    val status: StateFlow<CycleBandStatus> = hub.cycle.status

    fun setEnabled(on: Boolean) = hub.cycle.setEnabled(on)

    fun started(date: LocalDate) {
        val latest = data.value.periods.maxByOrNull { it.start }
        if (latest != null && !date.isAfter(latest.end ?: latest.start)) return say(R.string.cycle_overlaps)
        hub.cycle.periodStarted(date)
    }

    fun ended(date: LocalDate) = hub.cycle.periodEnded(date)

    fun delete(p: Period) {
        hub.cycle.deletePeriod(p)
        say(undo(R.string.cycle_period_deleted) { hub.cycle.restorePeriod(p) })
    }

    fun settings(change: (CycleSettings) -> CycleSettings) = hub.cycle.setSettings(change(data.value.settings))

    fun setBandReminders(on: Boolean) = hub.cycle.setBandReminders(on)

    fun clearAll() {
        hub.cycle.clearAll()
        say(R.string.cycle_cleared)
    }
}
