package club.touchtech.openmemeband.ui.band

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.placeCursorAtEnd
import androidx.compose.foundation.text.input.selectAll
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.features.AlarmRepeat
import club.touchtech.openmemeband.protocol.features.BandAlarm
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.OmbSwitch
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.Segmented
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.setup.SetupViewModel
import club.touchtech.openmemeband.ui.theme.Omb

@Composable
fun AlarmsScreen(vm: AlarmsViewModel = viewModel(), setup: SetupViewModel = viewModel()) {
    val navigator = nav
    val book by vm.book.collectAsStateWithLifecycle()
    val link by vm.link.collectAsStateWithLifecycle()
    val setupState by setup.state.collectAsStateWithLifecycle()
    val (phase, retry) = rememberListPhase(link, setupState.isReady, book != null)
    val connect = rememberConnectAction(setup)
    var editing by remember { mutableStateOf<BandAlarm?>(null) }
    CollectBandMessages(vm.messages)

    val current = book
    val max = current?.max ?: 0
    val full = current != null && max > 0 && current.alarms.size >= max

    Box(Modifier.fillMaxSize()) {
        PushedScreen(
            title = stringResource(R.string.band_alarms),
            onBack = { navigator.back() },
            actions = { if (current != null && max > 0) CapacityChip(stringResource(R.string.band_capacity, current.alarms.size, max)) },
        ) {
            if (phase != ListPhase.READY || current == null) {
                item {
                    ListStateCard(stringResource(R.string.alarms_title), phase, onConnect = connect) {
                        vm.refresh()
                        retry()
                    }
                }
            } else {
                if (current.alarms.isEmpty()) item { Footnote(stringResource(R.string.alarms_none)) }
                items(current.alarms) { alarm ->
                    AlarmCard(alarm, onEdit = { editing = alarm }, onToggle = { vm.setEnabled(alarm, it) })
                }
                if (full) item { Footnote(stringResource(R.string.band_full, max)) }
                item { Spacer(Modifier.height(72.dp)) }
            }
        }
        if (phase == ListPhase.READY) {
            ExtendedFab(
                stringResource(R.string.band_new_alarm),
                R.drawable.ic_add,
                onClick = { if (full) vm.full(max) else editing = BandAlarm(null, 7, 0, AlarmRepeat.ONCE, 0, enabled = true, smart = false) },
                modifier = Modifier.align(Alignment.BottomEnd).windowInsetsPadding(WindowInsets.navigationBars).padding(end = 16.dp, bottom = 24.dp),
                dimmed = full,
            )
        }
    }

    editing?.let { alarm ->
        AlarmEditorSheet(
            alarm = alarm,
            onSave = {
                if (alarm.id == null || it != alarm) vm.save(it)
                editing = null
            },
            onDelete = {
                vm.delete(alarm)
                editing = null
            },
            onDismiss = { editing = null },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AlarmCard(alarm: BandAlarm, onEdit: () -> Unit, onToggle: (Boolean) -> Unit) {
    val c = Omb.colors
    val on = alarm.enabled
    val fg = if (on) c.onPrimaryContainer else c.textSecondary
    val clock = clockText(alarm.hour, alarm.minute, is24Hour(), locale())
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(if (on) c.primaryContainer else c.surfaceContainer)
            .clickable(onClick = onEdit)
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(clock.time, style = BandType.alarmTime, color = fg)
                if (clock.amPm != null) Text(" " + clock.amPm, style = Omb.text.figureM, color = fg, modifier = Modifier.padding(bottom = 4.dp))
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                alarmRepeatText(alarm)?.let { Text(it, style = Omb.text.chip.copy(fontWeight = Omb.text.meta.fontWeight), color = fg) }
                if (alarm.smart) IconChip(stringResource(R.string.alarms_smart), R.drawable.ic_bedtime, c.surface, c.onPrimaryContainer)
                if (alarm.repeat == AlarmRepeat.OTHER) IconChip(stringResource(R.string.alarms_other), null, c.sunContainer, c.onSunContainer)
            }
        }
        OmbSwitch(on, onToggle)
    }
}

