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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.diagnostics.LogExport
import club.touchtech.openmemeband.health.SportCodes
import club.touchtech.openmemeband.health.WorkoutProbe
import club.touchtech.openmemeband.protocol.activity.LiveWorkout
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.OmbSwitch
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.setup.SetupViewModel
import club.touchtech.openmemeband.ui.theme.Omb
import kotlinx.coroutines.launch

/** Diagnostics & developer: share logs, the band message inspector, and temporary protocol probes. */
@Composable
internal fun DeveloperPage(setup: SetupViewModel = viewModel()) {
    val navigator = nav
    val setupState by setup.state.collectAsStateWithLifecycle()

    PushedScreen(stringResource(R.string.settings_developer_hub_title), onBack = { navigator.back() }) {
        settingsSection(R.string.settings_dev_section_troubleshooting) {
            row { ShareLogsRow() }
        }

        settingsSection(R.string.settings_dev_section_protocol) {
            row {
                val n = setupState.inbox.size
                SettingsNavRow(
                    stringResource(R.string.inspector_title),
                    if (n == 0) stringResource(R.string.settings_inspector_sub) else pluralStringResource(R.plurals.settings_inspector_count, n, n),
                    icon = R.drawable.ic_tune,
                    iconContainer = Omb.colors.sunContainer,
                    iconContent = Omb.colors.onSunContainer,
                ) { navigator.push(Route.SettingsSub(SettingsPage.INSPECTOR)) }
            }
            row {
                SettingsNavRow(
                    stringResource(R.string.settings_probe_workout_title),
                    stringResource(R.string.settings_probe_workout_sub),
                    icon = R.drawable.ic_nav_workouts,
                    iconContainer = Omb.colors.mintContainer,
                    iconContent = Omb.colors.onMintContainer,
                ) { navigator.push(Route.SettingsSub(SettingsPage.WORKOUT_PROBE)) }
            }
        }
    }
}

@Composable
private fun ShareLogsRow() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    SettingsNavRow(
        stringResource(R.string.share_logs),
        stringResource(R.string.settings_share_logs_sub),
        icon = R.drawable.ic_ios_share,
        iconContainer = Omb.colors.primaryContainer,
        iconContent = Omb.colors.onPrimaryContainer,
        enabled = !busy,
    ) {
        busy = true
        scope.launch {
            runCatching { LogExport.share(context) }.onFailure { LogBook.w("Log export failed", it) }
            busy = false
        }
    }
}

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

