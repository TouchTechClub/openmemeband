package club.touchtech.openmemeband.ui.trends

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.DailyGoal
import club.touchtech.openmemeband.features.GoalKind
import club.touchtech.openmemeband.features.UnitSystem
import club.touchtech.openmemeband.features.Units
import club.touchtech.openmemeband.protocol.activity.SleepInsights
import club.touchtech.openmemeband.ui.LocalUnits
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.Segmented
import club.touchtech.openmemeband.ui.components.TabHeader
import club.touchtech.openmemeband.ui.components.chartCard
import club.touchtech.openmemeband.ui.components.corners
import club.touchtech.openmemeband.ui.components.formatClockMinute
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb
import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlinx.coroutines.launch

/** How far back the pager goes: about ten years of weeks or 30-day periods. */
private fun pageCount(range: TrendRange) = if (range == TrendRange.WEEK) 520 else 120

/**
 * Week or month trends, one period per page: swipe right for earlier periods, left for later
 * ones (or use the arrows). The latest page is the period ending today.
 */
@Composable
fun TrendsTab() {
    val health: HealthViewModel = viewModel()
    val features: FeaturesViewModel = viewModel()
    val sync by health.sync.collectAsStateWithLifecycle()
    val settings by features.settings.collectAsStateWithLifecycle()
    val connected = bandConnected()
    LaunchedEffect(connected) { if (connected) health.syncIfStale() }
    val syncLine = syncText(sync, lower = true)
    val week = stringResource(R.string.h_trend_week)
    val month = stringResource(R.string.h_trend_month)
    var range by rememberSaveable { mutableStateOf(TrendRange.WEEK) }
    val today = LocalDate.now()
    val goals = settings.dailyGoals
    val stepGoal = goals.firstOrNull { it.kind == GoalKind.STEPS }?.target ?: settings.profile?.goalSteps ?: 8_000

    Column(Modifier.fillMaxSize().background(Omb.colors.surface).windowInsetsPadding(WindowInsets.statusBars)) {
        Box(Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp)) {
            TabHeader(stringResource(R.string.tab_trends), subtitle = null) {
                Segmented(options = listOf(TrendRange.WEEK to week, TrendRange.MONTH to month), selected = range, onSelect = { range = it })
            }
        }
        // A new range starts again on the period ending today.
        key(range) {
            val count = pageCount(range)
            val pager = rememberPagerState(initialPage = count - 1) { count }
            val scope = rememberCoroutineScope()
            HorizontalPager(
                state = pager,
                modifier = Modifier.fillMaxSize(),
                beyondViewportPageCount = 1,
                verticalAlignment = Alignment.Top,
            ) { p ->
                val back = count - 1 - p
                TrendsPage(
                    range = range,
                    end = today.minusDays(back.toLong() * range.days),
                    back = back,
                    syncLine = syncLine,
                    goals = goals,
                    distanceGoalUnit = settings.distanceGoalUnit,
                    stepGoal = stepGoal,
                    onShift = { d -> scope.launch { pager.animateScrollToPage((p + d).coerceIn(0, count - 1)) } },
                )
            }
        }
    }
}

