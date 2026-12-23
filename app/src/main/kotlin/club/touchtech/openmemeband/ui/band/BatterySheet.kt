package club.touchtech.openmemeband.ui.band

import android.icu.text.DisplayContext
import android.icu.text.RelativeDateTimeFormatter
import android.icu.util.ULocale
import android.text.format.DateFormat
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.BatteryCharges
import club.touchtech.openmemeband.data.BatterySample
import club.touchtech.openmemeband.data.BatterySpan
import club.touchtech.openmemeband.data.Charge
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.LocalChartFocus
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.Segmented
import club.touchtech.openmemeband.ui.components.formatClockTime
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.CardHeader
import club.touchtech.openmemeband.ui.today.DetailCard
import club.touchtech.openmemeband.ui.today.LegendItem
import club.touchtech.openmemeband.ui.trends.hm
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt

private const val HOUR_S = 3_600L

/** The battery readings, oldest first, and the last charge they show ([charge]; null when none is known). */
data class BatteryLife(val samples: List<BatterySample>, val charge: Charge?, val chargingNow: Boolean)

/** "Charged 5 days ago", "Charging since 16:50" or "No charge seen yet": the line under the battery on the card. */
@Composable
internal fun lastChargedText(life: BatteryLife, now: Long): String {
    val charge = life.charge
    return when {
        life.chargingNow -> charge?.let { stringResource(R.string.band_batt_charging_since, formatClockTime(it.start)) } ?: stringResource(R.string.band_charging)
        charge == null -> stringResource(R.string.band_batt_none)
        else -> {
            val ago = agoText(now - charge.end)
            when {
                ago == null -> stringResource(R.string.band_batt_charged_now)
                charge.about -> stringResource(R.string.band_batt_charged_about, ago)
                else -> stringResource(R.string.band_batt_charged_ago, ago)
            }
        }
    }
}

/** "5 days ago", "3 hr. ago", in the phone's words; null for less than a minute. */
@Composable
private fun agoText(seconds: Long): String? {
    val locale = locale()
    val format = remember(locale) {
        RelativeDateTimeFormatter.getInstance(ULocale.forLocale(locale), null, RelativeDateTimeFormatter.Style.SHORT, DisplayContext.CAPITALIZATION_NONE)
    }
    val (count, unit) = when {
        seconds < 60 -> return null
        seconds < HOUR_S -> seconds / 60 to RelativeDateTimeFormatter.RelativeUnit.MINUTES
        seconds < BatteryCharges.DAY_S -> seconds / HOUR_S to RelativeDateTimeFormatter.RelativeUnit.HOURS
        else -> seconds / BatteryCharges.DAY_S to RelativeDateTimeFormatter.RelativeUnit.DAYS
    }
    return format.format(count.toDouble(), RelativeDateTimeFormatter.Direction.LAST, unit)
}

/** "48m", "5h 02m" or "5d 12h". */
@Composable
private fun lasted(seconds: Long): String {
    val s = seconds.coerceAtLeast(0)
    return if (s < BatteryCharges.DAY_S) {
        hm((s / 60).toInt())
    } else {
        stringResource(R.string.band_batt_dur_days, (s / BatteryCharges.DAY_S).toInt(), (s % BatteryCharges.DAY_S / HOUR_S).toInt())
    }
}

/** "Thu 26 Nov, 18:01". */
@Composable
private fun dateAndTime(at: Long): String = pattern(at, "EEEdMMM") + ", " + formatClockTime(at)

@Composable
private fun pattern(at: Long, skeleton: String): String {
    val locale = locale()
    val format = remember(locale, skeleton) { DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale) }
    return format.format(Instant.ofEpochSecond(at).atZone(ZoneId.systemDefault()))
}

/**
 * The battery in full, opened from the device card: the level, when it was last charged and how
 * long it has lasted since, and a graph of this charge or the last 30 days. Opening it asks the
 * band for a fresh reading. [readAt] is when [level] was read (milliseconds), shown while not
 * [connected]; [now] is in seconds.
 */
