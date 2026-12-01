package club.touchtech.openmemeband.ui.trends

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.FitnessFatigue
import club.touchtech.openmemeband.protocol.activity.NightlyHrv
import club.touchtech.openmemeband.protocol.activity.Readiness
import club.touchtech.openmemeband.protocol.activity.Training
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.corners
import club.touchtech.openmemeband.ui.health.TrendRange
import club.touchtech.openmemeband.ui.health.Trends
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.ReadinessLevelChip
import club.touchtech.openmemeband.ui.today.readinessColor
import club.touchtech.openmemeband.ui.today.readinessReason
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

// ------------------------------------------------------------------ Labels (also used by the workout screen)

/** The band's training-load level: 1 low, 2 optimal, 3 high, 4 very high. */
@StringRes
internal fun loadLevelLabel(level: Int?): Int? = when (level) {
    1 -> R.string.trends_load_low
    2 -> R.string.trends_load_optimal
    3 -> R.string.trends_load_high
    4 -> R.string.trends_load_very_high
    else -> null
}

/** Training-effect level 1–6. */
@StringRes
internal fun effectLevelLabel(level: Int?): Int? = when (level) {
    1 -> R.string.workouts_te_none
    2 -> R.string.workouts_te_minor
    3 -> R.string.workouts_te_maintaining
    4 -> R.string.workouts_te_improving
    5 -> R.string.workouts_te_highly_improving
    6 -> R.string.workouts_te_overreaching
    else -> null
}

@StringRes
private fun Training.Vo2Rating.label(): Int = when (this) {
    Training.Vo2Rating.POOR -> R.string.trends_vo2_poor
    Training.Vo2Rating.FAIR -> R.string.trends_vo2_fair
    Training.Vo2Rating.GOOD -> R.string.trends_vo2_good
    Training.Vo2Rating.EXCELLENT -> R.string.trends_vo2_excellent
    Training.Vo2Rating.SUPERIOR -> R.string.trends_vo2_superior
}

// ------------------------------------------------------------------ Section

/**
 * The Training section: load, form, Vitality, overnight HRV, recovery and VO₂ max side by side,
 * then readiness last. Each card hides without data.
 */
internal fun LazyListScope.trainingSection(t: Trends, training: TrainingPage) {
    if (training.isEmpty) return
    item(key = "training_title") { SectionTitle(stringResource(R.string.trends_training)) }
    training.load?.let { load -> item(key = "training_load") { LoadCard(t, training.loadDays, load) } }
    training.fitness?.let { f -> item(key = "training_fitness") { FitnessCard(f) } }
    training.vitality?.let { v -> item(key = "training_vitality") { VitalityCard(t, training.vitalityDays, v) } }
    training.hrv?.let { h -> item(key = "training_hrv") { HrvCard(t, h) } }
    val recovery = training.recovery
    val vo2 = training.vo2
    if (recovery != null || vo2 != null) {
        item(key = "training_row") {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (recovery != null) RecoveryTile(recovery, Modifier.weight(1f))
                if (vo2 != null) Vo2Tile(vo2, Modifier.weight(1f))
            }
        }
    }
    training.readiness?.let { r -> item(key = "training_readiness") { ReadinessTrendCard(t, r) } }
}

// ------------------------------------------------------------------ Cards

@Composable
private fun Card(container: Color, modifier: Modifier = Modifier, shape: androidx.compose.ui.graphics.Shape = OmbShapes.tile, content: @Composable () -> Unit) {
    Column(
        modifier.fillMaxWidth().clip(shape).background(container).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) { content() }
}

@Composable
private fun Meta(text: String, color: Color, end: Boolean = false) {
    Text(text, style = Omb.text.meta, color = color, textAlign = if (end) TextAlign.End else TextAlign.Start)
}

@Composable
private fun LevelChip(text: String, container: Color, content: Color) {
    Box(Modifier.height(28.dp).clip(CircleShape).background(container).padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
        Text(text, style = Omb.text.meta.copy(fontWeight = FontWeight.ExtraBold), color = content, maxLines = 1)
    }
}

/** "Today" (or "today" mid-sentence) or the day's name: a weekday within the week, else a date. */
@Composable
private fun dayWord(date: LocalDate, locale: Locale, lower: Boolean = false): String = when {
    date == LocalDate.now() -> stringResource(if (lower) R.string.trends_today_lower else R.string.trends_today)
    date.isAfter(LocalDate.now().minusDays(7)) -> date.dayOfWeek.getDisplayName(TextStyle.FULL, locale)
    else -> DateTimeFormatter.ofPattern("d MMM", locale).format(date)
}

