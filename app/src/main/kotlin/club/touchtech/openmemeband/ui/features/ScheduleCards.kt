package club.touchtech.openmemeband.ui.features

import android.text.format.DateFormat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.City
import club.touchtech.openmemeband.features.WorldCities
import club.touchtech.openmemeband.protocol.features.BandReminder
import club.touchtech.openmemeband.protocol.features.ReminderRepeat
import club.touchtech.openmemeband.protocol.features.Reminders
import club.touchtech.openmemeband.protocol.features.WorldClocks
import club.touchtech.openmemeband.ui.setup.NoteText
import club.touchtech.openmemeband.ui.setup.SectionCard
import kotlinx.coroutines.delay
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle

// ---------------------------------------------------------------- World clocks

@Composable
fun WorldClocksCard(connected: Boolean, viewModel: FeaturesViewModel = viewModel()) {
    val codes by viewModel.worldClocks.collectAsStateWithLifecycle()
    val cities by viewModel.cities.collectAsStateWithLifecycle()
    var picking by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { viewModel.loadCities() }
    // Re-render the local times every half minute.
    val now by produceState(Instant.now()) {
        while (true) {
            delay(30_000)
            value = Instant.now()
        }
    }
    val byCode = remember(cities) { cities.associateBy { it.code } }

    SectionCard(stringResource(R.string.wc_title)) {
        val current = codes
        when {
            !connected -> NoteText(stringResource(R.string.wc_connect_first))
            current == null -> NoteText(stringResource(R.string.wc_loading))
            else -> {
                if (current.isEmpty()) NoteText(stringResource(R.string.wc_none))
                current.forEach { code ->
                    val city = byCode[code]
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(city?.name ?: code, style = MaterialTheme.typography.titleMedium)
                            if (city != null) {
                                Text(
                                    ZonedDateTime.ofInstant(now, city.zone).toLocalTime().format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)) +
                                        " · " + WorldCities.offsetLabel(city.zone),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        TextButton(onClick = { viewModel.removeWorldClock(code) }) { Text(stringResource(R.string.wc_remove)) }
                    }
                }
                val full = current.size >= WorldClocks.MAX
                FilledTonalButton(onClick = { picking = true }, enabled = !full && cities.isNotEmpty()) { Text(stringResource(R.string.wc_add)) }
                if (full) NoteText(stringResource(R.string.wc_full, WorldClocks.MAX))
            }
        }
    }

    if (picking) {
        CityPicker(
            cities = cities.filter { it.code !in codes.orEmpty() },
            onPick = { viewModel.addWorldClock(it); picking = false },
            onDismiss = { picking = false },
        )
    }
}

