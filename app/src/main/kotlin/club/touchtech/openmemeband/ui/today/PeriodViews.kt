package club.touchtech.openmemeband.ui.today

import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.GoalKind
import club.touchtech.openmemeband.protocol.activity.RealtimeStats
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.dimmedUnless
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.theme.OmbType
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.min

private const val DASH = "—"

/** What every week or month section gets. */
internal class PeriodContext(
    val data: PeriodData,
    val today: LocalDate,
    /** The day the Day view shows; its label is highlighted. */
    val selected: LocalDate,
    live: RealtimeStats?,
    val vm: TodayViewModel,
    /** Opens the Day view on that day. */
    val openDay: (LocalDate) -> Unit,
) {
    val month: Boolean get() = data.period == Period.MONTH

    /** The period's days, today's topped up with the band's live counters. */
    val days: List<PeriodDay> = data.days.map { d ->
        if (live == null || d.date != today) {
            d
        } else {
            val liveActivity = d.activity.withLive(live)
            d.copy(
                steps = liveActivity.steps,
                activeKcal = liveActivity.activeKcal,
                activity = liveActivity,
            )
        }
    }

    /** Days up to today. */
    val past: List<PeriodDay> get() = days.filter { !it.future }

    fun average(pick: (PeriodDay) -> Int?): Int? = days.mapNotNull(pick).takeIf { it.isNotEmpty() }?.average()?.let { Math.round(it).toInt() }

    fun total(pick: (PeriodDay) -> Int?): Int? = days.mapNotNull(pick).takeIf { it.isNotEmpty() }?.sum()
}

private fun LazyListScope.emptyPeriod(x: PeriodContext) {
    item(key = "empty") { NoDataCard(stringResource(if (x.month) R.string.today_no_data_month else R.string.today_no_data_week)) }
}

// ------------------------------------------------------------------ Steps

internal fun LazyListScope.stepsPeriod(x: PeriodContext) {
    val counted = x.past.filter { it.steps != null }
    if (counted.isEmpty()) return emptyPeriod(x)
    item(key = "hero") {
        val c = Omb.colors
        val goal = x.vm.target(GoalKind.STEPS)
        val met = counted.count { (it.steps ?: 0) >= goal }
        Column(
            Modifier.fillMaxWidth().clip(OmbShapes.tile).background(c.mintContainer).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            FigureOf(formatInt(x.total { it.steps } ?: 0), stringResource(R.string.today_steps_lower), c.onMintContainer)
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PeriodStat(stringResource(R.string.today_avg_a_day), x.average { it.steps }?.let { formatInt(it) }, c.onMintContainer, Modifier.weight(1f))
                PeriodStat(stringResource(R.string.today_goal_met), stringResource(R.string.today_days_of, met, counted.size), c.onMintContainer, Modifier.weight(1f))
            }
        }
    }
    item(key = "chart") {
        val c = Omb.colors
        val goal = x.vm.target(GoalKind.STEPS)
        val top = maxOf(counted.maxOf { it.steps ?: 0 }, goal).toFloat()
        val bars = x.days.map { d ->
            val v = d.steps?.takeIf { it > 0 }
            ChartBar(d.date, null, v?.toFloat(), if ((v ?: 0) >= goal) c.onMintContainer else c.onMintContainer.copy(alpha = 0.4f), tip = d.steps?.let { stepsText(it) })
        }
        DetailCard {
            CardHeader(stringResource(R.string.today_each_day), stringResource(R.string.today_goal_value, formatInt(goal)))
            PeriodChart(bars, 0f, top, if (x.month) 120.dp else 140.dp, stringResource(R.string.today_steps_per_day), x, goal = goal.toFloat(), goalColor = c.textSecondary.copy(alpha = 0.7f))
        }
    }
    item(key = "stats") {
        val best = counted.maxBy { it.steps ?: 0 }
        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatCard(
                R.drawable.ic_straighten, stringResource(R.string.h_distance),
                x.total { it.distanceM }?.let { formatDistance(it) } ?: DASH,
                end = false, Modifier.weight(1f).fillMaxHeight(),
            )
            StatCard(
                R.drawable.ic_flag, stringResource(R.string.today_best_day, shortDay(best.date)), formatInt(best.steps ?: 0),
                end = true, Modifier.weight(1f).fillMaxHeight(),
            )
        }
    }
    dayList(x) { d -> DayRowText(d.steps?.let { formatInt(it) }, d.distanceM?.let { formatDistance(it) }) }
}