@Composable
internal fun BatterySheet(
    life: BatteryLife?,
    level: Int?,
    connected: Boolean,
    readAt: Long?,
    now: Long,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit,
) {
    val c = Omb.colors
    LaunchedEffect(connected) { if (connected) onRefresh() }
    OmbSheet(onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.band_batt_title), style = Omb.text.sheetTitle, color = c.text, modifier = Modifier.weight(1f).semantics { heading() })
                Text(level?.let { stringResource(R.string.conn_battery_value, it) } ?: "– –", style = Omb.text.figureL, color = c.text)
                if (connected) {
                    Box(
                        Modifier.size(44.dp).clip(CircleShape).background(c.surfaceContainer).clickable(role = Role.Button, onClick = onRefresh),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(painterResource(R.drawable.ic_refresh), stringResource(R.string.conn_refresh), Modifier.size(22.dp), tint = c.text)
                    }
                }
            }
            if (!connected && readAt != null) {
                val ago = agoText(now - readAt / 1000) ?: stringResource(R.string.band_batt_now)
                Text(stringResource(R.string.band_batt_last_read, ago), style = Omb.text.rowSub, color = c.textSecondary)
            }
        }
        if (life == null) return@OmbSheet
        ChargeStats(life, level, now)

        val charge = life.charge
        var month by rememberSaveable { mutableStateOf(false) }
        if (charge != null) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Segmented(
                    listOf(false to stringResource(R.string.band_batt_range_charge), true to stringResource(R.string.band_batt_range_month)),
                    selected = month,
                    onSelect = { month = it },
                )
            }
        }
        val minute = now / 60
        val span = remember(life, month, minute, level, connected) {
            // The line runs up to now while connected; otherwise it stops at the last reading.
            val shown = if (connected && level != null) life.samples.filter { it.at < now } + BatterySample(now, level, life.chargingNow) else life.samples
            val first = shown.firstOrNull()?.at ?: now
            val from = when {
                month && charge != null -> now - 30 * BatteryCharges.DAY_S
                // At least a day, so a fresh charge still shows what came before it.
                charge != null -> maxOf(first, minOf(charge.start, now - BatteryCharges.DAY_S))
                else -> first
            }
            BatteryCharges.span(shown, minOf(from, now - 6 * HOUR_S), now)
        }
        if (span.runs.isNotEmpty()) {
            // Its own window: the app behind it can't be dimmed around the chart from here.
            CompositionLocalProvider(LocalChartFocus provides null) { BatteryChart(span) }
        }
        Footnote(stringResource(R.string.band_batt_footnote))
    }
}

/** When it was last charged and how long it has lasted since; while charging, how that is going. */
@Composable
private fun ChargeStats(life: BatteryLife, level: Int?, now: Long) {
    val c = Omb.colors
    val charge = life.charge
    if (charge == null) {
        // Charging with no reading of it yet: the graph and the level say enough.
        if (life.chargingNow) return
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(c.surfaceContainer).padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            StatTitle(R.drawable.ic_bolt, stringResource(R.string.band_batt_none))
            Text(stringResource(R.string.band_batt_none_sub), style = Omb.text.rowSub, color = c.textSecondary)
        }
        return
    }
    val fromTo = if (charge.from != null && charge.to != null) stringResource(R.string.band_batt_from_to, charge.from, charge.to) else null
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val half = Modifier.weight(1f).fillMaxHeight()
        if (life.chargingNow) {
            val from = charge.from ?: 0
            val to = maxOf(level ?: 0, charge.to ?: 0)
            Stat(R.drawable.ic_bolt, stringResource(R.string.band_charging), lasted(now - charge.start), listOf(stringResource(R.string.band_batt_since, formatClockTime(charge.start))), half)
            Stat(
                R.drawable.ic_battery_charging, stringResource(R.string.band_batt_added), stringResource(R.string.band_batt_plus, (to - from).coerceAtLeast(0)),
                listOf(stringResource(R.string.band_batt_from_to, from, to)), half,
            )
            return@Row
        }
        val since = now - charge.end
        val rough: @Composable (String) -> String = { if (charge.about) stringResource(R.string.band_batt_rough, it) else it }
        val at = if (charge.about && charge.latestEnd > charge.earliestEnd) {
            val sameDay = pattern(charge.earliestEnd, "yMd") == pattern(charge.latestEnd, "yMd")
            stringResource(R.string.band_batt_between, dateAndTime(charge.earliestEnd), if (sameDay) formatClockTime(charge.latestEnd) else dateAndTime(charge.latestEnd))
        } else {
            dateAndTime(charge.end)
        }
        Stat(R.drawable.ic_bolt, stringResource(R.string.band_batt_last_charged), agoText(since)?.let { rough(it) } ?: stringResource(R.string.band_batt_now), listOfNotNull(at, fromTo), half)

        val used = BatteryCharges.usedSince(charge, life.samples)
        val days = ((life.samples.lastOrNull()?.at ?: now) - charge.end) / BatteryCharges.DAY_S.toFloat()
        val perDay = if (used != null && days >= 1f) (used / days).roundToInt() else 0
        val notes = when (used) {
            null -> emptyList()
            0 -> listOf(stringResource(R.string.band_batt_used_none))
            else -> listOfNotNull(stringResource(R.string.band_batt_used, used), if (perDay > 0) stringResource(R.string.band_batt_per_day, perDay) else null)
        }
        Stat(R.drawable.ic_battery, stringResource(R.string.band_batt_on_battery), rough(lasted(since)), notes, half)
    }
}

