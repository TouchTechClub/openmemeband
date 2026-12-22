package club.touchtech.openmemeband.ui.trends

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.GoalKind
import club.touchtech.openmemeband.health.BandHrvSummary
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.NightScore
import club.touchtech.openmemeband.health.ResolvedSleepDetails
import club.touchtech.openmemeband.health.SleepDetails
import club.touchtech.openmemeband.protocol.activity.NightlyHrv
import club.touchtech.openmemeband.protocol.activity.SleepDays
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.InfoButton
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
                SleepPage(rememberLazyListState()) {
                    item(key = "hero") { SleepHero(mainNight, loaded?.score, extras, goalHours, details) }
                    item(key = "stages") { StageTimeline(mainNight) }
                    item(key = "stageTiles") { StageTiles(mainNight) }
                    if (details.hasTimingOrEfficiency) {
                        item(key = "sleepDetails") { SleepDetailsCard(details) }
                    }
                    val s = mainNight.session
                    if (s.avgHr != null || s.avgSpo2 != null) item(key = "vitals") { Vitals(s) }
                    details.bandHrv?.let { bandHrv ->
                        item(key = "bandHrv") { BandHrvCard(bandHrv) { infoDialog = MetricInfo.BAND_HRV } }
                    }
                    mainNight.hrv?.let { hrv ->
                        item(key = "hrv") {
                            HrvStat(
                                rmssd = hrv,
                                baseline = loaded?.rmssdBaseline,
                                position = loaded?.rmssdPosition,
                                secondary = details.bandHrv != null,
                            ) { infoDialog = MetricInfo.HRV }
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
                    SleepPage(rememberLazyListState()) {
                        val p = pd ?: return@SleepPage
                        sleepPeriod(p, goalHours, today, selectedDate) { picked ->
                            shownDay = picked.toEpochDay()
                            period = Period.DAY
                        }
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
            val label = stringResource(if (s.nap || s.asleepMin < 180) R.string.sleep_nap else R.string.sleep_extra)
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
private fun HealthStore.Sleep.nightDate(): LocalDate = if (nap) zoned(start).toLocalDate() else zoned(end).toLocalDate().minusDays(1)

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
    return when {
        s.nap && isLatest -> stringResource(R.string.h_last_nap)
        s.nap -> stringResource(R.string.sleep_nap_on, DateTimeFormatter.ofPattern("EEE d MMM", locale).format(s.nightDate()))
        isLatest -> stringResource(
            R.string.today_sub,
            stringResource(R.string.sleep_last_night),
            stringResource(R.string.sleep_night_of, day.format(s.nightDate()), day.format(zoned(s.end))),
        )
        else -> stringResource(
            R.string.sleep_night_of_dated,
            day.format(s.nightDate()),
            day.format(zoned(s.end)),
            DateTimeFormatter.ofPattern("d MMM", locale).format(s.nightDate()),
        )
    }
}

// ------------------------------------------------------------------ Hero

/** Time asleep (deep + light + REM) as the headline; time in bed, the goal and the score with it. */
@Composable
private fun SleepHero(n: SleepNight, score: NightScore?, extras: List<SleepNight>, goalHours: Int, details: ResolvedSleepDetails) {
    val c = Omb.colors
    val on = c.onPrimaryContainer
    val s = n.session
    val asleep = s.asleepMin
    val extrasMin = extras.sumOf { it.session.asleepMin }
    Row(
        Modifier.fillMaxWidth().clip(OmbShapes.hero).background(c.primaryContainer).padding(20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.sleep_asleep), style = Omb.text.chip, color = on)
            Text(hm(asleep), style = Omb.text.figureHero.copy(lineHeight = 50.sp, letterSpacing = (-2.4).sp), color = on)
            Text(
                if (details.hasDedicatedBedWindow) {
                    stringResource(R.string.sleep_window, clock(s.start), clock(s.end))
                } else {
                    stringResource(R.string.sleep_in_bed, clock(s.start), clock(s.end), hm(((s.end - s.start) / 60).toInt()))
                },
                style = Omb.text.button.copy(fontWeight = FontWeight.Bold),
                color = on,
            )
            if (!s.nap) {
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
        if (score != null) ScoreCookie(score)
    }
}

private const val COOKIE =
    "M100 2L106 4L112 9L117 14L122 17L128 17L135 15L143 14L149 15L153 20L156 27L158 34L161 39L166 42L173 44L180 47L185 51L186 57L185 65L183 72L183 78L186 83L191 88L196 94L198 100L196 106L191 112L186 117L183 122L183 128L185 135L186 143L185 149L180 153L173 156L166 158L161 161L158 166L156 173L153 180L149 185L143 186L135 185L128 183L122 183L117 186L112 191L106 196L100 198L94 196L88 191L83 186L78 183L72 183L65 185L57 186L51 185L47 180L44 173L42 166L39 161L34 158L27 156L20 153L15 149L14 143L15 135L17 128L17 122L14 117L9 112L4 106L2 100L4 94L9 88L14 83L17 78L17 72L15 65L14 57L15 51L20 47L27 44L34 42L39 39L42 34L44 27L47 20L51 15L57 14L65 15L72 17L78 17L83 14L88 9L94 4Z"

/** The score on a scalloped "cookie" (the design's 200-unit shape, drawn at 104 dp). */
@Composable
private fun ScoreCookie(score: NightScore) {
    val c = Omb.colors
    val path = remember { PathParser().parsePathString(COOKIE).toPath() }
    val description = stringResource(R.string.sleep_score_desc, score.value)
    Box(Modifier.size(104.dp).clearAndSetSemantics { contentDescription = description }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            scale(size.width / 200f, size.height / 200f, pivot = Offset.Zero) { drawPath(path, c.primary) }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("${score.value}", style = Omb.text.figureL.copy(fontSize = 34.sp, lineHeight = 34.sp, letterSpacing = 0.sp), color = c.onPrimary)
            Text(
                stringResource(R.string.sleep_score),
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

@Composable
private fun StageTimeline(n: SleepNight) {
    val c = Omb.colors
    val looks = sleepStageLooks().associateBy { it.stage }
    fun colorOf(stage: SleepStage) = when (stage) {
        SleepStage.OUT_OF_BED -> looks.getValue(SleepStage.AWAKE).color
        SleepStage.SLEEPING -> looks.getValue(SleepStage.LIGHT).color
        else -> looks.getValue(stage).color
    }
    val s = n.session
    Column(
        Modifier.fillMaxWidth().chartCard(OmbShapes.tile).clip(OmbShapes.tile).background(c.surfaceContainer).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(stringResource(R.string.sleep_stages_title), style = Omb.text.tileLabel, color = c.text)
        if (n.stages.isEmpty() || s.end <= s.start) {
            Text(stringResource(R.string.sleep_no_stages), style = Omb.text.rowSub, color = c.textSecondary)
            return@Column
        }
        val laneLabels = listOf(R.string.sleep_awake, R.string.sleep_rem, R.string.sleep_light, R.string.sleep_deep).map { stringResource(it) }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Column(Modifier.width(40.dp)) {
                laneLabels.forEach {
                    Box(Modifier.height(26.dp), contentAlignment = Alignment.CenterStart) {
                        Text(it, style = Omb.text.meta, color = c.textSecondary, maxLines = 1, softWrap = false)
                    }
                }
            }
            val grid = c.textSecondary.copy(alpha = 0.15f)
            val span = (s.end - s.start).toFloat()

            // Where a stage sits across the night, 0..1.
            fun at(time: Long) = ((time - s.start) / span).coerceIn(0f, 1f)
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
                modifier = Modifier.weight(1f),
                center = { i -> n.stages.getOrNull(i)?.let { (at(it.start) + at(it.end)) / 2 } ?: 0f },
                // The stage under the finger; between two, the nearer one.
                slotAt = { f ->
                    val time = s.start + (f * span).toLong()
                    n.stages.indexOfFirst { time >= it.start && time < it.end }.takeIf { it >= 0 }
                        ?: n.stages.indices.minByOrNull { minOf(abs(n.stages[it].start - time), abs(n.stages[it].end - time)) }
                        ?: 0
                },
            ) { picked ->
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
        TimeAxis(s.start, s.end, Modifier.fillMaxWidth().padding(start = 44.dp))
    }
}

/** Start and end, and whole hours between (every 2 h on long nights), at their true positions. */
@Composable
private fun TimeAxis(start: Long, end: Long, modifier: Modifier) {
    val ticks = remember(start, end) {
        val out = mutableListOf(start)
        val hours = (end - start) / 3600f
        if (hours >= 1.5f) {
            val step = if (hours >= 4f) 2 else 1
            var t = zoned(start).truncatedTo(ChronoUnit.HOURS).plusHours(1)
            while (t.toEpochSecond() < end) {
                val sec = t.toEpochSecond()
                if (t.hour % step == 0 && sec - start >= 40 * 60 && end - sec >= 40 * 60) out += sec
                t = t.plusHours(1)
            }
        }
        out += end
        out
    }
    val color = Omb.colors.textSecondary
    Layout(
        modifier = modifier,
        content = { ticks.forEach { Text(clock(it), style = Omb.text.meta, color = color, maxLines = 1, softWrap = false) } },
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val placeables = measurables.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
        val height = placeables.maxOfOrNull { it.height } ?: 0
        val gap = 8.dp.roundToPx()
        // Start and end always show; middle ticks only where they don't collide.
        val xs = ticks.indices.map { i ->
            val f = (ticks[i] - start).toFloat() / (end - start).coerceAtLeast(1)
            (f * width - placeables[i].width / 2f).toInt().coerceIn(0, (width - placeables[i].width).coerceAtLeast(0))
        }
        val endLeft = xs.last()
        val shownIdx = mutableListOf(0)
        for (i in 1 until ticks.lastIndex) {
            val prev = shownIdx.last()
            if (xs[i] >= xs[prev] + placeables[prev].width + gap && xs[i] + placeables[i].width + gap <= endLeft) shownIdx += i
        }
        if (ticks.size > 1) shownIdx += ticks.lastIndex
        layout(width, height) { shownIdx.forEach { placeables[it].place(xs[it], 0) } }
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

// ------------------------------------------------------------------ Sleep details

@Composable
internal fun formatFallAsleep(seconds: Int): String = when {
    seconds <= 0 -> hm(0)
    seconds < 60 -> stringResource(R.string.sleep_less_than_min)
    else -> hm(Math.round(seconds / 60f))
}

/** Sleep efficiency, time to fall asleep, time in bed and in/out-of-bed times from all-day sleep v5+. */
@Composable
private fun SleepDetailsCard(details: ResolvedSleepDetails) {
    val c = Omb.colors
    val hasBedTimes = details.bedTime != null || details.outOfBedTime != null
    val topStats = listOfNotNull(
        details.efficiencyPct?.let {
            Triple(R.drawable.ic_check_circle, stringResource(R.string.sleep_efficiency), stringResource(R.string.trends_percent, it))
        },
        details.fallAsleepSec?.let {
            Triple(R.drawable.ic_schedule, stringResource(R.string.sleep_fall_asleep), formatFallAsleep(it))
        },
        if (!hasBedTimes) {
            details.inBedSec?.let {
                Triple(R.drawable.ic_bedtime, stringResource(R.string.sleep_time_in_bed), hm(SleepDetails.inBedMinutes(it)))
            }
        } else {
            null
        },
    )
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.tile).background(c.surfaceContainer).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.sleep_details_title), style = Omb.text.tileLabel, color = c.text)
        topStats.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEachIndexed { idx, (icon, label, value) ->
                    SleepDetailTile(icon, label, value, end = idx == 1, modifier = Modifier.weight(1f).fillMaxHeight())
                }
            }
        }
        if (hasBedTimes) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(c.surface).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                details.inBedSec?.let { inBed ->
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(painterResource(R.drawable.ic_bedtime), null, Modifier.size(16.dp), tint = c.primary)
                            Text(stringResource(R.string.sleep_time_in_bed), style = Omb.text.rowSub.copy(fontWeight = FontWeight.Bold), color = c.textSecondary)
                        }
                        Text(
                            hm(SleepDetails.inBedMinutes(inBed)),
                            style = Omb.text.figureM.copy(fontSize = 20.sp, lineHeight = 22.sp, letterSpacing = (-0.4).sp),
                            color = c.text,
                        )
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    details.bedTime?.let { bed ->
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(stringResource(R.string.sleep_got_in_bed), style = Omb.text.meta, color = c.textSecondary)
                            Text(clock(bed), style = Omb.text.figureS, color = c.text)
                        }
                    }
                    details.outOfBedTime?.let { out ->
                        Column(
                            horizontalAlignment = if (details.bedTime != null) Alignment.End else Alignment.Start,
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                stringResource(R.string.sleep_got_out_of_bed),
                                style = Omb.text.meta,
                                color = c.textSecondary,
                                textAlign = if (details.bedTime != null) TextAlign.End else TextAlign.Start,
                            )
                            Text(clock(out), style = Omb.text.figureS, color = c.text)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SleepDetailTile(icon: Int, label: String, value: String, end: Boolean, modifier: Modifier) {
    val c = Omb.colors
    Column(
        modifier.clip(RoundedCornerShape(18.dp)).background(c.surface).padding(14.dp),
        horizontalAlignment = if (end) Alignment.End else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (!end) Icon(painterResource(icon), null, Modifier.size(16.dp), tint = c.primary)
            Text(
                label,
                style = Omb.text.meta,
                color = c.textSecondary,
                maxLines = 2,
                textAlign = if (end) TextAlign.End else TextAlign.Start,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (end) Icon(painterResource(icon), null, Modifier.size(16.dp), tint = c.primary)
        }
        Text(value, style = Omb.text.figureM.copy(fontSize = 22.sp, lineHeight = 24.sp, letterSpacing = (-0.4).sp), color = c.text, maxLines = 1)
    }
}

// ------------------------------------------------------------------ Vitals

@Composable
private fun Vitals(s: HealthStore.Sleep) {
    val c = Omb.colors
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        VitalTile(
            icon = R.drawable.ic_favorite,
            value = s.avgHr?.let { stringResource(R.string.sleep_bpm, it) } ?: stringResource(R.string.trends_none),
            label = stringResource(R.string.sleep_avg_hr),
            container = c.roseContainer,
            content = c.onRoseContainer,
            end = false,
            modifier = Modifier.weight(1f),
        )
        VitalTile(
            icon = R.drawable.ic_water_drop,
            value = s.avgSpo2?.let { stringResource(R.string.trends_percent, it) } ?: stringResource(R.string.trends_none),
            label = stringResource(R.string.sleep_avg_spo2),
            container = c.mintContainer,
            content = c.onMintContainer,
            end = true,
            modifier = Modifier.weight(1f),
        )
    }
}

/** The band's own nightly HRV summary and personal baseline (newer bands sending all-day sleep v6). */
@Composable
private fun BandHrvCard(hrv: BandHrvSummary, onInfo: () -> Unit) {
    val c = Omb.colors
    val on = c.onPrimaryContainer
    val title = stringResource(R.string.sleep_band_hrv)
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.primaryContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(painterResource(R.drawable.ic_monitor_heart), null, Modifier.padding(top = 2.dp).size(22.dp), tint = on)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                val headline = when {
                    hrv.value != null -> stringResource(R.string.sleep_hrv_value, hrv.value)
                    hrv.baselineMin != null && hrv.baselineMax != null ->
                        stringResource(R.string.sleep_band_hrv_baseline_only, hrv.baselineMin, hrv.baselineMax)
                    else -> stringResource(R.string.trends_none)
                }
                Text(headline, style = Omb.text.figureM.copy(fontSize = 22.sp, lineHeight = 24.sp, letterSpacing = 0.sp), color = on)
                Text(title, style = Omb.text.meta, color = on)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                hrv.position?.let { HrvPositionChip(it, onPrimaryCard = true) }
                InfoButton(stringResource(R.string.info_about, title), on, onInfo)
            }
        }
        if (hrv.value != null && hrv.baselineMin != null && hrv.baselineMax != null && hrv.position != null) {
            BaselineRangeBar(hrv.value, hrv.baselineMin, hrv.baselineMax, hrv.position, onPrimaryCard = true)
        }
        val metaLines = buildList {
            if (hrv.baselineMin != null && hrv.baselineMax != null) {
                add(stringResource(R.string.sleep_band_hrv_baseline, hrv.baselineMin, hrv.baselineMax))
            }
            if (hrv.min != null && hrv.max != null) {
                add(stringResource(R.string.sleep_band_hrv_range, hrv.min, hrv.max))
            }
        }
        if (metaLines.isNotEmpty()) {
            Text(metaLines.joinToString(" · "), style = Omb.text.meta, color = on.copy(alpha = 0.85f))
        }
    }
}

