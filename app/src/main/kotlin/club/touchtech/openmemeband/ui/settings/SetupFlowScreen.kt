package club.touchtech.openmemeband.ui.settings

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.delete
import androidx.compose.foundation.text.input.insert
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.PairedDevice
import club.touchtech.openmemeband.data.PairedDevices
import club.touchtech.openmemeband.protocol.keyimport.FoundKey
import club.touchtech.openmemeband.ui.LocalSnackbar
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.OmbTopBar
import club.touchtech.openmemeband.ui.components.PermissionSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.corners
import club.touchtech.openmemeband.ui.components.nearbyPermissionSpec
import club.touchtech.openmemeband.ui.components.rememberHoistedTextFieldState
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.setup.ImportStatus
import club.touchtech.openmemeband.ui.setup.KeyValidation
import club.touchtech.openmemeband.ui.setup.SetupUiState
import club.touchtech.openmemeband.ui.setup.SetupViewModel
import club.touchtech.openmemeband.ui.theme.Omb
import kotlinx.coroutines.launch

/** What happens after the key is saved. */
private enum class AfterSave { NONE, ASK_NEARBY, FIRST_RUN_PERMISSIONS }

/**
 * Setup: step 1 chooses the band from the phone's paired devices, step 2 adds its auth key and
 * connects. [asRoot]: shown instead of the tabs (first run); leaves with `finishSetup()`.
 */
@Composable
fun SetupFlowScreen(asRoot: Boolean, setup: SetupViewModel = viewModel(), settingsVm: SettingsViewModel = viewModel()) {
    val navigator = nav
    val saved by settingsVm.saved.collectAsStateWithLifecycle()
    val state by setup.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val features: FeaturesViewModel = viewModel()
    var choosing by rememberSaveable { mutableStateOf(false) }
    var after by remember { mutableStateOf(AfterSave.NONE) }

    fun leave() {
        if (asRoot) navigator.finishSetup() else navigator.back()
    }

    val nearbyAfterSave = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) settingsVm.connect()
        if (asRoot) after = AfterSave.FIRST_RUN_PERMISSIONS else leave()
    }

    // Wait for the saved band to load, so the wrong step never flashes.
    val loaded = saved ?: run {
        Box(Modifier.fillMaxSize().background(Omb.colors.surface))
        return
    }
    val bandChosen = loaded.band != null
    BackHandler(enabled = choosing && bandChosen) { choosing = false }
    val step = if (!bandChosen || choosing) 1 else 2

    val savedText = stringResource(R.string.settings_setup_saved)
    val pairedText = stringResource(R.string.pair_new_done)
    val onSave = {
        val allowed = PairedDevices.hasPermission(context)
        val input = state.keyInput
        settingsVm.saveKey(input, connect = allowed) {
            setup.onKeyInputChanged("")
            setup.dismissImport()
            scope.launch { snackbar.showSnackbar(savedText) }
            after = when {
                !allowed -> AfterSave.ASK_NEARBY
                asRoot -> AfterSave.FIRST_RUN_PERMISSIONS
                else -> AfterSave.NONE
            }
            if (allowed && !asRoot) leave()
        }
    }
    val onConnectOnly = {
        if (PairedDevices.hasPermission(context)) {
            settingsVm.connect()
            if (asRoot) after = AfterSave.FIRST_RUN_PERMISSIONS else leave()
        } else {
            after = AfterSave.ASK_NEARBY
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(Omb.colors.surface)
            .windowInsetsPadding(WindowInsets.statusBars)
            .windowInsetsPadding(WindowInsets.navigationBars)
            .imePadding(),
    ) {
        if (!asRoot || (step == 1 && bandChosen)) {
            OmbTopBar("", onBack = { if (step == 1 && bandChosen && choosing) choosing = false else leave() })
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            if (step == 1) {
                StepOne(state, setup, onChosen = { choosing = false }, onPaired = {
                    choosing = false
                    scope.launch { snackbar.showSnackbar(pairedText) }
                    if (asRoot) after = AfterSave.FIRST_RUN_PERMISSIONS else leave()
                })
            } else {
                StepTwo(state, setup, onChange = { choosing = true })
            }
        }
        if (step == 2) {
            SetupFooter(state, onSave = onSave, onConnect = onConnectOnly)
        }
    }

    (state.import as? ImportStatus.Choose)?.let { choose ->
        ImportChoiceSheet(choose.options, onPick = setup::chooseImported, onDismiss = setup::dismissImport)
    }

    when (after) {
        AfterSave.NONE -> Unit
        AfterSave.ASK_NEARBY -> PermissionSheet(
            spec = nearbyPermissionSpec(),
            onAllow = {
                after = AfterSave.NONE
                nearbyAfterSave.launch(Manifest.permission.BLUETOOTH_CONNECT)
            },
            onDismiss = {
                after = if (asRoot) AfterSave.FIRST_RUN_PERMISSIONS else AfterSave.NONE
                if (!asRoot) leave()
            },
        )
        AfterSave.FIRST_RUN_PERMISSIONS -> MultiPermissionSheet(
            eyebrow = stringResource(R.string.settings_perms_eyebrow),
            title = stringResource(R.string.settings_perms_title),
            body = stringResource(R.string.settings_perms_body),
            privacy = stringResource(R.string.settings_perms_privacy),
            items = firstRunPermissionItems(),
            onResult = { result ->
                // As the Alerts screen does: call alerts turn on once the phone state is readable.
                if (result[Manifest.permission.READ_PHONE_STATE] == true) features.update { it.copy(callsOn = true) }
            },
            onDone = {
                after = AfterSave.NONE
                navigator.finishSetup()
            },
        )
    }
}

