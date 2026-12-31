package club.touchtech.openmemeband.ui.today

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features.GoalKind
import club.touchtech.openmemeband.features.Units
import club.touchtech.openmemeband.health.Sports
import club.touchtech.openmemeband.protocol.activity.ManualKind
import club.touchtech.openmemeband.protocol.activity.RealtimeStats
import club.touchtech.openmemeband.protocol.features.HeartRateSettings
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.protocol.features.SpO2Settings
import club.touchtech.openmemeband.protocol.features.StressSettings
import club.touchtech.openmemeband.ui.LocalUnits
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.OmbTopBar
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.Segmented
import club.touchtech.openmemeband.ui.health.DayData
import club.touchtech.openmemeband.ui.health.HealthAlertsViewModel
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.health.metric
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.theme.OmbType
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** Steps a minute of ordinary walking; turns "steps to go" into minutes. */
private const val STEPS_PER_MINUTE = 100

/** What every detail section gets. */
private class DetailContext(
    val day: LocalDate,
    val isToday: Boolean,
    val d: DayData,
    val extras: DayExtras?,
    val live: RealtimeStats?,
    val vm: TodayViewModel,
    val bandSettings: Map<SettingKind, ByteArray>,
    /** How many alerts the band has recorded, ever, for each metric that has any. */
    val alertCounts: Map<Metric, Int>,
) {
    val dayStart: Long get() = day.atStartOfDay(ZoneId.systemDefault()).toEpochSecond()
    val nowHour: Int? get() = if (isToday) LocalTime.now().hour else null
}

/**
 * One health metric, opened from a Today tile: a day, a week or a month of it. Swipe or use the
 * arrows to step through periods; the last page is the one holding today.
 */
@Composable
fun MetricDetailScreen(
    metric: Metric,
    health: HealthViewModel = viewModel(),
    vm: TodayViewModel = viewModel(),
    periods: PeriodViewModel = viewModel(),
    alertsVm: HealthAlertsViewModel = viewModel(),
) {
    val navigator = nav
    val link by vm.link.collectAsStateWithLifecycle()
    val connected = link is LinkState.Connected
    // Starts on the day Today shows; stepping on from there stays in this screen.
    var day by rememberSaveable { mutableStateOf(health.day.value) }
    val live by health.live.collectAsStateWithLifecycle()
    val bandSettings by vm.bandSettings.collectAsStateWithLifecycle()
    val alerts by alertsVm.alerts.collectAsStateWithLifecycle()
    val alertCounts = remember(alerts) { alerts.orEmpty().groupingBy { it.kind.metric }.eachCount() }
    WarmNeighbourDays(health, vm, day)
    var period by rememberSaveable { mutableStateOf(Period.DAY) }
    var editing by rememberSaveable { mutableStateOf(false) }
    val today = LocalDate.now()
    val locale = LocalConfiguration.current.locales[0]
    val firstDay = remember(locale) { Period.firstDayOfWeek(locale) }

    val title = stringResource(
        when (metric) {
            Metric.STEPS -> R.string.h_steps
            Metric.HEART_RATE -> R.string.h_heart_rate
            Metric.STRESS -> R.string.h_stress
            Metric.SPO2 -> R.string.today_blood_oxygen
            Metric.CALORIES -> R.string.today_calories
        },
    )
    val openDay: (LocalDate) -> Unit = { d ->
        day = d
        period = Period.DAY
    }

    Column(Modifier.fillMaxSize().background(Omb.colors.surface).windowInsetsPadding(WindowInsets.statusBars)) {
        // A fresh pager per period (and per day, should the screen stay open past midnight).
        key(period, today) {
            val pager = rememberPagerState(initialPage = period.pageOf(day, today, firstDay)) { period.pages }
            val scope = rememberCoroutineScope()
            val shown = period.startAt(pager.currentPage, today, firstDay)
            val holdsToday = !today.isBefore(shown) && !today.isAfter(period.endOf(shown))
            if (period == Period.DAY) SyncDayPager(pager, day, today) { day = it }
            val wantsLive = metric == Metric.STEPS || metric == Metric.HEART_RATE || metric == Metric.CALORIES
            LiveWatch(health, wantsLive && connected && holdsToday)

            OmbTopBar(
                title = title,
                onBack = { navigator.back() },
                subtitle = periodSubtitle(metric, period, shown, connected),
                actions = {
                    PeriodArrows(period, canPrevious = pager.currentPage > 0, canNext = pager.currentPage < period.last) { step ->
                        if (period == Period.DAY) {
                            day = day.plusDays(step.toLong()).coerceAtMost(today)
                        } else {
                            scope.launch { pager.animateScrollToPage((pager.currentPage + step).coerceIn(0, period.last)) }
                        }
                    }
                },
            )
            Box(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp), contentAlignment = Alignment.Center) {
                Segmented(
                    options = listOf(
                        Period.DAY to stringResource(R.string.today_period_day),
                        Period.WEEK to stringResource(R.string.today_period_week),
                        Period.MONTH to stringResource(R.string.today_period_month),
                    ),
                    selected = period,
                    onSelect = { period = it },
                )
            }
            HorizontalPager(pager, Modifier.fillMaxWidth().weight(1f), key = { it }, verticalAlignment = Alignment.Top) { page ->
                val start = period.startAt(page, today, firstDay)
                val list = rememberPageListState(pager, page)
                if (period == Period.DAY) {
                    val d = dayDataOf(health, start)
                    val ex = dayExtrasOf(vm, start)
                    val week = if (metric == Metric.STEPS || metric == Metric.CALORIES) weekOf(vm, start, firstDay) else null
                    DetailList(list) {
                        if (d == null) return@DetailList
                        val isToday = start == today
                        val ctx = DetailContext(start, isToday, d, ex, live.takeIf { isToday }, vm, bandSettings, alertCounts)
                        when (metric) {
                            Metric.STEPS -> stepsDetail(ctx, week)
                            Metric.HEART_RATE -> heartDetail(ctx)
                            Metric.STRESS -> stressDetail(ctx)
                            Metric.SPO2 -> spo2Detail(ctx)
                            Metric.CALORIES -> caloriesDetail(ctx, week, onEditGoals = { editing = true })
                        }
                    }
                } else {
                    val flow = remember(period, start) { periods.data(period, start) }
                    val initial = remember(period, start) { periods.cached(period, start) }
                    val pd by flow.collectAsStateWithLifecycle(initial)
                    DetailList(list) {
                        val p = pd ?: return@DetailList
                        val x = PeriodContext(p, today, day, live, vm, openDay)
                        when (metric) {
                            Metric.STEPS -> stepsPeriod(x)
                            Metric.HEART_RATE -> heartPeriod(x)
                            Metric.STRESS -> stressPeriod(x)
                            Metric.SPO2 -> spo2Period(x)
                            Metric.CALORIES -> caloriesPeriod(x)
                        }
                    }
                }
            }
        }
    }
    if (editing) DailyGoalsSheet(vm, onDismiss = { editing = false })
}

