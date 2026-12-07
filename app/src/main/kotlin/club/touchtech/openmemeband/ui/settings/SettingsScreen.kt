package club.touchtech.openmemeband.ui.settings

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.communityStore
import club.touchtech.openmemeband.data.CompanionLink
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.diagnostics.LogExport
import club.touchtech.openmemeband.features.DailyGoal
import club.touchtech.openmemeband.features.GoalKind
import club.touchtech.openmemeband.features.ThemeMode
import club.touchtech.openmemeband.health.HealthConnectExport
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.protocol.features.SleepModeSettings
import club.touchtech.openmemeband.protocol.features.StandingSettings
import club.touchtech.openmemeband.service.BandService
import club.touchtech.openmemeband.ui.LocalSnackbar
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.PermissionSheet
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.RowGroupScope
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.setup.SetupViewModel
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.DailyGoalsSheet
import club.touchtech.openmemeband.ui.today.TodayViewModel
import club.touchtech.openmemeband.ui.update.UpdateStatusRow
import club.touchtech.openmemeband.update.UpdateChannel
import club.touchtech.openmemeband.update.UpdateState
import club.touchtech.openmemeband.updater
import kotlinx.coroutines.launch

/** Settings: theme, goals and profile, band health settings, Health Connect, data, connection, developer. */
@Composable
fun SettingsScreen(
    features: FeaturesViewModel = viewModel(),
    health: HealthViewModel = viewModel(),
    setup: SetupViewModel = viewModel(),
    settingsVm: SettingsViewModel = viewModel(),
) {
    val navigator = nav
    val updater = LocalContext.current.updater
    val store = LocalContext.current.communityStore
    val s by features.settings.collectAsStateWithLifecycle()
    val setupState by setup.state.collectAsStateWithLifecycle()
    val unsupported by features.unsupportedSettings.collectAsStateWithLifecycle()
    var schedule by remember { mutableStateOf<ScheduleSheet?>(null) }
    var editGoals by remember { mutableStateOf(false) }

    PushedScreen(stringResource(R.string.settings_title), onBack = { navigator.back() }) {
        item { ThemeCard(s.themeMode) { mode -> features.update { it.copy(themeMode = mode) } } }

        section(R.string.settings_section_goals) {
            row {
                SettingsNavRow(stringResource(R.string.settings_daily_goals), dailyGoalsSummary(s.dailyGoals)) {
                    editGoals = true
                }
            }
            row { SettingsNavRow(stringResource(R.string.settings_profile), profileSummary(s.profile)) { navigator.push(Route.SettingsSub(SettingsPage.PROFILE)) } }
        }

        section(R.string.settings_section_band_health) {
            row { BandSummaryRow(R.string.set_hr_title, SettingKind.HEART_RATE, features, SettingsPage.HEART_RATE) { heartRateSummary(it) } }
            row { BandSummaryRow(R.string.set_sleep_tracking_title, SettingKind.HEART_RATE, features, SettingsPage.SLEEP_TRACKING) { sleepTrackingSummary(it) } }
            row { BandSummaryRow(R.string.set_spo2_title, SettingKind.SPO2, features, SettingsPage.BLOOD_OXYGEN) { spo2Summary(it) } }
            row { BandSummaryRow(R.string.set_stress_title, SettingKind.STRESS, features, SettingsPage.STRESS) { stressSummary(it) } }
            row { StandingRow(features) { schedule = ScheduleSheet.STANDING } }
            // The Band 10 ignores the sleep-mode read, so the row hides once the band stays silent.
            if (SettingKind.SLEEP_MODE !in unsupported) row { SleepModeRow(features) { schedule = ScheduleSheet.SLEEP_MODE } }
        }

        section(R.string.h_hc_title) {
            row { HealthConnectRow(health) }
            row {
                val status by health.healthConnect.collectAsStateWithLifecycle()
                SettingsNavRow(stringResource(R.string.settings_hc_export_row), lastExportLine(status.lastExportMillis)) {
                    navigator.push(Route.SettingsSub(SettingsPage.HEALTH_CONNECT))
                }
            }
            row { PhoneGpsRow(health) }
        }

        section(R.string.settings_section_data) {
            row {
                val counts by produceState<Map<String, Int>?>(null) { value = health.counts() }
                val c = counts
                SettingsNavRow(
                    stringResource(R.string.h_data_title),
                    c?.let { stringResource(R.string.settings_data_summary, it["raw_files"] ?: 0, it["sleep"] ?: 0, it["workouts"] ?: 0) },
                ) { navigator.push(Route.SettingsSub(SettingsPage.SYNCED_DATA)) }
            }
            row { SettingsNavRow(stringResource(R.string.h_data_csv), stringResource(R.string.settings_csv_sub)) { health.shareCsv() } }
            row { BackupRow() }
            row { RestoreRow() }
            row {
                val importState by health.importState.collectAsStateWithLifecycle()
                SettingsNavRow(
                    stringResource(R.string.h_import_title),
                    if (importState.running) importState.step ?: stringResource(R.string.settings_import_running) else stringResource(R.string.settings_import_sub),
                ) { navigator.push(Route.SettingsSub(SettingsPage.IMPORT_MI_FITNESS)) }
            }
        }

        section(R.string.settings_section_connection) {
            row {
                val band = setupState.band
                val key = setupState.savedKey
                val sub = when {
                    band == null -> stringResource(R.string.settings_band_none)
                    key == null -> stringResource(R.string.settings_band_no_key, band.name ?: stringResource(R.string.band_unnamed))
                    else -> stringResource(R.string.settings_band_key, band.name ?: stringResource(R.string.band_unnamed), key.toHex().takeLast(4))
                }
                SettingsNavRow(stringResource(R.string.settings_band_and_key), sub) { navigator.push(Route.Setup) }
            }
            row { CompanionRow(setupState.band?.address) }
            row { HideNotificationRow() }
            row { ShareLogsRow() }
        }

        section(R.string.store_settings_section) {
            row {
                val on by store.enabled.collectAsStateWithLifecycle()
                SettingsSwitchRow(stringResource(R.string.store_settings_title), stringResource(R.string.store_settings_sub), on) { store.setEnabled(it) }
            }
        }

        if (updater.enabled) {
            section(R.string.upd_section) {
                row { UpdateStatusRow() }
                row {
                    val channel by updater.channel.collectAsStateWithLifecycle()
                    val state by updater.state.collectAsStateWithLifecycle()
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        ChoiceLabel(stringResource(R.string.upd_channel))
                        ChoicePills(
                            listOf(UpdateChannel.STABLE to stringResource(R.string.upd_channel_stable), UpdateChannel.NIGHTLY to stringResource(R.string.upd_channel_nightly)),
                            selected = channel,
                            // No switching mid-download or mid-install.
                            enabled = state !is UpdateState.Downloading && state !is UpdateState.Installing,
                        ) { updater.setChannel(it) }
                        Footnote(stringResource(if (channel == UpdateChannel.NIGHTLY) R.string.upd_note_nightly else R.string.upd_note_stable))
                    }
                }
                row {
                    val auto by updater.autoCheck.collectAsStateWithLifecycle()
                    SettingsSwitchRow(stringResource(R.string.upd_auto_title), stringResource(R.string.upd_auto_sub), auto) { updater.setAutoCheck(it) }
                }
            }
            item { Footnote(stringResource(R.string.upd_note_switch)) }
        }

        section(R.string.settings_section_developer) {
            row {
                val n = setupState.inbox.size
                SettingsNavRow(
                    stringResource(R.string.inspector_title),
                    if (n == 0) stringResource(R.string.settings_inspector_sub) else pluralStringResource(R.plurals.settings_inspector_count, n, n),
                ) { navigator.push(Route.SettingsSub(SettingsPage.INSPECTOR)) }
            }
        }

        item {
            Text(
                stringResource(R.string.settings_footer, settingsVm.appVersion),
                style = Omb.text.meta.copy(fontWeight = Omb.text.rowSub.fontWeight),
                color = Omb.colors.textSecondary,
                modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            )
        }
    }

    schedule?.let { which -> ScheduleTimesSheet(which, features) { schedule = null } }
    if (editGoals) DailyGoalsSheet(viewModel<TodayViewModel>()) { editGoals = false }
}

