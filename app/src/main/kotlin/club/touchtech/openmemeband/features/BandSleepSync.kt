package club.touchtech.openmemeband.features

import android.content.Context
import androidx.core.content.edit
import club.touchtech.openmemeband.data.BandLink
import club.touchtech.openmemeband.data.LinkOwner
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.health.BandSleepSource
import club.touchtech.openmemeband.protocol.activity.ActivitySync
import club.touchtech.openmemeband.protocol.features.BandHrvNight
import club.touchtech.openmemeband.protocol.features.BandSleep
import club.touchtech.openmemeband.protocol.features.BandSleepNight
import club.touchtech.openmemeband.protocol.features.Incoming
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull

/** How the last send to the band's sleep screen went. */
enum class BandSleepStatus {
    /** Nothing sent since the app started. */
    IDLE,
    SENDING,
    SENT,

    /** There was no sleep to send. */
    NOTHING,

    /** Sent, but the band didn't confirm it. */
    NO_ANSWER,

    /** The band answered with an error, or the link was lost on the way. */
    FAILED,

    /** The band said it doesn't take sleep results; the switch went off. */
    REFUSED,

    /** The link dropped right after sending more than once, so only the user can send again. */
    PAUSED,
}

/** The switch on the Sleep tracking page, for the saved band. */
data class BandSleepState(val offered: Boolean = false, val enabled: Boolean = false, val status: BandSleepStatus = BandSleepStatus.IDLE)

/**
 * What's kept per band. [sleeps] and [hrv] identify the nights already sent, as start time and a
 * checksum of what went out; [drops] counts sends in a row that ended with the link lost.
 */
data class BandSleepKept(
    val enabled: Boolean = false,
    val sleeps: Set<String> = emptySet(),
    val hrv: Set<String> = emptySet(),
    val drops: Int = 0,
)

/** Keeps a [BandSleepKept] per band address. */
interface BandSleepMemory {
    fun load(address: String): BandSleepKept
    fun save(address: String, kept: BandSleepKept)
}

class BandSleepPrefs(context: Context) : BandSleepMemory {
    private val prefs = context.getSharedPreferences("band_sleep", Context.MODE_PRIVATE)

    override fun load(address: String): BandSleepKept {
        val p = address.uppercase()
        return BandSleepKept(
            enabled = prefs.getBoolean("$p|enabled", false),
            sleeps = prefs.getStringSet("$p|sleeps", null).orEmpty().toSet(),
            hrv = prefs.getStringSet("$p|hrv", null).orEmpty().toSet(),
            drops = prefs.getInt("$p|drops", 0),
        )
    }

    override fun save(address: String, kept: BandSleepKept) {
        val p = address.uppercase()
        prefs.edit {
            putBoolean("$p|enabled", kept.enabled)
            putStringSet("$p|sleeps", kept.sleeps)
            putStringSet("$p|hrv", kept.hrv)
            putInt("$p|drops", kept.drops)
        }
    }
}

/**
 * Sends recent sleeps with their score, then nightly HRV, to the band's own sleep screen
 * (docs/protocol/spec-sleep-to-band.md).
 *
 * Not every band is known to take these, so nothing is sent until the user switches it on for the
 * band that's connected. After that a night goes out once, after the sync that brought it. What
 * is about to go out is written down before sending, so a night is never repeated by itself: not
 * after a silent band, and not after a link that dropped (which is also how a band that restarts
 * would look). [MAX_DROPS] drops in a row stop automatic sending until the user sends again.
 */