@Composable
private fun ReadinessTrendCard(t: Trends, r: ReadinessSnapshot) {
    val c = Omb.colors
    val locale = uiLocale()
    val week = t.range == TrendRange.WEEK
    val score = r.latest.score ?: return
    Card(c.surfaceContainer, shape = corners(32.dp, 64.dp, 32.dp, 32.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                TileTitle(R.drawable.ic_self_improvement, stringResource(R.string.readiness_title), iconTint = c.primary, labelColor = c.text)
                Text(score.value.toString(), style = tileFigure, color = c.text)
            }
            ReadinessLevelChip(score.level)
        }
        val colors = Readiness.Level.entries.associateWith { readinessColor(it) }
        if (r.days.count { it != null } > 1) {
            DayBars(
                values = r.days,
                height = 48.dp,
                gap = if (week) 6.dp else 2.dp,
                corner = if (week) 6.dp else 2.dp,
                scale = { it / 100f },
                color = { colors.getValue(Readiness.level(it)) },
                stub = c.primary.copy(alpha = 0.15f),
            )
        }
        Meta(dayWord(r.latest.date, locale) + (r.weekAvg?.let { " · " + stringResource(R.string.trends_readiness_week, it) } ?: ""), c.textSecondary)
        Meta(readinessReason(score.reason), c.text)
        Meta(stringResource(R.string.trends_readiness_note), c.textSecondary)
    }
}

@Composable
private fun LoadCard(t: Trends, days: List<Int?>, load: LoadSnapshot) {
    val c = Omb.colors
    val locale = uiLocale()
    val week = t.range == TrendRange.WEEK
    val max = (days.filterNotNull().maxOrNull() ?: 0).coerceAtLeast(1).toFloat()
    Card(c.surfaceContainer) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                TileTitle(R.drawable.ic_fitness_center, stringResource(R.string.trends_load_title), iconTint = c.primary, labelColor = c.text)
                Text(load.week?.toString() ?: stringResource(R.string.trends_none), style = tileFigure, color = c.text)
            }
            loadLevelLabel(load.level)?.let { LevelChip(stringResource(it), c.primaryContainer, c.onPrimaryContainer) }
        }
        if (days.any { it != null }) {
            DayBars(
                values = days,
                height = 48.dp,
                gap = if (week) 6.dp else 2.dp,
                corner = if (week) 6.dp else 2.dp,
                scale = { it / max },
                color = { c.primary },
                stub = c.primary.copy(alpha = 0.15f),
            )
        }
        load.day?.let { Meta(stringResource(R.string.trends_load_day, dayWord(load.date, locale), it), c.textSecondary) }
    }
}

@Composable
private fun FitnessCard(f: FitnessSnapshot) {
    val c = Omb.colors
    val fatigueColor = c.onRoseContainer
    Card(c.surfaceContainer, shape = corners(32.dp, 32.dp, 64.dp, 32.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                TileTitle(R.drawable.ic_nav_trends, stringResource(R.string.trends_form_title), iconTint = c.primary, labelColor = c.text)
                Text(if (f.form > 0) "+${f.form}" else f.form.toString(), style = tileFigure, color = c.text)
            }
            f.zone?.let { z ->
                val (label, container, content) = when (z) {
                    FitnessFatigue.Zone.FRESH_DETRAINING -> Triple(R.string.trends_form_very_fresh, c.sunContainer, c.onSunContainer)
                    FitnessFatigue.Zone.FRESH -> Triple(R.string.trends_form_fresh, c.mintContainer, c.onMintContainer)
                    FitnessFatigue.Zone.NEUTRAL -> Triple(R.string.trends_form_neutral, c.primaryContainer, c.onPrimaryContainer)
                    FitnessFatigue.Zone.BUILDING -> Triple(R.string.trends_form_building, c.primaryContainer, c.onPrimaryContainer)
                    FitnessFatigue.Zone.OVERREACHING -> Triple(R.string.trends_form_overreaching, c.roseContainer, c.onRoseContainer)
                }
                LevelChip(stringResource(label), container, content)
            }
        }
        if (f.fitnessDays.count { it != null } > 1) {
            TwoLines(f.fitnessDays, f.fatigueDays, c.primary, fatigueColor, Modifier.fillMaxWidth().height(64.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Legend(c.primary, stringResource(R.string.trends_form_fitness, f.fitness))
            Legend(fatigueColor, stringResource(R.string.trends_form_fatigue, f.fatigue))
        }
        val zoneText = when (f.zone) {
            FitnessFatigue.Zone.FRESH_DETRAINING -> R.string.trends_form_very_fresh_about
            FitnessFatigue.Zone.FRESH -> R.string.trends_form_fresh_about
            FitnessFatigue.Zone.NEUTRAL -> R.string.trends_form_neutral_about
            FitnessFatigue.Zone.BUILDING -> R.string.trends_form_building_about
            FitnessFatigue.Zone.OVERREACHING -> R.string.trends_form_overreaching_about
            null -> null
        }
        if (zoneText != null) {
            Meta(stringResource(zoneText), c.textSecondary)
        } else {
            Meta(
                pluralStringResource(R.plurals.trends_form_pending, f.historyDays, f.historyDays, FitnessFatigue.SETTLED_DAYS),
                c.textSecondary,
            )
        }
        Meta(stringResource(R.string.trends_form_note), c.textSecondary)
    }
}

@Composable
private fun Legend(color: Color, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Text(text, style = Omb.text.meta, color = Omb.colors.text)
    }
}

