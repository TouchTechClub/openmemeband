package club.touchtech.openmemeband.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.features.GoalAlertSettings
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.protocol.features.UserProfile
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** The Settings row's line: "178 cm · 74 kg · stays on phone and band". */
@Composable
internal fun profileSummary(p: UserProfile?): String =
    if (p == null) {
        stringResource(R.string.settings_profile_none)
    } else {
        stringResource(R.string.settings_profile_summary, p.heightCm, formatWeight(p.weightKg))
    }

private fun formatWeight(kg: Float): String =
    if (kg % 1f == 0f) kg.toInt().toString() else String.format(Locale.getDefault(), "%.1f", kg)

/** Profile and goals (sent to the band with the user info) plus the goal-reached vibration. */
@Composable
internal fun ProfilePage(features: FeaturesViewModel = viewModel()) {
    val navigator = nav
    val s by features.settings.collectAsStateWithLifecycle()
    val unsupported by features.unsupportedSettings.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf(false) }
    val p = s.profile
    PushedScreen(stringResource(R.string.settings_profile), onBack = { navigator.back() }) {
        item {
            Column(
                Modifier.fillMaxWidth().clip(OmbShapes.group).background(Omb.colors.surfaceContainer).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.settings_profile_you), style = Omb.text.cardTitle, color = Omb.colors.text, modifier = Modifier.weight(1f))
                    Text(stringResource(R.string.settings_profile_where), style = Omb.text.meta, color = Omb.colors.textSecondary)
                }
                if (p == null) {
                    Text(stringResource(R.string.prof_none), style = Omb.text.body, color = Omb.colors.textSecondary)
                } else {
                    InnerGroup {
                        ValueRow(stringResource(R.string.settings_profile_height), stringResource(R.string.settings_cm, p.heightCm))
                        InnerDivider()
                        ValueRow(stringResource(R.string.settings_profile_weight), stringResource(R.string.settings_kg, formatWeight(p.weightKg)))
                        InnerDivider()
                        ValueRow(stringResource(R.string.prof_birthday), p.birthday.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)))
                        InnerDivider()
                        ValueRow(stringResource(R.string.settings_profile_sex), stringResource(if (p.sex == 2) R.string.prof_female else R.string.prof_male))
                    }
                }
                PillButton(
                    stringResource(if (p == null) R.string.prof_set else R.string.prof_edit),
                    onClick = { editing = true },
                    icon = R.drawable.ic_edit,
                )
            }
        }
        if (p != null) {
            item { SectionTitle(stringResource(R.string.settings_profile_band_goals)) }
            item {
                Column(Modifier.fillMaxWidth().clip(OmbShapes.group).background(Omb.colors.surfaceContainer)) {
                    ValueRow(stringResource(R.string.prof_steps), "%,d".format(p.goalSteps))
                    InnerDivider()
                    ValueRow(stringResource(R.string.prof_calories), p.goalCalories.toString())
                    InnerDivider()
                    ValueRow(stringResource(R.string.prof_standing), p.goalStandingHours.toString())
                    InnerDivider()
                    ValueRow(stringResource(R.string.prof_moving), p.goalMovingMinutes.toString())
                }
            }
        }
        if (SettingKind.GOAL_ALERT !in unsupported) {
            item {
                BandSettingCard(stringResource(R.string.settings_goal_alert_title), SettingKind.GOAL_ALERT, features) { raw ->
                    val alert = GoalAlertSettings.read(raw)
                    InnerGroup {
                        InnerSwitch(stringResource(R.string.prof_goal_alert), null, checked = alert.enabled) {
                            features.writeSetting(SettingKind.GOAL_ALERT, alert.copy(enabled = it).applyTo(raw))
                        }
                    }
                }
            }
        }
        item { Footnote(stringResource(R.string.prof_privacy)) }
    }
    if (editing) {
        ProfileEditorSheet(p, onSave = { features.saveProfile(it); editing = false }, onDismiss = { editing = false })
    }
}