// ------------------------------------------------------------------ Intro

@Composable
private fun SetupIntro(stepLabel: String, title: String, body: String) {
    Row(
        Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 20.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stepLabel.uppercase(), style = Omb.text.eyebrow, color = Omb.colors.primary)
            Text(title, style = Omb.text.sheetTitle.copy(fontSize = 34.sp, letterSpacing = (-0.85).sp), color = Omb.colors.text)
            Text(body, style = Omb.text.body, color = Omb.colors.textSecondary)
        }
        BandIllustration(Modifier.size(112.dp))
    }
}

/** The design's band on a scalloped badge, drawn in the theme's colours. */
@Composable
private fun BandIllustration(modifier: Modifier) {
    val c = Omb.colors
    val badge = c.primaryContainer
    val strap = c.onPrimaryContainer.copy(alpha = 0.25f)
    val body = if (c.isDark) c.surface else c.onPrimaryContainer
    val screen = c.primary
    Canvas(modifier) {
        val k = size.minDimension / 200f
        val path = Path()
        BADGE_POINTS.forEachIndexed { i, (x, y) -> if (i == 0) path.moveTo(x * k, y * k) else path.lineTo(x * k, y * k) }
        path.close()
        drawPath(path, badge)
        drawRoundRect(strap, Offset(88 * k, 22 * k), Size(24 * k, 156 * k), CornerRadius(12 * k))
        drawRoundRect(body, Offset(68 * k, 54 * k), Size(64 * k, 92 * k), CornerRadius(26 * k))
        drawRoundRect(screen, Offset(75 * k, 61 * k), Size(50 * k, 78 * k), CornerRadius(20 * k))
    }
}

private val BADGE_POINTS: List<Pair<Float, Float>> = (
    "100,2 106,4 112,9 117,14 122,17 128,17 135,15 143,14 149,15 153,20 156,27 158,34 161,39 166,42 173,44 180,47 185,51 186,57 " +
        "185,65 183,72 183,78 186,83 191,88 196,94 198,100 196,106 191,112 186,117 183,122 183,128 185,135 186,143 185,149 180,153 " +
        "173,156 166,158 161,161 158,166 156,173 153,180 149,185 143,186 135,185 128,183 122,183 117,186 112,191 106,196 100,198 " +
        "94,196 88,191 83,186 78,183 72,183 65,185 57,186 51,185 47,180 44,173 42,166 39,161 34,158 27,156 20,153 15,149 14,143 " +
        "15,135 17,128 17,122 14,117 9,112 4,106 2,100 4,94 9,88 14,83 17,78 17,72 15,65 14,57 15,51 20,47 27,44 34,42 39,39 42,34 " +
        "44,27 47,20 51,15 57,14 65,15 72,17 78,17 83,14 88,9 94,4"
    ).split(' ').map { p -> p.split(',').let { it[0].toFloat() to it[1].toFloat() } }