/** Temporary Band 10 probe for phone-initiated workout control (8/29, 8/30, 8/26, 8/49, 8/111). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WorkoutProbePage(health: HealthViewModel = viewModel()) {
    val navigator = nav
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val probe = health.workoutProbe
    val state by probe.state.collectAsStateWithLifecycle()
    val connected = bandConnected()

    var sportText by rememberSaveable { mutableStateOf("1") }
    var sharing by remember { mutableStateOf(false) }
    val sportCode = sportText.toIntOrNull()
    val sportName = sportCode?.let { SportCodes.byCode(it)?.name ?: "Custom ($it)" }
    val mono = Omb.text.meta.copy(fontFamily = FontFamily.Monospace)

    PushedScreen(stringResource(R.string.settings_probe_workout_title), onBack = { navigator.back() }) {
        item {
            Footnote(
                if (connected) {
                    "Connected. Every command and reply is mirrored to the app log (prefix WorkoutProbe:)."
                } else {
                    "Not connected to the band. Connect first to send commands."
                },
            )
        }

        item {
            SettingsCard("Status & active query (8/29)") {
                val active = state.activeStatus
                val statusText = when {
                    active == null -> "No 8/29 response yet"
                    !active.active -> "Idle (sport=0, ver=${active.version}, standalone=${active.standalone}, appLaunched=${active.appLaunched})"
                    else -> "Active: sport=${active.sport} (${SportCodes.byCode(active.sport)?.name ?: "?"}) · " +
                        "dur=${active.durationSec}s · paused=${active.paused} · standalone=${active.standalone} · " +
                        "appLaunched=${active.appLaunched} · ver=${active.version}"
                }
                Text(statusText, style = mono, color = Omb.colors.text)

                val stats = state.lastStats
                Text(
                    "8/50 watch stats: #${state.statsCount} · hr=${stats?.heartRate ?: "-"} · " +
                        "kcal=${stats?.calories ?: "-"} · steps=${stats?.steps ?: "-"} · dist=${stats?.distanceM ?: "-"} m",
                    style = mono,
                    color = Omb.colors.textSecondary,
                )
                Text(
                    "8/49 phone stats sent: #${state.phoneStatsCount} (${if (state.phoneStatsRunning) "ticking 1 Hz" else "stopped"})",
                    style = mono,
                    color = Omb.colors.textSecondary,
                )
                state.lastControlResponse?.let { r ->
                    Text(
                        "Last 8/${r.subtype} reply: code=${r.code} (${LiveWorkout.codeName(r.code)}), files=${r.fileIds.size}, ver=${r.selectedVersion}, wear=${r.wearMode}",
                        style = mono,
                        color = Omb.colors.textSecondary,
                    )
                }

                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton("Query 8/29", { probe.queryStatus() }, enabled = connected)
                    PillButton("Sync files", { probe.triggerSync() }, style = PillStyle.TONAL, enabled = connected)
                    PillButton(
                        if (sharing) "Sharing…" else "Share logs",
                        {
                            sharing = true
                            scope.launch {
                                runCatching { LogExport.share(context) }.onFailure { LogBook.w("Log export failed", it) }
                                sharing = false
                            }
                        },
                        style = PillStyle.TONAL,
                        enabled = !sharing,
                    )
                }
            }
        }

        item {
            SettingsCard("Sport control (8/30 · 8/26 · 8/49 · 8/111)") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    WorkoutProbe.PRESET_SPORTS.forEach { code ->
                        val selected = sportCode == code
                        val label = "$code ${SportCodes.byCode(code)?.name ?: ""}".trim()
                        PillButton(
                            label,
                            { sportText = code.toString() },
                            style = if (selected) PillStyle.FILLED else PillStyle.TONAL,
                        )
                    }
                }

                OutlinedTextField(
                    value = sportText,
                    onValueChange = { sportText = it.filter(Char::isDigit).take(5) },
                    label = { Text("Sport code${sportName?.let { " — $it" }.orEmpty()}") },
                    singleLine = true,
                    shape = OmbShapes.small,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("Send 8/49 phone stats (1 Hz)", style = Omb.text.rowTitle, color = Omb.colors.text)
                        Text(
                            "Ticks duration and echoes band HR/kcal/steps/dist while running",
                            style = Omb.text.meta,
                            color = Omb.colors.textSecondary,
                        )
                    }
                    OmbSwitch(checked = state.sendPhoneStats, onChange = probe::setSendPhoneStats)
                }

                val canSend = connected && sportCode != null
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton("Pre-check 8/30", { sportCode?.let(probe::preCheck) }, style = PillStyle.TONAL, enabled = canSend)
                    PillButton("Start (0)", { sportCode?.let(probe::startWorkout) }, enabled = canSend)
                    PillButton("Pause (1)", { sportCode?.let(probe::pauseWorkout) }, style = PillStyle.TONAL, enabled = canSend)
                    PillButton("Resume (2)", { sportCode?.let(probe::resumeWorkout) }, style = PillStyle.TONAL, enabled = canSend)
                    PillButton("Finish (1→3)", { sportCode?.let(probe::finishWorkout) }, enabled = canSend)
                    PillButton("Raw Finish (3)", { sportCode?.let(probe::finishWorkoutRaw) }, style = PillStyle.TEXT, enabled = canSend)
                }

                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton("Sec. display ON (8/111)", { sportCode?.let { probe.secondaryDisplay(true, it) } }, style = PillStyle.TONAL, enabled = canSend)
                    PillButton("Sec. display OFF (8/111)", { sportCode?.let { probe.secondaryDisplay(false, it) } }, style = PillStyle.TEXT, enabled = canSend)
                }
            }
        }

        item {
            SettingsCard("Read-only 8/30 sport sweep") {
                BodyNote("Sends 8/30 pre-check across sports ${WorkoutProbe.SWEEP_SPORTS.joinToString(", ")} without starting a workout.")
                PillButton(
                    if (state.sweeping) "Sweeping…" else "Run 8/30 sweep",
                    { probe.sweepPreCheck() },
                    style = PillStyle.TONAL,
                    enabled = connected && !state.sweeping,
                )
            }
        }

        item {
            SettingsCard("Probe log (${state.log.size})") {
                if (state.log.isEmpty()) {
                    BodyNote("No events yet.")
                } else {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        PillButton("Clear", probe::clearLog, style = PillStyle.TEXT)
                    }
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(OmbShapes.inner)
                            .background(Omb.colors.surface)
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        state.log.forEach { line ->
                            Text(line, style = mono, color = Omb.colors.text)
                        }
                    }
                }
            }
        }
    }
}