/** The night's overnight HRV (RMSSD), worked out from the band's beat-to-beat intervals. */
@Composable
private fun HrvStat(
    rmssd: Double,
    baseline: NightlyHrv.Baseline?,
    position: NightlyHrv.Position?,
    secondary: Boolean,
    onInfo: () -> Unit,
) {
    val c = Omb.colors
    val container = if (secondary) c.surfaceContainer else c.primaryContainer
    val content = if (secondary) c.text else c.onPrimaryContainer
    val metaColor = if (secondary) c.textSecondary else c.onPrimaryContainer.copy(alpha = 0.85f)
    val label = stringResource(if (secondary) R.string.sleep_hrv_rmssd else R.string.sleep_hrv)
    val rounded = Math.round(rmssd).toInt()
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(container).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(painterResource(R.drawable.ic_monitor_heart), null, Modifier.size(22.dp), tint = if (secondary) c.primary else content)
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.sleep_hrv_value, rounded),
                    style = Omb.text.figureM.copy(fontSize = 22.sp, lineHeight = 24.sp, letterSpacing = 0.sp),
                    color = content,
                )
                Text(label, style = Omb.text.meta, color = metaColor)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                position?.let { HrvPositionChip(it, onPrimaryCard = !secondary) }
                InfoButton(stringResource(R.string.info_about, label), if (secondary) c.textSecondary else content, onInfo)
            }
        }
        if (baseline != null && position != null) {
            val lo = Math.round(baseline.low).toInt()
            val hi = Math.round(baseline.high).toInt()
            BaselineRangeBar(rounded, lo, hi, position, onPrimaryCard = !secondary)
            Text(stringResource(R.string.trends_hrv_range, lo, hi), style = Omb.text.meta, color = metaColor)
        }
    }
}

