package club.touchtech.openmemeband.ui.trends

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import club.touchtech.openmemeband.ui.components.OmbShapes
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
import club.touchtech.openmemeband.ui.today.ShareBar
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
    onRegularityInfo: () -> Unit,
    onOpenDay: (LocalDate) -> Unit,
) {
    val month = data.period == Period.MONTH
    val insights = data.insights
    val nights = data.past.filter { it.isNight }
    val totalNaps = data.totalNaps
    val totalNapMin = data.totalNapMin

    if (nights.isEmpty() && totalNaps == 0) {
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
            StatCard(
                R.drawable.ic_bedtime,
                stringResource(R.string.sleep_naps),
                pluralStringResource(R.plurals.sleep_naps_count, totalNaps, totalNaps, hm(totalNapMin)),
                end = false,
                Modifier.fillMaxWidth(),
            )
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
        }
    }

    if (insights.avgBedtimeMin != null && insights.avgWakeMin != null) {
        item(key = "schedule") {
            SleepScheduleCard(
                days = data.days,
                insights = insights,
                window = data.scheduleWindow,
                month = month,
                today = today,
                selected = selected,
                onInfo = onRegularityInfo,
                onOpenDay = onOpenDay,
            )
        }
    }

    if (hasInsightItems(insights, data.delta)) {
        item(key = "insights") {
            SleepInsightsCard(insights, data.delta, month)
        }
    }

    val avgDeep = insights.avgDeepMin
    val avgLight = insights.avgLightMin
    val avgRem = insights.avgRemMin
    val avgAwake = insights.avgAwakeMin
    if (avgDeep != null || avgLight != null || avgRem != null) {
        item(key = "stages") {
            SleepStageAveragesCard(avgDeep ?: 0, avgLight ?: 0, avgRem ?: 0, avgAwake ?: 0)
        }
    }

    val avgHr = insights.avgHr
    val avgSpo2 = insights.avgSpo2
    val avgHrv = insights.avgHrvMs
    val avgBandHrv = data.average { it.bandHrv }
    val shownHrv = avgHrv ?: avgBandHrv
    val shownHrvIsBand = avgHrv == null && avgBandHrv != null
    val avgEfficiency = data.average { it.efficiencyPct }
    val avgFallAsleepSec = data.average { it.fallAsleepSec }
    val avgInBedMin = data.average { it.inBedSec }?.let { SleepDetails.inBedMinutes(it) }

    if (avgEfficiency != null || avgFallAsleepSec != null || avgInBedMin != null) {
        item(key = "details") {
            val stats = listOfNotNull(
                avgEfficiency?.let { Triple(R.drawable.ic_check_circle, stringResource(R.string.sleep_avg_efficiency), stringResource(R.string.trends_percent, it)) },
                avgFallAsleepSec?.let { Triple(R.drawable.ic_schedule, stringResource(R.string.sleep_avg_fall_asleep), formatFallAsleep(it)) },
                avgInBedMin?.let { Triple(R.drawable.ic_bedtime, stringResource(R.string.sleep_avg_in_bed), hm(it)) },
            )
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                stats.chunked(2).forEach { pair ->
                    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        pair.forEachIndexed { idx, (icon, label, value) ->
                            StatCard(icon, label, value, end = idx == 1, Modifier.weight(1f).fillMaxHeight())
                        }
                    }
                }
            }
        }
    }

    if (avgHr != null || avgSpo2 != null || shownHrv != null || totalNaps > 0) {
        item(key = "vitals") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (avgHr != null || avgSpo2 != null) {
                    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        StatCard(
                            R.drawable.ic_favorite,
                            stringResource(R.string.sleep_avg_hr),
                            avgHr?.let { stringResource(R.string.sleep_bpm, it) } ?: DASH,
                            end = false,
                            Modifier.weight(1f).fillMaxHeight(),
                        )
                        StatCard(
                            R.drawable.ic_water_drop,
                            stringResource(R.string.sleep_avg_spo2),
                            avgSpo2?.let { stringResource(R.string.trends_percent, it) } ?: DASH,
                            end = true,
                            Modifier.weight(1f).fillMaxHeight(),
                        )
                    }
                }
                if (shownHrv != null || totalNaps > 0) {
                    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (shownHrv != null) {
                            StatCard(
                                R.drawable.ic_monitor_heart,
                                stringResource(if (shownHrvIsBand) R.string.sleep_band_hrv else R.string.sleep_hrv),
                                stringResource(R.string.sleep_hrv_value, shownHrv),
                                end = false,
                                Modifier.weight(1f).fillMaxHeight(),
                            )
                        }
                        if (totalNaps > 0) {
                            StatCard(
                                R.drawable.ic_bedtime,
                                stringResource(R.string.sleep_naps),
                                pluralStringResource(R.plurals.sleep_naps_count, totalNaps, totalNaps, hm(totalNapMin)),
                                end = shownHrv != null,
                                Modifier.weight(1f).fillMaxHeight(),
                            )
                        }
                    }
                }
            }
        }
    }

    if (!month) sleepWeekList(data.past, onOpenDay)
}