@Composable
private fun StatTitle(@DrawableRes icon: Int, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(painterResource(icon), null, Modifier.size(16.dp), tint = Omb.colors.primary)
        Text(label, style = Omb.text.chip.copy(fontWeight = Omb.text.meta.fontWeight), color = Omb.colors.text)
    }
}

@Composable
private fun Stat(@DrawableRes icon: Int, label: String, value: String, notes: List<String>, modifier: Modifier) {
    val c = Omb.colors
    Column(
        modifier.clip(RoundedCornerShape(24.dp)).background(c.surfaceContainer).padding(16.dp).semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        StatTitle(icon, label)
        Text(value, style = Omb.text.figureM, color = c.text)
        Column { notes.forEach { Text(it, style = Omb.text.meta, color = c.textSecondary) } }
    }
}

/** The level over time: solid while readings came in, dashed across the gaps, charging marked behind it. */
@Composable
private fun BatteryChart(span: BatterySpan) {
    val c = Omb.colors
    val length = (span.to - span.from).coerceAtLeast(1).toFloat()
    val points = remember(span) { span.runs.flatten().filter { it.at >= span.from } }
    val manyDays = span.to - span.from > BatteryCharges.DAY_S
    val description = stringResource(R.string.band_batt_chart)
    DetailCard {
        // Also the room a touched point's bubble needs above the graph.
        CardHeader(description)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ChartScrub(
                    slots = points.size,
                    tip = { i ->
                        points.getOrNull(i)?.let { p ->
                            val at = if (manyDays) dateAndTime(p.at) else formatClockTime(p.at)
                            stringResource(if (p.charging == true) R.string.band_batt_point_charging else R.string.band_batt_point, at, p.level)
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    center = { i -> ((points.getOrNull(i)?.at ?: span.from) - span.from) / length },
                    guide = c.primary.copy(alpha = 0.35f),
                ) { picked ->
                    Canvas(Modifier.fillMaxWidth().height(140.dp).semantics { contentDescription = description }) {
                        fun x(at: Long) = size.width * (at - span.from) / length
                        fun y(level: Int) = size.height * (1 - level / 100f)
                        fun at(s: BatterySample) = Offset(x(s.at), y(s.level))
                        val thick = 2.5.dp.toPx()
                        clipRect(top = -thick, bottom = size.height + thick) {
                            val lines = span.runs.map { run ->
                                Path().apply { run.forEachIndexed { i, s -> at(s).let { if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) } } }
                            }
                            span.runs.forEachIndexed { i, run ->
                                val area = Path().apply {
                                    addPath(lines[i])
                                    lineTo(x(run.last().at), size.height)
                                    lineTo(x(run.first().at), size.height)
                                    close()
                                }
                                drawPath(area, c.primaryContainer.copy(alpha = 0.7f))
                            }
                            span.charging.forEach { r ->
                                val left = x(r.first)
                                val width = (x(r.last) - left).coerceAtLeast(4.dp.toPx())
                                drawRoundRect(c.mintContainer, Offset(left, 0f), Size(width, size.height), CornerRadius(minOf(width / 2, 10.dp.toPx())))
                            }
                            val grid = c.textSecondary.copy(alpha = 0.2f)
                            listOf(100, 50, 0).forEach { drawLine(grid, Offset(0f, y(it)), Offset(size.width, y(it)), 1.dp.toPx()) }
                            span.runs.zipWithNext { a, b ->
                                drawLine(
                                    c.primary.copy(alpha = 0.55f), at(a.last()), at(b.first()), 2.dp.toPx(),
                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())),
                                )
                            }
                            span.runs.forEachIndexed { i, run ->
                                if (run.size == 1) drawCircle(c.primary, thick, at(run[0]))
                                drawPath(lines[i], c.primary, style = Stroke(thick, cap = StrokeCap.Round, join = StrokeJoin.Round))
                            }
                        }
                        // The latest level, or the one being read.
                        val mark = picked?.let(points::getOrNull)
                        (mark ?: points.lastOrNull())?.let {
                            drawCircle(c.primary, 5.dp.toPx(), at(it))
                            if (mark != null) drawCircle(c.surface, 2.5.dp.toPx(), at(it))
                        }
                    }
                }
                TimeAxis(span)
            }
            Column(Modifier.height(140.dp).clearAndSetSemantics {}, verticalArrangement = Arrangement.SpaceBetween, horizontalAlignment = Alignment.End) {
                listOf(100, 50, 0).forEach { Text(it.toString(), style = Omb.text.meta, color = c.textSecondary) }
            }
        }
        if (span.charging.isNotEmpty() || span.runs.size > 1) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                if (span.charging.isNotEmpty()) LegendItem(c.mintContainer, stringResource(R.string.band_charging))
                if (span.runs.size > 1) DashedLegend(stringResource(R.string.band_batt_not_connected))
            }
        }
    }
}

