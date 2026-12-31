package club.touchtech.openmemeband.ui.today

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features.DailyGoal
import club.touchtech.openmemeband.features.GoalKind
import club.touchtech.openmemeband.features.UnitSystem
import club.touchtech.openmemeband.features.Units
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.ui.LocalSnackbar
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.OmbSwitch
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.theme.OmbType
import club.touchtech.openmemeband.ui.trends.icon
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Daily goals: up to three, in order, with steppers. Drag the grip to reorder; the minus button
 * turns into a remove button at a goal's minimum. Chips add a goal, or swap one in for the last.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DailyGoalsSheet(vm: TodayViewModel, onDismiss: () -> Unit) {
    val c = Omb.colors
    val settings by vm.settings.collectAsStateWithLifecycle()
    val values by vm.bandSettings.collectAsStateWithLifecycle()
    val unsupported by vm.unsupportedSettings.collectAsStateWithLifecycle()
    val link by vm.link.collectAsStateWithLifecycle()
    val connected = link is LinkState.Connected
    val originalDistance = settings.dailyGoals.firstOrNull { it.kind == GoalKind.DISTANCE }
    val goals = remember(settings.dailyGoals, settings.unitSystem, settings.distanceGoalUnit) {
        mutableStateListOf<DailyGoal>().apply {
            addAll(
                settings.dailyGoals.map { g ->
                    if (g.kind == GoalKind.DISTANCE && settings.distanceGoalUnit != settings.unitSystem) {
                        g.copy(target = Units.convertDistanceGoal(g.target, settings.distanceGoalUnit, settings.unitSystem, GoalKind.DISTANCE.min, GoalKind.DISTANCE.max))
                    } else {
                        g
                    }
                },
            )
        }
    }
    var distanceEdited by remember(settings.dailyGoals, settings.unitSystem, settings.distanceGoalUnit) { mutableStateOf(false) }
    var send by remember(settings.sendGoalsToBand) { mutableStateOf(settings.sendGoalsToBand) }
    val bandBuzz = vm.goalAlert(values)
    var buzz by remember(bandBuzz) { mutableStateOf(bandBuzz) }
    val snackbar = LocalSnackbar.current
    val messages = mapOf(
        TodayViewModel.SaveResult.SAVED to stringResource(R.string.today_goals_saved),
        TodayViewModel.SaveResult.SENT to stringResource(R.string.today_goals_sent),
        TodayViewModel.SaveResult.SEND_LATER to stringResource(R.string.today_goals_send_later),
    )

    OmbSheet(onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.today_goals_title), style = Omb.text.sheetTitle, color = c.text)
            Text(stringResource(R.string.today_goals_sub), style = Omb.text.chip.copy(fontWeight = Omb.text.body.fontWeight, lineHeight = 20.sp), color = c.textSecondary)
        }
        GoalRows(goals, settings.unitSystem, Modifier.bleed(8.dp)) { kind ->
            if (kind == GoalKind.DISTANCE) distanceEdited = true
        }
        Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                stringResource(if (goals.size < DailyGoal.MAX) R.string.today_goals_add else R.string.today_goals_swap).uppercase(),
                style = Omb.text.eyebrow.copy(letterSpacing = 1.3.sp),
                color = c.textSecondary,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                GoalKind.entries.filter { k -> goals.none { it.kind == k } }.forEach { kind ->
                    GoalChip(kind) {
                        if (kind == GoalKind.DISTANCE) distanceEdited = true
                        val goal = DailyGoal(kind, DailyGoal.defaultTarget(kind, settings.unitSystem))
                        if (goals.size < DailyGoal.MAX) goals += goal else goals[goals.lastIndex] = goal
                    }
                }
            }
        }
        Column(Modifier.bleed(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val hasProfile = settings.profile != null
            ToggleRow(
                R.drawable.ic_nav_band,
                stringResource(R.string.today_goals_send),
                stringResource(if (hasProfile) R.string.today_goals_send_sub else R.string.today_goals_send_no_profile),
                checked = send && hasProfile,
                enabled = hasProfile,
            ) { send = it }
            if (SettingKind.GOAL_ALERT !in unsupported) {
                ToggleRow(
                    R.drawable.ic_vibration,
                    stringResource(R.string.today_goals_buzz),
                    stringResource(
                        when {
                            !connected -> R.string.today_goals_buzz_connect
                            buzz == null -> R.string.today_goals_buzz_reading
                            else -> R.string.today_goals_buzz_sub
                        },
                    ),
                    checked = buzz == true,
                    enabled = connected && buzz != null,
                ) { buzz = it }
            }
            PillButton(
                stringResource(R.string.today_goals_save),
                onClick = {
                    val savedGoals = if (!distanceEdited && originalDistance != null) {
                        goals.map { if (it.kind == GoalKind.DISTANCE) originalDistance else it }
                    } else {
                        goals.toList()
                    }
                    val savedDistanceUnit = if (distanceEdited) settings.unitSystem else settings.distanceGoalUnit
                    val result = vm.saveGoals(savedGoals, send, buzz.takeIf { connected }, savedDistanceUnit)
                    val message = messages.getValue(result)
                    vm.viewModelScope.launch { snackbar.showSnackbar(message) }
                    onDismiss()
                },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).height(56.dp),
                large = true,
                enabled = goals.isNotEmpty(),
            )
        }
    }
}

