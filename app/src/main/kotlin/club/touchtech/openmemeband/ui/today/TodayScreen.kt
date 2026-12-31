package club.touchtech.openmemeband.ui.today

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features.UnitSystem
import club.touchtech.openmemeband.health.ActivitySyncer
import club.touchtech.openmemeband.ui.components.ConnectionBanner
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.TabHeader
import club.touchtech.openmemeband.ui.components.TabScreen
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.nav.Tab
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.theme.OmbType
import club.touchtech.openmemeband.ui.trends.icon
import club.touchtech.openmemeband.ui.update.UpdateCard
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.delay

/**
 * The Today tab: the day's goals, then a tile per health metric. Swipe the goals and tiles
 * sideways to step through days (never past today); the week strip follows.
 */
@Composable
fun TodayTab(health: HealthViewModel = viewModel(), vm: TodayViewModel = viewModel()) {
    val navigator = nav
    val link by vm.link.collectAsStateWithLifecycle()
    val connected = link is LinkState.Connected
    val battery by vm.battery.collectAsStateWithLifecycle()
    val day by health.day.collectAsStateWithLifecycle()
    val live by health.live.collectAsStateWithLifecycle()
    val sync by health.sync.collectAsStateWithLifecycle()
    val strip by vm.strip.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val showStarNudge by vm.showStarNudge.collectAsStateWithLifecycle()
    LaunchedEffect(day) { vm.setDay(day) }
    WarmNeighbourDays(health, vm, day)
    LaunchedEffect(connected) { if (connected) health.syncIfStale() }
    val today = LocalDate.now()
    LiveWatch(health, connected && day == today)
    var editing by rememberSaveable { mutableStateOf(false) }

    TabScreen {
        item(key = "header") {
            Column {
                TabHeader(
                    title = dayTitle(day),
                    subtitle = syncLine(sync, connected),
                    trailing = { BandButton(battery, connected) { navigator.select(Tab.BAND) } },
                )
                Box(Modifier.height(14.dp))
                WeekStrip(strip, day, settings.dailyGoals, settings.unitSystem, settings.distanceGoalUnit, live) { health.shiftDay(ChronoUnit.DAYS.between(day, it)) }
                ConnectionBanner(Modifier.padding(top = 14.dp))
                UpdateCard(Modifier.padding(top = 14.dp))
                MakeItYoursCard(Modifier.padding(top = 14.dp))
                if (showStarNudge) StarNudgeCard(onDone = vm::starNudgeDone, modifier = Modifier.padding(top = 14.dp))
            }
        }
        item(key = "days") {
            // A fresh pager should the tab stay open past midnight, so its last page is always today.
            key(today) {
                val pager = rememberPagerState(initialPage = Period.DAY.pageOf(day, today)) { Period.DAY.pages }
                SyncDayPager(pager, day, today) { d -> health.shiftDay(ChronoUnit.DAYS.between(health.day.value, d)) }
                HorizontalPager(pager, Modifier.fillMaxWidth().fullBleed(16.dp), key = { it }, verticalAlignment = Alignment.Top) { page ->
                    val date = Period.DAY.startAt(page, today)
                    val isToday = date == today
                    val d = dayDataOf(health, date)
                    val dayExtras = dayExtrasOf(vm, date)
                    val dayLive = live.takeIf { isToday }
                    // Until the day's extras load, the strip already knows its goal inputs.
                    val stored = dayExtras?.inputs ?: strip?.firstOrNull { it.date == date }?.inputs ?: GoalInputs.EMPTY
                    val inputs = if (isToday) stored.withLive(dayLive) else stored
                    val progress = inputs.progress(settings.dailyGoals, settings.unitSystem, settings.distanceGoalUnit)
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        GoalCard(
                            progress = progress,
                            headline = goalHeadline(progress, isToday, inputs.hasData || dayLive != null, settings.unitSystem),
                            distanceGoalUnit = settings.distanceGoalUnit,
                            displaySystem = settings.unitSystem,
                            onEdit = { editing = true },
                        )
                        when {
                            d == null -> Unit
                            !d.hasData && dayLive == null && dayExtras?.night == null -> EmptyDay()
                            else -> HealthTiles(d, dayExtras, dayLive, isToday, connected, vm)
                        }
                        dayExtras?.readiness?.takeIf { it.hasHrv }?.let { ReadinessCard(it) }
                    }
                }
            }
        }
    }
    if (editing) DailyGoalsSheet(vm, onDismiss = { editing = false })
}