/** One page of a detail screen: the 16 dp gutter of a pushed screen, clear of the navigation bar. */
@Composable
private fun DetailList(state: LazyListState, content: LazyListScope.() -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        state = state,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        content()
        // No key: it's the only item until the page has loaded, and the list would follow a keyed one to the bottom.
        item { Spacer(Modifier.windowInsetsPadding(WindowInsets.navigationBars)) }
    }
}

/** "Today · updates live", "This week · 24–30 Nov", "October 2026". */
@Composable
private fun periodSubtitle(metric: Metric, period: Period, start: LocalDate, connected: Boolean): String {
    val today = LocalDate.now()
    return when (period) {
        Period.DAY -> {
            val isToday = start == today
            val what = when (metric) {
                Metric.STEPS -> if (isToday) stringResource(R.string.today_sub_steps_live) else null
                Metric.HEART_RATE -> if (isToday && connected) stringResource(R.string.today_sub_heart_live) else null
                Metric.STRESS -> stringResource(R.string.today_sub_stress)
                Metric.SPO2 -> stringResource(R.string.today_spo2)
                Metric.CALORIES -> stringResource(R.string.today_sub_calories)
            }
            what?.let { stringResource(R.string.today_sub, dayName(start), it) } ?: dayName(start)
        }
        Period.WEEK -> {
            val range = dateRange(start, period.endOf(start))
            if (period.startOf(today) == start) stringResource(R.string.today_sub, stringResource(R.string.today_this_week), range) else range
        }
        Period.MONTH -> if (period.startOf(today) == start) stringResource(R.string.today_this_month) else monthName(start)
    }
}

// ------------------------------------------------------------------ Steps

private fun LazyListScope.stepsDetail(x: DetailContext, week: List<WeekDay>?) {
    val d = x.d
    val steps = d.activity.withLive(x.live.takeIf { x.isToday }).steps
    if (steps == null) {
        item(key = "empty") { NoDataCard() }
        return
    }
    item(key = "hero") {
        val c = Omb.colors
        val goal = x.vm.target(GoalKind.STEPS)
        val left = goal - steps
        Column(
            Modifier.fillMaxWidth().clip(OmbShapes.tile).background(c.mintContainer).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            FigureOf(formatInt(steps), stringResource(R.string.h_steps_of, formatInt(goal)), c.onMintContainer)
            Track(steps / goal.toFloat(), c.surface, c.onMintContainer, 12.dp)
            val note = when {
                left <= 0 -> stringResource(R.string.today_goal_reached)
                x.isToday -> stringResource(R.string.today_steps_to_go, formatInt(left), (left + STEPS_PER_MINUTE - 1) / STEPS_PER_MINUTE)
                else -> stringResource(R.string.today_steps_short, formatInt(left))
            }
            Text(note, style = noteStyle(), color = c.onMintContainer)
        }
    }
    item(key = "hours") {
        val c = Omb.colors
        val clock = rememberClock()
        val now = x.nowHour
        val max = d.hourlySteps.filterNotNull().maxOrNull()?.coerceAtLeast(1) ?: 1
        val peak = d.hourlySteps.withIndex().maxByOrNull { it.value ?: 0 }?.takeIf { (it.value ?: 0) > 0 }
        DetailCard {
            CardHeader(stringResource(R.string.today_by_hour), peak?.let { stringResource(R.string.today_peak_at, formatInt(it.value ?: 0), clock.hour(it.index)) })
            val bars = d.hourlySteps.mapIndexed { i, v ->
                when {
                    now != null && i > now -> Bar(null, c.textSecondary.copy(alpha = 0.2f))
                    now != null && i == now -> Bar((v ?: 0) / max.toFloat(), c.primary)
                    v == null || v == 0 -> Bar(null, c.onMintContainer.copy(alpha = 0.8f))
                    else -> Bar(v / max.toFloat(), c.onMintContainer.copy(alpha = 0.8f))
                }
            }
            ChartWithAxis(c.textSecondary) {
                Bars(bars, 120.dp, stringResource(R.string.h_steps_by_hour)) { h ->
                    if (now != null && h > now) null else hourTip(clock, h, d.hourlySteps[h]?.let { stepsText(it) } ?: stringResource(R.string.today_nothing_recorded))
                }
            }
        }
    }
    item(key = "stats") {
        val dash = "—"
        val standing = listOfNotNull(d.standingHours, x.live?.standingHours).maxOrNull()
        val active = x.extras?.inputs?.let { if (x.isToday) it.withLive(x.live) else it }?.activeKcal
            ?: d.activity.withLive(x.live.takeIf { x.isToday }).activeKcal
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatCard(R.drawable.ic_straighten, stringResource(R.string.h_distance), d.distanceM?.let { formatDistance(it) } ?: dash, end = false, Modifier.weight(1f).fillMaxHeight())
                StatCard(R.drawable.ic_local_fire, stringResource(R.string.today_active_calories), active?.let { stringResource(R.string.today_kcal, formatInt(it)) } ?: dash, end = true, Modifier.weight(1f).fillMaxHeight())
            }
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatCard(R.drawable.ic_accessibility, stringResource(R.string.h_standing), standing?.let { stringResource(R.string.today_of_h, it, x.vm.target(GoalKind.STANDING)) } ?: dash, end = false, Modifier.weight(1f).fillMaxHeight())
                StatCard(R.drawable.ic_bolt, stringResource(R.string.today_vitality_score), d.vitality?.toString() ?: dash, end = true, Modifier.weight(1f).fillMaxHeight())
            }
        }
    }
    weekCard(x, week, GoalKind.STEPS) { it.steps }
}

