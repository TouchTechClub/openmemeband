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
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.HrvScale
import club.touchtech.openmemeband.health.ResolvedSleepDetails
import club.touchtech.openmemeband.health.SleepDetails
import club.touchtech.openmemeband.protocol.activity.NightlyHrv
import club.touchtech.openmemeband.ui.components.InfoButton
import club.touchtech.openmemeband.ui.components.corners
import club.touchtech.openmemeband.ui.theme.Omb
import kotlin.math.roundToInt

/** One night's HRV from either source, with what it can be compared against. */
private class HrvReading(
    val value: Int?,
    val baseline: IntRange?,
    val range: IntRange?,
    val position: NightlyHrv.Position?,
)

/** True when the night has anything for [OvernightVitals] to show. */
internal fun hasOvernightVitals(s: HealthStore.Sleep, details: ResolvedSleepDetails, rmssd: Double?): Boolean =
    s.avgHr != null || s.avgSpo2 != null || details.bandHrv != null || rmssd != null

/**
 * Heart rate, SpO₂ and HRV as one connected group. The band's own HRV leads when it sent one, with
 * the app's RMSSD as a row under it; otherwise RMSSD has the card to itself.
 */
@Composable
internal fun OvernightVitals(
    s: HealthStore.Sleep,
    details: ResolvedSleepDetails,
    rmssd: Double?,
    rmssdBaseline: NightlyHrv.Baseline?,
    rmssdPosition: NightlyHrv.Position?,
    onInfo: (MetricInfo) -> Unit,
) {
    val band = details.bandHrv?.let {
        HrvReading(
            value = it.value,
            baseline = if (it.baselineMin != null && it.baselineMax != null) it.baselineMin..it.baselineMax else null,
            range = if (it.min != null && it.max != null) it.min..it.max else null,
            position = it.position,
        )
    }
    val app = rmssd?.let {
        HrvReading(
            value = it.roundToInt(),
            baseline = rmssdBaseline?.let { b -> b.low.roundToInt()..b.high.roundToInt() },
            range = null,
            position = rmssdPosition,
        )
    }
    // A band baseline without a figure for the night says less than the app's own reading.
    val bandLeads = band != null && (band.value != null || app == null)
    val lead = if (bandLeads) band else app
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(R.string.sleep_overnight_vitals),
            style = Omb.text.sheetTitle.copy(fontSize = 20.sp, letterSpacing = (-0.45).sp),
            color = Omb.colors.text,
            modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 4.dp).semantics { heading() },
        )
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val hasTiles = s.avgHr != null || s.avgSpo2 != null
            if (hasTiles) VitalTiles(s.avgHr, s.avgSpo2, last = lead == null)
            if (lead != null) {
                HrvCard(
                    reading = lead,
                    fromBand = bandLeads,
                    rmssdRow = app.takeIf { bandLeads },
                    shape = if (hasTiles) corners(8.dp, 8.dp, 28.dp, 28.dp) else corners(28.dp, 28.dp, 28.dp, 28.dp),
                    onInfo = onInfo,
                )
            }
        }
    }
}

