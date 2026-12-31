package club.touchtech.openmemeband.ui.trends

import android.text.format.DateFormat
import androidx.annotation.StringRes
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.AbsoluteRoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.GoalKind
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.NightScore
import club.touchtech.openmemeband.health.ResolvedSleepDetails
import club.touchtech.openmemeband.health.SleepDetails
import club.touchtech.openmemeband.health.SleepScores
import club.touchtech.openmemeband.protocol.activity.SleepDays
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.NudgeCard
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.OmbTopBar
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.Segmented
import club.touchtech.openmemeband.ui.components.chartCard
import club.touchtech.openmemeband.ui.components.corners
import club.touchtech.openmemeband.ui.components.dimmedUnless
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.health.SleepNight
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.Period
import club.touchtech.openmemeband.ui.today.PeriodArrows
import club.touchtech.openmemeband.ui.today.dateRange
import club.touchtech.openmemeband.ui.today.monthName
import club.touchtech.openmemeband.ui.today.rememberPageListState
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlinx.coroutines.launch

/**
 * Sleep: Day, Week and Month views.
 *
 * In Day view each page is one wake-up day with the main sleep in focus and any naps or secondary
 * sleep stretches from that same night/day shown as cards inside it. Week and Month views match
 * the metric detail screens' period views; tapping any bar or night opens that day in Day view.
 */