// ------------------------------------------------------------------ Heart rate

internal fun LazyListScope.heartPeriod(x: PeriodContext) {
    val counted = x.past.filter { it.restingHr != null || it.avgHr != null || it.minHr != null }
    if (counted.isEmpty()) return emptyPeriod(x)
    item(key = "hero") {
        val c = Omb.colors
        val resting = x.average { it.restingHr }
        val avg = x.average { it.avgHr }
        val lo = counted.mapNotNull { it.minHr }.minOrNull()
        val hi = counted.mapNotNull { it.maxHr }.maxOrNull()
        Column(
            Modifier.fillMaxWidth().clip(OmbShapes.tile).background(c.roseContainer).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            FigureOf(
                (resting ?: avg)?.toString() ?: DASH,
                stringResource(if (resting != null) R.string.today_bpm_resting_avg else R.string.today_bpm_avg),
                c.onRoseContainer,
                size = 64,
            )
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HeroStat(stringResource(R.string.h_average), avg?.toString(), Modifier.weight(1f))
                HeroStat(stringResource(R.string.h_range), if (lo != null && hi != null) "$lo–$hi" else null, Modifier.weight(1f))
            }
        }
    }
    item(key = "chart") {
        val c = Omb.colors
        val values = counted.flatMap { listOfNotNull(it.minHr, it.maxHr, it.restingHr, it.avgHr) }
        val lo = (values.minOrNull() ?: 40) - 6f
        val hi = (values.maxOrNull() ?: 120) + 6f
        val bars = x.days.map { d ->
            val marks = listOfNotNull(d.avgHr?.let { it.toFloat() to c.onRoseContainer }, d.restingHr?.let { it.toFloat() to c.primary })
            if (d.minHr != null && d.maxHr != null) {
                ChartBar(d.date, d.minHr.toFloat(), d.maxHr.toFloat(), c.roseContainer, marks, tip = stringResource(R.string.today_range, d.minHr, d.maxHr))
            } else {
                ChartBar(
                    d.date,
                    null,
                    null,
                    c.roseContainer,
                    marks,
                    tip = d.avgHr?.let { stringResource(R.string.today_bpm_value, it) } ?: d.restingHr?.let { stringResource(R.string.today_resting_label, it) },
                )
            }
        }
        DetailCard {
            CardHeader(stringResource(R.string.today_each_day))
            PeriodChart(bars, lo, hi, if (x.month) 140.dp else 160.dp, stringResource(R.string.today_hr_per_day), x)
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                LegendItem(c.roseContainer, stringResource(R.string.h_range))
                LegendItem(c.onRoseContainer, stringResource(R.string.h_average))
                LegendItem(c.primary, stringResource(R.string.h_resting))
            }
        }
    }
    dayList(x) { d ->
        val range = if (d.minHr != null && d.maxHr != null) stringResource(R.string.today_range, d.minHr, d.maxHr) else null
        val sub = if (d.restingHr != null || d.avgHr != null) stringResource(R.string.today_hr_day_sub, d.restingHr?.toString() ?: DASH, d.avgHr?.toString() ?: DASH) else null
        DayRowText(range ?: d.avgHr?.let { stringResource(R.string.today_bpm_value, it) }, sub)
    }
}

// ------------------------------------------------------------------ Stress