@Composable
private fun TrendsPage(
    range: TrendRange,
    end: LocalDate,
    back: Int,
    syncLine: String,
    goals: List<DailyGoal>,
    distanceGoalUnit: UnitSystem,
    stepGoal: Int,
    onShift: (Int) -> Unit,
) {
    val vm: TrendsViewModel = viewModel()
    val navigator = nav
    val data by remember(range, end) { vm.page(range, end) }.collectAsStateWithLifecycle()
    var info by remember { mutableStateOf<MetricInfo?>(null) }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "period") { PeriodRow(range, end, back, syncLine, onShift) }
        val page = data ?: return@LazyColumn
        val t = page.trends
        val empty = t.days.all { it.steps == null && it.sleepMin == null && it.restingHr == null && it.avgStress == null && it.avgSpo2 == null && it.activeKcal == null }
        if (empty) {
            item(key = "empty") { EmptyCard() }
            return@LazyColumn
        }
        if (goals.isNotEmpty()) item(key = "goals") { GoalsCard(goalDays(goals, page, distanceGoalUnit), t.range) }
        val sleepGoalH = goals.firstOrNull { it.kind == GoalKind.SLEEP }?.target ?: 8
        item(key = "sleep") { SleepTrendCard(t, page.sleepInsights, sleepGoalH) { navigator.push(Route.Sleep) } }
        item(key = "row1") {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StepsTile(t, stepGoal, Modifier.weight(1f)) { navigator.push(Route.MetricDetail(Metric.STEPS)) }
                RestingTile(t, page.previousRestingHr, Modifier.weight(1f)) { navigator.push(Route.MetricDetail(Metric.HEART_RATE)) }
            }
        }
        item(key = "row2") {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StressTile(t, Modifier.weight(1f)) { navigator.push(Route.MetricDetail(Metric.STRESS)) }
                Spo2Tile(t, Modifier.weight(1f)) { navigator.push(Route.MetricDetail(Metric.SPO2)) }
            }
        }
        trainingSection(t, page.training) { info = it }
    }
    info?.let { MetricInfoDialog(it) { info = null } }
}

// ------------------------------------------------------------------ Period

/** The period's dates and how far back it is, between arrows to the period before and after. */
@Composable
private fun PeriodRow(range: TrendRange, end: LocalDate, back: Int, syncLine: String, onShift: (Int) -> Unit) {
    val locale = uiLocale()
    val today = LocalDate.now()
    val start = end.minusDays(range.days - 1L)
    val periodWhen = when {
        back <= 0 -> stringResource(if (range == TrendRange.WEEK) R.string.trends_last_7_days else R.string.trends_last_30_days)
        range == TrendRange.WEEK -> pluralStringResource(R.plurals.trends_weeks_back, back, back)
        else -> stringResource(R.string.trends_days_back, ChronoUnit.DAYS.between(end, today).toInt())
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        RoundNav(R.drawable.ic_chevron_left, stringResource(R.string.trends_prev_period), enabled = back < pageCount(range) - 1) { onShift(-1) }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(periodLabel(start, end, today, locale), style = Omb.text.cardTitle.copy(fontSize = 17.sp), color = Omb.colors.text)
            Text(
                stringResource(R.string.trends_period_sub, periodWhen, syncLine),
                style = Omb.text.meta,
                color = Omb.colors.textSecondary,
                textAlign = TextAlign.Center,
            )
        }
        RoundNav(R.drawable.ic_chevron_right, stringResource(R.string.trends_next_period), enabled = back > 0) { onShift(1) }
    }
}

@Composable
private fun periodLabel(start: LocalDate, end: LocalDate, today: LocalDate, locale: Locale): String {
    val withYear = start.year != end.year || end.year != today.year
    val full = DateTimeFormatter.ofPattern(if (withYear) "d MMM yyyy" else "d MMM", locale)
    val first = when {
        withYear && start.year != end.year -> full.format(start)
        start.month == end.month -> DateTimeFormatter.ofPattern("d", locale).format(start)
        else -> DateTimeFormatter.ofPattern("d MMM", locale).format(start)
    }
    return stringResource(R.string.trends_range, first, full.format(end))
}

@Composable
private fun EmptyCard() {
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(Omb.colors.surfaceContainer).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(stringResource(R.string.trends_empty_title), style = Omb.text.cardTitle, color = Omb.colors.text)
        Text(stringResource(R.string.trends_empty_body), style = Omb.text.body, color = Omb.colors.textSecondary)
    }
}

// ------------------------------------------------------------------ Goals

@DrawableRes
internal fun GoalKind.icon(): Int = when (this) {
    GoalKind.CALORIES -> R.drawable.ic_local_fire_department
    GoalKind.SLEEP -> R.drawable.ic_bedtime
    GoalKind.WORKOUT -> R.drawable.ic_directions_run
    GoalKind.STEPS -> R.drawable.ic_directions_walk
    GoalKind.STANDING -> R.drawable.ic_accessibility
    GoalKind.DISTANCE -> R.drawable.ic_straighten
}

