package club.touchtech.openmemeband.ui.today

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.dimmedUnless
import club.touchtech.openmemeband.ui.theme.Omb
import kotlin.math.roundToInt

/** One bar of a bar chart: its height as 0..1 of the chart, or null for a flat placeholder. */
data class Bar(val fraction: Float?, val color: Color)

/**
 * A row of rounded bars sharing the width (the hourly charts). A null fraction draws the 4 dp
 * "nothing here" stub, fully rounded, in [Bar.color]; real bars never go below 4 dp.
 *
 * With [tip] the bars can be touched: a tap, or a hold and slide, picks a bar and shows what [tip]
 * says about it. [tapToPick] false keeps plain taps for a tile underneath.
 */
@Composable
fun Bars(
    bars: List<Bar>,
    height: Dp,
    description: String,
    modifier: Modifier = Modifier,
    gap: Dp = 3.dp,
    radius: Dp = 2.dp,
    tapToPick: Boolean = true,
    tip: (@Composable (Int) -> String?)? = null,
) {
    if (tip == null) {
        BarsCanvas(bars, height, description, modifier, gap, radius, picked = null)
    } else {
        ChartScrub(slots = bars.size, tip = tip, modifier = modifier.fillMaxWidth(), tapToPick = tapToPick) { picked ->
            BarsCanvas(bars, height, description, Modifier, gap, radius, picked)
        }
    }
}

@Composable
private fun BarsCanvas(bars: List<Bar>, height: Dp, description: String, modifier: Modifier, gap: Dp, radius: Dp, picked: Int?) {
    Canvas(modifier.fillMaxWidth().height(height).semantics { contentDescription = description }) {
        if (bars.isEmpty()) return@Canvas
        val g = gap.toPx()
        val w = (size.width - g * (bars.size - 1)) / bars.size
        val stub = 4.dp.toPx()
        bars.forEachIndexed { i, b ->
            val x = i * (w + g)
            val h = if (b.fraction == null) stub else (size.height * b.fraction).coerceAtLeast(stub)
            val r = if (b.fraction == null) stub / 2 else radius.toPx()
            drawRoundRect(b.color.dimmedUnless(i == picked, picked != null), Offset(x, size.height - h), Size(w, h), CornerRadius(r))
        }
    }
}

/** "00 06 12 18 24" under a day-long chart. */
@Composable
fun HourAxis(color: Color, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        listOf("00", "06", "12", "18", "24").forEach { Text(it, style = Omb.text.meta, color = color) }
    }
}

/**
 * A small line of a day's readings, averaged into half-hour buckets and stretched over the time
 * the readings cover (the tiles' sparklines).
 */
