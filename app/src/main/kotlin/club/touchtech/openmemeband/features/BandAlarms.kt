package club.touchtech.openmemeband.features

import club.touchtech.openmemeband.data.BandConnection
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.Alarms
import club.touchtech.openmemeband.protocol.features.BandAlarm
import club.touchtech.openmemeband.protocol.features.Incoming
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The band's alarms as last read, and the edits the user makes to them. */
data class AlarmBook(val alarms: List<BandAlarm>, val max: Int)

class BandAlarms(private val connection: BandConnection) {
    private val _book = MutableStateFlow<AlarmBook?>(null)

    /** Null until the band has answered a list request on this connection. */
    val book: StateFlow<AlarmBook?> = _book.asStateFlow()

    fun refresh(): Boolean = connection.send(Alarms.listRequest(), "alarm list request")

    fun onDisconnected() {
        _book.value = null
    }

    fun save(alarm: BandAlarm): Boolean =
        connection.send(if (alarm.id == null) Alarms.create(alarm) else Alarms.edit(alarm), if (alarm.id == null) "new alarm" else "edit alarm ${alarm.id}")

    fun setEnabled(alarm: BandAlarm, enabled: Boolean): Boolean {
        if (alarm.id == null) return false
        // Show the change right away; the list is re-read when the band confirms.
        _book.value = _book.value?.let { b -> b.copy(alarms = b.alarms.map { if (it.id == alarm.id) it.copy(enabled = enabled) else it }) }
        return connection.send(Alarms.setEnabled(alarm, enabled), "alarm ${alarm.id} ${if (enabled) "on" else "off"}")
    }

    fun delete(alarm: BandAlarm): Boolean {
        val id = alarm.id ?: return false
        return connection.send(Alarms.delete(listOf(id)), "delete alarm $id")
    }

    fun onBand(event: Incoming) {
        when (event) {
            is Incoming.AlarmList -> {
                _book.value = AlarmBook(event.alarms.sortedWith(compareBy({ it.hour }, { it.minute })), event.max)
                LogBook.i("Band has ${event.alarms.size} alarms (max ${event.max})")
            }
            is Incoming.AlarmsChanged -> {
                if (event.status != null && event.status != 0) LogBook.w("Band answered alarm change 17/${event.subtype} with status ${event.status}")
                refresh()
            }
            else -> Unit
        }
    }

    fun report(): List<String> = listOf("Alarms read: ${_book.value?.alarms?.size ?: "not yet"} (max ${_book.value?.max ?: "-"})")
}
