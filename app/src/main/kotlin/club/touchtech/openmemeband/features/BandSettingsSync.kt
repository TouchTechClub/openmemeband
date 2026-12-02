package club.touchtech.openmemeband.features

import club.touchtech.openmemeband.data.BandConnection
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.AodSettings
import club.touchtech.openmemeband.protocol.features.BandCapabilities
import club.touchtech.openmemeband.protocol.features.BandMenu
import club.touchtech.openmemeband.protocol.features.DeviceSettings
import club.touchtech.openmemeband.protocol.features.GoalAlertSettings
import club.touchtech.openmemeband.protocol.features.HeartRateSettings
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.NightModeSettings
import club.touchtech.openmemeband.protocol.features.OffWristLock
import club.touchtech.openmemeband.protocol.features.RaiseToWakeSettings
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.protocol.features.SleepModeSettings
import club.touchtech.openmemeband.protocol.features.SpO2Settings
import club.touchtech.openmemeband.protocol.features.StandingSettings
import club.touchtech.openmemeband.protocol.features.StressSettings
import club.touchtech.openmemeband.protocol.features.WorkoutList
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Health monitoring, raise to wake and sleep mode, as the band reports them. Values are the raw
 * bytes the band sent; the UI reads them with the typed views and writes back patched copies.
 * What the band answers is remembered per band in [support], so settings it doesn't offer stay
 * hidden from the start of the next session.
 */
