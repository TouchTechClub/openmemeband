package club.touchtech.openmemeband.features

import club.touchtech.openmemeband.data.BandLink
import club.touchtech.openmemeband.data.LinkOwner
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.devices.BandLanguage
import club.touchtech.openmemeband.protocol.features.AodSettings
import club.touchtech.openmemeband.protocol.features.BandMenu
import club.touchtech.openmemeband.protocol.features.DeviceSettings
import club.touchtech.openmemeband.protocol.features.GoalAlertSettings
import club.touchtech.openmemeband.protocol.features.HeartRateSettings
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.NightModeSettings
import club.touchtech.openmemeband.protocol.features.OffWristLock
import club.touchtech.openmemeband.protocol.features.RaiseToWakeSettings
import club.touchtech.openmemeband.protocol.features.ScreenOnForNotifications
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.protocol.features.SleepModeSettings
import club.touchtech.openmemeband.protocol.features.SpO2Settings
import club.touchtech.openmemeband.protocol.features.StandingSettings
import club.touchtech.openmemeband.protocol.features.StressSettings
import club.touchtech.openmemeband.protocol.features.VitalityReminders
import club.touchtech.openmemeband.protocol.features.WearMode
import club.touchtech.openmemeband.protocol.features.WorkoutList
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Health monitoring, raise to wake and sleep mode, as the band reports them. Values are the raw
 * bytes the band sent; the UI reads them with the typed views and writes back patched copies.
 * What the band answers is remembered per band in [support], so settings it doesn't offer stay
 * hidden from the start of the next session.
 *
 * Settings in [ASK_FIRST] are read at connect only once this band has answered them. Until then
 * they're hidden, and the first read is sent only when the user opens the page they live on
 * ([askOnOpen]).
 */
