package club.touchtech.openmemeband.ui.workouts

import android.text.format.DateFormat
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.UnitSystem
import club.touchtech.openmemeband.features.Units
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.RouteExport
import club.touchtech.openmemeband.health.Sports
import club.touchtech.openmemeband.ui.LocalUnits
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.formatClockTime
import club.touchtech.openmemeband.ui.theme.Bricolage
import club.touchtech.openmemeband.ui.theme.Omb
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.cos
import kotlin.math.roundToInt

// ---------------------------------------------------------------- Types

/** The workout's distance, only for sports where distance means something (not strength). */
internal fun HealthStore.Workout.shownDistance(): Int? = distanceM?.takeIf { it > 0 && Sports.of(this).distance }

/** The workout's average pace, only for foot sports with a distance. */
internal fun HealthStore.Workout.shownPace(): Int? = avgPaceS?.takeIf { it > 0 && shownDistance() != null && Sports.of(this).pace }

// ---------------------------------------------------------------- Numbers

@Composable
private fun uiLocale(): Locale = LocalConfiguration.current.locales[0]

internal fun HealthStore.Workout.seconds(): Int = durationS ?: (end - start).toInt()

/** 28:41, or 1:05:12 past an hour. */
@Composable
internal fun clock(seconds: Int): String {
    val locale = uiLocale()
    val h = seconds / 3600
    val m = seconds % 3600 / 60
    val s = seconds % 60
    return if (h > 0) String.format(locale, "%d:%02d:%02d", h, m, s) else String.format(locale, "%d:%02d", m, s)
}

/** 5:31 (already in seconds per display unit). */
@Composable
internal fun pace(secondsPerUnit: Int): String = Units.formatPace(secondsPerUnit, uiLocale())

/** 5:31 /km or 8:53 /mi from canonical seconds per km. */
@Composable
internal fun paceWithUnit(secondsPerKm: Int, system: UnitSystem = LocalUnits.current.system): String = stringResource(
    if (system == UnitSystem.IMPERIAL) R.string.workouts_value_pace_mi else R.string.workouts_value_pace,
    Units.formatPaceFromKm(secondsPerKm, system, uiLocale()),
)

@Composable
internal fun distance(metres: Int, system: UnitSystem, decimals: Int = 1): String =
    Units.formatDistance(metres, system, decimals, uiLocale())

@Composable
internal fun distanceUnit(system: UnitSystem = LocalUnits.current.system): String =
    stringResource(if (system == UnitSystem.IMPERIAL) R.string.workouts_unit_mi else R.string.workouts_unit_km)

@Composable
internal fun distanceWithUnit(metres: Int, system: UnitSystem = LocalUnits.current.system, decimals: Int = 1): String = stringResource(
    if (system == UnitSystem.IMPERIAL) R.string.workouts_value_mi else R.string.workouts_value_km,
    distance(metres, system, decimals),
)

@Composable
internal fun count(n: Int): String = NumberFormat.getIntegerInstance(uiLocale()).format(n)

@Composable
internal fun oneDecimal(v: Double): String = String.format(uiLocale(), "%.1f", v)

// ---------------------------------------------------------------- Dates

private fun at(epoch: Long): ZonedDateTime = Instant.ofEpochSecond(epoch).atZone(ZoneId.systemDefault())

/** "Today", "Yesterday" or "Wed 25 Nov" (with the year when it isn't this one). */
@Composable
internal fun dayName(epoch: Long): String {
    val locale = uiLocale()
    val dt = at(epoch)
    val today = LocalDate.now()
    return when (dt.toLocalDate()) {
        today -> stringResource(R.string.workouts_today)
        today.minusDays(1) -> stringResource(R.string.workouts_yesterday)
        else -> {
            val skeleton = if (dt.year == today.year) "EEEdMMM" else "EEEdMMMy"
            DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale).format(dt)
        }
    }
}

@Composable
internal fun timeOfDay(epoch: Long): String = formatClockTime(epoch)

/** "Today, 13:10" */
@Composable
internal fun whenText(epoch: Long): String = stringResource(R.string.workouts_day_at, dayName(epoch), timeOfDay(epoch))

// ---------------------------------------------------------------- Layout