@Composable
fun SleepScreen(sleepVm: SleepViewModel = viewModel()) {
    val health: HealthViewModel = viewModel()
    val features: FeaturesViewModel = viewModel()
    val days by sleepVm.days.collectAsStateWithLifecycle()
    val sync by health.sync.collectAsStateWithLifecycle()
    val settings by features.settings.collectAsStateWithLifecycle()
    val connected = bandConnected()
    LaunchedEffect(connected) { if (connected) health.syncIfStale() }
    val navigator = nav
    val goalHours = settings.dailyGoals.firstOrNull { it.kind == GoalKind.SLEEP }?.target ?: 8
    val title = stringResource(R.string.sleep_title)
    val syncSubtitle = syncText(sync, lower = false)
    var period by rememberSaveable { mutableStateOf(Period.DAY) }
    // The wake-up date shown in Day view (as epochDay); null follows the latest day.
    var shownDay by rememberSaveable { mutableStateOf<Long?>(null) }
    var infoDialog by rememberSaveable { mutableStateOf<MetricInfo?>(null) }
    val noBeatsHiddenThrough by sleepVm.noBeatsHiddenThrough.collectAsStateWithLifecycle()
    val today = LocalDate.now()
    val locale = uiLocale()
    val firstDay = remember(locale) { Period.firstDayOfWeek(locale) }

    Column(Modifier.fillMaxSize().background(Omb.colors.surface).windowInsetsPadding(WindowInsets.statusBars)) {
        val allDays = days
        if (allDays.isNullOrEmpty()) {
            OmbTopBar(title, onBack = { navigator.back() }, subtitle = syncSubtitle)
            if (allDays != null) SleepPage(rememberLazyListState()) { item(key = "empty") { EmptySleep() } }
            return@Column
        }

        val selectedDate = shownDay?.let(LocalDate::ofEpochDay) ?: allDays.last().date

        if (period == Period.DAY) {
            val pager = rememberPagerState(initialPage = allDays.indexOfDate(shownDay)) { allDays.size }
            LaunchedEffect(allDays, shownDay) {
                val target = allDays.indexOfDate(shownDay)
                if (target != pager.currentPage) pager.scrollToPage(target)
            }
            LaunchedEffect(allDays) {
                snapshotFlow { pager.settledPage }.collect { p ->
                    val clamped = p.coerceIn(0, allDays.lastIndex)
                    shownDay = if (clamped >= allDays.lastIndex) null else allDays[clamped].date.toEpochDay()
                }
            }
            val scope = rememberCoroutineScope()
            val currentIdx = pager.currentPage.coerceIn(0, allDays.lastIndex)
            val currentDay = allDays[currentIdx]
            // Read the nights either side ahead, so stepping to one shows its stages without a wait.
            LaunchedEffect(allDays, currentIdx) {
                listOf(currentIdx - 1, currentIdx + 1).forEach { i -> allDays.getOrNull(i)?.let { sleepVm.loadDay(it) } }
            }
            val subtitle = sleepDaySubtitle(currentDay.main, isLatest = currentIdx == allDays.lastIndex)

            OmbTopBar(
                title = title,
                onBack = { navigator.back() },
                subtitle = subtitle,
                actions = {
                    PeriodArrows(
                        Period.DAY,
                        canPrevious = currentIdx > 0,
                        canNext = currentIdx < allDays.lastIndex,
                    ) { step ->
                        scope.launch { pager.animateScrollToPage((currentIdx + step).coerceIn(0, allDays.lastIndex)) }
                    }
                },
            )
            SleepPeriodSwitcher(period) { period = it }
            HorizontalPager(
                state = pager,
                modifier = Modifier.fillMaxSize(),
                key = { allDays[it].date.toEpochDay() },
                verticalAlignment = Alignment.Top,
            ) { page ->
                val day = allDays[page]
                // Read again after a sync even when the night itself is unchanged (its HRV may be new).
                val version by sleepVm.version.collectAsStateWithLifecycle()
                val known = remember(sleepVm, day, version) { sleepVm.cachedDay(day) }
                val loaded by produceState(known, day, version) { value = sleepVm.loadDay(day) }
                val mainNight = loaded?.main ?: SleepNight(day.main, emptyList(), null)
                val extras = loaded?.extras ?: day.extras.map { SleepNight(it, emptyList(), null) }
                val details = loaded?.details ?: remember(day.main) { SleepDetails.resolve(day.main, day.main.asleepMin) }
                SleepPage(rememberPageListState(pager, page)) {
                    item(key = "hero") { SleepHero(mainNight, loaded?.score, extras, goalHours) }
                    item(key = "stages") { NightCard(mainNight, details) }
                    item(key = "stageTiles") { StageTiles(mainNight) }
                    val s = mainNight.session
                    if (hasOvernightVitals(s, details, mainNight.hrv)) {
                        item(key = "vitals") {
                            OvernightVitals(s, details, mainNight.hrv, loaded?.rmssdBaseline, loaded?.rmssdPosition) { infoDialog = it }
                        }
                    }
                    if (loaded?.noBeats == true && noBeatsHiddenThrough.let { it == null || s.end > it }) {
                        item(key = "noBeats") {
                            NudgeCard(
                                icon = R.drawable.ic_monitor_heart,
                                title = stringResource(R.string.sleep_no_beats_title),
                                subtitle = stringResource(R.string.sleep_no_beats_sub),
                                action = stringResource(R.string.sleep_no_beats_action),
                                onAction = { navigator.push(Route.SettingsSub(SettingsPage.SLEEP_TRACKING)) },
                                closeLabel = stringResource(R.string.sleep_no_beats_close),
                                onClose = sleepVm::dismissNoBeats,
                            )
                        }
                    }
                    if (extras.isNotEmpty()) item(key = "naps") { NapCards(extras) }
                }
            }
        } else {
            key(period, today) {
                val pager = rememberPagerState(initialPage = period.pageOf(selectedDate, today, firstDay)) { period.pages }
                val scope = rememberCoroutineScope()
                val shownStart = period.startAt(pager.currentPage, today, firstDay)
                val subtitle = sleepPeriodSubtitle(period, shownStart, today)

                OmbTopBar(
                    title = title,
                    onBack = { navigator.back() },
                    subtitle = subtitle,
                    actions = {
                        PeriodArrows(period, canPrevious = pager.currentPage > 0, canNext = pager.currentPage < period.last) { step ->
                            scope.launch { pager.animateScrollToPage((pager.currentPage + step).coerceIn(0, period.last)) }
                        }
                    },
                )
                SleepPeriodSwitcher(period) { period = it }
                HorizontalPager(
                    state = pager,
                    modifier = Modifier.fillMaxSize(),
                    key = { it },
                    verticalAlignment = Alignment.Top,
                ) { page ->
                    val start = period.startAt(page, today, firstDay)
                    val flow = remember(period, start) { sleepVm.period(period, start) }
                    val initial = remember(period, start) { sleepVm.cachedPeriod(period, start) }
                    val pd by flow.collectAsStateWithLifecycle(initial)
                    SleepPage(rememberPageListState(pager, page)) {
                        val p = pd ?: return@SleepPage
                        sleepPeriod(
                            data = p,
                            goalHours = goalHours,
                            today = today,
                            selected = selectedDate,
                            onInfo = { infoDialog = it },
                            onOpenDay = { picked ->
                                shownDay = picked.toEpochDay()
                                period = Period.DAY
                            },
                        )
                    }
                }
            }
        }
    }

    infoDialog?.let { info ->
        MetricInfoDialog(info) { infoDialog = null }
    }
}

@Composable
private fun SleepPeriodSwitcher(period: Period, onSelect: (Period) -> Unit) {
    Box(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp), contentAlignment = Alignment.Center) {
        Segmented(
            options = listOf(
                Period.DAY to stringResource(R.string.today_period_day),
                Period.WEEK to stringResource(R.string.today_period_week),
                Period.MONTH to stringResource(R.string.today_period_month),
            ),
            selected = period,
            onSelect = onSelect,
        )
    }
}

@Composable
private fun sleepPeriodSubtitle(period: Period, start: LocalDate, today: LocalDate): String = when (period) {
    Period.WEEK -> {
        val range = dateRange(start, period.endOf(start))
        if (period.startOf(today) == start) stringResource(R.string.today_sub, stringResource(R.string.today_this_week), range) else range
    }
    Period.MONTH -> if (period.startOf(today) == start) stringResource(R.string.today_this_month) else monthName(start)
    Period.DAY -> ""
}

