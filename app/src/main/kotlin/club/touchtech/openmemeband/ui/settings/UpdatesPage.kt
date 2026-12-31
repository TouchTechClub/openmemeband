package club.touchtech.openmemeband.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.update.UpdateStatusRow
import club.touchtech.openmemeband.ui.update.updateStatus
import club.touchtech.openmemeband.update.UpdateChannel
import club.touchtech.openmemeband.update.UpdateState
import club.touchtech.openmemeband.updater

/** The Settings row's subtitle: what's in flight, or the last result and the channel. */
@Composable
internal fun updatesHubSummary(state: UpdateState, channel: UpdateChannel): String {
    val status = updateStatus(state)
    return when (state) {
        UpdateState.Idle, UpdateState.NoRelease, is UpdateState.UpToDate, is UpdateState.Failed -> {
            val channelName = stringResource(if (channel == UpdateChannel.NIGHTLY) R.string.upd_channel_nightly else R.string.upd_channel_stable)
            stringResource(R.string.settings_updates_sub_channel, status, channelName)
        }
        else -> status
    }
}

/** Updates: the installed version and its status, the release channel and automatic checks. */
@Composable
internal fun UpdatesPage() {
    val navigator = nav
    val updater = LocalContext.current.updater
    val channel by updater.channel.collectAsStateWithLifecycle()
    val state by updater.state.collectAsStateWithLifecycle()
    val auto by updater.autoCheck.collectAsStateWithLifecycle()

    PushedScreen(stringResource(R.string.upd_section), onBack = { navigator.back() }) {
        settingsSection(R.string.settings_upd_section_version) {
            row { UpdateStatusRow() }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionTitle(stringResource(R.string.settings_upd_section_channel))
                SettingsCard(null) {
                    ChoicePills(
                        listOf(UpdateChannel.STABLE to stringResource(R.string.upd_channel_stable), UpdateChannel.NIGHTLY to stringResource(R.string.upd_channel_nightly)),
                        selected = channel,
                        // No switching mid-download or mid-install.
                        enabled = state !is UpdateState.Downloading && state !is UpdateState.Installing,
                    ) { updater.setChannel(it) }
                    Footnote(stringResource(if (channel == UpdateChannel.NIGHTLY) R.string.upd_note_nightly else R.string.upd_note_stable))
                }
                Footnote(stringResource(R.string.upd_note_switch))
            }
        }

        settingsSection(R.string.settings_upd_section_auto) {
            row {
                SettingsSwitchRow(
                    stringResource(R.string.upd_auto_title),
                    stringResource(R.string.upd_auto_sub),
                    auto,
                    icon = R.drawable.ic_refresh,
                ) { updater.setAutoCheck(it) }
            }
        }
    }
}
