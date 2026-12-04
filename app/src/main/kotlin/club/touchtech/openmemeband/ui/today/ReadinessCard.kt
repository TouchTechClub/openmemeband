package club.touchtech.openmemeband.ui.today

import androidx.annotation.StringRes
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.ReadinessDay
import club.touchtech.openmemeband.protocol.activity.FitnessFatigue
import club.touchtech.openmemeband.protocol.activity.NightlyHrv
import club.touchtech.openmemeband.protocol.activity.Readiness
import club.touchtech.openmemeband.ui.components.InfoButton
import club.touchtech.openmemeband.ui.components.InfoChip
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.theme.OmbType
import club.touchtech.openmemeband.ui.trends.MetricInfo
import club.touchtech.openmemeband.ui.trends.MetricInfoDialog
import kotlin.math.roundToInt

/**
 * The morning's readiness: score, level, the reason it isn't higher, and a chip per input (rose when
 * that input is low). Until the HRV baseline is there, a line saying how far it has got. The caller
 * hides it when there's no HRV at all ([ReadinessDay.hasHrv]).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReadinessCard(r: ReadinessDay) {
    val c = Omb.colors
    val score = r.score
    val title = stringResource(R.string.readiness_title)
    var showInfo by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.tile).background(c.surfaceContainer).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(painterResource(R.drawable.ic_self_improvement), null, Modifier.size(18.dp), tint = c.primary)
                    Text(title, style = Omb.text.tileLabel, color = c.text)
                }
                if (score != null) Text(score.value.toString(), style = OmbType.figureXL, color = c.text)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (score != null) ReadinessLevelChip(score.level)
                InfoButton(stringResource(R.string.info_about, title), c.textSecondary, onClick = { showInfo = true })
            }
        }
        if (score == null) {
            val text = if (r.hrvBaseline == null) {
                // Last night counts towards the baseline the next score is measured against.
                val nights = r.hrvNights + if (r.hrvMs != null) 1 else 0
                pluralStringResource(R.plurals.readiness_pending, nights, nights, NightlyHrv.MIN_BASELINE_NIGHTS)
            } else {
                stringResource(R.string.readiness_no_hrv)
            }
            Text(text, style = Omb.text.body, color = c.textSecondary)
        } else {
            Text(readinessReason(score.reason), style = Omb.text.body, color = c.text)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                score.parts.forEach { part ->
                    val text = chipText(r, part.factor)
                    val low = part.score < Readiness.LOW_PART
                    if (text != null) InfoChip(text, container = if (low) c.sunContainer else c.surface, content = if (low) c.onSunContainer else c.text)
                }
            }
        }
    }
    if (showInfo) MetricInfoDialog(MetricInfo.READINESS) { showInfo = false }
}

@Composable
private fun chipText(r: ReadinessDay, factor: Readiness.Factor): String? = when (factor) {
    Readiness.Factor.HRV -> {
        val hrv = r.hrvMs
        val base = r.hrvBaseline
        if (hrv != null && base != null) stringResource(R.string.readiness_chip_hrv, hrv.roundToInt(), base.typical.roundToInt()) else null
    }
    Readiness.Factor.SLEEP -> r.sleepScore?.let { stringResource(R.string.readiness_chip_sleep, it) }
    Readiness.Factor.RESTING_HR -> {
        val rhr = r.restingHr
        val base = r.restingBaseline
        if (rhr != null && base != null) stringResource(R.string.readiness_chip_resting_hr, rhr, base.mean.roundToInt()) else null
    }
    Readiness.Factor.LOAD -> r.formZone?.let { stringResource(R.string.readiness_chip_form, stringResource(formZoneLabel(it))) }
        ?: r.recoveryHours?.let { stringResource(R.string.readiness_chip_recovery, it.roundToInt()) }
}

@StringRes
private fun formZoneLabel(zone: FitnessFatigue.Zone): Int = when (zone) {
    FitnessFatigue.Zone.FRESH_DETRAINING -> R.string.trends_form_very_fresh
    FitnessFatigue.Zone.FRESH -> R.string.trends_form_fresh
    FitnessFatigue.Zone.NEUTRAL -> R.string.trends_form_neutral
    FitnessFatigue.Zone.BUILDING -> R.string.trends_form_building
    FitnessFatigue.Zone.OVERREACHING -> R.string.trends_form_overreaching
}

/** The one-line reason: what pulled the score down most, or that nothing did. */
@Composable
internal fun readinessReason(reason: Readiness.Factor?): String = stringResource(
    when (reason) {
        Readiness.Factor.HRV -> R.string.readiness_reason_hrv
        Readiness.Factor.SLEEP -> R.string.readiness_reason_sleep
        Readiness.Factor.RESTING_HR -> R.string.readiness_reason_resting_hr
        Readiness.Factor.LOAD -> R.string.readiness_reason_load
        null -> R.string.readiness_reason_none
    },
)

/** A level's colour for charts: primary when high, faded when typical, warm neutral when lower. */
@Composable
internal fun readinessColor(level: Readiness.Level): Color {
    val c = Omb.colors
    return when (level) {
        Readiness.Level.READY -> c.primary
        Readiness.Level.STEADY -> c.primary.copy(alpha = 0.55f)
        Readiness.Level.TAKE_IT_EASY -> c.onSunContainer.copy(alpha = 0.7f)
    }
}

/** "High" / "Typical" / "Lower" as a calm pill, in mint, primary or sun. */
@Composable
internal fun ReadinessLevelChip(level: Readiness.Level) {
    val c = Omb.colors
    val (label, container, content) = when (level) {
        Readiness.Level.READY -> Triple(R.string.readiness_ready, c.mintContainer, c.onMintContainer)
        Readiness.Level.STEADY -> Triple(R.string.readiness_steady, c.primaryContainer, c.onPrimaryContainer)
        Readiness.Level.TAKE_IT_EASY -> Triple(R.string.readiness_take_it_easy, c.sunContainer, c.onSunContainer)
    }
    Box(Modifier.height(28.dp).clip(CircleShape).background(container).padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
        Text(stringResource(label), style = Omb.text.meta.copy(fontWeight = FontWeight.ExtraBold), color = content, maxLines = 1)
    }
}
