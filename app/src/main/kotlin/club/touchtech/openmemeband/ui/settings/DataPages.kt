package club.touchtech.openmemeband.ui.settings

import android.content.Intent
import android.net.Uri
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.HealthConnectClient
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.HealthConnectExport
import club.touchtech.openmemeband.ui.components.BandState
import club.touchtech.openmemeband.ui.components.BandStateRow
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PermissionSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb
import java.text.NumberFormat

/** A card on the container colour with a title, as the sub-pages use. */
@Composable
internal fun SettingsCard(title: String?, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(Omb.colors.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (title != null) Text(title, style = Omb.text.cardTitle, color = Omb.colors.text)
        content()
    }
}

@Composable
internal fun BodyNote(text: String, error: Boolean = false) {
    Text(text, style = Omb.text.rowSub, color = if (error) Omb.colors.error else Omb.colors.textSecondary)
}

/** "Last export 4 min ago", or that nothing went out yet. */
@Composable
internal fun lastExportLine(lastMillis: Long?): String =
    if (lastMillis == null) {
        stringResource(R.string.settings_hc_never)
    } else {
        stringResource(
            R.string.settings_hc_last,
            DateUtils.getRelativeTimeSpanString(lastMillis, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString(),
        )
    }

// ------------------------------------------------------------------ Health Connect

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HealthConnectPage(health: HealthViewModel = viewModel()) {
    val navigator = nav
    val context = LocalContext.current
    val status by health.healthConnect.collectAsStateWithLifecycle()
    val tick = rememberSettingsResumeTick()
    val enabled by health.healthConnectEnabledFlow.collectAsStateWithLifecycle()
    val availability = remember(tick) { health.healthConnectAvailability() }
    val granted by produceState(emptySet<String>(), tick, status, availability) {
        value = if (availability == HealthConnectExport.Availability.AVAILABLE) runCatching { health.healthConnectGranted() }.getOrDefault(emptySet()) else emptySet()
    }
    var asking by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(HealthConnectExport.permissionContract()) { result ->
        if (result.isNotEmpty()) health.setHealthConnect(true)
    }
    val all = HealthConnectExport.PERMISSIONS.size

    PushedScreen(stringResource(R.string.h_hc_title), onBack = { navigator.back() }) {
        if (availability != HealthConnectExport.Availability.AVAILABLE) {
            item {
                SettingsCard(null) {
                    BandStateRow(
                        BandState.NOT_OFFERED,
                        stringResource(R.string.h_hc_missing),
                        null,
                        if (HealthConnectExport.builtIn) null else stringResource(R.string.h_hc_get),
                    ) {
                        context.openSafely(
                            Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=com.google.android.apps.healthdata")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                }
            }
            return@PushedScreen
        }
        settingsSection(R.string.settings_hc_section_sync) {
            row {
                SettingsSwitchRow(
                    stringResource(R.string.h_hc_switch),
                    stringResource(R.string.h_hc_switch_sub),
                    checked = enabled && granted.isNotEmpty(),
                    icon = R.drawable.ic_sync,
                    iconContainer = Omb.colors.mintContainer,
                    iconContent = Omb.colors.onMintContainer,
                ) { on ->
                    if (on && granted.isEmpty()) {
                        asking = true
                    } else {
                        health.setHealthConnect(on)
                    }
                }
            }
        }
        settingsSection(R.string.settings_hc_section_permissions) {
            if (granted.size < all) {
                row {
                    SettingsNavRow(
                        stringResource(R.string.settings_hc_kinds),
                        stringResource(R.string.settings_hc_kinds_sub, granted.size, all),
                        icon = R.drawable.ic_shield_check,
                        iconContainer = if (granted.isEmpty()) Omb.colors.sunContainer else Omb.colors.primaryContainer,
                        iconContent = if (granted.isEmpty()) Omb.colors.onSunContainer else Omb.colors.onPrimaryContainer,
                    ) { asking = true }
                }
                row {
                    SettingsNavRow(
                        stringResource(R.string.h_hc_open),
                        stringResource(R.string.settings_hc_open_sub),
                        icon = R.drawable.ic_open_in_new,
                    ) { context.openSafely(Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS)) }
                }
            } else {
                row {
                    SettingsNavRow(
                        stringResource(R.string.h_hc_open),
                        stringResource(R.string.settings_hc_kinds_sub, granted.size, all),
                        icon = R.drawable.ic_open_in_new,
                        iconContainer = Omb.colors.mintContainer,
                        iconContent = Omb.colors.onMintContainer,
                    ) { context.openSafely(Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS)) }
                }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionTitle(stringResource(R.string.settings_hc_section_export))
                SettingsCard(null) {
                    Text(lastExportLine(status.lastExportMillis), style = Omb.text.rowTitle, color = Omb.colors.text)
                    status.lastResult?.let { BodyNote(it.text(LocalContext.current)) }
                    if (granted.isNotEmpty() && granted.size < all) BodyNote(stringResource(R.string.h_hc_partial, granted.size, all))
                    if (status.running) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Omb.colors.primary, trackColor = Omb.colors.surface)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        PillButton(stringResource(R.string.h_hc_export), { health.exportNow() }, enabled = granted.isNotEmpty() && !status.running)
                        PillButton(
                            stringResource(R.string.h_hc_export_all),
                            { health.exportAllHistory() },
                            style = PillStyle.TONAL,
                            enabled = granted.isNotEmpty() && !status.running,
                        )
                    }
                    BodyNote(stringResource(R.string.h_hc_export_all_note))
                }
            }
        }
    }
    if (asking) {
        PermissionSheet(
            healthConnectPermissionSpec(),
            onAllow = {
                asking = false
                launcher.launch(HealthConnectExport.PERMISSIONS)
            },
            onDismiss = { asking = false },
        )
    }
}