class BandSettingsSync(
    private val connection: BandLink,
    private val scope: CoroutineScope,
    private val support: BandMemory,
    /** Resolves the locale to send to the band: system language by default, or app language when opted in. */
    private val localeForBand: (matchAppLanguage: Boolean) -> Locale = { Locale.getDefault() },
) {
    private val _values = MutableStateFlow<Map<SettingKind, ByteArray>>(emptyMap())
    val values: StateFlow<Map<SettingKind, ByteArray>> = _values.asStateFlow()

    /** Refused this session (status 1, or the capability word says the band has no such thing). */
    private val refused = MutableStateFlow<Set<SettingKind>>(emptySet())

    /** Never answered this session, after every try. */
    private val silent = MutableStateFlow<Set<SettingKind>>(emptySet())

    /** Settings that went unanswered this session (shown with "Try again" when the band answered them before). */
    val noAnswer: StateFlow<Set<SettingKind>> = silent.asStateFlow()

    /**
     * What the band itself last reported for each setting this connection. [values] can run ahead
     * of it while a write waits to be confirmed; a write the band refuses, or one it never confirms,
     * goes back to this. Guarded by [lock].
     */
    private val confirmed = HashMap<SettingKind, ByteArray>()

    /** Reads (and writes) still waiting for an answer, each with its give-up timer. */
    private val waiting = ConcurrentHashMap<SettingKind, Job>()

    /** The reads sent after login are done (false again once disconnected). */
    private val connectReadsDone = MutableStateFlow(false)

    /** The reads sent after login, while they're going; they stop with the connection. */
    @Volatile private var connectReads: Job? = null

    /** Guards [owner], [session] and the timers in [waiting], so a disconnect can't cross a read that's being set up. */
    private val lock = Any()

    /**
     * The login this connection's reads and answers belong to: the first one seen after a
     * disconnect. Anything for another login is dropped.
     */
    private var owner: LinkOwner? = null

    /**
     * Parent of everything sent for one connection (the reads at connect, page-opened reads, the
     * probe and the give-up timers): a disconnect cancels it, so nothing carries over to the next
     * connection or to another band.
     */
    @Volatile private var session = SupervisorJob(scope.coroutineContext[Job])

    /** One login, and the parent its reads, retries and timers run under, captured together. */
    private class Link(val owner: LinkOwner, val parent: Job)

    /** The login that's up now, for a read and everything it leads to; null when none is. */
    private fun link(): Link? {
        val now = connection.owner ?: return null
        return synchronized(lock) { bind(now) }
    }

    /** [now] with this connection's parent, or null when this connection belongs to another login. Call holding [lock]. */
    private fun bind(now: LinkOwner): Link? {
        if (owner == null) owner = now
        return if (owner == now) Link(now, session) else null
    }

    /** [link] is still the login that's up, and its connection hasn't been torn down. Call holding [lock]. */
    private fun live(link: Link): Boolean = link.parent.isActive && owner == link.owner && connection.owner == link.owner

    /**
     * Settings to hide: not answered this session, and either refused (now or in an earlier
     * session) or silent now without ever having answered. A setting the band answered before
     * stays shown through a silent session; some models don't have every setting and ignore
     * those reads. [ASK_FIRST] settings stay hidden until this band has answered them once.
     */
    val unsupported: StateFlow<Set<SettingKind>> = combine(_values, refused, silent, support.known) { values, no, quiet, known ->
        SettingKind.entries.filter { k ->
            val memory = known[BandSupport.setting(k)]
            when {
                k in values -> false
                k in ASK_FIRST -> k in no || memory != true
                else -> k in no || memory == false || (k in quiet && memory != true)
            }
        }.toSet()
    }.stateIn(scope, SharingStarted.Eagerly, emptySet())

    /**
     * Reads every setting, one at a time. Sent in one burst after login, the band answered the
     * first request per service and silently dropped the next (2/44 then 2/24, 17/0 then 17/8).
     * [ASK_FIRST] settings are left out until this band has answered them once.
     */
    fun refreshAll(then: () -> Unit = {}) {
        val link = link() ?: return
        connectReads?.cancel()
        connectReads = scope.launch(link.parent) {
            SettingKind.entries.filter { it !in ASK_FIRST || answeredBefore(it) }.forEach {
                if (!connection.isReady || !synchronized(lock) { live(link) }) return@launch
                refresh(it, link)
                delay(READ_SPACING_MS)
            }
            connectReadsDone.value = true
            then()
        }
    }

    /** Waits (at most [CONNECT_READS_WAIT_MS]) until the setting reads sent at connect are done. */
    suspend fun awaitConnectReads() {
        withTimeoutOrNull(CONNECT_READS_WAIT_MS) { connectReadsDone.first { it } }
    }

    /**
     * The user opened a page with [kinds] on it. An [ASK_FIRST] setting this band hasn't answered
     * yet (or refused, or ignored, in an earlier session) gets one read now, after the reads sent
     * at connect. Settings the band already answered were read at connect, so they aren't asked again here.
     */
    fun askOnOpen(kinds: Collection<SettingKind>) {
        val first = kinds.filter { it in ASK_FIRST }
        if (first.isEmpty() || !connection.isReady) return
        val link = link() ?: return
        scope.launch(link.parent) {
            withTimeoutOrNull(CONNECT_READS_WAIT_MS) { connectReadsDone.first { it } }
            first.forEach { kind ->
                if (!connection.isReady) return@launch
                if (kind in _values.value || waiting.containsKey(kind) || answeredBefore(kind)) return@forEach
                val never = support.never(BandSupport.setting(kind))
                synchronized(lock) {
                    if (!live(link)) return@launch
                    if (never) refused.update { it + kind } else refused.update { it - kind }
                    if (!never) silent.update { it - kind }
                }
                if (never) return@forEach
                LogBook.i("Asking the band for ${kind.name.lowercase()} (first read on this band, page opened)")
                // One try only: a band that ignores it stays hidden until the page is opened again.
                read(kind, attempt = MAX_ATTEMPTS, link = link)
                delay(READ_SPACING_MS)
            }
        }
    }

    private fun answeredBefore(kind: SettingKind) = support.known.value[BandSupport.setting(kind)] == true

    /** "Try again" from the screen: forget the earlier silence and ask once more. */
    fun retry(kind: SettingKind) {
        silent.update { it - kind }
        refresh(kind)
    }

    /**
     * A setting this band refused before gets one try per session, so it can come back if a firmware
     * update adds it. An [ASK_FIRST] setting is read here only once the band has answered it ([askOnOpen]).
     */
    fun refresh(kind: SettingKind) = refresh(kind, link())

    private fun refresh(kind: SettingKind, link: Link?) {
        if (kind in ASK_FIRST && kind !in _values.value && !answeredBefore(kind)) return
        read(kind, attempt = if (support.known.value[BandSupport.setting(kind)] == false) MAX_ATTEMPTS else 1, link = link)
    }

    /**
     * Developer probe: reads [kinds] again one at a time, even ones the capability word rules out,
     * so the log shows each answer (a value, a status code, or silence). Reads only.
     */
    fun probe(kinds: List<SettingKind>) {
        if (!connection.isReady) return
        val link = link() ?: return
        scope.launch(link.parent) {
            kinds.forEach { kind ->
                if (!connection.isReady || !synchronized(lock) { live(link) }) return@launch LogBook.i("Probe stopped: not connected")
                LogBook.i("Probe: reading ${kind.name.lowercase()}")
                synchronized(lock) {
                    refused.update { it - kind }
                    silent.update { it - kind }
                }
                read(kind, attempt = 1, probing = true, link = link)
                delay(PROBE_SPACING_MS)
            }
            LogBook.i(
                "Probe done: answered ${kinds.filter { it in _values.value }.joinToString { it.name.lowercase() }.ifEmpty { "none" }}; " +
                    "refused ${kinds.filter { it in refused.value }.joinToString { it.name.lowercase() }.ifEmpty { "none" }}; " +
                    "no answer ${kinds.filter { it in silent.value }.joinToString { it.name.lowercase() }.ifEmpty { "none" }}",
            )
        }
    }

    /**
     * Reads [kind] on [link]'s login. The send, the give-up timer, the retry and what the timer
     * decides all belong to that one login: once it has ended, none of them reach the next one.
     */
    private fun read(kind: SettingKind, attempt: Int, probing: Boolean = false, link: Link? = link()) {
        if (link == null) return
        // Not on this model, or its capability bit is clear (spec-band-settings-extra.md §8).
        if (!probing && support.never(BandSupport.setting(kind))) {
            synchronized(lock) { if (live(link)) refused.update { it + kind } }
            return
        }
        val label = "read ${kind.name.lowercase()}" + if (attempt > 1) " (retry)" else ""
        if (!connection.send(DeviceSettings.request(kind), label, to = link.owner)) return
        // A re-read after a write keeps the value on screen meanwhile; its timer undoes a write the band doesn't confirm.
        synchronized(lock) { arm(kind, attempt, probing, link) }
    }

    /**
     * Starts [kind]'s give-up timer for [link], replacing an earlier one; nothing once that login
     * has ended. Call holding [lock].
     */
    private fun arm(kind: SettingKind, attempt: Int, probing: Boolean, link: Link) {
        if (!live(link)) return
        val timer = scope.launch(link.parent, start = CoroutineStart.LAZY) {
            delay(READ_TIMEOUT_MS)
            val again = synchronized(lock) {
                // Answered, replaced by a newer read, or the connection ended meanwhile.
                if (!waiting.remove(kind, coroutineContext.job) || !live(link)) return@launch
                if (kind in _values.value) return@launch rollBack(kind, "no answer to the read-back")
                if (attempt < MAX_ATTEMPTS) return@synchronized true
                LogBook.i("No answer for ${kind.name.lowercase()} after $attempt tries")
                silent.update { it + kind }
                // Never answered on this band: hide it from the start next time (one read per session still checks).
                if (support.known.value[BandSupport.setting(kind)] != true) support.record(BandSupport.setting(kind), offered = false, link.owner)
                false
            }
            if (again) read(kind, attempt + 1, probing, link)
        }
        waiting.put(kind, timer)?.cancel()
        timer.start()
    }

    fun onDisconnected() = synchronized(lock) {
        session.cancel()
        session = SupervisorJob(scope.coroutineContext[Job])
        owner = null
        connectReads = null
        waiting.values.forEach { it.cancel() }
        waiting.clear()
        confirmed.clear()
        connectReadsDone.value = false
        _values.value = emptyMap()
        refused.value = emptySet()
        silent.value = emptySet()
    }

    /**
     * Writes [raw] (the band's bytes with changes patched in) and shows it right away. Until the
     * band confirms it (its read-back), a refusal or no answer puts back what it last reported.
     */
    fun write(kind: SettingKind, raw: ByteArray): Boolean {
        val link = link() ?: return false
        if (!connection.send(DeviceSettings.write(kind, raw), "write ${kind.name.lowercase()}", to = link.owner)) return false
        synchronized(lock) {
            if (!live(link)) return@synchronized
            _values.update { it + (kind to raw) }
            arm(kind, MAX_ATTEMPTS, probing = false, link)
        }
        return true
    }

    /** Puts back what the band last reported for [kind], or nothing if it never did. Call holding [lock]. */
    private fun rollBack(kind: SettingKind, why: String) {
        val shown = _values.value[kind] ?: return
        val last = confirmed[kind]
        if (last != null && last.contentEquals(shown)) return
        LogBook.i("Band didn't confirm ${kind.name.lowercase()} ($why); showing what it last reported")
        _values.update { if (last == null) it - kind else it + (kind to last) }
    }

    /**
     * Erases the band, pairing included (spec-band-settings-extra.md §4). Returns false when not connected.
     */
    fun eraseAndUnpair(): Boolean = connection.send(DeviceSettings.eraseAndUnpair(), "erase and unpair")

    /** Sends the chosen language (phone by default, or app when [matchAppLanguage] is true); returns the code sent, or null when not connected. */
    fun matchBandLanguage(matchAppLanguage: Boolean = false): String? {
        val code = bandLanguageCode(matchAppLanguage)
        return code.takeIf { connection.send(DeviceSettings.language(code), "language $code") }
    }

    /**
     * The shape the band expects: lowercase language and country, e.g. `en_in`. Older models take
     * the old codes for Indonesian and Hebrew ([BandLanguage]).
     */
    fun bandLanguageCode(matchAppLanguage: Boolean = false): String {
        val locale = localeForBand(matchAppLanguage)
        return BandLanguage.code(locale.language, locale.country, support.legacyLanguageCodes)
    }

    /** [from]: the login the event came in on; a reply from one that has ended is dropped. */
    fun onBand(event: Incoming, from: LinkOwner): Unit = synchronized(lock) {
        // Checked under the lock a disconnect takes, so a late reply can't land after the clean-up.
        if (connection.owner != from) return
        val link = bind(from) ?: return
        when (event) {
            is Incoming.Setting -> {
                // Only keep bytes the screens can read; a malformed setting would crash them.
                waiting.remove(event.kind)?.cancel()
                if (!readable(event.kind, event.raw)) {
                    LogBook.w("Band sent an unreadable ${event.kind.name.lowercase()} setting")
                    return rollBack(event.kind, "unreadable read-back")
                }
                if (event.kind in ASK_FIRST && !answeredBefore(event.kind)) LogBook.i("Band answered ${event.kind.name.lowercase()} for the first time")
                confirmed[event.kind] = event.raw
                _values.update { it + (event.kind to event.raw) }
                refused.update { it - event.kind }
                silent.update { it - event.kind }
                support.record(BandSupport.setting(event.kind), offered = true, from)
            }
            is Incoming.Ack -> {
                val get = SettingKind.forSet(event.type, event.subtype)
                if (get != null) {
                    if (event.status != null && event.status != 0) {
                        LogBook.w("Band refused ${get.name.lowercase()} (status ${event.status})")
                        rollBack(get, "write refused")
                    }
                    // Read back what the band actually kept.
                    refresh(get, link)
                    return
                }
                SettingKind.forGet(event.type, event.subtype)?.let { kind ->
                    if (event.status == 1) {
                        if (kind in ASK_FIRST) LogBook.i("Band refused ${kind.name.lowercase()}")
                        waiting.remove(kind)?.cancel()
                        // Not supported after all: what was on screen (read earlier, or just written) goes too.
                        confirmed.remove(kind)
                        _values.update { it - kind }
                        refused.update { it + kind }
                        support.record(BandSupport.setting(kind), offered = false, from)
                    } else if (event.status != null && event.status != 0) {
                        rollBack(kind, "read answered with status ${event.status}")
                    }
                }
            }
            // Changed on the band (2/42). Only kept once the band has answered the read: the push alone doesn't show the setting.
            is Incoming.WearingMode -> if (SettingKind.WEAR_MODE in _values.value) {
                val raw = WearMode(event.mode).toRaw()
                confirmed[SettingKind.WEAR_MODE] = raw
                _values.update { it + (SettingKind.WEAR_MODE to raw) }
            }
            else -> Unit
        }
    }

    companion object {
        private const val READ_TIMEOUT_MS = 5_000L
        private const val READ_SPACING_MS = 400L
        private const val MAX_ATTEMPTS = 2
        private const val PROBE_SPACING_MS = 12_000L
        private const val CONNECT_READS_WAIT_MS = 30_000L

        /**
         * Settings whose read has not been tried on a test band yet. They are never read
         * automatically on a band that hasn't answered them; the first read waits for the user
         * to open their page, and every step is logged.
         */
        val ASK_FIRST: Set<SettingKind> = setOf(SettingKind.WEAR_MODE, SettingKind.VITALITY_REMINDER, SettingKind.SCREEN_ON_NOTIFICATIONS)
    }

    private fun readable(kind: SettingKind, raw: ByteArray): Boolean = runCatching {
        when (kind) {
            SettingKind.HEART_RATE -> HeartRateSettings.read(raw)
            SettingKind.SPO2 -> SpO2Settings.read(raw)
            SettingKind.STRESS -> StressSettings.read(raw)
            SettingKind.STANDING -> StandingSettings.read(raw)
            SettingKind.RAISE_TO_WAKE -> RaiseToWakeSettings.read(raw)
            SettingKind.SLEEP_MODE -> SleepModeSettings.read(raw)
            SettingKind.GOAL_ALERT -> GoalAlertSettings.read(raw)
            SettingKind.OFF_WRIST_LOCK -> OffWristLock.read(raw)
            SettingKind.ALWAYS_ON_DISPLAY -> AodSettings.read(raw)
            SettingKind.APP_MENU -> BandMenu.read(raw)
            SettingKind.WORKOUT_LIST -> WorkoutList.read(raw)
            SettingKind.NIGHT_MODE -> NightModeSettings.read(raw)
            SettingKind.WEAR_MODE -> checkNotNull(WearMode.read(raw))
            SettingKind.VITALITY_REMINDER -> VitalityReminders.read(raw)
            SettingKind.SCREEN_ON_NOTIFICATIONS -> ScreenOnForNotifications.read(raw)
        }
    }.isSuccess

    fun report(): List<String> = listOf(
        "Settings read: ${_values.value.keys.joinToString { it.name.lowercase() }.ifEmpty { "none" }}; " +
            "refused: ${refused.value.joinToString { it.name.lowercase() }.ifEmpty { "none" }}; " +
            "no answer: ${silent.value.joinToString { it.name.lowercase() }.ifEmpty { "none" }}; " +
            "hidden: ${unsupported.value.joinToString { it.name.lowercase() }.ifEmpty { "none" }}",
    )
}
