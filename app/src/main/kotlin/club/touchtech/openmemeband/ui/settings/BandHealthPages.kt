package club.touchtech.openmemeband.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.ui.components.OmbShapes
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.features.HeartRateSettings
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.protocol.features.SleepModeSettings
import club.touchtech.openmemeband.protocol.features.SleepTrackingSettings
import club.touchtech.openmemeband.protocol.features.SpO2Settings
import club.touchtech.openmemeband.protocol.features.StandingSettings
import club.touchtech.openmemeband.protocol.features.StressSettings
import club.touchtech.openmemeband.protocol.features.WorkoutHeartRateAlert
import club.touchtech.openmemeband.ui.components.BandState
import club.touchtech.openmemeband.ui.components.BandStateRow
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb

// ------------------------------------------------------------------ Summaries for the Settings rows

@Composable
internal fun heartRateSummary(raw: ByteArray): String {
    val hr = HeartRateSettings.read(raw)
    if (!hr.enabled) return stringResource(R.string.settings_off)
    val every = if (hr.intervalMinutes == 0) stringResource(R.string.settings_hr_smart_summary) else stringResource(R.string.settings_hr_every, hr.intervalMinutes)
    return if (hr.highAlert) stringResource(R.string.settings_hr_summary_alert, every, hr.highThreshold) else every
}

@Composable
internal fun sleepTrackingSummary(raw: ByteArray): String {
    val s = SleepTrackingSettings.read(raw)
    if (!s.anyOffered) return stringResource(R.string.set_unsupported_plain)
    val parts = listOfNotNull(
        s.advanced?.let { stringResource(if (it) R.string.settings_sleep_advanced_short else R.string.settings_sleep_standard_short) },
        s.breathingQuality?.let { stringResource(if (it) R.string.settings_sleep_breathing_on else R.string.settings_sleep_breathing_off) },
    )
    return parts.joinToString(" · ").ifEmpty { stringResource(R.string.set_sleep_resp_rate) }
}

@Composable
internal fun spo2Summary(raw: ByteArray): String {
    val s = SpO2Settings.read(raw)
    val mode = stringResource(spo2ModeLabel(s.mode))
    return if (s.mode != 0 && s.lowAlert) stringResource(R.string.settings_spo2_summary_alert, mode, s.lowThreshold) else mode
}

private fun spo2ModeLabel(mode: Int) = when (mode) {
    1 -> R.string.set_spo2_sleep
    2 -> R.string.set_spo2_all_day
    else -> R.string.set_spo2_off
}

@Composable
internal fun stressSummary(raw: ByteArray): String {
    val s = StressSettings.read(raw)
    if (!s.allDay) return stringResource(R.string.settings_off)
    return stringResource(if (s.relaxReminder) R.string.settings_stress_summary_relax else R.string.settings_stress_summary)
}

// ------------------------------------------------------------------ Pages

@Composable
internal fun HeartRatePage(features: FeaturesViewModel = viewModel()) {
    val navigator = nav
    PushedScreen(stringResource(R.string.set_hr_title), onBack = { navigator.back() }) {
        item {
            BandSettingCard(stringResource(R.string.set_hr_title), SettingKind.HEART_RATE, features) { raw ->
                val hr = HeartRateSettings.read(raw)
                fun save(v: HeartRateSettings) = features.writeSetting(SettingKind.HEART_RATE, v.applyTo(raw))
                InnerGroup {
                    InnerSwitch(stringResource(R.string.set_hr_on), null, checked = hr.enabled) { save(hr.copy(enabled = it)) }
                }
                if (hr.enabled) {
                    ChoiceLabel(stringResource(R.string.set_hr_interval))
                    val intervals = (HeartRateSettings.INTERVALS + hr.intervalMinutes).distinct().sorted()
                    ChoicePills(
                        intervals.map { it to if (it == 0) stringResource(R.string.set_hr_smart) else stringResource(R.string.set_minutes, it) },
                        hr.intervalMinutes,
                    ) { save(hr.copy(intervalMinutes = it)) }
                }
            }
        }
        item {
            BandSettingCard(stringResource(R.string.settings_hr_alerts), SettingKind.HEART_RATE, features) { raw ->
                val hr = HeartRateSettings.read(raw)
                fun save(v: HeartRateSettings) = features.writeSetting(SettingKind.HEART_RATE, v.applyTo(raw))
                InnerGroup {
                    InnerSwitch(stringResource(R.string.set_hr_high), stringResource(R.string.set_hr_high_sub), checked = hr.highAlert) { save(hr.copy(highAlert = it)) }
                }
                if (hr.highAlert) {
                    val options = (HeartRateSettings.HIGH_THRESHOLDS + hr.highThreshold).distinct().sorted()
                    ChoicePills(options.map { it to stringResource(R.string.set_bpm, it) }, hr.highThreshold) { save(hr.copy(highThreshold = it)) }
                }
                InnerGroup {
                    InnerSwitch(stringResource(R.string.set_hr_low), null, checked = hr.lowAlert) { save(hr.copy(lowAlert = it)) }
                }
                if (hr.lowAlert) {
                    val options = (HeartRateSettings.LOW_THRESHOLDS + hr.lowThreshold).distinct().sorted()
                    ChoicePills(options.map { it to stringResource(R.string.set_bpm, it) }, hr.lowThreshold) { save(hr.copy(lowThreshold = it)) }
                }
                // Only bands that send the workout alert (Health.8 field 6) get the switch.
                WorkoutHeartRateAlert.read(raw)?.let { workout ->
                    fun saveWorkout(v: WorkoutHeartRateAlert) = features.writeSetting(SettingKind.HEART_RATE, v.applyTo(raw))
                    InnerGroup {
                        InnerSwitch(
                            stringResource(R.string.settings_hr_workout),
                            stringResource(R.string.settings_hr_workout_sub),
                            checked = workout.enabled,
                        ) { saveWorkout(workout.copy(enabled = it)) }
                    }
                    if (workout.enabled) {
                        val options = (WorkoutHeartRateAlert.THRESHOLDS + workout.threshold).distinct().sorted()
                        ChoicePills(options.map { it to stringResource(R.string.set_bpm, it) }, workout.threshold) { saveWorkout(workout.copy(threshold = it)) }
                    }
                }
            }
        }
        item { HeartRateBroadcastRow() }
    }
}