/** Average heart rate and SpO₂ side by side; either one alone takes the whole row. */
@Composable
private fun VitalTiles(avgHr: Int?, avgSpo2: Int?, last: Boolean) {
    val c = Omb.colors
    val bottom = if (last) 28.dp else 8.dp
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        avgHr?.let {
            val solo = avgSpo2 == null
            VitalTile(
                icon = R.drawable.ic_favorite,
                value = smallUnit(stringResource(R.string.sleep_bpm, it), digits(it)),
                label = stringResource(R.string.sleep_avg_hr),
                container = c.roseContainer,
                content = c.onRoseContainer,
                shape = corners(28.dp, if (solo) 28.dp else 8.dp, if (solo) bottom else 8.dp, bottom),
                end = false,
                modifier = Modifier.weight(1f),
            )
        }
        avgSpo2?.let {
            val solo = avgHr == null
            VitalTile(
                icon = R.drawable.ic_water_drop,
                value = smallUnit(stringResource(R.string.trends_percent, it), digits(it)),
                label = stringResource(R.string.sleep_avg_spo2),
                container = c.mintContainer,
                content = c.onMintContainer,
                shape = corners(if (solo) 28.dp else 8.dp, 28.dp, bottom, if (solo) bottom else 8.dp),
                end = !solo,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun VitalTile(
    icon: Int,
    value: AnnotatedString,
    label: String,
    container: Color,
    content: Color,
    shape: Shape,
    end: Boolean,
    modifier: Modifier,
) {
    Row(
        modifier.fillMaxHeight().clip(shape).background(container).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp, if (end) Alignment.End else Alignment.Start),
    ) {
        val iconView = @Composable { Icon(painterResource(icon), null, Modifier.size(22.dp), tint = content) }
        if (!end) iconView()
        Column(Modifier.weight(1f, fill = false), horizontalAlignment = if (end) Alignment.End else Alignment.Start) {
            Text(value, style = Omb.text.figureM.copy(fontSize = 25.sp, lineHeight = 27.sp, letterSpacing = (-0.5).sp), color = content)
            Text(label, style = Omb.text.meta, color = content)
        }
        if (end) iconView()
    }
}

@Composable
private fun HrvCard(reading: HrvReading, fromBand: Boolean, rmssdRow: HrvReading?, shape: Shape, onInfo: (MetricInfo) -> Unit) {
    val c = Omb.colors
    val title = stringResource(if (fromBand) R.string.sleep_band_hrv else R.string.sleep_hrv)
    val info = if (fromBand) MetricInfo.BAND_HRV else MetricInfo.HRV
    Column(Modifier.fillMaxWidth().clip(shape).background(c.surfaceContainer).padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(painterResource(R.drawable.ic_monitor_heart), null, Modifier.size(22.dp), tint = c.primary)
            Text(title, style = Omb.text.cardTitle, color = c.text, modifier = Modifier.weight(1f))
            InfoButton(stringResource(R.string.info_about, title), c.textSecondary, { onInfo(info) })
        }
        if (!fromBand) Text(stringResource(R.string.sleep_hrv_app_source), style = Omb.text.meta, color = c.textSecondary)
        if (reading.value != null) {
            Row(
                Modifier.fillMaxWidth().padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.Start),
            ) {
                Text(
                    smallUnit(stringResource(R.string.sleep_hrv_value, reading.value), digits(reading.value), 0.45f),
                    style = Omb.text.figureXL.copy(letterSpacing = (-1.4).sp),
                    color = c.text,
                    modifier = Modifier.weight(1f),
                )
                reading.position?.let { HrvPositionChip(it) }
            }
        }
        HrvScaleBar(reading)
        if (fromBand && reading.baseline == null) {
            Text(
                stringResource(R.string.sleep_band_hrv_no_baseline),
                style = Omb.text.rowSub,
                color = c.textSecondary,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        rmssdRow?.let { RmssdRow(it) { onInfo(MetricInfo.HRV) } }
    }
}

/** The app's RMSSD under the band's own figure: the two are worked out differently, so it stays a side note. */
@Composable
private fun RmssdRow(rmssd: HrvReading, onInfo: () -> Unit) {
    val c = Omb.colors
    val value = rmssd.value ?: return
    val title = stringResource(R.string.sleep_hrv_rmssd)
    Box(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 12.dp).height(1.dp).background(c.textSecondary.copy(alpha = 0.2f)))
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, style = Omb.text.chip, color = c.text)
            Text(
                rmssd.baseline?.let { stringResource(R.string.sleep_hrv_app_estimate_usual, it.first, it.last) }
                    ?: stringResource(R.string.sleep_hrv_app_estimate),
                style = Omb.text.meta,
                color = c.textSecondary,
            )
        }
        Text(
            smallUnit(stringResource(R.string.sleep_hrv_value, value), digits(value)),
            style = Omb.text.figureM.copy(fontSize = 23.sp),
            color = c.text,
            maxLines = 1,
        )
        InfoButton(stringResource(R.string.info_about, title), c.textSecondary, onInfo)
    }
}

@Composable
private fun HrvPositionChip(position: NightlyHrv.Position) {
    val c = Omb.colors
    val (label, container, content) = when (position) {
        NightlyHrv.Position.WITHIN -> Triple(R.string.trends_hrv_within, c.mintContainer, c.onMintContainer)
        NightlyHrv.Position.BELOW -> Triple(R.string.trends_hrv_below, c.sunContainer, c.onSunContainer)
        NightlyHrv.Position.ABOVE -> Triple(R.string.trends_hrv_above, c.mintContainer, c.onMintContainer)
    }
    Box(Modifier.clip(CircleShape).background(container).padding(horizontal = 11.dp, vertical = 5.dp), contentAlignment = Alignment.Center) {
        Text(stringResource(label), style = Omb.text.meta.copy(fontSize = 13.sp), color = content, maxLines = 1)
    }
}