@Composable
fun Sparkline(points: List<Pair<Int, Int>>, color: Color, description: String, modifier: Modifier = Modifier, height: Dp = 34.dp, minRange: Int = 10) {
    val buckets = points.groupBy { it.first / 1800 }.toSortedMap().map { (k, v) -> k to v.map { it.second }.average().toFloat() }
    Canvas(modifier.fillMaxWidth().height(height).semantics { contentDescription = description }) {
        if (buckets.size < 2) return@Canvas
        val x0 = buckets.first().first
        val x1 = buckets.last().first.coerceAtLeast(x0 + 1)
        val lo = buckets.minOf { it.second }
        val hi = buckets.maxOf { it.second }.coerceAtLeast(lo + minRange)
        val pad = 2.dp.toPx()
        val path = Path()
        buckets.forEachIndexed { i, (k, v) ->
            val x = size.width * (k - x0) / (x1 - x0).toFloat()
            val y = pad + (size.height - 2 * pad) * (1 - (v - lo) / (hi - lo))
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, color, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** The Today goal ring: a 5 dp track and an arc from 12 o'clock. */
@Composable
fun GoalRing(fraction: Float, track: Color, arc: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(56.dp)) {
        val stroke = 5.dp.toPx()
        val r = 24.dp.toPx()
        val topLeft = Offset(center.x - r, center.y - r)
        drawCircle(track, r, style = Stroke(stroke))
        if (fraction > 0f) {
            drawArc(arc, -90f, 360f * fraction, useCenter = false, topLeft = topLeft, size = Size(2 * r, 2 * r), style = Stroke(stroke, cap = StrokeCap.Round))
        }
    }
}

/** Stage colours as the sleep designs use them. */
@Composable
fun stageColor(stage: SleepStage): Color = when (stage) {
    SleepStage.AWAKE, SleepStage.OUT_OF_BED -> Omb.colors.roseContainer
    SleepStage.REM -> Omb.colors.onPrimaryContainer
    SleepStage.LIGHT, SleepStage.SLEEPING -> Omb.colors.primary.copy(alpha = 0.4f)
    SleepStage.DEEP -> Omb.colors.primary
}

/** The sleep tile's hypnogram: the night in 20 slices, each the stage it mostly was. */
@Composable
fun MiniHypnogram(stages: List<HealthStore.Stage>, start: Long, end: Long, description: String, slices: Int = 20) {
    if (stages.isEmpty() || end <= start) return
    val step = (end - start) / slices.toDouble()
    val picked = (0 until slices).map { i ->
        val a = start + i * step
        val b = a + step
        stages.maxByOrNull { (minOf(b, it.end.toDouble()) - maxOf(a, it.start.toDouble())).coerceAtLeast(0.0) }?.stage ?: SleepStage.LIGHT
    }
    Row(
        Modifier.fillMaxWidth().height(34.dp).semantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        picked.forEach { stage ->
            val h = when (stage) {
                SleepStage.AWAKE, SleepStage.OUT_OF_BED -> 34.dp
                SleepStage.LIGHT, SleepStage.SLEEPING -> 28.dp
                SleepStage.DEEP -> 20.dp
                SleepStage.REM -> 10.dp
            }
            Box(Modifier.weight(1f).height(h).clip(RoundedCornerShape(3.dp)).background(stageColor(stage)))
        }
    }
}

/**
 * A day-long line (x = seconds since midnight) with optional fill under it and a dashed
 * reference line. Breaks where readings are more than [LineSeries.gap] seconds apart.
 *
 * With [tip] the first series can be touched: a tap, or a hold and slide, picks the nearest point
 * and shows what [tip] says about it (its second of the day and value).
 */
@Composable
fun DayLine(
    series: List<LineSeries>,
    lo: Float,
    hi: Float,
    height: Dp,
    description: String,
    modifier: Modifier = Modifier,
    reference: Float? = null,
    referenceColor: Color = Color.Transparent,
    grid: Color? = null,
    tip: (@Composable (second: Int, value: Int) -> String?)? = null,
) {
    val lines = remember(series) { series.map { it to it.bucketed() } }
    val range = (hi - lo).takeIf { it > 0 } ?: 1f
    val markFill = Omb.colors.surface
    val chart: @Composable (Pair<Int, Float>?) -> Unit = { mark ->
        Canvas(Modifier.fillMaxWidth().height(height).semantics { contentDescription = description }) {
            fun x(t: Int) = size.width * t / 86_400f
            fun y(v: Float) = size.height * (1 - (v - lo) / range)
            if (grid != null) {
                val stroke = 1.dp.toPx()
                val half = stroke / 2f
                drawLine(grid, Offset(0f, half), Offset(size.width, half), stroke)
                drawLine(grid, Offset(0f, size.height / 2f), Offset(size.width, size.height / 2f), stroke)
                drawLine(grid, Offset(0f, size.height - half), Offset(size.width, size.height - half), stroke)
            }
            if (reference != null) {
                drawLine(
                    referenceColor, Offset(0f, y(reference)), Offset(size.width, y(reference)), 2.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())),
                )
            }
            lines.forEach { (s, pts) -> drawSeries(s, pts, ::x, ::y) }
            // The picked point, ringed in the line's colour.
            val first = lines.firstOrNull()?.first
            if (mark != null && first != null) {
                val at = Offset(x(mark.first), y(mark.second).coerceIn(0f, size.height))
                drawCircle(first.color, first.width.toPx() * 2.2f, at)
                drawCircle(markFill, first.width.toPx() * 1.1f, at)
            }
        }
    }
    val points = lines.firstOrNull()?.second.orEmpty()
    if (tip == null || points.isEmpty()) {
        Box(modifier) { chart(null) }
    } else {
        ChartScrub(
            slots = points.size,
            tip = { i -> points.getOrNull(i)?.let { tip(it.first, it.second.roundToInt()) } },
            modifier = modifier.fillMaxWidth(),
            center = { i -> (points.getOrNull(i)?.first ?: 0) / 86_400f },
            guide = lines.first().first.color.copy(alpha = 0.35f),
        ) { picked -> chart(picked?.let(points::getOrNull)) }
    }
}

