package club.touchtech.openmemeband.ui.band

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.TaskBook
import club.touchtech.openmemeband.features.TaskDuplicates
import club.touchtech.openmemeband.protocol.features.BandTask
import club.touchtech.openmemeband.protocol.features.TaskDraft
import club.touchtech.openmemeband.protocol.features.TaskRepeat
import club.touchtech.openmemeband.protocol.features.Tasks
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.OmbDialog
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.OmbTimePickerDialog
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.SwitchListRow
import club.touchtech.openmemeband.ui.lists.PickDateDialog
import club.touchtech.openmemeband.ui.lists.PickerField
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.setup.SetupViewModel
import club.touchtech.openmemeband.ui.theme.Omb
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * The band's task list, edited directly: the band is the only store. Reminders and to-dos are the
 * same list on the band (called "Tasks" on bands with the to-do capability), so this
 * one screen shows every entry, with a tick where the band keeps a done state.
 */
@Composable
fun TasksScreen(vm: TasksViewModel = viewModel(), setup: SetupViewModel = viewModel()) {
    val navigator = nav
    val book by vm.book.collectAsStateWithLifecycle()
    val link by vm.link.collectAsStateWithLifecycle()
    val setupState by setup.state.collectAsStateWithLifecycle()
    val (phase, retry) = rememberListPhase(link, setupState.isReady, book != null)
    val connect = rememberConnectAction(setup)
    var editing by remember { mutableStateOf<Editing?>(null) }
    var confirmDupes by remember { mutableStateOf(false) }
    val cleaning by vm.cleaning.collectAsStateWithLifecycle()
    val now = rememberNow(60_000L)
    CollectBandMessages(vm.messages)

    val current = book
    val full = current != null && current.max > 0 && current.tasks.size >= current.max
    // Open ones soonest first (no time, or past and not repeating, after them in the band's order); done ones last.
    val sorted = remember(current, now) {
        current?.tasks.orEmpty().map { it to it.nextFire(now) }.sortedWith(compareBy(nullsLast()) { it.second?.toInstant() })
    }
    val open = sorted.filter { !it.first.done }
    val done = sorted.filter { it.first.done }.map { it.first }
    val next = open.firstOrNull { it.second != null }?.first
    val dupes = remember(current) { current?.tasks?.let { TaskDuplicates.groups(it, ZoneId.systemDefault()) }.orEmpty() }
    val extraCount = dupes.sumOf { it.size - 1 }

    Box(Modifier.fillMaxSize()) {
        PushedScreen(title = stringResource(R.string.band_tasks_title), onBack = { navigator.back() }) {
            if (phase != ListPhase.READY || current == null) {
                item {
                    ListStateCard(stringResource(R.string.band_tasks_title), phase, onConnect = connect) {
                        vm.refresh()
                        retry()
                    }
                }
            } else {
                if (current.tasks.isEmpty()) item { Footnote(stringResource(R.string.band_tasks_none)) }
                if (extraCount > 0) item(key = "dupes") { DuplicatesCard(extraCount, cleaning) { confirmDupes = true } }
                if (next != null) item(key = "next") { NextUpCard(next) { editing = Editing(next) } }
                val rest = open.map { it.first }.filter { it !== next }
                if (rest.isNotEmpty()) {
                    item(key = "open") {
                        RowGroup {
                            rest.forEach { t -> row { TaskRow(t, current, onTick = { vm.setDone(t, it) }) { editing = Editing(t) } } }
                        }
                    }
                }
                if (done.isNotEmpty()) {
                    item(key = "doneTitle") { SectionTitle(stringResource(R.string.band_tasks_done)) }
                    item(key = "done") {
                        RowGroup {
                            done.forEach { t -> row { TaskRow(t, current, onTick = { vm.setDone(t, it) }) { editing = Editing(t) } } }
                        }
                    }
                }
                if (full) item { Footnote(stringResource(R.string.band_full, current.max)) }
                item { Spacer(Modifier.height(72.dp)) }
            }
        }
        if (phase == ListPhase.READY && current != null) {
            ExtendedFab(
                stringResource(R.string.band_task_new),
                R.drawable.ic_add,
                onClick = { if (full) vm.full(current.max) else editing = Editing(null) },
                modifier = Modifier.align(Alignment.BottomEnd).windowInsetsPadding(WindowInsets.navigationBars).padding(end = 16.dp, bottom = 24.dp),
                dimmed = full,
            )
        }
    }

    if (confirmDupes) {
        DuplicatesDialog(
            groups = dupes,
            onConfirm = {
                confirmDupes = false
                vm.removeDuplicates()
            },
            onDismiss = { confirmDupes = false },
        )
    }

    val e = editing
    if (e != null && current != null) {
        TaskEditorSheet(
            task = e.task,
            withoutTime = current.tickable,
            titleMax = if (current.tickable) Tasks.TITLE_MAX else Tasks.REMINDER_TITLE_MAX,
            onSave = { draft ->
                if (e.task == null || !draft.sameAs(e.task.draft)) vm.save(e.task, draft)
                editing = null
            },
            onDelete = {
                e.task?.let(vm::delete)
                editing = null
            },
            onDismiss = { editing = null },
        )
    }
}