/** The day's naps and secondary sleep stretches as cards under the main sleep. */
@Composable
private fun NapCards(naps: List<SleepNight>) {
    val c = Omb.colors
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle(stringResource(R.string.sleep_naps))
        naps.forEach { nap ->
            val s = nap.session
            var expanded by remember(s.start) { mutableStateOf(false) }
            val hasDetails = nap.stages.isNotEmpty()
            val label = stringResource(if (SleepScores.isNap(s)) R.string.sleep_nap else R.string.sleep_extra)
            val metaParts = buildList {
                add("${clock(s.start)} → ${clock(s.end)}")
                s.avgHr?.let { add(stringResource(R.string.sleep_nap_hr, it)) }
            }.joinToString(" · ")
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(OmbShapes.group)
                    .background(c.surfaceContainer)
                    .then(if (hasDetails) Modifier.clickable { expanded = !expanded } else Modifier)
                    .animateContentSize()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(36.dp).clip(CircleShape).background(c.primaryContainer), contentAlignment = Alignment.Center) {
                        Icon(painterResource(R.drawable.ic_bedtime), null, Modifier.size(18.dp), tint = c.onPrimaryContainer)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(label, style = Omb.text.rowTitle, color = c.text)
                        Text(metaParts, style = Omb.text.rowSub, color = c.textSecondary)
                    }
                    Text(hm(s.asleepMin), style = Omb.text.cardTitle.copy(fontSize = 18.sp), color = c.text)
                    if (hasDetails) {
                        Icon(
                            painterResource(if (expanded) R.drawable.ic_expand_less else R.drawable.ic_expand_more),
                            null,
                            Modifier.size(20.dp),
                            tint = c.textSecondary,
                        )
                    }
                }
                if (expanded && hasDetails) {
                    val looks = sleepStageLooks().associateBy { it.stage }
                    val parts = listOf(SleepStage.DEEP, SleepStage.LIGHT, SleepStage.REM, SleepStage.AWAKE)
                        .map { it to nap.minutes(it) }
                        .filter { it.second > 0 }
                    if (parts.isNotEmpty()) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            parts.forEach { (stage, min) ->
                                val look = looks.getValue(stage)
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Box(Modifier.size(8.dp).clip(CircleShape).background(look.color))
                                    Text("${stringResource(look.label)} ${hm(min)}", style = Omb.text.meta, color = c.textSecondary)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** One page's column, with the designs' 16 dp gutter (as PushedScreen lays it out). */
@Composable
private fun SleepPage(state: LazyListState, content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        state = state,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = {
            content()
            item { Spacer(Modifier.windowInsetsPadding(WindowInsets.navigationBars)) }
        },
    )
}

// ------------------------------------------------------------------ Helpers

private val HealthStore.Sleep.asleepMin: Int
    get() = SleepViewModel.asleepMinutes(this)

private fun zoned(seconds: Long): ZonedDateTime = Instant.ofEpochSecond(seconds).atZone(ZoneId.systemDefault())

/** A night is named after the evening it began (sleep that starts after midnight still counts). */
private fun HealthStore.Sleep.nightDate(): LocalDate = if (SleepScores.isNap(this)) zoned(start).toLocalDate() else zoned(end).toLocalDate().minusDays(1)

/** The page for [epochDay]; the latest when it's null or not present. */
private fun List<SleepDays.Day<HealthStore.Sleep>>.indexOfDate(epochDay: Long?): Int {
    if (epochDay == null) return lastIndex
    return indexOfFirst { it.date.toEpochDay() == epochDay }.takeIf { it >= 0 } ?: lastIndex
}

private fun SleepNight.minutes(stage: SleepStage): Int {
    val s = session
    val reported = when (stage) {
        SleepStage.DEEP -> s.deepMin
        SleepStage.LIGHT -> s.lightMin
        SleepStage.REM -> s.remMin
        SleepStage.AWAKE -> s.awakeMin
        else -> null
    }
    return reported ?: (stages.filter { it.stage == stage }.sumOf { (it.end - it.start).toInt() } / 60)
}

@Composable
private fun EmptySleep() {
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(Omb.colors.surfaceContainer).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(stringResource(R.string.h_no_sleep_title), style = Omb.text.cardTitle, color = Omb.colors.text)
        Text(stringResource(R.string.h_no_sleep_body), style = Omb.text.body, color = Omb.colors.textSecondary)
    }
}