private fun GoalKind.label(): Int = when (this) {
    GoalKind.CALORIES -> R.string.trends_goal_calories
    GoalKind.SLEEP -> R.string.trends_goal_sleep
    GoalKind.WORKOUT -> R.string.trends_goal_workout
    GoalKind.STEPS -> R.string.trends_goal_steps
    GoalKind.STANDING -> R.string.trends_goal_standing
    GoalKind.DISTANCE -> R.string.trends_goal_distance
}

private fun GoalKind.inSentence(): Int = when (this) {
    GoalKind.CALORIES -> R.string.trends_goal_in_calories
    GoalKind.SLEEP -> R.string.trends_goal_in_sleep
    GoalKind.WORKOUT -> R.string.trends_goal_in_workout
    GoalKind.STEPS -> R.string.trends_goal_in_steps
    GoalKind.STANDING -> R.string.trends_goal_in_standing
    GoalKind.DISTANCE -> R.string.trends_goal_in_distance
}

@Composable
private fun joined(names: List<String>): String = when (names.size) {
    1 -> names[0]
    2 -> stringResource(R.string.trends_join_two, names[0], names[1])
    else -> stringResource(R.string.trends_join_three, names[0], names[1], names.drop(2).joinToString(", "))
}

/** "Workouts on track. Sleep fell short most nights." */
@Composable
private fun goalSentence(rows: List<GoalDays>, range: TrendRange): String {
    val locale = uiLocale()
    val verdicts = rows.map { it to it.verdict() }
    val on = verdicts.filter { it.second == GoalVerdict.ON_TRACK }.map { it.first.goal.kind }
    val short = verdicts.filter { it.second == GoalVerdict.SHORT }.map { it.first.goal.kind }
    val parts = mutableListOf<String>()
    if (on.isNotEmpty()) {
        parts += if (on.size == rows.size && rows.size > 1) {
            stringResource(R.string.trends_all_on_track)
        } else {
            stringResource(R.string.trends_on_track, joined(on.map { stringResource(it.inSentence()) }))
        }
    }
    if (short.isNotEmpty()) {
        val names = joined(short.map { stringResource(it.inSentence()) })
        parts += stringResource(if (short == listOf(GoalKind.SLEEP)) R.string.trends_short_nights else R.string.trends_short_days, names)
    }
    if (parts.isEmpty()) {
        parts += when {
            verdicts.all { it.second == GoalVerdict.UNKNOWN } -> stringResource(R.string.trends_no_goal_data)
            range == TrendRange.WEEK -> stringResource(R.string.trends_mixed_week)
            else -> stringResource(R.string.trends_mixed_month)
        }
    }
    return parts.joinToString(" ") { p -> p.replaceFirstChar { it.titlecase(locale) } }
}

@Composable
private fun GoalsCard(rows: List<GoalDays>, range: TrendRange) {
    val c = Omb.colors
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.hero).background(c.primary).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            goalSentence(rows, range),
            style = Omb.text.hero.copy(fontSize = 22.sp, lineHeight = 28.sp, letterSpacing = (-0.55).sp),
            color = c.onPrimary,
        )
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            rows.forEach { GoalRow(it, range) }
        }
    }
}

