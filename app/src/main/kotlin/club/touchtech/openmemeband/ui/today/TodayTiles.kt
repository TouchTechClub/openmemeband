package club.touchtech.openmemeband.ui.today

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.GoalKind
import club.touchtech.openmemeband.protocol.activity.RealtimeStats
import club.touchtech.openmemeband.ui.components.InfoChip
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.chartCard
import club.touchtech.openmemeband.ui.components.corners
import club.touchtech.openmemeband.ui.health.DayData
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.theme.OmbType
import java.time.LocalTime

/** SpO2 below this counts as low (the designs' "Below 93%"). */
const val SPO2_LOW = 93

/** The health tiles under the goal card, for a column spaced like the tab's list. */
@Composable
fun HealthTiles(d: DayData, extras: DayExtras?, live: RealtimeStats?, isToday: Boolean, connected: Boolean, vm: TodayViewModel) {
    StepsTile(d, if (isToday) live else null, isToday, vm.target(GoalKind.STANDING))
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        HeartTile(d, if (isToday) live?.heartRate else null, isToday, connected, Modifier.weight(1f))
        StressTile(d, Modifier.weight(1f))
    }
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        SleepTile(extras?.night, extras?.nightScore, Modifier.weight(1f))
        Spo2Tile(d, Modifier.weight(1f))
    }
}

/**
 * The round "open" mark of a tile (surface at 60%). It sits right beside the tile's title, on the
 * side towards the middle of the grid: after it on the left-hand tiles, before it on the
 * right-hand ones, so the two columns mirror each other.
 */
@Composable
fun TileChevron(tint: Color, size: Dp = 24.dp, icon: Dp = 18.dp, solid: Boolean = false) {
    Box(
        Modifier.size(size).clip(CircleShape).background(if (solid) Omb.colors.surface else Omb.colors.surface.copy(alpha = 0.6f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(icon), tint = tint)
    }
}

@Composable
private fun Tile(color: Color, shape: Shape, modifier: Modifier, end: Boolean = false, onClick: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxHeight().clip(shape).background(color).clickable(role = Role.Button, onClick = onClick).padding(16.dp),
        horizontalAlignment = if (end) Alignment.End else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

@Composable
private fun TileTitle(@DrawableRes icon: Int, label: String, tint: Color, labelColor: Color = tint) {
    Icon(painterResource(icon), null, Modifier.size(18.dp), tint = tint)
    Text(label, style = Omb.text.tileLabel, color = labelColor)
}

@Composable
private fun StepsTile(d: DayData, live: RealtimeStats?, isToday: Boolean, standingTarget: Int) {
    val c = Omb.colors
    val navigator = nav
    val steps = d.activity.withLive(live).steps
    val standing = listOfNotNull(d.standingHours, live?.standingHours).maxOrNull()
    Column(
        Modifier
            .fillMaxWidth()
            .chartCard(OmbShapes.tile)
            .clip(OmbShapes.tile)
            .background(c.mintContainer)
            .clickable(role = Role.Button) { navigator.push(Route.MetricDetail(Metric.STEPS)) }
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TileTitle(R.drawable.ic_directions_walk, stringResource(R.string.h_steps), c.onMintContainer)
                    TileChevron(c.onMintContainer)
                }
                Text(steps?.let { formatInt(it) } ?: "—", style = OmbType.figureXL, color = c.onMintContainer)
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                d.distanceM?.let { InfoChip(formatDistance(it), R.drawable.ic_straighten, content = c.onMintContainer) }
                standing?.let { InfoChip(stringResource(R.string.today_stood, it, standingTarget), R.drawable.ic_accessibility, content = c.onMintContainer) }
            }
        }
        val now = if (isToday) LocalTime.now().hour else null
        val max = d.hourlySteps.filterNotNull().maxOrNull()?.coerceAtLeast(1) ?: 1
        val bars = d.hourlySteps.mapIndexed { i, v ->
            when {
                now != null && i > now -> Bar(null, c.onMintContainer.copy(alpha = 0.15f))
                now != null && i == now -> Bar((v ?: 0) / max.toFloat(), c.primary)
                else -> Bar((v ?: 0) / max.toFloat(), c.onMintContainer)
            }
        }
        val clock = rememberClock()
        // Hold and slide to read an hour; a plain tap still opens the steps screen.
        ChartWithAxis(c.onMintContainer) {
            Bars(bars, 64.dp, stringResource(R.string.h_steps_by_hour), tapToPick = false) { h ->
                if (now != null && h > now) {
                    null
                } else {
                    val v = d.hourlySteps[h]
                    stringResource(R.string.today_sub, clock.hour(h), if (v != null) stepsText(v) else stringResource(R.string.today_nothing_recorded))
                }
            }
        }
    }
}

