package club.touchtech.openmemeband.ui.workouts

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.UnitSystem
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.RouteExport
import club.touchtech.openmemeband.health.Sports
import club.touchtech.openmemeband.protocol.activity.HrRecovery
import club.touchtech.openmemeband.protocol.activity.LapKind
import club.touchtech.openmemeband.protocol.activity.Training
import club.touchtech.openmemeband.protocol.activity.WorkoutLap
import club.touchtech.openmemeband.protocol.activity.WorkoutPause
import club.touchtech.openmemeband.ui.LocalUnits
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.chartCard
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.health.recoveryDrop
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Bricolage
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.trends.effectLevelLabel
import club.touchtech.openmemeband.ui.trends.loadLevelLabel
import kotlin.math.roundToInt

/** What the screen has read: the workout (null when it's gone) and, once loaded, its extras for [system]. */
private class Loaded(val workout: HealthStore.Workout?, val extras: WorkoutExtras?, val system: UnitSystem)

@Composable
fun WorkoutDetailScreen(start: Long, health: HealthViewModel = viewModel(), vm: WorkoutsViewModel = viewModel()) {
    val n = nav
    val units = LocalUnits.current
    // Re-read when the store or unit system changes (a sync can fill in the summary or route; units affect splits).
    val workouts by health.workouts.collectAsStateWithLifecycle()
    val loaded by produceState<Loaded?>(null, start, workouts, units.system) {
        val w = vm.workout(start)
        value = Loaded(w, value?.extras.takeIf { value?.workout == w && value?.system == units.system }, units.system)
        if (w != null) value = Loaded(w, vm.extras(w, units.system), units.system)
    }
    val w = loaded?.workout
    if (w == null) {
        PushedScreen(stringResource(R.string.h_workouts), onBack = { n.back() }) {
            if (loaded != null) item { Footnote(stringResource(R.string.workouts_not_found)) }
        }
        return
    }
    val sport = Sports.of(w)
    val extras = loaded?.extras
    PushedScreen(
        title = sport.name,
        subtitle = stringResource(R.string.workouts_detail_when, dayName(w.start), timeOfDay(w.start), timeOfDay(w.end)),
        onBack = { n.back() },
    ) {
        item(key = "hero") { Hero(w, sport) }
        val route = extras?.route.orEmpty()
        if (route.size > 1) item(key = "route") { RouteCard(w, route) }
        val hr = extras?.heartRate.orEmpty()
        if (hr.size > 1) item(key = "heart") { HeartCard(w, hr, extras?.zones) }
        // Without any heart rate there is nothing to recover from, so no card at all.
        if (extras != null && (hr.isNotEmpty() || extras.recovery != null)) item(key = "recovery") { RecoveryCard(extras.recovery, extras.restingHr) }
        val splits = extras?.splits.orEmpty()
        if (splits.isNotEmpty()) item(key = "splits") { SplitsCard(splits) }
        val laps = extras?.laps.orEmpty()
        if (laps.isNotEmpty()) item(key = "laps") { LapsCard(w, laps) }
        val pauses = extras?.pauses.orEmpty()
        if (pauses.isNotEmpty()) item(key = "pauses") { PausesCard(w, pauses) }
        item(key = "training") { TrainingCard(w) }
        item(key = "stats") { MoreStats(w) }
        if (extras != null) item(key = "export") { ExportCard(w, hasRoute = route.size > 1, saved = extras.savedToHealthConnect, onShare = health::shareRoute) }
    }
}

// ---------------------------------------------------------------- Hero

/** Below this a lap's pace says nothing. */
private const val MIN_PACE_METRES = 50.0

private val heroFigure = TextStyle(fontFamily = Bricolage, fontSize = 64.sp, fontWeight = Omb.text.figureXL.fontWeight, lineHeight = 64.sp, letterSpacing = (-1.6).sp)
private val heroStatFigure = TextStyle(fontFamily = Bricolage, fontSize = 18.sp, fontWeight = Omb.text.figureS.fontWeight, lineHeight = 20.sp)

