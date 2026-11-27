package club.touchtech.openmemeband.ui.bandsettings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.protocol.features.AodSettings
import club.touchtech.openmemeband.protocol.features.DayTime
import club.touchtech.openmemeband.protocol.features.OffWristLock
import club.touchtech.openmemeband.protocol.features.RaiseToWakeSettings
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.ui.alerts.TimeField
import club.touchtech.openmemeband.ui.alerts.TimePickerDialog
import club.touchtech.openmemeband.ui.alerts.clockText
import club.touchtech.openmemeband.ui.components.BandCard
import club.touchtech.openmemeband.ui.components.BandState
import club.touchtech.openmemeband.ui.components.BandStateRow
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbSwitch
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.setup.SetupViewModel
import club.touchtech.openmemeband.ui.theme.Omb

/** Raise to wake, always-on display, band language, how it's worn, and the off-wrist lock. */
@Composable
fun DisplayLockScreen() {
    val viewModel: FeaturesViewModel = viewModel()
    val setup: SetupViewModel = viewModel()
    val values by viewModel.bandSettings.collectAsStateWithLifecycle()
    val unsupported by viewModel.unsupportedSettings.collectAsStateWithLifecycle()
    val wearing by viewModel.wearingMode.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val link by context.bandManager.link.collectAsStateWithLifecycle()
    val connected = link is LinkState.Connected
    val navigator = nav
    val locale = LocalConfiguration.current.locales[0]
    var picking by remember { mutableStateOf<Boolean?>(null) }

    /** The state row for a setting that isn't on screen yet; [missing] is the state when the band never answered. */
    @Composable
    fun StateRow(kind: SettingKind, missing: BandState) {
        when {
            !connected -> BandStateRow(
                BandState.CONNECT_FIRST,
                stringResource(R.string.alerts_state_connect),
                stringResource(R.string.alerts_state_connect_sub),
                stringResource(R.string.conn_connect),
            ) { setup.connect() }
            kind in unsupported -> BandStateRow(
                missing,
                stringResource(if (missing == BandState.NOT_OFFERED) R.string.alerts_state_not_offered else R.string.alerts_state_no_answer),
                stringResource(if (missing == BandState.NOT_OFFERED) R.string.alerts_state_not_offered_sub else R.string.alerts_state_no_answer_sub),
                stringResource(R.string.set_try_again),
            ) { viewModel.retrySetting(kind) }
            else -> BandStateRow(BandState.LOADING, stringResource(R.string.alerts_state_reading), stringResource(R.string.alerts_state_reading_sub), null) {}
        }
    }

    PushedScreen(stringResource(R.string.bandsettings_display_title), onBack = { navigator.back() }) {
        item {
            val raw = values[SettingKind.RAISE_TO_WAKE]
            if (connected && raw != null) {
                RaiseCard(
                    wake = RaiseToWakeSettings.read(raw),
                    onSave = { viewModel.writeSetting(SettingKind.RAISE_TO_WAKE, it.applyTo(raw)) },
                    onPick = { picking = it },
                )
            } else {
                // The Band 10 never answers this read.
                BandCard(stringResource(R.string.set_raise_title)) { StateRow(SettingKind.RAISE_TO_WAKE, BandState.NOT_OFFERED) }
            }
        }
        item {
            val raw = values[SettingKind.ALWAYS_ON_DISPLAY]
            if (connected && raw != null) {
                AodCard(AodSettings.read(raw)) { viewModel.writeSetting(SettingKind.ALWAYS_ON_DISPLAY, it.applyTo(raw)) }
            } else {
                BandCard(stringResource(R.string.bandsettings_aod_title)) { StateRow(SettingKind.ALWAYS_ON_DISPLAY, BandState.NOT_OFFERED) }
            }
        }
        item {
            RowGroup {
                row {
                    ListRow(
                        title = stringResource(R.string.set_language),
                        subtitle = stringResource(R.string.bandsettings_language_sub, locale.getDisplayName(locale)),
                        enabled = connected,
                        onClick = viewModel::matchPhoneLanguage,
                        leading = { RowIcon(R.drawable.ic_translate) },
                    )
                }
                row {
                    val w = wearing
                    ListRow(
                        title = stringResource(R.string.bandsettings_worn_as),
                        subtitle = if (w == null) {
                            stringResource(R.string.bandsettings_worn_unknown)
                        } else {
                            stringResource(
                                R.string.bandsettings_worn_sub,
                                stringResource(
                                    when (w) {
                                        0 -> R.string.feat_wearing_wrist
                                        1 -> R.string.feat_wearing_clip
                                        2 -> R.string.feat_wearing_necklace
                                        else -> R.string.feat_wearing_other
                                    },
                                ),
                            )
                        },
                        leading = { RowIcon(R.drawable.ic_watch) },
                    )
                }
            }
        }
        item {
            val raw = values[SettingKind.OFF_WRIST_LOCK]
            if (connected && raw != null) {
                LockCard(OffWristLock.read(raw)) { on -> viewModel.writeSetting(SettingKind.OFF_WRIST_LOCK, OffWristLock.read(raw).withEnabled(on)) }
            } else {
                BandCard(stringResource(R.string.set_lock)) { StateRow(SettingKind.OFF_WRIST_LOCK, BandState.DIDNT_ANSWER) }
            }
        }
    }

    val start = picking
    val raw = values[SettingKind.RAISE_TO_WAKE]
    if (start != null && raw != null) {
        val wake = RaiseToWakeSettings.read(raw)
        val t = if (start) wake.start else wake.end
        TimePickerDialog(
            minute = t.hour * 60 + t.minute,
            onPick = { m ->
                picking = null
                val picked = DayTime(m / 60, m % 60)
                if (picked != t) {
                    val next = if (start) wake.copy(start = picked) else wake.copy(end = picked)
                    viewModel.writeSetting(SettingKind.RAISE_TO_WAKE, next.applyTo(raw))
                }
            },
            onDismiss = { picking = null },
        )
    }
}