/** Lets the pager run to the screen edges past the list's [gutter], so pages slide in from the edge. */
private fun Modifier.fullBleed(gutter: Dp) = layout { measurable, constraints ->
    val extra = gutter.roundToPx() * 2
    val placeable = measurable.measure(constraints.copy(minWidth = constraints.minWidth + extra, maxWidth = constraints.maxWidth + extra))
    layout(placeable.width - extra, placeable.height) { placeable.place(-gutter.roundToPx(), 0) }
}

/** Asks the band for live steps and heart rate while [on] and the app is in front. */
@Composable
fun LiveWatch(health: HealthViewModel, on: Boolean) {
    val state by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val active = on && state.isAtLeast(Lifecycle.State.STARTED)
    DisposableEffect(active) {
        if (active) health.watchLive(true)
        onDispose { if (active) health.watchLive(false) }
    }
}

/** "Synced 4 min ago" while connected; "Last synced 13:58" while not. */
@Composable
private fun syncLine(sync: ActivitySyncer.Status, connected: Boolean): String {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            now = System.currentTimeMillis()
        }
    }
    val clock = rememberClock()
    val last = sync.lastSyncMillis
    return when {
        sync.running -> stringResource(R.string.today_syncing)
        last == null -> stringResource(R.string.h_never_synced)
        !connected -> {
            val date = Instant.ofEpochMilli(last).atZone(ZoneId.systemDefault()).toLocalDate()
            val time = clock.at(last / 1000)
            if (date == LocalDate.now()) stringResource(R.string.today_last_synced, time) else stringResource(R.string.today_last_synced_on, dayName(date), time)
        }
        else -> {
            val minutes = ((now - last) / 60_000).toInt().coerceAtLeast(0)
            when {
                minutes < 1 -> stringResource(R.string.today_synced_now)
                minutes < 60 -> pluralStringResource(R.plurals.today_synced_min_ago, minutes, minutes)
                else -> stringResource(R.string.today_synced_at, clock.at(last / 1000))
            }
        }
    }
}

/** The watch button with the battery badge; opens the Band tab. */
@Composable
private fun BandButton(battery: Int?, connected: Boolean, onClick: () -> Unit) {
    val c = Omb.colors
    val description = if (battery != null) stringResource(R.string.today_band_button_battery, battery) else stringResource(R.string.today_band_button)
    Box(Modifier.size(48.dp)) {
        Box(
            Modifier
                .size(48.dp)
                .clip(OmbShapes.small)
                .background(c.primaryContainer)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = description },
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.ic_nav_band), null, Modifier.size(24.dp), tint = c.onPrimaryContainer)
        }
        if (battery != null) {
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = 6.dp, y = 6.dp)
                    .height(20.dp)
                    .clip(CircleShape)
                    .background(if (connected) c.primary else c.textSecondary)
                    .padding(horizontal = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(battery.toString(), style = Omb.text.meta, color = if (connected) c.onPrimary else c.surface)
            }
        }
    }
}

