package club.touchtech.openmemeband.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import club.touchtech.openmemeband.features.FileJob
import club.touchtech.openmemeband.ui.band.FacesAppsViewModel
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.setup.SetupViewModel
import club.touchtech.openmemeband.ui.theme.Omb
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** Diagnostics & developer: share logs, the device report, the band message inspector and experimental settings. */
@Composable
internal fun DeveloperPage(setup: SetupViewModel = viewModel(), features: FeaturesViewModel = viewModel(), files: FacesAppsViewModel = viewModel()) {
    val navigator = nav
    val setupState by setup.state.collectAsStateWithLifecycle()
    val settings by features.settings.collectAsStateWithLifecycle()

    PushedScreen(stringResource(R.string.settings_developer_hub_title), onBack = { navigator.back() }) {
        settingsSection(R.string.settings_dev_section_troubleshooting) {
            row { ShareLogsRow() }
            row {
                SettingsNavRow(
                    stringResource(R.string.device_report_title),
                    stringResource(R.string.device_report_sub),
                    icon = R.drawable.ic_phone_android,
                    iconContainer = Omb.colors.mintContainer,
                    iconContent = Omb.colors.onMintContainer,
                ) { navigator.push(Route.SettingsSub(SettingsPage.DEVICE_REPORT)) }
            }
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
        }

        settingsSection(R.string.settings_dev_section_experimental) {
            row {
                SettingsSwitchRow(
                    stringResource(R.string.settings_resumable_uploads),
                    stringResource(R.string.settings_resumable_uploads_sub),
                    checked = settings.resumableUploads,
                    icon = R.drawable.ic_upload_file,
                    iconContainer = Omb.colors.roseContainer,
                    iconContent = Omb.colors.onRoseContainer,
                ) { on -> features.update { it.copy(resumableUploads = on) } }
            }
        }
        item { ResumeTestCard(files) }
    }
}

/** One tap: reinstall a bundled band app, stopping halfway, and report whether the band resumed. */
@Composable
private fun ResumeTestCard(files: FacesAppsViewModel) {
    val here = Route.SettingsSub(SettingsPage.DEVELOPER)
    val job by files.job.collectAsStateWithLifecycle()
    val jobFrom by files.jobFrom.collectAsStateWithLifecycle()
    val unavailable by files.bandAppsUnavailable.collectAsStateWithLifecycle()
    val app by files.resumeTestApp.collectAsStateWithLifecycle()
    val connected = bandConnected()
    SettingsCard(stringResource(R.string.settings_resume_test)) {
        val test = app
        when {
            unavailable -> BodyNote(stringResource(R.string.settings_resume_test_unavailable))
            test == null -> BodyNote(stringResource(R.string.settings_resume_test_none))
            else -> {
                BodyNote(stringResource(R.string.settings_resume_test_sub, test.manifest.name))
                PillButton(
                    stringResource(R.string.settings_resume_test_run),
                    { files.testResume(test, here) },
                    style = PillStyle.TONAL,
                    enabled = connected && job !is FileJob.Working,
                )
                if (!connected) BodyNote(stringResource(R.string.inspector_not_connected), error = true)
            }
        }
        if (jobFrom == here) {
            when (val j = job) {
                is FileJob.Working -> BodyNote(j.progress?.let { stringResource(R.string.band_step_percent, j.step, (it * 100).roundToInt()) } ?: j.step)
                is FileJob.Done -> BodyNote(j.message)
                is FileJob.Failed -> BodyNote(j.message, error = true)
                FileJob.Idle -> Unit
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