/** "14:00 · 1,520 steps": what a touched hour of a day chart says. */
@Composable
private fun hourTip(clock: Clock, hour: Int, value: String): String = stringResource(R.string.today_sub, clock.hour(hour), value)

/** "1,520 steps". */
@Composable
internal fun stepsText(steps: Int): String = formatInt(steps) + " " + stringResource(R.string.today_steps_lower)

/** "8,412 of 10,000 steps": the big figure with its goal beside it. */
@Composable
internal fun FigureOf(figure: String, of: String, color: Color, size: Int = 56) {
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(figure, style = OmbType.figureXL.copy(fontSize = size.sp, letterSpacing = (-size / 28f).sp), color = color, maxLines = 1)
        Text(of, style = Omb.text.cardTitle.copy(fontWeight = FontWeight.Bold), color = color, modifier = Modifier.padding(bottom = 8.dp))
    }
}

/** "This week" with the goal tally, for steps and calories. Until [loaded] is there, the card keeps its height with the chart left blank. */
private fun LazyListScope.weekCard(x: DetailContext, loaded: List<WeekDay>?, kind: GoalKind, value: (WeekDay) -> Int?) {
    item(key = "week") {
        val week = loaded ?: List(7) { WeekDay(x.day, null, null) }
        val c = Omb.colors
        val goal = x.vm.target(kind)
        val today = LocalDate.now()
        val counted = week.filter { !it.date.isAfter(today) && value(it) != null }
        val met = counted.count { (value(it) ?: 0) >= goal }
        val steps = kind == GoalKind.STEPS
        val bars = week.map { w ->
            val v = value(w)?.takeIf { !w.date.isAfter(today) }
            val color = when {
                w.date == x.day -> c.primary
                !steps -> c.primaryContainer
                (v ?: 0) >= goal -> c.onMintContainer
                else -> c.onMintContainer.copy(alpha = 0.4f)
            }
            WeekBar(w.date, v, color)
        }
        DetailCard {
            CardHeader(stringResource(R.string.today_this_week), if (counted.isNotEmpty()) stringResource(R.string.today_goal_met_days, met, counted.size) else null)
            Box(if (loaded == null) Modifier.alpha(0f).clearAndSetSemantics {} else Modifier) {
                WeekBars(
                    bars, x.day,
                    height = if (steps) 76.dp else 120.dp,
                    description = stringResource(R.string.today_this_week),
                    goal = goal,
                    goalColor = if (steps) null else c.textSecondary.copy(alpha = 0.7f),
                ) { bar ->
                    val v = bar.value
                    when {
                        v != null -> stringResource(R.string.today_sub, dayName(bar.date), if (steps) stepsText(v) else stringResource(R.string.today_kcal, formatInt(v)))
                        // Days still to come have nothing to say; past ones without a sync say so.
                        !bar.date.isAfter(today) -> stringResource(R.string.today_sub, dayName(bar.date), stringResource(R.string.today_nothing_recorded))
                        else -> null
                    }
                }
            }
        }
    }
}

/** The way to the metric's past alerts, only once the band has recorded any. */
private fun LazyListScope.alertsLink(x: DetailContext, metric: Metric) {
    val count = x.alertCounts[metric] ?: return
    item(key = "alerts") {
        val navigator = nav
        SettingsLink(R.drawable.ic_history, stringResource(R.string.health_alerts_history), pluralStringResource(R.plurals.health_alerts_count, count, count)) {
            navigator.push(Route.HealthAlerts(metric))
        }
    }
}

// ------------------------------------------------------------------ Heart rate

