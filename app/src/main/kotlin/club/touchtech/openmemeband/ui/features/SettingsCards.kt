package club.touchtech.openmemeband.ui.features

import android.Manifest
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.runtime.mutableStateListOf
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
import club.touchtech.openmemeband.features.CallAlerts
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.protocol.features.DayTime
import club.touchtech.openmemeband.protocol.features.HeartRateSettings
import club.touchtech.openmemeband.protocol.features.OffWristLock
import club.touchtech.openmemeband.protocol.features.RaiseToWakeSettings
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.protocol.features.SleepModeSettings
import club.touchtech.openmemeband.protocol.features.SleepTrackingSettings
import club.touchtech.openmemeband.protocol.features.SpO2Settings
import club.touchtech.openmemeband.protocol.features.StandingSettings
import club.touchtech.openmemeband.protocol.features.StressSettings
import club.touchtech.openmemeband.ui.setup.BodyText
import club.touchtech.openmemeband.ui.setup.NoteText
import club.touchtech.openmemeband.ui.setup.SectionCard
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * A band setting card: shows a note until the band has answered, then [content] with the raw
 * bytes it sent. [content] writes back with `viewModel.writeSetting(kind, view.applyTo(raw))`.
 */
@Composable
private fun SettingCard(
    title: String,
    kind: SettingKind,
    connected: Boolean,
    viewModel: FeaturesViewModel,
    content: @Composable (raw: ByteArray) -> Unit,
) {
    SectionCard(title) { SettingBody(kind, connected, viewModel, content) }
}

@Composable
internal fun SettingBody(kind: SettingKind, connected: Boolean, viewModel: FeaturesViewModel, content: @Composable (raw: ByteArray) -> Unit) {
    val values by viewModel.bandSettings.collectAsStateWithLifecycle()
    val unsupported by viewModel.unsupportedSettings.collectAsStateWithLifecycle()
    val raw = values[kind]
    when {
        !connected -> NoteText(stringResource(R.string.set_connect_first))
        kind in unsupported -> {
            NoteText(stringResource(R.string.set_unsupported))
            TextButton(onClick = { viewModel.retrySetting(kind) }) { Text(stringResource(R.string.set_try_again)) }
        }
        raw == null -> NoteText(stringResource(R.string.set_reading))
        else -> content(raw)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Choices(options: List<Pair<T, String>>, selected: T, enabled: Boolean = true, onSelect: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (value, label) ->
            FilterChip(
                selected = value == selected,
                enabled = enabled,
                onClick = { if (value != selected) onSelect(value) },
                label = { Text(label) },
            )
        }
    }
}

