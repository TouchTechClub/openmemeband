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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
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
        VitalsHeading()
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

/** A week's or month's average vitals, in the same group as a night's but without the scale. */
@Composable
internal fun PeriodVitals(avgHr: Int?, avgSpo2: Int?, bandHrv: Int?, rmssd: Int?, onInfo: (MetricInfo) -> Unit) {
    val hasTiles = avgHr != null || avgSpo2 != null
    val hasHrv = bandHrv != null || rmssd != null
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        VitalsHeading()
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (hasTiles) VitalTiles(avgHr, avgSpo2, last = !hasHrv)
            if (hasHrv) {
                Column(
                    Modifier.fillMaxWidth()
                        .clip(if (hasTiles) corners(8.dp, 8.dp, 28.dp, 28.dp) else corners(28.dp, 28.dp, 28.dp, 28.dp))
                        .background(Omb.colors.surfaceContainer)
                        .padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 16.dp),
                ) {
                    if (bandHrv != null) {
                        HrvRow(stringResource(R.string.sleep_band_hrv), null, bandHrv, { onInfo(MetricInfo.BAND_HRV) }, lead = true)
                        if (rmssd != null) RmssdRow(HrvReading(rmssd, null, null, null)) { onInfo(MetricInfo.HRV) }
                    } else if (rmssd != null) {
                        HrvRow(
                            title = stringResource(R.string.sleep_hrv),
                            source = stringResource(R.string.sleep_hrv_app_source),
                            value = rmssd,
                            onInfo = { onInfo(MetricInfo.HRV) },
                            lead = true,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VitalsHeading() {
    Text(
        stringResource(R.string.sleep_overnight_vitals),
        style = Omb.text.sheetTitle.copy(fontSize = 20.sp, letterSpacing = (-0.45).sp),
        color = Omb.colors.text,
        modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 4.dp).semantics { heading() },
    )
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
    val value = rmssd.value ?: return
    CardDivider()
    HrvRow(
        title = stringResource(R.string.sleep_hrv_rmssd),
        source = rmssd.baseline?.let { stringResource(R.string.sleep_hrv_app_estimate_usual, it.first, it.last) }
            ?: stringResource(R.string.sleep_hrv_app_estimate),
        value = value,
        onInfo = onInfo,
    )
}

/** One HRV figure on a line, with where it comes from under its name. */
@Composable
private fun HrvRow(title: String, source: String?, value: Int, onInfo: () -> Unit, lead: Boolean = false) {
    val c = Omb.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (lead) Icon(painterResource(R.drawable.ic_monitor_heart), null, Modifier.size(22.dp), tint = c.primary)
        Column(Modifier.weight(1f)) {
            Text(title, style = if (lead) Omb.text.cardTitle else Omb.text.chip, color = c.text)
            if (source != null) Text(source, style = Omb.text.meta, color = c.textSecondary)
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
        // Without the night's low and high, a faint line gives the zone something to sit on.
        if (scale.range == null) scaleBar(0f, 1f, 4.dp, 2.dp, track)
        scale.baseline?.let { scaleBar(it.start, it.end, 16.dp, 6.dp, zone) }
        scale.range?.let { scaleBar(it.start, it.end, 4.dp, 2.dp, line) }
        scale.marker?.let { scaleMarker(it, marker, halo) }
    }
    ScaleKeys(
        buildList {
            if (scale.range != null && reading.range != null) {
                add(ScaleKey(scale.range.start, 0f, digits(reading.range.first), stringResource(R.string.sleep_hrv_night_low)))
            }
            if (scale.baseline != null && reading.baseline != null) {
                val span = stringResource(R.string.sleep_hrv_span, reading.baseline.first, reading.baseline.last)
                add(ScaleKey((scale.baseline.start + scale.baseline.end) / 2, 0.5f, span, stringResource(R.string.sleep_hrv_your_usual)))
            }
            if (scale.range != null && reading.range != null) {
                add(ScaleKey(scale.range.end, 1f, digits(reading.range.last), stringResource(R.string.sleep_hrv_night_high)))
            }
        },
    )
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