private fun LazyListScope.heartDetail(x: DetailContext) {
    val d = x.d
    val liveHr = x.live?.heartRate
    val manual = d.manual.filter { it.kind == ManualKind.HEART_RATE || it.kind == ManualKind.BLOOD_PRESSURE || it.kind == ManualKind.TEMPERATURE }
    if (d.heartRate.isEmpty() && liveHr == null && manual.isEmpty()) {
        item(key = "empty") { NoDataCard() }
    } else {
        item(key = "hero") {
            val c = Omb.colors
            val clock = rememberClock()
            val last = d.heartRate.lastOrNull()
            val value = liveHr ?: last?.second
            Column(
                Modifier.fillMaxWidth().clip(OmbShapes.tile).background(c.roseContainer).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FigureOf(
                        value?.toString() ?: "—",
                        when {
                            liveHr != null -> stringResource(R.string.today_bpm_now)
                            last != null -> stringResource(R.string.today_bpm_at, clock.ofDay(d.date, last.first))
                            else -> stringResource(R.string.today_bpm)
                        },
                        c.onRoseContainer,
                        size = 64,
                    )
                    Spacer(Modifier.weight(1f))
                    if (liveHr != null) LivePill()
                }
                Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val range = if (d.minHr != null && d.maxHr != null) "${d.minHr}–${d.maxHr}" else null
                    HeroStat(stringResource(R.string.h_resting), d.restingHr?.toString(), Modifier.weight(1f))
                    HeroStat(stringResource(R.string.h_average), d.avgHr?.toString(), Modifier.weight(1f))
                    HeroStat(stringResource(R.string.h_range), range, Modifier.weight(1f))
                }
            }
        }
        if (d.heartRate.isNotEmpty()) item(key = "day") { HeartDayCard(d) }
        if (manual.isNotEmpty()) {
            item(key = "manual-title") { SectionTitle(stringResource(R.string.h_manual)) }
            item(key = "manual") { ManualGroup(manual) }
        }
    }
    alertsLink(x, Metric.HEART_RATE)
    item(key = "settings") {
        val navigator = nav
        val hr = x.bandSettings[SettingKind.HEART_RATE]?.let { HeartRateSettings.read(it) }
        SettingsLink(R.drawable.ic_settings, stringResource(R.string.today_hr_settings), heartSettingsLine(hr)) {
            navigator.push(Route.SettingsSub(SettingsPage.HEART_RATE))
        }
    }
}

@Composable
private fun LivePill() {
    val c = Omb.colors
    Row(
        Modifier.height(28.dp).clip(CircleShape).background(c.onRoseContainer).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(c.roseContainer))
        Text(stringResource(R.string.today_live), style = Omb.text.meta.copy(fontWeight = FontWeight.ExtraBold, letterSpacing = 0.6.sp), color = c.roseContainer)
    }
}

