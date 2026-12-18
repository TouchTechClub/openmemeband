package club.touchtech.openmemeband.ui.band

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.features.AlarmRepeat
import club.touchtech.openmemeband.protocol.features.BandAlarm
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.OmbSwitch
import club.touchtech.openmemeband.ui.components.OmbTimePickerDialog
import club.touchtech.openmemeband.ui.components.PushedScreen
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
    var pickingNewTime by remember { mutableStateOf(false) }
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
                onClick = { if (full) vm.full(max) else pickingNewTime = true },
                modifier = Modifier.align(Alignment.BottomEnd).windowInsetsPadding(WindowInsets.navigationBars).padding(end = 16.dp, bottom = 24.dp),
                dimmed = full,
            )
        }
    }

    // A new alarm starts with the time picker; the sheet with repeat and smart wake follows.
    if (pickingNewTime) {
        OmbTimePickerDialog(
            hour = NEW_ALARM_HOUR,
            minute = 0,
            onPick = { h, m ->
                pickingNewTime = false
                editing = BandAlarm(null, h, m, AlarmRepeat.ONCE, 0, enabled = true, smart = false)
            },
            onDismiss = { pickingNewTime = false },
        )
    }

    editing?.let { alarm ->
        // Keyed by the alarm, so the sheet always starts from the alarm that was tapped.
        key(alarm) {
            AlarmEditorSheet(
                alarm = alarm,
                onSave = {
                    vm.save(it)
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
}

/** The hour the time picker opens on for a new alarm. */
private const val NEW_ALARM_HOUR = 7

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

/**
 * The alarm editor. Its fields start from [alarm] as the band has it; the time is changed with the
 * system-style time picker. An existing alarm can only be saved once something differs from it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AlarmEditorSheet(alarm: BandAlarm, onSave: (BandAlarm) -> Unit, onDelete: () -> Unit, onDismiss: () -> Unit) {
    val is24 = is24Hour()
    val loc = locale()
    var hour by remember(alarm) { mutableIntStateOf(alarm.hour.coerceIn(0, 23)) }
    var minute by remember(alarm) { mutableIntStateOf(alarm.minute.coerceIn(0, 59)) }
    var repeat by remember(alarm) { mutableStateOf(alarm.repeat) }
    var mask by remember(alarm) { mutableIntStateOf(alarm.dayMask()) }
    var smart by remember(alarm) { mutableStateOf(alarm.smart) }
    var pickingTime by remember { mutableStateOf(false) }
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

    // The alarm as the sheet has it now. Saving switches it on, as setting an alarm does.
    val draft = alarm.copy(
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
    )
    // What the band has, in the same form: a custom alarm's days masked the way the sheet shows them.
    val asSaved = alarm.copy(
        hour = alarm.hour.coerceIn(0, 23),
        minute = alarm.minute.coerceIn(0, 59),
        days = when (alarm.repeat) {
            AlarmRepeat.OTHER -> alarm.days
            AlarmRepeat.CUSTOM -> alarm.dayMask()
            else -> 0
        },
        enabled = true,
    )
    val changed = alarm.id == null || draft != asSaved
    val valid = repeat != AlarmRepeat.CUSTOM || mask != 0

    OmbSheet(onDismiss) {
        Text(stringResource(if (alarm.id == null) R.string.alarms_new else R.string.alarms_edit), style = BandType.sheetTitle, color = Omb.colors.text)
        val clock = clockText(hour, minute, is24, loc)
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(Omb.colors.surfaceContainer)
                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.set_pick_time)) { pickingTime = true }
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.Bottom) {
                Text(clock.time, style = BandType.editorTime, color = Omb.colors.text, maxLines = 1)
                if (clock.amPm != null) {
                    Text(" " + clock.amPm, style = Omb.text.figureM, color = Omb.colors.text, maxLines = 1, modifier = Modifier.padding(bottom = 14.dp))
                }
            }
            Icon(painterResource(R.drawable.ic_edit), null, Modifier.size(22.dp), tint = Omb.colors.primary)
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
            saveEnabled = valid && changed,
            onSave = { onSave(draft) },
        )
    }

    if (pickingTime) {
        OmbTimePickerDialog(
            hour = hour,
            minute = minute,
            onPick = { h, m ->
                hour = h
                minute = m
                pickingTime = false
            },
            onDismiss = { pickingTime = false },
            is24Hour = is24,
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
