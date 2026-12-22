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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.FitnessStateSnapshot
import club.touchtech.openmemeband.protocol.activity.FitnessFatigue
import club.touchtech.openmemeband.protocol.activity.FitnessState
import club.touchtech.openmemeband.protocol.activity.NightlyHrv
import club.touchtech.openmemeband.protocol.activity.Readiness
import club.touchtech.openmemeband.protocol.activity.Training
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.InfoButton
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.chartCard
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
import kotlin.math.roundToInt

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
 * The Training section: load, fitness state, form, Vitality, overnight HRV, recovery and VO₂ max
 * side by side, then readiness last. Full-width cards use uniform tile corners (no bento radii);
 * each card offers an info button explaining what the metric is and how to look at it.
 */
internal fun LazyListScope.trainingSection(t: Trends, training: TrainingPage, onInfo: (MetricInfo) -> Unit) {
    if (training.isEmpty) return
    item(key = "training_title") { SectionTitle(stringResource(R.string.trends_training)) }
    training.load?.let { load -> item(key = "training_load") { LoadCard(t, training.loadDays, load) { onInfo(MetricInfo.LOAD) } } }
    training.fitnessState?.let { fs -> item(key = "training_fitness_state") { FitnessStateCard(fs) { onInfo(MetricInfo.FITNESS_STATE) } } }
    training.fitness?.let { f -> item(key = "training_fitness") { FitnessCard(t, f) { onInfo(MetricInfo.FORM) } } }
    training.vitality?.let { v -> item(key = "training_vitality") { VitalityCard(t, training.vitalityDays, v) { onInfo(MetricInfo.VITALITY) } } }
    training.hrv?.let { h -> item(key = "training_hrv") { HrvCard(t, h) { onInfo(MetricInfo.HRV) } } }
    val recovery = training.recovery
    val vo2 = training.vo2
    if (recovery != null || vo2 != null) {
        item(key = "training_row") {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (recovery != null) RecoveryTile(recovery, Modifier.weight(1f)) { onInfo(MetricInfo.RECOVERY) }
                if (vo2 != null) Vo2Tile(vo2, Modifier.weight(1f)) { onInfo(MetricInfo.VO2) }
            }
        }
    }
    training.readiness?.let { r -> item(key = "training_readiness") { ReadinessTrendCard(t, r) { onInfo(MetricInfo.READINESS) } } }
}

// ------------------------------------------------------------------ Cards

@Composable
private fun Card(container: Color, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(
        modifier.fillMaxWidth().chartCard(OmbShapes.tile).clip(OmbShapes.tile).background(container).padding(18.dp),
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
private fun ReadinessTrendCard(t: Trends, r: ReadinessSnapshot, onInfo: () -> Unit) {
    val c = Omb.colors
    val locale = uiLocale()
    val week = t.range == TrendRange.WEEK
    val score = r.latest.score ?: return
    val title = stringResource(R.string.readiness_title)
    Card(c.surfaceContainer) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                TileTitle(R.drawable.ic_self_improvement, title, iconTint = c.primary, labelColor = c.text)
                Text(score.value.toString(), style = tileFigure, color = c.text)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                ReadinessLevelChip(score.level)
                InfoButton(stringResource(R.string.info_about, title), c.textSecondary, onInfo)
            }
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
            ) { i -> dayTip(t, i, r.days.getOrNull(i)?.toString()) }
        }
        Meta(dayWord(r.latest.date, locale) + (r.weekAvg?.let { " · " + stringResource(R.string.trends_readiness_week, it) } ?: ""), c.textSecondary)
        Meta(readinessReason(score.reason), c.text)
        Meta(stringResource(R.string.trends_readiness_note), c.textSecondary)
    }
}

@Composable
private fun LoadCard(t: Trends, days: List<Int?>, load: LoadSnapshot, onInfo: () -> Unit) {
    val c = Omb.colors
    val locale = uiLocale()
    val week = t.range == TrendRange.WEEK
    val max = (days.filterNotNull().maxOrNull() ?: 0).coerceAtLeast(1).toFloat()
    val infoTitle = stringResource(R.string.trends_load_info_title)
    Card(c.surfaceContainer) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                TileTitle(R.drawable.ic_fitness_center, stringResource(R.string.trends_load_title), iconTint = c.primary, labelColor = c.text)
                Text(load.week?.toString() ?: stringResource(R.string.trends_none), style = tileFigure, color = c.text)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                loadLevelLabel(load.level)?.let { LevelChip(stringResource(it), c.primaryContainer, c.onPrimaryContainer) }
                InfoButton(stringResource(R.string.info_about, infoTitle), c.textSecondary, onInfo)
            }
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
            ) { i -> dayTip(t, i, days.getOrNull(i)?.toString()) }
        }
        load.day?.let { Meta(stringResource(R.string.trends_load_day, dayWord(load.date, locale), it), c.textSecondary) }
    }
}