@Composable
private fun Hero(w: HealthStore.Workout, sport: Sports.Sport) {
    val c = Omb.colors
    val fg = c.onSunContainer
    val wash = c.surface.copy(alpha = if (c.isDark) 0.4f else 0.7f)
    val system = LocalUnits.current.system
    val distance = w.shownDistance()
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.tile).background(c.sunContainer).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(if (distance != null) distance(distance, system) else clock(w.seconds()), style = heroFigure, color = fg, modifier = Modifier.alignByBaseline())
                if (distance != null) {
                    Text(
                        distanceUnit(system),
                        style = Omb.text.cardTitle.copy(fontSize = 17.sp, fontWeight = Omb.text.meta.fontWeight),
                        color = fg,
                        modifier = Modifier.alignByBaseline(),
                    )
                }
            }
            Box(Modifier.size(48.dp).clip(RoundedCornerShape(16.dp)).background(fg), contentAlignment = Alignment.Center) {
                Icon(painterResource(sportIcon(sport)), null, Modifier.size(28.dp), tint = c.sunContainer)
            }
        }
        val cells = listOfNotNull(
            if (distance != null) stringResource(R.string.workouts_time) to clock(w.seconds()) else null,
            w.kcal?.takeIf { it > 0 }?.let { stringResource(R.string.workouts_calories) to stringResource(R.string.workouts_value_kcal, count(it)) },
            w.shownPace()?.let { stringResource(R.string.workouts_avg_pace) to paceWithUnit(it, system) },
            w.avgHr?.takeIf { it > 0 }?.let { stringResource(R.string.workouts_avg_hr) to stringResource(R.string.workouts_value_bpm, it) },
        ).take(3)
        if (cells.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                cells.forEach { (label, value) ->
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(18.dp)).background(wash).padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        Text(label, style = Omb.text.meta, color = fg, maxLines = 1)
                        Text(value, style = heroStatFigure, color = fg, maxLines = 1)
                    }
                }
                repeat(3 - cells.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

// ---------------------------------------------------------------- Cards

@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(Omb.colors.surfaceContainer).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) { content() }
}

@Composable
private fun CardHead(title: String, note: String?, icon: Int? = null, iconTint: Color = Omb.colors.text) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) Icon(painterResource(icon), null, Modifier.padding(end = 6.dp).size(18.dp), tint = iconTint)
        Text(title, style = Omb.text.rowTitle, color = Omb.colors.text, modifier = Modifier.weight(1f))
        if (note != null) Text(note, style = Omb.text.rowSub.copy(fontWeight = Omb.text.meta.fontWeight), color = Omb.colors.textSecondary)
    }
}

@Composable
private fun RouteCard(w: HealthStore.Workout, route: List<HealthStore.Point>) {
    val c = Omb.colors
    Card {
        CardHead(stringResource(R.string.h_route), stringResource(if (w.phoneGps) R.string.workouts_gps_phone else R.string.workouts_gps_band))
        Box(Modifier.fillMaxWidth().height(168.dp).clip(OmbShapes.inner).background(c.surface)) {
            RouteDrawing(
                route,
                line = c.primary,
                startDot = c.onMintContainer,
                endDot = c.onSunContainer,
                stroke = 5.dp,
                dot = 8.dp,
                inset = 24.dp,
                description = stringResource(R.string.h_route),
                modifier = Modifier.fillMaxSize(),
                grid = c.surfaceContainer,
            )
        }
    }
}