/** A titled group: eyebrow, then the rounded rows, 8 dp apart as in the design. */
private fun androidx.compose.foundation.lazy.LazyListScope.section(title: Int, build: RowGroupScope.() -> Unit) {
    item {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionTitle(stringResource(title))
            RowGroup(build = build)
        }
    }
}

// ------------------------------------------------------------------ Theme

@Composable
private fun ThemeCard(selected: ThemeMode, onSelect: (ThemeMode) -> Unit) {
    val c = Omb.colors
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(32.dp)).background(c.primaryContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.settings_theme), style = Omb.text.tileLabel, color = c.onPrimaryContainer, modifier = Modifier.padding(horizontal = 4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemeOption(R.drawable.ic_light_mode, stringResource(R.string.settings_theme_light), selected == ThemeMode.LIGHT, Modifier.weight(1f)) { onSelect(ThemeMode.LIGHT) }
            ThemeOption(R.drawable.ic_dark_mode, stringResource(R.string.settings_theme_dark), selected == ThemeMode.DARK, Modifier.weight(1f)) { onSelect(ThemeMode.DARK) }
            ThemeOption(R.drawable.ic_brightness_auto, stringResource(R.string.settings_theme_system), selected == ThemeMode.SYSTEM, Modifier.weight(1f)) { onSelect(ThemeMode.SYSTEM) }
        }
    }
}

