package club.touchtech.openmemeband.ui.bandsettings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features.AppLocales
import club.touchtech.openmemeband.protocol.features.AodSettings
import club.touchtech.openmemeband.protocol.features.OffWristLock
import club.touchtech.openmemeband.protocol.features.RaiseToWakeSettings
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.protocol.features.WearMode
import club.touchtech.openmemeband.ui.band.rememberConnectAction
import club.touchtech.openmemeband.ui.components.BandCard
import club.touchtech.openmemeband.ui.components.BandState
import club.touchtech.openmemeband.ui.components.BandStateRow
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbSwitch
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.settings.AskOnOpen
import club.touchtech.openmemeband.ui.settings.ChoicePills
import club.touchtech.openmemeband.ui.setup.SetupViewModel
import club.touchtech.openmemeband.ui.theme.Omb

/** Raise to wake, always-on display, band language, where it’s worn, and the off-wrist lock. */
@Composable
fun DisplayLockScreen() {
    val viewModel: FeaturesViewModel = viewModel()
    val setup: SetupViewModel = viewModel()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val values by viewModel.bandSettings.collectAsStateWithLifecycle()
    val unsupported by viewModel.unsupportedSettings.collectAsStateWithLifecycle()
    val noAnswer by viewModel.noAnswerSettings.collectAsStateWithLifecycle()
    val wearing by viewModel.wearingMode.collectAsStateWithLifecycle()
    val capabilities by viewModel.capabilities.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val link by context.bandManager.link.collectAsStateWithLifecycle()
    val connected = link is LinkState.Connected
    val connect = rememberConnectAction(setup)
    val navigator = nav
    val locale = LocalConfiguration.current.locales[0]

    // Wear mode is read for the first time only from here (spec-band-settings-extra.md §6).
    AskOnOpen(viewModel, SettingKind.WEAR_MODE)

    /**
     * The state row for a setting that isn't on screen yet. Settings the band doesn't offer (it
     * refused them, or never answered them in any session) aren't shown at all.
     */
    @Composable
    fun StateRow(kind: SettingKind) {
        when {
            !connected -> BandStateRow(
                BandState.CONNECT_FIRST,
                stringResource(R.string.alerts_state_connect),
                stringResource(R.string.alerts_state_connect_sub),
                stringResource(R.string.conn_connect),
                connect,
            )
            // Answered in an earlier session, quiet in this one: the band is probably busy.
            kind in noAnswer -> BandStateRow(
                BandState.DIDNT_ANSWER,
                stringResource(R.string.alerts_state_no_answer),
                stringResource(R.string.alerts_state_no_answer_sub),
                stringResource(R.string.set_try_again),
            ) { viewModel.retrySetting(kind) }
            else -> BandStateRow(BandState.LOADING, stringResource(R.string.alerts_state_reading), stringResource(R.string.alerts_state_reading_sub), null) {}
        }
    }

    PushedScreen(stringResource(R.string.bandsettings_display_title), onBack = { navigator.back() }) {
        if (SettingKind.RAISE_TO_WAKE !in unsupported) item {
            val raw = values[SettingKind.RAISE_TO_WAKE]
            if (connected && raw != null) {
                val wake = RaiseToWakeSettings.read(raw)
                fun save(v: RaiseToWakeSettings) = viewModel.writeSetting(SettingKind.RAISE_TO_WAKE, v.applyTo(raw))
                TimedModeCard(
                    title = stringResource(R.string.set_raise_title),
                    subtitle = stringResource(R.string.bandsettings_raise_sub),
                    modes = listOf(0 to R.string.set_raise_always, 1 to R.string.set_raise_scheduled, 2 to R.string.set_raise_off),
                    mode = wake.mode,
                    scheduled = 1,
                    start = wake.start,
                    end = wake.end,
                    onMode = { save(wake.copy(mode = it)) },
                    onTime = { first, time -> save(if (first) wake.copy(start = time) else wake.copy(end = time)) },
                )
            } else {
                BandCard(stringResource(R.string.set_raise_title)) { StateRow(SettingKind.RAISE_TO_WAKE) }
            }
        }
        // The Band 10 refuses this read: its always-on display is set on the band (spec-display-layout.md §1).
        if (SettingKind.ALWAYS_ON_DISPLAY !in unsupported) item {
            val raw = values[SettingKind.ALWAYS_ON_DISPLAY]
            if (connected && raw != null) {
                val aod = AodSettings.read(raw)
                fun save(v: AodSettings) = viewModel.writeSetting(SettingKind.ALWAYS_ON_DISPLAY, v.applyTo(raw))
                TimedModeCard(
                    title = stringResource(R.string.bandsettings_aod_title),
                    subtitle = stringResource(R.string.bandsettings_aod_sub),
                    modes = listOf(
                        AodSettings.OFF to R.string.bandsettings_aod_off,
                        AodSettings.SMART to R.string.bandsettings_aod_smart,
                        AodSettings.SCHEDULED to R.string.bandsettings_aod_scheduled,
                    ),
                    mode = aod.mode,
                    scheduled = AodSettings.SCHEDULED,
                    start = aod.start,
                    end = aod.end,
                    onMode = { save(aod.copy(mode = it)) },
                    onTime = { first, time -> save(if (first) aod.withStart(time) else aod.withEnd(time)) },
                    note = when (aod.mode) {
                        AodSettings.SCHEDULED, AodSettings.OFF -> null
                        AodSettings.SMART -> stringResource(R.string.bandsettings_aod_smart_note)
                        else -> stringResource(R.string.bandsettings_aod_unknown, aod.mode)
                    },
                )
            } else {
                BandCard(stringResource(R.string.bandsettings_aod_title)) { StateRow(SettingKind.ALWAYS_ON_DISPLAY) }
            }
        }
        item {
            val targetLocale = AppLocales.bandLocale(context, settings.matchAppLanguageOnBand)
            RowGroup {
                row {
                    ListRow(
                        title = stringResource(R.string.set_language),
                        subtitle = stringResource(
                            if (settings.matchAppLanguageOnBand) R.string.bandsettings_language_sub_app else R.string.bandsettings_language_sub,
                            targetLocale.getDisplayName(locale),
                        ),
                        enabled = connected,
                        onClick = viewModel::sendBandLanguage,
                        leading = { RowIcon(R.drawable.ic_translate) },
                    )
                }
                if (AppLocales.canPickInApp) {
                    row {
                        ListRow(
                            title = stringResource(R.string.bandsettings_language_match_app_title),
                            subtitle = stringResource(R.string.bandsettings_language_match_app_sub),
                            onClick = { viewModel.setMatchAppLanguageOnBand(!settings.matchAppLanguageOnBand) },
                            trailing = {
                                OmbSwitch(
                                    checked = settings.matchAppLanguageOnBand,
                                    onChange = viewModel::setMatchAppLanguageOnBand,
                                )
                            },
                        )
                    }
                }
                // What the band reported on its own (2/42), while the wear mode setting itself isn't offered.
                val w = wearing
                if (w != null && SettingKind.WEAR_MODE in unsupported) {
                    row {
                        ListRow(
                            title = stringResource(R.string.bandsettings_worn_as),
                            subtitle = stringResource(
                                R.string.bandsettings_worn_sub,
                                stringResource(
                                    when (w) {
                                        WearMode.WRIST -> R.string.feat_wearing_wrist
                                        WearMode.SHOE_CLIP -> R.string.feat_wearing_clip
                                        WearMode.NECKLACE -> R.string.feat_wearing_necklace
                                        else -> R.string.feat_wearing_other
                                    },
                                ),
                            ),
                            leading = { RowIcon(R.drawable.ic_watch) },
                        )
                    }
                }
            }
        }
        // Shown once this band has answered the wear mode read; hidden while it never has.
        // A band with the necklace capability bit has no shoe clip mode. A mode with no known name
        // shows as "Other (n)" while it's current, and is only written if the user picks another.
        if (SettingKind.WEAR_MODE !in unsupported) item {
            val mode = values[SettingKind.WEAR_MODE]?.let { WearMode.read(it) }
            BandCard(stringResource(R.string.bandsettings_wear_title)) {
                if (connected && mode != null) {
                    ChoicePills(
                        WearMode.options(mode.mode, capabilities?.necklaceMode == true).map {
                            it to when (it) {
                                WearMode.WRIST -> stringResource(R.string.bandsettings_wear_wrist)
                                WearMode.SHOE_CLIP -> stringResource(R.string.bandsettings_wear_clip)
                                WearMode.NECKLACE -> stringResource(R.string.bandsettings_wear_necklace)
                                else -> stringResource(R.string.bandsettings_wear_other, it)
                            }
                        },
                        mode.mode,
                    ) { viewModel.writeSetting(SettingKind.WEAR_MODE, WearMode(it).toRaw()) }
                } else {
                    StateRow(SettingKind.WEAR_MODE)
                }
            }
        }
        if (SettingKind.OFF_WRIST_LOCK !in unsupported) item {
            val raw = values[SettingKind.OFF_WRIST_LOCK]
            if (connected && raw != null) {
                LockCard(OffWristLock.read(raw)) { on -> viewModel.writeSetting(SettingKind.OFF_WRIST_LOCK, OffWristLock.read(raw).withEnabled(on)) }
            } else {
                BandCard(stringResource(R.string.set_lock)) { StateRow(SettingKind.OFF_WRIST_LOCK) }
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
