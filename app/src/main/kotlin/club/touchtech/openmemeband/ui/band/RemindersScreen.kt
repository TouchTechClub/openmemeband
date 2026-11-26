package club.touchtech.openmemeband.ui.band

import androidx.annotation.DrawableRes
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.ReminderDuplicates
import club.touchtech.openmemeband.protocol.features.BandReminder
import club.touchtech.openmemeband.protocol.features.ReminderRepeat
import club.touchtech.openmemeband.protocol.features.Reminders
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.setup.SetupViewModel
import club.touchtech.openmemeband.ui.theme.Omb
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime

@Composable
fun RemindersScreen(vm: RemindersViewModel = viewModel(), setup: SetupViewModel = viewModel()) {
    val navigator = nav
    val book by vm.book.collectAsStateWithLifecycle()
    val link by vm.link.collectAsStateWithLifecycle()
    val setupState by setup.state.collectAsStateWithLifecycle()
    val (phase, retry) = rememberListPhase(link, setupState.isReady, book != null)
    val connect = rememberConnectAction(setup)
    var editing by remember { mutableStateOf<BandReminder?>(null) }
    var confirmDupes by remember { mutableStateOf(false) }
    val cleaning by vm.cleaning.collectAsStateWithLifecycle()
    val now = rememberNow(60_000L)
    CollectBandMessages(vm.messages)

    val current = book
    val full = current != null && current.max > 0 && current.reminders.size >= current.max
    // Soonest first; ones that already fired and don't repeat go last, in the band's order.
    val sorted = remember(current, now) {
        current?.reminders.orEmpty().map { it to it.nextFire(now) }.sortedWith(compareBy(nullsLast()) { it.second?.toInstant() })
    }
    val next = sorted.firstOrNull { it.second != null }?.first
    val dupes = remember(current) { current?.reminders?.let { ReminderDuplicates.groups(it, ZoneId.systemDefault()) }.orEmpty() }
    val extraCount = dupes.sumOf { it.size - 1 }

    Box(Modifier.fillMaxSize()) {
        PushedScreen(title = stringResource(R.string.rem_title), onBack = { navigator.back() }) {
            if (phase != ListPhase.READY || current == null) {
                item {
                    ListStateCard(stringResource(R.string.rem_title), phase, onConnect = connect) {
                        vm.refresh()
                        retry()
                    }
                }
            } else {
                if (current.reminders.isEmpty()) item { Footnote(stringResource(R.string.rem_none)) }
                if (extraCount > 0) item(key = "dupes") { DuplicatesCard(extraCount, cleaning) { confirmDupes = true } }
                if (next != null) item(key = "next") { NextUpCard(next) { editing = next } }
                val rest = sorted.map { it.first }.filter { it !== next }
                if (rest.isNotEmpty()) {
                    item(key = "rest") {
                        RowGroup {
                            rest.forEach { r -> row { ReminderRow(r) { editing = r } } }
                        }
                    }
                }
                item { Footnote(stringResource(R.string.band_reminders_note), Modifier.padding(top = 4.dp)) }
                if (full) item { Footnote(stringResource(R.string.band_full, current.max)) }
                item { Spacer(Modifier.height(72.dp)) }
            }
        }
        if (phase == ListPhase.READY && current != null) {
            ExtendedFab(
                stringResource(R.string.band_new_reminder),
                R.drawable.ic_add,
                onClick = { if (full) vm.full(current.max) else editing = newReminder() },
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

    editing?.let { r ->
        ReminderEditorSheet(
            reminder = r,
            onSave = {
                if (r.id == null || it != r) vm.save(it)
                editing = null
            },
            onDelete = {
                vm.delete(r)
                editing = null
            },
            onDismiss = { editing = null },
        )
    }
}

/** "12 duplicate reminders · Remove": shown while the band holds copies of a reminder. */
@Composable
private fun DuplicatesCard(count: Int, working: Boolean, onRemove: () -> Unit) {
    val c = Omb.colors
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(c.primaryContainer).padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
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

/** Confirms the cleanup: how many go, which reminders they're copies of, and what counts as a copy. */
@Composable
private fun DuplicatesDialog(groups: List<List<BandReminder>>, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val c = Omb.colors
    val count = groups.sumOf { it.size - 1 }
    val shown = 6
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.surface,
        title = { Text(pluralStringResource(R.plurals.band_dupes_q, count, count), style = Omb.text.cardTitle, color = c.text) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(c.surfaceContainer).padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    groups.take(shown).forEach { group ->
                        val r = group.first()
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Column(Modifier.weight(1f)) {
                                ReminderTitle(r, Omb.text.chip, if (r.title.isBlank()) c.textSecondary else c.text)
                                Text(reminderWhen(r), style = Omb.text.meta, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Text(stringResource(R.string.band_dupes_group, group.size), style = Omb.text.meta.copy(fontWeight = Omb.text.chip.fontWeight), color = c.textSecondary)
                        }
                    }
                    if (groups.size > shown) Text(stringResource(R.string.band_dupes_more, groups.size - shown), style = Omb.text.meta, color = c.textSecondary)
                }
                Text(stringResource(R.string.band_dupes_explain), style = Omb.text.rowSub, color = c.textSecondary)
            }
        },
        confirmButton = { PillButton(pluralStringResource(R.plurals.band_dupes_confirm, count, count), onConfirm, style = PillStyle.TEXT, content = c.onRoseContainer) },
        dismissButton = { PillButton(stringResource(R.string.cancel), onDismiss, style = PillStyle.TEXT) },
    )
}

/** A new reminder for the next full hour. */
private fun newReminder(): BandReminder {
    val start = ZonedDateTime.now().plusHours(1).withMinute(0).withSecond(0).withNano(0)
    return BandReminder(null, start.toInstant(), ReminderRepeat.ONCE, 0, "")
}

@Composable
private fun NextUpCard(r: BandReminder, onClick: () -> Unit) {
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
        ReminderTitle(r, Omb.text.cardTitle.copy(fontSize = 24.sp), c.onSunContainer)
        Text(reminderWhen(r, longRepeat = true), style = Omb.text.rowTitle.copy(fontSize = 15.sp), color = c.onSunContainer)
    }
}

@Composable
private fun ReminderTitle(r: BandReminder, style: androidx.compose.ui.text.TextStyle, color: Color) {
    if (r.title.isBlank()) {
        Text(stringResource(R.string.rem_untitled), style = style.copy(fontStyle = FontStyle.Italic), color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
    } else {
        Text(r.title, style = style, color = color, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ReminderRow(r: BandReminder, onClick: () -> Unit) {
    val repeats = r.repeat != ReminderRepeat.ONCE && r.repeat != ReminderRepeat.OTHER
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 68.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        IconTile(if (repeats) R.drawable.ic_repeat else R.drawable.ic_event_note)
        Column(Modifier.weight(1f)) {
            ReminderTitle(r, Omb.text.rowTitle, if (r.title.isBlank()) Omb.colors.textSecondary else Omb.colors.text)
            Text(reminderWhen(r), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
        }
        Icon(painterResource(R.drawable.ic_chevron_right), null, tint = Omb.colors.textSecondary)
    }
}

// ------------------------------------------------------------------ Editor

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReminderEditorSheet(reminder: BandReminder, onSave: (BandReminder) -> Unit, onDelete: () -> Unit, onDismiss: () -> Unit) {
    val c = Omb.colors
    val zone = ZoneId.systemDefault()
    val local = reminder.start.atZone(zone)
    val is24 = is24Hour()
    val loc = locale()
    var title by remember { mutableStateOf(reminder.title.take(Reminders.TITLE_MAX)) }
    var date by remember { mutableStateOf(local.toLocalDate()) }
    var time by remember { mutableStateOf(local.toLocalTime().withSecond(0).withNano(0)) }
    // The editor offers Once / Weekly / Monthly / Yearly; every day is Weekly with all seven days.
    var repeat by remember { mutableStateOf(if (reminder.repeat == ReminderRepeat.DAILY) ReminderRepeat.WEEKLY else reminder.repeat) }
    var days by remember {
        mutableIntStateOf(
            when (reminder.repeat) {
                ReminderRepeat.DAILY -> ALL_DAYS
                ReminderRepeat.WEEKLY -> (reminder.days and ALL_DAYS).takeIf { it != 0 } ?: local.dayOfWeek.bit()
                else -> date.dayOfWeek.bit()
            },
        )
    }
    var pickingDate by remember { mutableStateOf(false) }
    var pickingTime by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    OmbSheet(onDismiss) {
        Text(stringResource(if (reminder.id == null) R.string.rem_new else R.string.rem_edit), style = BandType.sheetTitle, color = c.text)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            TitleField(title, { title = it.take(Reminders.TITLE_MAX) })
            Text(
                "${title.length} / ${Reminders.TITLE_MAX}",
                style = Omb.text.meta,
                color = c.textSecondary,
                modifier = Modifier.align(Alignment.End).padding(end = 4.dp),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PickerBox(
                label = stringResource(R.string.band_starts),
                value = shortDate(date),
                icon = R.drawable.ic_calendar_today,
                onClick = { pickingDate = true },
                modifier = Modifier.weight(1f),
            )
            PickerBox(
                label = stringResource(R.string.band_at),
                value = clockText(time.hour, time.minute, is24, loc).toString(),
                icon = R.drawable.ic_schedule,
                onClick = { pickingTime = true },
                modifier = Modifier.weight(1f),
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionTitle(stringResource(R.string.band_repeat), Modifier.padding(top = 0.dp))
            WideSegmented(
                listOf(
                    ReminderRepeat.ONCE to stringResource(R.string.alarms_once),
                    ReminderRepeat.WEEKLY to stringResource(R.string.rem_weekly),
                    ReminderRepeat.MONTHLY to stringResource(R.string.rem_monthly),
                    ReminderRepeat.YEARLY to stringResource(R.string.rem_yearly),
                ),
                repeat,
            ) { repeat = it }
            if (repeat == ReminderRepeat.WEEKLY) DayCircles(days, loc) { bit -> days = days xor bit }
            if (repeat == ReminderRepeat.OTHER) Footnote(stringResource(R.string.band_reminder_other_note))
        }
        SheetActions(
            onDelete = if (reminder.id != null) ({ confirmDelete = true }) else null,
            onCancel = onDismiss,
            saveEnabled = repeat != ReminderRepeat.WEEKLY || days and ALL_DAYS != 0,
            onSave = {
                var day = date
                // Weekly: start on the first chosen weekday, so the band doesn't also ring on a day not picked.
                if (repeat == ReminderRepeat.WEEKLY) {
                    while (days and day.dayOfWeek.bit() == 0) day = day.plusDays(1)
                }
                val weeklyAll = repeat == ReminderRepeat.WEEKLY && days and ALL_DAYS == ALL_DAYS
                val mode = if (weeklyAll) ReminderRepeat.DAILY else repeat
                onSave(
                    reminder.copy(
                        title = title.trim(),
                        start = day.atTime(LocalTime.of(time.hour, time.minute)).atZone(zone).toInstant(),
                        repeat = mode,
                        days = when (mode) {
                            ReminderRepeat.WEEKLY -> days and ALL_DAYS
                            ReminderRepeat.OTHER -> reminder.days
                            else -> 0
                        },
                    ),
                )
            },
        )
    }

    if (pickingDate) {
        val state = rememberDatePickerState(initialSelectedDateMillis = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { pickingDate = false },
            confirmButton = {
                PillButton(stringResource(R.string.ok), {
                    state.selectedDateMillis?.let { date = Instant.ofEpochMilli(it).atOffset(ZoneOffset.UTC).toLocalDate() }
                    pickingDate = false
                }, style = PillStyle.TEXT)
            },
            dismissButton = { PillButton(stringResource(R.string.cancel), { pickingDate = false }, style = PillStyle.TEXT) },
        ) { DatePicker(state = state) }
    }

    if (pickingTime) {
        val state = rememberTimePickerState(time.hour, time.minute, is24Hour = is24)
        AlertDialog(
            onDismissRequest = { pickingTime = false },
            containerColor = c.surface,
            text = { TimePicker(state = state) },
            confirmButton = {
                PillButton(stringResource(R.string.ok), {
                    time = LocalTime.of(state.hour, state.minute)
                    pickingTime = false
                }, style = PillStyle.TEXT)
            },
            dismissButton = { PillButton(stringResource(R.string.cancel), { pickingTime = false }, style = PillStyle.TEXT) },
        )
    }

    if (confirmDelete) {
        ConfirmDialog(
            question = stringResource(R.string.band_delete_reminder_q, reminder.title.ifBlank { stringResource(R.string.rem_untitled) }),
            confirm = stringResource(R.string.alarms_delete),
            onConfirm = {
                confirmDelete = false
                onDelete()
            },
            onDismiss = { confirmDelete = false },
        )
    }
}

/** The design's filled text field: container colour, rounded top, a primary underline while focused. */
@Composable
private fun TitleField(value: String, onValue: (String) -> Unit) {
    val c = Omb.colors
    var focused by remember { mutableStateOf(false) }
    val line = if (focused) c.primary else c.textSecondary.copy(alpha = 0.5f)
    val label = stringResource(R.string.rem_title_field)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
            .background(c.surfaceContainer)
            .drawBehind {
                val w = (if (focused) 2.dp else 1.dp).toPx()
                drawLine(line, Offset(0f, size.height - w / 2), Offset(size.width, size.height - w / 2), w)
            }
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Text(label, style = Omb.text.meta.copy(fontWeight = Omb.text.chip.fontWeight), color = if (focused) c.primary else c.textSecondary)
        BasicTextField(
            value = value,
            onValueChange = onValue,
            singleLine = true,
            textStyle = Omb.text.body.copy(fontSize = 17.sp, fontWeight = Omb.text.rowTitle.fontWeight, color = c.text),
            cursorBrush = SolidColor(c.primary),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp)
                .semantics { contentDescription = label }
                .onFocusChanged { focused = it.isFocused },
        )
    }
}

/** "Starts / Mon 30 Nov": an outlined box that opens a picker. */
@Composable
private fun PickerBox(label: String, value: String, @DrawableRes icon: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = Omb.colors
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier
            .heightIn(min = 60.dp)
            .clip(shape)
            .border(BorderStroke(1.dp, c.textSecondary.copy(alpha = 0.5f)), shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(painterResource(icon), null, Modifier.size(22.dp), tint = c.primary)
        Column {
            Text(label, style = Omb.text.meta.copy(fontWeight = Omb.text.chip.fontWeight), color = c.textSecondary)
            Text(value, style = Omb.text.rowTitle.copy(fontSize = 16.sp), color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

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