@Composable
internal fun HeroStat(label: String, value: String?, modifier: Modifier, color: Color = Omb.colors.onRoseContainer) {
    val c = Omb.colors
    Column(modifier.fillMaxHeight().clip(RoundedCornerShape(18.dp)).background(c.surface.copy(alpha = 0.7f)).padding(horizontal = 12.dp, vertical = 10.dp)) {
        Text(label, style = Omb.text.rowSub.copy(fontWeight = FontWeight.Bold), color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(value ?: "—", style = OmbType.figureM, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun HeartDayCard(d: DayData) {
    val c = Omb.colors
    val clock = rememberClock()
    val max = d.heartRate.maxByOrNull { it.second }
    val values = d.heartRate.map { it.second }
    val lo = (listOfNotNull(values.minOrNull(), d.restingHr).minOrNull() ?: 40) - 8f
    val hi = (values.maxOrNull() ?: 120) + 8f
    DetailCard {
        CardHeader(stringResource(R.string.today_through_day), max?.let { stringResource(R.string.today_max_at, it.second, clock.ofDay(d.date, it.first)) })
        ChartWithAxis(c.textSecondary) {
            Box {
                DayLine(
                    listOf(LineSeries(d.heartRate, c.onRoseContainer, fill = c.roseContainer.copy(alpha = 0.7f))),
                    lo, hi, 140.dp, stringResource(R.string.h_heart_rate),
                    reference = d.restingHr?.toFloat(),
                    referenceColor = c.onRoseContainer.copy(alpha = 0.25f),
                ) { second, bpm -> stringResource(R.string.today_sub, clock.ofDay(d.date, second), stringResource(R.string.today_bpm_value, bpm)) }
                if (d.restingHr != null) {
                    val y = 140f * (1 - (d.restingHr - lo) / (hi - lo)) - 20f
                    Text(
                        stringResource(R.string.today_resting_label, d.restingHr),
                        style = Omb.text.meta,
                        color = c.onRoseContainer.copy(alpha = 0.5f),
                        textAlign = TextAlign.End,
                        modifier = Modifier.fillMaxWidth().offset(y = y.coerceIn(0f, 120f).dp),
                    )
                }
            }
        }
    }
}

/** The latest heart rate, blood pressure and temperature taken on the band. */
@Composable
private fun ManualGroup(manual: List<club.touchtech.openmemeband.health.HealthStore.Manual>) {
    val c = Omb.colors
    val clock = rememberClock()
    val units = LocalUnits.current
    val locale = LocalConfiguration.current.locales[0]
    val latest = listOf(ManualKind.HEART_RATE, ManualKind.BLOOD_PRESSURE, ManualKind.TEMPERATURE).mapNotNull { k -> manual.lastOrNull { it.kind == k } }
    val rows = latest.map { m ->
        val (icon, title, value) = when (m.kind) {
            ManualKind.HEART_RATE -> Triple(R.drawable.ic_favorite, stringResource(R.string.h_heart_rate), stringResource(R.string.today_bpm_value, m.value))
            ManualKind.BLOOD_PRESSURE -> Triple(R.drawable.ic_monitor_heart, stringResource(R.string.h_bp), "${m.value}/${m.value2 ?: "—"}")
            else -> Triple(
                R.drawable.ic_thermostat,
                stringResource(R.string.h_skin_temp),
                stringResource(
                    if (units.fahrenheit) R.string.today_fahrenheit else R.string.today_celsius,
                    Units.formatTemperature(m.value / 100.0, units.fahrenheit, locale),
                ),
            )
        }
        Triple(icon, title to readingTime(m.time, clock), value)
    }
    RowGroup {
        rows.forEach { (icon, text, value) ->
            row {
                ListRow(
                    title = text.first,
                    subtitle = text.second,
                    leading = { Disc(icon, c.roseContainer, c.onRoseContainer) },
                    trailing = { Text(value, style = OmbType.figureM.copy(fontSize = 18.sp), color = c.text) },
                )
            }
        }
    }
}

@Composable
private fun heartSettingsLine(s: HeartRateSettings?): String {
    if (s == null) return stringResource(R.string.today_settings_generic)
    if (!s.enabled) return stringResource(R.string.today_hr_off)
    val every = if (s.intervalMinutes == 0) stringResource(R.string.today_hr_smart) else pluralStringResource(R.plurals.today_hr_every, s.intervalMinutes, s.intervalMinutes)
    val alerts = when {
        s.highAlert && s.lowAlert -> stringResource(R.string.today_alert_both, s.highThreshold, s.lowThreshold)
        s.highAlert -> stringResource(R.string.today_alert_above, s.highThreshold)
        s.lowAlert -> stringResource(R.string.today_alert_below, s.lowThreshold)
        else -> stringResource(R.string.today_alerts_off)
    }
    return stringResource(R.string.today_sub, every, alerts)
}

// ------------------------------------------------------------------ Stress

/** Stress bands: 0–39 relaxed, 40–59 normal, 60–79 medium, 80+ high. [inSentence] is the name in lower case. */
internal enum class StressBand(val label: Int, val inSentence: Int) {
    RELAXED(R.string.today_stress_relaxed_cap, R.string.today_stress_relaxed),
    NORMAL(R.string.today_stress_normal_cap, R.string.today_stress_normal),
    MEDIUM(R.string.today_stress_medium_cap, R.string.today_stress_medium),
    HIGH(R.string.today_stress_high_cap, R.string.today_stress_high),
    ;

    companion object {
        fun of(v: Int) = when {
            v < 40 -> RELAXED
            v < 60 -> NORMAL
            v < 80 -> MEDIUM
            else -> HIGH
        }
    }
}

@Composable
internal fun StressBand.color(): Color = when (this) {
    StressBand.RELAXED -> Omb.colors.mintContainer
    StressBand.NORMAL -> Omb.colors.sunContainer
    StressBand.MEDIUM -> Omb.colors.roseContainer
    StressBand.HIGH -> Omb.colors.onRoseContainer
}

private fun LazyListScope.stressDetail(x: DetailContext) {
    val d = x.d
    val spot = d.manual.lastOrNull { it.kind == ManualKind.STRESS }
    if (d.stress.isEmpty() && d.avgStress == null && spot == null) {
        item(key = "empty") { NoDataCard() }
    } else {
        item(key = "hero") {
            val c = Omb.colors
            val avg = d.avgStress
            val latest = d.stress.lastOrNull()?.second ?: spot?.value
            val min = d.stress.minOfOrNull { it.second }
            val max = d.stress.maxOfOrNull { it.second }
            val headline = avg ?: latest
            Column(
                Modifier.fillMaxWidth().clip(OmbShapes.tile).background(c.sunContainer).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                FigureOf(
                    headline?.toString() ?: "—",
                    headline?.let { stressLevel(it) } ?: stringResource(R.string.h_stress),
                    c.onSunContainer,
                    size = 64,
                )
                Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HeroStat(stringResource(R.string.today_stress_latest), latest?.toString(), Modifier.weight(1f), color = c.onSunContainer)
                    HeroStat(stringResource(R.string.h_lowest), min?.toString(), Modifier.weight(1f), color = c.onSunContainer)
                    HeroStat(stringResource(R.string.today_stress_highest), max?.toString(), Modifier.weight(1f), color = c.onSunContainer)
                }
            }
        }
        if (d.stress.isNotEmpty()) item(key = "chart") { StressChartCard(d) }
        if (d.stress.isNotEmpty()) item(key = "zones") { ZonesCard(d.stress.map { it.second }) }
        if (spot != null) {
            item(key = "spot") {
                SpotCard(stringResource(R.string.today_stress_spot), readingTime(spot.time, rememberClock()), spot.value.toString())
            }
        }
    }
    alertsLink(x, Metric.STRESS)
    item(key = "settings") {
        val navigator = nav
        val s = x.bandSettings[SettingKind.STRESS]?.let { StressSettings.read(it) }
        val line = if (s == null) {
            stringResource(R.string.today_settings_generic)
        } else {
            stringResource(
                R.string.today_sub,
                stringResource(if (s.allDay) R.string.today_all_day else R.string.today_on_demand),
                stringResource(if (s.relaxReminder) R.string.today_relax_on else R.string.today_relax_off),
            )
        }
        SettingsLink(R.drawable.ic_settings, stringResource(R.string.today_stress_settings), line) {
            navigator.push(Route.SettingsSub(SettingsPage.STRESS))
        }
    }
}

@Composable
internal fun HeroTile(bg: Color, fg: Color, icon: Int, label: String, value: String, meta: String, end: Boolean, modifier: Modifier) {
    Column(
        modifier.clip(OmbShapes.group).background(bg).padding(18.dp),
        horizontalAlignment = if (end) Alignment.End else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(painterResource(icon), null, Modifier.size(18.dp), tint = fg)
            Text(label, style = Omb.text.chip.copy(fontWeight = FontWeight.Bold), color = fg, maxLines = 1)
        }
        Text(value, style = OmbType.figureHero, color = fg, maxLines = 1)
        Spacer(Modifier.weight(1f))
        Text(meta, style = noteStyle(), color = fg, textAlign = if (end) TextAlign.End else TextAlign.Start)
    }
}

@Composable
private fun StressChartCard(d: DayData) {
    val c = Omb.colors
    val clock = rememberClock()
    val peak = d.stress.maxByOrNull { it.second }
    DetailCard {
        CardHeader(
            stringResource(R.string.today_through_day),
            peak?.let { stringResource(R.string.today_max_at, it.second, clock.ofDay(d.date, it.first)) },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(
                Modifier.height(140.dp).width(26.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                val axisStyle = Omb.text.meta.copy(lineHeight = Omb.text.meta.fontSize)
                listOf("100", "50", "0").forEach { Text(it, style = axisStyle, color = c.textSecondary) }
            }
            Column(Modifier.weight(1f)) {
                ChartWithAxis(c.textSecondary) {
                    DayLine(
                        listOf(LineSeries(d.stress, c.onSunContainer, width = 3.dp, fill = c.sunContainer.copy(alpha = 0.7f))),
                        0f, 100f, 140.dp, stringResource(R.string.h_stress),
                        grid = c.textSecondary.copy(alpha = 0.2f),
                    ) { second, value -> stringResource(R.string.today_sub, clock.ofDay(d.date, second), "$value · " + stressLevel(value)) }
                }
            }
        }
    }
}

@Composable
private fun ZonesCard(values: List<Int>) {
    val c = Omb.colors
    val counts = StressBand.entries.associateWith { b -> values.count { StressBand.of(it) == b } }
    val total = values.size.coerceAtLeast(1)
    val percents = counts.mapValues { (it.value * 100f / total).roundToInt() }
    DetailCard {
        Text(stringResource(R.string.today_stress_levels), style = Omb.text.cardTitle, color = c.text)
        ShareBar(StressBand.entries.map { counts.getValue(it).toFloat() to it.color() }, 16.dp, 3.dp, roundEach = false)
        StressBand.entries.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                pair.forEach { b ->
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Swatch(b.color(), size = 14.dp)
                        Text(stringResource(b.label), style = Omb.text.rowTitle.copy(fontWeight = FontWeight.Bold), color = c.text, modifier = Modifier.weight(1f))
                        Text(stringResource(R.string.today_percent, percents.getValue(b)), style = Omb.text.rowTitle, color = c.text)
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ Blood oxygen

/** The big average of a day or a period, with its lowest reading and [note] saying when that was. */
@Composable
internal fun Spo2Hero(label: String, avg: Int?, lowest: Int?, note: String?) {
    val c = Omb.colors
    Row(
        Modifier.fillMaxWidth().clip(OmbShapes.tile).background(c.primaryContainer).padding(20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(painterResource(R.drawable.ic_water_drop), null, Modifier.size(18.dp), tint = c.onPrimaryContainer)
                Text(label, style = Omb.text.chip.copy(fontWeight = FontWeight.Bold), color = c.onPrimaryContainer)
            }
            Text(
                avg?.let { stringResource(R.string.today_percent, it) } ?: "—",
                style = OmbType.figureXL.copy(fontSize = 64.sp, letterSpacing = (-2).sp),
                color = c.onPrimaryContainer,
                maxLines = 1,
            )
        }
        if (lowest != null && note != null) {
            Column(
                Modifier.clip(RoundedCornerShape(20.dp)).background(c.surface).padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.End,
            ) {
                Text(stringResource(R.string.h_lowest), style = Omb.text.rowSub.copy(fontWeight = FontWeight.Bold), color = c.text)
                Text(stringResource(R.string.today_percent, lowest), style = OmbType.figureM.copy(fontSize = 22.sp), color = c.onRoseContainer)
                Text(note, style = Omb.text.rowSub.copy(fontWeight = FontWeight.Bold), color = c.text)
            }
        }
    }
}

private fun LazyListScope.spo2Detail(x: DetailContext) {
    val d = x.d
    val spot = d.manual.lastOrNull { it.kind == ManualKind.SPO2 }
    val night = x.extras?.night
    // The night that ended this morning, in seconds of this day (its evening half is the day before).
    val sleepSpan = night?.let { n ->
        val from = (n.session.start - x.dayStart).coerceIn(0, 86_400).toInt()
        val to = (n.session.end - x.dayStart).coerceIn(0, 86_400).toInt()
        (from to to).takeIf { to > from }
    }
    if (d.spo2.isEmpty() && spot == null) {
        item(key = "empty") { NoDataCard() }
    } else {
        if (d.spo2.isNotEmpty()) {
            item(key = "hero") {
                val avg = d.avgSpo2 ?: d.spo2.map { it.second }.average().roundToInt()
                val lowest = d.spo2.minBy { it.second }
                val time = rememberClock().ofDay(d.date, lowest.first)
                val asleep = sleepSpan != null && lowest.first in sleepSpan.first..sleepSpan.second
                Spo2Hero(
                    stringResource(if (x.isToday) R.string.today_average_today else R.string.h_average),
                    avg,
                    lowest.second,
                    if (asleep) stringResource(R.string.today_time_asleep, time) else time,
                )
            }
            item(key = "hours") { Spo2HoursCard(d, x.nowHour, sleepSpan) }
        }
        if (night != null && sleepSpan != null) {
            val during = d.spo2.filter { it.first in sleepSpan.first..sleepSpan.second }
            val avg = night.session.avgSpo2 ?: during.takeIf { it.isNotEmpty() }?.map { it.second }?.average()?.roundToInt()
            if (avg != null) {
                item(key = "sleep") {
                    val c = Omb.colors
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(c.surfaceContainer).padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Disc(R.drawable.ic_bedtime, c.primaryContainer, c.onPrimaryContainer, size = 44.dp, radius = 14.dp, iconSize = 22.dp)
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.today_during_sleep), style = Omb.text.rowTitle, color = c.text)
                            Text(stringResource(R.string.today_during_sleep_sub, avg, minutesBelow(during, SPO2_LOW), SPO2_LOW), style = Omb.text.rowSub, color = c.textSecondary)
                        }
                    }
                }
            }
        }
        if (spot != null) {
            item(key = "spot") {
                SpotCard(stringResource(R.string.today_spo2_spot), readingTime(spot.time, rememberClock()), stringResource(R.string.today_percent, spot.value))
            }
        }
    }
    alertsLink(x, Metric.SPO2)
    item(key = "settings") {
        val navigator = nav
        val s = x.bandSettings[SettingKind.SPO2]?.let { SpO2Settings.read(it) }
        val line = if (s == null) {
            stringResource(R.string.today_settings_generic)
        } else {
            val mode = stringResource(
                when (s.mode) {
                    0 -> R.string.today_on_demand
                    1 -> R.string.today_during_sleep
                    else -> R.string.today_all_day
                },
            )
            val alert = if (s.lowAlert) stringResource(R.string.today_alert_below_percent, s.lowThreshold) else stringResource(R.string.today_alerts_off)
            stringResource(R.string.today_sub, mode, alert)
        }
        SettingsLink(R.drawable.ic_settings, stringResource(R.string.today_spo2_settings), line) {
            navigator.push(Route.SettingsSub(SettingsPage.BLOOD_OXYGEN))
        }
    }
}

/**
 * Roughly how long the readings sat below [threshold]: each low reading counts until the next
 * reading, at most 15 minutes, since the band samples SpO₂ unevenly.
 */
private fun minutesBelow(readings: List<Pair<Int, Int>>, threshold: Int): Int {
    val sorted = readings.sortedBy { it.first }
    return sorted.withIndex().sumOf { (i, r) ->
        if (r.second >= threshold) return@sumOf 0
        val next = sorted.getOrNull(i + 1)?.first ?: (r.first + 60)
        ((next - r.first).coerceIn(60, 15 * 60)) / 60
    }
}

@Composable
private fun Spo2HoursCard(d: DayData, nowHour: Int?, sleepSpan: Pair<Int, Int>?) {
    val c = Omb.colors
    val clock = rememberClock()
    val hourly = (0 until 24).map { h -> d.spo2.filter { it.first / 3600 == h }.map { it.second }.takeIf { it.isNotEmpty() }?.average()?.roundToInt() }
    val bars = hourly.mapIndexed { h, v ->
        when {
            v == null -> Bar(null, c.textSecondary.copy(alpha = 0.2f))
            else -> Bar(((v - 85) / 15f).coerceIn(0.06f, 1f), if (v < SPO2_LOW) c.onRoseContainer else c.primary)
        }
    }.let { list -> if (nowHour != null) list.mapIndexed { h, b -> if (h > nowHour) Bar(null, c.textSecondary.copy(alpha = 0.2f)) else b } else list }
    DetailCard {
        CardHeader(stringResource(R.string.today_through_day), stringResource(R.string.today_spo2_scale))
        ChartWithAxis(c.textSecondary) {
            Box {
                if (sleepSpan != null) SpanBehind(sleepSpan.first, sleepSpan.second, c.primaryContainer.copy(alpha = 0.6f), 124.dp)
                Bars(bars, 124.dp, stringResource(R.string.today_spo2)) { h ->
                    hourly[h]?.takeIf { nowHour == null || h <= nowHour }?.let { hourTip(clock, h, stringResource(R.string.today_percent, it)) }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            if (sleepSpan != null) {
                LegendItem(c.primaryContainer, stringResource(R.string.today_asleep_range, clock.ofDay(d.date, sleepSpan.first), clock.ofDay(d.date, sleepSpan.second)))
            }
            if (hourly.any { it != null && it < SPO2_LOW }) LegendItem(c.onRoseContainer, stringResource(R.string.today_below_percent, SPO2_LOW))
        }
    }
}

// ------------------------------------------------------------------ Calories

private fun LazyListScope.caloriesDetail(x: DetailContext, week: List<WeekDay>?, onEditGoals: () -> Unit) {
    val d = x.d
    val inputs = x.extras?.inputs?.let { if (x.isToday) it.withLive(x.live) else it }
    val active = inputs?.activeKcal ?: d.activity.withLive(x.live.takeIf { x.isToday }).activeKcal
    val ex = x.extras
    if (active == null) {
        item(key = "empty") { NoDataCard() }
    } else {
        item(key = "hero") { CaloriesHero(active, d.totalKcal, x) }
        if (ex != null) {
            item(key = "hours") { CaloriesHoursCard(ex, x) }
            item(key = "sources") { SourcesCard(ex, active) }
            weekCard(x, week, GoalKind.CALORIES) { it.activeKcal }
        }
    }
    item(key = "goal") {
        SettingsLink(
            R.drawable.ic_flag,
            stringResource(R.string.today_calorie_goal, formatInt(x.vm.target(GoalKind.CALORIES))),
            stringResource(R.string.today_calorie_goal_sub),
            onEditGoals,
        )
    }
}

@Composable
private fun CaloriesHero(active: Int, total: Int?, x: DetailContext) {
    val c = Omb.colors
    val goal = x.vm.target(GoalKind.CALORIES)
    val left = goal - active
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.tile).background(c.primary).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FigureOf(formatInt(active), stringResource(R.string.today_of_kcal, formatInt(goal)), c.onPrimary, size = 64)
                Text(
                    when {
                        left <= 0 -> stringResource(R.string.today_goal_reached)
                        x.isToday -> stringResource(R.string.today_kcal_left, formatInt(left))
                        else -> stringResource(R.string.today_kcal_short, formatInt(left))
                    },
                    style = Omb.text.chip.copy(fontWeight = FontWeight.SemiBold),
                    color = c.onPrimary.copy(alpha = 0.85f),
                )
            }
            Disc(R.drawable.ic_local_fire, c.onPrimary.copy(alpha = 0.15f), c.onPrimary, size = 48.dp, radius = 16.dp, iconSize = 24.dp)
        }
        Track(active / goal.toFloat(), c.onPrimary.copy(alpha = 0.25f), c.onPrimary, 10.dp)
        if (total != null && total >= active) {
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                InverseStat(stringResource(R.string.today_total_burned), stringResource(R.string.today_kcal, formatInt(total)), end = false, Modifier.weight(1f))
                InverseStat(stringResource(R.string.today_resting_estimated), stringResource(R.string.today_kcal, formatInt(total - active)), end = true, Modifier.weight(1f))
            }
        }
    }
}