@Composable
private fun SleepPeriodHero(
    insights: SleepInsights.Summary,
    delta: SleepInsights.Delta?,
    goalMet: Int,
    month: Boolean,
) {
    val c = Omb.colors
    val on = c.onPrimaryContainer
    val basis = if (insights.averagedOverScored) {
        pluralStringResource(R.plurals.sleep_over_scored_nights, insights.averagedNights, insights.averagedNights)
    } else {
        pluralStringResource(R.plurals.sleep_over_nights, insights.averagedNights, insights.averagedNights)
    }
    val deltaText = delta?.asleepMinDelta?.let { diff ->
        when {
            diff > 0 -> stringResource(if (month) R.string.sleep_vs_prev_month_more else R.string.sleep_vs_prev_week_more, span(diff))
            diff < 0 -> stringResource(if (month) R.string.sleep_vs_prev_month_less else R.string.sleep_vs_prev_week_less, span(-diff))
            else -> stringResource(if (month) R.string.sleep_vs_prev_month_same else R.string.sleep_vs_prev_week_same)
        }
    }
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.tile).background(c.primaryContainer).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text(stringResource(R.string.sleep_avg_per_night), style = Omb.text.chip, color = on)
                Text(basis, style = Omb.text.meta, color = on.copy(alpha = 0.85f))
            }
            Text(
                insights.avgAsleepMin?.let { hm(it) } ?: DASH,
                style = Omb.text.figureHero.copy(lineHeight = 50.sp, letterSpacing = (-2.4).sp),
                color = on,
            )
            if (deltaText != null) {
                Text(deltaText, style = Omb.text.rowSub, color = on.copy(alpha = 0.9f))
            }
        }
        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SleepHeroStat(stringResource(R.string.sleep_avg_score), insights.avgScore?.toString(), on, Modifier.weight(1f))
            SleepHeroStat(
                stringResource(R.string.today_goal_met),
                stringResource(R.string.sleep_nights_of, goalMet, insights.totalNights),
                on,
                Modifier.weight(1f),
            )
        }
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
                            add("${clock(main.start)} → ${clock(main.end)}")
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