@Composable
private fun CityPicker(cities: List<City>, onPick: (City) -> Unit, onDismiss: () -> Unit) {
    var query by remember { mutableStateOf("") }
    val shown = remember(query, cities) {
        val q = query.trim()
        if (q.isEmpty()) cities else cities.filter { it.name.contains(q, ignoreCase = true) || it.zone.id.contains(q, ignoreCase = true) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.wc_pick)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.wc_search)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(shown, key = { it.code }) { city ->
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clickable { onPick(city) }
                                .padding(vertical = 10.dp),
                        ) {
                            Text(city.name, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                WorldCities.offsetLabel(city.zone) + " · " + city.zone.id,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

// ---------------------------------------------------------------- Reminders

@Composable
fun RemindersCard(connected: Boolean, viewModel: FeaturesViewModel = viewModel()) {
    val book by viewModel.reminders.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<BandReminder?>(null) }

    SectionCard(stringResource(R.string.rem_title)) {
        val current = book
        when {
            !connected -> NoteText(stringResource(R.string.rem_connect_first))
            current == null -> NoteText(stringResource(R.string.rem_loading))
            else -> {
                if (current.reminders.isEmpty()) NoteText(stringResource(R.string.rem_none))
                current.reminders.forEach { r ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clickable { editing = r }
                            .padding(vertical = 4.dp),
                    ) {
                        Text(r.title.ifBlank { stringResource(R.string.rem_untitled) }, style = MaterialTheme.typography.titleMedium)
                        Text(
                            describe(r),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                val full = current.reminders.size >= current.max
                FilledTonalButton(onClick = { editing = newReminder() }, enabled = !full) { Text(stringResource(R.string.rem_add)) }
                if (full) NoteText(stringResource(R.string.alarms_full, current.max))
            }
        }
    }

    editing?.let { r ->
        ReminderEditor(
            reminder = r,
            onSave = { viewModel.saveReminder(it); editing = null },
            onDelete = { viewModel.deleteReminder(r); editing = null },
            onDismiss = { editing = null },
        )
    }
}

/** A new reminder for the next full hour. */
private fun newReminder(): BandReminder {
    val start = ZonedDateTime.now().plusHours(1).withMinute(0).withSecond(0).withNano(0)
    return BandReminder(null, start.toInstant(), ReminderRepeat.ONCE, 0, "")
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ReminderEditor(reminder: BandReminder, onSave: (BandReminder) -> Unit, onDelete: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val zone = ZoneId.systemDefault()
    val local = reminder.start.atZone(zone)
    var title by remember { mutableStateOf(reminder.title) }
    var date by remember { mutableStateOf(local.toLocalDate()) }
    var pickingDate by remember { mutableStateOf(false) }
    val time = rememberTimePickerState(local.hour, local.minute, is24Hour = DateFormat.is24HourFormat(context))
    var repeat by remember { mutableStateOf(reminder.repeat) }
    var days by remember { mutableIntStateOf(if (reminder.repeat == ReminderRepeat.WEEKLY) reminder.days else 0) }
    val locale = LocalConfiguration.current.locales[0]

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (reminder.id == null) R.string.rem_new else R.string.rem_edit)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it.take(Reminders.TITLE_MAX) },
                    singleLine = true,
                    label = { Text(stringResource(R.string.rem_title_field)) },
                    supportingText = { Text("${title.length}/${Reminders.TITLE_MAX}") },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedButton(onClick = { pickingDate = true }) {
                    Text(date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)))
                }
                TimePicker(state = time)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        ReminderRepeat.ONCE to R.string.alarms_once,
                        ReminderRepeat.DAILY to R.string.alarms_daily,
                        ReminderRepeat.WEEKLY to R.string.rem_weekly,
                        ReminderRepeat.MONTHLY to R.string.rem_monthly,
                        ReminderRepeat.YEARLY to R.string.rem_yearly,
                    ).forEach { (mode, label) ->
                        FilterChip(selected = repeat == mode, onClick = { repeat = mode }, label = { Text(stringResource(label)) })
                    }
                }
                if (repeat == ReminderRepeat.WEEKLY) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        DayOfWeek.entries.forEach { day ->
                            val bit = 1 shl (day.value - 1)
                            FilterChip(
                                selected = days and bit != 0,
                                onClick = { days = days xor bit },
                                label = { Text(day.getDisplayName(TextStyle.SHORT, locale)) },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = repeat != ReminderRepeat.WEEKLY || days != 0,
                onClick = {
                    var day = date
                    // Weekly: start on the first chosen weekday, so the band doesn't also ring on a day not picked.
                    if (repeat == ReminderRepeat.WEEKLY) {
                        while (days and (1 shl (day.dayOfWeek.value - 1)) == 0) day = day.plusDays(1)
                    }
                    val start = day.atTime(LocalTime.of(time.hour, time.minute)).atZone(zone).toInstant()
                    onSave(
                        reminder.copy(
                            title = title.trim(),
                            start = start,
                            repeat = repeat,
                            days = if (repeat == ReminderRepeat.WEEKLY) days else if (repeat == ReminderRepeat.OTHER) reminder.days else 0,
                        ),
                    )
                },
            ) { Text(stringResource(R.string.alarms_save)) }
        },
        dismissButton = {
            Row {
                if (reminder.id != null) TextButton(onClick = onDelete) { Text(stringResource(R.string.alarms_delete)) }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
            }
        },
    )

    if (pickingDate) {
        val state = rememberDatePickerState(initialSelectedDateMillis = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { pickingDate = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { date = Instant.ofEpochMilli(it).atOffset(ZoneOffset.UTC).toLocalDate() }
                    pickingDate = false
                }) { Text(stringResource(R.string.ok)) }
            },
            dismissButton = { TextButton(onClick = { pickingDate = false }) { Text(stringResource(R.string.cancel)) } },
        ) { DatePicker(state = state) }
    }
}

@Composable
private fun describe(r: BandReminder): String {
    val locale = LocalConfiguration.current.locales[0]
    val local = r.start.atZone(ZoneId.systemDefault())
    val time = local.toLocalTime().format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
    val date = local.toLocalDate().let { if (it == LocalDate.now()) stringResource(R.string.rem_today) else it.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)) }
    return when (r.repeat) {
        ReminderRepeat.ONCE -> "$date, $time"
        ReminderRepeat.DAILY -> stringResource(R.string.alarms_daily) + ", $time"
        ReminderRepeat.WEEKLY -> DayOfWeek.entries.filter { r.days and (1 shl (it.value - 1)) != 0 }
            .joinToString(" ") { it.getDisplayName(TextStyle.SHORT, locale) } + ", $time"
        ReminderRepeat.MONTHLY -> stringResource(R.string.rem_monthly_on, local.dayOfMonth) + ", $time"
        ReminderRepeat.YEARLY -> stringResource(R.string.rem_yearly) + " · $date, $time"
        ReminderRepeat.OTHER -> stringResource(R.string.alarms_other) + " · $date, $time"
    }
}