/**
 * The band can broadcast heart rate as a standard Bluetooth sensor, but only from its own
 * settings: no phone command for it is known (spec-band-settings-extra.md §5).
 */
@Composable
private fun HeartRateBroadcastRow() {
    RowGroup {
        row {
            ListRow(
                title = stringResource(R.string.settings_hr_broadcast),
                subtitle = stringResource(R.string.settings_hr_broadcast_sub),
                leading = { IconTile(R.drawable.ic_bluetooth) },
            )
        }
    }
}

@Composable
internal fun SleepTrackingPage(features: FeaturesViewModel = viewModel()) {
    val navigator = nav
    PushedScreen(stringResource(R.string.set_sleep_tracking_title), onBack = { navigator.back() }) {
        item {
            // Sleep tracking switches live in the heart-rate settings; only the ones this band offers are shown.
            BandSettingCard(stringResource(R.string.set_sleep_tracking_title), SettingKind.HEART_RATE, features) { raw ->
                val sleep = SleepTrackingSettings.read(raw)
                fun save(v: SleepTrackingSettings) = features.writeSetting(SettingKind.HEART_RATE, v.applyTo(raw))
                if (!sleep.anyOffered) {
                    BandStateRow(BandState.NOT_OFFERED, stringResource(R.string.set_unsupported_plain), stringResource(R.string.settings_state_not_offered_sub), null) {}
                } else {
                    InnerGroup {
                        var first = true
                        sleep.advanced?.let { on ->
                            first = false
                            InnerSwitch(stringResource(R.string.set_sleep_advanced), stringResource(R.string.set_sleep_advanced_sub), checked = on) { save(sleep.copy(advanced = it)) }
                        }
                        sleep.breathingQuality?.let { on ->
                            if (!first) InnerDivider()
                            first = false
                            InnerSwitch(stringResource(R.string.set_sleep_breathing), stringResource(R.string.set_sleep_breathing_sub), checked = on) { save(sleep.copy(breathingQuality = it)) }
                        }
                        sleep.respiratoryRate?.let { on ->
                            if (!first) InnerDivider()
                            InnerSwitch(stringResource(R.string.set_sleep_resp_rate), null, checked = on) { save(sleep.copy(respiratoryRate = it)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun BloodOxygenPage(features: FeaturesViewModel = viewModel()) {
    val navigator = nav
    PushedScreen(stringResource(R.string.set_spo2_title), onBack = { navigator.back() }) {
        item {
            BandSettingCard(stringResource(R.string.set_spo2_title), SettingKind.SPO2, features) { raw ->
                val spo2 = SpO2Settings.read(raw)
                fun save(v: SpO2Settings) = features.writeSetting(SettingKind.SPO2, v.applyTo(raw))
                ChoiceLabel(stringResource(R.string.settings_spo2_when))
                ChoicePills(listOf(0, 1, 2).map { it to stringResource(spo2ModeLabel(it)) }, spo2.mode) { save(spo2.copy(mode = it)) }
                InnerGroup {
                    InnerSwitch(stringResource(R.string.set_spo2_low), null, checked = spo2.lowAlert) { save(spo2.copy(lowAlert = it)) }
                }
                if (spo2.lowAlert) {
                    val options = (SpO2Settings.LOW_THRESHOLDS + spo2.lowThreshold).distinct().sorted()
                    ChoicePills(options.map { it to stringResource(R.string.set_percent, it) }, spo2.lowThreshold) { save(spo2.copy(lowThreshold = it)) }
                }
            }
        }
    }
}

@Composable
internal fun StressPage(features: FeaturesViewModel = viewModel()) {
    val navigator = nav
    PushedScreen(stringResource(R.string.set_stress_title), onBack = { navigator.back() }) {
        item {
            BandSettingCard(stringResource(R.string.set_stress_title), SettingKind.STRESS, features) { raw ->
                val stress = StressSettings.read(raw)
                fun save(v: StressSettings) = features.writeSetting(SettingKind.STRESS, v.applyTo(raw))
                InnerGroup {
                    InnerSwitch(stringResource(R.string.set_stress_all_day), null, checked = stress.allDay) { save(stress.copy(allDay = it)) }
                    InnerDivider()
                    InnerSwitch(
                        stringResource(R.string.set_stress_relax),
                        stringResource(R.string.set_stress_relax_sub),
                        checked = stress.relaxReminder,
                        enabled = stress.allDay,
                    ) { save(stress.copy(relaxReminder = it)) }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ Stand-up and sleep-mode times

/** Which schedule sheet is open from the Settings rows. */
internal enum class ScheduleSheet { STANDING, SLEEP_MODE }

/** The times (and switch) of a scheduled band setting, in a sheet over Settings. */
@Composable
internal fun ScheduleTimesSheet(which: ScheduleSheet, features: FeaturesViewModel, onDismiss: () -> Unit) {
    val kind = if (which == ScheduleSheet.STANDING) SettingKind.STANDING else SettingKind.SLEEP_MODE
    val (state, raw) = rememberBandSetting(kind, features)
    OmbSheet(onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                stringResource(if (which == ScheduleSheet.STANDING) R.string.set_stand_title else R.string.set_sleep_on),
                style = Omb.text.sheetTitle,
                color = Omb.colors.text,
            )
            Text(
                stringResource(if (which == ScheduleSheet.STANDING) R.string.set_stand_on_sub else R.string.set_sleep_on_sub),
                style = Omb.text.body,
                color = Omb.colors.textSecondary,
            )
        }
        if (raw == null) {
            when (state) {
                BandValueState.NO_ANSWER -> BandStateRow(
                    BandState.DIDNT_ANSWER,
                    stringResource(R.string.settings_state_no_answer),
                    stringResource(R.string.settings_state_no_answer_sub),
                    stringResource(R.string.set_try_again),
                ) { features.retrySetting(kind) }
                BandValueState.READING, BandValueState.CONNECTING -> BandStateRow(BandState.LOADING, stringResource(R.string.set_reading), null, null) {}
                else -> ConnectFirstRow()
            }
        } else if (which == ScheduleSheet.STANDING) {
            val stand = StandingSettings.read(raw)
            fun save(v: StandingSettings) = features.writeSetting(kind, v.applyTo(raw))
            InnerGroupOnSheet {
                InnerSwitch(stringResource(R.string.set_stand_on), null, checked = stand.enabled) { save(stand.copy(enabled = it)) }
                InnerDivider()
                TimePickRow(stringResource(R.string.set_from), stand.start, enabled = stand.enabled) { save(stand.copy(start = it)) }
                InnerDivider()
                TimePickRow(stringResource(R.string.set_until), stand.end, enabled = stand.enabled) { save(stand.copy(end = it)) }
            }
        } else {
            val sleep = SleepModeSettings.read(raw)
            fun save(v: SleepModeSettings) = features.writeSetting(kind, v.applyTo(raw))
            InnerGroupOnSheet {
                InnerSwitch(stringResource(R.string.set_sleep_on), null, checked = sleep.enabled) { save(sleep.copy(enabled = it)) }
                InnerDivider()
                TimePickRow(stringResource(R.string.set_from), sleep.start, enabled = sleep.enabled) { save(sleep.copy(start = it)) }
                InnerDivider()
                TimePickRow(stringResource(R.string.set_until), sleep.end, enabled = sleep.enabled) { save(sleep.copy(end = it)) }
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}

/** On a sheet (surface) the inner group sits on the container colour instead. */
@Composable
private fun InnerGroupOnSheet(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(OmbShapes.inner).background(Omb.colors.surfaceContainer)) {
        CompositionLocalProvider(LocalInnerDivider provides Omb.colors.surface) { content() }
    }
}