// ------------------------------------------------------------------ Data & backups hub

/** Settings → Data & backups: what's on the phone, backups, and moving data in and out. */
@Composable
internal fun DataBackupsPage(health: HealthViewModel = viewModel()) {
    val navigator = nav
    val counts by produceState<Map<String, Int>?>(null) { value = health.summaryCounts() }
    val importState by health.importState.collectAsStateWithLifecycle()
    PushedScreen(stringResource(R.string.settings_data_hub_title), onBack = { navigator.back() }) {
        settingsSection(R.string.settings_data_section_phone) {
            row {
                SettingsNavRow(
                    stringResource(R.string.h_data_title),
                    counts?.let { stringResource(R.string.settings_data_summary, it["raw_files"] ?: 0, it["sleep"] ?: 0, it["workouts"] ?: 0) },
                    icon = R.drawable.ic_history,
                    iconContainer = Omb.colors.primaryContainer,
                    iconContent = Omb.colors.onPrimaryContainer,
                ) { navigator.push(Route.SettingsSub(SettingsPage.SYNCED_DATA)) }
            }
        }
        settingsSection(R.string.settings_data_section_backup) {
            row { BackupRow() }
            row { RestoreRow() }
        }
        settingsSection(R.string.settings_data_section_transfer) {
            row {
                SettingsNavRow(
                    stringResource(R.string.h_data_csv),
                    stringResource(R.string.settings_csv_sub),
                    icon = R.drawable.ic_ios_share,
                    iconContainer = Omb.colors.primaryContainer,
                    iconContent = Omb.colors.onPrimaryContainer,
                ) { health.shareCsv() }
            }
            row {
                SettingsNavRow(
                    stringResource(R.string.h_import_title),
                    if (importState.running) importState.step ?: stringResource(R.string.settings_import_running) else stringResource(R.string.settings_import_sub),
                    icon = R.drawable.ic_upload_file,
                    iconContainer = Omb.colors.primaryContainer,
                    iconContent = Omb.colors.onPrimaryContainer,
                ) { navigator.push(Route.SettingsSub(SettingsPage.IMPORT_MI_FITNESS)) }
            }
        }
    }
}