@Composable
private fun HrvPositionChip(position: NightlyHrv.Position, onPrimaryCard: Boolean) {
    val c = Omb.colors
    val (label, container, content) = when (position) {
        NightlyHrv.Position.WITHIN -> Triple(
            R.string.trends_hrv_within,
            if (onPrimaryCard) {
                if (c.isDark) c.surface.copy(alpha = 0.45f) else c.surface
            } else {
                c.primaryContainer
            },
            c.onPrimaryContainer,
        )
        NightlyHrv.Position.BELOW -> Triple(R.string.trends_hrv_below, c.sunContainer, c.onSunContainer)
        NightlyHrv.Position.ABOVE -> Triple(R.string.trends_hrv_above, c.mintContainer, c.onMintContainer)
    }
    Box(Modifier.height(28.dp).clip(CircleShape).background(container).padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
        Text(stringResource(label), style = Omb.text.meta.copy(fontWeight = FontWeight.ExtraBold), color = content, maxLines = 1)
    }
}

/** Shows tonight's HRV dot positioned against the highlighted personal baseline range. */
@Composable
private fun BaselineRangeBar(
    value: Int,
    baselineMin: Int,
    baselineMax: Int,
    position: NightlyHrv.Position,
    onPrimaryCard: Boolean,
) {
    val bar = remember(value, baselineMin, baselineMax) { SleepDetails.baselineBarPositions(value, baselineMin, baselineMax) } ?: return
    val c = Omb.colors
    val track = if (onPrimaryCard) c.onPrimaryContainer.copy(alpha = 0.16f) else c.textSecondary.copy(alpha = 0.16f)
    val band = c.primary.copy(alpha = if (onPrimaryCard && c.isDark) 0.55f else 0.40f)
    val marker = when (position) {
        NightlyHrv.Position.WITHIN -> c.primary
        NightlyHrv.Position.BELOW -> c.onSunContainer
        NightlyHrv.Position.ABOVE -> c.onMintContainer
    }
    val halo = if (onPrimaryCard) c.primaryContainer else c.surfaceContainer
    val description = stringResource(R.string.sleep_band_hrv_bar_desc, value, baselineMin, baselineMax)
    Canvas(Modifier.fillMaxWidth().height(18.dp).semantics { contentDescription = description }) {
        val trackH = 8.dp.toPx()
        val trackTop = (size.height - trackH) / 2f
        val radius = CornerRadius(trackH / 2f)
        drawRoundRect(track, Offset(0f, trackTop), Size(size.width, trackH), radius)
        val rawLeft = size.width * bar.bandStart
        val minBandW = 8.dp.toPx()
        val bandW = maxOf(size.width * (bar.bandEnd - bar.bandStart), minBandW).coerceAtMost(size.width)
        val bandLeft = rawLeft.coerceIn(0f, (size.width - bandW).coerceAtLeast(0f))
        drawRoundRect(band, Offset(bandLeft, trackTop), Size(bandW, trackH), radius)
        val outerR = 7.dp.toPx()
        val innerR = 5.dp.toPx()
        val cx = (size.width * bar.marker).coerceIn(outerR, (size.width - outerR).coerceAtLeast(outerR))
        val cy = size.height / 2f
        drawCircle(halo, radius = outerR, center = Offset(cx, cy))
        drawCircle(marker, radius = innerR, center = Offset(cx, cy))
    }
}

@Composable
private fun VitalTile(icon: Int, value: String, label: String, container: Color, content: Color, end: Boolean, modifier: Modifier) {
    Row(
        modifier.fillMaxHeight().clip(OmbShapes.group).background(container).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp, if (end) Alignment.End else Alignment.Start),
    ) {
        val iconView = @Composable { Icon(painterResource(icon), null, Modifier.size(22.dp), tint = content) }
        if (!end) iconView()
        Column(horizontalAlignment = if (end) Alignment.End else Alignment.Start) {
            Text(value, style = Omb.text.figureM.copy(fontSize = 22.sp, lineHeight = 24.sp, letterSpacing = 0.sp), color = content)
            Text(label, style = Omb.text.meta, color = content)
        }
        if (end) iconView()
    }
}