@Composable
private fun RaiseCard(wake: RaiseToWakeSettings, onSave: (RaiseToWakeSettings) -> Unit, onPick: (Boolean) -> Unit) {
    val c = Omb.colors
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(32.dp)).background(c.primaryContainer).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column {
            Text(stringResource(R.string.set_raise_title), style = Omb.text.cardTitle.copy(fontSize = 18.sp), color = c.onPrimaryContainer)
            Text(stringResource(R.string.bandsettings_raise_sub), style = Omb.text.rowSub, color = c.onPrimaryContainer)
        }
        val options = listOf(0 to R.string.set_raise_always, 1 to R.string.set_raise_scheduled, 2 to R.string.set_raise_off)
        Row(Modifier.fillMaxWidth().height(44.dp).clip(CircleShape).background(c.surface).padding(4.dp)) {
            options.forEach { (mode, label) ->
                val on = mode == wake.mode
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(if (on) c.primary else c.surface)
                        .clickable(role = Role.RadioButton) { if (!on) onSave(wake.copy(mode = mode)) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        stringResource(label),
                        style = if (on) Omb.text.chip else Omb.text.chip.copy(fontWeight = Omb.text.meta.fontWeight),
                        color = if (on) c.onPrimary else c.onPrimaryContainer,
                    )
                }
            }
        }
        if (wake.mode == 1) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TimeField(stringResource(R.string.set_from), clockText(wake.start.hour * 60 + wake.start.minute), Modifier.weight(1f)) { onPick(true) }
                TimeField(stringResource(R.string.set_until), clockText(wake.end.hour * 60 + wake.end.minute), Modifier.weight(1f)) { onPick(false) }
            }
        }
    }
}

@Composable
private fun LockCard(lock: OffWristLock, onChange: (Boolean) -> Unit) {
    val c = Omb.colors
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(c.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Switch) { onChange(!lock.enabled) },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            RowIcon(R.drawable.ic_lock)
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.set_lock), style = Omb.text.rowTitle, color = c.text)
                Text(stringResource(R.string.bandsettings_lock_sub), style = Omb.text.rowSub, color = c.textSecondary)
            }
            OmbSwitch(lock.enabled, onChange)
        }
        if (lock.required) {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(c.sunContainer).padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(painterResource(R.drawable.ic_credit_card), null, Modifier.size(18.dp), tint = c.onSunContainer)
                Text(
                    stringResource(R.string.bandsettings_lock_required),
                    style = Omb.text.rowSub.copy(fontWeight = Omb.text.meta.fontWeight),
                    color = c.onSunContainer,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** The 40 dp rounded icon square on the surface colour that leads these rows. */
@Composable
internal fun RowIcon(icon: Int) {
    Box(Modifier.size(40.dp).clip(RoundedCornerShape(14.dp)).background(Omb.colors.surface), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), null, Modifier.size(20.dp), tint = Omb.colors.primary)
    }
}