/** Lets a child run wider than the sheet's 24 dp side padding (the designs' 16 dp rows). */
private fun Modifier.bleed(each: Dp) = layout { measurable, constraints ->
    val extra = (each * 2).roundToPx()
    val placeable = measurable.measure(constraints.copy(minWidth = constraints.minWidth + extra, maxWidth = constraints.maxWidth + extra))
    layout(constraints.maxWidth, placeable.height) { placeable.place(-extra / 2, 0) }
}

@Composable
private fun GoalRows(goals: MutableList<DailyGoal>, unitSystem: UnitSystem, modifier: Modifier, onTargetEdited: (GoalKind) -> Unit) {
    val density = LocalDensity.current
    val slot = with(density) { (76.dp + 8.dp).toPx() }
    var dragging by remember { mutableStateOf<GoalKind?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        goals.forEach { goal ->
            key(goal.kind) {
                val isDragging = dragging == goal.kind
                GoalRow(
                    goal = goal,
                    unitSystem = unitSystem,
                    canRemove = goals.size > 1,
                    modifier = Modifier.zIndex(if (isDragging) 1f else 0f).graphicsLayer { translationY = if (isDragging) offset else 0f },
                    grip = Modifier.pointerInput(goal.kind) {
                        detectDragGestures(
                            onDragStart = {
                                dragging = goal.kind
                                offset = 0f
                            },
                            onDragEnd = {
                                dragging = null
                                offset = 0f
                            },
                            onDragCancel = {
                                dragging = null
                                offset = 0f
                            },
                        ) { change, amount ->
                            change.consume()
                            offset += amount.y
                            val i = goals.indexOfFirst { it.kind == goal.kind }
                            if (offset > slot / 2 && i in 0 until goals.lastIndex) {
                                goals.add(i + 1, goals.removeAt(i))
                                offset -= slot
                            } else if (offset < -slot / 2 && i > 0) {
                                goals.add(i - 1, goals.removeAt(i))
                                offset += slot
                            }
                        }
                    },
                    onChange = { target ->
                        onTargetEdited(goal.kind)
                        goals.indexOfFirst { it.kind == goal.kind }.takeIf { it >= 0 }?.let { goals[it] = goal.copy(target = target) }
                    },
                    onRemove = { goals.removeAll { it.kind == goal.kind } },
                )
            }
        }
    }
}

