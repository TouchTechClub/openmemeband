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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.FeatureState
import club.touchtech.openmemeband.protocol.rules.AppRule
import club.touchtech.openmemeband.protocol.rules.NotificationRules
import club.touchtech.openmemeband.ui.setup.NoteText
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Quiet hours, Do Not Disturb, and the per-app rules list, inside the notifications card. */
@Composable
internal fun NotificationRulesBlock(s: FeatureState, viewModel: FeaturesViewModel) {
    val context = LocalContext.current
    var pickingStart by remember { mutableStateOf(false) }
    var pickingEnd by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<String?>(null) }
    val pm = context.packageManager
    val labels = remember(s.allowedApps) {
        s.allowedApps.associateWith { pkg ->
            runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
        }
    }

    HorizontalDivider()
    SwitchRow(
        stringResource(R.string.nr_quiet),
        stringResource(R.string.nr_quiet_sub),
        checked = s.quietHours.enabled,
    ) { on -> viewModel.update { it.copy(quietHours = it.quietHours.copy(enabled = on)) } }
    if (s.quietHours.enabled) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = { pickingStart = true }) { Text(stringResource(R.string.nr_from, clock(s.quietHours.startMinute))) }
            OutlinedButton(onClick = { pickingEnd = true }) { Text(stringResource(R.string.nr_to, clock(s.quietHours.endMinute))) }
        }
    }
    SwitchRow(
        stringResource(R.string.nr_follow_dnd),
        stringResource(R.string.nr_follow_dnd_sub),
        checked = s.followPhoneDnd,
    ) { on -> viewModel.update { it.copy(followPhoneDnd = on) } }

    if (s.allowedApps.isNotEmpty()) {
        HorizontalDivider()
        Text(stringResource(R.string.nr_per_app), style = MaterialTheme.typography.titleSmall)
        NoteText(stringResource(R.string.nr_per_app_sub))
        labels.entries.sortedBy { it.value.lowercase() }.forEach { (pkg, label) ->
            val rule = s.ruleFor(pkg)
            Column(
                Modifier
                    .fillMaxWidth()
                    .clickable { editing = pkg }
                    .padding(vertical = 6.dp),
            ) {
                Text(label, style = MaterialTheme.typography.bodyLarge)
                Text(
                    summary(rule),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (rule.isDefault) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                )
            }
        }
    }

    if (pickingStart || pickingEnd) {
        val minute = if (pickingStart) s.quietHours.startMinute else s.quietHours.endMinute
        TimeDialog(
            minute = minute,
            onPick = { m ->
                viewModel.update { it.copy(quietHours = if (pickingStart) it.quietHours.copy(startMinute = m) else it.quietHours.copy(endMinute = m)) }
                pickingStart = false
                pickingEnd = false
            },
            onDismiss = { pickingStart = false; pickingEnd = false },
        )
    }
    editing?.let { pkg ->
        AppRuleDialog(
            appLabel = labels[pkg] ?: pkg,
            rule = s.ruleFor(pkg),
            onSave = { r ->
                viewModel.update { it.copy(appRules = if (r.isDefault) it.appRules - pkg else it.appRules + (pkg to r)) }
                editing = null
            },
            onDismiss = { editing = null },
        )
    }
}

@Composable
private fun summary(r: AppRule): String {
    if (r.isDefault) return stringResource(R.string.nr_no_rules)
    return buildList {
        if (r.priority) add(stringResource(R.string.nr_s_priority))
        if (r.onlyIf.isNotEmpty()) add(stringResource(R.string.nr_s_only, r.onlyIf.size))
        if (r.neverIf.isNotEmpty()) add(stringResource(R.string.nr_s_never, r.neverIf.size))
        if (r.titleOnly) add(stringResource(R.string.nr_s_title_only))
        if (r.cooldownSeconds > 0) add(stringResource(R.string.nr_s_cooldown, label(r.cooldownSeconds)))
        if (r.repeatTimes > 0) add(stringResource(R.string.nr_s_repeat, r.repeatTimes, r.repeatEveryMinutes))
    }.joinToString(" · ")
}

private fun label(seconds: Int) = if (seconds < 60) "${seconds}s" else "${seconds / 60} min"

private fun clock(minute: Int): String =
    LocalTime.of(minute / 60 % 24, minute % 60).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeDialog(minute: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val state = rememberTimePickerState(minute / 60, minute % 60, is24Hour = DateFormat.is24HourFormat(context))
    AlertDialog(
        onDismissRequest = onDismiss,
        text = { TimePicker(state = state) },
        confirmButton = { TextButton(onClick = { onPick(state.hour * 60 + state.minute) }) { Text(stringResource(R.string.ok)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

private val COOLDOWNS = listOf(0, 30, 60, 300, 900)
private val REPEATS = listOf(0 to 0, 2 to 2, 5 to 3, 10 to 3)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppRuleDialog(appLabel: String, rule: AppRule, onSave: (AppRule) -> Unit, onDismiss: () -> Unit) {
    var only by remember { mutableStateOf(rule.onlyIf.joinToString(", ")) }
    var never by remember { mutableStateOf(rule.neverIf.joinToString(", ")) }
    var titleOnly by remember { mutableStateOf(rule.titleOnly) }
    var priority by remember { mutableStateOf(rule.priority) }
    var cooldown by remember { mutableIntStateOf(rule.cooldownSeconds) }
    var repeat by remember { mutableStateOf(rule.repeatEveryMinutes to rule.repeatTimes) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(appLabel) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = only,
                    onValueChange = { only = it },
                    label = { Text(stringResource(R.string.nr_only_if)) },
                    supportingText = { Text(stringResource(R.string.nr_words_hint)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = never,
                    onValueChange = { never = it },
                    label = { Text(stringResource(R.string.nr_never_if)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                SwitchRow(stringResource(R.string.nr_priority), stringResource(R.string.nr_priority_sub), checked = priority) { priority = it }
                SwitchRow(stringResource(R.string.nr_title_only), stringResource(R.string.nr_title_only_sub), checked = titleOnly) { titleOnly = it }

                Text(stringResource(R.string.nr_cooldown), style = MaterialTheme.typography.bodyLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    COOLDOWNS.forEach { c ->
                        FilterChip(
                            selected = cooldown == c,
                            onClick = { cooldown = c },
                            label = { Text(if (c == 0) stringResource(R.string.nr_off) else label(c)) },
                        )
                    }
                }
                Text(stringResource(R.string.nr_repeat), style = MaterialTheme.typography.bodyLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    REPEATS.forEach { r ->
                        FilterChip(
                            selected = repeat == r,
                            onClick = { repeat = r },
                            label = {
                                Text(if (r.second == 0) stringResource(R.string.nr_off) else stringResource(R.string.nr_repeat_option, r.first, r.second))
                            },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(
                    AppRule(
                        onlyIf = NotificationRules.words(only),
                        neverIf = NotificationRules.words(never),
                        titleOnly = titleOnly,
                        priority = priority,
                        cooldownSeconds = cooldown,
                        repeatEveryMinutes = repeat.first,
                        repeatTimes = repeat.second,
                    ),
                )
            }) { Text(stringResource(R.string.alarms_save)) }
        },
        dismissButton = {
            Row {
                if (!rule.isDefault) TextButton(onClick = { onSave(AppRule()) }) { Text(stringResource(R.string.nr_clear)) }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
            }
        },
    )
}