@Composable
private fun GoalRow(row: GoalDays, range: TrendRange) {
    val c = Omb.colors
    val faint = c.onPrimary.copy(alpha = 0.15f)
    val hit = if (c.isDark) c.onPrimary else c.sunContainer
    val name = stringResource(row.goal.kind.label())
    val days = row.hasData.size
    val description = if (row.met == null) {
        stringResource(R.string.trends_goal_row_unknown_desc, name)
    } else {
        stringResource(R.string.trends_goal_row_desc, name, row.count, days)
    }
    Row(
        Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = description },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(32.dp).clip(CircleShape).background(faint), contentAlignment = Alignment.Center) {
            Icon(painterResource(row.goal.kind.icon()), null, Modifier.size(18.dp), tint = c.onPrimary)
        }
        Text(name, style = Omb.text.chip, color = c.onPrimary, maxLines = 1, modifier = Modifier.width(72.dp))
        val met = row.met ?: List(days) { false }
        if (range == TrendRange.WEEK) {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceBetween) {
                met.forEach { Box(Modifier.size(22.dp).clip(RoundedCornerShape(8.dp)).background(if (it) hit else faint)) }
            }
        } else {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                met.forEach { Box(Modifier.weight(1f).height(22.dp).clip(RoundedCornerShape(3.dp)).background(if (it) hit else faint)) }
            }
        }
        Text(
            if (row.met == null) stringResource(R.string.trends_goal_unknown) else stringResource(R.string.trends_goal_count, row.count, days),
            style = Omb.text.figureS.copy(fontSize = 18.sp),
            color = c.onPrimary,
            textAlign = TextAlign.End,
            maxLines = 1,
            modifier = Modifier.width(if (range == TrendRange.WEEK) 36.dp else 52.dp),
        )
    }
}

// ------------------------------------------------------------------ Sleep

@Composable
private fun SleepTrendCard(t: Trends, insights: SleepInsights.Summary, goalHours: Int, onClick: () -> Unit) {
    val c = Omb.colors
    val on = c.onPrimaryContainer
    val nights = insights.averagedNights
    Column(
        Modifier.fillMaxWidth().chartCard(OmbShapes.tile).clip(OmbShapes.tile).background(c.primaryContainer).clickable(onClick = onClick).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                TileTitle(R.drawable.ic_bedtime, stringResource(R.string.trends_sleep_avg), on)
                Text(
                    insights.avgAsleepMin?.let { hm(it) } ?: stringResource(R.string.trends_none),
                    style = Omb.text.figureL.copy(fontSize = 36.sp, lineHeight = 40.sp, letterSpacing = (-0.9).sp),
                    color = on,
                )
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val nightsText = pluralStringResource(R.plurals.trends_nights, nights, nights)
                val deep = insights.avgDeepMin
                val rem = insights.avgRemMin
                insights.avgScore?.let { avg -> SmallChip(stringResource(R.string.trends_score_chip, avg)) }
                if (deep != null) SmallChip(stringResource(R.string.trends_deep_chip, hm(deep)))
                SmallChip(if (rem != null) stringResource(R.string.trends_chip_join, stringResource(R.string.trends_rem_chip, hm(rem)), nightsText) else nightsText)
            }
        }
        NightlyChart(t, goalHours)
        val bed = insights.avgBedtimeMin
        val wake = insights.avgWakeMin
        val reg = insights.regularity
        val spread = insights.bedtimeSpreadMin
        val scheduleNote = when {
            bed != null && reg != null && spread != null -> stringResource(
                R.string.trends_sleep_regularity,
                formatClockMinute(bed),
                stringResource(regularityLabelRes(reg)),
                span(spread),
            )
            bed != null && wake != null -> stringResource(
                R.string.trends_sleep_schedule,
                formatClockMinute(bed),
                formatClockMinute(wake),
            )
            else -> null
        }
        if (scheduleNote != null) {
            Text(scheduleNote, style = Omb.text.meta, color = on)
        }
    }
}

@Composable
private fun SmallChip(text: String) {
    val c = Omb.colors
    Box(
        Modifier.height(28.dp).clip(CircleShape).background(if (c.isDark) c.surface.copy(alpha = 0.4f) else c.surface).padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = Omb.text.meta.copy(fontWeight = FontWeight.ExtraBold), color = c.onPrimaryContainer, maxLines = 1)
    }
}