@Composable
private fun sleepDaySubtitle(s: HealthStore.Sleep, isLatest: Boolean): String {
    val locale = uiLocale()
    val day = DateTimeFormatter.ofPattern("EEE", locale)
    val isNap = SleepScores.isNap(s)
    return when {
        isNap && isLatest -> stringResource(R.string.h_last_nap)
        isNap -> stringResource(R.string.sleep_nap_on, DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "EEEdMMM"), locale).format(s.nightDate()))
        isLatest -> stringResource(
            R.string.today_sub,
            stringResource(R.string.sleep_last_night),
            stringResource(R.string.sleep_night_of, day.format(s.nightDate()), day.format(zoned(s.end))),
        )
        else -> stringResource(
            R.string.sleep_night_of_dated,
            day.format(s.nightDate()),
            day.format(zoned(s.end)),
            DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "dMMM"), locale).format(s.nightDate()),
        )
    }
}

// ------------------------------------------------------------------ Hero

/** Time asleep (deep + light + REM) as the headline over a night scene; the goal and the score with it. */
@Composable
private fun SleepHero(n: SleepNight, score: NightScore?, extras: List<SleepNight>, goalHours: Int) {
    val on = Omb.colors.onPrimaryContainer
    val s = n.session
    val asleep = s.asleepMin
    val extrasMin = extras.sumOf { it.session.asleepMin }
    SleepHeroCard(
        title = stringResource(R.string.sleep_time_asleep),
        asleep = hm(asleep),
        score = score?.value,
        scoreLabel = stringResource(R.string.sleep_score),
        scoreDescription = R.string.sleep_score_desc,
    ) {
        Text(
            stringResource(R.string.sleep_window, clock(s.start), clock(s.end)),
            style = Omb.text.button.copy(fontWeight = FontWeight.Bold),
            color = on,
        )
        if (!SleepScores.isNap(s)) {
            val goal = goalHours * 60
            Text(
                when {
                    asleep < goal -> stringResource(R.string.sleep_short_of_goal, span(goal - asleep), goalHours)
                    asleep > goal -> stringResource(R.string.sleep_over_goal, span(asleep - goal), goalHours)
                    else -> stringResource(R.string.sleep_met_goal, goalHours)
                },
                style = Omb.text.rowSub,
                color = on,
            )
        }
        if (extrasMin > 0) {
            Text(
                stringResource(R.string.sleep_total_with_naps, hm(asleep + extrasMin)),
                style = Omb.text.meta,
                color = on.copy(alpha = 0.85f),
            )
        }
    }
}

/** Time asleep in large figures over the night scene, with [lines] under it and the [score] beside it. */
@Composable
internal fun SleepHeroCard(
    title: String,
    asleep: String,
    score: Int?,
    scoreLabel: String,
    @StringRes scoreDescription: Int,
    lines: @Composable ColumnScope.() -> Unit,
) {
    val c = Omb.colors
    val on = c.onPrimaryContainer
    Box(Modifier.fillMaxWidth().clip(OmbShapes.hero).background(c.primaryContainer)) {
        NightScene(Modifier.matchParentSize())
        Row(
            // The room at the bottom keeps the text clear of the hills.
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, top = 18.dp, bottom = 30.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(painterResource(R.drawable.ic_bedtime), null, Modifier.size(17.dp), tint = on)
                    Text(title, style = Omb.text.chip, color = on)
                }
                Text(asleep, style = Omb.text.figureHero.copy(lineHeight = 50.sp, letterSpacing = (-2.4).sp), color = on)
                lines()
            }
            if (score != null) ScoreCookie(score, scoreLabel, stringResource(scoreDescription, score))
        }
    }
}

private const val SCENE_WIDTH = 354f
private const val SCENE_HEIGHT = 174f
private const val FAR_HILL = "M0 150Q62 167 124 157T207 139Q250 130 286 138T354 119V174H0Z"
private const val NEAR_HILL = "M0 160Q45 154 107 164T235 157T354 138V174H0Z"
private const val PINE = "M0 0L-5 14L-2 13L-8 23L-4 22L-10 32H10L4 22L8 23L2 13L5 14Z"
private const val SPARK = "M0 -6Q0.8 -0.9 5 0Q0.8 0.8 0 6Q-0.8 0.8 -5 0Q-1 -1 0 -6Z"

/** A shape or dot in the night scene: where it sits in scene units, and its scale (or radius). */
private class SceneItem(val x: Float, val y: Float, val scale: Float)

private val SPARKS = listOf(SceneItem(226f, 34f, 0.9f), SceneItem(323f, 20f, 0.78f))
private val DOTS = listOf(
    SceneItem(232f, 21f, 1.5f),
    SceneItem(342f, 51f, 1.3f),
    SceneItem(272f, 13f, 1.2f),
)
private val PINES = listOf(
    SceneItem(220f, 134f, 0.75f),
    SceneItem(230f, 137f, 0.61f),
    SceneItem(344f, 110f, 1.08f),
    SceneItem(329f, 123f, 0.68f),
    SceneItem(316f, 136f, 0.39f),
)