@Composable
private fun HeartTile(d: DayData, liveHr: Int?, isToday: Boolean, connected: Boolean, modifier: Modifier) {
    val c = Omb.colors
    val navigator = nav
    val clock = rememberClock()
    val last = d.heartRate.lastOrNull()
    val value = liveHr ?: last?.second
    Tile(c.roseContainer, corners(32.dp, 32.dp, 64.dp, 32.dp), modifier, onClick = { navigator.push(Route.MetricDetail(Metric.HEART_RATE)) }) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TileTitle(R.drawable.ic_favorite, stringResource(R.string.today_heart), c.onRoseContainer)
            TileChevron(c.onRoseContainer)
            if (liveHr != null) Box(Modifier.size(8.dp).clip(CircleShape).background(c.onRoseContainer))
        }
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(value?.toString() ?: "—", style = OmbType.figureL, color = c.onRoseContainer)
            if (value != null) Text(stringResource(R.string.today_bpm), style = Omb.text.chip.copy(fontWeight = Omb.text.meta.fontWeight), color = c.onRoseContainer, modifier = Modifier.padding(bottom = 3.dp))
        }
        Sparkline(d.heartRate, c.onRoseContainer, stringResource(R.string.h_heart_rate))
        Spacer(Modifier.weight(1f))
        val meta = when {
            isToday && !connected && last != null -> stringResource(R.string.today_last_reading, clock.ofDay(d.date, last.first))
            d.restingHr != null && d.minHr != null && d.maxHr != null -> stringResource(R.string.today_heart_meta, d.restingHr, d.minHr, d.maxHr)
            d.restingHr != null -> stringResource(R.string.today_resting, d.restingHr)
            d.minHr != null && d.maxHr != null -> stringResource(R.string.today_range, d.minHr, d.maxHr)
            else -> stringResource(R.string.today_no_readings)
        }
        Text(meta, style = Omb.text.meta, color = c.onRoseContainer)
    }
}

/** Stress bands: 0–39 relaxed, 40–59 normal, 60–79 medium, 80+ high. */
@Composable
fun stressLevel(value: Int): String = stringResource(
    when {
        value < 40 -> R.string.today_stress_relaxed
        value < 60 -> R.string.today_stress_normal
        value < 80 -> R.string.today_stress_medium
        else -> R.string.today_stress_high
    },
)

@Composable
private fun StressTile(d: DayData, modifier: Modifier) {
    val c = Omb.colors
    val navigator = nav
    val avg = d.avgStress
    val last = d.stress.lastOrNull()?.second
    val value = avg ?: last
    Tile(c.sunContainer, corners(32.dp, 32.dp, 32.dp, 64.dp), modifier, end = true, onClick = { navigator.push(Route.MetricDetail(Metric.STRESS)) }) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End)) {
            TileChevron(c.onSunContainer)
            TileTitle(R.drawable.ic_bolt, stringResource(R.string.h_stress), c.onSunContainer)
        }
        Text(value?.toString() ?: "—", style = OmbType.figureL, color = c.onSunContainer)
        Sparkline(d.stress, c.onSunContainer, stringResource(R.string.h_stress))
        Spacer(Modifier.weight(1f))
        val locale = LocalConfiguration.current.locales[0]
        val min = d.stress.minOfOrNull { it.second }
        val max = d.stress.maxOfOrNull { it.second }
        val meta = when {
            value != null && min != null && max != null && min != max ->
                stringResource(R.string.today_stress_range_meta, stressLevel(value).replaceFirstChar { it.titlecase(locale) }, min, max)
            value != null -> stressLevel(value).replaceFirstChar { it.titlecase(locale) }
            else -> stringResource(R.string.today_no_readings)
        }
        Text(meta, style = Omb.text.meta, color = c.onSunContainer)
    }
}