@Composable
private fun FitnessStateCard(snapshot: FitnessStateSnapshot, onInfo: () -> Unit) {
    val c = Omb.colors
    val locale = uiLocale()
    val r = snapshot.result
    val title = stringResource(R.string.trends_fitness_state_title)
    Card(c.surfaceContainer) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                TileTitle(R.drawable.ic_sprint, title, iconTint = c.primary, labelColor = c.text)
                val figure = r.ratio?.let {
                    stringResource(R.string.trends_fitness_state_ratio, String.format(locale, "%.2f", it))
                } ?: stringResource(R.string.trends_none)
                Text(figure, style = tileFigure, color = c.text)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                r.state?.let { state ->
                    val (label, container, content) = when (state) {
                        FitnessState.State.DETRAINING -> Triple(R.string.trends_fitness_state_detraining, c.surface, c.text)
                        FitnessState.State.MAINTAINING -> Triple(R.string.trends_fitness_state_maintaining, c.primaryContainer, c.onPrimaryContainer)
                        FitnessState.State.PRODUCTIVE -> Triple(R.string.trends_fitness_state_productive, c.mintContainer, c.onMintContainer)
                        FitnessState.State.OVERREACHING -> Triple(R.string.trends_fitness_state_overreaching, c.sunContainer, c.onSunContainer)
                    }
                    LevelChip(stringResource(label), container, content)
                }
                InfoButton(stringResource(R.string.info_about, title), c.textSecondary, onInfo)
            }
        }
        val ratio = r.ratio
        val state = r.state
        if (ratio != null && state != null) {
            FitnessStateGauge(ratio, state, locale)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Legend(c.primary, stringResource(R.string.trends_fitness_state_acute, r.acuteLoad))
            if (r.hasEnoughHistory) {
                Legend(c.textSecondary, stringResource(R.string.trends_fitness_state_chronic, r.chronicWeeklyAvg.roundToInt()))
            }
        }
        when {
            state != null -> {
                val about = when (state) {
                    FitnessState.State.DETRAINING -> R.string.trends_fitness_state_detraining_about
                    FitnessState.State.MAINTAINING -> R.string.trends_fitness_state_maintaining_about
                    FitnessState.State.PRODUCTIVE -> R.string.trends_fitness_state_productive_about
                    FitnessState.State.OVERREACHING -> R.string.trends_fitness_state_overreaching_about
                }
                Meta(stringResource(about), c.textSecondary)
            }
            !r.hasEnoughHistory -> {
                Meta(
                    pluralStringResource(R.plurals.trends_fitness_state_pending, r.historyDays, r.historyDays, FitnessState.MIN_HISTORY_DAYS),
                    c.textSecondary,
                )
            }
            else -> {
                Meta(stringResource(R.string.trends_fitness_state_low_baseline), c.textSecondary)
            }
        }
        Meta(
            stringResource(if (snapshot.estimated) R.string.trends_fitness_state_note_estimated else R.string.trends_fitness_state_note),
            c.textSecondary,
        )
    }
}