/**
 * Stars, hills and pines behind the hero. Only the hills stretch with the card's width: heights are
 * in dp, with the hills on the bottom edge and the stars hung from the top, so a taller card
 * (larger text, a naps line) just gets more sky.
 */
@Composable
private fun NightScene(modifier: Modifier) {
    val c = Omb.colors
    val far = if (c.isDark) c.onPrimary else c.inversePrimary
    val near = (if (c.isDark) c.surface else c.primary).copy(alpha = 0.67f).compositeOver(far)
    val star = (if (c.isDark) c.onPrimaryContainer else c.primary).copy(alpha = 0.9f)
    val (farHill, nearHill, pine, spark) = remember {
        listOf(FAR_HILL, NEAR_HILL, PINE, SPARK).map { PathParser().parsePathString(it).toPath() }
    }
    Canvas(modifier) {
        val unit = 1.dp.toPx()
        val stretch = size.width / SCENE_WIDTH
        val ground = size.height - SCENE_HEIGHT * unit
        fun draw(path: Path, item: SceneItem, top: Float, color: Color) = withTransform({
            translate(item.x * stretch, top + item.y * unit)
            scale(item.scale * unit, item.scale * unit, Offset.Zero)
        }) { drawPath(path, color) }
        // The low side of the hills belongs under the text, which starts on the right in RTL.
        scale(if (layoutDirection == LayoutDirection.Rtl) -1f else 1f, 1f) {
            SPARKS.forEach { draw(spark, it, 0f, star) }
            DOTS.forEach { drawCircle(star, it.scale * unit, Offset(it.x * stretch, it.y * unit)) }
            withTransform({
                translate(0f, ground)
                scale(stretch, unit, Offset.Zero)
            }) {
                drawPath(farHill, far)
                drawPath(nearHill, near)
            }
            PINES.forEach { draw(pine, it, ground, near) }
        }
    }
}

private const val COOKIE =
    "M100 2L106 4L112 9L117 14L122 17L128 17L135 15L143 14L149 15L153 20L156 27L158 34L161 39L166 42L173 44L180 47L185 51L186 57L185 65L183 72L183 78L186 83L191 88L196 94L198 100L196 106L191 112L186 117L183 122L183 128L185 135L186 143L185 149L180 153L173 156L166 158L161 161L158 166L156 173L153 180L149 185L143 186L135 185L128 183L122 183L117 186L112 191L106 196L100 198L94 196L88 191L83 186L78 183L72 183L65 185L57 186L51 185L47 180L44 173L42 166L39 161L34 158L27 156L20 153L15 149L14 143L15 135L17 128L17 122L14 117L9 112L4 106L2 100L4 94L9 88L14 83L17 78L17 72L15 65L14 57L15 51L20 47L27 44L34 42L39 39L42 34L44 27L47 20L51 15L57 14L65 15L72 17L78 17L83 14L88 9L94 4Z"

/** The score on a scalloped "cookie" (the design's 200-unit shape, drawn at 104 dp). */
@Composable
private fun ScoreCookie(score: Int, label: String, description: String) {
    val c = Omb.colors
    val path = remember { PathParser().parsePathString(COOKIE).toPath() }
    Box(Modifier.size(104.dp).clearAndSetSemantics { contentDescription = description }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            scale(size.width / 200f, size.height / 200f, pivot = Offset.Zero) { drawPath(path, c.primary) }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("$score", style = Omb.text.figureL.copy(fontSize = 34.sp, lineHeight = 34.sp, letterSpacing = 0.sp), color = c.onPrimary)
            Text(
                label,
                style = Omb.text.meta.copy(fontWeight = FontWeight.ExtraBold),
                color = c.onPrimary,
            )
        }
    }
}

// ------------------------------------------------------------------ Stages

internal data class StageLook(val stage: SleepStage, val label: Int, val color: Color)

@Composable
internal fun sleepStageLooks(): List<StageLook> {
    val c = Omb.colors
    return listOf(
        StageLook(SleepStage.DEEP, R.string.sleep_deep, c.primary),
        StageLook(SleepStage.LIGHT, R.string.sleep_light, c.primary.copy(alpha = if (c.isDark) 0.45f else 0.4f)),
        StageLook(SleepStage.REM, R.string.sleep_rem, if (c.isDark) c.onMintContainer else c.onPrimaryContainer),
        StageLook(SleepStage.AWAKE, R.string.sleep_awake, c.onRoseContainer.copy(alpha = if (c.isDark) 1f else 0.75f)),
    )
}

/** Lanes top to bottom: awake, REM, light, deep. */
private fun lane(stage: SleepStage): Int = when (stage) {
    SleepStage.AWAKE, SleepStage.OUT_OF_BED -> 0
    SleepStage.REM -> 1
    SleepStage.LIGHT, SleepStage.SLEEPING -> 2
    SleepStage.DEEP -> 3
}