@Composable
private fun SleepTile(night: club.touchtech.openmemeband.ui.health.SleepNight?, score: club.touchtech.openmemeband.health.NightScore?, modifier: Modifier) {
    val c = Omb.colors
    val navigator = nav
    val clock = rememberClock()
    Tile(c.primaryContainer, corners(32.dp, 64.dp, 32.dp, 32.dp), modifier, onClick = { navigator.push(Route.Sleep) }) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TileTitle(R.drawable.ic_bedtime, stringResource(R.string.h_sleep), c.onPrimaryContainer)
            TileChevron(c.onPrimaryContainer)
        }
        Text(
            night?.let { formatMinutes(TodayViewModel.asleep(it.session)) } ?: "—",
            style = OmbType.figureL,
            color = c.onPrimaryContainer,
            maxLines = 1,
        )
        if (night != null) MiniHypnogram(night.stages, night.session.start, night.session.end, stringResource(R.string.h_stages))
        Spacer(Modifier.weight(1f))
        val meta = when {
            night == null -> stringResource(R.string.today_no_sleep)
            score != null -> stringResource(
                R.string.today_sleep_meta,
                score.value,
                clock.at(night.session.start),
                clock.at(night.session.end),
            )
            else -> stringResource(R.string.today_time_range, clock.at(night.session.start), clock.at(night.session.end))
        }
        Text(meta, style = Omb.text.meta, color = c.onPrimaryContainer)
    }
}

@Composable
private fun Spo2Tile(d: DayData, modifier: Modifier) {
    val c = Omb.colors
    val navigator = nav
    val clock = rememberClock()
    val value = d.avgSpo2
    Tile(c.surfaceContainer, corners(64.dp, 32.dp, 32.dp, 32.dp), modifier, end = true, onClick = { navigator.push(Route.MetricDetail(Metric.SPO2)) }) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End)) {
            TileChevron(c.primary, solid = true)
            TileTitle(R.drawable.ic_water_drop, stringResource(R.string.today_spo2), c.primary, c.text)
        }
        Text(value?.let { stringResource(R.string.today_percent, it) } ?: "—", style = OmbType.figureL, color = c.text)
        // The last ten hours with readings, as dots scaled 85–100 %.
        val hours = d.spo2.groupBy { it.first / 3600 }.toSortedMap().values.map { v -> v.map { it.second }.average() }.takeLast(10)
        if (hours.isNotEmpty()) {
            Row(Modifier.height(34.dp), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.Bottom) {
                hours.forEach { v ->
                    val h = (8 + (v - 85).coerceIn(0.0, 15.0) / 15.0 * 26).dp
                    Box(Modifier.width(7.dp).height(h).clip(CircleShape).background(if (v < SPO2_LOW) c.primary.copy(alpha = 0.35f) else c.primary))
                }
            }
        }
        Spacer(Modifier.weight(1f))
        val lowest = d.spo2.minByOrNull { it.second }
        Text(
            lowest?.let { stringResource(R.string.today_spo2_meta, it.second, clock.ofDay(d.date, it.first)) } ?: stringResource(R.string.today_no_readings),
            style = Omb.text.meta,
            color = c.textSecondary,
        )
    }
}
