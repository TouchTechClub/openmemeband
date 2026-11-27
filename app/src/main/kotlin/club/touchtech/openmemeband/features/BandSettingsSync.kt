package club.touchtech.openmemeband.features

import club.touchtech.openmemeband.data.BandConnection
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.AodSettings
import club.touchtech.openmemeband.protocol.features.AppLayoutSettings
import club.touchtech.openmemeband.protocol.features.BandMenu
import club.touchtech.openmemeband.protocol.features.DeviceSettings
import club.touchtech.openmemeband.protocol.features.WorkoutList
import club.touchtech.openmemeband.protocol.features.GoalAlertSettings
import club.touchtech.openmemeband.protocol.features.OffWristLock
import club.touchtech.openmemeband.protocol.features.HeartRateSettings
import club.touchtech.openmemeband.protocol.features.RaiseToWakeSettings
import club.touchtech.openmemeband.protocol.features.SleepModeSettings
import club.touchtech.openmemeband.protocol.features.SpO2Settings
import club.touchtech.openmemeband.protocol.features.StandingSettings
import club.touchtech.openmemeband.protocol.features.StressSettings
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.SettingKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Health monitoring, raise to wake and sleep mode, as the band reports them. Values are the raw
 * bytes the band sent; the UI reads them with the typed views and writes back patched copies.
 */
class BandSettingsSync(private val connection: BandConnection, private val scope: CoroutineScope) {
    private val _values = MutableStateFlow<Map<SettingKind, ByteArray>>(emptyMap())
    val values: StateFlow<Map<SettingKind, ByteArray>> = _values.asStateFlow()

    private val _unsupported = MutableStateFlow<Set<SettingKind>>(emptySet())

    /** Reads still waiting for an answer, each with its give-up timer. */
    private val waiting = ConcurrentHashMap<SettingKind, Job>()

    /** Settings the band refused or never answered (the band ignores some reads). */
    val unsupported: StateFlow<Set<SettingKind>> = _unsupported.asStateFlow()

    /**
     * Reads every setting, one at a time. Sent in one burst after login, the band answered the
     * first request per service and silently dropped the next (2/44 then 2/24, 17/0 then 17/8).
     */
    fun refreshAll() {
        scope.launch {
            SettingKind.entries.forEach {
                refresh(it)
                delay(READ_SPACING_MS)
            }
        }
    }

    /** "Try again" from the screen: forget the earlier silence and ask once more. */
    fun retry(kind: SettingKind) {
        _unsupported.update { it - kind }
        refresh(kind)
    }

    fun refresh(kind: SettingKind) = read(kind, attempt = 1)

    private fun read(kind: SettingKind, attempt: Int) {
        if (!connection.send(DeviceSettings.request(kind), "read ${kind.name.lowercase()}" + if (attempt > 1) " (retry)" else "")) return
        if (kind in _values.value) return // a re-read after a write; the old value stays on screen meanwhile
        waiting.put(
            kind,
            scope.launch {
                delay(READ_TIMEOUT_MS)
                if (kind in _values.value) return@launch
                if (attempt < MAX_ATTEMPTS) {
                    waiting.remove(kind)
                    read(kind, attempt + 1)
                    return@launch
                }
                waiting.remove(kind)
                LogBook.i("No answer for ${kind.name.lowercase()} after $attempt tries; treating it as not offered")
                _unsupported.update { it + kind }
            },
        )?.cancel()
    }

    fun onDisconnected() {
        waiting.values.forEach { it.cancel() }
        waiting.clear()
        _values.value = emptyMap()
        _unsupported.value = emptySet()
    }

    /** Writes [raw] (the band's bytes with changes patched in) and shows it right away. */
    fun write(kind: SettingKind, raw: ByteArray): Boolean {
        val ok = connection.send(DeviceSettings.write(kind, raw), "write ${kind.name.lowercase()}")
        if (ok) _values.update { it + (kind to raw) }
        return ok
    }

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
                _unsupported.update { it - event.kind }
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
                        _unsupported.update { it + kind }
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
            SettingKind.APP_LAYOUT -> AppLayoutSettings.read(raw)
            SettingKind.APP_MENU -> BandMenu.read(raw)
            SettingKind.WORKOUT_LIST -> WorkoutList.read(raw)
        }
    }.isSuccess

    fun report(): List<String> = listOf(
        "Settings read: ${_values.value.keys.joinToString { it.name.lowercase() }.ifEmpty { "none" }}; " +
            "unsupported: ${_unsupported.value.joinToString { it.name.lowercase() }.ifEmpty { "none" }}",
    )
}
