package club.touchtech.openmemeband.features

import club.touchtech.openmemeband.data.BandConnection
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.DeviceSettings
import club.touchtech.openmemeband.protocol.features.HeartRateSettings
import club.touchtech.openmemeband.protocol.features.RaiseToWakeSettings
import club.touchtech.openmemeband.protocol.features.SleepModeSettings
import club.touchtech.openmemeband.protocol.features.SpO2Settings
import club.touchtech.openmemeband.protocol.features.StandingSettings
import club.touchtech.openmemeband.protocol.features.StressSettings
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.SettingKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale

/**
 * Health monitoring, raise to wake and sleep mode, as the band reports them. Values are the raw
 * bytes the band sent; the UI reads them with the typed views and writes back patched copies.
 */
class BandSettingsSync(private val connection: BandConnection) {
    private val _values = MutableStateFlow<Map<SettingKind, ByteArray>>(emptyMap())
    val values: StateFlow<Map<SettingKind, ByteArray>> = _values.asStateFlow()

    private val _unsupported = MutableStateFlow<Set<SettingKind>>(emptySet())

    /** Settings the band answered with "not supported". */
    val unsupported: StateFlow<Set<SettingKind>> = _unsupported.asStateFlow()

    fun refreshAll() = SettingKind.entries.forEach(::refresh)

    fun refresh(kind: SettingKind) {
        connection.send(DeviceSettings.request(kind), "read ${kind.name.lowercase()}")
    }

    fun onDisconnected() {
        _values.value = emptyMap()
    }

    /** Writes [raw] (the band's bytes with changes patched in) and shows it right away. */
    fun write(kind: SettingKind, raw: ByteArray): Boolean {
        val ok = connection.send(DeviceSettings.write(kind, raw), "write ${kind.name.lowercase()}")
        if (ok) _values.update { it + (kind to raw) }
        return ok
    }

    fun matchPhoneLanguage(): Boolean {
        val locale = Locale.getDefault()
        val code = listOf(locale.language, locale.country).filter { it.isNotEmpty() }.joinToString("_").lowercase(Locale.ROOT)
        return connection.send(DeviceSettings.language(code), "language $code")
    }

    fun onBand(event: Incoming) {
        when (event) {
            is Incoming.Setting -> {
                // Only keep bytes the screens can read; a malformed setting would crash them.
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
                    if (event.status == 1) _unsupported.update { it + kind }
                }
            }
            else -> Unit
        }
    }

    private fun readable(kind: SettingKind, raw: ByteArray): Boolean = runCatching {
        when (kind) {
            SettingKind.HEART_RATE -> HeartRateSettings.read(raw)
            SettingKind.SPO2 -> SpO2Settings.read(raw)
            SettingKind.STRESS -> StressSettings.read(raw)
            SettingKind.STANDING -> StandingSettings.read(raw)
            SettingKind.RAISE_TO_WAKE -> RaiseToWakeSettings.read(raw)
            SettingKind.SLEEP_MODE -> SleepModeSettings.read(raw)
        }
    }.isSuccess

    fun report(): List<String> = listOf(
        "Settings read: ${_values.value.keys.joinToString { it.name.lowercase() }.ifEmpty { "none" }}; " +
            "unsupported: ${_unsupported.value.joinToString { it.name.lowercase() }.ifEmpty { "none" }}",
    )
}
