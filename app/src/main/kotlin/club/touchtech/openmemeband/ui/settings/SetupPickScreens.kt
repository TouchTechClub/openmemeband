package club.touchtech.openmemeband.ui.settings

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.PairedDevice
import club.touchtech.openmemeband.data.PairedDevices
import club.touchtech.openmemeband.protocol.devices.DeviceKind
import club.touchtech.openmemeband.ui.components.BadgeTone
import club.touchtech.openmemeband.ui.components.BandBadge
import club.touchtech.openmemeband.ui.components.BandFace
import club.touchtech.openmemeband.ui.components.DeviceGlyph
import club.touchtech.openmemeband.ui.components.DeviceTierStrip
import club.touchtech.openmemeband.ui.components.OmbDialog
import club.touchtech.openmemeband.ui.components.PermissionSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.TierTag
import club.touchtech.openmemeband.ui.components.UnsupportedTag
import club.touchtech.openmemeband.ui.components.corners
import club.touchtech.openmemeband.ui.components.nearbyPermissionSpec
import club.touchtech.openmemeband.ui.components.shortReason
import club.touchtech.openmemeband.ui.setup.ImportStatus
import club.touchtech.openmemeband.ui.setup.SetupFlow
import club.touchtech.openmemeband.ui.setup.SetupUiState
import club.touchtech.openmemeband.ui.theme.Omb

// ------------------------------------------------------------------ Start (first run only)

/** The welcome: what the app is, then "Find my paired band" (which asks for Nearby devices). */
@Composable
internal fun SetupStartScreen(onFind: () -> Unit, onSkip: () -> Unit) {
    val c = Omb.colors
    val (restoring, launchRestore) = rememberRestoreBackupAction()
    SetupPage(
        topBar = null,
        centered = true,
        footer = {
            PillButton(
                stringResource(R.string.setup_start_find),
                onFind,
                Modifier.fillMaxWidth().heightIn(min = 56.dp),
                large = true,
                icon = R.drawable.ic_bluetooth,
            )
            SetupCaption(stringResource(R.string.setup_start_find_caption))
            Gap(4.dp)
            SetupLinks(
                first = stringResource(if (restoring) R.string.setup_start_restoring else R.string.setup_start_restore) to { if (!restoring) launchRestore() },
                second = stringResource(R.string.settings_setup_skip) to onSkip,
                firstIcon = R.drawable.ic_history,
            )
        },
    ) {
        Gap(28.dp)
        BandBadge(BadgeTone.PRIMARY, BandFace.Clock("09", "41"), Modifier.size(180.dp), accents = true)
        Gap(20.dp)
        Text(
            stringResource(R.string.app_name).uppercase(),
            style = Omb.text.eyebrow.copy(fontSize = Omb.text.meta.fontSize),
            color = c.primary,
        )
        Gap(6.dp)
        SetupHeading(stringResource(R.string.setup_start_title), size = 30, center = true)
        Gap(10.dp)
        SetupLead(stringResource(R.string.setup_start_body), Modifier.widthIn(max = 320.dp), center = true)
        Gap(20.dp)
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(c.surfaceContainer).padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(painterResource(R.drawable.ic_shield_check), null, Modifier.size(20.dp), tint = c.primary)
            Text(stringResource(R.string.setup_start_pairing), style = Omb.text.rowSub.copy(fontWeight = FontWeight.Bold, lineHeight = 1.32.em), color = c.text)
        }
        Gap(12.dp)
    }
}

// ------------------------------------------------------------------ Which band is yours?

/**
 * The phone's paired devices: recognised and Xiaomi-looking ones in one list (tested first),
 * everything else folded under "Other Bluetooth devices". Tapping a row picks it; another band
 * than the one with a saved key asks first, since switching removes that key.
 */