// ------------------------------------------------------------------ Step 1: the band

@Composable
private fun StepOne(state: SetupUiState, setup: SetupViewModel, onChosen: () -> Unit, onPaired: () -> Unit) {
    val context = LocalContext.current
    val c = Omb.colors
    val tick = rememberSettingsResumeTick()
    var refresh by remember { mutableIntStateOf(0) }
    val hasPermission = remember(tick, refresh) { PairedDevices.hasPermission(context) }
    val bluetoothOn = remember(tick, refresh) { runCatching { PairedDevices.isBluetoothOn(context) }.getOrDefault(false) }
    var askNearby by remember { mutableStateOf(false) }
    var pairingNew by rememberSaveable { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh++ }
    val bluetoothLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh++ }

    LaunchedEffect(hasPermission, bluetoothOn, refresh) {
        if (hasPermission && bluetoothOn) setup.openPicker()
    }

    SetupIntro(
        stringResource(R.string.settings_setup_step, 1, 2),
        stringResource(R.string.settings_setup_choose_title),
        stringResource(R.string.settings_setup_choose_body),
    )
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(32.dp)).background(c.primaryContainer).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            StepHead("1", stringResource(R.string.settings_setup_pick_title), stringResource(R.string.settings_setup_pick_sub))
            when {
                !hasPermission -> {
                    Text(stringResource(R.string.band_permission_needed), style = Omb.text.rowSub, color = c.onPrimaryContainer)
                    PillButton(stringResource(R.string.band_grant_permission), { askNearby = true })
                }
                !bluetoothOn -> {
                    Text(stringResource(R.string.band_bluetooth_off), style = Omb.text.rowSub, color = c.onPrimaryContainer)
                    PillButton(stringResource(R.string.bn_turn_on), {
                        runCatching { bluetoothLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }
                    })
                }
                else -> {
                    val devices = state.picker.orEmpty()
                    if (devices.isEmpty()) {
                        Text(stringResource(R.string.band_picker_empty), style = Omb.text.rowSub, color = c.onPrimaryContainer)
                    } else {
                        val (bands, others) = devices.partition { it.isMiBand10 }
                        if (bands.isNotEmpty()) DeviceGroup(stringResource(R.string.band_picker_recommended), bands, state.band?.address) { setup.chooseBand(it); onChosen() }
                        if (others.isNotEmpty()) DeviceGroup(stringResource(R.string.band_picker_other), others, state.band?.address) { setup.chooseBand(it); onChosen() }
                    }
                    PillButton(
                        stringResource(R.string.settings_setup_refresh),
                        { refresh++ },
                        style = PillStyle.OUTLINED,
                        content = c.onPrimaryContainer,
                        modifier = Modifier.height(40.dp),
                    )
                }
            }
        }
        PairNewCard(onClick = { pairingNew = true })
        HelpCard(stringResource(R.string.settings_setup_not_listed), stringResource(R.string.settings_setup_not_listed_body))
        Spacer(Modifier.height(16.dp))
    }
    if (pairingNew) {
        PairNewBandSheet(onDismiss = { pairingNew = false }, onPaired = {
            pairingNew = false
            onPaired()
        })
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

/** Entry to pairing a new or reset band here, with no Mi Fitness and no account. */
@Composable
private fun PairNewCard(onClick: () -> Unit) {
    val c = Omb.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(c.surfaceContainer)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(c.primary), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_add), null, Modifier.size(22.dp), tint = c.onPrimary)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(R.string.pair_new_card_title), style = Omb.text.rowTitle, color = c.text)
            Text(stringResource(R.string.pair_new_card_sub), style = Omb.text.rowSub, color = c.textSecondary)
        }
        Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(20.dp), tint = c.textSecondary)
    }
}