/** Bars per night against a dashed goal line; nights that met the goal are in primary. */
@Composable
private fun NightlyChart(t: Trends, goalHours: Int) {
    val c = Omb.colors
    val on = c.onPrimaryContainer
    val locale = uiLocale()
    val week = t.range == TrendRange.WEEK
    val goalMin = goalHours * 60
    val barMax = 76.dp
    // The goal sits at 80 % of the bar height unless a night was longer.
    val scaleMin = maxOf(goalMin / 0.8f, (t.days.mapNotNull { it.sleepMin }.maxOrNull() ?: 0).toFloat())
    val goalH = barMax * (goalMin / scaleMin)
    val labelStyle = Omb.text.meta.copy(lineHeight = 16.sp)
    val dim = on.copy(alpha = if (c.isDark) 0.5f else 0.7f)
    Box(Modifier.fillMaxWidth().height(100.dp)) {
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(end = 28.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            DayBars(
                values = t.days.map { it.sleepMin },
                height = barMax,
                gap = if (week) 10.dp else 2.dp,
                corner = if (week) 10.dp else 3.dp,
                scale = { it / scaleMin },
                color = { if (it >= goalMin) c.primary else dim },
                stub = on.copy(alpha = 0.15f),
                tapToPick = false,
            ) { i -> dayTip(t, i, t.days.getOrNull(i)?.sleepMin?.let { hm(it) }) }
            AxisLabels(t, week, locale, labelStyle, on, gap = 10.dp)
        }
        Canvas(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(end = 28.dp, bottom = 20.dp + goalH).height(2.dp)) {
            drawLine(
                on.copy(alpha = 0.4f),
                start = androidx.compose.ui.geometry.Offset(0f, size.height / 2),
                end = androidx.compose.ui.geometry.Offset(size.width, size.height / 2),
                strokeWidth = size.height,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())),
            )
        }
        Text(
            stringResource(R.string.trends_goal_hours, goalHours),
            style = labelStyle.copy(fontWeight = FontWeight.ExtraBold),
            color = on,
            modifier = Modifier.align(Alignment.BottomEnd).padding(bottom = (20.dp + goalH - 7.dp).coerceAtLeast(0.dp)),
        )
    }
}

/** One narrow weekday letter per bar for a week; first, middle and last date for a month. */
@Composable
private fun AxisLabels(t: Trends, week: Boolean, locale: Locale, style: androidx.compose.ui.text.TextStyle, color: Color, gap: androidx.compose.ui.unit.Dp) {
    if (week) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
            t.days.forEach {
                Text(
                    it.date.dayOfWeek.getDisplayName(TextStyle.NARROW, locale),
                    style = style,
                    color = color,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    } else {
        val f = DateTimeFormatter.ofPattern("d MMM", locale)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf(t.days.first(), t.days[t.days.size / 2], t.days.last()).forEach { Text(f.format(it.date), style = style, color = color) }
        }
    }
}

// ------------------------------------------------------------------ Tiles

