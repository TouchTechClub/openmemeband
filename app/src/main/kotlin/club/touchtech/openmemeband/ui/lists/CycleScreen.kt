package club.touchtech.openmemeband.ui.lists

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features.CycleBandStatus
import club.touchtech.openmemeband.features.CycleData
import club.touchtech.openmemeband.protocol.cycle.CycleForecast
import club.touchtech.openmemeband.protocol.cycle.CycleSettings
import club.touchtech.openmemeband.protocol.cycle.DayKind
import club.touchtech.openmemeband.protocol.cycle.Period
import club.touchtech.openmemeband.ui.band.CollectBandMessages
import club.touchtech.openmemeband.ui.band.ConfirmDialog
import club.touchtech.openmemeband.ui.band.shortDate
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.SwitchListRow
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** Cycle tracking: off until switched on; logged here and sent to the band's Cycles app only. */
@Composable
fun CycleScreen(vm: CycleViewModel = viewModel()) {
    val navigator = nav
    val d by vm.data.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()
    val link by vm.link.collectAsStateWithLifecycle()
    var picking by remember { mutableStateOf<Boolean?>(null) } // true: start, false: end
    var deleting by remember { mutableStateOf<Period?>(null) }
    var clearing by remember { mutableStateOf(false) }
    CollectBandMessages(vm.messages)
    val today = LocalDate.now()
    val forecast = remember(d, today) { CycleForecast(d.periods, d.settings, today) }
    val latest = d.periods.maxByOrNull { it.start }
    val ongoing = latest != null && latest.end == null

    PushedScreen(stringResource(R.string.cycle_title), onBack = { navigator.back() }) {
        item {
            RowGroup {
                row {
                    SwitchListRow(stringResource(R.string.cycle_switch), stringResource(R.string.cycle_switch_sub), checked = d.enabled, icon = R.drawable.ic_water_drop) {
                        vm.setEnabled(it)
                    }
                }
            }
        }
        if (!d.enabled) {
            item { Footnote(stringResource(R.string.cycle_off_note)) }
            if (d != CycleData()) item { PillButton(stringResource(R.string.cycle_clear), { clearing = true }, style = PillStyle.TEXT, content = Omb.colors.onRoseContainer) }
            return@PushedScreen
        }

        item { TodayCard(forecast, d, today) }
        item {
            PillButton(
                stringResource(if (ongoing) R.string.cycle_ended else R.string.cycle_started),
                { picking = !ongoing },
                large = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        if (d.settings.predictions && latest != null) {
            item { SectionTitle(stringResource(R.string.cycle_estimates)) }
            item {
                RowGroup {
                    forecast.nextPeriod()?.let { row { ListRow(stringResource(R.string.cycle_next_period), shortDate(it)) } }
                    val nextFertile = listOf(today, forecast.nextPeriod() ?: today).mapNotNull { forecast.fertileIn(it) }.firstOrNull { !it.endInclusive.isBefore(today) }
                    nextFertile?.let { r -> row { ListRow(stringResource(R.string.cycle_fertile), "${shortDate(r.start)} – ${shortDate(r.endInclusive)}") } }
                    val nextOvulation = listOf(today, forecast.nextPeriod() ?: today).mapNotNull { forecast.ovulationIn(it) }.firstOrNull { !it.isBefore(today) }
                    nextOvulation?.let { row { ListRow(stringResource(R.string.cycle_ovulation), shortDate(it)) } }
                    row {
                        ListRow(
                            stringResource(R.string.cycle_lengths),
                            stringResource(R.string.cycle_lengths_value, forecast.cycleDays, forecast.periodDays),
                        )
                    }
                }
            }
            item { Footnote(stringResource(R.string.cycle_estimate_note)) }
        }

        if (d.periods.isNotEmpty()) {
            item { SectionTitle(stringResource(R.string.cycle_history)) }
            item {
                RowGroup {
                    d.periods.sortedByDescending { it.start }.forEach { p ->
                        row {
                            val days = (ChronoUnit.DAYS.between(p.start, p.end ?: today) + 1).toInt()
                            ListRow(
                                title = p.end?.let { "${shortDate(p.start)} – ${shortDate(it)}" } ?: shortDate(p.start),
                                subtitle = if (p.end == null) stringResource(R.string.cycle_ongoing, days) else pluralStringResource(R.plurals.cycle_days, days, days),
                                trailing = { RowIconButton(R.drawable.ic_delete_outline, stringResource(R.string.cycle_delete)) { deleting = p } },
                            )
                        }
                    }
                }
            }
        }

        item { SectionTitle(stringResource(R.string.cycle_settings)) }
        item {
            val s = d.settings
            RowGroup {
                row {
                    ListRow(stringResource(R.string.cycle_period_length), trailing = {
                        Stepper(s.periodDays, CycleSettings.PERIOD_RANGE, pluralStringResource(R.plurals.cycle_days, s.periodDays, s.periodDays)) { v ->
                            vm.settings { it.copy(periodDays = v) }
                        }
                    })
                }
                row {
                    ListRow(stringResource(R.string.cycle_cycle_length), trailing = {
                        Stepper(s.cycleDays, CycleSettings.CYCLE_RANGE, pluralStringResource(R.plurals.cycle_days, s.cycleDays, s.cycleDays)) { v ->
                            vm.settings { it.copy(cycleDays = v) }
                        }
                    })
                }
                row {
                    SwitchListRow(stringResource(R.string.cycle_predictions), stringResource(R.string.cycle_predictions_sub), checked = s.predictions) { on ->
                        vm.settings { it.copy(predictions = on) }
                    }
                }
                row {
                    SwitchListRow(stringResource(R.string.cycle_band_reminders), stringResource(R.string.cycle_band_reminders_sub), checked = d.bandReminders) {
                        vm.setBandReminders(it)
                    }
                }
            }
        }
        item {
            Footnote(
                stringResource(
                    when {
                        link !is LinkState.Connected -> R.string.cycle_band_later
                        status == CycleBandStatus.READING -> R.string.cycle_band_reading
                        status == CycleBandStatus.TOOK_BAND -> R.string.cycle_band_took
                        status == CycleBandStatus.SENT_HISTORY || status == CycleBandStatus.SENT_TABLE -> R.string.cycle_band_sent
                        else -> R.string.cycle_band_later
                    },
                ),
            )
        }
        item { Footnote(stringResource(R.string.cycle_privacy_note)) }
        item { PillButton(stringResource(R.string.cycle_clear), { clearing = true }, style = PillStyle.TEXT, content = Omb.colors.onRoseContainer) }
    }

    when (picking) {
        true -> PickDateDialog(today, vm::started, { picking = null }, latest = today)
        false -> latest?.let { PickDateDialog(today, vm::ended, { picking = null }, earliest = it.start, latest = today) }
        null -> Unit
    }
    deleting?.let { p ->
        ConfirmDialog(stringResource(R.string.cycle_delete_q), stringResource(R.string.alarms_delete), onConfirm = {
            deleting = null
            vm.delete(p)
        }, onDismiss = { deleting = null })
    }
    if (clearing) {
        ConfirmDialog(stringResource(R.string.cycle_clear_q), stringResource(R.string.cycle_clear), onConfirm = {
            clearing = false
            vm.clearAll()
        }, onDismiss = { clearing = false })
    }
}

/** "Today · Period, day 2" on the rose container, with what comes next. */
@Composable
private fun TodayCard(f: CycleForecast, d: CycleData, today: LocalDate) {
    val c = Omb.colors
    val start = f.latestStart
    val (title, sub) = if (start == null) {
        stringResource(R.string.cycle_nothing) to stringResource(R.string.cycle_nothing_sub)
    } else {
        // Without predictions there are no repeated cycles: count from the newest logged start.
        val from = if (d.settings.predictions) f.cycleStart(today) else start
        val dayOfCycle = (ChronoUnit.DAYS.between(from, today) + 1).toInt()
        val kind = f.kind(today)
        val t = when (kind) {
            DayKind.PERIOD -> stringResource(R.string.cycle_today_period, dayOfCycle)
            DayKind.OVULATION -> stringResource(R.string.cycle_today_ovulation)
            DayKind.FERTILE -> stringResource(R.string.cycle_today_fertile)
            DayKind.NONE -> stringResource(R.string.cycle_today_day, dayOfCycle)
        }
        val next = f.nextPeriod(today)
        val s = when {
            !d.settings.predictions -> null
            next == null -> null
            else -> {
                val days = ChronoUnit.DAYS.between(today, next).toInt()
                pluralStringResource(R.plurals.cycle_next_in, days, days, shortDate(next))
            }
        }
        t to s
    }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(32.dp)).background(c.roseContainer).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(stringResource(R.string.cycle_today).uppercase(), style = Omb.text.eyebrow, color = c.onRoseContainer)
        Text(title, style = Omb.text.cardTitle.copy(fontSize = 24.sp), color = c.onRoseContainer)
        if (sub != null) Text(sub, style = Omb.text.rowTitle.copy(fontSize = 15.sp), color = c.onRoseContainer)
    }
}