@Composable
private fun HeartCard(w: HealthStore.Workout, hr: List<Pair<Long, Int>>, zones: HeartZones?) {
    val c = Omb.colors
    val label = stringResource(R.string.h_heart_rate)
    val avg = w.avgHr ?: hr.map { it.second }.average().roundToInt()
    val max = w.maxHr ?: hr.maxOf { it.second }
    val colors = zoneColors()
    Column(
        Modifier.fillMaxWidth().chartCard(OmbShapes.group).clip(OmbShapes.group).background(c.surfaceContainer).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CardHead(label, stringResource(R.string.workouts_hr_avg_max, avg, max), R.drawable.ic_favorite, c.onRoseContainer)
        HeartChart(
            hr,
            line = c.onRoseContainer,
            fill = c.roseContainer,
            height = 72.dp,
            description = label,
            modifier = Modifier.fillMaxWidth(),
            zoneThresholds = zones?.thresholds,
            zoneColors = colors,
            workoutStart = w.start,
        )
        if (zones != null) ZoneRows(zones, colors, w.seconds())
    }
}

/** Under this many bpm above resting at the end of a workout, a small drop is all there can be. */
private const val EASY_END_BPM = 30

/** Within this many bpm of the resting heart rate counts as back at it. */
private const val NEAR_RESTING_BPM = 5

/** A last reading before this many minutes means the hour isn't complete. */
private const val WHOLE_HOUR_MIN = 55

/** How the heart rate came down in the hour after the workout, or why that isn't known. */
@Composable
private fun RecoveryCard(recovery: HrRecovery?, restingHr: Int?) {
    val c = Omb.colors
    val title = stringResource(R.string.health_recovery_title)
    if (recovery == null) {
        val n = nav
        Card {
            CardHead(title, null, R.drawable.ic_monitor_heart, c.onRoseContainer)
            Text(stringResource(R.string.health_recovery_missing), style = Omb.text.rowSub, color = c.textSecondary)
            PillButton(stringResource(R.string.health_recovery_settings), { n.push(Route.SettingsSub(SettingsPage.HEART_RATE)) }, style = PillStyle.TONAL)
        }
        return
    }
    val head = recovery.main?.let {
        val (drop, after) = recoveryDrop(recovery, it)
        stringResource(R.string.workouts_value_level, drop, after)
    }
    val cells = listOf(stringResource(R.string.health_recovery_at_end) to recovery.endHr) +
        recovery.points.map { stringResource(R.string.health_recovery_later, it.minutes) to it.bpm }
    Column(
        Modifier.fillMaxWidth().chartCard(OmbShapes.group).clip(OmbShapes.group).background(c.surfaceContainer).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CardHead(title, head, R.drawable.ic_monitor_heart, c.onRoseContainer)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            HeartChart(
                recovery.readings,
                line = c.onRoseContainer,
                fill = c.roseContainer,
                height = 72.dp,
                description = title,
                modifier = Modifier.fillMaxWidth(),
                maxGapS = HrRecovery.MAX_GAP_S,
                spanS = HrRecovery.WINDOW_S,
            )
            RecoveryAxis()
        }
        StatGrid(
            cells.map { (label, bpm) -> label to stringResource(R.string.workouts_value_bpm, bpm) },
            columns = 3,
            labelColor = c.textSecondary,
            valueColor = c.text,
            rowGap = 14.dp,
        )
        Text(recoveryNotes(recovery, restingHr).joinToString(" "), style = Omb.text.meta, color = c.textSecondary)
    }
}

/** The hour under the recovery chart. The chart runs left to right in every language, so this does too. */
@Composable
private fun RecoveryAxis() {
    val c = Omb.colors
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf(0, 15, 30, 45).forEach { Text(count(it), style = Omb.text.meta, color = c.textSecondary) }
            Text(stringResource(R.string.health_recovery_minutes, 60), style = Omb.text.meta, color = c.textSecondary)
        }
    }
}