/** Four-segment pill gauge (detraining, maintaining, productive, overreaching) with a ratio marker. */
@Composable
private fun FitnessStateGauge(ratio: Double, active: FitnessState.State, locale: Locale) {
    val c = Omb.colors
    val states = FitnessState.State.entries
    val activeColors = listOf(
        c.textSecondary.copy(alpha = if (c.isDark) 0.55f else 0.45f),
        c.primary,
        if (c.isDark) c.onMintContainer else c.onMintContainer.copy(alpha = 0.72f),
        if (c.isDark) c.onSunContainer else c.onSunContainer.copy(alpha = 0.75f),
    )
    val inactiveColors = listOf(
        c.textSecondary.copy(alpha = if (c.isDark) 0.18f else 0.15f),
        c.primary.copy(alpha = 0.22f),
        c.onMintContainer.copy(alpha = if (c.isDark) 0.22f else 0.16f),
        c.onSunContainer.copy(alpha = if (c.isDark) 0.22f else 0.18f),
    )
    val pos = FitnessState.gaugePosition(ratio)
    Column(Modifier.fillMaxWidth().clearAndSetSemantics {}, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Canvas(Modifier.fillMaxWidth().height(20.dp)) {
            val rtl = layoutDirection == LayoutDirection.Rtl
            val gap = 4.dp.toPx()
            val segW = (size.width - gap * 3) / 4f
            val barH = 10.dp.toPx()
            val barY = (size.height - barH) / 2f
            val corner = CornerRadius(barH / 2f, barH / 2f)
            states.forEachIndexed { index, state ->
                val visual = if (rtl) 3 - index else index
                val left = visual * (segW + gap)
                val color = if (state == active) activeColors[index] else inactiveColors[index]
                drawRoundRect(color = color, topLeft = Offset(left, barY), size = Size(segW, barH), cornerRadius = corner)
            }
            val haloR = 7.5.dp.toPx()
            val dotR = 5.dp.toPx()
            val rawX = pos * size.width
            val x = (if (rtl) size.width - rawX else rawX).coerceIn(haloR, size.width - haloR)
            val cy = size.height / 2f
            drawCircle(color = c.surfaceContainer, radius = haloR, center = Offset(x, cy))
            drawCircle(color = c.text, radius = dotR, center = Offset(x, cy))
        }
        Row(Modifier.fillMaxWidth()) {
            Spacer(Modifier.weight(1f))
            listOf(
                String.format(locale, "%.1f", FitnessState.DETRAINING_BELOW),
                String.format(locale, "%.2f", FitnessState.PRODUCTIVE_FROM),
                String.format(locale, "%.1f", FitnessState.OVERREACHING_ABOVE),
            ).forEach { mark ->
                Text(
                    stringResource(R.string.trends_fitness_state_ratio, mark),
                    style = Omb.text.meta,
                    color = c.textSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(2f),
                )
            }
            Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun FitnessCard(t: Trends, f: FitnessSnapshot, onInfo: () -> Unit) {
    val c = Omb.colors
    val fatigueColor = c.onSunContainer
    val title = stringResource(R.string.trends_form_title)
    Card(c.surfaceContainer) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                TileTitle(R.drawable.ic_nav_trends, title, iconTint = c.primary, labelColor = c.text)
                Text(if (f.form > 0) "+${f.form}" else f.form.toString(), style = tileFigure, color = c.text)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                f.zone?.let { z ->
                    val (label, container, content) = when (z) {
                        FitnessFatigue.Zone.FRESH_DETRAINING -> Triple(R.string.trends_form_very_fresh, c.surface, c.text)
                        FitnessFatigue.Zone.FRESH -> Triple(R.string.trends_form_fresh, c.mintContainer, c.onMintContainer)
                        FitnessFatigue.Zone.NEUTRAL -> Triple(R.string.trends_form_neutral, c.primaryContainer, c.onPrimaryContainer)
                        FitnessFatigue.Zone.BUILDING -> Triple(R.string.trends_form_building, c.primaryContainer, c.onPrimaryContainer)
                        FitnessFatigue.Zone.OVERREACHING -> Triple(R.string.trends_form_overreaching, c.sunContainer, c.onSunContainer)
                    }
                    LevelChip(stringResource(label), container, content)
                }
                InfoButton(stringResource(R.string.info_about, title), c.textSecondary, onInfo)
            }
        }
        if (f.fitnessDays.count { it != null } > 1) {
            val n = f.fitnessDays.size
            ChartScrub(
                slots = n,
                tip = { i ->
                    val parts = listOfNotNull(
                        f.fitnessDays.getOrNull(i)?.let { stringResource(R.string.trends_form_fitness, it.roundToInt()) },
                        f.fatigueDays.getOrNull(i)?.let { stringResource(R.string.trends_form_fatigue, it.roundToInt()) },
                    )
                    dayTip(t, i, parts.takeIf { it.isNotEmpty() }?.joinToString(" · "))
                },
                modifier = Modifier.fillMaxWidth(),
                center = { i -> if (n <= 1) 0.5f else i / (n - 1f) },
                guide = c.textSecondary.copy(alpha = 0.5f),
            ) { TwoLines(f.fitnessDays, f.fatigueDays, c.primary, fatigueColor, c.textSecondary.copy(alpha = 0.14f), Modifier.fillMaxWidth().height(56.dp)) }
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

/** Two lines scaled to their observed range with faint guides so the chart has no dead bottom gap. */
@Composable
private fun TwoLines(a: List<Float?>, b: List<Float?>, colorA: Color, colorB: Color, guide: Color, modifier: Modifier) {
    Canvas(modifier) {
        val present = a.filterNotNull() + b.filterNotNull()
        val rawHi = present.maxOrNull() ?: return@Canvas
        val rawLo = present.minOrNull() ?: 0f
        val lo = (rawLo - maxOf(2f, (rawHi - rawLo) * 0.2f)).coerceAtLeast(0f)
        val hi = maxOf(rawHi + maxOf(2f, (rawHi - rawLo) * 0.1f), lo + 1f)
        val pad = 4.dp.toPx()
        val dash = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))
        drawLine(guide, Offset(0f, pad), Offset(size.width, pad), 1.dp.toPx(), pathEffect = dash)
        drawLine(guide, Offset(0f, size.height - pad), Offset(size.width, size.height - pad), 1.dp.toPx(), pathEffect = dash)
        fun x(i: Int) = if (a.size <= 1) size.width / 2 else size.width * i / (a.size - 1)
        fun y(v: Float) = pad + (size.height - 2 * pad) * (1f - ((v - lo) / (hi - lo)).coerceIn(0f, 1f))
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
private fun VitalityCard(t: Trends, days: List<Int?>, v: VitalitySnapshot, onInfo: () -> Unit) {
    val c = Omb.colors
    val on = c.onMintContainer
    val locale = uiLocale()
    val week = t.range == TrendRange.WEEK
    // The band's goal is 100 over 7 days.
    val max = maxOf(100, days.filterNotNull().maxOrNull() ?: 0).toFloat()
    val infoTitle = stringResource(R.string.trends_vitality_info_title)
    Card(c.mintContainer) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                TileTitle(R.drawable.ic_bolt, stringResource(R.string.trends_vitality_title), on)
                Text(v.total?.toString() ?: stringResource(R.string.trends_none), style = tileFigure, color = on)
            }
            InfoButton(stringResource(R.string.info_about, infoTitle), on, onInfo)
        }
        if (days.any { it != null }) {
            DayBars(
                values = days,
                height = 48.dp,
                gap = if (week) 6.dp else 2.dp,
                corner = if (week) 6.dp else 2.dp,
                scale = { it / max },
                color = { if (it >= 100) on else on.copy(alpha = 0.55f) },
                stub = on.copy(alpha = 0.15f),
            ) { i -> dayTip(t, i, days.getOrNull(i)?.toString()) }
        }
        v.today?.let { Meta(pluralStringResource(R.plurals.trends_vitality_day, it, dayWord(v.date, locale), it), on) }
        if (v.low != null || v.medium != null || v.high != null) {
            Meta(stringResource(R.string.trends_vitality_split, v.low ?: 0, v.medium ?: 0, v.high ?: 0), on)
        }
    }
}