@Composable
private fun DeviceGroup(title: String, devices: List<PairedDevice>, current: String?, onPick: (PairedDevice) -> Unit) {
    val c = Omb.colors
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            title.uppercase(),
            style = Omb.text.meta.copy(fontWeight = Omb.text.eyebrow.fontWeight, letterSpacing = Omb.text.eyebrow.letterSpacing),
            color = c.onPrimaryContainer,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(c.surface)) {
            devices.forEachIndexed { i, device ->
                if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(c.primaryContainer))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 60.dp)
                        .clickable(role = Role.Button) { onPick(device) }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(Modifier.size(36.dp).clip(CircleShape).background(c.primaryContainer), contentAlignment = Alignment.Center) {
                        Icon(painterResource(R.drawable.ic_bluetooth), null, Modifier.size(18.dp), tint = c.onPrimaryContainer)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(device.name ?: stringResource(R.string.band_unnamed), style = Omb.text.rowTitle, color = c.text)
                        Text(device.address, style = Omb.text.rowSub.copy(fontFamily = FontFamily.Monospace), color = c.textSecondary)
                    }
                    if (device.address.equals(current, ignoreCase = true)) {
                        Icon(painterResource(R.drawable.ic_check), null, Modifier.size(20.dp), tint = c.primary)
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ Step 2: the key

@Composable
private fun StepTwo(state: SetupUiState, setup: SetupViewModel, onChange: () -> Unit) {
    val c = Omb.colors
    val context = LocalContext.current
    val tick = rememberSettingsResumeTick()
    val allowed = remember(tick) { PairedDevices.hasPermission(context) }
    SetupIntro(
        stringResource(R.string.settings_setup_step, 2, 2),
        stringResource(R.string.settings_setup_key_title),
        stringResource(R.string.settings_setup_key_body),
    )
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // The paired band.
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(c.surfaceContainer).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.size(36.dp).clip(CircleShape).background(c.mintContainer), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_check), null, Modifier.size(20.dp), tint = c.onMintContainer)
            }
            Column(Modifier.weight(1f)) {
                Text(state.band?.name ?: stringResource(R.string.band_unnamed), style = Omb.text.rowTitle, color = c.text)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(painterResource(R.drawable.ic_bluetooth), null, Modifier.size(14.dp), tint = c.textSecondary)
                    Text(
                        stringResource(if (allowed) R.string.settings_setup_paired else R.string.settings_setup_paired_no_nearby),
                        style = Omb.text.rowSub,
                        color = c.textSecondary,
                    )
                }
            }
            PillButton(stringResource(R.string.band_change), onChange, style = PillStyle.TEXT)
        }
        KeyStep(state, setup)
        HelpCard(stringResource(R.string.settings_setup_help_title), stringResource(R.string.settings_setup_help_body))
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun StepHead(number: String, title: String, sub: String) {
    val c = Omb.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(36.dp).clip(CircleShape).background(c.primary), contentAlignment = Alignment.Center) {
            Text(number, style = Omb.text.rowTitle, color = c.onPrimary)
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = Omb.text.cardTitle.copy(fontSize = 17.sp), color = c.onPrimaryContainer)
            Text(sub, style = Omb.text.rowSub, color = c.onPrimaryContainer)
        }
    }
}

