package club.touchtech.openmemeband.ui.trends

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.SleepDetails
import club.touchtech.openmemeband.protocol.activity.SleepInsights
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.InfoButton
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.dimmedUnless
import club.touchtech.openmemeband.ui.components.formatClockMinute
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.theme.OmbType
import club.touchtech.openmemeband.ui.today.CardHeader
import club.touchtech.openmemeband.ui.today.DetailCard
import club.touchtech.openmemeband.ui.today.NoDataCard
import club.touchtech.openmemeband.ui.today.Period
import club.touchtech.openmemeband.ui.today.StatCard
import club.touchtech.openmemeband.ui.today.Swatch
import club.touchtech.openmemeband.ui.today.dayName
import club.touchtech.openmemeband.ui.today.weekdayLetter
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.min

private const val DASH = "—"

/** Week and Month sections for [SleepScreen], matching the metric detail screens' period views. */
internal fun LazyListScope.sleepPeriod(
    data: SleepPeriodData,
    goalHours: Int,
    today: LocalDate,
    selected: LocalDate?,
    onInfo: (MetricInfo) -> Unit,
    onOpenDay: (LocalDate) -> Unit,
) {
    val month = data.period == Period.MONTH
    val insights = data.insights
    val nights = data.past.filter { it.isNight }

    if (nights.isEmpty() && data.totalNaps == 0) {
        item(key = "empty") { NoDataCard(stringResource(if (month) R.string.sleep_no_data_month else R.string.sleep_no_data_week)) }
        return
    }

    if (nights.isEmpty()) {
        item(key = "naps-only-empty") {
            DetailCard {
                Text(stringResource(if (month) R.string.sleep_no_nights_month else R.string.sleep_no_nights_week), style = Omb.text.cardTitle, color = Omb.colors.text)
                Text(stringResource(R.string.sleep_naps_only_body), style = Omb.text.body, color = Omb.colors.textSecondary)
            }
        }
        item(key = "naps-only-stat") {
            StatCard(R.drawable.ic_bedtime, stringResource(R.string.sleep_naps), napsText(data), end = false, Modifier.fillMaxWidth())
        }
        if (!month) sleepWeekList(data.past, onOpenDay)
        return
    }

    val goalMin = goalHours * 60
    item(key = "hero") {
        SleepPeriodHero(
            insights = insights,
            delta = data.delta,
            goalMet = nights.count { (it.asleepMin ?: 0) >= goalMin },
            month = month,
        )
    }

    item(key = "chart") {
        val maxMin = maxOf(goalMin / 0.85f, nights.maxOf { it.asleepMin ?: 0 }.toFloat())
        DetailCard {
            CardHeader(stringResource(R.string.sleep_each_night), stringResource(R.string.sleep_goal_label, goalHours))
            SleepPeriodBars(
                days = data.days,
                maxMin = maxMin,
                goalMin = goalMin.toFloat(),
                height = if (month) 120.dp else 140.dp,
                month = month,
                today = today,
                selected = selected,
                description = stringResource(R.string.sleep_per_night),
                onOpenDay = onOpenDay,
            )
            if (data.totalNaps > 0) Text(napsText(data), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
        }
    }

    val bedtimes = insights.bedtimes
    val wakeUps = insights.wakeUps
    if (bedtimes != null && wakeUps != null) {
        item(key = "times") {
            SleepTimesCard(
                bedtimes = bedtimes,
                wakeUps = wakeUps,
                regularity = insights.regularity,
                efficiencyPct = data.average { it.efficiencyPct },
                fallAsleepSec = data.average { it.fallAsleepSec },
                best = insights.bestScoredNight,
                scoreDelta = data.delta?.scoreDelta,
                month = month,
                onInfo = onInfo,
            )
        }
    }

    val avgBandHrv = data.average { it.bandHrv }
    if (insights.avgHr != null || insights.avgSpo2 != null || avgBandHrv != null || insights.avgHrvMs != null) {
        item(key = "vitals") {
            PeriodVitals(insights.avgHr, insights.avgSpo2, avgBandHrv, insights.avgHrvMs, onInfo)
        }
    }

    val unscored = insights.totalNights - insights.averagedNights
    if (unscored > 0) {
        item(key = "unscored") {
            Text(
                pluralStringResource(R.plurals.sleep_unscored_note, unscored, unscored),
                style = Omb.text.rowSub,
                color = Omb.colors.textSecondary,
                modifier = Modifier.padding(horizontal = 6.dp),
            )
        }
    }

    if (!month) sleepWeekList(data.past, onOpenDay)
}

@Composable
private fun napsText(data: SleepPeriodData): String =
    pluralStringResource(R.plurals.sleep_naps_count, data.totalNaps, data.totalNaps, hm(data.totalNapMin))

/** The average night, how it compares with the period before, and the nights that met the goal. */
@Composable
private fun SleepPeriodHero(
    insights: SleepInsights.Summary,
    delta: SleepInsights.Delta?,
    goalMet: Int,
    month: Boolean,
) {
    val on = Omb.colors.onPrimaryContainer
    SleepHeroCard(
        title = stringResource(R.string.sleep_avg_per_night),
        asleep = insights.avgAsleepMin?.let { hm(it) } ?: DASH,
        score = insights.avgScore,
        scoreLabel = stringResource(R.string.sleep_avg_score),
        scoreDescription = R.string.sleep_avg_score_desc,
    ) {
        val diff = delta?.asleepMinDelta
        Text(
            when {
                diff == null -> pluralStringResource(R.plurals.sleep_over_nights, insights.averagedNights, insights.averagedNights)
                diff > 0 -> stringResource(if (month) R.string.sleep_vs_prev_month_more else R.string.sleep_vs_prev_week_more, span(diff))
                diff < 0 -> stringResource(if (month) R.string.sleep_vs_prev_month_less else R.string.sleep_vs_prev_week_less, span(-diff))
                else -> stringResource(if (month) R.string.sleep_vs_prev_month_same else R.string.sleep_vs_prev_week_same)
            },
            style = Omb.text.button.copy(fontWeight = FontWeight.Bold),
            color = on,
        )
        Text(
            pluralStringResource(R.plurals.sleep_nights_met_goal, insights.totalNights, goalMet, insights.totalNights),
            style = Omb.text.rowSub,
            color = on,
        )
    }
}

private fun LazyListScope.sleepWeekList(past: List<SleepPeriodDay>, onOpenDay: (LocalDate) -> Unit) {
    if (past.isEmpty()) return
    item(key = "list-title") { SectionTitle(stringResource(R.string.sleep_night_by_night)) }
    item(key = "list") {
        val c = Omb.colors
        RowGroup {
            past.forEach { d ->
                row {
                    val main = d.main
                    val sub = if (d.isNight && main != null) {
                        buildList {
                            add(d.stretches.map { "${clock(it.start)} → ${clock(it.end)}" }.joinToString(", "))
                            d.score?.let { add(stringResource(R.string.sleep_row_score, it.value)) }
                            if (d.naps.isNotEmpty()) add(pluralStringResource(R.plurals.sleep_row_naps, d.naps.size, d.naps.size))
                        }.joinToString(" · ")
                    } else if (main != null) {
                        buildList {
                            add(stringResource(R.string.sleep_row_nap_only, clock(main.start), clock(main.end)))
                            if (d.extras.isNotEmpty()) add(pluralStringResource(R.plurals.sleep_row_naps, d.extras.size, d.extras.size))
                        }.joinToString(" · ")
                    } else {
                        null
                    }
                    val figure = when {
                        d.asleepMin != null -> hm(d.asleepMin)
                        d.napMin != null -> hm(d.napMin)
                        else -> DASH
                    }
                    ListRow(
                        title = dayName(d.date),
                        subtitle = sub,
                        onClick = if (main != null) ({ onOpenDay(d.date) }) else null,
                        trailing = {
                            Text(
                                figure,
                                style = OmbType.figureM.copy(fontSize = 18.sp),
                                color = if (d.asleepMin != null) c.text else c.textSecondary,
                            )
                        },
                    )
                }
            }
        }
    }
}

@StringRes
internal fun regularityLabelRes(regularity: SleepInsights.Regularity): Int = when (regularity) {
    SleepInsights.Regularity.STEADY -> R.string.sleep_regularity_steady
    SleepInsights.Regularity.MODERATE -> R.string.sleep_regularity_moderate
    SleepInsights.Regularity.VARIABLE -> R.string.sleep_regularity_variable
}

@Composable
private fun RegularityChip(regularity: SleepInsights.Regularity) {
    val c = Omb.colors
    val (container, content) = when (regularity) {
        SleepInsights.Regularity.STEADY -> c.mintContainer to c.onMintContainer
        SleepInsights.Regularity.MODERATE -> c.primaryContainer to c.onPrimaryContainer
        SleepInsights.Regularity.VARIABLE -> c.sunContainer to c.onSunContainer
    }
    Box(Modifier.height(28.dp).clip(CircleShape).background(container).padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
        Text(
            stringResource(regularityLabelRes(regularity)),
            style = Omb.text.meta.copy(fontWeight = FontWeight.ExtraBold),
            color = content,
            maxLines = 1,
        )
    }
}

/**
 * When the nights began and ended, each on a scale from the earliest to the latest, with sleep
 * efficiency and the time to fall asleep in small print and the best night's score at the end.
 */
@Composable
private fun SleepTimesCard(
    bedtimes: SleepInsights.ClockRange,
    wakeUps: SleepInsights.ClockRange,
    regularity: SleepInsights.Regularity?,
    efficiencyPct: Int?,
    fallAsleepSec: Int?,
    best: SleepInsights.Night?,
    scoreDelta: Int?,
    month: Boolean,
    onInfo: (MetricInfo) -> Unit,
) {
    val c = Omb.colors
    DetailCard {
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.sleep_bedtimes), style = Omb.text.cardTitle, color = c.text, modifier = Modifier.weight(1f))
                regularity?.let { RegularityChip(it) }
                val about = stringResource(R.string.info_about, stringResource(R.string.sleep_regularity_info_title))
                InfoButton(about, c.textSecondary, { onInfo(MetricInfo.SLEEP_REGULARITY) })
            }
            TimeScale(
                bedtimes,
                marker = when (regularity) {
                    SleepInsights.Regularity.STEADY -> c.onMintContainer
                    SleepInsights.Regularity.VARIABLE -> c.onSunContainer
                    else -> c.primary
                },
            )
            CardDivider()
            Text(stringResource(R.string.sleep_wake_ups), style = Omb.text.cardTitle, color = c.text)
            TimeScale(wakeUps, marker = c.primary)
            NightFootnotes(
                listOfNotNull(
                    efficiencyPct?.let { R.string.sleep_efficiency_line to stringResource(R.string.trends_percent, it) },
                    fallAsleepSec?.let { R.string.sleep_to_fall_asleep to formatFallAsleep(it) },
                ),
            )
            if (regularity == null) {
                Text(
                    stringResource(R.string.sleep_regularity_needs_nights, SleepInsights.MIN_REGULARITY_NIGHTS),
                    style = Omb.text.rowSub,
                    color = c.textSecondary,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
            val score = best?.score
            if (best != null && score != null) {
                CardDivider()
                BestScoreRow(best.wakeDate, score, scoreDelta, month)
            }
        }
    }
}