@Composable
private fun ThemeOption(@DrawableRes icon: Int, label: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = Omb.colors
    // Unselected options sit on the surface; in dark mode at half strength, as in the dark artboard.
    val bg = when {
        on -> c.primary
        c.isDark -> c.surface.copy(alpha = 0.5f)
        else -> c.surface
    }
    val fg = if (on) c.onPrimary else c.onPrimaryContainer
    Column(
        modifier
            .height(64.dp)
            .clip(OmbShapes.inner)
            .background(bg)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .semantics { this.selected = on },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
    ) {
        Icon(painterResource(icon), null, Modifier.size(20.dp), tint = fg)
        Text(label, style = Omb.text.rowSub.copy(fontWeight = Omb.text.chip.fontWeight), color = fg)
    }
}

// ------------------------------------------------------------------ Goals

/** "Calories 600 · sleep 8 h · 1 workout". */
@Composable
private fun dailyGoalsSummary(goals: List<DailyGoal>): String {
    if (goals.isEmpty()) return stringResource(R.string.settings_goals_none)
    val parts = goals.map { g ->
        when (g.kind) {
            GoalKind.CALORIES -> stringResource(R.string.settings_goal_calories, g.target)
            GoalKind.SLEEP -> stringResource(R.string.settings_goal_sleep, g.target)
            GoalKind.WORKOUT -> pluralStringResource(R.plurals.settings_goal_workouts, g.target, g.target)
            GoalKind.STEPS -> stringResource(R.string.settings_goal_steps, "%,d".format(g.target))
            GoalKind.STANDING -> stringResource(R.string.settings_goal_standing, g.target)
            GoalKind.DISTANCE -> stringResource(R.string.settings_goal_distance, g.target)
        }
    }
    return parts.joinToString(" · ").replaceFirstChar { it.titlecase() }
}

// ------------------------------------------------------------------ Band health rows

