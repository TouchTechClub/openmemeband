package club.touchtech.openmemeband.ui.lists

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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.protocol.features.PhoneTodo
import club.touchtech.openmemeband.protocol.features.Todos
import club.touchtech.openmemeband.ui.band.BandType
import club.touchtech.openmemeband.ui.band.CapacityChip
import club.touchtech.openmemeband.ui.band.CollectBandMessages
import club.touchtech.openmemeband.ui.band.ConfirmDialog
import club.touchtech.openmemeband.ui.band.ExtendedFab
import club.touchtech.openmemeband.ui.band.clockText
import club.touchtech.openmemeband.ui.band.is24Hour
import club.touchtech.openmemeband.ui.band.locale
import club.touchtech.openmemeband.ui.band.shortDate
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.SwitchListRow
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** The in-app to-do list, kept on the phone and synced both ways with the band's to-dos. */
@Composable
fun TodoScreen(vm: TodoViewModel = viewModel()) {
    val navigator = nav
    val book by vm.book.collectAsStateWithLifecycle()
    val link by vm.link.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<PhoneTodo?>(null) }
    var adding by remember { mutableStateOf(false) }
    CollectBandMessages(vm.messages)

    val open = book.items.filter { !it.done }.sortedBy { it.modified }
    val done = book.items.filter { it.done }.sortedByDescending { it.modified }
    val connected = link is LinkState.Connected

    Box(Modifier.fillMaxSize()) {
        PushedScreen(
            title = stringResource(R.string.todo_title),
            onBack = { navigator.back() },
            actions = { CapacityChip(stringResource(R.string.todo_capacity, open.size, Todos.MAX_OPEN)) },
        ) {
            item {
                Footnote(
                    stringResource(
                        when {
                            !connected -> R.string.todo_sync_later
                            !book.bandRead -> R.string.todo_syncing
                            else -> R.string.todo_synced
                        },
                    ),
                )
            }
            if (book.items.isEmpty()) item { Footnote(stringResource(R.string.todo_none)) }
            if (open.isNotEmpty()) {
                item(key = "open") {
                    RowGroup { open.forEach { t -> row { TodoRow(t, { vm.setDone(t, it) }) { editing = t } } } }
                }
            }
            if (done.isNotEmpty()) {
                item(key = "done-title") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SectionTitle(stringResource(R.string.todo_done), Modifier.weight(1f))
                        PillButton(stringResource(R.string.todo_clear_done), vm::clearDone, style = PillStyle.TEXT)
                    }
                }
                item(key = "done") {
                    RowGroup { done.forEach { t -> row { TodoRow(t, { vm.setDone(t, it) }) { editing = t } } } }
                }
            }
            item { Footnote(stringResource(R.string.todo_note, Todos.MAX_OPEN)) }
            item { Spacer(Modifier.height(72.dp)) }
        }
        ExtendedFab(
            stringResource(R.string.todo_new),
            R.drawable.ic_add,
            onClick = { adding = true },
            modifier = Modifier.align(Alignment.BottomEnd).windowInsetsPadding(WindowInsets.navigationBars).padding(end = 16.dp, bottom = 24.dp),
        )
    }

    if (adding) {
        TodoEditorSheet(null, onSave = { title, at ->
            adding = false
            vm.add(title, at)
        }, onDelete = {}, onDismiss = { adding = false })
    }
    editing?.let { t ->
        TodoEditorSheet(t, onSave = { title, at ->
            editing = null
            if (title != t.title || at != t.remindAt) vm.edit(t, title, t.done, at)
        }, onDelete = {
            editing = null
            vm.delete(t)
        }, onDismiss = { editing = null })
    }
}

@Composable
private fun TodoRow(t: PhoneTodo, onTick: (Boolean) -> Unit, onClick: () -> Unit) {
    val c = Omb.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp).clickable(onClick = onClick).padding(start = 8.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TickBox(t.done, onTick)
        Column(Modifier.weight(1f)) {
            Text(
                t.title.ifBlank { stringResource(R.string.todo_untitled) },
                style = Omb.text.rowTitle.copy(textDecoration = if (t.done) TextDecoration.LineThrough else null),
                color = if (t.done) c.textSecondary else c.text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            todoSubtitle(t)?.let { Text(it, style = Omb.text.rowSub, color = c.textSecondary) }
        }
    }
}