private fun formatTime(t: DayTime): String =
    LocalTime.of(t.hour, t.minute).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeRow(label: String, time: DayTime, enabled: Boolean = true, onChange: (DayTime) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        TextButton(onClick = { picking = true }, enabled = enabled) { Text(formatTime(time)) }
    }
    if (picking) {
        val context = LocalContext.current
        val state = rememberTimePickerState(time.hour, time.minute, is24Hour = DateFormat.is24HourFormat(context))
        AlertDialog(
            onDismissRequest = { picking = false },
            title = { Text(stringResource(R.string.set_pick_time)) },
            text = { TimePicker(state = state) },
            confirmButton = {
                TextButton(onClick = {
                    picking = false
                    val picked = DayTime(state.hour, state.minute)
                    if (picked != time) onChange(picked)
                }) { Text(stringResource(R.string.ok)) }
            },
            dismissButton = { TextButton(onClick = { picking = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
internal fun connectedNow(): Boolean {
    val context = LocalContext.current
    val link by context.bandManager.link.collectAsStateWithLifecycle()
    return link is LinkState.Connected
}

// ---------------------------------------------------------------- Health tab

/** The band's health settings, shown in the Health tab's Settings section. */
internal fun LazyListScope.healthSettings(connected: Boolean, unsupported: Set<SettingKind>, viewModel: FeaturesViewModel) {
    item { HeartRateCard(connected, viewModel) }
    item { SleepTrackingCard(connected, viewModel) }
    item { SpO2Card(connected, viewModel) }
    item { StressCard(connected, viewModel) }
    item { StandingCard(connected, viewModel) }
    item { ProfileCard(connected, viewModel) }
    // The Band 10 ignores the sleep-mode schedule read.
    if (SettingKind.SLEEP_MODE !in unsupported) item { SleepModeCard(connected, viewModel) }
}

/** Sleep tracking switches, stored in the heart-rate settings; only the ones this band offers are shown. */
@Composable
private fun SleepTrackingCard(connected: Boolean, viewModel: FeaturesViewModel) =
    SettingCard(stringResource(R.string.set_sleep_tracking_title), SettingKind.HEART_RATE, connected, viewModel) { raw ->
        val sleep = SleepTrackingSettings.read(raw)
        fun save(v: SleepTrackingSettings) = viewModel.writeSetting(SettingKind.HEART_RATE, v.applyTo(raw))
        if (!sleep.anyOffered) NoteText(stringResource(R.string.set_unsupported_plain))
        sleep.advanced?.let { on ->
            SwitchRow(stringResource(R.string.set_sleep_advanced), stringResource(R.string.set_sleep_advanced_sub), checked = on) {
                save(sleep.copy(advanced = it))
            }
        }
        sleep.breathingQuality?.let { on ->
            SwitchRow(stringResource(R.string.set_sleep_breathing), stringResource(R.string.set_sleep_breathing_sub), checked = on) {
                save(sleep.copy(breathingQuality = it))
            }
        }
        sleep.respiratoryRate?.let { on ->
            SwitchRow(stringResource(R.string.set_sleep_resp_rate), null, checked = on) { save(sleep.copy(respiratoryRate = it)) }
        }
    }

@Composable
private fun HeartRateCard(connected: Boolean, viewModel: FeaturesViewModel) =
    SettingCard(stringResource(R.string.set_hr_title), SettingKind.HEART_RATE, connected, viewModel) { raw ->
        val hr = HeartRateSettings.read(raw)
        fun save(v: HeartRateSettings) = viewModel.writeSetting(SettingKind.HEART_RATE, v.applyTo(raw))
        SwitchRow(stringResource(R.string.set_hr_on), null, checked = hr.enabled) { save(hr.copy(enabled = it)) }
        if (hr.enabled) {
            Text(stringResource(R.string.set_hr_interval), style = MaterialTheme.typography.bodyLarge)
            val intervals = (HeartRateSettings.INTERVALS + hr.intervalMinutes).distinct().sorted()
            Choices(
                intervals.map { it to if (it == 0) stringResource(R.string.set_hr_smart) else stringResource(R.string.set_minutes, it) },
                hr.intervalMinutes,
            ) { save(hr.copy(intervalMinutes = it)) }
        }
        HorizontalDivider()
        SwitchRow(stringResource(R.string.set_hr_high), stringResource(R.string.set_hr_high_sub), checked = hr.highAlert) {
            save(hr.copy(highAlert = it))
        }
        if (hr.highAlert) {
            val options = (HeartRateSettings.HIGH_THRESHOLDS + hr.highThreshold).distinct().sorted()
            Choices(options.map { it to stringResource(R.string.set_bpm, it) }, hr.highThreshold) { save(hr.copy(highThreshold = it)) }
        }
        SwitchRow(stringResource(R.string.set_hr_low), null, checked = hr.lowAlert) { save(hr.copy(lowAlert = it)) }
        if (hr.lowAlert) {
            val options = (HeartRateSettings.LOW_THRESHOLDS + hr.lowThreshold).distinct().sorted()
            Choices(options.map { it to stringResource(R.string.set_bpm, it) }, hr.lowThreshold) { save(hr.copy(lowThreshold = it)) }
        }
    }

@Composable
private fun SpO2Card(connected: Boolean, viewModel: FeaturesViewModel) =
    SettingCard(stringResource(R.string.set_spo2_title), SettingKind.SPO2, connected, viewModel) { raw ->
        val spo2 = SpO2Settings.read(raw)
        fun save(v: SpO2Settings) = viewModel.writeSetting(SettingKind.SPO2, v.applyTo(raw))
        Choices(
            listOf(
                0 to stringResource(R.string.set_spo2_off),
                1 to stringResource(R.string.set_spo2_sleep),
                2 to stringResource(R.string.set_spo2_all_day),
            ),
            spo2.mode,
        ) { save(spo2.copy(mode = it)) }
        SwitchRow(stringResource(R.string.set_spo2_low), null, checked = spo2.lowAlert) { save(spo2.copy(lowAlert = it)) }
        if (spo2.lowAlert) {
            val options = (SpO2Settings.LOW_THRESHOLDS + spo2.lowThreshold).distinct().sorted()
            Choices(options.map { it to stringResource(R.string.set_percent, it) }, spo2.lowThreshold) { save(spo2.copy(lowThreshold = it)) }
        }
    }

@Composable
private fun StressCard(connected: Boolean, viewModel: FeaturesViewModel) =
    SettingCard(stringResource(R.string.set_stress_title), SettingKind.STRESS, connected, viewModel) { raw ->
        val stress = StressSettings.read(raw)
        fun save(v: StressSettings) = viewModel.writeSetting(SettingKind.STRESS, v.applyTo(raw))
        SwitchRow(stringResource(R.string.set_stress_all_day), null, checked = stress.allDay) { save(stress.copy(allDay = it)) }
        SwitchRow(
            stringResource(R.string.set_stress_relax),
            stringResource(R.string.set_stress_relax_sub),
            checked = stress.relaxReminder,
            enabled = stress.allDay,
        ) { save(stress.copy(relaxReminder = it)) }
    }

@Composable
private fun StandingCard(connected: Boolean, viewModel: FeaturesViewModel) =
    SettingCard(stringResource(R.string.set_stand_title), SettingKind.STANDING, connected, viewModel) { raw ->
        val stand = StandingSettings.read(raw)
        fun save(v: StandingSettings) = viewModel.writeSetting(SettingKind.STANDING, v.applyTo(raw))
        SwitchRow(stringResource(R.string.set_stand_on), stringResource(R.string.set_stand_on_sub), checked = stand.enabled) {
            save(stand.copy(enabled = it))
        }
        TimeRow(stringResource(R.string.set_from), stand.start, enabled = stand.enabled) { save(stand.copy(start = it)) }
        TimeRow(stringResource(R.string.set_until), stand.end, enabled = stand.enabled) { save(stand.copy(end = it)) }
    }

@Composable
private fun SleepModeCard(connected: Boolean, viewModel: FeaturesViewModel) =
    SettingCard(stringResource(R.string.set_sleep_title), SettingKind.SLEEP_MODE, connected, viewModel) { raw ->
        val sleep = SleepModeSettings.read(raw)
        fun save(v: SleepModeSettings) = viewModel.writeSetting(SettingKind.SLEEP_MODE, v.applyTo(raw))
        SwitchRow(stringResource(R.string.set_sleep_on), stringResource(R.string.set_sleep_on_sub), checked = sleep.enabled) {
            save(sleep.copy(enabled = it))
        }
        TimeRow(stringResource(R.string.set_from), sleep.start, enabled = sleep.enabled) { save(sleep.copy(start = it)) }
        TimeRow(stringResource(R.string.set_until), sleep.end, enabled = sleep.enabled) { save(sleep.copy(end = it)) }
    }

// ---------------------------------------------------------------- Band tab: display

@Composable
fun DisplayCard(connected: Boolean, viewModel: FeaturesViewModel = viewModel()) {
    val locale = LocalConfiguration.current.locales[0]
    val unsupported by viewModel.unsupportedSettings.collectAsStateWithLifecycle()
    // The Band 10 ignores the raise-to-wake read; show only the language then.
    val showRaise = SettingKind.RAISE_TO_WAKE !in unsupported
    SectionCard(stringResource(R.string.set_display_title)) {
        if (showRaise) Text(stringResource(R.string.set_raise_title), style = MaterialTheme.typography.bodyLarge)
        if (showRaise) SettingBody(SettingKind.RAISE_TO_WAKE, connected, viewModel) { raw ->
            val wake = RaiseToWakeSettings.read(raw)
            fun save(v: RaiseToWakeSettings) = viewModel.writeSetting(SettingKind.RAISE_TO_WAKE, v.applyTo(raw))
            Choices(
                listOf(
                    0 to stringResource(R.string.set_raise_always),
                    1 to stringResource(R.string.set_raise_scheduled),
                    2 to stringResource(R.string.set_raise_off),
                ),
                wake.mode,
            ) { save(wake.copy(mode = it)) }
            if (wake.mode == 1) {
                TimeRow(stringResource(R.string.set_from), wake.start) { save(wake.copy(start = it)) }
                TimeRow(stringResource(R.string.set_until), wake.end) { save(wake.copy(end = it)) }
            }
        }
        if (showRaise) HorizontalDivider()
        Text(stringResource(R.string.set_language), style = MaterialTheme.typography.bodyLarge)
        NoteText(stringResource(R.string.set_language_auto))
        OutlinedButton(onClick = viewModel::matchPhoneLanguage, enabled = connected) {
            Text(stringResource(R.string.set_language_match, locale.getDisplayName(locale)))
        }
        if (SettingKind.OFF_WRIST_LOCK !in unsupported) {
            HorizontalDivider()
            SettingBody(SettingKind.OFF_WRIST_LOCK, connected, viewModel) { raw ->
                val lock = OffWristLock.read(raw)
                SwitchRow(stringResource(R.string.set_lock), stringResource(R.string.set_lock_sub), checked = lock.enabled) {
                    viewModel.writeSetting(SettingKind.OFF_WRIST_LOCK, lock.withEnabled(it))
                }
                if (lock.required) NoteText(stringResource(R.string.set_lock_required))
            }
        }
    }
}

// ---------------------------------------------------------------- Alerts tab: quick SMS replies

@Composable
internal fun QuickRepliesBlock(viewModel: FeaturesViewModel, resumeTick: Int) {
    val context = LocalContext.current
    val replies by viewModel.quickReplies.collectAsStateWithLifecycle()
    var smsTick by remember { mutableIntStateOf(0) }
    val smsGranted = remember(resumeTick, smsTick) { context.granted(Manifest.permission.SEND_SMS) }
    val smsPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { smsTick++ }
    var editing by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.qr_title), style = MaterialTheme.typography.titleMedium)
        NoteText(stringResource(R.string.qr_sub))
        val current = replies
        when {
            current == null -> NoteText(stringResource(R.string.qr_not_read))
            !current.supported -> NoteText(stringResource(R.string.qr_unsupported))
            else -> {
                val shown = CallAlerts.smsReplies(current.replies)
                if (CallAlerts.ANSWER_REPLY in current.replies) NoteText(stringResource(R.string.qr_answer_entry, CallAlerts.ANSWER_REPLY))
                if (shown.isEmpty()) NoteText(stringResource(R.string.qr_none))
                shown.forEach { BodyText("“$it”") }
                if (!smsGranted) {
                    NoteText(stringResource(R.string.qr_need_sms), error = true)
                    FilledTonalButton(onClick = { smsPermission.launch(Manifest.permission.SEND_SMS) }) {
                        Text(stringResource(R.string.qr_allow_sms))
                    }
                }
                OutlinedButton(onClick = { editing = true }) { Text(stringResource(R.string.qr_edit)) }
            }
        }
    }

    val current = replies
    if (editing && current != null) {
        val fields = remember {
            mutableStateListOf<String>().apply {
                // "Answer call" takes one of the band's slots and isn't edited here.
                val slots = current.max - if (CallAlerts.ANSWER_REPLY in current.replies) 1 else 0
                addAll(CallAlerts.smsReplies(current.replies).take(slots))
                while (size < slots.coerceAtMost(MAX_EDIT_SLOTS)) add("")
            }
        }
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text(stringResource(R.string.qr_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    NoteText(stringResource(R.string.qr_limit, current.max - if (CallAlerts.ANSWER_REPLY in current.replies) 1 else 0))
                    fields.forEachIndexed { i, value ->
                        OutlinedTextField(
                            value = value,
                            onValueChange = { fields[i] = it.replace('\n', ' ') },
                            singleLine = true,
                            label = { Text(stringResource(R.string.qr_reply_n, i + 1)) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    editing = false
                    viewModel.setQuickReplies(fields.toList())
                }) { Text(stringResource(R.string.alarms_save)) }
            },
            dismissButton = { TextButton(onClick = { editing = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

private const val MAX_EDIT_SLOTS = 16
