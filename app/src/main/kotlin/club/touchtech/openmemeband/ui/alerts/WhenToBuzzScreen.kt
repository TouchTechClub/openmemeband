package club.touchtech.openmemeband.ui.alerts

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.features.ScreenOnForNotifications
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SwitchListRow
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.settings.AskOnOpen
import club.touchtech.openmemeband.ui.settings.rememberBandSetting
import club.touchtech.openmemeband.ui.settings.rowNote
import club.touchtech.openmemeband.ui.theme.Omb

/** Global notification timing, filtering and band display behavior. */
@Composable
fun WhenToBuzzScreen() {
    val viewModel: FeaturesViewModel = viewModel()
    val s by viewModel.settings.collectAsStateWithLifecycle()
    val unsupported by viewModel.unsupportedSettings.collectAsStateWithLifecycle()
    val navigator = nav
    val context = LocalContext.current
    val through = remember(s.allowedApps, s.appRules) {
        s.allowedApps.filter { s.appRules[it]?.priority == true }.sortedBy { context.appLabel(it).lowercase() }
    }
    var adding by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf<Boolean?>(null) }

    // Screen on for notifications is read for the first time only from here (spec-notifications-calls-find.md §1.8).
    AskOnOpen(viewModel, SettingKind.SCREEN_ON_NOTIFICATIONS)

    PushedScreen(stringResource(R.string.alerts_when_to_buzz), onBack = { navigator.back() }) {
        item {
            SectionBlock(stringResource(R.string.alerts_stay_quiet)) {
                row {
                    val q = s.quietHours
                    SwitchListRow(
                        stringResource(R.string.alerts_quiet),
                        stringResource(R.string.alerts_quiet_sub),
                        checked = q.enabled,
                        icon = R.drawable.ic_bedtime,
                        iconContainer = Omb.colors.sunContainer,
                        iconContent = Omb.colors.onSunContainer,
                    ) { on -> viewModel.update { it.copy(quietHours = it.quietHours.copy(enabled = on)) } }
                }
                if (s.quietHours.enabled) {
                    row {
                        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TimeField(stringResource(R.string.alerts_from), clockText(s.quietHours.startMinute), Modifier.weight(1f)) { picking = true }
                            TimeField(stringResource(R.string.alerts_until), clockText(s.quietHours.endMinute), Modifier.weight(1f)) { picking = false }
                        }
                    }
                }
                row {
                    SwitchListRow(
                        stringResource(R.string.alerts_follow_dnd),
                        stringResource(R.string.alerts_follow_dnd_sub),
                        checked = s.followPhoneDnd,
                        icon = R.drawable.ic_notifications,
                    ) { on -> viewModel.update { it.copy(followPhoneDnd = on) } }
                }
                row {
                    SwitchListRow(
                        stringResource(R.string.alerts_screen_off),
                        stringResource(R.string.alerts_screen_off_sub),
                        checked = s.skipWhenScreenOn,
                        icon = R.drawable.ic_phone_android,
                    ) { on -> viewModel.update { it.copy(skipWhenScreenOn = on) } }
                }
                row {
                    SwitchListRow(
                        stringResource(R.string.alerts_skip_silent),
                        stringResource(R.string.alerts_skip_silent_sub),
                        checked = s.skipSilentNotifications,
                        icon = R.drawable.ic_visibility_off,
                    ) { on -> viewModel.update { it.copy(skipSilentNotifications = on) } }
                }
            }
        }

        item {
            SectionBlock(stringResource(R.string.alerts_let_through)) {
                through.forEach { pkg ->
                    row {
                        val label = remember(pkg) { context.appLabel(pkg) }
                        ListRow(
                            title = label,
                            leading = { AppIcon(pkg, 36.dp, CircleShape) },
                            trailing = {
                                Box(
                                    Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button) { viewModel.editApp(pkg) { it.copy(priority = false) } },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(painterResource(R.drawable.ic_close), stringResource(R.string.alerts_let_through_remove, label), Modifier.size(20.dp), tint = Omb.colors.textSecondary)
                                }
                            },
                        )
                    }
                }
                row {
                    ListRow(
                        title = stringResource(R.string.alerts_let_through_add),
                        subtitle = if (through.isEmpty()) stringResource(R.string.alerts_let_through_none) else null,
                        onClick = { adding = true },
                        leading = { IconTile(R.drawable.ic_add) },
                    )
                }
            }
        }

        item {
            SectionBlock(stringResource(R.string.alerts_behavior_band)) {
                row {
                    SwitchListRow(
                        stringResource(R.string.alerts_clear_phone),
                        stringResource(R.string.alerts_clear_phone_sub),
                        checked = s.dismissOnPhone,
                        icon = R.drawable.ic_check_circle,
                        iconContainer = Omb.colors.mintContainer,
                        iconContent = Omb.colors.onMintContainer,
                    ) { on -> viewModel.update { it.copy(dismissOnPhone = on) } }
                }
                if (SettingKind.SCREEN_ON_NOTIFICATIONS !in unsupported) {
                    row { ScreenOnRow(viewModel) }
                }
            }
        }
    }

    if (adding) {
        val others = remember(s.allowedApps, through) { (s.allowedApps - through.toSet()).sortedBy { context.appLabel(it).lowercase() } }
        OmbSheet({ adding = false }) {
            Text(stringResource(R.string.alerts_let_through), style = Omb.text.sheetTitle.copy(fontSize = 22.sp), color = Omb.colors.text)
            if (others.isEmpty()) {
                Footnote(stringResource(R.string.alerts_let_through_no_more))
            } else {
                RowGroup {
                    others.forEach { pkg ->
                        row {
                            ListRow(
                                title = remember(pkg) { context.appLabel(pkg) },
                                onClick = {
                                    viewModel.editApp(pkg) { it.copy(priority = true) }
                                    adding = false
                                },
                                leading = { AppIcon(pkg, 36.dp, CircleShape) },
                            )
                        }
                    }
                }
            }
        }
    }

    picking?.let { start ->
        val q = s.quietHours
        TimePickerDialog(
            minute = if (start) q.startMinute else q.endMinute,
            onPick = { m ->
                viewModel.update { it.copy(quietHours = if (start) it.quietHours.copy(startMinute = m) else it.quietHours.copy(endMinute = m)) }
                picking = null
            },
            onDismiss = { picking = null },
        )
    }
}

/** Whether the band lights its screen for a notification: the band's own setting (Notification.7). */
@Composable
private fun ScreenOnRow(viewModel: FeaturesViewModel) {
    val (state, raw) = rememberBandSetting(SettingKind.SCREEN_ON_NOTIFICATIONS, viewModel)
    val screen = raw?.let { ScreenOnForNotifications.read(it) }
    SwitchListRow(
        stringResource(R.string.alerts_light_up),
        if (screen != null) stringResource(R.string.alerts_light_up_sub) else state.rowNote(),
        checked = screen?.on == true,
        enabled = screen != null,
        icon = R.drawable.ic_light_mode,
        iconContainer = Omb.colors.sunContainer,
        iconContent = Omb.colors.onSunContainer,
    ) { on -> if (raw != null) viewModel.writeSetting(SettingKind.SCREEN_ON_NOTIFICATIONS, ScreenOnForNotifications(on).applyTo(raw)) }
}