@Composable
private fun DashedLegend(label: String) {
    val color = Omb.colors.primary.copy(alpha = 0.7f)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Canvas(Modifier.width(18.dp).height(3.dp)) {
            drawLine(
                color, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), size.height,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 3.dp.toPx())),
            )
        }
        Text(label, style = Omb.text.rowSub.copy(fontWeight = Omb.text.meta.fontWeight), color = Omb.colors.textSecondary)
    }
}

/** Clock times under a day or so, weekdays under a week or two, dates under a month. Labels that don't fit are left out. */
@Composable
private fun TimeAxis(span: BatterySpan) {
    val hours = (span.to - span.from) / HOUR_S
    val ticks = remember(span) { axisTicks(span.from, span.to, ZoneId.systemDefault()) }
    val length = (span.to - span.from).coerceAtLeast(1).toFloat()
    Layout(
        content = {
            ticks.forEach { t ->
                val label = when {
                    hours <= SHORT_AXIS_H -> formatClockTime(t)
                    hours <= WEEKDAY_AXIS_H -> pattern(t, "EEE")
                    else -> pattern(t, "dMMM")
                }
                Text(label, style = Omb.text.meta, color = Omb.colors.textSecondary, maxLines = 1, softWrap = false)
            }
        },
        modifier = Modifier.fillMaxWidth().clearAndSetSemantics {},
    ) { measurables, constraints ->
        val labels = measurables.map { it.measure(constraints.copy(minWidth = 0)) }
        val width = constraints.maxWidth
        layout(width, labels.maxOfOrNull { it.height } ?: 0) {
            var free = 0
            labels.forEachIndexed { i, label ->
                val centre = (width * ((ticks[i] - span.from) / length)).roundToInt()
                val x = (centre - label.width / 2).coerceIn(0, (width - label.width).coerceAtLeast(0))
                if (x >= free) {
                    label.place(x, 0)
                    free = x + label.width + 6.dp.roundToPx()
                }
            }
        }
    }
}

private const val SHORT_AXIS_H = 38L
private const val WEEKDAY_AXIS_H = 12 * 24L

/** Where the axis has a label: every 2 or 6 hours, every midnight, or midnight every 7 days back from the end. */
internal fun axisTicks(from: Long, to: Long, zone: ZoneId): List<Long> {
    val hours = (to - from) / HOUR_S
    fun at(s: Long): ZonedDateTime = Instant.ofEpochSecond(s).atZone(zone)
    val ticks = when {
        hours <= SHORT_AXIS_H -> {
            val step = if (hours <= 9) 2 else 6
            generateSequence(at(from).truncatedTo(ChronoUnit.HOURS)) { it.plusHours(1) }.takeWhile { it.toEpochSecond() <= to }.filter { it.hour % step == 0 }
        }
        hours <= WEEKDAY_AXIS_H -> generateSequence(at(from).toLocalDate()) { it.plusDays(1) }.map { it.atStartOfDay(zone) }.takeWhile { it.toEpochSecond() <= to }
        else -> generateSequence(at(to).toLocalDate()) { it.minusDays(7) }.map { it.atStartOfDay(zone) }.takeWhile { it.toEpochSecond() >= from }
    }
    return ticks.map { it.toEpochSecond() }.filter { it in from..to }.sorted().toList()
}
