package club.touchtech.openmemeband.features

import club.touchtech.openmemeband.data.BandConnection
import club.touchtech.openmemeband.data.LinkOwner
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.BandContact
import club.touchtech.openmemeband.protocol.features.EmergencySetup
import club.touchtech.openmemeband.protocol.features.EmergencySos
import club.touchtech.openmemeband.protocol.features.Incoming
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** What the band said about emergency SOS on this connection. [setup] is null when it has none to offer. */
data class SosRead(val setup: EmergencySetup?)

/**
 * Emergency SOS contacts live on the band (21/0 read, 21/1 write, spec-sos-todo-cycle.md §1). The
 * band's setup is read first and a write changes only the switch and the contacts, so fall
 * detection and anything else set elsewhere stays. The band calls the contacts itself; when it
 * asks the phone to text them (21/10) we only count it. Logs counts only, never names or numbers.
 */
class EmergencyContacts(private val connection: BandConnection, private val scope: CoroutineScope, private val support: BandSupport) {
    private val _state = MutableStateFlow<SosRead?>(null)

    /** Null until the band has answered on this connection. */
    val state: StateFlow<SosRead?> = _state.asStateFlow()

    /**
     * Whether to show Emergency SOS at all: the band sent a setup on this connection, or (not read
     * yet) it sent one in an earlier session. Unanswered or refused means hidden.
     */
    val visible: StateFlow<Boolean> = combine(_state, support.known) { read, known ->
        if (read != null) read.setup != null else known[BandSupport.SOS] == true
    }.stateIn(scope, SharingStarted.Eagerly, false)

    private val _refused = MutableSharedFlow<Int>(extraBufferCapacity = 2)

    /** Emits the band's status code when it refuses a change. */
    val refused: SharedFlow<Int> = _refused.asSharedFlow()

    private var reread: Job? = null
    private var writes = 0
    private var helpAsks = 0

    fun onReady() = refresh()

    fun onDisconnected() {
        _state.value = null
    }

    fun refresh() {
        if (connection.isReady && !support.never(BandSupport.SOS)) connection.send(EmergencySos.request(), "emergency SOS request")
    }

    /** Writes the switch and contacts over what the band last reported. False when there's nothing read to build on. */
    fun save(on: Boolean, contacts: List<BandContact>): Boolean {
        val current = _state.value?.setup ?: return false
        val list = contacts.take(EmergencySos.MAX_CONTACTS)
        if (!connection.send(EmergencySos.write(current, on, list), "emergency SOS (on=$on, ${list.size} contacts)")) return false
        writes++
        // Read it back: that's how the screen knows the band took it.
        reread?.cancel()
        reread = scope.launch {
            delay(READ_BACK_MS)
            refresh()
        }
        return true
    }

    /** [from]: the login the event came in on. */
    fun onBand(event: Incoming, from: LinkOwner) {
        when (event) {
            is Incoming.EmergencyInfo -> {
                _state.value = SosRead(event.setup)
                support.record(BandSupport.SOS, offered = event.setup != null, from)
                LogBook.i("Band SOS: ${event.setup ?: "not offered"}")
            }
            is Incoming.EmergencyChanged -> {
                if (event.status != null && event.status != 0) {
                    LogBook.w("Band answered the SOS change with status ${event.status}")
                    _refused.tryEmit(event.status!!)
                }
                refresh()
            }
            is Incoming.SosHelp -> {
                helpAsks++
                LogBook.w("Band asked the phone to text ${event.contacts} emergency contacts (${if (event.sosButton) "SOS button" else "fall"}); not supported")
            }
            Incoming.SosHelpEnded -> LogBook.i("Band ended its SOS/fall request")
            else -> Unit
        }
    }

    fun report(): List<String> = listOf(
        "Emergency SOS: ${_state.value?.let { it.setup ?: "not offered" } ?: "not read"}; writes since start: $writes; " +
            "text-for-help requests (not supported): $helpAsks",
    )

    private companion object {
        const val READ_BACK_MS = 800L
    }
}
