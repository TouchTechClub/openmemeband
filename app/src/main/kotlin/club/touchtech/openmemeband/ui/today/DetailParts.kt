package club.touchtech.openmemeband.ui.today

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.chartCard
import club.touchtech.openmemeband.ui.components.dimmedUnless
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.theme.OmbType
import java.time.LocalDate

/** Previous / next arrows for a detail screen's top bar; next is greyed on the period holding today. */
@Composable
fun PeriodArrows(period: Period, canPrevious: Boolean, canNext: Boolean, onShift: (Int) -> Unit) {
    val (prev, next) = when (period) {
        Period.DAY -> R.string.today_prev_day to R.string.today_next_day
        Period.WEEK -> R.string.today_prev_week to R.string.today_next_week
        Period.MONTH -> R.string.today_prev_month to R.string.today_next_month
    }
    ArrowButton(R.drawable.ic_chevron_left, stringResource(prev), enabled = canPrevious) { onShift(-1) }
    ArrowButton(R.drawable.ic_chevron_right, stringResource(next), enabled = canNext) { onShift(1) }
}

@Composable
private fun ArrowButton(@DrawableRes icon: Int, description: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(44.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = description, onClick = onClick)
            .semantics { contentDescription = description }
            .alpha(if (enabled) 1f else 0.4f),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), null, Modifier.size(24.dp), tint = Omb.colors.text)
    }
}

/** A detail card: container colour, 28 dp corners, 18 dp padding. */
@Composable
fun DetailCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().chartCard(OmbShapes.group).clip(OmbShapes.group).background(Omb.colors.surfaceContainer).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        content = content,
    )
}

/** "By hour" on the left, a note ("Peak 1,520 at 14:00") or a legend on the right. */
@Composable
fun CardHeader(title: String, note: String? = null, trailing: (@Composable RowScope.() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = Omb.text.cardTitle, color = Omb.colors.text, modifier = Modifier.weight(1f))
        if (note != null) Text(note, style = noteStyle(), color = Omb.colors.textSecondary, textAlign = TextAlign.End)
        trailing?.invoke(this)
    }
}

@Composable
fun noteStyle() = Omb.text.rowSub.copy(fontWeight = FontWeight.Bold)

/** A small figure card in a 2-up grid (Distance, Active calories…). */
@Composable
fun StatCard(@DrawableRes icon: Int, label: String, value: String, end: Boolean, modifier: Modifier = Modifier) {
    val c = Omb.colors
    Column(
        modifier.clip(RoundedCornerShape(24.dp)).background(c.surfaceContainer).padding(16.dp),
        horizontalAlignment = if (end) Alignment.End else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(painterResource(icon), null, Modifier.size(16.dp), tint = c.primary)
            Text(label, style = Omb.text.chip.copy(fontWeight = FontWeight.Bold), color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(value, style = OmbType.figureM.copy(fontSize = OmbType.figureL.fontSize * 0.75f), color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** An outlined link to a settings page or sheet ("Measuring and alerts"). */
@Composable
fun SettingsLink(@DrawableRes icon: Int, title: String, subtitle: String, onClick: () -> Unit) {
    val c = Omb.colors
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .clip(RoundedCornerShape(24.dp))
            .border(1.dp, c.textSecondary.copy(alpha = 0.3f), RoundedCornerShape(24.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(painterResource(icon), null, Modifier.size(22.dp), tint = c.primary)
        Column(Modifier.weight(1f)) {
            Text(title, style = Omb.text.rowTitle, color = c.text)
            Text(subtitle, style = Omb.text.rowSub, color = c.textSecondary)
        }
        Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(20.dp), tint = c.text)
    }
}

/** One spot reading taken on the band ("Stress check on the band · 34"). */
@Composable
fun SpotCard(title: String, time: String, value: String) {
    val c = Omb.colors
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(c.surfaceContainer).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = Omb.text.rowTitle, color = c.text)
            Text(time, style = Omb.text.rowSub, color = c.textSecondary)
        }
        Text(value, style = OmbType.figureS.copy(fontSize = OmbType.figureM.fontSize * 0.9f), color = c.text)
    }
}

/** A rounded icon disc (row leads). */
@Composable
fun Disc(@DrawableRes icon: Int, container: Color, content: Color, size: Dp = 36.dp, radius: Dp = 12.dp, iconSize: Dp = 20.dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(radius)).background(container), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), null, Modifier.size(iconSize), tint = content)
    }
}

