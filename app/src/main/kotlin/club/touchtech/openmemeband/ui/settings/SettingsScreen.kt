package club.touchtech.openmemeband.ui.settings

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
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
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.communityStore
import club.touchtech.openmemeband.features.AppLocales
import club.touchtech.openmemeband.features.DailyGoal
import club.touchtech.openmemeband.features.GoalKind
import club.touchtech.openmemeband.features.ThemeMode
import club.touchtech.openmemeband.features.UnitSystem
import club.touchtech.openmemeband.features.Units
import club.touchtech.openmemeband.health.HealthConnectExport
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PermissionSheet
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.setup.SetupViewModel
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.DailyGoalsSheet
import club.touchtech.openmemeband.ui.today.TodayViewModel
import club.touchtech.openmemeband.update.UpdateState
import club.touchtech.openmemeband.updater

/** Settings hub: health and tracking, goals and profile, band and data, then the app itself. */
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
    var editGoals by remember { mutableStateOf(false) }
    var pickLanguage by remember { mutableStateOf(false) }

    PushedScreen(stringResource(R.string.settings_title), onBack = { navigator.back() }) {
        settingsSection(R.string.settings_section_health) {
            row { HealthConnectHubRow(health) }
            row {
                SettingsNavRow(
                    stringResource(R.string.settings_band_health_title),
                    stringResource(R.string.settings_band_health_sub),
                    icon = R.drawable.ic_monitor_heart,
                    iconContainer = Omb.colors.roseContainer,
                    iconContent = Omb.colors.onRoseContainer,
                ) { navigator.push(Route.SettingsSub(SettingsPage.HEALTH_TRACKING)) }
            }
            row { PhoneGpsRow(health) }
        }

        settingsSection(R.string.settings_section_goals) {
            row {
                SettingsNavRow(
                    stringResource(R.string.settings_daily_goals),
                    dailyGoalsSummary(s.dailyGoals, s.distanceGoalUnit, s.unitSystem),
                    icon = R.drawable.ic_target,
                    iconContainer = Omb.colors.sunContainer,
                    iconContent = Omb.colors.onSunContainer,
                ) { editGoals = true }
            }
            row {
                SettingsNavRow(
                    stringResource(R.string.settings_profile),
                    profileSummary(s.profile, s.unitSystem),
                    icon = R.drawable.ic_accessibility,
                    iconContainer = Omb.colors.primaryContainer,
                    iconContent = Omb.colors.onPrimaryContainer,
                ) { navigator.push(Route.SettingsSub(SettingsPage.PROFILE)) }
            }
        }

        settingsSection(R.string.settings_section_band_data) {
            row {
                SettingsNavRow(
                    stringResource(R.string.settings_connection_hub_title),
                    bandConnectionSummary(setupState),
                    icon = R.drawable.ic_bluetooth,
                    iconContainer = Omb.colors.primaryContainer,
                    iconContent = Omb.colors.onPrimaryContainer,
                ) { navigator.push(Route.SettingsSub(SettingsPage.CONNECTION)) }
            }
            row {
                val counts by produceState<Map<String, Int>?>(null) { value = health.summaryCounts() }
                val sub = counts?.let { stringResource(R.string.settings_data_summary, it["raw_files"] ?: 0, it["sleep"] ?: 0, it["workouts"] ?: 0) }
                    ?: stringResource(R.string.settings_data_hub_sub_fallback)
                SettingsNavRow(
                    stringResource(R.string.settings_data_hub_title),
                    sub,
                    icon = R.drawable.ic_history,
                    iconContainer = Omb.colors.mintContainer,
                    iconContent = Omb.colors.onMintContainer,
                ) { navigator.push(Route.SettingsSub(SettingsPage.DATA_BACKUPS)) }
            }
        }

        settingsSection(R.string.store_settings_section) {
            row {
                val on by store.enabled.collectAsStateWithLifecycle()
                SettingsSwitchRow(
                    stringResource(R.string.store_settings_title),
                    stringResource(R.string.store_settings_sub),
                    on,
                    icon = R.drawable.ic_watch,
                    iconContainer = Omb.colors.mintContainer,
                    iconContent = Omb.colors.onMintContainer,
                ) { store.setEnabled(it) }
            }
        }

        settingsSection(R.string.settings_section_app) {
            row { ThemeRow(s.themeMode) { mode -> features.update { it.copy(themeMode = mode) } } }
            row { UnitsRow(s.unitSystem, s.fahrenheit) { system -> features.update { it.withUnitSystem(system) } } }
            if (AppLocales.canPickInApp) {
                row {
                    val context = LocalContext.current
                    val configLocale = LocalConfiguration.current.locales[0]
                    // Asked again after a pick too: one that keeps the same language doesn't change the configuration.
                    val activeTag = remember(configLocale, pickLanguage) { AppLocales.selectedTag(context) }
                    val label = activeTag?.let { tag ->
                        AppLocales.SUPPORTED.firstOrNull { it.tag.equals(tag, ignoreCase = true) }?.nativeName
                            ?: configLocale.getDisplayName(configLocale)
                    } ?: stringResource(R.string.settings_language_system)
                    SettingsNavRow(
                        stringResource(R.string.settings_language),
                        label,
                        icon = R.drawable.ic_translate,
                        iconContainer = Omb.colors.primaryContainer,
                        iconContent = Omb.colors.onPrimaryContainer,
                    ) { pickLanguage = true }
                }
            }
            if (updater.enabled) {
                row {
                    val state by updater.state.collectAsStateWithLifecycle()
                    val channel by updater.channel.collectAsStateWithLifecycle()
                    val highlight = state is UpdateState.Available || state is UpdateState.Ready
                    SettingsNavRow(
                        stringResource(R.string.upd_section),
                        updatesHubSummary(state, channel),
                        icon = R.drawable.ic_download,
                        iconContainer = if (highlight) Omb.colors.sunContainer else Omb.colors.primaryContainer,
                        iconContent = if (highlight) Omb.colors.onSunContainer else Omb.colors.onPrimaryContainer,
                    ) { navigator.push(Route.SettingsSub(SettingsPage.UPDATES)) }
                }
            }
            row {
                val n = setupState.inbox.size
                SettingsNavRow(
                    stringResource(R.string.settings_developer_hub_title),
                    if (n == 0) stringResource(R.string.settings_developer_hub_sub) else pluralStringResource(R.plurals.settings_developer_hub_sub_count, n, n),
                    icon = R.drawable.ic_tune,
                    iconContainer = Omb.colors.primaryContainer,
                    iconContent = Omb.colors.onPrimaryContainer,
                ) { navigator.push(Route.SettingsSub(SettingsPage.DEVELOPER)) }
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

    if (editGoals) DailyGoalsSheet(viewModel<TodayViewModel>()) { editGoals = false }
    if (pickLanguage) {
        val context = LocalContext.current
        LanguagePickerSheet(
            onSelect = { tag ->
                pickLanguage = false
                AppLocales.setTag(context, tag)
                features.onAppLanguageChanged()
            },
            onDismiss = { pickLanguage = false },
        )
    }
}

@Composable
private fun LanguagePickerSheet(onSelect: (String?) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val currentTag = remember(LocalConfiguration.current.locales[0]) { AppLocales.selectedTag(context) }
    OmbSheet(onDismiss = onDismiss) {
        Text(stringResource(R.string.settings_language_sheet_title), style = Omb.text.sheetTitle, color = Omb.colors.text)
        RowGroup {
            row {
                ListRow(
                    title = stringResource(R.string.settings_language_system),
                    onClick = { onSelect(null) },
                    trailing = {
                        if (currentTag == null) {
                            Icon(painterResource(R.drawable.ic_check), null, Modifier.size(20.dp), tint = Omb.colors.primary)
                        }
                    },
                )
            }
            AppLocales.SUPPORTED.forEach { lang ->
                val selected = currentTag != null && currentTag.equals(lang.tag, ignoreCase = true)
                row {
                    ListRow(
                        title = lang.nativeName,
                        onClick = { onSelect(lang.tag) },
                        trailing = {
                            if (selected) {
                                Icon(painterResource(R.drawable.ic_check), null, Modifier.size(20.dp), tint = Omb.colors.primary)
                            }
                        },
                    )
                }
            }
        }
    }
}

// ------------------------------------------------------------------ Theme

/** The theme choice as a row of the App group: title, then three equal pills. */
@Composable
private fun ThemeRow(selected: ThemeMode, onSelect: (ThemeMode) -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(stringResource(R.string.settings_theme), style = Omb.text.rowTitle, color = Omb.colors.text)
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
    val bg = if (on) c.primary else c.surface
    val fg = if (on) c.onPrimary else c.text
    Row(
        modifier
            .height(44.dp)
            .clip(OmbShapes.inner)
            .background(bg)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 8.dp)
            .semantics { this.selected = on },
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(icon), null, Modifier.size(18.dp), tint = fg)
        Text(label, style = Omb.text.rowSub.copy(fontWeight = Omb.text.chip.fontWeight), color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// ------------------------------------------------------------------ Units

/** Metric / Imperial choice in the App group: title, active unit summary, and two equal pills. */
@Composable
private fun UnitsRow(selected: UnitSystem, fahrenheit: Boolean, onSelect: (UnitSystem) -> Unit) {
    val temp = stringResource(if (fahrenheit) R.string.settings_units_f else R.string.settings_units_c)
    val sub = stringResource(
        if (selected == UnitSystem.IMPERIAL) R.string.settings_units_imperial_sub else R.string.settings_units_metric_sub,
        temp,
    )
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(R.string.settings_units), style = Omb.text.rowTitle, color = Omb.colors.text)
            Text(sub, style = Omb.text.rowSub, color = Omb.colors.textSecondary)
        }
        Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            UnitOption(stringResource(R.string.settings_units_metric), selected == UnitSystem.METRIC, Modifier.weight(1f)) { onSelect(UnitSystem.METRIC) }
            UnitOption(stringResource(R.string.settings_units_imperial), selected == UnitSystem.IMPERIAL, Modifier.weight(1f)) { onSelect(UnitSystem.IMPERIAL) }
        }
    }
}