@Composable
internal fun SetupBandScreen(state: SetupUiState, flow: SetupFlow, onBack: () -> Unit, onPicked: () -> Unit) {
    val context = LocalContext.current
    val tick = rememberSettingsResumeTick()
    var refresh by remember { mutableIntStateOf(0) }
    val hasPermission = remember(tick, refresh) { PairedDevices.hasPermission(context) }
    val bluetoothOn = remember(tick, refresh) { runCatching { PairedDevices.isBluetoothOn(context) }.getOrDefault(false) }
    var askNearby by remember { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh++ }
    val bluetoothLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh++ }

    LaunchedEffect(hasPermission, bluetoothOn, refresh) {
        if (hasPermission && bluetoothOn) flow.openPicker()
    }
    var switchTo by remember { mutableStateOf<PairedDevice?>(null) }
    val choose = { device: PairedDevice ->
        flow.chooseBand(device)
        onPicked()
    }
    val pick = { device: PairedDevice ->
        val saved = state.band
        if (state.savedKey != null && saved != null && !device.address.equals(saved.address, ignoreCase = true)) switchTo = device else choose(device)
    }

    SetupPage(
        topBar = {
            SetupTopBar(
                onBack = onBack,
                trailing = { SetupIconButton(R.drawable.ic_refresh, stringResource(R.string.setup_band_refresh), { refresh++ }) },
            ) { SetupProgress(step = 1) }
        },
        footer = {
            CalmNote(htmlString(R.string.setup_band_not_listed), R.drawable.ic_help_outline)
        },
    ) {
        Gap(8.dp)
        SetupHeading(stringResource(R.string.setup_band_title))
        Gap(6.dp)
        SetupLead(stringResource(R.string.setup_band_sub))
        Gap(18.dp)
        when {
            !hasPermission -> SetupNotice(
                R.drawable.ic_shield_check,
                stringResource(R.string.band_permission_needed),
                stringResource(R.string.band_grant_permission),
                { askNearby = true },
            )
            !bluetoothOn -> SetupNotice(
                R.drawable.ic_bluetooth,
                stringResource(R.string.band_bluetooth_off),
                stringResource(R.string.bn_turn_on),
                { runCatching { bluetoothLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) } },
            )
            state.picker == null -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(28.dp), color = Omb.colors.primary, strokeWidth = 3.dp)
            }
            else -> {
                // Anything the registry can place (a known device, or a name that looks Xiaomi) is a
                // candidate, except devices it knows can't work: those are listed apart, with the reason.
                val (placed, others) = state.picker.partition { it.profile != null }
                val (unsupported, wearables) = placed.partition { it.profile?.unsupported != null }
                val current = state.band?.address
                if (state.picker.isEmpty()) {
                    SetupNotice(R.drawable.ic_bluetooth, stringResource(R.string.band_picker_empty), tone = PillTone.NEUTRAL)
                }
                if (wearables.isNotEmpty()) DeviceList(wearables, current, pick)
                if (unsupported.isNotEmpty()) {
                    if (wearables.isNotEmpty()) Gap(12.dp)
                    DeviceList(unsupported, current, pick)
                }
                if (others.isNotEmpty()) {
                    if (placed.isNotEmpty()) Gap(12.dp)
                    OtherDevices(others, current, pick)
                }
            }
        }
        Gap(16.dp)
    }

    val savedBand = state.band
    switchTo?.let { device ->
        if (savedBand != null) {
            SwitchBandDialog(
                to = device,
                from = savedBand.name,
                fromAddress = savedBand.address,
                onSwitch = {
                    switchTo = null
                    choose(device)
                },
                onDismiss = { switchTo = null },
            )
        }
    }

    if (askNearby) {
        PermissionSheet(
            spec = nearbyPermissionSpec(),
            onAllow = {
                askNearby = false
                permissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
            },
            onDismiss = { askNearby = false },
        )
    }
}

/**
 * "Switch to <band>? The saved key for <band> will be removed." Two bands with the same name are
 * told apart by the end of their address.
 */
@Composable
private fun SwitchBandDialog(to: PairedDevice, from: String?, fromAddress: String, onSwitch: () -> Unit, onDismiss: () -> Unit) {
    val c = Omb.colors
    val unnamed = stringResource(R.string.band_unnamed)
    val toName = to.name ?: unnamed
    val fromName = from ?: unnamed
    val same = toName == fromName
    OmbDialog(
        onDismiss = onDismiss,
        title = {
            Text(
                stringResource(R.string.setup_band_switch_title, if (same) "$toName (${to.address.takeLast(5)})" else toName),
                style = Omb.text.cardTitle,
                color = c.text,
            )
        },
        confirmButton = { PillButton(stringResource(R.string.setup_band_switch_confirm), onSwitch, style = PillStyle.TEXT, content = c.onRoseContainer) },
        dismissButton = { PillButton(stringResource(R.string.cancel), onDismiss, style = PillStyle.TEXT) },
    ) {
        Text(
            stringResource(R.string.setup_band_switch_body, if (same) "$fromName (${fromAddress.takeLast(5)})" else fromName),
            style = Omb.text.body,
            color = c.text,
        )
    }
}