@Composable
private fun Tile(shape: Shape, container: Color, end: Boolean, modifier: Modifier, onClick: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxHeight().chartCard(shape).clip(shape).background(container).clickable(onClick = onClick).padding(16.dp),
        horizontalAlignment = if (end) Alignment.End else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

@Composable
private fun TileMeta(text: String, color: Color, end: Boolean = false) {
    Text(text, style = Omb.text.meta, color = color, textAlign = if (end) TextAlign.End else TextAlign.Start)
}

private fun dayName(d: TrendDay, range: TrendRange, locale: Locale): String =
    if (range == TrendRange.WEEK) d.date.dayOfWeek.getDisplayName(TextStyle.FULL, locale) else DateTimeFormatter.ofPattern("d MMM", locale).format(d.date)

@Composable
private fun StepsTile(t: Trends, goal: Int, modifier: Modifier, onClick: () -> Unit) {
    val c = Omb.colors
    val on = c.onMintContainer
    val locale = uiLocale()
    val numbers = NumberFormat.getIntegerInstance(locale)
    val week = t.range == TrendRange.WEEK
    val max = maxOf(goal, t.days.mapNotNull { it.steps }.maxOrNull() ?: 0).toFloat()
    Tile(corners(32.dp, 32.dp, 64.dp, 32.dp), c.mintContainer, end = false, modifier, onClick) {
        TileTitle(R.drawable.ic_directions_walk, stringResource(R.string.trends_steps), on)
        Text(t.average { it.steps }?.let { numbers.format(it) } ?: stringResource(R.string.trends_none), style = tileFigure, color = on)
        DayBars(
            values = t.days.map { it.steps },
            height = 56.dp,
            gap = if (week) 4.dp else 1.5.dp,
            corner = if (week) 6.dp else 2.dp,
            scale = { it / max },
            color = { if (it >= goal) on else on.copy(alpha = 0.4f) },
            stub = on.copy(alpha = 0.15f),
            tapToPick = false,
        ) { i -> dayTip(t, i, t.days.getOrNull(i)?.steps?.let { numbers.format(it) }) }
        val total = t.total { it.steps }
        if (total != null) {
            val units = LocalUnits.current
            val distance = t.total { it.distanceM }?.let {
                val formatted = Units.formatDistance(it, units.system, decimals = 1, locale = locale)
                stringResource(if (units.imperial) R.string.trends_mi else R.string.trends_km, formatted)
            }
            TileMeta(
                if (distance != null) stringResource(R.string.trends_steps_meta, numbers.format(total), distance) else stringResource(R.string.trends_steps_total, numbers.format(total)),
                on,
            )
            TileMeta(stringResource(R.string.trends_goal_met_days, t.days.count { (it.steps ?: 0) >= goal }, t.days.size), on)
        } else {
            TileMeta(stringResource(R.string.trends_no_data), on)
        }
    }
}

@Composable
private fun RestingTile(t: Trends, previous: Int?, modifier: Modifier, onClick: () -> Unit) {
    val c = Omb.colors
    val on = c.onRoseContainer
    val locale = uiLocale()
    val avg = t.average { it.restingHr }
    Tile(corners(32.dp, 32.dp, 32.dp, 64.dp), c.roseContainer, end = true, modifier, onClick) {
        TileTitle(R.drawable.ic_favorite, stringResource(R.string.trends_resting_hr), on)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(avg?.toString() ?: stringResource(R.string.trends_none), style = tileFigure, color = on, modifier = Modifier.alignByBaseline())
            if (avg != null) Text(stringResource(R.string.trends_bpm), style = Omb.text.chip.copy(fontWeight = FontWeight.Bold), color = on, modifier = Modifier.alignByBaseline())
        }
        val resting = t.days.map { it.restingHr }
        ChartScrub(
            slots = if (resting.all { it == null }) 0 else resting.size,
            tip = { i -> dayTip(t, i, resting.getOrNull(i)?.let { stringResource(R.string.today_bpm_value, it) }) },
            modifier = Modifier.fillMaxWidth(),
            center = { i -> if (resting.size <= 1) 0.5f else i / (resting.size - 1f) },
            tapToPick = false,
            guide = on.copy(alpha = 0.35f),
        ) { Sparkline(resting, on, Modifier.fillMaxWidth().height(56.dp)) }
        val lowest = t.days.filter { it.restingHr != null }.minByOrNull { it.restingHr!! }
        if (lowest == null || avg == null) {
            TileMeta(stringResource(R.string.trends_no_data), on, end = true)
        } else {
            TileMeta(stringResource(R.string.trends_lowest_on, lowest.restingHr!!, dayName(lowest, t.range, locale)), on, end = true)
            if (previous != null) {
                val diff = avg - previous
                val week = t.range == TrendRange.WEEK
                TileMeta(
                    when {
                        diff < 0 -> stringResource(if (week) R.string.trends_below_last_week else R.string.trends_below_last_month, -diff)
                        diff > 0 -> stringResource(if (week) R.string.trends_above_last_week else R.string.trends_above_last_month, diff)
                        else -> stringResource(if (week) R.string.trends_same_last_week else R.string.trends_same_last_month)
                    },
                    on,
                    end = true,
                )
            }
        }
    }
}