@Composable
private fun HrvCard(t: Trends, h: HrvSnapshot, onInfo: () -> Unit) {
    val c = Omb.colors
    val locale = uiLocale()
    val week = t.range == TrendRange.WEEK
    val max = (h.days.filterNotNull().maxOrNull() ?: 0).coerceAtLeast(1).toFloat()
    val title = stringResource(R.string.trends_hrv_title)
    Card(c.surfaceContainer) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                TileTitle(R.drawable.ic_monitor_heart, title, iconTint = c.primary, labelColor = c.text)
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
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                when (h.position) {
                    NightlyHrv.Position.WITHIN -> LevelChip(stringResource(R.string.trends_hrv_within), c.primaryContainer, c.onPrimaryContainer)
                    NightlyHrv.Position.BELOW -> LevelChip(stringResource(R.string.trends_hrv_below), c.sunContainer, c.onSunContainer)
                    NightlyHrv.Position.ABOVE -> LevelChip(stringResource(R.string.trends_hrv_above), c.mintContainer, c.onMintContainer)
                    null -> Unit
                }
                InfoButton(stringResource(R.string.info_about, title), c.textSecondary, onInfo)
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
            ) { i -> dayTip(t, i, h.days.getOrNull(i)?.let { "$it " + stringResource(R.string.trends_hrv_unit) }) }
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
private fun RecoveryTile(r: RecoverySnapshot, modifier: Modifier, onInfo: () -> Unit) {
    val c = Omb.colors
    val on = c.onRoseContainer
    val locale = uiLocale()
    val title = stringResource(R.string.trends_recovery)
    Column(
        modifier.fillMaxHeight().clip(OmbShapes.tile).background(c.roseContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { TileTitle(R.drawable.ic_battery_charging, title, on) }
            InfoButton(stringResource(R.string.info_about, title), on, onInfo)
        }
        Text(stringResource(R.string.trends_hours, r.hours), style = tileFigure, color = on)
        Spacer(Modifier.weight(1f))
        r.asOf?.let { at ->
            val date = Instant.ofEpochSecond(at).atZone(ZoneId.systemDefault()).toLocalDate()
            val text = if (date == LocalDate.now()) {
                stringResource(R.string.trends_as_of, clock(at))
            } else {
                stringResource(R.string.trends_as_of_day, dayWord(date, locale), clock(at))
            }
            Meta(text, on)
        }
    }
}

@Composable
private fun Vo2Tile(v: Vo2Snapshot, modifier: Modifier, onInfo: () -> Unit) {
    val c = Omb.colors
    val locale = uiLocale()
    val title = stringResource(R.string.trends_vo2)
    Column(
        modifier.fillMaxHeight().clip(OmbShapes.tile).background(c.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { TileTitle(R.drawable.ic_monitor_heart, title, iconTint = c.primary, labelColor = c.text) }
            InfoButton(stringResource(R.string.info_about, title), c.textSecondary, onInfo)
        }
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
