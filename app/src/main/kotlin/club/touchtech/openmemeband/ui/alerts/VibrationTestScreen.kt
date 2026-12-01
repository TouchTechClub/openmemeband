package club.touchtech.openmemeband.ui.alerts

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.TryResult
import club.touchtech.openmemeband.features.VibrationPreset
import club.touchtech.openmemeband.features.VibrationStatus
import club.touchtech.openmemeband.protocol.features.VibrationSettings
import club.touchtech.openmemeband.ui.components.BandState
import club.touchtech.openmemeband.ui.components.BandStateRow
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.setup.SetupViewModel
import club.touchtech.openmemeband.ui.theme.Omb

class VibrationTestViewModel(application: Application) : AndroidViewModel(application) {
    private val probe = application.features.vibration
    val status = probe.status
    val tries = probe.tries
    val link = application.bandManager.link

    fun refresh(force: Boolean = false) = probe.refresh(force)
    fun tryPreset(preset: VibrationPreset) = probe.tryPreset(preset)
}

/** Shows the band's per-alert-type vibration and plays test patterns (2/59), storing nothing on the band. */
@Composable
fun VibrationTestScreen() {
    val vm: VibrationTestViewModel = viewModel()
    val setup: SetupViewModel = viewModel()
    val status by vm.status.collectAsStateWithLifecycle()
    val tries by vm.tries.collectAsStateWithLifecycle()
    val link by vm.link.collectAsStateWithLifecycle()
    val connected = link is LinkState.Connected
    val navigator = nav
    // Normally read after login; read here if that hasn't happened yet on this connection.
    LaunchedEffect(connected) { if (connected) vm.refresh() }

    PushedScreen(stringResource(R.string.vib_title), onBack = { navigator.back() }) {
        item { Footnote(stringResource(R.string.vib_intro)) }

        item {
            val s = status
            if (connected && s is VibrationStatus.Known) {
                Reported(s.settings)
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionTitle(stringResource(R.string.vib_reported))
                    StateBox {
                        when {
                            !connected -> BandStateRow(
                                BandState.CONNECT_FIRST,
                                stringResource(R.string.alerts_state_connect),
                                stringResource(R.string.vib_connect_sub),
                                stringResource(R.string.conn_connect),
                            ) { setup.connect() }
                            s is VibrationStatus.Refused -> BandStateRow(
                                BandState.NOT_OFFERED,
                                stringResource(R.string.alerts_state_not_offered),
                                stringResource(R.string.vib_refused_sub, s.status?.toString() ?: "–"),
                                null,
                            ) {}
                            s == VibrationStatus.Silent -> BandStateRow(
                                BandState.DIDNT_ANSWER,
                                stringResource(R.string.alerts_state_no_answer),
                                stringResource(R.string.alerts_state_no_answer_sub),
                                stringResource(R.string.conn_retry),
                            ) { vm.refresh(force = true) }
                            else -> BandStateRow(BandState.LOADING, stringResource(R.string.alerts_state_reading), stringResource(R.string.vib_reading_sub), null) {}
                        }
                    }
                }
            }
        }

        item {
            SectionBlock(stringResource(R.string.vib_presets)) {
                VibrationPreset.entries.forEach { preset ->
                    row {
                        val (title, sub) = presetText(preset)
                        ListRow(
                            title = title,
                            subtitle = when (val t = tries[preset]) {
                                null -> sub
                                TryResult.Waiting -> stringResource(R.string.vib_result_waiting, sub)
                                TryResult.NoAnswer -> stringResource(R.string.vib_result_silent, sub)
                                is TryResult.Answered -> stringResource(R.string.vib_result_code, sub, codes(t))
                            },
                            trailing = {
                                PillButton(stringResource(R.string.vib_try), { vm.tryPreset(preset) }, style = PillStyle.TONAL, enabled = connected)
                            },
                        )
                    }
                }
            }
        }

        item { Footnote(stringResource(R.string.vib_with_notification_hint)) }

    }
}

@Composable
private fun Reported(settings: VibrationSettings) {
    val names = settings.patterns.associate { it.id to it.name }
    SectionBlock(stringResource(R.string.vib_reported)) {
        if (settings.assignments.isEmpty()) row { ListRow(title = stringResource(R.string.vib_none)) }
        settings.assignments.forEach { a ->
            row { ListRow(title = typeName(a.eventType), subtitle = patternName(a.patternId, names[a.patternId])) }
        }
        row {
            ListRow(
                title = stringResource(R.string.vib_stored),
                subtitle = stringResource(
                    R.string.vib_stored_sub,
                    settings.patterns.size,
                    settings.maxPatterns?.toString() ?: stringResource(R.string.vib_max_unknown),
                    settings.builtInIds.size,
                    settings.customIds.size,
                ),
            )
        }
    }
}

@Composable
private fun StateBox(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth().clip(OmbShapes.group).background(Omb.colors.surfaceContainer).padding(16.dp)) { content() }
}

private fun codes(t: TryResult.Answered): String =
    listOfNotNull(t.status?.toString(), t.ack?.let { "ack $it" }).joinToString(", ").ifEmpty { "–" }

@Composable
private fun presetText(preset: VibrationPreset): Pair<String, String> = when (preset) {
    VibrationPreset.SHORT_TICK -> stringResource(R.string.vib_preset_short) to stringResource(R.string.vib_preset_short_sub)
    VibrationPreset.DOUBLE -> stringResource(R.string.vib_preset_double) to stringResource(R.string.vib_preset_double_sub)
    VibrationPreset.LONG -> stringResource(R.string.vib_preset_long) to stringResource(R.string.vib_preset_long_sub)
    VibrationPreset.SOS -> stringResource(R.string.vib_preset_sos) to stringResource(R.string.vib_preset_sos_sub)
}

/** Event type names from spec-vibration.md §3; anything else by number. */
@Composable
private fun typeName(type: Int): String = when (type) {
    1 -> stringResource(R.string.vib_type_1)
    2 -> stringResource(R.string.vib_type_2)
    3 -> stringResource(R.string.vib_type_3)
    4 -> stringResource(R.string.vib_type_4)
    5 -> stringResource(R.string.vib_type_5)
    6 -> stringResource(R.string.vib_type_6)
    7 -> stringResource(R.string.vib_type_7)
    8 -> stringResource(R.string.vib_type_8)
    else -> stringResource(R.string.vib_type_n, type)
}

/** The band's own name for the pattern, else the Band 10 built-in name from the spec, else its number. */
@Composable
private fun patternName(id: Int, bandName: String?): String {
    if (id == 0) return stringResource(R.string.vib_pattern_default)
    val name = bandName?.takeIf { it.isNotBlank() } ?: when (id) {
        250 -> stringResource(R.string.vib_builtin_250)
        251 -> stringResource(R.string.vib_builtin_251)
        252 -> stringResource(R.string.vib_builtin_252)
        253 -> stringResource(R.string.vib_builtin_253)
        254 -> stringResource(R.string.vib_builtin_254)
        255 -> stringResource(R.string.vib_builtin_255)
        else -> null
    }
    return if (name != null) stringResource(R.string.vib_pattern_named, name, id) else stringResource(R.string.vib_pattern_n, id)
}
