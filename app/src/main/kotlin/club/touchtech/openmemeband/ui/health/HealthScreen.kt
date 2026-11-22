package club.touchtech.openmemeband.ui.health

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.HealthConnectClient
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.HealthConnectExport
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.RouteExport
import club.touchtech.openmemeband.health.Sports
import club.touchtech.openmemeband.protocol.activity.ManualKind
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.features.SwitchRow
import club.touchtech.openmemeband.ui.features.ToastHost
import club.touchtech.openmemeband.ui.features.connectedNow
import club.touchtech.openmemeband.ui.features.granted
import club.touchtech.openmemeband.ui.features.healthSettings
import club.touchtech.openmemeband.ui.features.rememberResumeTick
import club.touchtech.openmemeband.ui.setup.NoteText
import club.touchtech.openmemeband.ui.setup.SectionCard
import club.touchtech.openmemeband.ui.setup.TabColumn
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

private enum class Section(val label: Int) {
    TODAY(R.string.h_today),
    TRENDS(R.string.h_trends),
    SLEEP(R.string.h_sleep),
    WORKOUTS(R.string.h_workouts),
    SETTINGS(R.string.h_settings),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HealthTab(padding: PaddingValues, vm: HealthViewModel = viewModel(), features: FeaturesViewModel = viewModel()) {
    var section by rememberSaveable { mutableIntStateOf(0) }
    val connected = connectedNow()
    val unsupported by features.unsupportedSettings.collectAsStateWithLifecycle()
    val sync by vm.sync.collectAsStateWithLifecycle()
    val day by vm.day.collectAsStateWithLifecycle()
    val data by vm.dayData.collectAsStateWithLifecycle()
    val nights by vm.nights.collectAsStateWithLifecycle()
    val workouts by vm.workouts.collectAsStateWithLifecycle()
    val trends by vm.trends.collectAsStateWithLifecycle()
    val live by vm.live.collectAsStateWithLifecycle()
    val gps by vm.gps.collectAsStateWithLifecycle()
    val settings by features.settings.collectAsStateWithLifecycle()
    ToastHost(features)
    HealthToasts(vm)
    LaunchedEffect(connected) { if (connected) vm.syncIfStale() }
    val watching = connected && Section.entries[section] == Section.TODAY && day == LocalDate.now()
    DisposableEffect(watching) {
        if (watching) vm.watchLive(true)
        onDispose { if (watching) vm.watchLive(false) }
    }

    TabColumn(padding) {
        item {
            // Five sections don't fit a segmented row on a phone; chips scroll instead.
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Section.entries.forEach { s ->
                    FilterChip(
                        selected = section == s.ordinal,
                        onClick = { section = s.ordinal },
                        label = { Text(stringResource(s.label), maxLines = 1) },
                    )
                }
            }
        }
        if (Section.entries[section] != Section.SETTINGS) item { SyncCard(sync, connected, vm::syncNow) }
        when (Section.entries[section]) {
            Section.TODAY -> todayItems(day, data, live, settings.profile?.goalSteps ?: 8000, vm)
            Section.TRENDS -> trendItems(trends, settings.profile?.goalSteps ?: 8000, vm)
            Section.SLEEP -> sleepItems(nights)
            Section.WORKOUTS -> workoutItems(workouts, gps, vm)
            Section.SETTINGS -> {
                item { HealthConnectCard(vm) }
                item { PhoneGpsCard(vm) }
                item { DataCard(vm) }
                item { ImportCard(vm) }
                healthSettings(connected, unsupported, features)
            }
        }
    }
}

@Composable
private fun HealthToasts(vm: HealthViewModel) {
    val context = LocalContext.current
    val toast by vm.toast.collectAsStateWithLifecycle()
    LaunchedEffect(toast) {
        toast?.let {
            Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
            vm.toastShown()
        }
    }
}

private val numbers: NumberFormat get() = NumberFormat.getIntegerInstance()
private fun Int.fmt(): String = numbers.format(this)
private val timeFormat: DateTimeFormatter get() = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
private fun clock(seconds: Long): String = timeFormat.format(Instant.ofEpochSecond(seconds).atZone(ZoneId.systemDefault()))
private fun duration(minutes: Int): String = if (minutes >= 60) "${minutes / 60} h ${minutes % 60} min" else "$minutes min"
/** The UI locale, read so Compose recomposes when it changes. */
@Composable
@androidx.compose.runtime.ReadOnlyComposable
private fun locale(): Locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]

