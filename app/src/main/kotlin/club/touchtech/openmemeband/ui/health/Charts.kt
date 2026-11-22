package club.touchtech.openmemeband.ui.health

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.protocol.activity.SleepStage

/** Hour labels under a day-long chart. */
@Composable
internal fun HourAxis(labels: List<String> = listOf("00", "06", "12", "18", "24")) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        labels.forEach { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

/** Rounded bars, one per value, scaled to the largest. */
@Composable
internal fun BarChart(values: List<Int?>, description: String, color: Color = MaterialTheme.colorScheme.primary, highlightLast: Boolean = false) {
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val accent = MaterialTheme.colorScheme.tertiary
    Canvas(Modifier.fillMaxWidth().height(96.dp).semantics { contentDescription = description }) {
        val max = (values.maxOfOrNull { it ?: 0 } ?: 0).coerceAtLeast(1)
        val slot = size.width / values.size
        val barWidth = (slot * 0.62f).coerceAtLeast(2f)
        values.forEachIndexed { i, v ->
            val x = i * slot + (slot - barWidth) / 2
            drawRoundRect(track, Offset(x, 0f), Size(barWidth, size.height), CornerRadius(barWidth / 2))
            val h = size.height * (v ?: 0) / max
            if (h > 0) {
                val c = if (highlightLast && i == values.lastIndex) accent else color
                drawRoundRect(c, Offset(x, size.height - h), Size(barWidth, h), CornerRadius(barWidth / 2))
            }
        }
    }
}

/**
 * A day-long line: x is seconds since local midnight, y is the value. Breaks the line where
 * readings are more than [gapSeconds] apart, so the band being off the wrist doesn't draw a slope.
 */
@Composable
internal fun DayLineChart(
    points: List<Pair<Int, Int>>,
    description: String,
    color: Color = MaterialTheme.colorScheme.primary,
    minY: Int? = null,
    maxY: Int? = null,
    gapSeconds: Int = 20 * 60,
) {
    val grid = MaterialTheme.colorScheme.outlineVariant
    Canvas(Modifier.fillMaxWidth().height(120.dp).semantics { contentDescription = description }) {
        if (points.isEmpty()) return@Canvas
        val lo = (minY ?: points.minOf { it.second }).toFloat()
        val hi = (maxY ?: points.maxOf { it.second }).toFloat().let { if (it <= lo) lo + 1 else it }
        repeat(3) { i ->
            val y = size.height * i / 2f
            drawLine(grid, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
        }
        fun x(t: Int) = size.width * t / 86_400f
        fun y(v: Int) = size.height - (v - lo) / (hi - lo) * size.height
        val path = Path()
        var last: Int? = null
        points.forEach { (t, v) ->
            if (last == null || t - last!! > gapSeconds) path.moveTo(x(t), y(v)) else path.lineTo(x(t), y(v))
            last = t
        }
        drawPath(path, color, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        if (points.size < 40) points.forEach { (t, v) -> drawCircle(color, 3.dp.toPx(), Offset(x(t), y(v))) }
    }
}

/**
 * One value per day, evenly spaced: dots joined by a line, with a gap where a day has no value.
 * The y range is padded around the data so small changes (resting heart rate) stay visible.
 */
@Composable
internal fun TrendLine(values: List<Int?>, description: String, color: Color = MaterialTheme.colorScheme.primary, minY: Int? = null, maxY: Int? = null) {
    val grid = MaterialTheme.colorScheme.outlineVariant
    Canvas(Modifier.fillMaxWidth().height(110.dp).semantics { contentDescription = description }) {
        val present = values.filterNotNull()
        if (present.isEmpty()) return@Canvas
        val lo = (minY ?: (present.min() - 3)).toFloat()
        val hi = (maxY ?: (present.max() + 3)).toFloat().let { if (it <= lo) lo + 1 else it }
        repeat(3) { i ->
            val y = size.height * i / 2f
            drawLine(grid, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
        }
        val slot = size.width / values.size
        fun x(i: Int) = slot * i + slot / 2
        fun y(v: Int) = size.height - (v - lo) / (hi - lo) * size.height
        val path = Path()
        var previous: Int? = null
        values.forEachIndexed { i, v ->
            if (v == null) {
                previous = null
                return@forEachIndexed
            }
            if (previous == null) path.moveTo(x(i), y(v)) else path.lineTo(x(i), y(v))
            previous = v
        }
        drawPath(path, color, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        val dot = if (values.size > 14) 2.5.dp.toPx() else 4.dp.toPx()
        values.forEachIndexed { i, v -> if (v != null) drawCircle(color, dot, Offset(x(i), y(v))) }
    }
}

/** Labels under a per-day chart: every day for a week, a few dates for a month. */
@Composable
internal fun DayAxis(labels: List<String>) {
    Row(Modifier.fillMaxWidth()) {
        labels.forEach {
            Text(
                it,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** A line over any x range (seconds), for workout heart rate. */
@Composable
internal fun SeriesChart(points: List<Pair<Long, Int>>, description: String, color: Color = MaterialTheme.colorScheme.error) {
    Canvas(Modifier.fillMaxWidth().height(100.dp).semantics { contentDescription = description }) {
        if (points.size < 2) return@Canvas
        val x0 = points.first().first
        val x1 = points.last().first.coerceAtLeast(x0 + 1)
        val lo = points.minOf { it.second } - 5f
        val hi = points.maxOf { it.second } + 5f
        val path = Path()
        var last: Long? = null
        points.forEach { (t, v) ->
            val px = size.width * (t - x0) / (x1 - x0).toFloat()
            val py = size.height - (v - lo) / (hi - lo) * size.height
            if (last == null || t - last!! > 10) path.moveTo(px, py) else path.lineTo(px, py)
            last = t
        }
        drawPath(path, color, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
internal fun stageColor(stage: SleepStage): Color = when (stage) {
    SleepStage.AWAKE -> MaterialTheme.colorScheme.error
    SleepStage.REM -> MaterialTheme.colorScheme.tertiary
    SleepStage.LIGHT -> MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
    SleepStage.DEEP -> MaterialTheme.colorScheme.primary
    SleepStage.SLEEPING -> MaterialTheme.colorScheme.secondary
    SleepStage.OUT_OF_BED -> MaterialTheme.colorScheme.outline
}

/** Sleep stages as blocks on four rows: awake on top, deep at the bottom. */
@Composable
internal fun Hypnogram(stages: List<HealthStore.Stage>, start: Long, end: Long, description: String) {
    val colors = SleepStage.entries.associateWith { stageColor(it) }
    Canvas(Modifier.fillMaxWidth().height(110.dp).semantics { contentDescription = description }) {
        if (stages.isEmpty() || end <= start) return@Canvas
        val rows = 4
        val rowH = size.height / rows
        fun row(s: SleepStage) = when (s) {
            SleepStage.AWAKE, SleepStage.OUT_OF_BED -> 0
            SleepStage.REM -> 1
            SleepStage.LIGHT, SleepStage.SLEEPING -> 2
            SleepStage.DEEP -> 3
        }
        stages.forEach { st ->
            val x0 = size.width * (st.start - start) / (end - start).toFloat()
            val x1 = size.width * (st.end - start) / (end - start).toFloat()
            val r = row(st.stage)
            drawRoundRect(
                colors.getValue(st.stage),
                Offset(x0, r * rowH + rowH * 0.12f),
                Size((x1 - x0).coerceAtLeast(1.5f), rowH * 0.76f),
                CornerRadius(4.dp.toPx()),
            )
        }
    }
}

/** The route as a line, scaled to fit, with no map underneath (no tiles, nothing leaves the phone). */
@Composable
internal fun RouteSketch(points: List<HealthStore.Point>, description: String) {
    val color = MaterialTheme.colorScheme.primary
    val startColor = MaterialTheme.colorScheme.tertiary
    val endColor = MaterialTheme.colorScheme.error
    Canvas(Modifier.fillMaxWidth().height(200.dp).semantics { contentDescription = description }) {
        if (points.size < 2) return@Canvas
        val midLat = Math.toRadians(points.map { it.lat }.average())
        val xs = points.map { it.lon * Math.cos(midLat) }
        val ys = points.map { it.lat }
        val w = (xs.max() - xs.min()).coerceAtLeast(1e-6)
        val h = (ys.max() - ys.min()).coerceAtLeast(1e-6)
        val pad = 12.dp.toPx()
        val scale = minOf((size.width - 2 * pad) / w, (size.height - 2 * pad) / h)
        val ox = (size.width - w * scale) / 2
        val oy = (size.height - h * scale) / 2
        fun p(i: Int) = Offset((ox + (xs[i] - xs.min()) * scale).toFloat(), (size.height - oy - (ys[i] - ys.min()) * scale).toFloat())
        val path = Path().apply {
            moveTo(p(0).x, p(0).y)
            for (i in 1 until points.size) lineTo(p(i).x, p(i).y)
        }
        drawPath(path, color, style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawCircle(startColor, 5.dp.toPx(), p(0))
        drawCircle(endColor, 5.dp.toPx(), p(points.lastIndex))
    }
}

/** A labelled number for stat grids. */
@Composable
internal fun Stat(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(value, style = MaterialTheme.typography.titleLarge)
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