@Composable
private fun todoSubtitle(t: PhoneTodo): String? {
    val parts = mutableListOf<String>()
    if (!t.alarmEditable) {
        parts += stringResource(R.string.todo_repeats)
    } else {
        t.remindAt?.let { parts += whenText(it) }
    }
    if (t.checklistItems > 0) parts += stringResource(R.string.todo_checklist, t.checklistItems)
    if (t.bandId == null) parts += stringResource(R.string.todo_not_on_band)
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

@Composable
private fun whenText(at: Instant): String {
    val z = at.atZone(ZoneId.systemDefault())
    return "${shortDate(z.toLocalDate())}, ${clockText(z.hour, z.minute, is24Hour(), locale())}"
}

/** A 48 dp touch target with a 24 dp round tick. */
@Composable
private fun TickBox(done: Boolean, onTick: (Boolean) -> Unit) {
    val c = Omb.colors
    val label = stringResource(R.string.todo_tick)
    val state = stringResource(if (done) R.string.todo_state_done else R.string.todo_state_open)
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

@Composable
private fun TodoEditorSheet(todo: PhoneTodo?, onSave: (String, Instant?) -> Unit, onDelete: () -> Unit, onDismiss: () -> Unit) {
    val c = Omb.colors
    val zone = ZoneId.systemDefault()
    val is24 = is24Hour()
    val loc = locale()
    val start = (todo?.remindAt?.atZone(zone) ?: ZonedDateTime.now(zone).plusHours(1).withMinute(0))
    var title by remember { mutableStateOf(todo?.title.orEmpty().take(Todos.TITLE_MAX)) }
    var remind by remember { mutableStateOf(todo?.remindAt != null) }
    var date by remember { mutableStateOf(start.toLocalDate()) }
    var time by remember { mutableStateOf(LocalTime.of(start.hour, start.minute)) }
    var pickingDate by remember { mutableStateOf(false) }
    var pickingTime by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val editableAlarm = todo?.alarmEditable ?: true

    OmbSheet(onDismiss) {
        Text(stringResource(if (todo == null) R.string.todo_new else R.string.todo_edit), style = BandType.sheetTitle, color = c.text)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FilledField(stringResource(R.string.todo_field), title, { title = it.take(Todos.TITLE_MAX) })
            Text(
                "${title.length} / ${Todos.TITLE_MAX}",
                style = Omb.text.meta,
                color = c.textSecondary,
                modifier = Modifier.align(Alignment.End).padding(end = 4.dp),
            )
        }
        if (editableAlarm) {
            RowGroup { row { SwitchListRow(stringResource(R.string.todo_remind), stringResource(R.string.todo_remind_sub), checked = remind) { remind = it } } }
            if (remind) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    PickerField(stringResource(R.string.todo_date), shortDate(date), R.drawable.ic_calendar_today, { pickingDate = true }, Modifier.weight(1f))
                    PickerField(stringResource(R.string.band_at), clockText(time.hour, time.minute, is24, loc).toString(), R.drawable.ic_schedule, { pickingTime = true }, Modifier.weight(1f))
                }
            }
        } else {
            Footnote(stringResource(R.string.todo_repeats_note))
        }
        if (todo != null && todo.checklistItems > 0) Footnote(stringResource(R.string.todo_checklist_note))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (todo != null) PillButton(stringResource(R.string.alarms_delete), { confirmDelete = true }, large = true, style = PillStyle.TEXT, content = c.onRoseContainer)
            Spacer(Modifier.weight(1f))
            PillButton(stringResource(R.string.cancel), onDismiss, large = true, style = PillStyle.TEXT)
            PillButton(
                stringResource(R.string.todo_save),
                {
                    val at = when {
                        !editableAlarm -> todo?.remindAt
                        remind -> date.atTime(time).atZone(zone).toInstant()
                        else -> null
                    }
                    onSave(title.trim(), at)
                },
                large = true,
                enabled = title.isNotBlank(),
            )
        }
    }

    if (pickingDate) PickDateDialog(date, { date = it }, { pickingDate = false }, earliest = LocalDate.now(zone).minusYears(1))
    if (pickingTime) PickTimeDialog(time, is24, { time = it }, { pickingTime = false })
    if (confirmDelete) {
        ConfirmDialog(
            question = stringResource(R.string.todo_delete_q),
            confirm = stringResource(R.string.alarms_delete),
            onConfirm = {
                confirmDelete = false
                onDelete()
            },
            onDismiss = { confirmDelete = false },
        )
    }
}