/** A line through the days that have a value (gaps are bridged). */
@Composable
private fun Sparkline(values: List<Int?>, color: Color, modifier: Modifier) {
    Canvas(modifier) {
        val pts = values.withIndex().filter { it.value != null }
        if (pts.isEmpty()) return@Canvas
        val lo = pts.minOf { it.value!! } - 2f
        val hi = pts.maxOf { it.value!! } + 2f
        val pad = 4.dp.toPx()
        fun x(i: Int) = if (values.size <= 1) size.width / 2 else size.width * i / (values.size - 1)
        fun y(v: Int) = pad + (size.height - 2 * pad) * (1f - (v - lo) / (hi - lo))
        if (pts.size == 1) {
            drawCircle(color, radius = 3.dp.toPx(), center = androidx.compose.ui.geometry.Offset(x(pts[0].index), y(pts[0].value!!)))
            return@Canvas
        }
        val path = Path()
        pts.forEachIndexed { k, p -> if (k == 0) path.moveTo(x(p.index), y(p.value!!)) else path.lineTo(x(p.index), y(p.value!!)) }
        drawPath(path, color, style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
private fun StressTile(t: Trends, modifier: Modifier, onClick: () -> Unit) {
    val c = Omb.colors
    val on = c.onSunContainer
    val locale = uiLocale()
    val week = t.range == TrendRange.WEEK
    val max = maxOf(1, t.days.mapNotNull { it.avgStress }.maxOrNull() ?: 0).toFloat()
    Tile(corners(32.dp, 64.dp, 32.dp, 32.dp), c.sunContainer, end = false, modifier, onClick) {
        TileTitle(R.drawable.ic_bolt, stringResource(R.string.trends_stress), on)
        Text(t.average { it.avgStress }?.toString() ?: stringResource(R.string.trends_none), style = tileFigure, color = on)
        DayBars(
            values = t.days.map { it.avgStress },
            height = 40.dp,
            gap = if (week) 4.dp else 1.5.dp,
            corner = if (week) 6.dp else 2.dp,
            scale = { it / max },
            color = { on.copy(alpha = 0.7f) },
            stub = on.copy(alpha = 0.15f),
            tapToPick = false,
        ) { i -> dayTip(t, i, t.days.getOrNull(i)?.avgStress?.toString()) }
        Spacer(Modifier.weight(1f))
        val highest = t.days.filter { it.avgStress != null }.maxByOrNull { it.avgStress!! }
        TileMeta(highest?.let { stringResource(R.string.trends_highest_on, dayName(it, t.range, locale)) } ?: stringResource(R.string.trends_no_data), on)
    }
}

@Composable
private fun Spo2Tile(t: Trends, modifier: Modifier, onClick: () -> Unit) {
    val c = Omb.colors
    val week = t.range == TrendRange.WEEK
    val values = t.days.map { it.avgSpo2 }
    val present = values.filterNotNull()
    val lo = minOf(90, present.minOrNull() ?: 90)
    Tile(corners(64.dp, 32.dp, 32.dp, 32.dp), c.surfaceContainer, end = true, modifier, onClick) {
        TileTitle(R.drawable.ic_water_drop, stringResource(R.string.trends_spo2), iconTint = c.primary, labelColor = c.text)
        Text(t.average { it.avgSpo2 }?.let { stringResource(R.string.trends_percent, it) } ?: stringResource(R.string.trends_none), style = tileFigure, color = c.text)
        DayBars(
            values = values,
            height = 40.dp,
            gap = if (week) 6.dp else 2.dp,
            corner = 6.dp,
            scale = { 0.2f + 0.8f * (it - lo) / (100f - lo).coerceAtLeast(1f) },
            color = { c.primary },
            stub = c.primary.copy(alpha = 0.15f),
            barWidth = if (week) 12.dp else null,
            tapToPick = false,
        ) { i -> dayTip(t, i, values.getOrNull(i)?.let { stringResource(R.string.trends_percent, it) }) }
        Spacer(Modifier.weight(1f))
        val text = when {
            present.isEmpty() -> stringResource(R.string.trends_no_data)
            present.max() - present.min() <= 2 -> stringResource(if (week) R.string.trends_steady_week else R.string.trends_steady_month)
            else -> stringResource(R.string.trends_spo2_range, present.min(), present.max())
        }
        TileMeta(text, c.textSecondary, end = true)
    }
}