internal fun LazyListScope.stressPeriod(x: PeriodContext) {
    val counted = x.past.filter { it.avgStress != null }
    if (counted.isEmpty()) return emptyPeriod(x)
    item(key = "heroes") {
        val c = Omb.colors
        val avg = x.average { it.avgStress }
        val calmest = counted.minBy { it.avgStress ?: 0 }
        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            HeroTile(
                c.mintContainer, c.onMintContainer, R.drawable.ic_self_improvement, stringResource(R.string.h_average),
                avg?.toString() ?: DASH,
                avg?.let { stressLevel(it) } ?: stringResource(R.string.today_no_readings),
                end = false, modifier = Modifier.weight(1f).fillMaxHeight(),
            )
            HeroTile(
                c.sunContainer, c.onSunContainer, R.drawable.ic_calendar_today, stringResource(R.string.today_calmest_day),
                calmest.avgStress?.toString() ?: DASH,
                dayName(calmest.date),
                end = true, modifier = Modifier.weight(1f).fillMaxHeight(),
            )
        }
    }
    item(key = "chart") {
        val c = Omb.colors
        val bars = x.days.map { d ->
            ChartBar(d.date, null, d.avgStress?.toFloat(), d.avgStress?.let { StressBand.of(it).color() } ?: c.primary, tip = d.avgStress?.let { "$it · " + stressLevel(it) })
        }
        DetailCard {
            CardHeader(stringResource(R.string.today_each_day), stringResource(R.string.today_avg_a_day))
            PeriodChart(bars, 0f, 100f, if (x.month) 120.dp else 140.dp, stringResource(R.string.today_stress_per_day), x)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                StressBand.entries.forEach { LegendItem(it.color(), stringResource(it.label)) }
            }
        }
    }
    dayList(x) { d -> DayRowText(d.avgStress?.toString(), d.avgStress?.let { stressLevel(it) }) }
}

// ------------------------------------------------------------------ Blood oxygen

internal fun LazyListScope.spo2Period(x: PeriodContext) {
    val counted = x.past.filter { it.avgSpo2 != null || it.minSpo2 != null }
    if (counted.isEmpty()) return emptyPeriod(x)
    item(key = "hero") {
        val c = Omb.colors
        val avg = x.average { it.avgSpo2 }
        val lowest = counted.filter { it.minSpo2 != null }.minByOrNull { it.minSpo2 ?: 100 }
        Row(
            Modifier.fillMaxWidth().clip(OmbShapes.tile).background(c.primaryContainer).padding(20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(painterResource(R.drawable.ic_water_drop), null, Modifier.size(18.dp), tint = c.onPrimaryContainer)
                    Text(stringResource(R.string.h_average), style = Omb.text.chip.copy(fontWeight = FontWeight.Bold), color = c.onPrimaryContainer)
                }
                Text(
                    avg?.let { stringResource(R.string.today_percent, it) } ?: DASH,
                    style = OmbType.figureXL.copy(fontSize = 64.sp, letterSpacing = (-2).sp),
                    color = c.onPrimaryContainer,
                    maxLines = 1,
                )
            }
            if (lowest?.minSpo2 != null) {
                Column(
                    Modifier.clip(RoundedCornerShape(20.dp)).background(c.surface).padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.End,
                ) {
                    Text(stringResource(R.string.h_lowest), style = Omb.text.rowSub.copy(fontWeight = FontWeight.Bold), color = c.text)
                    Text(stringResource(R.string.today_percent, lowest.minSpo2), style = OmbType.figureM.copy(fontSize = 22.sp), color = c.onRoseContainer)
                    Text(shortDay(lowest.date), style = Omb.text.rowSub.copy(fontWeight = FontWeight.Bold), color = c.text)
                }
            }
        }
    }
    item(key = "chart") {
        val c = Omb.colors
        val floor = minOf(85, (counted.mapNotNull { it.minSpo2 ?: it.avgSpo2 }.minOrNull() ?: 85) - 2).toFloat()
        val bars = x.days.map { d ->
            ChartBar(
                d.date, null, d.avgSpo2?.toFloat(), c.primary, listOfNotNull(d.minSpo2?.let { it.toFloat() to c.onRoseContainer }),
                // A day with only a lowest reading still has its red dot to read.
                tip = d.avgSpo2?.let { stringResource(R.string.today_percent, it) }
                    ?: d.minSpo2?.let { stringResource(R.string.today_lowest_value, it) },
            )
        }
        DetailCard {
            CardHeader(stringResource(R.string.today_each_day), stringResource(R.string.today_percent_scale, floor.toInt()))
            PeriodChart(bars, floor, 100f, if (x.month) 120.dp else 140.dp, stringResource(R.string.today_spo2_per_day), x)
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                LegendItem(c.primary, stringResource(R.string.h_average))
                LegendItem(c.onRoseContainer, stringResource(R.string.h_lowest))
            }
        }
    }
    dayList(x) { d ->
        DayRowText(d.avgSpo2?.let { stringResource(R.string.today_percent, it) }, d.minSpo2?.let { stringResource(R.string.today_lowest_value, it) })
    }
}

// ------------------------------------------------------------------ Calories