@Composable
private fun BandSummaryRow(title: Int, kind: SettingKind, features: FeaturesViewModel, page: SettingsPage, summary: @Composable (ByteArray) -> String) {
    val navigator = nav
    val (state, raw) = rememberBandSetting(kind, features)
    SettingsNavRow(stringResource(title), if (raw != null) summary(raw) else state.rowNote()) {
        navigator.push(Route.SettingsSub(page))
    }
}

@Composable
private fun StandingRow(features: FeaturesViewModel, onOpen: () -> Unit) {
    val (state, raw) = rememberBandSetting(SettingKind.STANDING, features)
    val stand = raw?.let { StandingSettings.read(it) }
    SettingsSwitchRow(
        stringResource(R.string.set_stand_title),
        if (stand != null) stringResource(R.string.settings_time_range, formatDayTime(stand.start), formatDayTime(stand.end)) else state.rowNote(),
        checked = stand?.enabled == true,
        switchEnabled = stand != null,
        onRowClick = onOpen,
    ) { on -> if (raw != null && stand != null) features.writeSetting(SettingKind.STANDING, stand.copy(enabled = on).applyTo(raw)) }
}

@Composable
private fun SleepModeRow(features: FeaturesViewModel, onOpen: () -> Unit) {
    val (state, raw) = rememberBandSetting(SettingKind.SLEEP_MODE, features)
    val sleep = raw?.let { SleepModeSettings.read(it) }
    SettingsSwitchRow(
        stringResource(R.string.set_sleep_on),
        if (sleep != null) stringResource(R.string.settings_time_range, formatDayTime(sleep.start), formatDayTime(sleep.end)) else state.rowNote(),
        checked = sleep?.enabled == true,
        switchEnabled = sleep != null,
        onRowClick = onOpen,
    ) { on -> if (raw != null && sleep != null) features.writeSetting(SettingKind.SLEEP_MODE, sleep.copy(enabled = on).applyTo(raw)) }
}

// ------------------------------------------------------------------ Health Connect and GPS

@Composable
private fun HealthConnectRow(health: HealthViewModel) {
    val status by health.healthConnect.collectAsStateWithLifecycle()
    val tick = rememberSettingsResumeTick()
    var enabled by remember { mutableStateOf(health.healthConnectEnabled) }
    val availability = remember(tick) { health.healthConnectAvailability() }
    val available = availability == HealthConnectExport.Availability.AVAILABLE
    val granted by produceState(emptySet<String>(), tick, status, available) {
        value = if (available) runCatching { health.healthConnectGranted() }.getOrDefault(emptySet()) else emptySet()
    }
    var asking by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(HealthConnectExport.permissionContract()) { result ->
        if (result.isNotEmpty()) {
            enabled = true
            health.setHealthConnect(true)
        }
    }
    val sub = when {
        !available -> stringResource(R.string.settings_hc_unavailable)
        granted.isEmpty() -> stringResource(R.string.settings_hc_not_allowed)
        else -> stringResource(R.string.settings_hc_allowed, granted.size, HealthConnectExport.PERMISSIONS.size)
    }
    SettingsSwitchRow(stringResource(R.string.settings_hc_switch), sub, checked = enabled && granted.isNotEmpty(), enabled = available) { on ->
        if (on && granted.isEmpty()) {
            asking = true
        } else {
            enabled = on
            health.setHealthConnect(on)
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

@Composable
private fun PhoneGpsRow(health: HealthViewModel) {
    val context = LocalContext.current
    val tick = rememberSettingsResumeTick()
    var enabled by remember { mutableStateOf(health.phoneGpsEnabled) }
    var refresh by remember { mutableIntStateOf(0) }
    var asking by remember { mutableStateOf(false) }
    val backgroundLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh++ }
    val fineLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        refresh++
        // Android only offers "all the time" once "while in use" is granted.
        if (result[Manifest.permission.ACCESS_FINE_LOCATION] == true) {
            runCatching { backgroundLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) }.onFailure { context.openAppDetails() }
        }
    }
    val fine = remember(tick, refresh) { context.hasPermission(Manifest.permission.ACCESS_FINE_LOCATION) }
    val background = remember(tick, refresh) { context.hasPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) }
    val sub = when {
        !enabled -> stringResource(R.string.settings_gps_off)
        fine && background -> stringResource(R.string.settings_gps_always)
        fine -> stringResource(R.string.settings_gps_in_use)
        else -> stringResource(R.string.h_gps_need_location)
    }
    SettingsSwitchRow(
        stringResource(R.string.h_gps_title),
        sub,
        checked = enabled,
        onRowClick = { if (enabled && !background) asking = true else { enabled = !enabled; health.setPhoneGps(enabled) } },
    ) { on ->
        enabled = on
        health.setPhoneGps(on)
        if (on && !background) asking = true
    }
    if (asking) {
        PermissionSheet(
            locationPermissionSpec(),
            onAllow = {
                asking = false
                if (!fine) {
                    fineLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                } else {
                    runCatching { backgroundLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) }.onFailure { context.openAppDetails() }
                }
            },
            onDismiss = { asking = false },
        )
    }
}