/** What the editor sheet is open for: [task] null is a new one. */
private class Editing(val task: BandTask?)

/** "12 duplicate tasks · Remove": shown while the band holds copies of a task. */
@Composable
private fun DuplicatesCard(count: Int, working: Boolean, onRemove: () -> Unit) {
    val c = Omb.colors
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(c.primaryContainer).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        IconTile(R.drawable.ic_content_copy, container = c.surface, content = c.onPrimaryContainer)
        Column(Modifier.weight(1f)) {
            Text(pluralStringResource(R.plurals.band_dupes_title, count, count), style = Omb.text.tileLabel, color = c.onPrimaryContainer)
            Text(stringResource(R.string.band_dupes_sub), style = Omb.text.rowSub, color = c.onPrimaryContainer)
        }
        PillButton(
            stringResource(if (working) R.string.band_dupes_removing else R.string.band_dupes_remove),
            onRemove,
            enabled = !working,
        )
    }
}

/** Confirms the cleanup: how many go, which tasks they're copies of, and what counts as a copy. */
@Composable
private fun DuplicatesDialog(groups: List<List<BandTask>>, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val c = Omb.colors
    val count = groups.sumOf { it.size - 1 }
    val shown = 6
    OmbDialog(
        onDismiss = onDismiss,
        title = { Text(pluralStringResource(R.plurals.band_dupes_q, count, count), style = Omb.text.cardTitle, color = c.text) },
        confirmButton = { PillButton(pluralStringResource(R.plurals.band_dupes_confirm, count, count), onConfirm, style = PillStyle.TEXT, content = c.onRoseContainer) },
        dismissButton = { PillButton(stringResource(R.string.cancel), onDismiss, style = PillStyle.TEXT) },
    ) {
        Column(
            Modifier.fillMaxWidth().clip(OmbShapes.inner).background(c.surfaceContainer).padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            groups.take(shown).forEach { group ->
                val r = group.first()
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        TaskTitle(r, Omb.text.chip, if (r.title.isBlank()) c.textSecondary else c.text)
                        taskSubtitle(r)?.let { Text(it, style = Omb.text.meta, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                    Text(stringResource(R.string.band_dupes_group, group.size), style = Omb.text.meta.copy(fontWeight = Omb.text.chip.fontWeight), color = c.textSecondary)
                }
            }
            if (groups.size > shown) Text(stringResource(R.string.band_dupes_more, groups.size - shown), style = Omb.text.meta, color = c.textSecondary)
        }
        Text(stringResource(R.string.band_dupes_explain), style = Omb.text.rowSub, color = c.textSecondary)
    }
}

@Composable
private fun NextUpCard(t: BandTask, onClick: () -> Unit) {
    val c = Omb.colors
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(32.dp))
            .background(c.sunContainer)
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(stringResource(R.string.band_next_up).uppercase(), style = Omb.text.eyebrow, color = c.onSunContainer)
        TaskTitle(t, Omb.text.cardTitle.copy(fontSize = 24.sp), c.onSunContainer)
        reminderWhen(t, longRepeat = true)?.let { Text(it, style = Omb.text.rowTitle.copy(fontSize = 15.sp), color = c.onSunContainer) }
    }
}