@Composable
private fun UnitOption(label: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = Omb.colors
    val bg = if (on) c.primary else c.surface
    val fg = if (on) c.onPrimary else c.text
    Row(
        modifier
            .height(48.dp)
            .clip(OmbShapes.inner)
            .background(bg)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 8.dp)
            .semantics { this.selected = on },
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = Omb.text.rowSub.copy(fontWeight = Omb.text.chip.fontWeight), color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// ------------------------------------------------------------------ Goals

/** "Calories 600 · sleep 8 h · 1 workout". */
@Composable
private fun dailyGoalsSummary(goals: List<DailyGoal>, distanceGoalUnit: UnitSystem, displaySystem: UnitSystem): String {
    if (goals.isEmpty()) return stringResource(R.string.settings_goals_none)
    val locale = LocalConfiguration.current.locales[0]
    val parts = goals.map { g ->
        when (g.kind) {
            GoalKind.CALORIES -> stringResource(R.string.settings_goal_calories, g.target)
            GoalKind.SLEEP -> stringResource(R.string.settings_goal_sleep, g.target)
            GoalKind.WORKOUT -> pluralStringResource(R.plurals.settings_goal_workouts, g.target, g.target)
            GoalKind.STEPS -> stringResource(R.string.settings_goal_steps, String.format(locale, "%,d", g.target))
            GoalKind.STANDING -> stringResource(R.string.settings_goal_standing, g.target)
            GoalKind.DISTANCE -> stringResource(
                if (displaySystem == UnitSystem.IMPERIAL) R.string.settings_goal_distance_mi else R.string.settings_goal_distance,
                Units.formatDistanceGoal(g.target, distanceGoalUnit, displaySystem, locale),
            )
        }
    }
    return parts.joinToString(" · ").replaceFirstChar { it.titlecase(locale) }
}

// ------------------------------------------------------------------ Health Connect and GPS

/** Health Connect at a glance: whether it's on, exporting, partly allowed, or not set up. Opens its page. */
@Composable
private fun HealthConnectHubRow(health: HealthViewModel) {
    val navigator = nav
    val enabled by health.healthConnectEnabledFlow.collectAsStateWithLifecycle()
    val status by health.healthConnect.collectAsStateWithLifecycle()
    val tick = rememberSettingsResumeTick()
    val availability = remember(tick) { health.healthConnectAvailability() }
    val available = availability == HealthConnectExport.Availability.AVAILABLE
    val granted by produceState(emptySet<String>(), tick, status, available) {
        value = if (available) runCatching { health.healthConnectGranted() }.getOrDefault(emptySet()) else emptySet()
    }
    val all = HealthConnectExport.PERMISSIONS.size
    val sub = when {
        !available -> stringResource(R.string.settings_hc_unavailable)
        status.running -> stringResource(R.string.settings_hc_status_exporting)
        enabled && granted.isNotEmpty() ->
            if (granted.size < all) {
                stringResource(R.string.settings_hc_status_on_partial, granted.size, all, lastExportLine(status.lastExportMillis))
            } else {
                stringResource(R.string.settings_hc_status_on, lastExportLine(status.lastExportMillis))
            }
        granted.isEmpty() -> stringResource(R.string.settings_hc_status_setup)
        else -> stringResource(R.string.settings_hc_status_off)
    }
    SettingsNavRow(
        stringResource(R.string.h_hc_title),
        sub,
        icon = R.drawable.ic_sync,
        iconContainer = if (available) Omb.colors.mintContainer else Omb.colors.surface,
        iconContent = if (available) Omb.colors.onMintContainer else Omb.colors.textSecondary,
    ) { navigator.push(Route.SettingsSub(SettingsPage.HEALTH_CONNECT)) }
}

@Composable
private fun PhoneGpsRow(health: HealthViewModel) {
    val context = LocalContext.current
    val tick = rememberSettingsResumeTick()
    val enabled by health.phoneGpsEnabledFlow.collectAsStateWithLifecycle()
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
        icon = R.drawable.ic_gps_fixed,
        iconContainer = Omb.colors.primaryContainer,
        iconContent = Omb.colors.onPrimaryContainer,
        onRowClick = { if (enabled && !background) asking = true else health.setPhoneGps(!enabled) },
    ) { on ->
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