@Composable
internal fun InverseStat(label: String, value: String, end: Boolean, modifier: Modifier) {
    val c = Omb.colors
    Column(
        modifier.fillMaxHeight().clip(RoundedCornerShape(20.dp)).background(c.onPrimary.copy(alpha = 0.12f)).padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalAlignment = if (end) Alignment.End else Alignment.Start,
    ) {
        Text(label, style = Omb.text.rowSub.copy(fontWeight = FontWeight.Bold), color = c.onPrimary.copy(alpha = 0.85f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(value, style = OmbType.figureM, color = c.onPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun CaloriesHoursCard(ex: DayExtras, x: DetailContext) {
    val c = Omb.colors
    val clock = rememberClock()
    val now = x.nowHour
    val workoutHours = (0 until 24).associateWith { h ->
        val hs = x.dayStart + h * 3600
        ex.workouts.firstOrNull { it.start < hs + 3600 && it.end > hs }
    }
    val max = x.d.hourlyKcal.filterNotNull().maxOrNull()?.coerceAtLeast(1) ?: 1
    val bars = x.d.hourlyKcal.mapIndexed { h, v ->
        when {
            now != null && h > now -> Bar(null, c.textSecondary.copy(alpha = 0.2f))
            v == null || v <= 0 -> Bar(null, c.primary)
            workoutHours[h] != null -> Bar(v / max.toFloat(), c.sunContainer)
            else -> Bar(v / max.toFloat(), c.primary)
        }
    }
    val peak = x.d.hourlyKcal.withIndex().maxByOrNull { it.value ?: 0 }?.takeIf { (it.value ?: 0) > 0 }
    val note = peak?.let { p ->
        val w = workoutHours[p.index]
        if (w != null) stringResource(R.string.today_sub, clock.hour(p.index), stringResource(Sports.of(w).nameRes)) else stringResource(R.string.today_peak_hour, clock.hour(p.index))
    }
    DetailCard {
        CardHeader(stringResource(R.string.today_through_day), note)
        ChartWithAxis(c.textSecondary) {
            Bars(bars, 96.dp, stringResource(R.string.today_calories_by_hour)) { h ->
                if (now != null && h > now) {
                    null
                } else {
                    val kcal = x.d.hourlyKcal[h]?.let { stringResource(R.string.today_kcal, formatInt(it)) } ?: stringResource(R.string.today_nothing_recorded)
                    hourTip(clock, h, workoutHours[h]?.let { stringResource(R.string.today_sub, kcal, stringResource(Sports.of(it).nameRes)) } ?: kcal)
                }
            }
        }
    }
}

@Composable
private fun SourcesCard(ex: DayExtras, active: Int) {
    val c = Omb.colors
    val clock = rememberClock()
    val navigator = nav
    val workouts = ex.workouts.filter { (it.kcal ?: 0) > 0 }
    val fromWorkouts = workouts.sumOf { it.kcal ?: 0 }.coerceAtMost(active)
    val movement = (active - fromWorkouts).coerceAtLeast(0)
    DetailCard {
        Text(stringResource(R.string.today_sources), style = Omb.text.cardTitle, color = c.text)
        ShareBar(listOf(fromWorkouts.toFloat() to c.sunContainer, movement.toFloat() to c.primary), 12.dp, 4.dp, roundEach = true)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            workouts.forEach { w ->
                val minutes = ((w.durationS ?: (w.end - w.start).toInt()) / 60).coerceAtLeast(1)
                SourceRow(
                    R.drawable.ic_directions_run, c.sunContainer, c.onSunContainer,
                    stringResource(Sports.of(w).nameRes),
                    stringResource(R.string.today_sub, clock.at(w.start), formatMinutes(minutes)),
                    w.kcal ?: 0,
                ) { navigator.push(Route.Workout(w.start)) }
            }
            SourceRow(
                R.drawable.ic_directions_walk, c.primaryContainer, c.onPrimaryContainer,
                stringResource(R.string.today_everyday_movement), stringResource(R.string.today_everyday_movement_sub), movement, null,
            )
        }
    }
}

@Composable
private fun SourceRow(icon: Int, bg: Color, fg: Color, title: String, subtitle: String, kcal: Int, onClick: (() -> Unit)?) {
    val c = Omb.colors
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Disc(icon, bg, fg, size = 40.dp)
        Column(Modifier.weight(1f)) {
            Text(title, style = Omb.text.rowTitle, color = c.text, maxLines = 1)
            Text(subtitle, style = Omb.text.rowSub, color = c.textSecondary, maxLines = 1)
        }
        Text(formatInt(kcal), style = OmbType.figureM.copy(fontSize = 18.sp), color = c.text)
    }
}