/** Pulls an item up by [by], to close a LazyColumn's 12 dp gap to the designs' 8 dp. */
internal fun Modifier.pullUp(by: Dp): Modifier = layout { measurable, constraints ->
    val p = measurable.measure(constraints)
    val px = by.roundToPx()
    layout(p.width, (p.height - px).coerceAtLeast(0)) { p.place(0, -px) }
}

/** A small label above a value, as the stat grids use. */
@Composable
internal fun StatCell(label: String, value: String, labelColor: Color, valueColor: Color, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label, style = Omb.text.meta, color = labelColor)
        Text(value, style = Omb.text.cardTitle, color = valueColor)
    }
}

/** Lays [cells] out in rows of [columns] equal columns. */
@Composable
internal fun StatGrid(cells: List<Pair<String, String>>, columns: Int, labelColor: Color, valueColor: Color, rowGap: Dp, colGap: Dp = 8.dp) {
    Column(verticalArrangement = Arrangement.spacedBy(rowGap)) {
        cells.chunked(columns).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(colGap)) {
                row.forEach { (label, value) -> StatCell(label, value, labelColor, valueColor, Modifier.weight(1f)) }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** A figure with its unit underneath ("28:41" over "time"). */
@Composable
internal fun Figure(value: String, unit: String, style: TextStyle, color: Color, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(value, style = style, color = color, maxLines = 1)
        Text(unit, style = Omb.text.meta, color = color, maxLines = 1)
    }
}

/** The headline figures of the expanded card: Bricolage 22. */
internal val headlineFigure = TextStyle(fontFamily = Bricolage, fontSize = 22.sp, fontWeight = Omb.text.figureS.fontWeight, lineHeight = 24.sp)

/** An outlined pill with the share icon: GPX / TCX / FIT. */
@Composable
internal fun ShareButton(label: String, color: Color, onClick: () -> Unit, horizontalPadding: Dp = 12.dp) {
    val description = stringResource(R.string.workouts_share_as, label)
    Row(
        Modifier
            .heightIn(min = 36.dp)
            .clip(CircleShape)
            .border(BorderStroke(1.5.dp, color), CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description }
            .padding(horizontal = horizontalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(painterResource(R.drawable.ic_ios_share), null, Modifier.size(14.dp), tint = color)
        Text(label, style = Omb.text.rowSub.copy(fontWeight = Omb.text.chip.fontWeight), color = color)
    }
}

/** The export buttons a workout offers, GPX only with a route; put them in a FlowRow. */
@Composable
internal fun ShareButtons(start: Long, hasRoute: Boolean, color: Color, onShare: (Long, RouteExport.Format) -> Unit, horizontalPadding: Dp = 12.dp) {
    if (hasRoute) ShareButton(stringResource(R.string.workouts_gpx), color, { onShare(start, RouteExport.Format.GPX) }, horizontalPadding)
    ShareButton(stringResource(R.string.workouts_tcx), color, { onShare(start, RouteExport.Format.TCX) }, horizontalPadding)
    ShareButton(stringResource(R.string.workouts_fit), color, { onShare(start, RouteExport.Format.FIT) }, horizontalPadding)
}

/** Which stats a grid shows, in order. */
internal enum class Stat { PACE, CADENCE, ASCENT, DESCENT, FLOORS, AVG_POWER, MAX_POWER, STEPS, STRIDE, EFFECT, LOAD }

/** The [order]ed stats this workout has, as (label, value). */
@Composable
internal fun workoutStats(w: HealthStore.Workout, order: List<Stat>): List<Pair<String, String>> {
    val system = LocalUnits.current.system
    val imperial = system == UnitSystem.IMPERIAL

    @Composable
    fun height(metres: Int) = stringResource(if (imperial) R.string.workouts_value_ft else R.string.workouts_value_m, count(Units.elevation(metres, system)))
    // Stair climbing counts height indoors too.
    val climbs = Sports.of(w).outdoor || w.floors != null
    return order.mapNotNull { stat ->
        when (stat) {
            Stat.PACE -> w.shownPace()?.let { stringResource(R.string.h_pace) to paceWithUnit(it, system) }
            Stat.CADENCE -> w.avgCadence?.takeIf { it > 0 }?.let {
                stringResource(R.string.h_cadence) to stringResource(if (Sports.cycling(w)) R.string.workouts_value_rpm else R.string.workouts_value_spm, it)
            }
            Stat.ASCENT -> w.ascentM?.takeIf { it > 0 && climbs }?.let { stringResource(R.string.h_ascent) to height(it) }
            Stat.DESCENT -> w.descentM?.takeIf { it > 0 && climbs }?.let { stringResource(R.string.workouts_descent) to height(it) }
            Stat.FLOORS -> w.floors?.let { stringResource(R.string.workouts_floors) to count(it) }
            Stat.AVG_POWER -> w.avgPower?.let { stringResource(R.string.workouts_avg_power) to stringResource(R.string.workouts_value_watts, it) }
            Stat.MAX_POWER -> w.maxPower?.let { stringResource(R.string.workouts_max_power) to stringResource(R.string.workouts_value_watts, it) }
            Stat.STEPS -> w.steps?.takeIf { it > 0 }?.let { stringResource(R.string.h_steps) to count(it) }
            Stat.STRIDE -> {
                val d = w.shownDistance()
                val s = w.steps
                if (d != null && s != null && s > 0 && Sports.of(w).pace) {
                    stringResource(R.string.workouts_stride) to stringResource(
                        if (imperial) R.string.workouts_value_ft else R.string.workouts_value_m,
                        Units.formatStride(d.toDouble() / s, system, uiLocale()),
                    )
                } else {
                    null
                }
            }
            Stat.EFFECT -> w.effect?.takeIf { it > 0 }?.let { stringResource(R.string.h_effect) to oneDecimal(it) }
            Stat.LOAD -> w.load?.takeIf { it > 0 }?.let { stringResource(R.string.h_load) to count(it) }
        }
    }
}

// ---------------------------------------------------------------- Charts

/**
 * Heart rate over the workout: an area under a line, scaled to the workout's own range. With
 * [zoneThresholds] (the bpm where each zone above the lowest starts) the line takes [zoneColors]
 * by zone. Touch it for the heart rate at a moment, timed from [workoutStart] (unix seconds; the
 * first reading if not given). Readings more than [maxGapS] apart aren't joined. [spanS] is how many
 * seconds the chart is wide, for one that may end before its right edge.
 */
@Composable
internal fun HeartChart(
    points: List<Pair<Long, Int>>,
    line: Color,
    fill: Color,
    height: Dp,
    description: String,
    modifier: Modifier = Modifier,
    zoneThresholds: List<Int>? = null,
    zoneColors: List<Color>? = null,
    workoutStart: Long? = null,
    maxGapS: Long? = null,
    spanS: Long? = null,
) {
    val data = remember(points) { downsample(points, 120) }
    val start = data.firstOrNull()?.first ?: 0L
    val zero = workoutStart ?: start
    val length = (spanS ?: ((data.lastOrNull()?.first ?: 0L) - start)).coerceAtLeast(1L)
    ChartScrub(
        slots = if (data.size < 2) 0 else data.size,
        // Time into the workout and the heart rate there.
        tip = { i ->
            data.getOrNull(i)?.let { (t, v) ->
                stringResource(R.string.workouts_value_level, clock((t - zero).coerceAtLeast(0).toInt()), stringResource(R.string.workouts_value_bpm, v.roundToInt()))
            }
        },
        modifier = modifier,
        center = { i -> data.getOrNull(i)?.let { (it.first - start) / length.toFloat() } ?: 0f },
        guide = line.copy(alpha = 0.5f),
    ) { picked ->
        Canvas(Modifier.fillMaxWidth().height(height).semantics { contentDescription = description }) {
            if (data.size < 2) return@Canvas
            val x0 = data.first().first
            val x1 = x0 + length
            val min = data.minOf { it.second }.toFloat()
            val max = data.maxOf { it.second }.toFloat()
            val span = (max - min).coerceAtLeast(10f)
            val lo = min - span * 0.15f
            val hi = max + span * 0.1f
            val stroke = 2.5.dp.toPx()
            fun x(t: Long) = size.width * (t - x0) / (x1 - x0).toFloat()
            fun y(v: Float) = stroke / 2 + (size.height - stroke) * (1 - (v - lo) / (hi - lo))
            val linePath = Path()
            val area = Path()
            val alone = mutableListOf<Offset>()
            var from = 0
            for (i in data.indices) {
                if (i < data.lastIndex && (maxGapS == null || data[i + 1].first - data[i].first <= maxGapS)) continue
                val run = data.subList(from, i + 1).map { (t, v) -> Offset(x(t), y(v)) }
                from = i + 1
                if (run.size == 1) alone += run.first()
                run.forEachIndexed { j, p -> if (j == 0) linePath.moveTo(p.x, p.y) else linePath.lineTo(p.x, p.y) }
                area.moveTo(run.first().x, size.height)
                run.forEach { area.lineTo(it.x, it.y) }
                area.lineTo(run.last().x, size.height)
                area.close()
            }
            drawPath(area, fill)
            val brush = if (zoneThresholds != null && zoneColors != null && zoneColors.size == zoneThresholds.size + 1) {
                // Hard colour bands: each threshold's y, top to bottom, ends one colour and starts the next.
                val stops = mutableListOf<Pair<Float, Color>>()
                stops += 0f to zoneColors.last()
                for (i in zoneThresholds.indices.reversed()) {
                    val f = (y(zoneThresholds[i].toFloat()) / size.height).coerceIn(0f, 1f)
                    stops += f to zoneColors[i + 1]
                    stops += f to zoneColors[i]
                }
                stops += 1f to zoneColors.first()
                Brush.verticalGradient(*stops.toTypedArray(), startY = 0f, endY = size.height)
            } else {
                SolidColor(line)
            }
            drawPath(linePath, brush, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
            alone.forEach { drawCircle(line, stroke, it) }
            data.getOrNull(picked ?: -1)?.let { (t, v) -> drawCircle(line, 4.dp.toPx(), Offset(x(t), y(v))) }
        }
    }
}

/** Averages [points] into at most [n] time buckets. */
private fun downsample(points: List<Pair<Long, Int>>, n: Int): List<Pair<Long, Float>> {
    if (points.size <= n) return points.map { it.first to it.second.toFloat() }
    val x0 = points.first().first
    val span = (points.last().first - x0).coerceAtLeast(1)
    return points.groupBy { ((it.first - x0) * (n - 1) / span).toInt() }
        .toSortedMap()
        .map { (_, bucket) -> bucket.map { it.first }.average().toLong() to bucket.map { it.second }.average().toFloat() }
}

/**
 * The route as a line with start and end dots, fitted into the box with equal scale on both axes.
 * [grid] draws the detail screen's faint 4×3 grid behind it.
 */
@Composable
internal fun RouteDrawing(
    points: List<HealthStore.Point>,
    line: Color,
    startDot: Color,
    endDot: Color,
    stroke: Dp,
    dot: Dp,
    inset: Dp,
    description: String,
    modifier: Modifier = Modifier,
    grid: Color? = null,
) {
    val route = remember(points) { thin(points, 600) }
    Canvas(modifier.semantics { contentDescription = description }) {
        if (grid != null) {
            val g = 1.dp.toPx()
            for (i in 1..4) drawLine(grid, Offset(size.width * i / 5, 0f), Offset(size.width * i / 5, size.height), g)
            for (i in 1..3) drawLine(grid, Offset(0f, size.height * i / 4), Offset(size.width, size.height * i / 4), g)
        }
        if (route.size < 2) return@Canvas
        val midLat = Math.toRadians(route.map { it.lat }.average())
        val xs = route.map { it.lon * cos(midLat) }
        val ys = route.map { it.lat }
        val minX = xs.min()
        val minY = ys.min()
        val w = (xs.max() - minX).coerceAtLeast(1e-6)
        val h = (ys.max() - minY).coerceAtLeast(1e-6)
        val pad = inset.toPx()
        val scale = minOf((size.width - 2 * pad) / w, (size.height - 2 * pad) / h)
        val ox = (size.width - w * scale) / 2
        val oy = (size.height - h * scale) / 2
        fun p(i: Int) = Offset((ox + (xs[i] - minX) * scale).toFloat(), (size.height - oy - (ys[i] - minY) * scale).toFloat())
        val path = Path().apply {
            moveTo(p(0).x, p(0).y)
            for (i in 1 until route.size) lineTo(p(i).x, p(i).y)
        }
        drawPath(path, line, style = Stroke(width = stroke.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawCircle(startDot, dot.toPx(), p(0))
        drawCircle(endDot, dot.toPx(), p(route.lastIndex))
    }
}

private fun thin(points: List<HealthStore.Point>, n: Int): List<HealthStore.Point> {
    if (points.size <= n) return points
    val step = points.size / n.toDouble()
    return (0 until n).map { points[(it * step).toInt()] } + points.last()
}