@Composable
private fun BestScoreRow(date: LocalDate, score: Int, scoreDelta: Int?, month: Boolean) {
    val c = Omb.colors
    val locale = uiLocale()
    val day = remember(locale, month) { DateTimeFormatter.ofPattern(if (month) "d MMM" else "EEE", locale) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.sleep_best_score, day.format(date)), style = Omb.text.chip, color = c.text)
            if (scoreDelta != null && scoreDelta != 0) {
                val text = when {
                    scoreDelta > 0 && month -> R.plurals.sleep_score_up_month
                    scoreDelta > 0 -> R.plurals.sleep_score_up_week
                    month -> R.plurals.sleep_score_down_month
                    else -> R.plurals.sleep_score_down_week
                }
                Text(pluralStringResource(text, abs(scoreDelta), abs(scoreDelta)), style = Omb.text.meta, color = c.textSecondary)
            }
        }
        Text("$score", style = OmbType.figureM.copy(fontSize = 23.sp), color = c.text, maxLines = 1)
    }
}

/** Past this many nights the dots would run together, so only the average and the usual stretch are drawn. */
private const val MAX_NIGHT_DOTS = 9

/** The average time as a marker over the usual stretch (wide zone) and each night (dots), from earliest to latest. */
@Composable
private fun TimeScale(range: SleepInsights.ClockRange, marker: Color) {
    val c = Omb.colors
    val zone = c.primary.copy(alpha = if (c.isDark) 0.3f else 0.24f)
    val line = c.textSecondary.copy(alpha = if (c.isDark) 0.6f else 0.5f)
    val dot = c.primary
    val halo = c.surfaceContainer
    val average = range.fraction(range.avgMin)
    val nights = if (range.hasRange && range.timesMin.size <= MAX_NIGHT_DOTS) range.timesMin.map(range::fraction) else emptyList()
    Canvas(Modifier.fillMaxWidth().padding(top = 8.dp).height(22.dp)) {
        scaleBar(0f, 1f, 4.dp, 2.dp, line)
        range.usual?.let { (from, to) -> scaleBar(from, to, 16.dp, 6.dp, zone) }
        val radius = 4.5.dp.toPx()
        nights.forEach { at ->
            val centre = Offset((size.width * at).coerceIn(radius, size.width - radius), size.height / 2)
            drawCircle(halo, radius + 1.5.dp.toPx(), centre)
            drawCircle(dot, radius, centre)
        }
        scaleMarker(average, marker, halo)
    }
    val avgTime = formatClockMinute(range.avgMin)
    val spread = range.spreadMin
    ScaleKeys(
        buildList {
            if (range.hasRange) add(ScaleKey(0f, 0f, formatClockMinute(range.earliestMin), stringResource(R.string.sleep_earliest)))
            if (spread != null) {
                add(ScaleKey(average, 0.5f, stringResource(R.string.sleep_spread_value, hm(spread)), stringResource(R.string.sleep_around, avgTime)))
            } else {
                add(ScaleKey(average, 0.5f, avgTime, stringResource(R.string.sleep_average)))
            }
            if (range.hasRange) add(ScaleKey(1f, 1f, formatClockMinute(range.latestMin), stringResource(R.string.sleep_latest)))
        },
    )
}