/** What to know when reading this recovery: what shaped it, how far the readings go, what is usual. */
@Composable
private fun recoveryNotes(r: HrRecovery, restingHr: Int?): List<String> {
    fun minutes(seconds: Int) = (seconds / 60f).roundToInt()
    val lastMinute = minutes(r.lastAfterS)
    val nextWorkout = r.nextWorkoutAfterS
    val aboveResting = restingHr?.let { r.readings.last().second - it }
    return listOfNotNull(
        r.drop1Min?.takeIf { it > 0 }?.let { stringResource(R.string.health_recovery_first_minute, it) },
        r.droppedBefore?.let { stringResource(R.string.health_recovery_note_cooled_down, it) },
        if (r.keptMoving) stringResource(R.string.health_recovery_note_moving) else null,
        r.roseAgainAfterS?.let { stringResource(R.string.health_recovery_note_rose, minutes(it)) },
        when {
            nextWorkout != null -> stringResource(R.string.health_recovery_note_next, minutes(nextWorkout))
            lastMinute < WHOLE_HOUR_MIN -> stringResource(R.string.health_recovery_note_last, lastMinute)
            else -> null
        },
        if (r.hasGaps) stringResource(R.string.health_recovery_note_gaps) else null,
        when {
            aboveResting == null -> null
            aboveResting > NEAR_RESTING_BPM -> stringResource(R.string.health_recovery_note_above_resting, aboveResting, restingHr)
            else -> stringResource(R.string.health_recovery_note_at_resting, restingHr)
        },
        if (restingHr != null && r.endHr - restingHr < EASY_END_BPM) {
            stringResource(R.string.health_recovery_note_easy)
        } else {
            stringResource(R.string.health_recovery_note_usual)
        },
    )
}

/** Time in each zone, lowest first, with the zone's bpm range and share. */
@Composable
private fun ZoneRows(zones: HeartZones, colors: List<Color>, workoutSeconds: Int) {
    val c = Omb.colors
    val longest = zones.zones.maxOf { it.seconds }.coerceAtLeast(1)
    // Shares are of the workout's duration, or of the zones' sum without one.
    val whole = (if (workoutSeconds > 0) workoutSeconds else zones.totalSeconds).coerceAtLeast(1)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            if (zones.fromBand) stringResource(R.string.workouts_zones_by_band) else stringResource(R.string.workouts_zones_by_max, zones.maxHr ?: 0),
            style = Omb.text.meta,
            color = c.textSecondary,
        )
        zones.zones.forEach { zone ->
            val color = colors[zone.index]
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.width(108.dp)) {
                    Text(zoneName(zones.method, zone.index), style = Omb.text.rowSub.copy(fontWeight = Omb.text.chip.fontWeight), color = c.text, maxLines = 1)
                    val low = zone.low
                    val high = zone.high
                    val range = when {
                        low != null && high != null -> stringResource(R.string.workouts_zone_range, low, high)
                        low != null -> stringResource(R.string.workouts_zone_range_above, low)
                        else -> null
                    }
                    if (range != null) Text(range, style = Omb.text.meta, color = c.textSecondary, maxLines = 1)
                }
                Box(Modifier.weight(1f).height(12.dp).clip(CircleShape).background(c.surface)) {
                    if (zone.seconds > 0) {
                        Box(Modifier.fillMaxWidth(zone.seconds / longest.toFloat()).fillMaxHeight().clip(CircleShape).background(color))
                    }
                }
                Column(Modifier.widthIn(min = 44.dp), horizontalAlignment = Alignment.End) {
                    Text(clock(zone.seconds), style = Omb.text.rowSub.copy(fontWeight = Omb.text.chip.fontWeight), color = c.text, textAlign = TextAlign.End)
                    Text(
                        stringResource(R.string.workouts_zone_percent, (zone.seconds * 100f / whole).roundToInt()),
                        style = Omb.text.meta,
                        color = c.textSecondary,
                        textAlign = TextAlign.End,
                    )
                }
            }
        }
    }
}