@Composable
private fun KeyStep(state: SetupUiState, setup: SetupViewModel) {
    val c = Omb.colors
    val clipboard = LocalClipboard.current
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    // The key shows in full only while it's being entered; the eye hides it.
    var visible by rememberSaveable { mutableStateOf(true) }
    val pickLogs = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) setup.importLogs(uri) }
    val validation = state.keyValidation
    val bad = validation is KeyValidation.NotHex || validation is KeyValidation.WrongLength

    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(32.dp)).background(c.primaryContainer).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        StepHead("2", stringResource(R.string.settings_setup_add_key), stringResource(R.string.settings_setup_key_format))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val fieldShape = corners(16.dp, 16.dp, 4.dp, 4.dp)
            val keyDescription = stringResource(R.string.key_card_title)
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 64.dp)
                    .clip(fieldShape)
                    .background(c.surface)
                    .drawUnderline(if (bad) c.error else c.primary)
                    .padding(start = 14.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.key_card_title), style = Omb.text.meta, color = if (bad) c.error else c.primary)
                    val key = rememberHoistedTextFieldState(state.keyInput, setup::onKeyInputChanged)
                    BasicTextField(
                        state = key,
                        inputTransformation = KeyInput,
                        textStyle = Omb.text.chip.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 16.sp, letterSpacing = 0.4.sp, color = c.text),
                        cursorBrush = SolidColor(c.primary),
                        outputTransformation = keyGroups(visible),
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.None,
                            autoCorrectEnabled = false,
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done,
                        ),
                        onKeyboardAction = { focus.clearFocus() },
                        lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 3),
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = keyDescription },
                        decorator = { inner ->
                            Box {
                                if (key.text.isEmpty()) {
                                    Text(
                                        stringResource(R.string.settings_setup_key_placeholder),
                                        style = Omb.text.chip.copy(fontFamily = FontFamily.Monospace, fontSize = 16.sp),
                                        color = c.textSecondary.copy(alpha = 0.6f),
                                    )
                                }
                                inner()
                            }
                        },
                    )
                }
                Box(
                    Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button) { visible = !visible },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(if (visible) R.drawable.ic_visibility else R.drawable.ic_visibility_off),
                        stringResource(if (visible) R.string.key_hide else R.string.key_show),
                        Modifier.size(20.dp),
                        tint = c.textSecondary,
                    )
                }
            }
            ValidationLine(state)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(
                stringResource(R.string.key_paste),
                {
                    scope.launch {
                        val text = clipboard.getClipEntry()?.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text
                        if (text != null) setup.onKeyInputChanged(text.toString().filterNot { it.isWhitespace() }.lowercase())
                    }
                },
                modifier = Modifier.height(40.dp),
                icon = R.drawable.ic_content_paste,
                container = if (c.isDark) c.onPrimaryContainer else c.surface,
                content = if (c.isDark) c.primaryContainer else c.onPrimaryContainer,
            )
            PillButton(
                stringResource(R.string.settings_setup_find_logs),
                { pickLogs.launch(arrayOf("application/zip", "application/x-zip-compressed", "text/plain", "application/octet-stream")) },
                modifier = Modifier.height(40.dp),
                style = PillStyle.OUTLINED,
                enabled = state.import != ImportStatus.Working,
                icon = R.drawable.ic_history,
                content = c.onPrimaryContainer,
            )
        }
        when (val status = state.import) {
            ImportStatus.None, is ImportStatus.Choose -> Unit
            ImportStatus.Working -> {
                Text(stringResource(R.string.import_working), style = Omb.text.rowSub, color = c.onPrimaryContainer)
                LinearProgressIndicator(Modifier.fillMaxWidth(), color = c.primary, trackColor = c.surface)
            }
            ImportStatus.NothingFound -> Text(stringResource(R.string.import_nothing), style = Omb.text.rowSub, color = c.error)
            is ImportStatus.Error -> Text(stringResource(R.string.import_error, status.message), style = Omb.text.rowSub, color = c.error)
            is ImportStatus.Filled -> Text(stringResource(R.string.settings_setup_import_filled, status.from.label()), style = Omb.text.rowSub, color = c.onPrimaryContainer)
        }
    }
}

/** The underline under the key field, 2 dp in primary (error when the key is wrong). */
private fun Modifier.drawUnderline(color: Color): Modifier = drawWithContent {
    drawContent()
    val h = 2.dp.toPx()
    drawRect(color, topLeft = Offset(0f, size.height - h), size = Size(size.width, h))
}

