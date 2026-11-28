package club.touchtech.openmemeband.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.BandAppLink
import club.touchtech.openmemeband.ui.components.BandCard
import club.touchtech.openmemeband.ui.components.BandState
import club.touchtech.openmemeband.ui.components.BandStateRow
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.setup.SetupViewModel
import club.touchtech.openmemeband.ui.theme.Omb

/** Unhandled band messages, decoded field by field, and a request sender. */
@Composable
internal fun InspectorPage(setup: SetupViewModel = viewModel(), features: FeaturesViewModel = viewModel()) {
    val navigator = nav
    val state by setup.state.collectAsStateWithLifecycle()
    var probing by remember { mutableStateOf<Boolean?>(null) }
    var type by rememberSaveable { mutableStateOf("") }
    var subtype by rememberSaveable { mutableStateOf("") }
    var notConnected by remember { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }
    val mono = Omb.text.rowSub.copy(fontFamily = FontFamily.Monospace)

    PushedScreen(stringResource(R.string.inspector_title), onBack = { navigator.back() }) {
        item { Footnote(stringResource(R.string.inspector_hint)) }
        item {
            SettingsCard(stringResource(R.string.settings_inspector_send)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = type,
                        onValueChange = { type = it.filter(Char::isDigit).take(3) },
                        label = { Text(stringResource(R.string.inspector_type)) },
                        singleLine = true,
                        shape = OmbShapes.small,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = subtype,
                        onValueChange = { subtype = it.filter(Char::isDigit).take(3) },
                        label = { Text(stringResource(R.string.inspector_subtype)) },
                        singleLine = true,
                        shape = OmbShapes.small,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton(
                        stringResource(R.string.inspector_send),
                        { notConnected = !setup.sendRequest(type.toInt(), subtype.toInt()) },
                        enabled = type.isNotEmpty() && subtype.isNotEmpty(),
                    )
                    if (state.inbox.isNotEmpty()) PillButton(stringResource(R.string.inspector_clear), setup::clearInbox, style = PillStyle.TEXT)
                }
                if (notConnected) BodyNote(stringResource(R.string.inspector_not_connected), error = true)
            }
        }
        item {
            // Read-only: asks for always-on display, raise to wake and sleep mode again and logs the answer codes.
            SettingsCard(stringResource(R.string.settings_probe_display)) {
                BodyNote(stringResource(R.string.settings_probe_display_sub))
                PillButton(stringResource(R.string.settings_probe_display_run), { probing = features.probeDisplay() }, style = PillStyle.TONAL)
                when (probing) {
                    true -> BodyNote(stringResource(R.string.settings_probe_display_started))
                    false -> BodyNote(stringResource(R.string.inspector_not_connected), error = true)
                    null -> Unit
                }
            }
        }
        item {
            SettingsCard(stringResource(R.string.settings_inspector_received, state.inbox.size)) {
                if (state.inbox.isEmpty()) BodyNote(stringResource(R.string.inspector_empty))
                state.inbox.forEach { cmd ->
                    val id = "${cmd.time}/${cmd.type}/${cmd.subtype}/${cmd.dump.hashCode()}"
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(OmbShapes.inner)
                            .background(Omb.colors.surface)
                            .clickable { expanded = if (expanded == id) null else id }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        Text("${cmd.time}  ${cmd.type}/${cmd.subtype}", style = mono, color = Omb.colors.text)
                        if (expanded == id) Text(cmd.dump, style = Omb.text.meta.copy(fontFamily = FontFamily.Monospace), color = Omb.colors.textSecondary)
                    }
                }
            }
        }
    }
}

/** Talks to the OMB Probe app on the band. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ProbePage(features: FeaturesViewModel = viewModel()) {
    val navigator = nav
    val connected = bandConnected()
    val apps by features.bandApps.collectAsStateWithLifecycle()
    val lines by features.probeLines.collectAsStateWithLifecycle()
    val running by features.probeRunning.collectAsStateWithLifecycle()
    val mono = Omb.text.meta.copy(fontFamily = FontFamily.Monospace)
    PushedScreen(stringResource(R.string.probe_title), onBack = { navigator.back() }) {
        item {
            BandCard(stringResource(R.string.settings_probe_app), where = stringResource(if (running) R.string.settings_probe_running else R.string.settings_probe_not_running)) {
                when {
                    !connected -> ConnectFirstRow()
                    apps?.none { it.packageName == BandAppLink.PROBE } != false ->
                        BandStateRow(BandState.NOT_OFFERED, stringResource(R.string.settings_probe_missing), stringResource(R.string.settings_probe_missing_sub), null) {}
                    else -> {
                        if (running) Text(stringResource(R.string.probe_running), style = Omb.text.rowSub, color = Omb.colors.primary)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            PillButton(stringResource(R.string.probe_open), { features.openProbe() })
                            PillButton(stringResource(R.string.probe_send), { features.sendProbeTest() }, style = PillStyle.TONAL)
                            PillButton(stringResource(R.string.probe_end), { features.endProbe() }, style = PillStyle.TEXT)
                        }
                    }
                }
            }
        }
        item {
            SettingsCard(stringResource(R.string.settings_probe_messages)) {
                if (lines.isEmpty()) BodyNote(stringResource(R.string.probe_none))
                lines.forEach { line ->
                    Text(
                        "${line.time}  ${line.text}",
                        style = mono,
                        color = if (line.fromBand) Omb.colors.text else Omb.colors.textSecondary,
                    )
                }
                if (lines.isNotEmpty()) PillButton(stringResource(R.string.probe_clear), { features.clearProbe() }, style = PillStyle.TEXT)
            }
        }
        item { Footnote(stringResource(R.string.probe_note)) }
    }
}