@Composable
private fun SplitsCard(splits: List<Split>) {
    val c = Omb.colors
    val imperial = LocalUnits.current.imperial
    val full = splits.filter { it.full }
    val fastest = full.minByOrNull { it.paceS }
    val slowestPace = full.maxOf { it.paceS }
    val fastestPace = fastest?.paceS ?: slowestPace
    fun fraction(p: Int): Float = if (slowestPace == fastestPace) 1f else (0.6f + 0.4f * (slowestPace - p) / (slowestPace - fastestPace).toFloat()).coerceIn(0.3f, 1f)
    Card {
        val note = fastest?.let {
            stringResource(
                if (imperial) R.string.workouts_fastest_mi else R.string.workouts_fastest_km,
                splits.indexOf(it) + 1,
                pace(it.paceS),
            )
        }
        CardHead(stringResource(R.string.workouts_splits), note)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            splits.forEachIndexed { i, split ->
                Row(Modifier.height(28.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        if (split.full) "${i + 1}" else oneDecimal(split.units),
                        style = Omb.text.rowSub.copy(fontWeight = Omb.text.meta.fontWeight),
                        color = c.textSecondary,
                        modifier = Modifier.width(28.dp),
                    )
                    val color = when {
                        split === fastest -> c.primary
                        split.full -> c.primaryContainer
                        else -> c.primaryContainer.copy(alpha = 0.6f)
                    }
                    Box(Modifier.weight(1f).height(20.dp)) {
                        Box(Modifier.fillMaxWidth(fraction(split.paceS)).fillMaxHeight().clip(RoundedCornerShape(6.dp)).background(color))
                    }
                    Text(
                        pace(split.paceS),
                        style = Omb.text.rowSub.copy(fontWeight = Omb.text.chip.fontWeight),
                        color = c.text,
                        textAlign = TextAlign.End,
                        modifier = Modifier.widthIn(min = 40.dp),
                    )
                }
            }
        }
    }
}

/** The laps or intervals the band recorded: name and time on the first line, distance, pace and heart rate under it. */
@Composable
private fun LapsCard(w: HealthStore.Workout, laps: List<WorkoutLap>) {
    val c = Omb.colors
    val system = LocalUnits.current.system
    val sport = Sports.of(w)
    Card {
        CardHead(stringResource(R.string.workouts_laps), count(laps.size), R.drawable.ic_flag, c.primary)
        laps.forEachIndexed { i, lap ->
            // Laps are numbered through; intervals each within their own kind.
            val number = laps.take(i + 1).count { it.kind == lap.kind }
            val alone = laps.count { it.kind == lap.kind } == 1
            val metres = lap.distanceM?.takeIf { sport.distance && it >= 1 }
            val details = listOfNotNull(
                metres?.let { distanceWithUnit(it.roundToInt(), system, decimals = 2) },
                metres?.takeIf { sport.pace && it >= MIN_PACE_METRES }?.let { paceWithUnit((lap.activeS * 1000 / it).roundToInt(), system) },
                lap.floors?.let { pluralStringResource(R.plurals.workouts_lap_floors, it, count(it)) },
                lap.avgHr?.let { stringResource(R.string.workouts_value_bpm, it) },
            )
            TimedRow(lapName(lap.kind, number, alone), clock(lap.activeS), details.joinToString(" · ").ifEmpty { null })
        }
    }
}

@Composable
private fun lapName(kind: LapKind, number: Int, alone: Boolean): String {
    val name = when (kind) {
        LapKind.LAP -> return stringResource(R.string.workouts_lap_number, number)
        LapKind.WARM_UP -> R.string.workouts_lap_warm_up
        LapKind.TRAINING -> R.string.workouts_lap_training
        LapKind.REST -> R.string.workouts_lap_rest
        LapKind.COOL_DOWN -> R.string.workouts_lap_cool_down
        LapKind.RUN -> R.string.workouts_lap_run
        LapKind.WALK -> R.string.workouts_lap_walk
    }
    return if (alone) stringResource(name) else stringResource(R.string.workouts_lap_kind_number, stringResource(name), number)
}

/** When the workout was paused and for how long. */
@Composable
private fun PausesCard(w: HealthStore.Workout, pauses: List<WorkoutPause>) {
    Card {
        CardHead(
            stringResource(R.string.workouts_pauses),
            if (pauses.size > 1) stringResource(R.string.workouts_pauses_total, clock(pauses.sumOf { it.seconds })) else null,
            R.drawable.ic_pause,
            Omb.colors.primary,
        )
        pauses.forEach { p ->
            TimedRow(stringResource(R.string.workouts_pause_after, clock((p.start - w.start).coerceAtLeast(0).toInt())), clock(p.seconds), timeOfDay(p.start))
        }
    }
}

