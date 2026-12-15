package club.touchtech.openmemeband.ui.settings

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.CompanionLink
import club.touchtech.openmemeband.data.LinkError
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.data.PairedDevices
import club.touchtech.openmemeband.health.HealthConnectExport
import club.touchtech.openmemeband.ui.LocalSnackbar
import club.touchtech.openmemeband.ui.alerts.Chevron
import club.touchtech.openmemeband.ui.band.errorNoteText
import club.touchtech.openmemeband.ui.components.DeviceTierNote
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.Indicator
import club.touchtech.openmemeband.ui.components.IndicatorDisc
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.PermissionSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.StatusBanner
import club.touchtech.openmemeband.ui.components.Tone
import club.touchtech.openmemeband.ui.components.nearbyPermissionSpec
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.setup.SetupUiState
import club.touchtech.openmemeband.ui.setup.SetupViewModel
import club.touchtech.openmemeband.ui.theme.Omb
import kotlinx.coroutines.launch

// ------------------------------------------------------------------ Step 3: finish (first run only)

/**
 * The last first-run step: the live connection check, then optional essentials (Health Connect,
 * call and message alerts, wake on nearby band, profile). Everything here can be skipped.
 */
@Composable
internal fun SetupStepThree(
    state: SetupUiState,
    setup: SetupViewModel,
    settingsVm: SettingsViewModel,
    onEditKey: () -> Unit,
    features: FeaturesViewModel = viewModel(),
    health: HealthViewModel = viewModel(),
) {
    val c = Omb.colors
    val context = LocalContext.current
    val resources = LocalResources.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val tick = rememberSettingsResumeTick()
    val featuresSettings by features.settings.collectAsStateWithLifecycle()

    var askNearby by remember { mutableStateOf(false) }
    var askHc by remember { mutableStateOf(false) }
    var showAlertsPerms by remember { mutableStateOf(false) }
    var askCompanion by remember { mutableStateOf(false) }
    var editingProfile by remember { mutableStateOf(false) }
    var permRefresh by remember { mutableIntStateOf(0) }
    var companionRefresh by remember { mutableIntStateOf(0) }

    val nearbyLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) settingsVm.connect()
    }
    val bluetoothLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { }
    val hcLauncher = rememberLauncherForActivityResult(HealthConnectExport.permissionContract()) { result ->
        if (result.isNotEmpty()) health.setHealthConnect(true)
    }
    val bandAddress = state.band?.address
    val permItems = firstRunPermissionItems()
    val companionDialog = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK && bandAddress != null) {
            // Android 10–12 report the new association only through this result.
            CompanionLink.observe(context, bandAddress)
        }
        companionRefresh++
    }

    SetupIntro(
        stringResource(R.string.settings_setup_step, 3, 3),
        stringResource(R.string.settings_setup_finish_title),
        stringResource(R.string.settings_setup_finish_body),
    )
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ConnectionCheckBanner(
            state = state,
            onEditKey = onEditKey,
            onAskNearby = { askNearby = true },
            onBluetooth = { runCatching { bluetoothLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) } },
            onRetry = { setup.retryNow() },
            onConnect = { if (PairedDevices.hasPermission(context)) settingsVm.connect() else askNearby = true },
        )
        // Resolved from the model code once connected, so it can differ from step 1's guess by name.
        val deviceProfile by setup.profile.collectAsStateWithLifecycle()
        deviceProfile?.let { DeviceTierNote(it.tier) }

        SectionTitle(stringResource(R.string.settings_setup_essentials_section))
        val availability = remember(tick) { health.healthConnectAvailability() }
        val available = availability == HealthConnectExport.Availability.AVAILABLE
        val hcEnabled by health.healthConnectEnabledFlow.collectAsStateWithLifecycle()
        val hcStatus by health.healthConnect.collectAsStateWithLifecycle()
        val hcGranted by produceState(emptySet<String>(), tick, hcStatus, available) {
            value = if (available) runCatching { health.healthConnectGranted() }.getOrDefault(emptySet()) else emptySet()
        }
        val grantedPerms = remember(tick, permRefresh, permItems) { permItems.count { it.granted(context) } }
        val allPerms = grantedPerms == permItems.size && permItems.isNotEmpty()
        val associated = remember(bandAddress, tick, companionRefresh) {
            bandAddress != null && runCatching { CompanionLink.isAssociated(context, bandAddress) }.getOrDefault(false)
        }
        val profile = featuresSettings.profile

        RowGroup {
            if (available) {
                row {
                    val hcDone = hcEnabled && hcGranted.isNotEmpty()
                    ListRow(
                        title = stringResource(R.string.h_hc_title),
                        subtitle = if (hcDone) {
                            stringResource(R.string.settings_setup_hc_done, hcGranted.size, HealthConnectExport.PERMISSIONS.size)
                        } else {
                            stringResource(R.string.settings_setup_hc_sub)
                        },
                        onClick = { if (hcGranted.isEmpty()) askHc = true else health.setHealthConnect(true) },
                        leading = { IconTile(R.drawable.ic_sync, c.mintContainer, c.onMintContainer) },
                        trailing = { if (hcDone) AllowedChip() else Chevron() },
                    )
                }
            }
            row {
                ListRow(
                    title = stringResource(R.string.settings_setup_alerts_title),
                    subtitle = if (grantedPerms > 0) {
                        stringResource(R.string.settings_setup_alerts_done, grantedPerms, permItems.size)
                    } else {
                        stringResource(R.string.settings_setup_alerts_sub)
                    },
                    onClick = { showAlertsPerms = true },
                    leading = { IconTile(R.drawable.ic_notifications, c.primaryContainer, c.onPrimaryContainer) },
                    trailing = { if (allPerms) AllowedChip() else Chevron() },
                )
            }
            if (bandAddress != null) {
                row {
                    ListRow(
                        title = stringResource(R.string.companion_title),
                        subtitle = stringResource(if (associated) R.string.settings_setup_companion_done else R.string.settings_companion_sub),
                        onClick = { if (!associated) askCompanion = true },
                        leading = { IconTile(R.drawable.ic_watch, c.mintContainer, c.onMintContainer) },
                        trailing = { if (associated) AllowedChip() else Chevron() },
                    )
                }
            }
            row {
                ListRow(
                    title = stringResource(R.string.settings_profile),
                    subtitle = if (profile != null) profileSummary(profile) else stringResource(R.string.settings_setup_profile_sub),
                    onClick = { editingProfile = true },
                    leading = { IconTile(R.drawable.ic_accessibility, c.sunContainer, c.onSunContainer) },
                    trailing = { if (profile != null) AllowedChip() else Chevron() },
                )
            }
        }
        Spacer(Modifier.height(8.dp))
    }

    if (showAlertsPerms) {
        MultiPermissionSheet(
            eyebrow = stringResource(R.string.settings_perms_eyebrow),
            title = stringResource(R.string.settings_perms_title),
            body = stringResource(R.string.settings_perms_body),
            privacy = stringResource(R.string.settings_perms_privacy),
            items = permItems,
            onResult = { result ->
                // As the Alerts screen does: call alerts turn on once the phone state is readable.
                if (result[Manifest.permission.READ_PHONE_STATE] == true) features.update { it.copy(callsOn = true) }
                permRefresh++
            },
            onDone = {
                showAlertsPerms = false
                permRefresh++
            },
        )
    }
    if (askNearby) {
        PermissionSheet(
            spec = nearbyPermissionSpec(),
            onAllow = {
                askNearby = false
                nearbyLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
            },
            onDismiss = { askNearby = false },
        )
    }
    if (askHc) {
        PermissionSheet(
            spec = healthConnectPermissionSpec(),
            onAllow = {
                askHc = false
                hcLauncher.launch(HealthConnectExport.PERMISSIONS)
            },
            onDismiss = { askHc = false },
        )
    }
    if (askCompanion && bandAddress != null) {
        PermissionSheet(
            spec = companionPermissionSpec(),
            onAllow = {
                askCompanion = false
                CompanionLink.associate(
                    activityContext = context,
                    address = bandAddress,
                    launch = { companionDialog.launch(IntentSenderRequest.Builder(it).build()) },
                    onDone = { companionRefresh++ },
                    onFailed = { error -> scope.launch { snackbar.showSnackbar(resources.getString(R.string.companion_failed, error?.toString() ?: "?")) } },
                )
            },
            onDismiss = { askCompanion = false },
        )
    }
    if (editingProfile) {
        ProfileEditorSheet(
            featuresSettings.profile,
            onSave = {
                features.saveProfile(it)
                editingProfile = false
            },
            onDismiss = { editingProfile = false },
        )
    }
}

