package club.touchtech.openmemeband.ui.trends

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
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
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.dimmedUnless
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
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.min

private const val DASH = "—"

/** Week and Month sections for [SleepScreen], matching the metric detail screens' period views. */
internal fun LazyListScope.sleepPeriod(
    data: SleepPeriodData,
    goalHours: Int,
    today: LocalDate,
    selected: LocalDate?,
    onOpenDay: (LocalDate) -> Unit,
) {
    val month = data.period == Period.MONTH
    val counted = data.past.filter { it.asleepMin != null }
    if (counted.isEmpty()) {
        item(key = "empty") { NoDataCard(stringResource(if (month) R.string.sleep_no_data_month else R.string.sleep_no_data_week)) }
        return
    }
    val goalMin = goalHours * 60
    item(key = "hero") {
        val c = Omb.colors
        val on = c.onPrimaryContainer
        val avgMin = data.average { it.asleepMin }
        val avgScore = data.average { it.score?.value }
        val met = counted.count { (it.asleepMin ?: 0) >= goalMin }
        Column(
            Modifier.fillMaxWidth().clip(OmbShapes.tile).background(c.primaryContainer).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(R.string.sleep_avg_per_night), style = Omb.text.chip, color = on)
                Text(
                    avgMin?.let { hm(it) } ?: DASH,
                    style = Omb.text.figureHero.copy(lineHeight = 50.sp, letterSpacing = (-2.4).sp),
                    color = on,
                )
            }
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SleepHeroStat(stringResource(R.string.sleep_avg_score), avgScore?.toString(), on, Modifier.weight(1f))
                SleepHeroStat(
                    stringResource(R.string.today_goal_met),
                    stringResource(R.string.today_days_of, met, counted.size),
                    on,
                    Modifier.weight(1f),
                )
            }
        }
    }

    item(key = "chart") {
        val c = Omb.colors
        val maxMin = maxOf(goalMin / 0.85f, counted.maxOf { it.asleepMin ?: 0 }.toFloat())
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

    val avgDeep = data.average { it.deepMin }
    val avgLight = data.average { it.lightMin }
    val avgRem = data.average { it.remMin }
    val avgAwake = data.average { it.awakeMin }
    if (avgDeep != null || avgLight != null || avgRem != null) {
        item(key = "stages") {
            SleepStageAveragesCard(avgDeep ?: 0, avgLight ?: 0, avgRem ?: 0, avgAwake ?: 0)
        }
    }

    val nights = counted.mapNotNull { it.main?.takeIf { s -> !s.nap } }
    val avgBed = averageSleepClock(nights.map { it.start }, shiftHour = 18)
    val avgWake = averageSleepClock(nights.map { it.end }, shiftHour = 18)
    val totalNaps = data.past.sumOf { it.extras.size }
    val totalNapMin = data.past.sumOf { d -> d.extras.sumOf { SleepViewModel.asleepMinutes(it) } }
    val avgHr = data.average { it.avgHr }
    val avgSpo2 = data.average { it.avgSpo2 }
    val avgHrv = data.average { it.hrv }
    val avgBandHrv = data.average { it.bandHrv }
    val shownHrv = avgHrv ?: avgBandHrv
    val shownHrvIsBand = avgHrv == null && avgBandHrv != null
    val avgEfficiency = data.average { it.efficiencyPct }
    val avgFallAsleepSec = data.average { it.fallAsleepSec }
    val avgInBedMin = data.average { it.inBedSec }?.let { SleepDetails.inBedMinutes(it) }

    if (avgBed != null && avgWake != null) {
        item(key = "schedule") {
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatCard(R.drawable.ic_bedtime, stringResource(R.string.sleep_avg_bedtime), formatLocalTime(avgBed), end = false, Modifier.weight(1f).fillMaxHeight())
                StatCard(R.drawable.ic_alarm, stringResource(R.string.sleep_avg_wake), formatLocalTime(avgWake), end = true, Modifier.weight(1f).fillMaxHeight())
            }
        }
    }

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

    if (!month) {
        val past = data.past
        if (past.isNotEmpty()) {
            item(key = "list-title") { SectionTitle(stringResource(R.string.sleep_night_by_night)) }
            item(key = "list") {
                val c = Omb.colors
                RowGroup {
                    past.forEach { d ->
                        row {
                            val sub = buildList {
                                d.main?.let { add("${clock(it.start)} → ${clock(it.end)}") }
                                d.score?.let { add(stringResource(R.string.sleep_row_score, it.value)) }
                                if (d.extras.isNotEmpty()) add(pluralStringResource(R.plurals.sleep_row_naps, d.extras.size, d.extras.size))
                            }.joinToString(" · ").ifEmpty { null }
                            ListRow(
                                title = dayName(d.date),
                                subtitle = sub,
                                onClick = if (d.main != null) ({ onOpenDay(d.date) }) else null,
                                trailing = {
                                    Text(
                                        d.asleepMin?.let { hm(it) } ?: DASH,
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
            // Touch a night for its length; the arrow says a second tap opens it.
            tip = { i ->
                days.getOrNull(i)?.let { d ->
                    d.asleepMin?.takeIf { it > 0 }?.let { stringResource(R.string.today_sub, shortDay.format(d.date), hm(it) + if (opens(d)) " ›" else "") }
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

/** Averages wall-clock times wrapping cleanly across midnight by anchoring the day at [shiftHour]. */
private fun averageSleepClock(epochs: List<Long>, shiftHour: Int): LocalTime? {
    if (epochs.isEmpty()) return null
    val zone = ZoneId.systemDefault()
    val shiftMin = shiftHour * 60
    val avgOffset = epochs.map { sec ->
        val t = Instant.ofEpochSecond(sec).atZone(zone).toLocalTime()
        val m = t.hour * 60 + t.minute
        if (m >= shiftMin) m - shiftMin else m + (24 * 60 - shiftMin)
    }.average()
    val totalMin = (Math.round(avgOffset).toInt() + shiftMin) % (24 * 60)
    return LocalTime.of(totalMin / 60, totalMin % 60)
}