/** Two lines on one scale from 0, through the days that have values. */
@Composable
private fun TwoLines(a: List<Float?>, b: List<Float?>, colorA: Color, colorB: Color, modifier: Modifier) {
    Canvas(modifier) {
        val hi = (a.filterNotNull() + b.filterNotNull()).maxOrNull()?.coerceAtLeast(1f) ?: return@Canvas
        val pad = 4.dp.toPx()
        fun x(i: Int) = if (a.size <= 1) size.width / 2 else size.width * i / (a.size - 1)
        fun y(v: Float) = pad + (size.height - 2 * pad) * (1f - v / hi)
        fun line(values: List<Float?>, color: Color) {
            val pts = values.withIndex().filter { it.value != null }
            if (pts.isEmpty()) return
            if (pts.size == 1) {
                drawCircle(color, radius = 3.dp.toPx(), center = Offset(x(pts[0].index), y(pts[0].value!!)))
                return
            }
            val path = Path()
            pts.forEachIndexed { k, p -> if (k == 0) path.moveTo(x(p.index), y(p.value!!)) else path.lineTo(x(p.index), y(p.value!!)) }
            drawPath(path, color, style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        line(b, colorB)
        line(a, colorA)
    }
}

@Composable
private fun VitalityCard(t: Trends, days: List<Int?>, v: VitalitySnapshot) {
    val c = Omb.colors
    val on = c.onMintContainer
    val locale = uiLocale()
    val week = t.range == TrendRange.WEEK
    // The band's goal is 100 over 7 days.
    val max = maxOf(100, days.filterNotNull().maxOrNull() ?: 0).toFloat()
    Card(c.mintContainer, shape = corners(32.dp, 32.dp, 64.dp, 32.dp)) {
        TileTitle(R.drawable.ic_bolt, stringResource(R.string.trends_vitality_title), on)
        Text(v.total?.toString() ?: stringResource(R.string.trends_none), style = tileFigure, color = on)
        if (days.any { it != null }) {
            DayBars(
                values = days,
                height = 48.dp,
                gap = if (week) 6.dp else 2.dp,
                corner = if (week) 6.dp else 2.dp,
                scale = { it / max },
                color = { if (it >= 100) on else on.copy(alpha = 0.55f) },
                stub = on.copy(alpha = 0.15f),
            )
        }
        v.today?.let { Meta(pluralStringResource(R.plurals.trends_vitality_day, it, dayWord(v.date, locale), it), on) }
        if (v.low != null || v.medium != null || v.high != null) {
            Meta(stringResource(R.string.trends_vitality_split, v.low ?: 0, v.medium ?: 0, v.high ?: 0), on)
        }
    }
}

@Composable
private fun HrvCard(t: Trends, h: HrvSnapshot) {
    val c = Omb.colors
    val locale = uiLocale()
    val week = t.range == TrendRange.WEEK
    val max = (h.days.filterNotNull().maxOrNull() ?: 0).coerceAtLeast(1).toFloat()
    Card(c.surfaceContainer, shape = corners(64.dp, 32.dp, 32.dp, 32.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                TileTitle(R.drawable.ic_monitor_heart, stringResource(R.string.trends_hrv_title), iconTint = c.primary, labelColor = c.text)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(h.last.toString(), style = tileFigure, color = c.text, modifier = Modifier.alignByBaseline())
                    Text(
                        stringResource(R.string.trends_hrv_unit),
                        style = Omb.text.meta.copy(fontWeight = FontWeight.Bold),
                        color = c.textSecondary,
                        modifier = Modifier.alignByBaseline(),
                    )
                }
            }
            when (h.position) {
                NightlyHrv.Position.WITHIN -> LevelChip(stringResource(R.string.trends_hrv_within), c.primaryContainer, c.onPrimaryContainer)
                NightlyHrv.Position.BELOW -> LevelChip(stringResource(R.string.trends_hrv_below), c.roseContainer, c.onRoseContainer)
                NightlyHrv.Position.ABOVE -> LevelChip(stringResource(R.string.trends_hrv_above), c.mintContainer, c.onMintContainer)
                null -> Unit
            }
        }
        if (h.days.count { it != null } > 1) {
            DayBars(
                values = h.days,
                height = 48.dp,
                gap = if (week) 6.dp else 2.dp,
                corner = if (week) 6.dp else 2.dp,
                scale = { it / max },
                color = { c.primary },
                stub = c.primary.copy(alpha = 0.15f),
            )
        }
        val night = if (h.date == LocalDate.now()) {
            stringResource(R.string.sleep_last_night)
        } else {
            stringResource(R.string.trends_hrv_night, dayWord(h.date.minusDays(1), locale))
        }
        Meta(night + (h.weekAvg?.let { " · " + stringResource(R.string.trends_hrv_week, it) } ?: ""), c.textSecondary)
        val b = h.baseline
        if (b != null) {
            Meta(stringResource(R.string.trends_hrv_range, Math.round(b.low).toInt(), Math.round(b.high).toInt()), c.textSecondary)
        } else {
            Meta(
                pluralStringResource(R.plurals.trends_hrv_range_pending, h.baselineNights, h.baselineNights, NightlyHrv.MIN_BASELINE_NIGHTS),
                c.textSecondary,
            )
        }
        Meta(stringResource(R.string.trends_hrv_note), c.textSecondary)
    }
}

