package club.touchtech.openmemeband.ui.health

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.Sports
import club.touchtech.openmemeband.protocol.activity.AlertKind
import club.touchtech.openmemeband.protocol.activity.HealthAlert
import club.touchtech.openmemeband.protocol.activity.HrRecovery
import club.touchtech.openmemeband.protocol.features.HeartRateSettings
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.protocol.features.SpO2Settings
import club.touchtech.openmemeband.protocol.features.StressSettings
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.Segmented
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.Clock
import club.touchtech.openmemeband.ui.today.DetailCard
import club.touchtech.openmemeband.ui.today.SettingsLink
import club.touchtech.openmemeband.ui.today.dayName
import club.touchtech.openmemeband.ui.today.readingTime
import club.touchtech.openmemeband.ui.today.rememberClock
import club.touchtech.openmemeband.ui.workouts.StatGrid
import club.touchtech.openmemeband.ui.workouts.sportIcon
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

private enum class HistoryTab { ALERTS, RECOVERY }

/** A long alert lists this many readings; the rest are only counted. */
private const val MAX_READINGS = 100

private const val DAYS_30_S = 30 * 86_400L

/** The metric whose screen and filter an alert belongs to. */
internal val AlertKind.metric: Metric
    get() = when (this) {
        AlertKind.HIGH_HEART_RATE, AlertKind.LOW_HEART_RATE, AlertKind.IRREGULAR_BEAT -> Metric.HEART_RATE
        AlertKind.LOW_SPO2 -> Metric.SPO2
        AlertKind.HIGH_STRESS -> Metric.STRESS
    }

private fun AlertKind.label(): Int = when (this) {
    AlertKind.HIGH_HEART_RATE -> R.string.health_alerts_high_hr
    AlertKind.LOW_HEART_RATE -> R.string.health_alerts_low_hr
    AlertKind.LOW_SPO2 -> R.string.health_alerts_low_spo2
    AlertKind.HIGH_STRESS -> R.string.health_alerts_high_stress
    AlertKind.IRREGULAR_BEAT -> R.string.health_alerts_irregular
}

/** "134 bpm", "87%" or a plain stress score. */
@Composable
private fun AlertKind.value(v: Int): String = when (metric) {
    Metric.HEART_RATE -> stringResource(R.string.today_bpm_value, v)
    Metric.SPO2 -> stringResource(R.string.today_percent, v)
    else -> v.toString()
}

private fun localDate(epochSeconds: Long): LocalDate = Instant.ofEpochSecond(epochSeconds).atZone(ZoneId.systemDefault()).toLocalDate()

/** Trends' way in: the alert history, with how many alerts there were lately. */
@Composable
internal fun HealthAlertsRow(vm: HealthAlertsViewModel = viewModel()) {
    val navigator = nav
    val alerts by vm.alerts.collectAsStateWithLifecycle()
    val since = System.currentTimeMillis() / 1000 - DAYS_30_S
    val lately = alerts?.count { it.start >= since }
    val sub = when (lately) {
        null -> null
        0 -> stringResource(R.string.health_alerts_none_last_30_days)
        else -> pluralStringResource(R.plurals.health_alerts_last_30_days, lately, lately)
    }
    RowGroup {
        row {
            NavRow(
                stringResource(R.string.health_alerts_title),
                sub,
                icon = R.drawable.ic_monitor_heart,
                iconContainer = Omb.colors.roseContainer,
                iconContent = Omb.colors.onRoseContainer,
            ) { navigator.push(Route.HealthAlerts()) }
        }
    }
}

/**
 * Past alerts from the band with their readings, by day, and the heart-rate recovery of past
 * workouts. [metric] starts it on that metric's alerts.
 */
@Composable
fun HealthAlertsScreen(metric: Metric?, vm: HealthAlertsViewModel = viewModel()) {
    val navigator = nav
    val alerts by vm.alerts.collectAsStateWithLifecycle()
    val bandSettings by vm.bandSettings.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(HistoryTab.ALERTS) }
    var filter by rememberSaveable { mutableStateOf(metric) }
    var opened by remember { mutableStateOf<HealthAlert?>(null) }
    val clock = rememberClock()

    PushedScreen(stringResource(R.string.health_alerts_title), onBack = { navigator.back() }) {
        item(key = "tabs") {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Segmented(
                    options = listOf(
                        HistoryTab.ALERTS to stringResource(R.string.health_alerts_tab_alerts),
                        HistoryTab.RECOVERY to stringResource(R.string.health_alerts_tab_recovery),
                    ),
                    selected = tab,
                    onSelect = { tab = it },
                )
            }
        }
        when (tab) {
            HistoryTab.ALERTS -> alerts?.let { all ->
                alertList(all, filter, allOff(bandSettings), clock, onFilter = { filter = it }, onOpen = { opened = it })
            }
            // Read only while its tab is open: it looks at every recent workout.
            HistoryTab.RECOVERY -> item(key = "recovery") { RecoveryList(vm, clock) }
        }
    }
    opened?.let { AlertSheet(it, clock) { opened = null } }
}