private fun km(metres: Int): String = String.format(Locale.getDefault(), "%.2f km", metres / 1000.0)

@Composable
private fun SyncCard(sync: club.touchtech.openmemeband.health.ActivitySyncer.Status, connected: Boolean, onSync: () -> Unit) {
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val text = when {
                    sync.running -> stringResource(R.string.h_syncing, sync.done, sync.total)
                    sync.lastSyncMillis != null -> stringResource(
                        R.string.h_last_sync,
                        DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT).format(Instant.ofEpochMilli(sync.lastSyncMillis).atZone(ZoneId.systemDefault())),
                        sync.lastResult ?: "",
                    )
                    else -> stringResource(R.string.h_never_synced)
                }
                Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = onSync, enabled = connected && !sync.running) { Text(stringResource(R.string.h_sync_now)) }
            }
            if (sync.running) {
                val progress = if (sync.total > 0) sync.done / sync.total.toFloat() else 0f
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

// ---------------------------------------------------------------- Today

private fun LazyListScope.todayItems(
    day: LocalDate,
    data: DayData?,
    live: club.touchtech.openmemeband.protocol.activity.RealtimeStats?,
    goal: Int,
    vm: HealthViewModel,
) {
    item {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { vm.shiftDay(-1) }) { Text("‹", style = MaterialTheme.typography.headlineSmall) }
            val label = when (day) {
                LocalDate.now() -> stringResource(R.string.h_today)
                LocalDate.now().minusDays(1) -> stringResource(R.string.h_yesterday)
                else -> DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).format(day)
            }
            Text(label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            IconButton(onClick = { vm.shiftDay(1) }, enabled = day.isBefore(LocalDate.now())) { Text("›", style = MaterialTheme.typography.headlineSmall) }
        }
    }
    if (data == null) return
    if (!data.hasData && live == null) {
        item { SectionCard(stringResource(R.string.h_no_data_title)) { NoteText(stringResource(R.string.h_no_data_body)) } }
        return
    }
    item { StepsCard(data, live, goal) }
    if (data.heartRate.isNotEmpty() || live?.heartRate != null) item { HeartCard(data, live?.heartRate) }
    if (data.stress.isNotEmpty() || data.bodyEnergy.isNotEmpty()) item { StressCard(data) }
    if (data.spo2.isNotEmpty() || data.avgSpo2 != null) item { Spo2Card(data) }
    if (data.manual.isNotEmpty()) item { ManualCard(data.manual) }
    item {
        SectionCard(stringResource(R.string.h_week_steps)) {
            BarChart(data.week, stringResource(R.string.h_week_steps), highlightLast = true)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                (6 downTo 0).forEach { back ->
                    Text(
                        data.date.minusDays(back.toLong()).dayOfWeek.getDisplayName(java.time.format.TextStyle.NARROW, locale()),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StepsCard(data: DayData, live: club.touchtech.openmemeband.protocol.activity.RealtimeStats?, goal: Int) {
    val steps = listOfNotNull(data.steps, live?.steps).maxOrNull() ?: 0
    SectionCard(stringResource(R.string.h_activity)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(steps.fmt(), style = MaterialTheme.typography.displayMedium)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.h_steps_of, goal.fmt()), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        LinearProgressIndicator(progress = { (steps / goal.toFloat()).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
        FlowRow(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            data.distanceM?.let { Stat(stringResource(R.string.h_distance), km(it)) }
            (listOfNotNull(data.activeKcal, live?.calories).maxOrNull())?.let { Stat(stringResource(R.string.h_active_kcal), it.fmt()) }
            (data.standingHours ?: live?.standingHours)?.let { Stat(stringResource(R.string.h_standing), "$it h") }
            data.vitality?.let { Stat(stringResource(R.string.h_vitality), it.toString()) }
        }
        if (data.hourlySteps.any { it > 0 }) {
            BarChart(data.hourlySteps, stringResource(R.string.h_steps_by_hour))
            HourAxis()
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HeartCard(data: DayData, now: Int?) {
    SectionCard(stringResource(R.string.h_heart_rate)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            now?.let { Stat(stringResource(R.string.h_now), "$it bpm") }
            data.restingHr?.let { Stat(stringResource(R.string.h_resting), "$it bpm") }
            data.avgHr?.let { Stat(stringResource(R.string.h_average), "$it") }
            if (data.minHr != null && data.maxHr != null) Stat(stringResource(R.string.h_range), "${data.minHr}–${data.maxHr}")
        }
        if (data.heartRate.isNotEmpty()) {
            DayLineChart(data.heartRate, stringResource(R.string.h_heart_rate), MaterialTheme.colorScheme.error)
            HourAxis()
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StressCard(data: DayData) {
    SectionCard(stringResource(R.string.h_stress_energy)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            data.avgStress?.let { Stat(stringResource(R.string.h_avg_stress), "$it") }
            data.bodyEnergy.lastOrNull()?.let { Stat(stringResource(R.string.h_body_energy), "${it.second}") }
        }
        if (data.stress.isNotEmpty()) DayLineChart(data.stress, stringResource(R.string.h_avg_stress), MaterialTheme.colorScheme.tertiary, 0, 100)
        if (data.bodyEnergy.isNotEmpty()) DayLineChart(data.bodyEnergy, stringResource(R.string.h_body_energy), MaterialTheme.colorScheme.primary, 0, 100)
        HourAxis()
    }
}

@Composable
private fun Spo2Card(data: DayData) {
    SectionCard(stringResource(R.string.h_spo2)) {
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            data.avgSpo2?.let { Stat(stringResource(R.string.h_average), "$it%") }
            data.spo2.minOfOrNull { it.second }?.let { Stat(stringResource(R.string.h_lowest), "$it%") }
        }
        if (data.spo2.size > 1) {
            DayLineChart(data.spo2, stringResource(R.string.h_spo2), MaterialTheme.colorScheme.secondary, 85, 100)
            HourAxis()
        }
    }
}

@Composable
private fun ManualCard(manual: List<HealthStore.Manual>) {
    SectionCard(stringResource(R.string.h_manual)) {
        manual.reversed().take(12).forEach { m ->
            val (label, value) = when (m.kind) {
                ManualKind.HEART_RATE -> stringResource(R.string.h_heart_rate) to "${m.value} bpm"
                ManualKind.SPO2 -> stringResource(R.string.h_spo2) to "${m.value}%"
                ManualKind.STRESS -> stringResource(R.string.h_stress) to "${m.value}"
                ManualKind.TEMPERATURE -> stringResource(R.string.h_skin_temp) to String.format(locale(), "%.1f °C", m.value / 100.0)
                ManualKind.BLOOD_PRESSURE -> stringResource(R.string.h_bp) to "${m.value}/${m.value2 ?: "-"}"
            }
            Row(Modifier.fillMaxWidth()) {
                Text(clock(m.time), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(72.dp))
                Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Text(value, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

// ---------------------------------------------------------------- Trends

private fun LazyListScope.trendItems(trends: Trends?, goal: Int, vm: HealthViewModel) {
    item {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            TrendRange.entries.forEach { r ->
                SegmentedButton(
                    selected = trends?.range == r,
                    onClick = { vm.setTrendRange(r) },
                    shape = SegmentedButtonDefaults.itemShape(r.ordinal, TrendRange.entries.size),
                    label = { Text(stringResource(if (r == TrendRange.WEEK) R.string.h_trend_week else R.string.h_trend_month), maxLines = 1) },
                )
            }
        }
    }
    if (trends == null) return
    item {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { vm.shiftTrends(-1) }) { Text("‹", style = MaterialTheme.typography.headlineSmall) }
            val f = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
            Text(
                "${f.format(trends.start)} – ${f.format(trends.end)}",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            IconButton(onClick = { vm.shiftTrends(1) }, enabled = trends.end.isBefore(LocalDate.now())) { Text("›", style = MaterialTheme.typography.headlineSmall) }
        }
    }
    if (trends.days.all { it.steps == null && it.sleepMin == null && it.restingHr == null && it.avgStress == null && it.avgSpo2 == null }) {
        item { SectionCard(stringResource(R.string.h_no_data_title)) { NoteText(stringResource(R.string.h_trend_empty)) } }
        return
    }
    item { TrendStepsCard(trends, goal) }
    if (trends.days.any { it.sleepMin != null }) item { TrendSleepCard(trends) }
    if (trends.days.any { it.restingHr != null }) {
        item {
            TrendCard(trends, R.string.h_resting_hr, stringResource(R.string.h_avg_per_day_bpm, trends.average { it.restingHr } ?: 0)) {
                TrendLine(trends.days.map { it.restingHr }, stringResource(R.string.h_resting_hr), MaterialTheme.colorScheme.error)
            }
        }
    }
    if (trends.days.any { it.avgStress != null }) {
        item {
            TrendCard(trends, R.string.h_avg_stress, stringResource(R.string.h_avg_value, trends.average { it.avgStress } ?: 0)) {
                TrendLine(trends.days.map { it.avgStress }, stringResource(R.string.h_avg_stress), MaterialTheme.colorScheme.tertiary)
            }
        }
    }
    if (trends.days.any { it.avgSpo2 != null }) {
        item {
            TrendCard(trends, R.string.h_spo2, stringResource(R.string.h_avg_percent, trends.average { it.avgSpo2 } ?: 0)) {
                TrendLine(trends.days.map { it.avgSpo2 }, stringResource(R.string.h_spo2), MaterialTheme.colorScheme.secondary, maxY = 100)
            }
        }
    }
}

/** A card with a headline number, a per-day chart and the day labels under it. */
@Composable
private fun TrendCard(trends: Trends, title: Int, headline: String, chart: @Composable () -> Unit) {
    SectionCard(stringResource(title)) {
        Text(headline, style = MaterialTheme.typography.titleLarge)
        chart()
        TrendAxis(trends)
    }
}

@Composable
private fun TrendAxis(trends: Trends) {
    if (trends.range == TrendRange.WEEK) {
        DayAxis(trends.days.map { it.date.dayOfWeek.getDisplayName(java.time.format.TextStyle.NARROW, locale()) })
    } else {
        val f = DateTimeFormatter.ofPattern("d MMM", locale())
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf(trends.days.first(), trends.days[trends.days.size / 2], trends.days.last()).forEach {
                Text(f.format(it.date), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TrendStepsCard(trends: Trends, goal: Int) {
    SectionCard(stringResource(R.string.h_steps)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Stat(stringResource(R.string.h_per_day), (trends.average { it.steps } ?: 0).fmt())
            Stat(stringResource(R.string.h_total), (trends.total { it.steps } ?: 0).fmt())
            Stat(stringResource(R.string.h_goal_days), "${trends.days.count { (it.steps ?: 0) >= goal }}/${trends.days.size}")
            trends.total { it.distanceM }?.let { Stat(stringResource(R.string.h_distance), km(it)) }
        }
        BarChart(trends.days.map { it.steps }, stringResource(R.string.h_steps))
        TrendAxis(trends)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TrendSleepCard(trends: Trends) {
    SectionCard(stringResource(R.string.h_sleep)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            trends.average { it.sleepMin }?.let { Stat(stringResource(R.string.h_per_night), duration(it)) }
            trends.average { it.deepMin }?.let { Stat(stringResource(R.string.h_deep), duration(it)) }
            trends.average { it.remMin }?.let { Stat(stringResource(R.string.h_rem), duration(it)) }
            Stat(stringResource(R.string.h_nights), "${trends.days.count { it.sleepMin != null }}")
        }
        BarChart(trends.days.map { it.sleepMin }, stringResource(R.string.h_sleep), MaterialTheme.colorScheme.secondary)
        TrendAxis(trends)
    }
}

// ---------------------------------------------------------------- Sleep

private fun LazyListScope.sleepItems(nights: List<SleepNight>?) {
    if (nights == null) return
    if (nights.isEmpty()) {
        item { SectionCard(stringResource(R.string.h_no_sleep_title)) { NoteText(stringResource(R.string.h_no_sleep_body)) } }
        return
    }
    item { SleepDetail(nights.first()) }
    if (nights.size > 1) {
        item {
            SectionCard(stringResource(R.string.h_earlier_nights)) {
                var open by remember { mutableLongStateOf(-1L) }
                nights.drop(1).forEach { n ->
                    Column(Modifier.fillMaxWidth().clickable { open = if (open == n.session.start) -1 else n.session.start }.animateContentSize()) {
                        SleepRow(n)
                        if (open == n.session.start) SleepBody(n)
                    }
                }
            }
        }
    }
}

@Composable
private fun SleepRow(n: SleepNight) {
    val s = n.session
    val asleep = listOfNotNull(s.deepMin, s.lightMin, s.remMin).takeIf { it.isNotEmpty() }?.sum() ?: ((s.end - s.start) / 60).toInt()
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).format(Instant.ofEpochSecond(s.end).atZone(ZoneId.systemDefault())) +
                    if (s.nap) " · " + stringResource(R.string.h_nap) else "",
                style = MaterialTheme.typography.bodyLarge,
            )
            Text("${clock(s.start)} – ${clock(s.end)}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(duration(asleep), style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun SleepDetail(n: SleepNight) {
    SectionCard(stringResource(if (n.session.nap) R.string.h_last_nap else R.string.h_last_night)) {
        SleepRow(n)
        SleepBody(n)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SleepBody(n: SleepNight) {
    val s = n.session
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (n.stages.isNotEmpty()) {
            Hypnogram(n.stages, s.start, s.end, stringResource(R.string.h_stages))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(clock(s.start), style = MaterialTheme.typography.labelSmall)
                Text(clock(s.end), style = MaterialTheme.typography.labelSmall)
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            s.score?.let { Stat(stringResource(R.string.h_score), "$it") }
            fun mins(stage: SleepStage) = n.stages.filter { it.stage == stage }.sumOf { (it.end - it.start).toInt() } / 60
            listOf(
                Triple(SleepStage.DEEP, R.string.h_deep, s.deepMin ?: mins(SleepStage.DEEP)),
                Triple(SleepStage.LIGHT, R.string.h_light, s.lightMin ?: mins(SleepStage.LIGHT)),
                Triple(SleepStage.REM, R.string.h_rem, s.remMin ?: mins(SleepStage.REM)),
                Triple(SleepStage.AWAKE, R.string.h_awake, s.awakeMin ?: mins(SleepStage.AWAKE)),
            ).forEach { (stage, label, minutes) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(shape = CircleShape, color = stageColor(stage), modifier = Modifier.size(10.dp)) {}
                    Spacer(Modifier.width(6.dp))
                    Stat(stringResource(label), duration(minutes))
                }
            }
            s.avgHr?.let { Stat(stringResource(R.string.h_avg_hr), "$it bpm") }
            s.avgSpo2?.let { Stat(stringResource(R.string.h_spo2), "$it%") }
        }
    }
}

// ---------------------------------------------------------------- Workouts

private fun LazyListScope.workoutItems(workouts: List<HealthStore.Workout>?, gps: club.touchtech.openmemeband.health.PhoneGps.State, vm: HealthViewModel) {
    if (gps.active || gps.note != null) item { LiveWorkoutCard(gps) }
    if (workouts == null) return
    if (workouts.isEmpty()) {
        item { SectionCard(stringResource(R.string.h_no_workouts_title)) { NoteText(stringResource(R.string.h_no_workouts_body)) } }
        return
    }
    workouts.forEach { w -> item(key = "w${w.start}") { WorkoutCard(w, vm) } }
}

@Composable
private fun LiveWorkoutCard(gps: club.touchtech.openmemeband.health.PhoneGps.State) {
    SectionCard(stringResource(if (gps.active) R.string.h_workout_live else R.string.h_workout_gps)) {
        gps.note?.let { NoteText(it) }
        if (gps.active) {
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Stat(stringResource(R.string.h_fixes), gps.fixes.fmt())
                gps.heartRate?.let { Stat(stringResource(R.string.h_heart_rate), "$it bpm") }
                gps.distanceM?.let { Stat(stringResource(R.string.h_distance), km(it)) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WorkoutCard(w: HealthStore.Workout, vm: HealthViewModel) {
    var open by rememberSaveable { mutableStateOf(false) }
    val sport = Sports.of(w)
    Card(
        modifier = Modifier.fillMaxWidth().animateContentSize(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        onClick = { open = !open },
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(sport.name, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            Text(
                DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).format(Instant.ofEpochSecond(w.start).atZone(ZoneId.systemDefault())),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Stat(stringResource(R.string.h_duration), duration(((w.durationS ?: (w.end - w.start).toInt()) + 30) / 60))
                w.distanceM?.let { Stat(stringResource(R.string.h_distance), km(it)) }
                w.kcal?.let { Stat(stringResource(R.string.h_kcal), it.fmt()) }
                w.avgHr?.let { Stat(stringResource(R.string.h_avg_hr), "$it") }
            }
            if (open) WorkoutDetail(w, vm)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WorkoutDetail(w: HealthStore.Workout, vm: HealthViewModel) {
    val detail by produceState<Pair<List<HealthStore.Sample>, List<HealthStore.Point>>?>(null, w.start) { value = vm.workoutDetail(w.start) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        w.maxHr?.let { Stat(stringResource(R.string.h_max_hr), "$it") }
        w.steps?.let { Stat(stringResource(R.string.h_steps), it.fmt()) }
        w.avgPaceS?.let { Stat(stringResource(R.string.h_pace), "${it / 60}:${"%02d".format(it % 60)} /km") }
        w.avgCadence?.let { Stat(stringResource(R.string.h_cadence), "$it") }
        w.ascentM?.let { Stat(stringResource(R.string.h_ascent), "$it m") }
        w.effect?.let { Stat(stringResource(R.string.h_effect), String.format(locale(), "%.1f", it)) }
        w.load?.let { Stat(stringResource(R.string.h_load), "$it") }
    }
    val (samples, route) = detail ?: return
    val hr = samples.mapNotNull { s -> s.hr?.let { s.time to it } }
    if (hr.size > 1) SeriesChart(hr, stringResource(R.string.h_heart_rate))
    if (route.size > 1) {
        RouteSketch(route, stringResource(R.string.h_route))
        if (w.phoneGps) NoteText(stringResource(R.string.h_route_phone))
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (route.size > 1) FilledTonalButton(onClick = { vm.shareRoute(w.start, RouteExport.Format.GPX) }) { Text(stringResource(R.string.h_export_gpx)) }
        OutlinedButton(onClick = { vm.shareRoute(w.start, RouteExport.Format.TCX) }) { Text(stringResource(R.string.h_export_tcx)) }
        OutlinedButton(onClick = { vm.shareRoute(w.start, RouteExport.Format.FIT) }) { Text(stringResource(R.string.h_export_fit)) }
    }
}

// ---------------------------------------------------------------- Settings

@Composable
private fun HealthConnectCard(vm: HealthViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val status by vm.healthConnect.collectAsStateWithLifecycle()
    val tick = rememberResumeTick()
    var enabled by remember { mutableStateOf(vm.healthConnectEnabled) }
    val availability = remember(tick) { vm.healthConnectAvailability() }
    val granted by produceState(emptySet<String>(), tick, status) { value = vm.healthConnectGranted() }
    val launcher = rememberLauncherForActivityResult(HealthConnectExport.permissionContract()) { result ->
        if (result.isNotEmpty()) {
            enabled = true
            vm.setHealthConnect(true)
        }
    }
    SectionCard(stringResource(R.string.h_hc_title)) {
        when (availability) {
            HealthConnectExport.Availability.AVAILABLE -> {
                SwitchRow(stringResource(R.string.h_hc_switch), stringResource(R.string.h_hc_switch_sub), checked = enabled && granted.isNotEmpty()) { on ->
                    if (on && granted.isEmpty()) {
                        launcher.launch(HealthConnectExport.PERMISSIONS)
                    } else {
                        enabled = on
                        vm.setHealthConnect(on)
                    }
                }
                if (granted.isNotEmpty() && granted.size < HealthConnectExport.PERMISSIONS.size) {
                    NoteText(stringResource(R.string.h_hc_partial, granted.size, HealthConnectExport.PERMISSIONS.size))
                }
                status.lastResult?.let { NoteText(it) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = { vm.exportNow() }, enabled = granted.isNotEmpty() && !status.running) { Text(stringResource(R.string.h_hc_export)) }
                    OutlinedButton(onClick = {
                        if (granted.size < HealthConnectExport.PERMISSIONS.size) {
                            launcher.launch(HealthConnectExport.PERMISSIONS)
                        } else {
                            runCatching { context.startActivity(Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS)) }
                        }
                    }) { Text(stringResource(if (granted.size < HealthConnectExport.PERMISSIONS.size) R.string.h_hc_permissions else R.string.h_hc_open)) }
                }
                if (granted.isNotEmpty()) {
                    NoteText(stringResource(R.string.h_hc_export_all_note))
                    OutlinedButton(onClick = { vm.exportAllHistory() }, enabled = !status.running) { Text(stringResource(R.string.h_hc_export_all)) }
                }
            }
            HealthConnectExport.Availability.NEEDS_UPDATE, HealthConnectExport.Availability.UNAVAILABLE -> {
                NoteText(stringResource(R.string.h_hc_missing))
                if (!HealthConnectExport.builtIn) {
                    FilledTonalButton(onClick = {
                        scope.launch {
                            runCatching {
                                context.startActivity(
                                    Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=com.google.android.apps.healthdata")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            }
                        }
                    }) { Text(stringResource(R.string.h_hc_get)) }
                }
            }
        }
    }
}

@Composable
private fun PhoneGpsCard(vm: HealthViewModel) {
    val context = LocalContext.current
    val tick = rememberResumeTick()
    var enabled by remember { mutableStateOf(vm.phoneGpsEnabled) }
    var refresh by remember { mutableIntStateOf(0) }
    val fineLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh++ }
    val backgroundLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh++ }
    val fine = remember(tick, refresh) { context.granted(Manifest.permission.ACCESS_FINE_LOCATION) }
    val background = remember(tick, refresh) { context.granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION) }
    SectionCard(stringResource(R.string.h_gps_title)) {
        SwitchRow(stringResource(R.string.h_gps_switch), stringResource(R.string.h_gps_switch_sub), checked = enabled) {
            enabled = it
            vm.setPhoneGps(it)
        }
        if (enabled) {
            when {
                !fine -> {
                    NoteText(stringResource(R.string.h_gps_need_location), error = true)
                    FilledTonalButton(onClick = {
                        fineLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                    }) { Text(stringResource(R.string.h_gps_allow)) }
                }
                !background -> {
                    NoteText(stringResource(R.string.h_gps_need_background))
                    FilledTonalButton(onClick = {
                        // Android sends this to the app's location settings page ("Allow all the time").
                        runCatching { backgroundLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) }.onFailure {
                            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
                        }
                    }) { Text(stringResource(R.string.h_gps_allow_always)) }
                }
                else -> NoteText(stringResource(R.string.h_gps_ready))
            }
        }
    }
}

@Composable
private fun DataCard(vm: HealthViewModel) {
    val counts by produceState<Map<String, Int>?>(null) { value = vm.counts() }
    SectionCard(stringResource(R.string.h_data_title)) {
        NoteText(stringResource(R.string.h_data_body))
        counts?.let { c ->
            NoteText(
                stringResource(
                    R.string.h_data_counts,
                    c["raw_files"] ?: 0, c["minutes"] ?: 0, c["sleep"] ?: 0, c["workouts"] ?: 0,
                ),
            )
        }
        FilledTonalButton(onClick = vm::shareCsv) { Text(stringResource(R.string.h_data_csv)) }
        NoteText(stringResource(R.string.h_data_csv_note))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = vm::reparse) { Text(stringResource(R.string.h_data_reparse)) }
            OutlinedButton(onClick = vm::shareRawFiles) { Text(stringResource(R.string.h_data_share)) }
        }
    }
}

@Composable
private fun ImportCard(vm: HealthViewModel) {
    val state by vm.importState.collectAsStateWithLifecycle()
    var picked by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var password by remember { mutableStateOf("") }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        picked = uris
    }
    SectionCard(stringResource(R.string.h_import_title)) {
        NoteText(stringResource(R.string.h_import_body))
        when {
            state.running -> {
                Text(state.step ?: "", style = MaterialTheme.typography.bodyMedium)
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                NoteText(stringResource(R.string.h_import_progress, state.records))
            }
            else -> {
                state.result?.let { NoteText(it) }
                state.error?.let { NoteText(it, error = true) }
                FilledTonalButton(onClick = {
                    launcher.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream", "text/csv", "text/comma-separated-values"))
                }) { Text(stringResource(R.string.h_import_choose)) }
            }
        }
    }
    if (picked.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { picked = emptyList(); password = "" },
            title = { Text(stringResource(R.string.h_import_password_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.h_import_password_body), style = MaterialTheme.typography.bodyMedium)
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        singleLine = true,
                        label = { Text(stringResource(R.string.h_import_password)) },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.importMiFitness(picked, password.toCharArray())
                    picked = emptyList()
                    password = ""
                }) { Text(stringResource(R.string.h_import_start)) }
            },
            dismissButton = { TextButton(onClick = { picked = emptyList(); password = "" }) { Text(stringResource(android.R.string.cancel)) } },
        )
    }
}