/** The live link, read as a first-run check: connected, connecting, or what to fix. */
@Composable
private fun ConnectionCheckBanner(
    state: SetupUiState,
    onEditKey: () -> Unit,
    onAskNearby: () -> Unit,
    onBluetooth: () -> Unit,
    onRetry: () -> Unit,
    onConnect: () -> Unit,
) {
    val c = Omb.colors
    when (val link = state.link) {
        is LinkState.Connected -> {
            val name = state.band?.name ?: stringResource(R.string.band_your_band)
            val level = link.battery?.levelPercent
            Row(
                Modifier.fillMaxWidth().clip(OmbShapes.banner).background(c.mintContainer).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                IndicatorDisc(Indicator.DOT, c.onMintContainer, c.surface, 44.dp)
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.settings_setup_conn_connected), style = Omb.text.tileLabel, color = c.onMintContainer)
                    Text(
                        if (level != null) stringResource(R.string.settings_setup_conn_connected_battery, name, level) else name,
                        style = Omb.text.rowSub,
                        color = c.onMintContainer,
                    )
                }
            }
        }
        LinkState.Connecting, is LinkState.LoggingIn -> ConnectingBanner()
        is LinkState.Waiting -> when (link.lastError) {
            null -> ConnectingBanner()
            LinkError.BLUETOOTH_OFF -> BluetoothOffBanner(onBluetooth)
            else -> CantReachBanner(onRetry)
        }
        is LinkState.Failed -> when (link.error) {
            LinkError.WRONG_KEY, LinkError.REJECTED -> StatusBanner(
                Tone.ERROR,
                Indicator.DIAMOND,
                stringResource(R.string.settings_setup_conn_wrong_key),
                stringResource(R.string.settings_setup_conn_wrong_key_sub),
                stringResource(R.string.settings_setup_conn_edit_key),
                onEditKey,
            )
            LinkError.NO_PERMISSION -> StatusBanner(
                Tone.WARN,
                Indicator.DOT,
                stringResource(R.string.settings_setup_conn_nearby),
                stringResource(R.string.settings_setup_conn_nearby_sub),
                stringResource(R.string.band_grant_permission),
                onAskNearby,
            )
            LinkError.BLUETOOTH_OFF -> BluetoothOffBanner(onBluetooth)
            LinkError.UNSUPPORTED -> StatusBanner(
                Tone.ERROR,
                Indicator.DIAMOND,
                stringResource(R.string.band_err_unsupported),
                errorNoteText(LinkError.UNSUPPORTED),
                null,
                {},
            )
            else -> CantReachBanner(onRetry)
        }
        LinkState.Idle -> StatusBanner(
            Tone.INFO,
            Indicator.DOT,
            stringResource(R.string.settings_setup_conn_idle),
            stringResource(R.string.settings_setup_conn_idle_sub),
            stringResource(R.string.conn_connect),
            onConnect,
        )
    }
}

