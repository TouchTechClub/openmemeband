package club.touchtech.openmemeband.ui.settings

import android.app.Activity
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.CompanionLink
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.lastSeen
import club.touchtech.openmemeband.service.BandService
import club.touchtech.openmemeband.ui.LocalSnackbar
import club.touchtech.openmemeband.ui.band.bandModelName
import club.touchtech.openmemeband.ui.band.wornAs
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.PermissionSheet
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.setup.SetupUiState
import club.touchtech.openmemeband.ui.setup.SetupViewModel
import club.touchtech.openmemeband.ui.theme.Omb
import kotlinx.coroutines.launch

/** "No band yet", "Band 10 · no key", or "Band 10 · key …a1b2": shared by Settings and this page. */
@Composable
internal fun bandConnectionSummary(state: SetupUiState): String {
    val band = state.band
    val key = state.savedKey
    return when {
        band == null -> stringResource(R.string.settings_band_none)
        key == null -> stringResource(R.string.settings_band_no_key, band.name ?: stringResource(R.string.band_unnamed))
        else -> stringResource(R.string.settings_band_key, band.name ?: stringResource(R.string.band_unnamed), key.toHex().takeLast(4))
    }
}

/** Band & connection: the paired band and key, and how the background link behaves. */
@Composable
internal fun ConnectionPage(setup: SetupViewModel = viewModel()) {
    val navigator = nav
    val setupState by setup.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lastSeen by context.lastSeen.value.collectAsStateWithLifecycle()
    val wearing by context.features.wearingMode.collectAsStateWithLifecycle()

    PushedScreen(stringResource(R.string.settings_connection_hub_title), onBack = { navigator.back() }) {
        settingsSection(R.string.settings_conn_section_pairing) {
            if (setupState.band != null && lastSeen.firmware != null) {
                row {
                    ListRow(
                        title = bandModelName(lastSeen.model, setupState.band?.name) ?: stringResource(R.string.band_your_band),
                        subtitle = listOfNotNull(
                            lastSeen.firmware?.let { stringResource(R.string.band_firmware, it) },
                            lastSeen.serialTail,
                            wearing?.let { stringResource(wornAs(it)) },
                        ).joinToString(" · "),
                        leading = { IconTile(R.drawable.ic_watch, container = Omb.colors.mintContainer, content = Omb.colors.onMintContainer) },
                    )
                }
            }
            row {
                SettingsNavRow(
                    stringResource(R.string.settings_band_and_key),
                    bandConnectionSummary(setupState),
                    icon = R.drawable.ic_bluetooth,
                    iconContainer = Omb.colors.primaryContainer,
                    iconContent = Omb.colors.onPrimaryContainer,
                ) { navigator.push(Route.Setup) }
            }
        }
        settingsSection(R.string.settings_conn_section_background) {
            row { CompanionRow(setupState.band?.address) }
            row { HideNotificationRow() }
        }

        item { Footnote(stringResource(R.string.settings_conn_footnote)) }
    }
}

@Composable
private fun CompanionRow(address: String?) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val tick = rememberSettingsResumeTick()
    var refresh by remember { mutableIntStateOf(0) }
    val associated = remember(address, tick, refresh) { address != null && runCatching { CompanionLink.isAssociated(context, address) }.getOrDefault(false) }
    var asking by remember { mutableStateOf(false) }
    val dialog = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK && address != null) {
            // Android 10–12 report the new association only through this result.
            CompanionLink.observe(context, address)
        }
        refresh++
    }
    SettingsSwitchRow(
        stringResource(R.string.companion_title),
        stringResource(if (address == null) R.string.settings_band_none else R.string.settings_companion_sub),
        checked = associated,
        icon = R.drawable.ic_watch,
        iconContainer = Omb.colors.mintContainer,
        iconContent = Omb.colors.onMintContainer,
        enabled = address != null,
    ) { on ->
        if (address == null) return@SettingsSwitchRow
        if (on) {
            asking = true
        } else {
            disassociateCompanion(context, address)
            refresh++
        }
    }
    if (asking && address != null) {
        PermissionSheet(
            companionPermissionSpec(),
            onAllow = {
                asking = false
                CompanionLink.associate(
                    activityContext = context,
                    address = address,
                    launch = { dialog.launch(IntentSenderRequest.Builder(it).build()) },
                    onDone = { refresh++ },
                    onFailed = { error -> scope.launch { snackbar.showSnackbar(resources.getString(R.string.companion_failed, error?.toString() ?: "?")) } },
                )
            },
            onDismiss = { asking = false },
        )
    }
}

/**
 * Android needs a notification for the background connection but lets the user switch its
 * channel off; the service keeps running. The switch shows whether it's off; either way the tap
 * opens the channel's settings, since only the user can change it.
 */
@Composable
private fun HideNotificationRow() {
    val context = LocalContext.current
    val tick = rememberSettingsResumeTick()
    val hidden = remember(tick) { connectionNotificationHidden(context) }
    val open = {
        context.openSafely(
            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                .putExtra(Settings.EXTRA_CHANNEL_ID, BandService.CHANNEL_ID),
        )
    }
    SettingsSwitchRow(
        stringResource(R.string.settings_hide_notification),
        stringResource(R.string.settings_hide_notification_sub),
        checked = hidden,
        icon = R.drawable.ic_visibility_off,
        iconContainer = Omb.colors.primaryContainer,
        iconContent = Omb.colors.onPrimaryContainer,
        onRowClick = open,
    ) { open() }
}