/** Whether every alert is known to be off on the band. False when the band hasn't told its settings. */
private fun allOff(settings: Map<SettingKind, ByteArray>): Boolean {
    val hr = settings[SettingKind.HEART_RATE]?.let { HeartRateSettings.read(it) } ?: return false
    val spo2 = settings[SettingKind.SPO2]?.let { SpO2Settings.read(it) }
    val stress = settings[SettingKind.STRESS]?.let { StressSettings.read(it) }
    return !hr.highAlert && !hr.lowAlert && spo2?.lowAlert != true && stress?.relaxReminder != true
}

// ------------------------------------------------------------------ Alerts

private fun LazyListScope.alertList(
    all: List<HealthAlert>,
    filter: Metric?,
    allOff: Boolean,
    clock: Clock,
    onFilter: (Metric?) -> Unit,
    onOpen: (HealthAlert) -> Unit,
) {
    val present = Metric.entries.filter { m -> m == filter || all.any { it.kind.metric == m } }
    if (all.isNotEmpty() && (present.size > 1 || filter != null)) item(key = "filters") { Filters(present, filter, onFilter) }
    val shown = all.filter { filter == null || it.kind.metric == filter }
    if (shown.isEmpty()) {
        item(key = "empty") {
            DetailCard {
                val title = if (all.isEmpty()) R.string.health_alerts_empty_title else R.string.health_alerts_empty_filter
                Text(stringResource(title), style = Omb.text.cardTitle, color = Omb.colors.text)
                val body = if (allOff) R.string.health_alerts_empty_off else R.string.health_alerts_empty_body
                Text(stringResource(body), style = Omb.text.body, color = Omb.colors.textSecondary)
            }
        }
    }
    shown.groupBy { localDate(it.start) }.forEach { (day, alerts) ->
        item(key = "title:$day") { SectionTitle(dayName(day)) }
        item(key = "day:$day") {
            RowGroup { alerts.forEach { alert -> row { AlertRow(alert, clock) { onOpen(alert) } } } }
        }
    }
    item(key = "settings") {
        val navigator = nav
        SettingsLink(R.drawable.ic_settings, stringResource(R.string.health_alerts_settings), stringResource(R.string.health_alerts_settings_sub)) {
            navigator.push(Route.SettingsSub(SettingsPage.HEALTH_TRACKING))
        }
    }
    item(key = "footnote") { Footnote(stringResource(R.string.health_alerts_footnote)) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Filters(metrics: List<Metric>, selected: Metric?, onSelect: (Metric?) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        (listOf(null) + metrics).forEach { m ->
            val label = when (m) {
                Metric.HEART_RATE -> R.string.h_heart_rate
                Metric.SPO2 -> R.string.today_blood_oxygen
                Metric.STRESS -> R.string.h_stress
                else -> R.string.health_alerts_filter_all
            }
            PillButton(
                stringResource(label),
                { onSelect(m) },
                Modifier.semantics { this.selected = m == selected },
                style = if (m == selected) PillStyle.FILLED else PillStyle.TONAL,
                container = if (m == selected) null else Omb.colors.surfaceContainer,
            )
        }
    }
}

@Composable
private fun AlertKind.Tile() {
    val c = Omb.colors
    when (metric) {
        Metric.SPO2 -> IconTile(R.drawable.ic_water_drop, c.primaryContainer, c.onPrimaryContainer)
        Metric.STRESS -> IconTile(R.drawable.ic_bolt, c.sunContainer, c.onSunContainer)
        else -> IconTile(R.drawable.ic_favorite, c.roseContainer, c.onRoseContainer)
    }
}

/** "08:40", or "08:40–08:52" when it lasted past the minute. */
@Composable
private fun timeSpan(alert: HealthAlert, clock: Clock): String {
    val from = clock.at(alert.start)
    val to = clock.at(alert.end)
    return if (from == to) from else stringResource(R.string.health_alerts_time_range, from, to)
}

@Composable
private fun AlertRow(alert: HealthAlert, clock: Clock, onClick: () -> Unit) {
    val time = timeSpan(alert, clock)
    val limit = alert.threshold?.let { stringResource(R.string.health_alerts_limit_value, alert.kind.value(it)) }
    ListRow(
        title = stringResource(alert.kind.label()),
        subtitle = if (limit != null) stringResource(R.string.today_sub, time, limit) else time,
        onClick = onClick,
        leading = { alert.kind.Tile() },
        trailing = { alert.peak?.let { Text(alert.kind.value(it), style = Omb.text.figureS, color = Omb.colors.text, maxLines = 1) } },
    )
}

/** One alert: its reading furthest past the limit, the limit, and every reading. */
@Composable
private fun AlertSheet(alert: HealthAlert, clock: Clock, onDismiss: () -> Unit) {
    val c = Omb.colors
    val kind = alert.kind
    OmbSheet(onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(kind.label()), style = Omb.text.sheetTitle, color = c.text)
            Text(stringResource(R.string.today_reading_at, dayName(localDate(alert.start)), timeSpan(alert, clock)), style = Omb.text.body, color = c.textSecondary)
        }
        val cells = listOfNotNull(
            alert.peak?.let { stringResource(if (kind.low) R.string.health_alerts_lowest else R.string.health_alerts_highest) to kind.value(it) },
            alert.threshold?.let { stringResource(R.string.health_alerts_limit) to kind.value(it) },
        )
        if (cells.isNotEmpty()) StatGrid(cells, columns = 2, labelColor = c.textSecondary, valueColor = c.text, rowGap = 14.dp)
        if (alert.threshold == null) Footnote(stringResource(R.string.health_alerts_no_limit))
        if (alert.readings.isEmpty()) {
            Footnote(stringResource(R.string.health_alerts_no_readings))
        } else {
            SectionTitle(stringResource(R.string.health_alerts_readings))
            RowGroup {
                alert.readings.take(MAX_READINGS).forEach { reading ->
                    row {
                        ListRow(
                            title = clock.at(reading.time),
                            trailing = { Text(kind.value(reading.value), style = Omb.text.rowTitle, color = c.text) },
                        )
                    }
                }
            }
            val more = alert.readings.size - MAX_READINGS
            if (more > 0) Footnote(pluralStringResource(R.plurals.health_alerts_more_readings, more, more))
        }
    }
}