@Composable
private fun SleepHeroStat(label: String, value: String?, color: Color, modifier: Modifier) {
    val c = Omb.colors
    Column(modifier.fillMaxHeight().clip(RoundedCornerShape(18.dp)).background(c.surface.copy(alpha = 0.7f)).padding(horizontal = 12.dp, vertical = 10.dp)) {
        Text(label, style = Omb.text.rowSub.copy(fontWeight = FontWeight.Bold), color = color, maxLines = 1)
        Text(value ?: DASH, style = OmbType.figureM, color = color, maxLines = 1)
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

@Composable
private fun SleepScheduleCard(
    days: List<SleepPeriodDay>,
    insights: SleepInsights.Summary,
    window: SleepInsights.ScheduleWindow?,
    month: Boolean,
    today: LocalDate,
    selected: LocalDate?,
    onInfo: () -> Unit,
    onOpenDay: (LocalDate) -> Unit,
) {
    val c = Omb.colors
    val avgBed = insights.avgBedtimeMin ?: return
    val avgWake = insights.avgWakeMin ?: return
    val infoTitle = stringResource(R.string.sleep_regularity_info_title)
    DetailCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.sleep_schedule_title), style = Omb.text.cardTitle, color = c.text, modifier = Modifier.weight(1f))
            insights.regularity?.let { RegularityChip(it) }
            InfoButton(stringResource(R.string.info_about, infoTitle), c.textSecondary, onInfo)
        }
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ScheduleTimeBlock(
                icon = R.drawable.ic_bedtime,
                label = stringResource(R.string.sleep_avg_bedtime),
                time = formatClockMinute(avgBed),
                spread = insights.bedtimeSpreadMin?.let { stringResource(R.string.sleep_spread_value, span(it)) }
                    ?: stringResource(R.string.sleep_regularity_pending, SleepInsights.MIN_REGULARITY_NIGHTS),
                end = false,
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
            ScheduleTimeBlock(
                icon = R.drawable.ic_alarm,
                label = stringResource(R.string.sleep_avg_wake),
                time = formatClockMinute(avgWake),
                spread = insights.wakeSpreadMin?.let { stringResource(R.string.sleep_spread_value, span(it)) }
                    ?: stringResource(R.string.sleep_regularity_pending, SleepInsights.MIN_REGULARITY_NIGHTS),
                end = true,
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
        }
        if (window != null) {
            SleepScheduleChart(
                days = days,
                window = window,
                height = if (month) 124.dp else 136.dp,
                month = month,
                today = today,
                selected = selected,
                onOpenDay = onOpenDay,
            )
        }
        val earliest = insights.earliestBedtimeMin
        val latest = insights.latestBedtimeMin
        val footer = when {
            insights.averagedNights < SleepInsights.MIN_REGULARITY_NIGHTS ->
                stringResource(R.string.sleep_regularity_needs_nights, SleepInsights.MIN_REGULARITY_NIGHTS)
            earliest != null && latest != null && earliest != latest ->
                stringResource(
                    R.string.sleep_bedtime_range,
                    formatClockMinute(earliest),
                    formatClockMinute(latest),
                )
            else -> null
        }
        if (footer != null) {
            Text(footer, style = Omb.text.meta, color = c.textSecondary)
        }
    }
}

@Composable
private fun ScheduleTimeBlock(
    @DrawableRes icon: Int,
    label: String,
    time: String,
    spread: String,
    end: Boolean,
    modifier: Modifier,
) {
    val c = Omb.colors
    Column(
        modifier.clip(RoundedCornerShape(18.dp)).background(c.surface.copy(alpha = 0.7f)).padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalAlignment = if (end) Alignment.End else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Icon(painterResource(icon), null, Modifier.size(14.dp), tint = c.primary)
            Text(label, style = Omb.text.meta.copy(fontWeight = FontWeight.Bold), color = c.textSecondary, maxLines = 1)
        }
        Text(time, style = OmbType.figureM.copy(fontSize = 20.sp), color = c.text, maxLines = 1)
        Text(spread, style = Omb.text.meta, color = c.textSecondary, maxLines = 1)
    }
}