/** One line on a [DayLine]. */
data class LineSeries(
    val points: List<Pair<Int, Int>>,
    val color: Color,
    val width: Dp = 2.5.dp,
    val dashed: Boolean = false,
    val fill: Color? = null,
    val gap: Int = 45 * 60,
    /** Averages readings into buckets this many seconds wide, to calm all-day lines. */
    val bucket: Int = 15 * 60,
)

/** The series as it is drawn: (second of the day, average) per [LineSeries.bucket], in time order. */
private fun LineSeries.bucketed(): List<Pair<Int, Float>> =
    points.groupBy { it.first / bucket }.toSortedMap().map { (k, v) -> (k * bucket + bucket / 2) to v.map { it.second }.average().toFloat() }

private fun DrawScope.drawSeries(s: LineSeries, pts: List<Pair<Int, Float>>, x: (Int) -> Float, y: (Float) -> Float) {
    if (pts.isEmpty()) return
    val runs = mutableListOf(mutableListOf(pts.first()))
    pts.drop(1).forEach { p -> if (p.first - runs.last().last().first > s.gap) runs += mutableListOf(p) else runs.last() += p }
    runs.forEach { run ->
        if (run.size == 1) {
            drawCircle(s.color, s.width.toPx() * 1.2f, Offset(x(run[0].first), y(run[0].second)))
            return@forEach
        }
        val line = Path().apply {
            moveTo(x(run[0].first), y(run[0].second))
            run.drop(1).forEach { lineTo(x(it.first), y(it.second)) }
        }
        if (s.fill != null) {
            val area = Path().apply {
                addPath(line)
                lineTo(x(run.last().first), size.height)
                lineTo(x(run.first().first), size.height)
                close()
            }
            drawPath(area, s.fill)
        }
        drawPath(
            line, s.color,
            style = Stroke(
                s.width.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round,
                pathEffect = if (s.dashed) PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())) else null,
            ),
        )
    }
}

/** A thin rounded progress track. */
@Composable
fun Track(fraction: Float, track: Color, fill: Color, height: Dp, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(height).clip(CircleShape).background(track)) {
        if (fraction > 0f) Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight().clip(CircleShape).background(fill))
    }
}

/** A bar split into coloured shares (stress levels, calorie sources), 2–3 dp apart. */
@Composable
fun ShareBar(shares: List<Pair<Float, Color>>, height: Dp, gap: Dp, roundEach: Boolean, modifier: Modifier = Modifier) {
    val visible = shares.filter { it.first > 0f }
    Row(modifier.fillMaxWidth().height(height).clip(CircleShape), horizontalArrangement = Arrangement.spacedBy(gap)) {
        visible.forEach { (share, color) ->
            Box(Modifier.weight(share).fillMaxHeight().then(if (roundEach) Modifier.clip(CircleShape) else Modifier).background(color))
        }
    }
}

/** A small square colour key with a label. */
@Composable
fun Swatch(color: Color, size: Dp = 12.dp, line: Boolean = false) {
    if (line) {
        Box(Modifier.width(14.dp).height(3.dp).clip(CircleShape).background(color))
    } else {
        Box(Modifier.size(size).clip(RoundedCornerShape(3.dp)).background(color))
    }
}

/** Column helper so callers can stack a chart and its axis with the designs' 6 dp gap. */
@Composable
fun ChartWithAxis(axisColor: Color, chart: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        chart()
        HourAxis(axisColor)
    }
}