@Composable
private fun TaskTitle(t: BandTask, style: TextStyle, color: Color) {
    if (t.title.isBlank()) {
        Text(stringResource(R.string.band_task_untitled), style = style.copy(fontStyle = FontStyle.Italic), color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
    } else {
        Text(
            t.title,
            style = style.copy(textDecoration = if (t.done) TextDecoration.LineThrough else null),
            color = color,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** When it rings and what else it holds: "Weekly · Mon, Wed · 16:00 · 3 sub-items". */
@Composable
private fun taskSubtitle(t: BandTask): String? {
    val parts = listOfNotNull(
        reminderWhen(t),
        if (t.checklistItems > 0) stringResource(R.string.band_task_checklist, t.checklistItems) else null,
    )
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

@Composable
private fun TaskRow(t: BandTask, book: TaskBook, onTick: (Boolean) -> Unit, onClick: () -> Unit) {
    val c = Omb.colors
    val repeats = t.repeat != TaskRepeat.ONCE && t.repeat != TaskRepeat.OTHER && t.repeat != TaskRepeat.NO_TIME
    val tick = book.canTick(t)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 68.dp)
            .clickable(onClick = onClick)
            .padding(start = if (tick) 8.dp else 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (tick) 8.dp else 12.dp),
    ) {
        if (tick) TickBox(t.done, onTick) else IconTile(if (repeats) R.drawable.ic_repeat else R.drawable.ic_event_note)
        Column(Modifier.weight(1f)) {
            TaskTitle(t, Omb.text.rowTitle, if (t.title.isBlank() || t.done) c.textSecondary else c.text)
            taskSubtitle(t)?.let { Text(it, style = Omb.text.rowSub, color = c.textSecondary) }
        }
        Icon(painterResource(R.drawable.ic_chevron_right), null, tint = c.textSecondary)
    }
}

/** A 48 dp touch target with a 24 dp round tick. */
@Composable
private fun TickBox(done: Boolean, onTick: (Boolean) -> Unit) {
    val c = Omb.colors
    val label = stringResource(R.string.band_task_tick)
    val state = stringResource(if (done) R.string.band_task_state_done else R.string.band_task_state_open)
    Box(
        Modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(role = Role.Checkbox) { onTick(!done) }
            .semantics {
                contentDescription = label
                stateDescription = state
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(24.dp)
                .clip(CircleShape)
                .then(if (done) Modifier.background(c.primary) else Modifier.border(BorderStroke(2.dp, c.textSecondary), CircleShape)),
            contentAlignment = Alignment.Center,
        ) {
            if (done) Icon(painterResource(R.drawable.ic_check), null, Modifier.size(16.dp), tint = c.onPrimary)
        }
    }
}

// ------------------------------------------------------------------ Editor

/**
 * Title, and when the band buzzes: date, time and repeat. [withoutTime] offers "Remind me" off (a
 * task without a time), which only bands with the to-do capability keep. Saving hands back a draft;
 * the band's other fields (done state, sub-items, where it came from) are kept by the edit itself.
 */
@Composable
private fun TaskEditorSheet(
    task: BandTask?,
    withoutTime: Boolean,
    titleMax: Int,
    onSave: (TaskDraft) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val c = Omb.colors
    val zone = ZoneId.systemDefault()
    val local = (task?.start ?: nextHour()).atZone(zone)
    val is24 = is24Hour()
    val loc = locale()
    val initialRepeat = task?.repeat ?: TaskRepeat.ONCE
    var title by remember { mutableStateOf(task?.title.orEmpty().take(maxOf(titleMax, task?.title?.length ?: 0))) }
    var remind by remember { mutableStateOf(!withoutTime || task == null || task.start != null) }
    var date by remember { mutableStateOf(local.toLocalDate()) }
    var time by remember { mutableStateOf(local.toLocalTime().withSecond(0).withNano(0)) }
    // The editor offers Once / Weekly / Monthly / Yearly; every day is Weekly with all seven days.
    var repeat by remember {
        mutableStateOf(
            when (initialRepeat) {
                TaskRepeat.DAILY -> TaskRepeat.WEEKLY
                TaskRepeat.NO_TIME -> TaskRepeat.ONCE
                else -> initialRepeat
            },
        )
    }
    var days by remember {
        mutableIntStateOf(
            when (initialRepeat) {
                TaskRepeat.DAILY -> ALL_DAYS
                TaskRepeat.WEEKLY -> (task?.days?.and(ALL_DAYS))?.takeIf { it != 0 } ?: local.dayOfWeek.bit()
                else -> date.dayOfWeek.bit()
            },
        )
    }
    var pickingDate by remember { mutableStateOf(false) }
    var pickingTime by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    OmbSheet(onDismiss) {
        Text(stringResource(if (task == null) R.string.band_task_new else R.string.band_task_edit), style = BandType.sheetTitle, color = c.text)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            CodeField(stringResource(R.string.band_task_field), title, { title = it.take(titleMax) }, capitalization = KeyboardCapitalization.Sentences)
            Text(
                "${title.length} / $titleMax",
                style = Omb.text.meta,
                color = c.textSecondary,
                modifier = Modifier.align(Alignment.End).padding(end = 4.dp),
            )
        }
        if (withoutTime) {
            RowGroup { row { SwitchListRow(stringResource(R.string.band_task_remind), stringResource(R.string.band_task_remind_sub), checked = remind) { remind = it } } }
        }
        if (remind) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PickerField(stringResource(R.string.band_starts), shortDate(date), R.drawable.ic_calendar_today, { pickingDate = true }, Modifier.weight(1f))
                PickerField(stringResource(R.string.band_at), clockText(time.hour, time.minute, is24, loc).toString(), R.drawable.ic_schedule, { pickingTime = true }, Modifier.weight(1f))
            }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SectionTitle(stringResource(R.string.band_repeat), Modifier.padding(top = 0.dp))
                WideSegmented(
                    listOf(
                        TaskRepeat.ONCE to stringResource(R.string.alarms_once),
                        TaskRepeat.WEEKLY to stringResource(R.string.rem_weekly),
                        TaskRepeat.MONTHLY to stringResource(R.string.rem_monthly),
                        TaskRepeat.YEARLY to stringResource(R.string.rem_yearly),
                    ),
                    repeat,
                ) { repeat = it }
                if (repeat == TaskRepeat.WEEKLY) DayCircles(days, loc) { bit -> days = days xor bit }
                if (repeat == TaskRepeat.OTHER) Footnote(stringResource(R.string.band_task_other_note))
            }
        }
        if (task != null && task.checklistItems > 0) Footnote(stringResource(R.string.band_task_checklist_note))
        SheetActions(
            onDelete = if (task != null) ({ confirmDelete = true }) else null,
            onCancel = onDismiss,
            saveEnabled = !remind || repeat != TaskRepeat.WEEKLY || days and ALL_DAYS != 0,
            onSave = {
                if (!remind) {
                    onSave(TaskDraft(title.trim(), null, TaskRepeat.NO_TIME, 0))
                    return@SheetActions
                }
                var day = date
                // Weekly: start on the first chosen weekday, so the band doesn't also ring on a day not picked.
                if (repeat == TaskRepeat.WEEKLY) {
                    while (days and day.dayOfWeek.bit() == 0) day = day.plusDays(1)
                }
                val weeklyAll = repeat == TaskRepeat.WEEKLY && days and ALL_DAYS == ALL_DAYS
                val mode = if (weeklyAll) TaskRepeat.DAILY else repeat
                onSave(
                    TaskDraft(
                        title = title.trim(),
                        start = day.atTime(LocalTime.of(time.hour, time.minute)).atZone(zone).toInstant(),
                        repeat = mode,
                        days = when (mode) {
                            TaskRepeat.WEEKLY -> days and ALL_DAYS
                            TaskRepeat.OTHER -> task?.days ?: 0
                            else -> 0
                        },
                    ),
                )
            },
        )
    }

    if (pickingDate) PickDateDialog(date, { date = it }, { pickingDate = false })
    if (pickingTime) {
        OmbTimePickerDialog(
            hour = time.hour,
            minute = time.minute,
            is24Hour = is24,
            onPick = { h, m ->
                time = LocalTime.of(h, m)
                pickingTime = false
            },
            onDismiss = { pickingTime = false },
        )
    }

    if (confirmDelete && task != null) {
        ConfirmDialog(
            question = stringResource(R.string.band_delete_task_q, task.title.ifBlank { stringResource(R.string.band_task_untitled) }),
            confirm = stringResource(R.string.alarms_delete),
            onConfirm = {
                confirmDelete = false
                onDelete()
            },
            onDismiss = { confirmDelete = false },
        )
    }
}

/** A new task's first ring: the next full hour. */
private fun nextHour() = ZonedDateTime.now().plusHours(1).withMinute(0).withSecond(0).withNano(0).toInstant()

/** The editor's full-width segmented choice (Once / Weekly / Monthly / Yearly). */
@Composable
private fun <T> WideSegmented(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    val c = Omb.colors
    Row(Modifier.fillMaxWidth().clip(CircleShape).background(c.surfaceContainer).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        options.forEach { (value, label) ->
            val on = value == selected
            Box(
                Modifier
                    .weight(1f)
                    .height(36.dp)
                    .clip(CircleShape)
                    .background(if (on) c.primary else Color.Transparent)
                    .clickable(role = Role.Tab) { onSelect(value) },
                contentAlignment = Alignment.Center,
            ) {
                Text(label, style = Omb.text.chip, color = if (on) c.onPrimary else c.text, maxLines = 1)
            }
        }
    }
}
