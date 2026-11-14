package club.touchtech.openmemeband.ui.features

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.features.GoalAlertSettings
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.protocol.features.UserProfile
import club.touchtech.openmemeband.ui.setup.BodyText
import club.touchtech.openmemeband.ui.setup.NoteText
import club.touchtech.openmemeband.ui.setup.SectionCard
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Profile and goals (sent with 8/0) plus the band's goal-reached vibration. */
@Composable
internal fun ProfileCard(connected: Boolean, viewModel: FeaturesViewModel) {
    val s by viewModel.settings.collectAsStateWithLifecycle()
    val unsupported by viewModel.unsupportedSettings.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf(false) }
    SectionCard(stringResource(R.string.prof_title)) {
        val p = s.profile
        if (p == null) {
            NoteText(stringResource(R.string.prof_none))
        } else {
            BodyText(
                stringResource(
                    R.string.prof_summary,
                    p.heightCm,
                    "%.1f".format(p.weightKg),
                    p.birthday.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)),
                ),
            )
            NoteText(stringResource(R.string.prof_goals_summary, p.goalSteps, p.goalCalories, p.goalStandingHours, p.goalMovingMinutes))
        }
        FilledTonalButton(onClick = { editing = true }) {
            Text(stringResource(if (p == null) R.string.prof_set else R.string.prof_edit))
        }
        NoteText(stringResource(R.string.prof_privacy))
        if (SettingKind.GOAL_ALERT !in unsupported) {
            HorizontalDivider()
            SettingBody(SettingKind.GOAL_ALERT, connected, viewModel) { raw ->
                val alert = GoalAlertSettings.read(raw)
                SwitchRow(stringResource(R.string.prof_goal_alert), null, checked = alert.enabled) {
                    viewModel.writeSetting(SettingKind.GOAL_ALERT, alert.copy(enabled = it).applyTo(raw))
                }
            }
        }
    }
    if (editing) {
        ProfileEditor(s.profile, onSave = { viewModel.saveProfile(it); editing = false }, onDismiss = { editing = false })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProfileEditor(current: UserProfile?, onSave: (UserProfile) -> Unit, onDismiss: () -> Unit) {
    var height by remember { mutableStateOf(current?.heightCm?.toString() ?: "") }
    var weight by remember { mutableStateOf(current?.weightKg?.let { "%.1f".format(java.util.Locale.ROOT, it) } ?: "") }
    var birthday by remember { mutableStateOf(current?.birthday ?: LocalDate.of(1995, 1, 1)) }
    var sex by remember { mutableIntStateOf(current?.sex ?: 1) }
    var steps by remember { mutableStateOf((current?.goalSteps ?: 8_000).toString()) }
    var calories by remember { mutableStateOf((current?.goalCalories ?: 350).toString()) }
    var standing by remember { mutableStateOf((current?.goalStandingHours ?: 12).toString()) }
    var moving by remember { mutableStateOf((current?.goalMovingMinutes ?: 30).toString()) }
    var pickingDate by remember { mutableStateOf(false) }

    val parsed = run {
        val h = height.trim().toIntOrNull()?.takeIf { it in 100..250 }
        val w = weight.trim().replace(',', '.').toFloatOrNull()?.takeIf { it in 20f..300f }
        val st = steps.trim().toIntOrNull()?.takeIf { it in 1..100_000 }
        val ca = calories.trim().toIntOrNull()?.takeIf { it in 1..10_000 }
        val sh = standing.trim().toIntOrNull()?.takeIf { it in 1..24 }
        val mm = moving.trim().toIntOrNull()?.takeIf { it in 1..1_440 }
        if (h == null || w == null || st == null || ca == null || sh == null || mm == null) {
            null
        } else {
            UserProfile(h, w, birthday, sex, st, ca, sh, mm, current?.maxHeartRateOverride)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.prof_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberField(stringResource(R.string.prof_height), height) { height = it }
                NumberField(stringResource(R.string.prof_weight), weight, decimal = true) { weight = it }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.prof_birthday), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    TextButton(onClick = { pickingDate = true }) {
                        Text(birthday.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)))
                    }
                }
                Text(stringResource(R.string.prof_sex), style = MaterialTheme.typography.bodyLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = sex == 1, onClick = { sex = 1 }, label = { Text(stringResource(R.string.prof_male)) })
                    FilterChip(selected = sex == 2, onClick = { sex = 2 }, label = { Text(stringResource(R.string.prof_female)) })
                }
                HorizontalDivider()
                NumberField(stringResource(R.string.prof_steps), steps) { steps = it }
                NumberField(stringResource(R.string.prof_calories), calories) { calories = it }
                NumberField(stringResource(R.string.prof_standing), standing) { standing = it }
                NumberField(stringResource(R.string.prof_moving), moving) { moving = it }
                // Only complain once something's been typed; a fresh editor just has Save disabled.
                if (parsed == null && (height.isNotBlank() || weight.isNotBlank())) {
                    NoteText(stringResource(R.string.prof_invalid), error = true)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { parsed?.let(onSave) }, enabled = parsed != null) { Text(stringResource(R.string.alarms_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )

    if (pickingDate) {
        val state = rememberDatePickerState(
            initialSelectedDateMillis = birthday.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli(),
            yearRange = 1900..LocalDate.now().year,
        )
        DatePickerDialog(
            onDismissRequest = { pickingDate = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { birthday = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() }
                    pickingDate = false
                }) { Text(stringResource(R.string.ok)) }
            },
            dismissButton = { TextButton(onClick = { pickingDate = false }) { Text(stringResource(R.string.cancel)) } },
        ) { DatePicker(state = state) }
    }
}

@Composable
private fun NumberField(label: String, value: String, decimal: Boolean = false, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = { v -> onChange(v.filter { it.isDigit() || (decimal && (it == '.' || it == ',')) }.take(7)) },
        singleLine = true,
        label = { Text(label) },
        keyboardOptions = KeyboardOptions(keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number),
        modifier = Modifier.fillMaxWidth(),
    )
}