// ------------------------------------------------------------------ Connection

@Composable
private fun CompanionRow(address: String?) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val tick = rememberSettingsResumeTick()
    var refresh by remember { mutableIntStateOf(0) }
    val associated = remember(address, tick, refresh) { address != null && runCatching { CompanionLink.isAssociated(context, address) }.getOrDefault(false) }
    var asking by remember { mutableStateOf(false) }
    val dialog = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK && address != null) {
            // Android 10–12 report the new association only through this result.
            CompanionLink.observe(context, address)
        }
        refresh++
    }
    SettingsSwitchRow(
        stringResource(R.string.companion_title),
        stringResource(if (address == null) R.string.settings_band_none else R.string.settings_companion_sub),
        checked = associated,
        enabled = address != null,
    ) { on ->
        if (address == null) return@SettingsSwitchRow
        if (on) {
            asking = true
        } else {
            disassociateCompanion(context, address)
            refresh++
        }
    }
    if (asking && address != null) {
        PermissionSheet(
            companionPermissionSpec(),
            onAllow = {
                asking = false
                CompanionLink.associate(
                    activityContext = context,
                    address = address,
                    launch = { dialog.launch(IntentSenderRequest.Builder(it).build()) },
                    onDone = { refresh++ },
                    onFailed = { error -> scope.launch { snackbar.showSnackbar(resources.getString(R.string.companion_failed, error?.toString() ?: "?")) } },
                )
            },
            onDismiss = { asking = false },
        )
    }
}

/**
 * Android needs a notification for the background connection but lets the user switch its
 * channel off; the service keeps running. The switch shows whether it's off; either way the tap
 * opens the channel's settings, since only the user can change it.
 */
@Composable
private fun HideNotificationRow() {
    val context = LocalContext.current
    val tick = rememberSettingsResumeTick()
    val hidden = remember(tick) { connectionNotificationHidden(context) }
    val open = {
        context.openSafely(
            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                .putExtra(Settings.EXTRA_CHANNEL_ID, BandService.CHANNEL_ID),
        )
    }
    SettingsSwitchRow(
        stringResource(R.string.settings_hide_notification),
        stringResource(R.string.settings_hide_notification_sub),
        checked = hidden,
        onRowClick = open,
    ) { open() }
}

@Composable
private fun ShareLogsRow() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    SettingsNavRow(stringResource(R.string.share_logs), stringResource(R.string.settings_share_logs_sub), enabled = !busy) {
        busy = true
        scope.launch {
            runCatching { LogExport.share(context) }.onFailure { LogBook.w("Log export failed", it) }
            busy = false
        }
    }
}