@Composable
private fun RecoveryTile(r: RecoverySnapshot, modifier: Modifier) {
    val c = Omb.colors
    val on = c.onRoseContainer
    val locale = uiLocale()
    Column(
        modifier.fillMaxHeight().clip(corners(32.dp, 32.dp, 32.dp, 64.dp)).background(c.roseContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TileTitle(R.drawable.ic_battery_charging, stringResource(R.string.trends_recovery), on)
        Text(stringResource(R.string.trends_hours, r.hours), style = tileFigure, color = on)
        Spacer(Modifier.weight(1f))
        r.asOf?.let { at ->
            val date = Instant.ofEpochSecond(at).atZone(ZoneId.systemDefault()).toLocalDate()
            val text = if (date == LocalDate.now()) {
                stringResource(R.string.trends_as_of, clock(at, locale))
            } else {
                stringResource(R.string.trends_as_of_day, dayWord(date, locale), clock(at, locale))
            }
            Meta(text, on)
        }
    }
}

@Composable
private fun Vo2Tile(v: Vo2Snapshot, modifier: Modifier) {
    val c = Omb.colors
    val locale = uiLocale()
    Column(
        modifier.fillMaxHeight().clip(corners(32.dp, 64.dp, 32.dp, 32.dp)).background(c.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TileTitle(R.drawable.ic_monitor_heart, stringResource(R.string.trends_vo2), iconTint = c.primary, labelColor = c.text)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(v.value.toString(), style = tileFigure, color = c.text, modifier = Modifier.alignByBaseline())
            Text(
                stringResource(R.string.trends_vo2_unit),
                style = Omb.text.meta.copy(fontWeight = FontWeight.Bold),
                color = c.textSecondary,
                modifier = Modifier.alignByBaseline(),
            )
        }
        Spacer(Modifier.weight(1f))
        v.rating?.let { Meta(stringResource(R.string.trends_vo2_rating, stringResource(it.label())), c.text) }
        val date = Instant.ofEpochSecond(v.time).atZone(ZoneId.systemDefault()).toLocalDate()
        Meta(stringResource(R.string.trends_vo2_measured, dayWord(date, locale, lower = true)), c.textSecondary)
    }
}