/** A name with a time at the end of the line, and optional details under the name. */
@Composable
private fun TimedRow(name: String, time: String, details: String?) {
    val c = Omb.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(name, style = Omb.text.rowSub.copy(fontWeight = Omb.text.chip.fontWeight), color = c.text)
            if (details != null) Text(details, style = Omb.text.meta, color = c.textSecondary)
        }
        Text(time, style = Omb.text.rowSub.copy(fontWeight = Omb.text.chip.fontWeight), color = c.text, textAlign = TextAlign.End)
    }
}

/** What the band worked out about the effort: training effect, load, recovery, Vitality and VO₂ max. */
@Composable
private fun TrainingCard(w: HealthStore.Workout) {
    @Composable
    fun withLevel(value: String, label: Int?) = if (label != null) stringResource(R.string.workouts_value_level, value, stringResource(label)) else value
    val cells = listOfNotNull(
        w.effect?.takeIf { it > 0 }?.let {
            stringResource(R.string.workouts_aerobic) to withLevel(oneDecimal(it), effectLevelLabel(Training.effectLevel(it, w.aerobicLevel)))
        },
        w.anaerobicEffect?.let {
            stringResource(R.string.workouts_anaerobic) to withLevel(oneDecimal(it), effectLevelLabel(Training.effectLevel(it, w.anaerobicLevel)))
        },
        w.load?.takeIf { it > 0 }?.let { stringResource(R.string.h_load) to withLevel(count(it), loadLevelLabel(w.loadLevel)) },
        w.recoveryHours?.let { stringResource(R.string.workouts_recovery) to stringResource(R.string.workouts_value_hours, it) },
        w.vitalityGain?.let { stringResource(R.string.workouts_vitality) to pluralStringResource(R.plurals.workouts_value_points, it, it) },
        w.vo2max?.let { stringResource(R.string.trends_vo2) to stringResource(R.string.workouts_value_vo2, it) },
    )
    if (cells.isEmpty()) return
    Card {
        CardHead(stringResource(R.string.trends_training), null, R.drawable.ic_fitness_center, Omb.colors.primary)
        StatGrid(cells, columns = 2, labelColor = Omb.colors.textSecondary, valueColor = Omb.colors.text, rowGap = 14.dp)
    }
}

@Composable
private fun MoreStats(w: HealthStore.Workout) {
    val stats = workoutStats(w, listOf(Stat.CADENCE, Stat.STEPS, Stat.STRIDE, Stat.ASCENT, Stat.DESCENT, Stat.FLOORS, Stat.AVG_POWER, Stat.MAX_POWER))
    if (stats.isEmpty()) return
    Box(Modifier.fillMaxWidth().clip(OmbShapes.group).background(Omb.colors.surfaceContainer).padding(18.dp)) {
        StatGrid(stats, columns = 3, labelColor = Omb.colors.textSecondary, valueColor = Omb.colors.text, rowGap = 14.dp)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExportCard(w: HealthStore.Workout, hasRoute: Boolean, saved: Boolean, onShare: (Long, RouteExport.Format) -> Unit) {
    val c = Omb.colors
    val shape = RoundedCornerShape(24.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape).border(BorderStroke(1.dp, c.textSecondary.copy(alpha = 0.3f)), shape).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (saved) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(painterResource(R.drawable.ic_check_circle), null, Modifier.size(18.dp), tint = c.onMintContainer)
                Text(stringResource(R.string.workouts_saved_hc), style = Omb.text.chip.copy(fontWeight = Omb.text.meta.fontWeight), color = c.text)
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ShareButtons(w.start, hasRoute, c.primary, onShare, horizontalPadding = 14.dp)
        }
    }
}