/** The "nothing recorded" card on a detail screen. */
@Composable
fun NoDataCard(title: String = stringResource(R.string.h_no_data_title)) {
    DetailCard {
        Text(title, style = Omb.text.cardTitle, color = Omb.colors.text)
        Text(stringResource(R.string.h_no_data_body), style = Omb.text.body, color = Omb.colors.textSecondary)
    }
}

/** A legend entry: swatch and label. */
@Composable
fun LegendItem(color: Color, label: String, line: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Swatch(color, line = line)
        Text(label, style = noteStyle(), color = Omb.colors.textSecondary)
    }
}

/** One day of a week chart. */
data class WeekBar(val date: LocalDate, val value: Int?, val color: Color)

/**
 * The "This week" bars: up to [height] tall, scaled to the week's best day (or the goal, when the
 * goal line shows). Days without a value get a flat 6 dp stub. With [tip], touching a bar shows
 * what [tip] says about that day.
 */
@Composable
fun WeekBars(
    bars: List<WeekBar>,
    selected: LocalDate,
    height: Dp,
    description: String,
    goal: Int? = null,
    goalColor: Color? = null,
    tip: (@Composable (WeekBar) -> String?)? = null,
) {
    val c = Omb.colors
    val top = (listOfNotNull(bars.mapNotNull { it.value }.maxOrNull(), goal.takeIf { goalColor != null }).maxOrNull() ?: 1).coerceAtLeast(1)
    val gap = 8.dp
    Column(Modifier.semantics(mergeDescendants = true) { contentDescription = description }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ChartScrub(slots = if (tip == null) 0 else bars.size, tip = { i -> bars.getOrNull(i)?.let { tip?.invoke(it) } }, modifier = Modifier.fillMaxWidth(), mirrorInRtl = true) { picked ->
            Box(Modifier.fillMaxWidth().height(height)) {
                Row(Modifier.fillMaxWidth().height(height), horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.Bottom) {
                    bars.forEachIndexed { i, b ->
                        if (b.value == null || b.value <= 0) {
                            Box(Modifier.weight(1f).height(6.dp).clip(CircleShape).background(c.textSecondary.copy(alpha = 0.2f)))
                        } else {
                            val h = (height * (b.value / top.toFloat())).coerceAtLeast(10.dp)
                            Box(Modifier.weight(1f).height(h).clip(RoundedCornerShape(10.dp)).background(b.color.dimmedUnless(i == picked, picked != null)))
                        }
                    }
                }
                if (goal != null && goalColor != null) {
                    Canvas(Modifier.fillMaxWidth().height(height)) {
                        val y = size.height * (1 - goal / top.toFloat())
                        drawLine(goalColor, Offset(0f, y), Offset(size.width, y), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())))
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
            bars.forEach { b ->
                val isSelected = b.date == selected
                Text(
                    weekdayLetter(b.date),
                    style = Omb.text.meta.copy(fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.Bold),
                    color = if (isSelected) c.primary else c.textSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** A translucent band behind a chart, from [from] to [to] seconds of the day (the SpO₂ sleep span). */
@Composable
fun SpanBehind(from: Int, to: Int, color: Color, height: Dp) {
    Canvas(Modifier.fillMaxWidth().height(height)) {
        val x0 = size.width * from / 86_400f
        val x1 = size.width * to / 86_400f
        if (x1 > x0) drawRoundRect(color, Offset(x0, 0f), Size(x1 - x0, size.height), CornerRadius(10.dp.toPx()))
    }
}