@Composable
private fun ConnectingBanner() {
    StatusBanner(
        Tone.INFO,
        Indicator.SPINNER,
        stringResource(R.string.settings_setup_conn_connecting),
        stringResource(R.string.settings_setup_conn_verifying),
        null,
        {},
    )
}

@Composable
private fun BluetoothOffBanner(onTurnOn: () -> Unit) {
    StatusBanner(
        Tone.WARN,
        Indicator.DOT,
        stringResource(R.string.settings_setup_conn_bt_off),
        stringResource(R.string.settings_setup_conn_bt_off_sub),
        stringResource(R.string.bn_turn_on),
        onTurnOn,
    )
}

@Composable
private fun CantReachBanner(onRetry: () -> Unit) {
    StatusBanner(
        Tone.WARN,
        Indicator.DOT,
        stringResource(R.string.settings_setup_conn_cant_reach),
        stringResource(R.string.settings_setup_conn_cant_reach_sub),
        stringResource(R.string.settings_setup_conn_retry),
        onRetry,
    )
}

/** Step 3's sticky footer: leaves setup for the app. */
@Composable
internal fun StepThreeFooter(onFinish: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        PillButton(
            stringResource(R.string.settings_setup_open_app),
            onFinish,
            Modifier.fillMaxWidth().height(56.dp),
            large = true,
        )
    }
}