/**
 * The night on one time line, from getting into bed to getting out when the band knows those times
 * and from falling asleep to waking up when it doesn't, with the time it took to fall asleep
 * flagged on it and sleep efficiency underneath.
 */
@Composable
private fun NightCard(n: SleepNight, details: ResolvedSleepDetails) {
    val c = Omb.colors
    val s = n.session
    // A bed time inside the sleep itself can't frame it, so the sleep's own end is used there.
    val bed = details.bedTime?.takeIf { it <= s.start }
    val out = details.outOfBedTime?.takeIf { it >= s.end }
    val hasChart = n.stages.isNotEmpty() && s.end > s.start
    Column(Modifier.fillMaxWidth().chartCard(OmbShapes.tile).clip(OmbShapes.tile).background(c.surfaceContainer).padding(18.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                stringResource(
                    when {
                        SleepScores.isNap(s) -> R.string.sleep_nap
                        details.hasDedicatedBedWindow -> R.string.sleep_your_night_in_bed
                        else -> R.string.sleep_your_night
                    },
                ),
                style = Omb.text.tileLabel,
                color = c.text,
                modifier = Modifier.weight(1f).alignByBaseline(),
            )
            val total = when {
                details.inBedSec != null -> R.string.sleep_total_in_bed to hm(SleepDetails.inBedMinutes(details.inBedSec))
                !details.hasDedicatedBedWindow && s.end > s.start -> R.string.sleep_total to hm(((s.end - s.start) / 60).toInt())
                else -> null
            }
            total?.let { (text, time) ->
                Text(
                    emphasised(
                        stringResource(text, time),
                        time,
                        Omb.text.figureM.toSpanStyle().copy(fontSize = 22.sp, color = c.text),
                    ),
                    style = Omb.text.meta,
                    color = c.textSecondary,
                    modifier = Modifier.alignByBaseline(),
                )
            }
        }
        if (hasChart) {
            StageChart(n, bed ?: s.start, out ?: s.end, details.fallAsleepSec, Modifier.padding(top = 12.dp))
        } else {
            Text(
                stringResource(R.string.sleep_no_stages),
                style = Omb.text.rowSub,
                color = c.textSecondary,
                modifier = Modifier.padding(top = 10.dp),
            )
        }
        if (hasChart || bed != null || out != null) {
            TimeAxis(
                start = bed ?: s.start,
                end = out ?: s.end,
                startLabel = stringResource(if (bed != null) R.string.sleep_got_in_bed else R.string.sleep_fell_asleep),
                endLabel = stringResource(if (out != null) R.string.sleep_got_out_of_bed else R.string.sleep_woke_up),
                modifier = Modifier.fillMaxWidth().padding(start = if (hasChart) 44.dp else 0.dp, top = 8.dp),
            )
        }
        NightFootnotes(
            listOfNotNull(
                details.efficiencyPct?.let { R.string.sleep_efficiency_line to stringResource(R.string.trends_percent, it) },
                SleepDetails.notAsleepMinutes(details.inBedSec, s.asleepMin)?.let { R.string.sleep_not_asleep to hm(it) },
                // Flagged on the chart when there is one.
                details.fallAsleepSec?.takeIf { !hasChart }?.let { R.string.sleep_to_fall_asleep to formatFallAsleep(it) },
            ),
        )
    }
}

/** The small line under the night: "92% sleep efficiency" and "39m not asleep" at either end. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NightFootnotes(notes: List<Pair<Int, String>>) {
    if (notes.isEmpty()) return
    val c = Omb.colors
    FlowRow(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        notes.forEach { (text, figure) ->
            Text(
                emphasised(stringResource(text, figure), figure, SpanStyle(color = c.text, fontWeight = FontWeight.ExtraBold)),
                style = Omb.text.rowSub,
                color = c.textSecondary,
            )
        }
    }
}

/** [full] with the [part] that was put into it in its own [style], wherever a language places it. */
internal fun emphasised(full: String, part: String, style: SpanStyle): AnnotatedString = buildAnnotatedString {
    append(full)
    val at = full.indexOf(part)
    if (at >= 0) addStyle(style, at, at + part.length)
}