/** The night's figure as a marker over the usual range (wide zone) and the night's low to high (thin line). */
@Composable
private fun HrvScaleBar(reading: HrvReading) {
    val scale = remember(reading.value, reading.baseline, reading.range) {
        SleepDetails.hrvScale(reading.value, reading.baseline, reading.range)
    } ?: return
    val c = Omb.colors
    val zone = c.primary.copy(alpha = if (c.isDark) 0.3f else 0.24f)
    val line = c.textSecondary.copy(alpha = if (c.isDark) 0.6f else 0.5f)
    val track = c.textSecondary.copy(alpha = 0.18f)
    val halo = c.surfaceContainer
    val marker = when (reading.position) {
        NightlyHrv.Position.BELOW -> c.onSunContainer
        NightlyHrv.Position.ABOVE -> c.onMintContainer
        else -> c.primary
    }
    Canvas(Modifier.fillMaxWidth().padding(top = 10.dp).height(22.dp)) {
        fun bar(span: HrvScale.Span, thickness: Float, radius: Float, color: Color) {
            val w = maxOf(size.width * (span.end - span.start), thickness)
            val x = (size.width * span.start).coerceAtMost(size.width - w)
            drawRoundRect(color, Offset(x, (size.height - thickness) / 2), Size(w, thickness), CornerRadius(radius))
        }
        // Without the night's low and high, a faint line gives the zone something to sit on.
        if (scale.range == null) bar(HrvScale.Span(0f, 1f), 4.dp.toPx(), 2.dp.toPx(), track)
        scale.baseline?.let { bar(it, 16.dp.toPx(), 6.dp.toPx(), zone) }
        scale.range?.let { bar(it, 4.dp.toPx(), 2.dp.toPx(), line) }
        scale.marker?.let {
            val w = 5.dp.toPx()
            val gap = 3.dp.toPx()
            val x = (size.width * it - w / 2).coerceIn(0f, size.width - w)
            drawRect(halo, Offset(x - gap, 0f), Size(w + 2 * gap, size.height))
            drawRoundRect(marker, Offset(x, 0f), Size(w, size.height), CornerRadius(w / 2))
        }
    }
    HrvScaleKeys(
        buildList {
            if (scale.range != null && reading.range != null) {
                add(HrvKey(scale.range.start, 0f, digits(reading.range.first), stringResource(R.string.sleep_hrv_night_low)))
            }
            if (scale.baseline != null && reading.baseline != null) {
                val span = stringResource(R.string.sleep_hrv_span, reading.baseline.first, reading.baseline.last)
                add(HrvKey((scale.baseline.start + scale.baseline.end) / 2, 0.5f, span, stringResource(R.string.sleep_hrv_your_usual)))
            }
            if (scale.range != null && reading.range != null) {
                add(HrvKey(scale.range.end, 1f, digits(reading.range.last), stringResource(R.string.sleep_hrv_night_high)))
            }
        },
    )
}

/** A label under the scale: [at] is what it names, 0..1, and [anchor] the part of the label that sits there. */
private class HrvKey(val at: Float, val anchor: Float, val figure: String, val label: String)

/** Each key under what it names, moved only as far as needed to stay on the card and off the others. */
@Composable
private fun HrvScaleKeys(keys: List<HrvKey>) {
    val c = Omb.colors
    Layout(
        modifier = Modifier.fillMaxWidth().padding(top = 5.dp),
        content = {
            keys.forEach {
                Column(Modifier.semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(it.figure, style = Omb.text.figureS.copy(fontSize = 16.sp), color = c.text, maxLines = 1, softWrap = false)
                    Text(it.label, style = Omb.text.meta, color = c.textSecondary, maxLines = 1, softWrap = false)
                }
            }
        },
    ) { measurables, constraints ->
        val placeables = measurables.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
        val width = constraints.maxWidth
        val gap = 10.dp.roundToPx()
        val rowHeight = placeables.maxOfOrNull { it.height } ?: 0
        val fits = placeables.sumOf { it.width } + gap * (placeables.size - 1) <= width
        val xs = IntArray(placeables.size) { i ->
            val w = placeables[i].width
            (keys[i].at * width - w * keys[i].anchor).roundToInt().coerceIn(0, (width - w).coerceAtLeast(0))
        }
        if (fits) {
            for (i in 1 until xs.size) xs[i] = maxOf(xs[i], xs[i - 1] + placeables[i - 1].width + gap)
            var right = width
            for (i in xs.indices.reversed()) {
                xs[i] = minOf(xs[i], right - placeables[i].width)
                right = xs[i] - gap
            }
        }
        // With very large text they no longer fit side by side, so each gets its own line.
        layout(width, if (fits) rowHeight else placeables.sumOf { it.height }) {
            var y = 0
            placeables.forEachIndexed { i, p ->
                p.place(xs[i], y)
                if (!fits) y += p.height
            }
        }
    }
}

/** [value] as the app's string resources write it, so it can be found again inside one. */
@Composable
private fun digits(value: Int): String = "%d".format(uiLocale(), value)

/** [full] with everything but [number] made smaller, whichever side a language puts the unit on. */
private fun smallUnit(full: String, number: String, scale: Float = 0.64f): AnnotatedString = buildAnnotatedString {
    append(full)
    val at = full.indexOf(number)
    if (at < 0) return@buildAnnotatedString
    val unit = SpanStyle(fontSize = scale.em)
    if (at > 0) addStyle(unit, 0, at)
    if (at + number.length < full.length) addStyle(unit, at + number.length, full.length)
}
