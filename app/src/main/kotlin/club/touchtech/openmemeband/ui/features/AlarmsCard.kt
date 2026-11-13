package club.touchtech.openmemeband.ui.features

import android.text.format.DateFormat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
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
import club.touchtech.openmemeband.protocol.features.AlarmRepeat
import club.touchtech.openmemeband.protocol.features.BandAlarm
import club.touchtech.openmemeband.ui.setup.NoteText
import club.touchtech.openmemeband.ui.setup.SectionCard
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle

@Composable
fun AlarmsCard(connected: Boolean, viewModel: FeaturesViewModel = viewModel()) {
    val book by viewModel.alarms.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<BandAlarm?>(null) }

    SectionCard(stringResource(R.string.alarms_title)) {
        val current = book
        when {
            !connected -> NoteText(stringResource(R.string.alarms_connect_first))
            current == null -> NoteText(stringResource(R.string.alarms_loading))
            else -> {
                if (current.alarms.isEmpty()) NoteText(stringResource(R.string.alarms_none))
                current.alarms.forEach { alarm ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { editing = alarm }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(formatTime(alarm.hour, alarm.minute), style = MaterialTheme.typography.headlineSmall)
                            Text(
                                describeRepeat(alarm),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = alarm.enabled, onCheckedChange = { viewModel.setAlarmEnabled(alarm, it) })
                    }
                }
                val full = current.max > 0 && current.alarms.size >= current.max
                FilledTonalButton(
                    onClick = { editing = BandAlarm(null, 7, 0, AlarmRepeat.ONCE, 0, enabled = true, smart = false) },
                    enabled = !full,
                ) { Text(stringResource(R.string.alarms_add)) }
                if (full) NoteText(stringResource(R.string.alarms_full, current.max))
            }
        }
    }

    editing?.let { alarm ->
        AlarmEditor(
            alarm = alarm,
            onSave = { viewModel.saveAlarm(it); editing = null },
            onDelete = { viewModel.deleteAlarm(alarm); editing = null },
            onDismiss = { editing = null },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun AlarmEditor(alarm: BandAlarm, onSave: (BandAlarm) -> Unit, onDelete: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val time = rememberTimePickerState(alarm.hour, alarm.minute, is24Hour = DateFormat.is24HourFormat(context))
    var repeat by remember { mutableStateOf(alarm.repeat) }
    var days by remember { mutableIntStateOf(if (alarm.repeat == AlarmRepeat.CUSTOM) alarm.days else 0) }
    var smart by remember { mutableStateOf(alarm.smart) }
    val locale = LocalConfiguration.current.locales[0]

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (alarm.id == null) R.string.alarms_new else R.string.alarms_edit)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                TimePicker(state = time)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        AlarmRepeat.ONCE to R.string.alarms_once,
                        AlarmRepeat.DAILY to R.string.alarms_daily,
                        AlarmRepeat.MON_TO_FRI to R.string.alarms_weekdays,
                        AlarmRepeat.CUSTOM to R.string.alarms_custom,
                    ).forEach { (mode, label) ->
                        FilterChip(selected = repeat == mode, onClick = { repeat = mode }, label = { Text(stringResource(label)) })
                    }
                }
                if (repeat == AlarmRepeat.CUSTOM) {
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
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.alarms_smart), style = MaterialTheme.typography.bodyLarge)
                        Text(
                            stringResource(R.string.alarms_smart_sub),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = smart, onCheckedChange = { smart = it })
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = repeat != AlarmRepeat.CUSTOM || days != 0,
                onClick = {
                    // A mode from another app stays as it was (with its day mask) unless the user picked a new one.
                    val keepOther = repeat == AlarmRepeat.OTHER
                    onSave(
                        alarm.copy(
                            hour = time.hour,
                            minute = time.minute,
                            repeat = repeat,
                            rawRepeat = alarm.rawRepeat, // only used for OTHER
                            days = if (keepOther) alarm.days else days,
                            smart = smart,
                            enabled = true,
                        ),
                    )
                },
            ) { Text(stringResource(R.string.alarms_save)) }
        },
        dismissButton = {
            Row {
                if (alarm.id != null) TextButton(onClick = onDelete) { Text(stringResource(R.string.alarms_delete)) }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
            }
        },
    )
}

private fun formatTime(hour: Int, minute: Int): String =
    LocalTime.of(hour.coerceIn(0, 23), minute.coerceIn(0, 59)).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))

@Composable
private fun describeRepeat(alarm: BandAlarm): String {
    val locale = LocalConfiguration.current.locales[0]
    val smart = if (alarm.smart) " · " + stringResource(R.string.alarms_smart) else ""
    val base = when (alarm.repeat) {
        AlarmRepeat.ONCE -> stringResource(R.string.alarms_once)
        AlarmRepeat.DAILY -> stringResource(R.string.alarms_daily)
        AlarmRepeat.MON_TO_FRI -> stringResource(R.string.alarms_weekdays)
        AlarmRepeat.OTHER -> stringResource(R.string.alarms_other)
        AlarmRepeat.CUSTOM -> DayOfWeek.entries.filter { alarm.days and (1 shl (it.value - 1)) != 0 }
            .joinToString(" ") { it.getDisplayName(TextStyle.SHORT, locale) }
    }
    return base + smart
}