internal fun LazyListScope.caloriesPeriod(x: PeriodContext) {
    val counted = x.past.filter { it.activeKcal != null }
    if (counted.isEmpty()) return emptyPeriod(x)
    item(key = "hero") {
        val c = Omb.colors
        val goal = x.vm.target(GoalKind.CALORIES)
        val met = counted.count { (it.activeKcal ?: 0) >= goal }
        Column(
            Modifier.fillMaxWidth().clip(OmbShapes.tile).background(c.primary).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    FigureOf(formatInt(x.total { it.activeKcal } ?: 0), stringResource(R.string.today_kcal_active), c.onPrimary)
                }
                Disc(R.drawable.ic_local_fire, c.onPrimary.copy(alpha = 0.15f), c.onPrimary, size = 48.dp, radius = 16.dp, iconSize = 24.dp)
            }
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                InverseStat(
                    stringResource(R.string.today_avg_a_day),
                    x.average { it.activeKcal }?.let { stringResource(R.string.today_kcal, formatInt(it)) } ?: DASH,
                    end = false, Modifier.weight(1f),
                )
                InverseStat(stringResource(R.string.today_goal_met), stringResource(R.string.today_days_of, met, counted.size), end = true, Modifier.weight(1f))
            }
        }
    }
    item(key = "chart") {
        val c = Omb.colors
        val goal = x.vm.target(GoalKind.CALORIES)
        val top = maxOf(counted.maxOf { it.activeKcal ?: 0 }, goal).toFloat()
        val bars = x.days.map { d ->
            val v = d.activeKcal?.takeIf { it > 0 }
            ChartBar(d.date, null, v?.toFloat(), if ((v ?: 0) >= goal) c.primary else c.primary.copy(alpha = 0.35f), tip = d.activeKcal?.let { stringResource(R.string.today_kcal, formatInt(it)) })
        }
        DetailCard {
            CardHeader(stringResource(R.string.today_each_day), stringResource(R.string.today_goal_kcal, formatInt(goal)))
            PeriodChart(bars, 0f, top, if (x.month) 120.dp else 140.dp, stringResource(R.string.today_kcal_per_day), x, goal = goal.toFloat(), goalColor = c.textSecondary.copy(alpha = 0.7f))
        }
    }
    dayList(x) { d ->
        val goal = x.vm.target(GoalKind.CALORIES)
        val v = d.activeKcal
        DayRowText(
            v?.let { stringResource(R.string.today_kcal, formatInt(it)) },
            v?.let { if (it >= goal) stringResource(R.string.today_goal_reached) else stringResource(R.string.today_kcal_short, formatInt(goal - it)) },
        )
    }
}

// ------------------------------------------------------------------ Shared parts

/** A day row's figure (right) and line under the date. */
internal class DayRowText(val figure: String?, val sub: String?)

/** "Day by day": a row per day of the week so far, newest last like the chart; tap to open the day. */
private fun LazyListScope.dayList(x: PeriodContext, line: @Composable (PeriodDay) -> DayRowText) {
    if (x.month) return
    val days = x.past
    if (days.isEmpty()) return
    item(key = "list-title") { SectionTitle(stringResource(R.string.today_day_by_day)) }
    item(key = "list") {
        val c = Omb.colors
        RowGroup {
            days.forEach { d ->
                row {
                    val l = line(d)
                    ListRow(
                        title = dayName(d.date),
                        subtitle = l.sub,
                        onClick = { x.openDay(d.date) },
                        trailing = { Text(l.figure ?: DASH, style = OmbType.figureM.copy(fontSize = 18.sp), color = if (l.figure != null) c.text else c.textSecondary) },
                    )
                }
            }
        }
    }
}

/** A small label-over-figure block on a coloured hero, in the hero's content colour. */
@Composable
private fun PeriodStat(label: String, value: String?, color: Color, modifier: Modifier) {
    val c = Omb.colors
    Column(modifier.fillMaxHeight().clip(RoundedCornerShape(18.dp)).background(c.surface.copy(alpha = 0.7f)).padding(horizontal = 12.dp, vertical = 10.dp)) {
        Text(label, style = Omb.text.rowSub.copy(fontWeight = FontWeight.Bold), color = color, maxLines = 1)
        Text(value ?: DASH, style = OmbType.figureM, color = color, maxLines = 1)
    }
}

/** "Thu 20" for compact labels. */
@Composable
private fun shortDay(date: LocalDate): String {
    val locale = LocalConfiguration.current.locales[0]
    return DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "EEEd"), locale).format(date)
}