class BandSettingsSync(
    private val connection: BandConnection,
    private val scope: CoroutineScope,
    private val support: BandSupport,
    private val capabilities: () -> BandCapabilities?,
) {
    private val _values = MutableStateFlow<Map<SettingKind, ByteArray>>(emptyMap())
    val values: StateFlow<Map<SettingKind, ByteArray>> = _values.asStateFlow()

    /** Refused this session (status 1, or the capability word says the band has no such thing). */
    private val refused = MutableStateFlow<Set<SettingKind>>(emptySet())

    /** Never answered this session, after every try. */
    private val silent = MutableStateFlow<Set<SettingKind>>(emptySet())

    /** Settings that went unanswered this session (shown with "Try again" when the band answered them before). */
    val noAnswer: StateFlow<Set<SettingKind>> = silent.asStateFlow()

    /** Reads still waiting for an answer, each with its give-up timer. */
    private val waiting = ConcurrentHashMap<SettingKind, Job>()

    /**
     * Settings to hide: not answered this session, and either refused (now or in an earlier
     * session) or silent now without ever having answered. A setting the band answered before
     * stays shown through a silent session; some models don't have every setting and ignore
     * those reads.
     */
    val unsupported: StateFlow<Set<SettingKind>> = combine(_values, refused, silent, support.known) { values, no, quiet, known ->
        SettingKind.entries.filter { k ->
            val memory = known[BandSupport.setting(k)]
            k !in values && (k in no || memory == false || (k in quiet && memory != true))
        }.toSet()
    }.stateIn(scope, SharingStarted.Eagerly, emptySet())

    /**
     * Reads every setting, one at a time. Sent in one burst after login, the band answered the
     * first request per service and silently dropped the next (2/44 then 2/24, 17/0 then 17/8).
     */
    fun refreshAll(then: () -> Unit = {}) {
        scope.launch {
            SettingKind.entries.forEach {
                refresh(it)
                delay(READ_SPACING_MS)
            }
            then()
        }
    }

    /** "Try again" from the screen: forget the earlier silence and ask once more. */
    fun retry(kind: SettingKind) {
        silent.update { it - kind }
        refresh(kind)
    }

    /** A setting this band refused before gets one try per session, so it can come back if a firmware update adds it. */
    fun refresh(kind: SettingKind) = read(kind, attempt = if (support.known.value[BandSupport.setting(kind)] == false) MAX_ATTEMPTS else 1)

    /**
     * Developer probe: reads [kinds] again one at a time, even ones the capability word rules out,
     * so the log shows each answer (a value, a status code, or silence). Reads only.
     */
    fun probe(kinds: List<SettingKind>) {
        scope.launch {
            kinds.forEach { kind ->
                LogBook.i("Probe: reading ${kind.name.lowercase()}")
                refused.update { it - kind }
                silent.update { it - kind }
                read(kind, attempt = 1, probing = true)
                delay(PROBE_SPACING_MS)
            }
            LogBook.i(
                "Probe done: answered ${kinds.filter { it in _values.value }.joinToString { it.name.lowercase() }.ifEmpty { "none" }}; " +
                    "refused ${kinds.filter { it in refused.value }.joinToString { it.name.lowercase() }.ifEmpty { "none" }}; " +
                    "no answer ${kinds.filter { it in silent.value }.joinToString { it.name.lowercase() }.ifEmpty { "none" }}",
            )
        }
    }

    private fun read(kind: SettingKind, attempt: Int, probing: Boolean = false) {
        if (!probing && support.never(BandSupport.setting(kind))) {
            refused.update { it + kind }
            return
        }
        if (!probing && kind == SettingKind.ALWAYS_ON_DISPLAY && capabilities()?.alwaysOnDisplay == false) {
            // Always-on display needs this bit (spec-display-layout.md §1).
            if (kind !in refused.value) LogBook.i("No always-on display bit in the band's capabilities; not reading it")
            refused.update { it + kind }
            return
        }
        if (!connection.send(DeviceSettings.request(kind), "read ${kind.name.lowercase()}" + if (attempt > 1) " (retry)" else "")) return
        if (kind in _values.value) return // a re-read after a write; the old value stays on screen meanwhile
        waiting.put(
            kind,
            scope.launch {
                delay(READ_TIMEOUT_MS)
                if (kind in _values.value) return@launch
                if (attempt < MAX_ATTEMPTS) {
                    waiting.remove(kind)
                    read(kind, attempt + 1, probing)
                    return@launch
                }
                waiting.remove(kind)
                LogBook.i("No answer for ${kind.name.lowercase()} after $attempt tries")
                silent.update { it + kind }
                // Never answered on this band: hide it from the start next time (one read per session still checks).
                if (support.known.value[BandSupport.setting(kind)] != true) support.record(BandSupport.setting(kind), offered = false)
            },
        )?.cancel()
    }

    fun onDisconnected() {
        waiting.values.forEach { it.cancel() }
        waiting.clear()
        _values.value = emptyMap()
        refused.value = emptySet()
        silent.value = emptySet()
    }

    /** Writes [raw] (the band's bytes with changes patched in) and shows it right away. */
    fun write(kind: SettingKind, raw: ByteArray): Boolean {
        val ok = connection.send(DeviceSettings.write(kind, raw), "write ${kind.name.lowercase()}")
        if (ok) _values.update { it + (kind to raw) }
        return ok
    }

    /**
     * Erases the band, pairing included (spec-band-settings-extra.md §4). Returns false when not connected.
     */
    fun eraseAndUnpair(): Boolean = connection.send(DeviceSettings.eraseAndUnpair(), "erase and unpair")

    /** Sends the phone's language; returns the code sent, or null when not connected. */
    fun matchPhoneLanguage(): String? {
        val code = phoneLanguage()
        return code.takeIf { connection.send(DeviceSettings.language(code), "language $code") }
    }

    /** The shape the band expects: lowercase language and country, e.g. `en_in`. */
    fun phoneLanguage(): String {
        val locale = Locale.getDefault()
        return listOf(locale.language, locale.country).filter { it.isNotEmpty() }.joinToString("_").lowercase(Locale.ROOT)
    }

    fun onBand(event: Incoming) {
        when (event) {
            is Incoming.Setting -> {
                // Only keep bytes the screens can read; a malformed setting would crash them.
                waiting.remove(event.kind)?.cancel()
                if (!readable(event.kind, event.raw)) return LogBook.w("Band sent an unreadable ${event.kind.name.lowercase()} setting")
                _values.update { it + (event.kind to event.raw) }
                refused.update { it - event.kind }
                silent.update { it - event.kind }
                support.record(BandSupport.setting(event.kind), offered = true)
            }
            is Incoming.Ack -> {
                val get = SettingKind.forSet(event.type, event.subtype)
                if (get != null) {
                    if (event.status != null && event.status != 0) LogBook.w("Band refused ${get.name.lowercase()} (status ${event.status})")
                    // Read back what the band actually kept.
                    refresh(get)
                    return
                }
                SettingKind.forGet(event.type, event.subtype)?.let { kind ->
                    if (event.status == 1) {
                        waiting.remove(kind)?.cancel()
                        refused.update { it + kind }
                        support.record(BandSupport.setting(kind), offered = false)
                    }
                }
            }
            else -> Unit
        }
    }

    private companion object {
        const val READ_TIMEOUT_MS = 5_000L
        const val READ_SPACING_MS = 400L
        const val MAX_ATTEMPTS = 2
        const val PROBE_SPACING_MS = 12_000L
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
        }
    }.isSuccess

    fun report(): List<String> = listOf(
        "Settings read: ${_values.value.keys.joinToString { it.name.lowercase() }.ifEmpty { "none" }}; " +
            "refused: ${refused.value.joinToString { it.name.lowercase() }.ifEmpty { "none" }}; " +
            "no answer: ${silent.value.joinToString { it.name.lowercase() }.ifEmpty { "none" }}; " +
            "hidden: ${unsupported.value.joinToString { it.name.lowercase() }.ifEmpty { "none" }}",
    )
}