// ------------------------------------------------------------------ Synced data

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SyncedDataPage(health: HealthViewModel = viewModel()) {
    val navigator = nav
    val counts by produceState<Map<String, Int>?>(null) { value = health.syncedDataCounts() }
    PushedScreen(stringResource(R.string.h_data_title), onBack = { navigator.back() }) {
        item {
            SettingsCard(null) {
                val c = counts
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CountTile(c?.get("raw_files"), stringResource(R.string.settings_data_files), Modifier.weight(1f))
                    CountTile(c?.get("minutes"), stringResource(R.string.settings_data_minutes), Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CountTile(c?.get("sleep"), stringResource(R.string.settings_data_sleeps), Modifier.weight(1f))
                    CountTile(c?.get("workouts"), stringResource(R.string.settings_data_workouts), Modifier.weight(1f))
                }
                BodyNote(stringResource(R.string.h_data_body))
            }
        }
        item {
            SettingsCard(stringResource(R.string.h_data_csv)) {
                BodyNote(stringResource(R.string.h_data_csv_note))
                PillButton(stringResource(R.string.h_data_csv), health::shareCsv)
            }
        }
        item {
            SettingsCard(stringResource(R.string.settings_data_files_title)) {
                BodyNote(stringResource(R.string.settings_data_files_body))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton(stringResource(R.string.h_data_reparse), health::reparse, style = PillStyle.TONAL)
                    PillButton(stringResource(R.string.h_data_share), health::shareRawFiles, style = PillStyle.TONAL)
                }
            }
        }
    }
}

@Composable
private fun CountTile(value: Int?, label: String, modifier: Modifier) {
    val locale = LocalConfiguration.current.locales[0]
    Column(modifier.clip(OmbShapes.inner).background(Omb.colors.surface).padding(14.dp)) {
        Text(value?.let { NumberFormat.getIntegerInstance(locale).format(it) } ?: "–", style = Omb.text.figureM, color = Omb.colors.text)
        Text(label, style = Omb.text.meta, color = Omb.colors.textSecondary)
    }
}

// ------------------------------------------------------------------ Mi Fitness import

@Composable
internal fun ImportMiFitnessPage(health: HealthViewModel = viewModel()) {
    val navigator = nav
    val state by health.importState.collectAsStateWithLifecycle()
    var picked by remember { mutableStateOf<List<Uri>>(emptyList()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> picked = uris }
    PushedScreen(stringResource(R.string.h_import_title), onBack = { navigator.back() }) {
        item {
            SettingsCard(null) {
                Text(stringResource(R.string.settings_import_lead), style = Omb.text.cardTitle, color = Omb.colors.text)
                BodyNote(stringResource(R.string.h_import_body))
            }
        }
        item {
            SettingsCard(null) {
                if (state.running) {
                    Text(state.step ?: stringResource(R.string.settings_import_running), style = Omb.text.rowTitle, color = Omb.colors.text)
                    LinearProgressIndicator(Modifier.fillMaxWidth(), color = Omb.colors.primary, trackColor = Omb.colors.surface)
                    BodyNote(stringResource(R.string.h_import_progress, state.records))
                } else {
                    state.result?.let { Text(it, style = Omb.text.rowTitle, color = Omb.colors.text) }
                    state.error?.let { BodyNote(it, error = true) }
                    PillButton(
                        stringResource(R.string.h_import_choose),
                        {
                            launcher.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream", "text/csv", "text/comma-separated-values"))
                        },
                        large = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
        item { Footnote(stringResource(R.string.settings_import_privacy)) }
    }
    if (picked.isNotEmpty()) {
        ImportPasswordSheet(
            onStart = { password ->
                health.importMiFitness(picked, password)
                picked = emptyList()
            },
            onDismiss = { picked = emptyList() },
        )
    }
}

/** The export's password: used for this one import, never stored or logged. */
@Composable
private fun ImportPasswordSheet(onStart: (CharArray) -> Unit, onDismiss: () -> Unit) {
    // Plain remember, not rememberSaveable: the password must not end up in saved state.
    val password = remember { TextFieldState() }
    OmbSheet(onDismiss = { password.clearText(); onDismiss() }) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.h_import_password_title), style = Omb.text.sheetTitle, color = Omb.colors.text)
            Text(stringResource(R.string.h_import_password_body), style = Omb.text.body, color = Omb.colors.textSecondary)
        }
        OutlinedSecureTextField(
            state = password,
            label = { Text(stringResource(R.string.h_import_password)) },
            textObfuscationMode = TextObfuscationMode.Hidden,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
            shape = OmbShapes.small,
            modifier = Modifier.fillMaxWidth(),
        )
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(stringResource(R.string.h_import_start), {
                val chars = password.text.toString().toCharArray()
                password.clearText()
                onStart(chars)
            }, Modifier.fillMaxWidth(), large = true)
            PillButton(stringResource(R.string.cancel), { password.clearText(); onDismiss() }, Modifier.fillMaxWidth(), style = PillStyle.TEXT)
        }
    }
}