// ------------------------------------------------------------------ Heart-rate recovery

/** The fall in the first minute, or in two when that's all there is: "−28 bpm" and "after 1 min". */
@Composable
internal fun recoveryDrop(r: HrRecovery): Pair<String, String> {
    val first = r.drop1Min
    val drop = first ?: r.drop2Min ?: 0
    return (if (drop > 0) stringResource(R.string.health_recovery_drop, drop) else stringResource(R.string.health_recovery_no_drop)) to
        stringResource(if (first != null) R.string.health_recovery_after_1 else R.string.health_recovery_after_2)
}

@Composable
private fun RecoveryList(vm: HealthAlertsViewModel, clock: Clock) {
    val navigator = nav
    val recoveries by vm.recoveries.collectAsStateWithLifecycle()
    val list = recoveries ?: return
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (list.isEmpty()) {
            DetailCard {
                Text(stringResource(R.string.health_recovery_empty_title), style = Omb.text.cardTitle, color = Omb.colors.text)
                Text(stringResource(R.string.health_recovery_empty_body), style = Omb.text.body, color = Omb.colors.textSecondary)
                PillButton(stringResource(R.string.health_recovery_settings), { navigator.push(Route.SettingsSub(SettingsPage.HEART_RATE)) }, style = PillStyle.TONAL)
            }
        } else {
            RowGroup {
                list.forEach { (workout, recovery) -> row { RecoveryRow(workout, recovery, clock) { navigator.push(Route.Workout(workout.start)) } } }
            }
            Footnote(stringResource(R.string.health_recovery_footnote))
        }
    }
}

@Composable
private fun RecoveryRow(workout: HealthStore.Workout, recovery: HrRecovery, clock: Clock, onClick: () -> Unit) {
    val sport = Sports.of(workout)
    val (drop, after) = recoveryDrop(recovery)
    ListRow(
        title = sport.name,
        subtitle = readingTime(workout.start, clock),
        onClick = onClick,
        leading = { IconTile(sportIcon(sport), Omb.colors.sunContainer, Omb.colors.onSunContainer) },
        trailing = {
            Column(horizontalAlignment = Alignment.End) {
                Text(drop, style = Omb.text.figureS, color = Omb.colors.text, maxLines = 1)
                Text(after, style = Omb.text.meta, color = Omb.colors.textSecondary, maxLines = 1)
            }
        },
    )
}