/** Rows joined into one rounded group: big corners outside, small ones between rows. */
private fun groupShape(index: Int, count: Int): Shape {
    val big = 24.dp
    val small = 6.dp
    val top = if (index == 0) big else small
    val bottom = if (index == count - 1) big else small
    return corners(top, top, bottom, bottom)
}

@Composable
private fun DeviceList(devices: List<PairedDevice>, current: String?, onPick: (PairedDevice) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        devices.forEachIndexed { i, device ->
            DeviceRow(device, groupShape(i, devices.size), current = device.address.equals(current, ignoreCase = true), onClick = { onPick(device) })
        }
    }
}

/**
 * One device: its mark, its name, its tier tag, and a chevron (a check for the band in use). A
 * device the registry knows can't work isn't offered: it shows why, dimmed, and can't be tapped.
 */
@Composable
internal fun DeviceRow(device: PairedDevice, shape: Shape, current: Boolean = false, showTier: Boolean = true, onClick: () -> Unit) {
    val c = Omb.colors
    val name = device.name ?: stringResource(R.string.band_unnamed)
    val watch = device.profile?.kind == DeviceKind.WATCH || name.contains("watch", ignoreCase = true)
    val unsupported = device.profile?.unsupported
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .clip(shape)
            .background(c.surfaceContainer)
            .then(if (unsupported == null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier.semantics(mergeDescendants = true) {})
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        DeviceGlyph(watch, if (unsupported != null) Modifier.alpha(0.45f) else Modifier)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(name, style = Omb.text.rowTitle.copy(fontWeight = FontWeight.Black), color = if (unsupported != null) c.textSecondary else c.text)
            when {
                unsupported != null -> {
                    UnsupportedTag(unsupported)
                    Text(stringResource(unsupported.shortReason()), style = Omb.text.rowSub, color = c.textSecondary)
                }
                showTier -> device.profile?.let { TierTag(it.tier) }
            }
        }
        when {
            unsupported != null -> Unit
            current -> Icon(painterResource(R.drawable.ic_check), stringResource(R.string.setup_band_current), Modifier.size(22.dp), tint = c.primary)
            else -> Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(22.dp), tint = c.textSecondary)
        }
    }
}

/** "Other Bluetooth devices (n)": folded, with their names on one line; opens to the same rows. */
@Composable
private fun OtherDevices(devices: List<PairedDevice>, current: String?, onPick: (PairedDevice) -> Unit) {
    val c = Omb.colors
    var open by rememberSaveable { mutableStateOf(false) }
    val unnamed = stringResource(R.string.band_unnamed)
    val toggleLabel = stringResource(if (open) R.string.setup_band_others_hide else R.string.setup_band_others_show)
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(if (open) groupShape(0, devices.size + 1) else RoundedCornerShape(20.dp))
                .background(c.surfaceContainer)
                .clickable(role = Role.Button, onClickLabel = toggleLabel) { open = !open }
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_bluetooth), null, Modifier.size(20.dp), tint = c.textSecondary)
            }
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.setup_band_others, devices.size), style = Omb.text.rowTitle, color = c.text)
                Text(
                    devices.joinToString(", ") { it.name ?: unnamed },
                    style = Omb.text.rowSub,
                    color = c.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(painterResource(if (open) R.drawable.ic_expand_less else R.drawable.ic_expand_more), null, Modifier.size(22.dp), tint = c.textSecondary)
        }
        if (open) {
            devices.forEachIndexed { i, device ->
                DeviceRow(
                    device,
                    groupShape(i + 1, devices.size + 1),
                    current = device.address.equals(current, ignoreCase = true),
                    showTier = false,
                    onClick = { onPick(device) },
                )
            }
        }
    }
}

// ------------------------------------------------------------------ Bring over your key

/**
 * The key: the chosen band (tap to change), its tier note, four steps to get the log file out
 * of Mi Fitness, then "Pick Mi Fitness log (.zip)". A saved key can be connected as it is.
 */