/** The last seven days; the selected one is a primary pill. Dots: one per goal, filled when met. */
@Composable
private fun WeekStrip(
    strip: List<StripDay>?,
    selected: LocalDate,
    goals: List<club.touchtech.openmemeband.features.DailyGoal>,
    unitSystem: UnitSystem,
    distanceGoalUnit: UnitSystem,
    live: club.touchtech.openmemeband.protocol.activity.RealtimeStats?,
    onSelect: (LocalDate) -> Unit,
) {
    val c = Omb.colors
    val today = LocalDate.now()
    val days = strip ?: (6L downTo 0L).map { StripDay(today.minusDays(it), GoalInputs.EMPTY) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        days.forEach { sd ->
            val on = sd.date == selected
            val inputs = if (sd.date == today) sd.inputs.withLive(live) else sd.inputs
            val met = inputs.progress(goals, unitSystem, distanceGoalUnit).map { it.met }
            Column(
                Modifier
                    .width(46.dp)
                    .clip(CircleShape)
                    .background(if (on) c.primary else androidx.compose.ui.graphics.Color.Transparent)
                    .clickable(role = Role.Tab) { onSelect(sd.date) }
                    .semantics { this.selected = on }
                    .padding(top = 6.dp, bottom = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(weekdayLetter(sd.date), style = Omb.text.meta, color = if (on) c.onPrimary else c.textSecondary)
                Text(
                    sd.date.dayOfMonth.toString(),
                    style = OmbType.chip.copy(fontSize = 17.sp, lineHeight = 20.sp),
                    color = if (on) c.onPrimary else c.text,
                    textAlign = TextAlign.Center,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    met.forEach { done ->
                        val dot = when {
                            on && done -> if (c.isDark) c.onPrimary else c.sunContainer
                            on -> c.onPrimary.copy(alpha = 0.3f)
                            done -> c.primary
                            else -> c.primary.copy(alpha = if (c.isDark) 0.25f else 0.2f)
                        }
                        Box(Modifier.size(6.dp).clip(CircleShape).background(dot))
                    }
                }
            }
        }
    }
}

/** The primary goal card: headline sentence, edit button, up to three rings. */
@Composable
private fun GoalCard(
    progress: List<GoalProgress>,
    headline: String,
    distanceGoalUnit: UnitSystem,
    displaySystem: UnitSystem,
    onEdit: () -> Unit,
) {
    val c = Omb.colors
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.hero).background(c.primary).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
            Text(headline, style = Omb.text.hero, color = c.onPrimary, modifier = Modifier.weight(1f))
            val editLabel = stringResource(R.string.today_edit_goals)
            Box(
                Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(c.onPrimary.copy(alpha = 0.15f))
                    .clickable(role = Role.Button, onClick = onEdit)
                    .semantics { contentDescription = editLabel },
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(R.drawable.ic_edit), null, Modifier.size(18.dp), tint = c.onPrimary)
            }
        }
        if (progress.isNotEmpty()) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                progress.forEach { p -> GoalRingTile(p, distanceGoalUnit, displaySystem, Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun GoalRingTile(p: GoalProgress, distanceGoalUnit: UnitSystem, displaySystem: UnitSystem, modifier: Modifier) {
    val c = Omb.colors
    val locale = LocalConfiguration.current.locales[0]
    val met = p.met
    val bg = when {
        met && c.isDark -> c.onPrimary
        met -> c.sunContainer
        else -> c.onPrimary.copy(alpha = if (c.isDark) 0.10f else 0.12f)
    }
    val fg = if (met) c.onSunContainer else c.onPrimary
    val track = when {
        met && c.isDark -> c.primary.copy(alpha = 0.2f)
        met -> c.onSunContainer.copy(alpha = 0.2f)
        else -> c.onPrimary.copy(alpha = 0.2f)
    }
    val arc = when {
        met -> c.onSunContainer
        c.isDark -> c.onPrimary
        else -> c.sunContainer
    }
    Column(
        modifier.clip(RoundedCornerShape(24.dp)).background(bg).padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            GoalRing(p.fraction, track, arc)
            Icon(painterResource(if (met) R.drawable.ic_check else p.goal.kind.icon()), null, Modifier.size(22.dp), tint = fg)
        }
        Text(p.figure(locale), style = OmbType.figureL.copy(fontSize = 26.sp, letterSpacing = (-0.65).sp), color = fg, maxLines = 1)
        Text(goalOf(p.goal, distanceGoalUnit, displaySystem), style = Omb.text.meta, color = fg, maxLines = 1, textAlign = TextAlign.Center)
    }
}

@Composable
private fun EmptyDay() {
    val c = Omb.colors
    Column(
        Modifier.fillMaxWidth().padding(top = 0.dp).clip(OmbShapes.group).background(c.surfaceContainer).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(stringResource(R.string.h_no_data_title), style = Omb.text.cardTitle, color = c.text)
        Text(stringResource(R.string.h_no_data_body), style = Omb.text.body, color = c.textSecondary)
    }
}