/** A night's stages from the bottom of its bar up. */
private val STACK = listOf(SleepStage.DEEP, SleepStage.LIGHT, SleepStage.REM)

/** One bar per night, as tall as the time asleep and split into its stages, with what the colours mean below. */
@Composable
private fun SleepPeriodBars(
    days: List<SleepPeriodDay>,
    maxMin: Float,
    goalMin: Float,
    height: Dp,
    month: Boolean,
    today: LocalDate,
    selected: LocalDate?,
    description: String,
    onOpenDay: (LocalDate) -> Unit,
) {
    val c = Omb.colors
    val gapDp = if (month) 3.dp else 8.dp
    val stub = c.textSecondary.copy(alpha = 0.2f)
    val looks = sleepStageLooks().associateBy { it.stage }
    // Opaque, so the goal line behind the bars doesn't show through light sleep.
    val stageColors = STACK.map { looks.getValue(it).color.compositeOver(c.surfaceContainer) }
    val shares = remember(days) { days.map { SleepDetails.stageShares(it.deepMin, it.lightMin, it.remMin) } }
    val anyStages = shares.any { it != null }
    // Nights the band didn't stage: a plain bar, told apart from the stages when both are shown.
    val plain = if (anyStages) c.textSecondary.copy(alpha = 0.5f).compositeOver(c.surfaceContainer) else c.primary
    val anyPlain = days.indices.any { (days[it].asleepMin ?: 0) > 0 && shares[it] == null }
    var pickedNight by remember(days) { mutableStateOf<Int?>(null) }
    val goalColor = c.textSecondary.copy(alpha = 0.7f)
    val locale = uiLocale()
    val shortDay = remember(locale) { DateTimeFormatter.ofPattern("EEE d", locale) }
    fun opens(d: SleepPeriodDay) = !d.date.isAfter(today) && d.main != null
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ChartScrub(
            slots = days.size,
            // Touch a night for its length and score; the arrow says a second tap opens it.
            tip = { i ->
                days.getOrNull(i)?.let { d ->
                    val detail = when {
                        d.asleepMin != null && d.asleepMin > 0 -> {
                            val dur = hm(d.asleepMin)
                            d.score?.let { stringResource(R.string.sleep_tip_with_score, dur, it.value) } ?: dur
                        }
                        d.napMin != null && d.napMin > 0 -> stringResource(R.string.sleep_tip_nap, hm(d.napMin))
                        else -> null
                    }
                    detail?.let { stringResource(R.string.today_sub, shortDay.format(d.date), it + if (opens(d)) " ›" else "") }
                }
            },
            modifier = Modifier.fillMaxWidth(),
            onOpen = { i -> days.getOrNull(i)?.takeIf(::opens)?.let { onOpenDay(it.date) } },
        ) { picked ->
            SideEffect { pickedNight = picked }
            Canvas(Modifier.fillMaxWidth().height(height).semantics { contentDescription = description }) {
                val gap = gapDp.toPx()
                val w = (size.width - gap * (days.size - 1)) / days.size
                val radius = CornerRadius(min(w / 2, (if (month) 4.dp else 10.dp).toPx()))
                val seam = 1.dp.toPx()
                fun y(v: Float) = size.height * (1f - (v / maxMin).coerceIn(0f, 1f))
                val gy = y(goalMin)
                drawLine(goalColor, Offset(0f, gy), Offset(size.width, gy), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())))
                days.forEachIndexed { i, d ->
                    val left = i * (w + gap)
                    val v = d.asleepMin
                    if (v == null || v <= 0) {
                        val h = 6.dp.toPx()
                        drawRoundRect(stub, Offset(left, size.height - h), Size(w, h), CornerRadius(min(h, w) / 2))
                    } else {
                        val top = min(y(v.toFloat()), size.height - 6.dp.toPx())
                        val night = shares[i]
                        fun shade(color: Color) = color.dimmedUnless(i == picked, picked != null)
                        if (night == null) {
                            drawRoundRect(shade(plain), Offset(left, top), Size(w, size.height - top), radius)
                        } else {
                            val bar = Path().apply { addRoundRect(RoundRect(Rect(left, top, left + w, size.height), radius)) }
                            clipPath(bar) {
                                var bottom = size.height
                                night.forEachIndexed { stage, share ->
                                    val h = (size.height - top) * share
                                    // The seam is taken off the foot of every stage but the lowest.
                                    val foot = if (bottom < size.height) seam else 0f
                                    if (h > foot) drawRect(shade(stageColors[stage]), Offset(left, bottom - h), Size(w, h - foot))
                                    bottom -= h
                                }
                            }
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gapDp)) {
            days.forEach { d ->
                val label = when {
                    !month -> weekdayLetter(d.date)
                    (d.date.dayOfMonth - 1) % 7 == 0 -> d.date.dayOfMonth.toString()
                    else -> ""
                }
                val strong = d.date == selected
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
        if (anyStages) {
            StageLegend(
                night = pickedNight?.let { i -> days.getOrNull(i)?.takeIf { shares.getOrNull(i) != null } },
                colors = stageColors,
                plain = plain.takeIf { anyPlain },
            )
        }
    }
}

/** What the bars' colours mean and, while a [night] is picked, how long each of its stages lasted. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StageLegend(night: SleepPeriodDay?, colors: List<Color>, plain: Color?) {
    val c = Omb.colors
    val looks = sleepStageLooks().associateBy { it.stage }
    FlowRow(
        Modifier.fillMaxWidth(),
        // Closer together with the lengths in, so a picked night keeps to one line and the card its height.
        horizontalArrangement = Arrangement.spacedBy(if (night == null) 12.dp else 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        STACK.forEachIndexed { i, stage ->
            val name = stringResource(looks.getValue(stage).label)
            val time = night?.let {
                val minutes = when (stage) {
                    SleepStage.DEEP -> it.deepMin
                    SleepStage.LIGHT -> it.lightMin
                    else -> it.remMin
                }
                hm(minutes ?: 0)
            }
            LegendEntry(
                colors[i],
                if (time == null) {
                    AnnotatedString(name)
                } else {
                    emphasised(stringResource(R.string.sleep_legend_stage, name, time), time, SpanStyle(color = c.text, fontWeight = FontWeight.ExtraBold))
                },
            )
        }
        if (plain != null && night == null) LegendEntry(plain, AnnotatedString(stringResource(R.string.sleep_asleep)))
    }
}

@Composable
private fun LegendEntry(color: Color, text: AnnotatedString) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Swatch(color, size = 8.dp)
        Text(text, style = Omb.text.meta, color = Omb.colors.textSecondary, maxLines = 1, softWrap = false)
    }
}