/** Floating bedtime-to-wake bars per night against dashed average bedtime and wake-up guides. */
@Composable
private fun SleepScheduleChart(
    days: List<SleepPeriodDay>,
    window: SleepInsights.ScheduleWindow,
    height: Dp,
    month: Boolean,
    today: LocalDate,
    selected: LocalDate?,
    onOpenDay: (LocalDate) -> Unit,
) {
    val c = Omb.colors
    val gapDp = if (month) 3.dp else 8.dp
    val barColor = c.primary
    val guideColor = c.textSecondary.copy(alpha = 0.55f)
    val gridColor = c.textSecondary.copy(alpha = 0.14f)
    val locale = uiLocale()
    val shortDay = remember(locale) { DateTimeFormatter.ofPattern("EEE d", locale) }
    val description = stringResource(R.string.sleep_schedule_chart_desc)
    val topLabel = formatClockMinute(window.clockMinuteAt(window.topOffsetMin))
    val midLabel = formatClockMinute(window.clockMinuteAt(window.topOffsetMin + window.spanMin / 2))
    val bottomLabel = formatClockMinute(window.clockMinuteAt(window.bottomOffsetMin))
    fun opens(d: SleepPeriodDay) = !d.date.isAfter(today) && d.isNight && d.main != null

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(
            Modifier.height(height),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.End,
        ) {
            Text(topLabel, style = Omb.text.meta, color = c.textSecondary, maxLines = 1, softWrap = false)
            Text(midLabel, style = Omb.text.meta, color = c.textSecondary, maxLines = 1, softWrap = false)
            Text(bottomLabel, style = Omb.text.meta, color = c.textSecondary, maxLines = 1, softWrap = false)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ChartScrub(
                slots = days.size,
                tip = { i ->
                    days.getOrNull(i)?.let { d ->
                        val s = d.main?.takeIf { d.isNight }
                        if (s != null) {
                            stringResource(R.string.today_sub, shortDay.format(d.date), "${clock(s.start)} → ${clock(s.end)}" + if (opens(d)) " ›" else "")
                        } else {
                            null
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                onOpen = { i -> days.getOrNull(i)?.takeIf(::opens)?.let { onOpenDay(it.date) } },
            ) { picked ->
                Canvas(Modifier.fillMaxWidth().height(height).semantics { contentDescription = description }) {
                    val gap = gapDp.toPx()
                    val w = (size.width - gap * (days.size - 1)) / days.size
                    val radius = min(w / 2, (if (month) 4.dp else 9.dp).toPx())
                    val dash = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))
                    // Subtle top/mid/bottom time grid lines.
                    drawLine(gridColor, Offset(0f, 0f), Offset(size.width, 0f), 1.dp.toPx())
                    drawLine(gridColor, Offset(0f, size.height / 2f), Offset(size.width, size.height / 2f), 1.dp.toPx())
                    drawLine(gridColor, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
                    // Average bedtime and wake-up dashed guides.
                    val bedY = size.height * window.fraction(window.avgBedOffsetMin)
                    val wakeY = size.height * window.fraction(window.avgWakeOffsetMin)
                    drawLine(guideColor, Offset(0f, bedY), Offset(size.width, bedY), 1.5.dp.toPx(), pathEffect = dash)
                    drawLine(guideColor, Offset(0f, wakeY), Offset(size.width, wakeY), 1.5.dp.toPx(), pathEffect = dash)
                    days.forEachIndexed { i, d ->
                        val bar = window.barsByDate[d.date] ?: return@forEachIndexed
                        val left = i * (w + gap)
                        val y0 = size.height * window.fraction(bar.startOffsetMin)
                        val y1 = size.height * window.fraction(bar.endOffsetMin)
                        val barH = maxOf(y1 - y0, 6.dp.toPx())
                        drawRoundRect(
                            barColor.dimmedUnless(i == picked, picked != null),
                            Offset(left, y0),
                            Size(w, barH),
                            CornerRadius(radius),
                        )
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
        }
    }
}

private fun hasInsightItems(insights: SleepInsights.Summary, delta: SleepInsights.Delta?): Boolean {
    if (insights.regularity != null) return true
    val scoreDelta = delta?.scoreDelta
    if (scoreDelta != null && scoreDelta != 0) return true
    val wkndShift = insights.weekendBedtimeShiftMin
    if (wkndShift != null && abs(wkndShift) >= SleepInsights.NOTABLE_WEEKEND_SHIFT_MIN) return true
    val wkndDur = insights.weekendDurationDeltaMin
    if (wkndDur != null && abs(wkndDur) >= SleepInsights.NOTABLE_WEEKEND_SHIFT_MIN) return true
    val longest = insights.longestNight
    val shortest = insights.shortestNight
    if (longest != null && shortest != null && longest.asleepMin > shortest.asleepMin) return true
    if (insights.bestScoredNight?.score != null) return true
    if (insights.averagedOverScored && insights.totalNights > insights.scoredNights) return true
    return false
}

@Composable
private fun SleepInsightsCard(insights: SleepInsights.Summary, delta: SleepInsights.Delta?, month: Boolean) {
    val c = Omb.colors
    val locale = uiLocale()
    val dateFmt = remember(locale, month) { DateTimeFormatter.ofPattern(if (month) "d MMM" else "EEE", locale) }
    val items = buildList {
        val spread = insights.bedtimeSpreadMin
        val reg = insights.regularity
        if (reg != null && spread != null) {
            val res = when (reg) {
                SleepInsights.Regularity.STEADY -> R.string.sleep_insight_regularity_steady
                SleepInsights.Regularity.MODERATE -> R.string.sleep_insight_regularity_moderate
                SleepInsights.Regularity.VARIABLE -> R.string.sleep_insight_regularity_variable
            }
            add(R.drawable.ic_schedule to stringResource(res, span(spread)))
        }
        val scoreDelta = delta?.scoreDelta
        if (scoreDelta != null && scoreDelta != 0) {
            val res = when {
                scoreDelta > 0 && month -> R.plurals.sleep_insight_score_up_month
                scoreDelta > 0 -> R.plurals.sleep_insight_score_up_week
                month -> R.plurals.sleep_insight_score_down_month
                else -> R.plurals.sleep_insight_score_down_week
            }
            add(R.drawable.ic_nav_trends to pluralStringResource(res, abs(scoreDelta), abs(scoreDelta)))
        }
        val wkndShift = insights.weekendBedtimeShiftMin
        val wkndDur = insights.weekendDurationDeltaMin
        if (wkndShift != null && abs(wkndShift) >= SleepInsights.NOTABLE_WEEKEND_SHIFT_MIN) {
            val res = if (wkndShift > 0) R.string.sleep_insight_weekend_later else R.string.sleep_insight_weekend_earlier
            add(R.drawable.ic_calendar_today to stringResource(res, span(abs(wkndShift))))
        } else if (wkndDur != null && abs(wkndDur) >= SleepInsights.NOTABLE_WEEKEND_SHIFT_MIN) {
            val res = if (wkndDur > 0) R.string.sleep_insight_weekend_longer else R.string.sleep_insight_weekend_shorter
            add(R.drawable.ic_calendar_today to stringResource(res, span(abs(wkndDur))))
        }
        val longest = insights.longestNight
        val shortest = insights.shortestNight
        if (longest != null && shortest != null && longest.asleepMin > shortest.asleepMin) {
            add(
                R.drawable.ic_bedtime to stringResource(
                    R.string.sleep_insight_longest_shortest,
                    hm(longest.asleepMin),
                    dateFmt.format(longest.wakeDate),
                    hm(shortest.asleepMin),
                    dateFmt.format(shortest.wakeDate),
                ),
            )
        }
        val best = insights.bestScoredNight
        val bestScore = best?.score
        if (best != null && bestScore != null) {
            add(R.drawable.ic_star to stringResource(R.string.sleep_insight_best_score, bestScore, dateFmt.format(best.wakeDate)))
        }
        if (insights.averagedOverScored && insights.totalNights > insights.scoredNights) {
            val unscored = insights.totalNights - insights.scoredNights
            add(R.drawable.ic_help_outline to pluralStringResource(R.plurals.sleep_insight_unscored_note, unscored, unscored))
        }
    }
    if (items.isEmpty()) return
    DetailCard {
        Text(stringResource(R.string.sleep_insights_title), style = Omb.text.cardTitle, color = c.text)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items.forEach { (icon, text) ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.padding(top = 1.dp).size(26.dp).clip(CircleShape).background(c.primaryContainer), contentAlignment = Alignment.Center) {
                        Icon(painterResource(icon), null, Modifier.size(15.dp), tint = c.onPrimaryContainer)
                    }
                    Text(text, style = Omb.text.body, color = c.text, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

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
    val dim = c.primary.copy(alpha = if (c.isDark) 0.45f else 0.35f)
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
            Canvas(Modifier.fillMaxWidth().height(height).semantics { contentDescription = description }) {
                val gap = gapDp.toPx()
                val w = (size.width - gap * (days.size - 1)) / days.size
                val radius = min(w / 2, (if (month) 4.dp else 10.dp).toPx())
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
                        val color = if (v >= goalMin) c.primary else dim
                        drawRoundRect(color.dimmedUnless(i == picked, picked != null), Offset(left, top), Size(w, size.height - top), CornerRadius(radius))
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
    }
}

@Composable
private fun SleepStageAveragesCard(deep: Int, light: Int, rem: Int, awake: Int) {
    val c = Omb.colors
    val looks = sleepStageLooks().associateBy { it.stage }
    val entries = listOf(
        SleepStage.DEEP to deep,
        SleepStage.LIGHT to light,
        SleepStage.REM to rem,
        SleepStage.AWAKE to awake,
    )
    val total = entries.sumOf { it.second }.coerceAtLeast(1)
    DetailCard {
        Text(stringResource(R.string.sleep_stage_avgs), style = Omb.text.cardTitle, color = c.text)
        ShareBar(entries.map { it.second.toFloat() to looks.getValue(it.first).color }, 16.dp, 3.dp, roundEach = false)
        entries.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                pair.forEach { (stage, min) ->
                    val look = looks.getValue(stage)
                    val pct = Math.round(min * 100f / total)
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Swatch(look.color, size = 14.dp)
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(look.label), style = Omb.text.rowTitle.copy(fontWeight = FontWeight.Bold), color = c.text)
                            Text("${hm(min)} · $pct%", style = Omb.text.meta, color = c.textSecondary)
                        }
                    }
                }
            }
        }
    }
}
