package club.touchtech.openmemeband.ui.workouts

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColor
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDp
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.health.ActivitySyncer
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.PhoneGps
import club.touchtech.openmemeband.health.RouteExport
import club.touchtech.openmemeband.health.SportCodes
import club.touchtech.openmemeband.health.Sports
import club.touchtech.openmemeband.ui.LocalUnits
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.TabHeader
import club.touchtech.openmemeband.ui.components.TabScreen
import club.touchtech.openmemeband.ui.components.chartCard
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb
import kotlinx.coroutines.delay

/** No card open (the user closed it). */
private const val NONE = -1L

/** The default: the newest workout in the list is open. */
private const val NEWEST = 0L

@Composable
fun WorkoutsTab(health: HealthViewModel = viewModel(), vm: WorkoutsViewModel = viewModel()) {
    val n = nav
    val context = LocalContext.current
    val workouts by health.workouts.collectAsStateWithLifecycle()
    val gps by health.gps.collectAsStateWithLifecycle()
    val sync by health.sync.collectAsStateWithLifecycle()
    val link by context.bandManager.link.collectAsStateWithLifecycle()
    val connected = link is LinkState.Connected
    LaunchedEffect(connected) { if (connected) health.syncIfStale() }

    var filter by rememberSaveable { mutableStateOf<String?>(null) }
    var openKey by rememberSaveable { mutableLongStateOf(NEWEST) }
    var picking by remember { mutableStateOf(false) }

    val all = workouts
    // Each type once, with its sport for the icon and group; groups in the table's order.
    val sports = remember(all) { all.orEmpty().map { Sports.of(it) }.distinctBy { it.name } }
    val activeSport = sports.firstOrNull { it.name == filter }
    val active = activeSport?.name
    val shown = remember(all, active) { all?.filter { active == null || Sports.of(it).name == active } }
    val open = when (openKey) {
        NONE -> null
        NEWEST -> shown?.firstOrNull()?.start
        else -> openKey
    }

    TabScreen {
        item(key = "header") {
            TabHeader(
                title = stringResource(R.string.tab_workouts),
                subtitle = syncedText(sync),
                trailing = {
                    if (sports.size > 1) {
                        FilterChip(activeSport?.let { stringResource(it.nameRes) } ?: stringResource(R.string.workouts_filter_all)) { picking = true }
                    }
                },
            )
        }
        if (gps.active) item(key = "live") { LiveCard(gps) }
        when {
            all == null || shown == null -> Unit
            all.isEmpty() -> item(key = "empty") { EmptyCard() }
            else -> shown.forEachIndexed { i, w ->
                item(key = w.start) {
                    val isOpen = w.start == open
                    val previousIsRow = i > 0 && shown[i - 1].start != open
                    WorkoutCard(
                        w = w,
                        open = isOpen,
                        tight = !isOpen && previousIsRow,
                        vm = vm,
                        onExpand = { openKey = w.start },
                        onCollapse = { openKey = NONE },
                        onOpen = { n.push(Route.Workout(w.start)) },
                        onShare = health::shareRoute,
                    )
                }
            }
        }
    }

    if (picking) {
        OmbSheet(onDismiss = { picking = false }) {
            Text(stringResource(R.string.workouts_filter_title), style = Omb.text.sheetTitle, color = Omb.colors.text)
            RowGroup {
                row {
                    TypeOption(stringResource(R.string.workouts_filter_all), null, selected = active == null) {
                        filter = null
                        openKey = NEWEST
                        picking = false
                    }
                }
            }
            val groups = sports.groupBy { it.category }.toSortedMap()
            groups.forEach { (category, members) ->
                // A heading only helps once there is more than one group.
                if (groups.size > 1) SectionTitle(stringResource(categoryName(category)))
                RowGroup {
                    members.forEach { sport ->
                        row {
                            TypeOption(stringResource(sport.nameRes), sportIcon(sport), selected = active == sport.name) {
                                filter = sport.name
                                openKey = NEWEST
                                picking = false
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- Header

@Composable
private fun syncedText(sync: ActivitySyncer.Status): String {
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(30_000)
            value = System.currentTimeMillis()
        }
    }
    if (sync.running) return stringResource(R.string.workouts_syncing)
    val last = sync.lastSyncMillis ?: return stringResource(R.string.h_never_synced)
    val minutes = ((now - last) / 60_000).coerceAtLeast(0)
    return when {
        minutes < 1 -> stringResource(R.string.workouts_synced_now)
        minutes < 60 -> stringResource(R.string.workouts_synced_min, minutes.toInt())
        minutes < 24 * 60 -> stringResource(R.string.workouts_synced_hours, (minutes / 60).toInt())
        else -> stringResource(R.string.workouts_synced_on, dayName(last / 1000))
    }
}

@Composable
private fun FilterChip(label: String, onClick: () -> Unit) {
    Row(
        Modifier
            .heightIn(min = 36.dp)
            .clip(CircleShape)
            .background(Omb.colors.surfaceContainer)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = 12.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(painterResource(R.drawable.ic_tune), null, Modifier.size(16.dp), tint = Omb.colors.text)
        Text(label, style = Omb.text.chip, color = Omb.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun TypeOption(label: String, icon: Int?, selected: Boolean, onClick: () -> Unit) {
    ListRow(
        title = label,
        onClick = onClick,
        leading = icon?.let { { IconTile(it) } },
        trailing = if (selected) {
            { Icon(painterResource(R.drawable.ic_check), null, tint = Omb.colors.primary) }
        } else {
            null
        },
    )
}

// ---------------------------------------------------------------- Live

@Composable
private fun LiveCard(gps: PhoneGps.State) {
    val c = Omb.colors
    val sport = gps.sport?.let { SportCodes.byCode(it)?.nameRes }?.let { stringResource(it) } ?: stringResource(R.string.workouts_live_workout)
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.hero).background(c.primary).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    Modifier
                        .height(24.dp)
                        .clip(CircleShape)
                        .background(if (c.isDark) c.onPrimary else c.sunContainer)
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        stringResource(R.string.workouts_live),
                        style = Omb.text.meta.copy(fontWeight = Omb.text.chip.fontWeight),
                        color = if (c.isDark) c.primary else c.onSunContainer,
                    )
                }
                Text(
                    stringResource(R.string.workouts_live_on_band, sport),
                    style = Omb.text.cardTitle.copy(fontSize = 17.sp),
                    color = c.onPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(painterResource(R.drawable.ic_phone_android), null, Modifier.size(16.dp), tint = c.onPrimary)
                Icon(painterResource(R.drawable.ic_gps_fixed), null, Modifier.size(16.dp), tint = c.onPrimary)
            }
        }
        val none = stringResource(R.string.workouts_none)
        val system = LocalUnits.current.system
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Figure(gps.heartRate?.toString() ?: none, stringResource(R.string.workouts_live_bpm), Omb.text.figureL, c.onPrimary, Modifier.weight(1f))
            Figure(gps.distanceM?.let { distance(it, system, 2) } ?: none, distanceUnit(system), Omb.text.figureL, c.onPrimary, Modifier.weight(1f))
            Figure(count(gps.fixes), stringResource(R.string.workouts_live_locations), Omb.text.figureL, c.onPrimary, Modifier.weight(1f))
        }
        if (gps.fixes == 0) Text(stringResource(R.string.workouts_live_waiting), style = Omb.text.rowSub, color = c.onPrimary)
    }
}

// ---------------------------------------------------------------- List

/** "45:10 · 412 kcal · avg 132": up to three of time, distance, calories and average heart rate. */
@Composable
private fun summaryLine(w: HealthStore.Workout): String = listOfNotNull(
    clock(w.seconds()),
    w.shownDistance()?.let { distanceWithUnit(it) },
    w.kcal?.takeIf { it > 0 }?.let { stringResource(R.string.workouts_value_kcal, count(it)) },
    w.avgHr?.takeIf { it > 0 }?.let { stringResource(R.string.workouts_value_avg, it) },
).take(3).joinToString(" · ")

/**
 * One workout in the list: a row that opens into the full card and folds back, both ways animated.
 * [tight] pulls a row up to the row above it (the designs' 8 dp between rows).
 */
@Composable
private fun WorkoutCard(
    w: HealthStore.Workout,
    open: Boolean,
    tight: Boolean,
    vm: WorkoutsViewModel,
    onExpand: () -> Unit,
    onCollapse: () -> Unit,
    onOpen: () -> Unit,
    onShare: (Long, RouteExport.Format) -> Unit,
) {
    val c = Omb.colors
    val transition = updateTransition(open, label = "workout")
    val corner by transition.animateDp(transitionSpec = { tween(FOLD_MS) }, label = "corner") { if (it) 32.dp else 20.dp }
    val container by transition.animateColor(transitionSpec = { tween(FOLD_MS) }, label = "container") { if (it) c.sunContainer else c.surfaceContainer }
    val pull by animateDpAsState(if (tight) 4.dp else 0.dp, tween(FOLD_MS), label = "pull")
    Box(Modifier.pullUp(pull).fillMaxWidth().clip(RoundedCornerShape(corner)).background(container)) {
        transition.AnimatedContent(
            transitionSpec = {
                // The card grows or shrinks to the new content while the old fades out and the new fades in.
                (fadeIn(tween(FOLD_MS - FADE_OUT_MS, delayMillis = FADE_OUT_MS)) togetherWith fadeOut(tween(FADE_OUT_MS)))
                    .using(SizeTransform(clip = false) { _, _ -> tween(FOLD_MS, easing = FastOutSlowInEasing) })
            },
        ) { isOpen ->
            if (isOpen) {
                ExpandedCard(w, vm, onCollapse, onOpen, onShare)
            } else {
                WorkoutRow(w, onExpand)
            }
        }
    }
}

private const val FOLD_MS = 300
private const val FADE_OUT_MS = 90

@Composable
private fun WorkoutRow(w: HealthStore.Workout, onClick: () -> Unit) {
    val c = Omb.colors
    val sport = Sports.of(w)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .clickable(onClickLabel = stringResource(R.string.workouts_expand), onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        IconTile(sportIcon(sport))
        Column(Modifier.weight(1f)) {
            Text(stringResource(sport.nameRes), style = Omb.text.rowTitle, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(whenText(w.start), style = Omb.text.meta.copy(fontWeight = Omb.text.rowSub.fontWeight), color = c.textSecondary)
            Text(summaryLine(w), style = Omb.text.rowSub.copy(fontWeight = Omb.text.meta.fontWeight), color = c.text)
        }
        Icon(painterResource(R.drawable.ic_expand_more), null, Modifier.size(22.dp), tint = c.textSecondary)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExpandedCard(
    w: HealthStore.Workout,
    vm: WorkoutsViewModel,
    onCollapse: () -> Unit,
    onOpen: () -> Unit,
    onShare: (Long, RouteExport.Format) -> Unit,
) {
    val c = Omb.colors
    val fg = c.onSunContainer
    val wash = c.surface.copy(alpha = if (c.isDark) 0.4f else 0.6f)
    val sport = Sports.of(w)
    val extras by produceState<WorkoutExtras?>(null, w) { value = vm.extras(w) }
    Column(
        Modifier
            .fillMaxWidth()
            .animateContentSize()
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Head: the titles open the full screen, the chevron folds the card.
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(onClickLabel = stringResource(R.string.workouts_details), role = Role.Button, onClick = onOpen),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(fg), contentAlignment = Alignment.Center) {
                    Icon(painterResource(sportIcon(sport)), null, Modifier.size(24.dp), tint = c.sunContainer)
                }
                Column(Modifier.weight(1f)) {
                    Text(stringResource(sport.nameRes), style = Omb.text.cardTitle.copy(fontSize = 17.sp), color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(whenText(w.start), style = Omb.text.rowSub, color = fg)
                }
            }
            Box(
                Modifier.size(40.dp).clip(CircleShape).clickable(onClickLabel = stringResource(R.string.workouts_collapse), role = Role.Button, onClick = onCollapse),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(R.drawable.ic_expand_less), stringResource(R.string.workouts_collapse), Modifier.size(24.dp), tint = fg)
            }
        }

        val system = LocalUnits.current.system
        // Headline figures: time, km/mi, kcal, avg bpm, in four equal columns.
        val figures = listOfNotNull(
            clock(w.seconds()) to stringResource(R.string.workouts_unit_time),
            w.shownDistance()?.let { distance(it, system) to distanceUnit(system) },
            w.kcal?.takeIf { it > 0 }?.let { count(it) to stringResource(R.string.workouts_unit_kcal) },
            w.avgHr?.takeIf { it > 0 }?.let { it.toString() to stringResource(R.string.workouts_unit_avg_bpm) },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            figures.forEach { (value, unit) -> Figure(value, unit, headlineFigure, fg, Modifier.weight(1f)) }
            repeat(4 - figures.size) { Spacer(Modifier.weight(1f)) }
        }

        val hr = extras?.heartRate.orEmpty()
        if (hr.size > 1) {
            val label = stringResource(R.string.h_heart_rate)
            Column(
                // Shaped background rather than a clip, so the chart's bubble can rise past the header.
                Modifier.fillMaxWidth().chartCard(OmbShapes.inner).background(wash, OmbShapes.inner).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(R.drawable.ic_favorite), null, Modifier.size(14.dp), tint = fg)
                    Text(label, style = Omb.text.rowSub.copy(fontWeight = Omb.text.chip.fontWeight), color = fg, modifier = Modifier.padding(start = 4.dp).weight(1f))
                    val max = w.maxHr ?: hr.maxOf { it.second }
                    Text(stringResource(R.string.workouts_hr_max, max), style = Omb.text.meta, color = fg)
                }
                HeartChart(hr, line = fg, fill = fg.copy(alpha = 0.12f), height = 56.dp, description = label, modifier = Modifier.fillMaxWidth(), workoutStart = w.start)
            }
        }

        val stats = workoutStats(w, listOf(Stat.PACE, Stat.CADENCE, Stat.ASCENT, Stat.STEPS, Stat.EFFECT, Stat.LOAD))
        if (stats.isNotEmpty()) StatGrid(stats, columns = 3, labelColor = fg, valueColor = fg, rowGap = 8.dp)

        val route = extras?.route.orEmpty()
        if (route.size > 1) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(width = 112.dp, height = 96.dp).clip(OmbShapes.inner).background(wash), contentAlignment = Alignment.Center) {
                    RouteDrawing(
                        route,
                        line = fg,
                        startDot = c.primary,
                        endDot = fg,
                        stroke = 4.dp,
                        dot = 6.dp,
                        inset = 8.dp,
                        description = stringResource(R.string.h_route),
                        modifier = Modifier.size(width = 92.dp, height = 80.dp),
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        stringResource(if (w.phoneGps) R.string.workouts_route_phone else R.string.workouts_route_band),
                        style = Omb.text.rowSub.copy(fontWeight = Omb.text.meta.fontWeight),
                        color = fg,
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        ShareButtons(w.start, hasRoute = true, color = fg, onShare = onShare)
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                PillButton(stringResource(R.string.workouts_details), onOpen, style = PillStyle.TEXT, content = fg)
            }
        } else {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(Modifier.weight(1f)) {
                    if (extras != null) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            ShareButtons(w.start, hasRoute = false, color = fg, onShare = onShare)
                        }
                    }
                }
                PillButton(stringResource(R.string.workouts_details), onOpen, style = PillStyle.TEXT, content = fg)
            }
        }
    }
}

// ---------------------------------------------------------------- Empty

@Composable
private fun EmptyCard() {
    val c = Omb.colors
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.surfaceContainer).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        IconTile(R.drawable.ic_nav_workouts, size = 48.dp)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.h_no_workouts_title), style = Omb.text.cardTitle, color = c.text)
            Text(stringResource(R.string.h_no_workouts_body), style = Omb.text.body, color = c.textSecondary)
        }
    }
}