@Composable
private fun ValueRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = Omb.text.rowTitle, color = Omb.colors.text, modifier = Modifier.weight(1f))
        Text(value, style = Omb.text.figureS, color = Omb.colors.text)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProfileEditorSheet(current: UserProfile?, onSave: (UserProfile) -> Unit, onDismiss: () -> Unit) {
    var height by remember { mutableStateOf(current?.heightCm?.toString() ?: "") }
    var weight by remember { mutableStateOf(current?.weightKg?.let { String.format(Locale.ROOT, "%.1f", it) } ?: "") }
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

    OmbSheet(onDismiss) {
        Text(stringResource(R.string.prof_title), style = Omb.text.sheetTitle, color = Omb.colors.text)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            NumberField(stringResource(R.string.prof_height), height, Modifier.weight(1f)) { height = it }
            NumberField(stringResource(R.string.prof_weight), weight, Modifier.weight(1f), decimal = true) { weight = it }
        }
        InnerGroupOnContainer {
            TimeLikeRow(stringResource(R.string.prof_birthday), birthday.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))) { pickingDate = true }
        }
        ChoiceLabel(stringResource(R.string.prof_sex))
        ChoicePillsOnSheet(listOf(1 to stringResource(R.string.prof_male), 2 to stringResource(R.string.prof_female)), sex) { sex = it }
        SectionTitle(stringResource(R.string.settings_profile_band_goals), Modifier.padding(start = 0.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            NumberField(stringResource(R.string.prof_steps), steps, Modifier.weight(1f)) { steps = it }
            NumberField(stringResource(R.string.prof_calories), calories, Modifier.weight(1f)) { calories = it }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            NumberField(stringResource(R.string.prof_standing), standing, Modifier.weight(1f)) { standing = it }
            NumberField(stringResource(R.string.prof_moving), moving, Modifier.weight(1f)) { moving = it }
        }
        // Only complain once something's been typed; a fresh editor just has Save disabled.
        if (parsed == null && (height.isNotBlank() || weight.isNotBlank())) {
            Text(stringResource(R.string.prof_invalid), style = Omb.text.rowSub, color = Omb.colors.error)
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(stringResource(R.string.alarms_save), { parsed?.let(onSave) }, Modifier.fillMaxWidth(), large = true, enabled = parsed != null)
            PillButton(stringResource(R.string.cancel), onDismiss, Modifier.fillMaxWidth(), style = PillStyle.TEXT)
        }
    }

    if (pickingDate) {
        val state = rememberDatePickerState(
            initialSelectedDateMillis = birthday.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli(),
            yearRange = 1900..LocalDate.now().year,
        )
        DatePickerDialog(
            onDismissRequest = { pickingDate = false },
            confirmButton = {
                PillButton(stringResource(R.string.ok), {
                    state.selectedDateMillis?.let { birthday = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() }
                    pickingDate = false
                }, style = PillStyle.TEXT)
            },
            dismissButton = { PillButton(stringResource(R.string.cancel), { pickingDate = false }, style = PillStyle.TEXT) },
        ) { DatePicker(state = state) }
    }
}

@Composable
private fun InnerGroupOnContainer(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(OmbShapes.inner).background(Omb.colors.surfaceContainer)) { content() }
}

@Composable
private fun TimeLikeRow(label: String, value: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(OmbShapes.inner).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = Omb.text.rowTitle, color = Omb.colors.text, modifier = Modifier.weight(1f))
        Text(value, style = Omb.text.chip, color = Omb.colors.primary)
    }
}

/** Pills on a sheet: unselected ones on the container colour so they show against the surface. */
@Composable
private fun <T> ChoicePillsOnSheet(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (value, label) ->
            val on = value == selected
            PillButton(
                label,
                { onSelect(value) },
                style = PillStyle.FILLED,
                container = if (on) Omb.colors.primary else Omb.colors.surfaceContainer,
                content = if (on) Omb.colors.onPrimary else Omb.colors.text,
            )
        }
    }
}

@Composable
private fun NumberField(label: String, value: String, modifier: Modifier = Modifier, decimal: Boolean = false, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = { v -> onChange(v.filter { it.isDigit() || (decimal && (it == '.' || it == ',')) }.take(7)) },
        singleLine = true,
        label = { Text(label, maxLines = 1) },
        textStyle = Omb.text.rowTitle.copy(color = Omb.colors.text),
        shape = OmbShapes.small,
        keyboardOptions = KeyboardOptions(keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number),
        modifier = modifier,
    )
}