class BandSleepSync(
    private val link: BandLink,
    private val scope: CoroutineScope,
    private val support: BandMemory,
    private val source: BandSleepSource,
    private val memory: BandSleepMemory,
    address: Flow<String?>,
    /** The band keeps a week of results rather than last night's. */
    private val keepsWeek: () -> Boolean,
    /** The band works out nightly HRV itself: the app's own figure isn't sent to it. */
    private val hasOwnHrv: () -> Boolean,
    /** A face or app upload is using the link. */
    private val busy: () -> Boolean,
) {
    /** Which message is waiting for the band's answer, and on which login. */
    private class Waiting(val login: LinkOwner, val subtype: Int, val answer: CompletableDeferred<Outcome> = CompletableDeferred())

    private sealed interface Outcome {
        data class Answered(val status: Int) : Outcome
        data object Silent : Outcome
        data object Dropped : Outcome

        /** It never left the phone. */
        data object NotSent : Outcome
    }

    /** One send at a time. */
    private val turn = Mutex()

    /** Guards reading and changing what [memory] keeps. */
    private val lock = Any()

    @Volatile private var waiting: Waiting? = null

    /** Raised when something in [memory] changed. */
    private val changes = MutableStateFlow(0)
    private val status = MutableStateFlow(BandSleepStatus.IDLE)
    private var sends = 0

    val state: StateFlow<BandSleepState> = combine(address, status, support.known, changes) { a, s, known, _ ->
        if (a == null) return@combine BandSleepState()
        val kept = synchronized(lock) { memory.load(a) }
        BandSleepState(
            // The refusal stays on screen for this connection; from the next one on the switch is hidden.
            offered = known[BandSupport.SLEEP_RESULTS] != false || s == BandSleepStatus.REFUSED,
            enabled = kept.enabled,
            status = if (kept.enabled && kept.drops >= MAX_DROPS && s != BandSleepStatus.SENDING) BandSleepStatus.PAUSED else s,
        )
    }.stateIn(scope, SharingStarted.Eagerly, BandSleepState())

    /** Switches it on (which sends right away) or off for the band that's connected. False when none is. */
    fun setEnabled(on: Boolean): Boolean {
        val login = link.owner?.takeIf { link.isReady } ?: return false
        change(login.address) { it.copy(enabled = on) }
        LogBook.i("Sleep to band: switched ${if (on) "on" else "off"}")
        if (on) sendNow() else status.value = BandSleepStatus.IDLE
        return true
    }

    /** The user asked: sends everything again, whatever was sent before. */
    fun sendNow() {
        scope.launch {
            turn.lock()
            try {
                run(manual = true)
            } finally {
                turn.unlock()
            }
        }
    }

    /** After an activity sync: sends nights the band hasn't had yet. */
    fun onSynced() {
        val login = link.owner ?: return
        if (!load(login.address).enabled) return
        scope.launch {
            if (!turn.tryLock()) return@launch
            try {
                run(manual = false)
            } finally {
                turn.unlock()
            }
        }
    }

    /** [from]: the login the event came in on. */
    fun onBand(event: Incoming.Ack, from: LinkOwner) {
        val w = waiting ?: return
        if (event.type != ActivitySync.TYPE || event.subtype != w.subtype || from != w.login) return
        w.answer.complete(Outcome.Answered(event.status ?: 0))
    }

    fun onDisconnected() {
        waiting?.answer?.complete(Outcome.Dropped)
        if (status.value == BandSleepStatus.REFUSED) status.value = BandSleepStatus.IDLE
    }

    private suspend fun run(manual: Boolean) {
        val login = link.owner?.takeIf { link.isReady } ?: return
        val before = load(login.address)
        if (!before.enabled || support.never(BandSupport.SLEEP_RESULTS)) return
        if (!manual && (before.drops >= MAX_DROPS || busy())) return

        val nights = source.nights(if (keepsWeek()) WEEK else 1, settled = !manual).sortedBy { it.start }.takeLast(MAX_SLEEPS)
        val keys = nights.map(::key).toSet()
        if (nights.isEmpty()) {
            if (manual) status.value = BandSleepStatus.NOTHING
            return
        }
        if (!manual && before.sleeps.containsAll(keys)) return

        status.value = BandSleepStatus.SENDING
        val sent = deliver(login, BandSleep.SUB_RESULT, BandSleep.results(nights), "${nights.size} sleeps to the band") { it.copy(sleeps = keys) }
        status.value = when (sent) {
            is Outcome.Answered -> when (sent.status) {
                0 -> BandSleepStatus.SENT
                Incoming.STATUS_NOT_SUPPORTED -> BandSleepStatus.REFUSED
                else -> BandSleepStatus.FAILED
            }
            Outcome.Silent -> BandSleepStatus.NO_ANSWER
            Outcome.Dropped, Outcome.NotSent -> BandSleepStatus.FAILED
        }
        when (status.value) {
            BandSleepStatus.SENT -> support.record(BandSupport.SLEEP_RESULTS, offered = true, login)
            BandSleepStatus.REFUSED -> {
                change(login.address) { it.copy(enabled = false, sleeps = emptySet()) }
                support.record(BandSupport.SLEEP_RESULTS, offered = false, login)
                return
            }
            BandSleepStatus.NO_ANSWER -> Unit
            else -> return
        }
        sendHrv(login, manual)
    }

    /** HRV follows the sleeps it belongs to. A band that doesn't take it still keeps the sleeps. */
    private suspend fun sendHrv(login: LinkOwner, manual: Boolean) {
        if (support.never(BandSupport.SLEEP_HRV) || support.known.value[BandSupport.SLEEP_HRV] == false) return
        val nights = source.hrv(bandOnly = hasOwnHrv()).sortedBy { it.time }.takeLast(BandSleepSource.HRV_DAYS)
        val keys = nights.map(::key).toSet()
        val kept = load(login.address)
        if (nights.isEmpty() || !kept.enabled || (!manual && kept.hrv.containsAll(keys))) return
        val sent = deliver(login, BandSleep.SUB_HRV, BandSleep.hrv(nights), "HRV of ${nights.size} nights to the band") { it.copy(hrv = keys) }
        if (sent is Outcome.Answered && sent.status == 0) support.record(BandSupport.SLEEP_HRV, offered = true, login)
        if (sent is Outcome.Answered && sent.status == Incoming.STATUS_NOT_SUPPORTED) support.record(BandSupport.SLEEP_HRV, offered = false, login)
        if (sent == Outcome.Dropped) status.value = BandSleepStatus.FAILED
    }

    /**
     * Sends one message on [login] and waits for the band's answer. [note] marks its nights as
     * sent, and the send counts as a drop, before it goes out; any end but a drop clears the count.
     */
    private suspend fun deliver(login: LinkOwner, subtype: Int, bytes: ByteArray, label: String, note: (BandSleepKept) -> BandSleepKept): Outcome {
        val before = load(login.address)
        change(login.address) { note(it).copy(drops = it.drops + 1) }
        val w = Waiting(login, subtype)
        waiting = w
        val outcome = try {
            if (!link.send(bytes, label, to = login)) {
                Outcome.NotSent
            } else {
                sends++
                withTimeoutOrNull(ANSWER_MS) { w.answer.await() } ?: if (link.owner == login) Outcome.Silent else Outcome.Dropped
            }
        } finally {
            waiting = null
        }
        when (outcome) {
            // Nothing reached the band: as if it hadn't been tried.
            Outcome.NotSent -> change(login.address) { it.copy(sleeps = before.sleeps, hrv = before.hrv, drops = before.drops) }
            Outcome.Dropped -> Unit
            else -> change(login.address) { it.copy(drops = 0) }
        }
        when (outcome) {
            is Outcome.Answered -> LogBook.i("Sleep to band: 8/$subtype answered with status ${outcome.status}")
            Outcome.Silent -> LogBook.i("Sleep to band: no answer to 8/$subtype")
            Outcome.Dropped -> LogBook.w("Sleep to band: the link dropped after 8/$subtype (${load(login.address).drops} in a row)")
            Outcome.NotSent -> LogBook.i("Sleep to band: 8/$subtype not sent, no longer connected")
        }
        return outcome
    }

    private fun load(address: String): BandSleepKept = synchronized(lock) { memory.load(address) }

    private fun change(address: String, edit: (BandSleepKept) -> BandSleepKept) {
        synchronized(lock) { memory.save(address, edit(memory.load(address))) }
        changes.update { it + 1 }
    }

    private fun key(n: BandSleepNight) = "${n.start}:${BandSleep.results(listOf(n)).contentHashCode()}"

    private fun key(n: BandHrvNight) = "${n.time}:${BandSleep.hrv(listOf(n)).contentHashCode()}"

    fun report(): List<String> = state.value.let {
        listOf("Sleep to band: ${if (it.enabled) "on" else "off"}, ${it.status.name.lowercase()}; messages sent $sends")
    }

    private companion object {
        const val WEEK = 7

        /** More than a week of nights and naps comes to; keeps the message small. */
        const val MAX_SLEEPS = 20
        const val MAX_DROPS = 2
        const val ANSWER_MS = 8_000L
    }
}