/** The stages in their lanes between [from] and [to], the time awake in bed at either end marked. */
@Composable
private fun StageChart(n: SleepNight, from: Long, to: Long, fallAsleepSec: Int?, modifier: Modifier) {
    val c = Omb.colors
    val looks = sleepStageLooks().associateBy { it.stage }
    fun colorOf(stage: SleepStage) = when (stage) {
        SleepStage.OUT_OF_BED -> looks.getValue(SleepStage.AWAKE).color
        SleepStage.SLEEPING -> looks.getValue(SleepStage.LIGHT).color
        else -> looks.getValue(stage).color
    }
    val s = n.session
    val laneLabels = listOf(R.string.sleep_awake, R.string.sleep_rem, R.string.sleep_light, R.string.sleep_deep).map { stringResource(it) }
    Row(modifier, verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Column(Modifier.width(40.dp)) {
            laneLabels.forEach {
                Box(Modifier.height(26.dp), contentAlignment = Alignment.CenterStart) {
                    Text(it, style = Omb.text.meta, color = c.textSecondary, maxLines = 1, softWrap = false)
                }
            }
        }
        val grid = c.textSecondary.copy(alpha = 0.15f)
        val awakeInBed = c.sunContainer
        val span = (to - from).toFloat()

        // Where a time sits across the chart, 0..1.
        fun at(time: Long) = ((time - from) / span).coerceIn(0f, 1f)
        // The picked stage's bubble takes the flag's place while it is up.
        var picking by remember { mutableStateOf(false) }
        Box(Modifier.weight(1f)) {
            Canvas(Modifier.matchParentSize()) {
                val least = 4.dp.toPx()
                val corner = CornerRadius(4.dp.toPx())
                if (fallAsleepSec != null) {
                    val top = 13.dp.toPx()
                    drawRoundRect(awakeInBed, Offset(0f, top), Size(maxOf(size.width * at(s.start), least), size.height - top), corner)
                }
                if (to > s.end) {
                    val w = maxOf(size.width * (1f - at(s.end)), least)
                    val h = 104.dp.toPx()
                    drawRoundRect(awakeInBed, Offset(size.width - w, size.height - h), Size(w, h), corner)
                }
            }
            if (fallAsleepSec != null) {
                val time = formatFallAsleep(fallAsleepSec)
                Text(
                    emphasised(stringResource(R.string.sleep_to_fall_asleep, time), time, Omb.text.figureS.toSpanStyle().copy(fontSize = 15.sp)),
                    style = Omb.text.meta.copy(fontWeight = FontWeight.ExtraBold),
                    color = c.onSunContainer,
                    maxLines = 1,
                    modifier = Modifier
                        .align(AbsoluteAlignment.TopLeft)
                        .alpha(if (picking) 0f else 1f)
                        .clip(AbsoluteRoundedCornerShape(topLeft = 13.dp, topRight = 13.dp, bottomRight = 13.dp, bottomLeft = 0.dp))
                        .background(awakeInBed)
                        .padding(start = 10.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
                )
            }
            ChartScrub(
                slots = n.stages.size,
                tip = { i ->
                    n.stages.getOrNull(i)?.let { st ->
                        // Sleep the band didn't stage is drawn with light sleep but isn't called it.
                        val name = when (st.stage) {
                            SleepStage.SLEEPING -> R.string.sleep_asleep
                            SleepStage.OUT_OF_BED -> looks.getValue(SleepStage.AWAKE).label
                            else -> looks.getValue(st.stage).label
                        }
                        stringResource(
                            R.string.sleep_stage_tip,
                            stringResource(name),
                            clock(st.start),
                            clock(st.end),
                            hm(((st.end - st.start) / 60).toInt().coerceAtLeast(1)),
                        )
                    }
                },
                modifier = Modifier.padding(top = if (fallAsleepSec != null) 34.dp else 0.dp),
                center = { i -> n.stages.getOrNull(i)?.let { (at(it.start) + at(it.end)) / 2 } ?: 0f },
                // The stage under the finger; between two, the nearer one.
                slotAt = { f ->
                    val time = from + (f * span).toLong()
                    n.stages.indexOfFirst { time >= it.start && time < it.end }.takeIf { it >= 0 }
                        ?: n.stages.indices.minByOrNull { minOf(abs(n.stages[it].start - time), abs(n.stages[it].end - time)) }
                        ?: 0
                },
            ) { picked ->
                SideEffect { picking = picked != null }
                Canvas(Modifier.fillMaxWidth().height(104.dp)) {
                    val unit = size.height / 104f
                    for (i in 0 until 4) drawRect(grid, Offset(0f, (12 + 26 * i) * unit), Size(size.width, unit))
                    n.stages.forEachIndexed { i, st ->
                        val x0 = size.width * at(st.start)
                        val x1 = size.width * at(st.end)
                        val w = maxOf(x1 - x0 - 1.dp.toPx(), 3.dp.toPx())
                        val y = (3 + 26 * lane(st.stage)) * unit
                        drawRoundRect(colorOf(st.stage).dimmedUnless(i == picked, picked != null), Offset(x0, y), Size(w, 20 * unit), CornerRadius(5.dp.toPx()))
                    }
                }
            }
        }
    }
}

/** Start and end with what they are, and whole hours between (every 2 h on long nights) where they fit. */
@Composable
private fun TimeAxis(start: Long, end: Long, startLabel: String, endLabel: String, modifier: Modifier) {
    val ticks = remember(start, end) {
        buildList {
            val hours = (end - start) / 3600f
            if (hours >= 1.5f) {
                val step = if (hours >= 4f) 2 else 1
                var t = zoned(start).truncatedTo(ChronoUnit.HOURS).plusHours(1)
                while (t.toEpochSecond() < end) {
                    if (t.hour % step == 0) add(t.toEpochSecond())
                    t = t.plusHours(1)
                }
            }
        }
    }
    val c = Omb.colors
    Layout(
        modifier = modifier,
        content = {
            listOf(Triple(start, startLabel, Alignment.Start), Triple(end, endLabel, Alignment.End)).forEach { (time, label, side) ->
                Column(Modifier.semantics(mergeDescendants = true) {}, horizontalAlignment = side) {
                    Text(clock(time), style = Omb.text.figureS, color = c.text, maxLines = 1, softWrap = false)
                    Text(label, style = Omb.text.meta, color = c.textSecondary, maxLines = 1, softWrap = false)
                }
            }
            ticks.forEach { Text(clock(it), style = Omb.text.meta, color = c.textSecondary, maxLines = 1, softWrap = false) }
        },
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val placeables = measurables.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
        val (first, last) = placeables
        val gap = 8.dp.roundToPx()
        val endX = (width - last.width).coerceAtLeast(0)
        // With very large text the end drops below the start instead of running into it.
        val stacked = first.width + gap > endX
        val shown = mutableListOf<Pair<Int, Int>>()
        var edge = first.width
        ticks.forEachIndexed { i, tick ->
            val w = placeables[i + 2].width
            val x = ((tick - start).toFloat() / (end - start) * width - w / 2f).toInt()
            if (x >= edge + gap && x + w + gap <= endX) {
                shown += i + 2 to x
                edge = x + w
            }
        }
        layout(width, if (stacked) first.height + last.height else maxOf(first.height, last.height)) {
            first.place(0, 0)
            last.place(endX, if (stacked) first.height else 0)
            if (!stacked) shown.forEach { (i, x) -> placeables[i].place(x, 3.dp.roundToPx()) }
        }
    }
}

@Composable
private fun StageTiles(n: SleepNight) {
    val looks = sleepStageLooks()
    val minutes = looks.associate { it.stage to n.minutes(it.stage) }
    val total = minutes.values.sum()
    if (total <= 0) return
    val pct = minutes.mapValues { Math.round(it.value * 100f / total) }
    val maxPct = pct.values.maxOrNull()?.coerceAtLeast(1) ?: 1
    val shapes = mapOf(
        SleepStage.DEEP to corners(28.dp, 28.dp, 56.dp, 28.dp),
        SleepStage.LIGHT to corners(28.dp, 28.dp, 28.dp, 56.dp),
        SleepStage.REM to corners(28.dp, 56.dp, 28.dp, 28.dp),
        SleepStage.AWAKE to corners(56.dp, 28.dp, 28.dp, 28.dp),
    )
    val byStage = looks.associateBy { it.stage }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        listOf(SleepStage.DEEP to SleepStage.LIGHT, SleepStage.REM to SleepStage.AWAKE).forEach { (left, right) ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                listOf(left to false, right to true).forEach { (stage, end) ->
                    StageTile(
                        look = byStage.getValue(stage),
                        minutes = minutes.getValue(stage),
                        pct = pct.getValue(stage),
                        fill = pct.getValue(stage) / maxPct.toFloat(),
                        shape = shapes.getValue(stage),
                        end = end,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun StageTile(look: StageLook, minutes: Int, pct: Int, fill: Float, shape: Shape, end: Boolean, modifier: Modifier) {
    val c = Omb.colors
    val on = c.onPrimaryContainer
    Column(
        modifier.fillMaxHeight().clip(shape).background(c.primaryContainer).padding(16.dp),
        horizontalAlignment = if (end) Alignment.End else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(12.dp).clip(RoundedCornerShape(2.dp)).background(look.color))
            Text(stringResource(look.label), style = Omb.text.chip, color = on)
        }
        Text(hm(minutes), style = Omb.text.figureL.copy(fontSize = 26.sp, lineHeight = 28.sp, letterSpacing = (-0.65).sp), color = on)
        Box(
            Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(c.surface),
            contentAlignment = if (end) Alignment.CenterEnd else Alignment.CenterStart,
        ) {
            if (fill > 0f) Box(Modifier.fillMaxWidth(fill.coerceIn(0f, 1f)).fillMaxHeight().clip(CircleShape).background(look.color))
        }
        Text(stringResource(R.string.sleep_pct_night, pct), style = Omb.text.meta, color = on)
    }
}

/** "14m", or "< 1m" for anything under a minute. */
@Composable
internal fun formatFallAsleep(seconds: Int): String = when {
    seconds <= 0 -> hm(0)
    seconds < 60 -> stringResource(R.string.sleep_less_than_min)
    else -> hm(Math.round(seconds / 60f))
}
