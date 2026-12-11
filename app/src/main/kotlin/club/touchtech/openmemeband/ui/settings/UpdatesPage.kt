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
import club.touchtech.openmemeband.update.UpdateChannel
import club.touchtech.openmemeband.update.UpdateError
import club.touchtech.openmemeband.update.UpdateState
import club.touchtech.openmemeband.updater

/** The Settings row's subtitle: what's in flight, or the last result and the channel. */
@Composable
internal fun updatesHubSummary(state: UpdateState, channel: UpdateChannel): String = when (state) {
    is UpdateState.Available -> stringResource(R.string.upd_available, state.info.versionName)
    is UpdateState.Ready -> stringResource(R.string.upd_ready, state.info.versionName)
    is UpdateState.Downloading -> state.progress?.let { stringResource(R.string.upd_downloading, state.info.versionName, (it * 100).toInt()) }
        ?: stringResource(R.string.upd_downloading_unknown, state.info.versionName)
    is UpdateState.Installing -> stringResource(R.string.upd_installing, state.info.versionName)
    UpdateState.Checking -> stringResource(R.string.upd_checking)
    else -> {
        val status = when (state) {
            is UpdateState.UpToDate -> stringResource(R.string.upd_up_to_date)
            UpdateState.NoRelease -> stringResource(R.string.upd_no_release)
            is UpdateState.Failed -> stringResource(
                when (state.error) {
                    UpdateError.CHECK_FAILED -> R.string.upd_err_check
                    UpdateError.DOWNLOAD_FAILED -> R.string.upd_err_download
                    UpdateError.BAD_FILE -> R.string.upd_err_bad_file
                    UpdateError.INSTALL_FAILED -> R.string.upd_err_install
                },
            )
            else -> stringResource(R.string.upd_not_checked)
        }
        val channelName = stringResource(if (channel == UpdateChannel.NIGHTLY) R.string.upd_channel_nightly else R.string.upd_channel_stable)
        stringResource(R.string.settings_updates_sub_channel, status, channelName)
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