@Composable
private fun GoalRow(goal: DailyGoal, unitSystem: UnitSystem, canRemove: Boolean, modifier: Modifier, grip: Modifier, onChange: (Int) -> Unit, onRemove: () -> Unit) {
    val c = Omb.colors
    val kind = goal.kind
    val (disc, onDisc) = kind.discColors()
    val reorder = stringResource(R.string.today_goals_reorder)
    Row(
        modifier.fillMaxWidth().height(76.dp).clip(RoundedCornerShape(24.dp)).background(c.surfaceContainer).padding(start = 8.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(grip.size(width = 24.dp, height = 48.dp).semantics { contentDescription = reorder }, contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_drag_indicator), null, Modifier.size(20.dp), tint = c.textSecondary)
        }
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(disc), contentAlignment = Alignment.Center) {
            Icon(painterResource(kind.icon()), null, Modifier.size(22.dp), tint = onDisc)
        }
        Column(Modifier.weight(1f)) {
            Text(stringResource(kind.label), style = Omb.text.cardTitle, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(stringResource(kind.unitLabel(unitSystem)), style = Omb.text.rowSub, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(Modifier.height(44.dp).clip(CircleShape).background(c.surface), verticalAlignment = Alignment.CenterVertically) {
            val atMin = goal.target <= kind.min
            if (atMin && canRemove) {
                StepButton(R.drawable.ic_close, stringResource(R.string.today_goals_remove, stringResource(kind.label)), repeat = false, onStep = onRemove)
            } else {
                StepButton(R.drawable.ic_remove, stringResource(R.string.today_goals_less), enabled = !atMin) { onChange((goal.target - kind.step).coerceAtLeast(kind.min)) }
            }
            Text(
                if (kind == GoalKind.STEPS) formatInt(goal.target) else goal.target.toString(),
                style = OmbType.figureM.copy(letterSpacing = 0.sp),
                color = c.text,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(min = 40.dp),
                maxLines = 1,
            )
            StepButton(R.drawable.ic_add, stringResource(R.string.today_goals_more), enabled = goal.target < kind.max) { onChange((goal.target + kind.step).coerceAtMost(kind.max)) }
        }
    }
}

/** A 40×44 stepper button; holding it repeats. A scroll that starts on it changes nothing. */
@Composable
private fun StepButton(icon: Int, description: String, enabled: Boolean = true, repeat: Boolean = true, onStep: () -> Unit) {
    val c = Omb.colors
    val scope = rememberCoroutineScope()
    val step by rememberUpdatedState(onStep)
    val on by rememberUpdatedState(enabled)
    Box(
        Modifier
            .width(40.dp)
            .height(44.dp)
            .semantics {
                contentDescription = description
                role = Role.Button
                if (!enabled) disabled()
                onClick {
                    if (on) step()
                    on
                }
            }
            .pointerInput(repeat) {
                awaitEachGesture {
                    awaitFirstDown()
                    if (!on) return@awaitEachGesture
                    var held = false
                    val job = if (repeat) {
                        scope.launch {
                            delay(450)
                            held = true
                            while (on) {
                                step()
                                delay(70)
                            }
                        }
                    } else {
                        null
                    }
                    val tapped = waitForUpOrCancellation() != null
                    job?.cancel()
                    if (tapped && !held && on) step()
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), null, Modifier.size(20.dp), tint = c.primary.copy(alpha = if (enabled) 1f else 0.35f))
    }
}

@Composable
private fun GoalChip(kind: GoalKind, onClick: () -> Unit) {
    val c = Omb.colors
    Row(
        Modifier
            .height(36.dp)
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, c.textSecondary.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = 10.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(painterResource(kind.icon()), null, Modifier.size(16.dp), tint = c.primary)
        Text(stringResource(kind.label), style = Omb.text.chip.copy(fontWeight = Omb.text.meta.fontWeight), color = c.text)
    }
}

@Composable
private fun ToggleRow(icon: Int, title: String, subtitle: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    val c = Omb.colors
    val alpha = if (enabled) 1f else 0.5f
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(enabled = enabled) { onChange(!checked) }.padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(painterResource(icon), null, Modifier.size(22.dp), tint = c.textSecondary.copy(alpha = alpha))
        Column(Modifier.weight(1f)) {
            Text(title, style = Omb.text.rowTitle.copy(fontWeight = Omb.text.meta.fontWeight), color = c.text.copy(alpha = alpha))
            Text(subtitle, style = Omb.text.rowSub, color = c.textSecondary.copy(alpha = alpha))
        }
        OmbSwitch(checked, onChange, enabled)
    }
}