// ------------------------------------------------------------------ Editor

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AlarmEditorSheet(alarm: BandAlarm, onSave: (BandAlarm) -> Unit, onDelete: () -> Unit, onDismiss: () -> Unit) {
    val is24 = is24Hour()
    val loc = locale()
    var hour by remember { mutableIntStateOf(alarm.hour.coerceIn(0, 23)) }
    var minute by remember { mutableIntStateOf(alarm.minute.coerceIn(0, 59)) }
    var repeat by remember { mutableStateOf(alarm.repeat) }
    var mask by remember { mutableIntStateOf(alarm.dayMask()) }
    var smart by remember { mutableStateOf(alarm.smart) }
    var confirmDelete by remember { mutableStateOf(false) }

    fun pick(mode: AlarmRepeat) {
        repeat = mode
        mask = when (mode) {
            AlarmRepeat.DAILY -> ALL_DAYS
            AlarmRepeat.MON_TO_FRI -> WEEKDAYS
            AlarmRepeat.ONCE -> 0
            else -> mask
        }
    }

    fun toggle(bit: Int) {
        mask = mask xor bit
        repeat = when (mask) {
            0 -> AlarmRepeat.ONCE
            ALL_DAYS -> AlarmRepeat.DAILY
            WEEKDAYS -> AlarmRepeat.MON_TO_FRI
            else -> AlarmRepeat.CUSTOM
        }
    }

    OmbSheet(onDismiss) {
        Text(stringResource(if (alarm.id == null) R.string.alarms_new else R.string.alarms_edit), style = BandType.sheetTitle, color = Omb.colors.text)
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val shownHour = if (is24) hour else (hour % 12).let { if (it == 0) 12 else it }
                TimeBox(
                    value = shownHour,
                    range = if (is24) 0..23 else 1..12,
                    label = stringResource(R.string.band_hour),
                    onValue = { h -> hour = if (is24) h else (h % 12) + if (hour >= 12) 12 else 0 },
                )
                Text(":", style = BandType.editorTime.copy(fontSize = BandType.editorTime.fontSize * 0.875f), color = Omb.colors.text)
                TimeBox(value = minute, range = 0..59, label = stringResource(R.string.band_minute), onValue = { minute = it })
            }
            if (!is24) {
                val am = clockText(9, 0, false, loc).amPm ?: "AM"
                val pm = clockText(21, 0, false, loc).amPm ?: "PM"
                Segmented(listOf(false to am, true to pm), hour >= 12, { pmOn -> hour = hour % 12 + if (pmOn) 12 else 0 })
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionTitle(stringResource(R.string.band_repeat), Modifier.padding(top = 0.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ChoiceChip(stringResource(R.string.alarms_once), repeat == AlarmRepeat.ONCE) { pick(AlarmRepeat.ONCE) }
                ChoiceChip(stringResource(R.string.band_every_day), repeat == AlarmRepeat.DAILY) { pick(AlarmRepeat.DAILY) }
                ChoiceChip(stringResource(R.string.band_mon_fri), repeat == AlarmRepeat.MON_TO_FRI) { pick(AlarmRepeat.MON_TO_FRI) }
                ChoiceChip(stringResource(R.string.band_custom), repeat == AlarmRepeat.CUSTOM) { pick(AlarmRepeat.CUSTOM) }
            }
            DayCircles(mask, loc, ::toggle)
            if (repeat == AlarmRepeat.OTHER) Footnote(stringResource(R.string.band_alarm_other_note))
        }
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(Omb.colors.surfaceContainer)
                .clickable { smart = !smart }
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.alarms_smart), style = Omb.text.rowTitle, color = Omb.colors.text)
                Text(stringResource(R.string.band_smart_sub), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
            }
            OmbSwitch(smart, { smart = it })
        }
        SheetActions(
            onDelete = if (alarm.id != null) ({ confirmDelete = true }) else null,
            onCancel = onDismiss,
            saveEnabled = repeat != AlarmRepeat.CUSTOM || mask != 0,
            onSave = {
                onSave(
                    alarm.copy(
                        hour = hour,
                        minute = minute,
                        repeat = repeat,
                        rawRepeat = alarm.rawRepeat, // only used for OTHER
                        days = when (repeat) {
                            AlarmRepeat.OTHER -> alarm.days
                            AlarmRepeat.CUSTOM -> mask
                            else -> 0
                        },
                        smart = smart,
                        enabled = true,
                    ),
                )
            },
        )
    }

    if (confirmDelete) {
        ConfirmDialog(
            question = stringResource(R.string.band_delete_alarm_q, clockText(alarm.hour, alarm.minute, is24, loc).toString()),
            confirm = stringResource(R.string.alarms_delete),
            onConfirm = {
                confirmDelete = false
                onDelete()
            },
            onDismiss = { confirmDelete = false },
        )
    }
}

/** A 128×104 hour or minute box you type into; outlined in primary while focused. */
@Composable
internal fun TimeBox(value: Int, range: IntRange, label: String, onValue: (Int) -> Unit) {
    val c = Omb.colors
    var focused by remember { mutableStateOf(false) }
    val field = remember { TextFieldState("%02d".format(value)) }
    val current by rememberUpdatedState(value)
    val report by rememberUpdatedState(onValue)
    // Shown as two digits again whenever the value changes, typed or from outside.
    LaunchedEffect(value) { field.setTextAndPlaceCursorAtEnd("%02d".format(value)) }
    LaunchedEffect(field) {
        snapshotFlow { field.text.toString() }.collect { typed ->
            typed.toIntOrNull()?.takeIf { it in range && it != current }?.let(report)
        }
    }
    val shape = RoundedCornerShape(20.dp)
    Box(
        Modifier
            .width(128.dp)
            .height(104.dp)
            .clip(shape)
            .background(if (focused) c.primaryContainer else c.surfaceContainer)
            .then(if (focused) Modifier.border(BorderStroke(2.dp, c.primary), shape) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        BasicTextField(
            state = field,
            // Digits only, the last two typed, cursor kept at the end.
            inputTransformation = {
                val digits = asCharSequence().filter(Char::isDigit).takeLast(2).toString()
                if (digits != asCharSequence().toString()) replace(0, length, digits)
                placeCursorAtEnd()
            },
            lineLimits = TextFieldLineLimits.SingleLine,
            textStyle = BandType.editorTime.copy(color = if (focused) c.onPrimaryContainer else c.text, textAlign = TextAlign.Center),
            cursorBrush = SolidColor(c.primary),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Next),
            modifier = Modifier
                .fillMaxWidth()
                .semantics { contentDescription = label }
                .onFocusChanged {
                    focused = it.isFocused
                    if (it.isFocused) field.edit { selectAll() } else field.setTextAndPlaceCursorAtEnd("%02d".format(value))
                },
        )
    }
}