@Composable
private fun ValidationLine(state: SetupUiState) {
    val c = Omb.colors
    val validation = state.keyValidation
    val (icon, text, color) = when {
        validation == KeyValidation.Valid -> Triple(R.drawable.ic_check_circle, stringResource(R.string.key_hint_valid), c.onMintContainer)
        validation == KeyValidation.NotHex -> Triple(R.drawable.ic_error, stringResource(R.string.key_error_not_hex), c.error)
        validation is KeyValidation.WrongLength -> Triple(R.drawable.ic_error, stringResource(R.string.key_error_length, validation.hexDigits), c.error)
        state.savedKey != null -> Triple(R.drawable.ic_check_circle, stringResource(R.string.settings_setup_saved_key, state.savedKey.toHex().takeLast(4)), c.onPrimaryContainer)
        else -> return
    }
    Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Icon(painterResource(icon), null, Modifier.size(14.dp), tint = color)
        Text(text, style = Omb.text.rowSub.copy(fontWeight = Omb.text.chip.fontWeight), color = color)
    }
}

/** What's typed into the key field: no whitespace, lower case. Edits character by character so the cursor stays put. */
private val KeyInput = InputTransformation {
    for (i in length - 1 downTo 0) {
        val ch = asCharSequence()[i]
        when {
            ch.isWhitespace() -> delete(i, i + 1)
            ch.isUpperCase() -> replace(i, i + 1, ch.lowercase())
        }
    }
}

/** Shows the key in groups of 8 ("8e1d47c2 b90a3f61 …"), as dots when hidden. */
private fun keyGroups(visible: Boolean) = OutputTransformation {
    if (!visible) {
        for (i in 0 until length) replace(i, i + 1, "•")
    }
    // From the end, so the offsets still to come don't move.
    for (i in (length - 1) / KEY_GROUP * KEY_GROUP downTo KEY_GROUP step KEY_GROUP) insert(i, " ")
}

private const val KEY_GROUP = 8

@Composable
private fun HelpCard(title: String, body: String) {
    val c = Omb.colors
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(c.sunContainer).padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(painterResource(R.drawable.ic_help_outline), null, Modifier.padding(top = 2.dp).size(20.dp), tint = c.onSunContainer)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = Omb.text.rowTitle, color = c.onSunContainer)
            Text(body, style = Omb.text.rowSub.copy(lineHeight = 19.sp), color = c.onSunContainer)
        }
    }
}

@Composable
private fun SetupFooter(state: SetupUiState, onSave: () -> Unit, onConnect: () -> Unit) {
    val reconnectOnly = state.keyInput.isEmpty() && state.savedKey != null
    Column(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        PillButton(
            stringResource(if (reconnectOnly) R.string.settings_setup_connect else R.string.settings_setup_save),
            if (reconnectOnly) onConnect else onSave,
            Modifier.fillMaxWidth().height(56.dp),
            large = true,
            enabled = reconnectOnly || state.keyValidation == KeyValidation.Valid,
        )
        Text(
            stringResource(R.string.settings_setup_footer),
            style = Omb.text.meta.copy(fontWeight = Omb.text.rowSub.fontWeight),
            color = Omb.colors.textSecondary,
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center,
        )
    }
}

// ------------------------------------------------------------------ Import choice

@Composable
private fun FoundKey.label(): String {
    val title = name.trim().ifEmpty { model.ifEmpty { stringResource(R.string.import_unknown_device) } }
    return if (maskedMac.isNotBlank()) stringResource(R.string.import_device, title, maskedMac) else title
}

@Composable
private fun ImportChoiceSheet(options: List<FoundKey>, onPick: (FoundKey) -> Unit, onDismiss: () -> Unit) {
    val c = Omb.colors
    OmbSheet(onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.import_choose_title), style = Omb.text.sheetTitle, color = c.text)
            Text(stringResource(R.string.import_choose_text), style = Omb.text.body, color = c.textSecondary)
        }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(c.surfaceContainer)) {
            options.forEachIndexed { i, option ->
                if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(c.surface))
                Column(
                    Modifier.fillMaxWidth().clickable { onPick(option) }.padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Text(option.label(), style = Omb.text.rowTitle, color = c.text)
                    if (option.model.isNotBlank()) Text(option.model, style = Omb.text.rowSub.copy(fontFamily = FontFamily.Monospace), color = c.textSecondary)
                }
            }
        }
        PillButton(stringResource(R.string.cancel), onDismiss, Modifier.fillMaxWidth(), style = PillStyle.TEXT)
    }
}