@Composable
internal fun SetupKeyScreen(
    state: SetupUiState,
    flow: SetupFlow,
    onBack: () -> Unit,
    onChangeBand: () -> Unit,
    onPickLogs: () -> Unit,
    onPaste: () -> Unit,
    onConnectSaved: () -> Unit,
) {
    val c = Omb.colors
    val profile by flow.profile.collectAsStateWithLifecycle()
    val band = state.band
    val savedTail = state.savedKey?.toHex()?.takeLast(4)?.takeIf { state.keyInput.isEmpty() }
    val working = state.import == ImportStatus.Working

    SetupPage(
        topBar = { SetupTopBar(onBack = onBack) { SetupProgress(step = 2) } },
        footer = {
            ImportStatusLine(state.import)
            if (savedTail != null) {
                CalmNote(htmlString(R.string.setup_key_saved, savedTail), R.drawable.ic_check_circle)
                Gap(12.dp)
                PillButton(stringResource(R.string.setup_key_connect_saved), onConnectSaved, Modifier.fillMaxWidth().heightIn(min = 56.dp), large = true)
                Gap(8.dp)
                PillButton(
                    stringResource(R.string.setup_key_pick),
                    onPickLogs,
                    Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    style = PillStyle.TONAL,
                    enabled = !working,
                    icon = R.drawable.ic_upload_file,
                    container = c.primaryContainer,
                    content = c.onPrimaryContainer,
                )
            } else {
                PillButton(
                    stringResource(R.string.setup_key_pick),
                    onPickLogs,
                    Modifier.fillMaxWidth().heightIn(min = 56.dp),
                    large = true,
                    enabled = !working,
                    icon = R.drawable.ic_upload_file,
                )
            }
            Gap(4.dp)
            SetupLink(stringResource(R.string.setup_key_paste_instead), onPaste)
        },
    ) {
        Gap(4.dp)
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(c.surfaceContainer)
                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.band_change), onClick = onChangeBand)
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val name = band?.name ?: stringResource(R.string.band_unnamed)
            DeviceGlyph(watch = profile?.kind == DeviceKind.WATCH || name.contains("watch", ignoreCase = true))
            Text(name, style = Omb.text.rowTitle.copy(fontWeight = FontWeight.Black), color = c.text, modifier = Modifier.weight(1f))
            Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(22.dp), tint = c.textSecondary)
        }
        profile?.let {
            Gap(10.dp)
            DeviceTierStrip(it.tier)
        }
        Gap(22.dp)
        SetupHeading(stringResource(R.string.setup_key_title), size = 28)
        Gap(8.dp)
        SetupLead(stringResource(R.string.setup_key_body))
        Gap(10.dp)
        listOf(R.string.setup_key_step1, R.string.setup_key_step2, R.string.setup_key_step3, R.string.setup_key_step4).forEachIndexed { i, step ->
            KeyStepRow(i + 1, htmlString(step))
        }
        Gap(8.dp)
    }
}

/** One of the four steps: the number in a round primary-container disc, the text beside it. */
@Composable
private fun KeyStepRow(number: Int, text: AnnotatedString) {
    val c = Omb.colors
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(Modifier.size(38.dp).clip(CircleShape).background(c.primaryContainer), contentAlignment = Alignment.Center) {
            Text("$number", style = Omb.text.figureS.copy(fontSize = Omb.text.figureM.fontSize), color = c.onPrimaryContainer)
        }
        Text(text, style = Omb.text.body.copy(lineHeight = 1.36.em), color = c.text, modifier = Modifier.weight(1f))
    }
}

/** Under the steps, by the button: looking for the key, or why nothing came of the file. */
@Composable
private fun ImportStatusLine(status: ImportStatus) {
    val c = Omb.colors
    when (status) {
        ImportStatus.Working -> Row(
            Modifier.fillMaxWidth().padding(bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
        ) {
            CircularProgressIndicator(Modifier.size(18.dp), color = c.primary, strokeWidth = 2.5.dp)
            Text(stringResource(R.string.import_working), style = Omb.text.rowSub, color = c.textSecondary)
        }
        ImportStatus.NothingFound -> ImportProblem(stringResource(R.string.import_nothing))
        is ImportStatus.Error -> ImportProblem(stringResource(R.string.import_error, status.message))
        ImportStatus.None, is ImportStatus.Choose, is ImportStatus.Filled -> Unit
    }
}

@Composable
private fun ImportProblem(text: String) {
    val c = Omb.colors
    Row(
        Modifier.fillMaxWidth().padding(bottom = 12.dp).clip(RoundedCornerShape(18.dp)).background(c.roseContainer).padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(painterResource(R.drawable.ic_error), null, Modifier.padding(top = 1.dp).size(18.dp), tint = c.onRoseContainer)
        Text(text, style = Omb.text.rowSub.copy(lineHeight = 1.36.em), color = c.onRoseContainer, modifier = Modifier.weight(1f))
    }
}