/**
 * One day of a period chart: a bar from [from] (or the chart's floor) up to [to], or a flat stub
 * when [to] is null, plus dots at [marks] (value, colour).
 */
internal class ChartBar(
    val date: LocalDate,
    val from: Float?,
    val to: Float?,
    val color: Color,
    val marks: List<Pair<Float, Color>> = emptyList(),
    /** What the day's bar says when touched ("8,412 steps"); null when the day has nothing to show. */
    val tip: String? = null,
)

/**
 * A bar per day of a week or month between [lo] and [hi], with an optional dashed [goal] line.
 * Week bars are labelled by weekday, month bars every seventh day. Touching a bar shows its day
 * and [ChartBar.tip]; tapping the bar again opens that day.
 */
@Composable
private fun PeriodChart(
    bars: List<ChartBar>,
    lo: Float,
    hi: Float,
    height: Dp,
    description: String,
    x: PeriodContext,
    goal: Float? = null,
    goalColor: Color? = null,
) {
    val c = Omb.colors
    val month = x.month
    val gapDp = if (month) 3.dp else 8.dp
    val stub = c.textSecondary.copy(alpha = 0.2f)
    val range = (hi - lo).coerceAtLeast(1f)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ChartScrub(
            slots = bars.size,
            // The arrow says a second tap opens the day.
            tip = { i ->
                bars.getOrNull(i)?.let { b ->
                    // A past day with nothing still says so, and can be opened like the rest.
                    val says = b.tip ?: stringResource(R.string.today_nothing_recorded).takeIf { !b.date.isAfter(x.today) }
                    says?.let { stringResource(R.string.today_sub, shortDay(b.date), "$it ›") }
                }
            },
            modifier = Modifier.fillMaxWidth(),
            onOpen = { i -> bars.getOrNull(i)?.takeIf { !it.date.isAfter(x.today) }?.let { x.openDay(it.date) } },
        ) { picked ->
            PeriodBars(bars, lo, range, height, description, month, gapDp, stub, goal, goalColor, picked)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gapDp)) {
            bars.forEach { b ->
                val label = when {
                    !month -> weekdayLetter(b.date)
                    (b.date.dayOfMonth - 1) % 7 == 0 -> b.date.dayOfMonth.toString()
                    else -> ""
                }
                val strong = b.date == x.selected
                Text(
                    label,
                    style = Omb.text.meta.copy(fontWeight = if (strong) FontWeight.ExtraBold else FontWeight.Bold),
                    color = if (strong) c.primary else c.textSecondary,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.weight(1f).wrapContentWidth(unbounded = true),
                )
            }
        }
    }
}

@Composable
private fun PeriodBars(
    bars: List<ChartBar>,
    lo: Float,
    range: Float,
    height: Dp,
    description: String,
    month: Boolean,
    gapDp: Dp,
    stub: Color,
    goal: Float?,
    goalColor: Color?,
    picked: Int?,
) {
    Canvas(Modifier.fillMaxWidth().height(height).semantics { contentDescription = description }) {
        val gap = gapDp.toPx()
        val w = (size.width - gap * (bars.size - 1)) / bars.size
        val radius = min(w / 2, (if (month) 4.dp else 10.dp).toPx())
        fun y(v: Float) = size.height * (1 - ((v - lo) / range).coerceIn(0f, 1f))
        if (goal != null && goalColor != null) {
            val gy = y(goal)
            drawLine(goalColor, Offset(0f, gy), Offset(size.width, gy), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())))
        }
        bars.forEachIndexed { i, b ->
            val left = i * (w + gap)
            if (b.to == null) {
                val h = 6.dp.toPx()
                drawRoundRect(stub, Offset(left, size.height - h), Size(w, h), CornerRadius(min(h, w) / 2))
            } else {
                val bottom = b.from?.let { y(it) } ?: size.height
                val top = min(y(b.to), bottom - 4.dp.toPx())
                drawRoundRect(b.color.dimmedUnless(i == picked, picked != null), Offset(left, top), Size(w, bottom - top), CornerRadius(radius))
            }
            val dot = min(w / 2, 4.dp.toPx())
            b.marks.forEach { (v, color) -> drawCircle(color, dot, Offset(left + w / 2, y(v))) }
        }
    }
}
