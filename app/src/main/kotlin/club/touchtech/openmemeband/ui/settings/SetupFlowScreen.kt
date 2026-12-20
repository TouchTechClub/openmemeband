package club.touchtech.openmemeband.ui.settings

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.data.PairedDevices
import club.touchtech.openmemeband.protocol.devices.DeviceRegistry
import club.touchtech.openmemeband.ui.LocalSnackbar
import club.touchtech.openmemeband.ui.components.PermissionSheet
import club.touchtech.openmemeband.ui.components.nearbyPermissionSpec
import club.touchtech.openmemeband.ui.components.rememberBadgeMorph
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.setup.ImportStatus
import club.touchtech.openmemeband.ui.setup.KeyValidation
import club.touchtech.openmemeband.ui.setup.SetupFlow
import club.touchtech.openmemeband.ui.setup.SetupViewModel
import club.touchtech.openmemeband.ui.theme.Omb
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Setup. First run ([asRoot], shown instead of the tabs): a welcome, then the band from the
 * phone's paired devices, then its key, then the connection result; leaves with `finishSetup()`.
 * From Settings: the band and key screens only, leaving once the key is saved.
 */
@Composable
fun SetupFlowScreen(asRoot: Boolean, setup: SetupViewModel = viewModel(), settingsVm: SettingsViewModel = viewModel()) {
    val navigator = nav
    val flow = remember(setup, settingsVm) { SetupFlow(setup, settingsVm) }
    SetupFlowContent(
        asRoot = asRoot,
        flow = flow,
        leave = { if (asRoot) navigator.finishSetup() else navigator.back() },
        finish = { navigator.finishSetup() },
    )
}

/**
 * Setup's screens, in order. [RESULT] (the connection check) is first-run only. [UNSUPPORTED]
 * stands in for the key and result screens when the chosen band is known not to work.
 */
private enum class SetupScreen { START, BAND, KEY, RESULT, UNSUPPORTED }

/** How long a new attempt hides the previous attempt's result, at most, if the link never changes. */
private const val STALE_RESULT_MILLIS = 4_000L

/** Setup's screens, driven by [flow]. [leave]: back out of setup; [finish]: Skip or the last screen's button. */
@Composable
private fun SetupFlowContent(asRoot: Boolean, flow: SetupFlow, leave: () -> Unit, finish: () -> Unit) {
    val saved by flow.saved.collectAsStateWithLifecycle()
    val state by flow.state.collectAsStateWithLifecycle()
    val profile by flow.profile.collectAsStateWithLifecycle()
    val refusal by flow.refusal.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    var screen by rememberSaveable { mutableStateOf<SetupScreen?>(null) }
    var pasting by rememberSaveable { mutableStateOf(false) }
    var askNearby by remember { mutableStateOf(false) }

    // The link as it was when a new attempt started: until it changes, the result screen shows
    // "connecting" rather than the old attempt's outcome.
    var stale by remember { mutableStateOf<LinkState?>(null) }
    LaunchedEffect(stale, state.link) {
        if (stale != null && state.link != stale) stale = null
        if (stale != null) {
            delay(STALE_RESULT_MILLIS)
            stale = null
        }
    }

    val loaded = saved
    val bandChosen = loaded?.band != null
    val keySaved = loaded?.authKey != null
    // A band the registry knows can't work (Bluetooth LE only, Wear OS) gets no key or connection
    // steps, just the reason. One that connected after all is let through. The profile follows
    // the saved band a moment later, so it must match the saved name, or a band just picked
    // would briefly show the previous band's verdict.
    val blocked = bandChosen &&
        profile?.unsupported != null &&
        profile == DeviceRegistry.byName(loaded?.band?.name) &&
        state.link !is LinkState.Connected
    val wanted = screen ?: when {
        asRoot && !bandChosen -> SetupScreen.START
        !bandChosen -> SetupScreen.BAND
        else -> SetupScreen.KEY
    }
    // A screen whose band or key isn't there yet falls back to the one that sets it.
    val current = when (wanted) {
        SetupScreen.START -> if (asRoot) SetupScreen.START else SetupScreen.BAND
        SetupScreen.BAND -> SetupScreen.BAND
        SetupScreen.KEY, SetupScreen.UNSUPPORTED -> when {
            blocked -> SetupScreen.UNSUPPORTED
            bandChosen -> SetupScreen.KEY
            else -> SetupScreen.BAND
        }
        SetupScreen.RESULT -> when {
            blocked -> SetupScreen.UNSUPPORTED
            asRoot && bandChosen && keySaved -> SetupScreen.RESULT
            bandChosen -> SetupScreen.KEY
            else -> SetupScreen.BAND
        }
    }

    /** Where a successful save or connect goes: the result on first run, out of setup from Settings. */
    val proceed = { if (asRoot) screen = SetupScreen.RESULT else leave() }
    val hasNearby = { PairedDevices.hasPermission(context) }
    val connectNow = {
        if (hasNearby()) {
            stale = flow.state.value.link
            flow.connect()
        } else {
            askNearby = true
        }
    }

    val nearbyThenConnect = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            stale = flow.state.value.link
            flow.connect()
        }
        proceed()
    }
    val startPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { screen = SetupScreen.BAND }
    val bluetooth = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { flow.retryNow() }
    val pickLogs = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) flow.importLogs(uri) }
    val launchPickLogs = {
        screen = SetupScreen.KEY
        runCatching { pickLogs.launch(LOG_TYPES) }
        Unit
    }

    val savedText = stringResource(R.string.settings_setup_saved)
    // The key is saved for the band it was typed or found for; if another band was chosen since, nothing is saved.
    val save = { input: String, forAddress: String? ->
        val allowed = hasNearby()
        val before = flow.state.value.link
        flow.saveKey(input, forAddress, connect = allowed) {
            flow.onKeyInputChanged("")
            flow.dismissImport()
            pasting = false
            if (!asRoot) scope.launch { snackbar.showSnackbar(savedText) }
            if (allowed) {
                stale = before
                proceed()
            } else {
                askNearby = true
            }
        }
    }
    val connectSaved = {
        if (hasNearby()) {
            connectNow()
            proceed()
        } else {
            askNearby = true
        }
    }

    // One key from the log file (found alone, or picked from several) is saved and connected straight away.
    val import = state.import
    LaunchedEffect(import) {
        if (import is ImportStatus.Filled && flow.state.value.keyValidation == KeyValidation.Valid) save(flow.state.value.keyInput, import.forAddress)
    }

    if (loaded == null) {
        // Wait for the saved band to load, so the wrong screen never flashes.
        Box(Modifier.fillMaxSize().background(Omb.colors.surface))
        return
    }

    val goBack: () -> Unit = {
        when (current) {
            SetupScreen.START -> leave()
            SetupScreen.BAND -> when {
                asRoot -> screen = SetupScreen.START
                bandChosen -> screen = SetupScreen.KEY
                else -> leave()
            }
            SetupScreen.KEY, SetupScreen.UNSUPPORTED -> if (asRoot) screen = SetupScreen.BAND else leave()
            SetupScreen.RESULT -> screen = SetupScreen.KEY
        }
    }
    // On the welcome, Back is the system's (it closes the app).
    BackHandler(enabled = current != SetupScreen.START) { goBack() }

    Column(
        Modifier
            .fillMaxSize()
            .background(Omb.colors.surface)
            .windowInsetsPadding(WindowInsets.statusBars)
            .windowInsetsPadding(WindowInsets.navigationBars)
            .imePadding(),
    ) {
        Box(Modifier.weight(1f)) {
            AnimatedContent(current, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "setup") { shown ->
                when (shown) {
                    SetupScreen.START -> SetupStartScreen(
                        onFind = {
                            if (hasNearby()) screen = SetupScreen.BAND else startPermission.launch(Manifest.permission.BLUETOOTH_CONNECT)
                        },
                        onSkip = finish,
                    )
                    SetupScreen.BAND -> SetupBandScreen(state, flow, onBack = goBack, onPicked = { screen = SetupScreen.KEY })
                    SetupScreen.KEY -> SetupKeyScreen(
                        state = state,
                        flow = flow,
                        onBack = goBack,
                        onChangeBand = { screen = SetupScreen.BAND },
                        onPickLogs = launchPickLogs,
                        onPaste = { pasting = true },
                        onConnectSaved = connectSaved,
                    )
                    SetupScreen.UNSUPPORTED -> UnsupportedPage(
                        name = state.band?.name ?: stringResource(R.string.band_your_band),
                        tier = profile?.tier,
                        reason = profile?.unsupported,
                        refusal = refusal,
                        morph = rememberBadgeMorph(running = false),
                        onBack = goBack,
                        onPickBand = { screen = SetupScreen.BAND },
                        leave = if (asRoot) stringResource(R.string.settings_setup_skip) to finish else stringResource(R.string.setup_close) to leave,
                    )
                    SetupScreen.RESULT -> SetupStepThree(
                        state = state,
                        flow = flow,
                        connecting = stale != null && state.link == stale,
                        actions = ResultActions(
                            onBack = goBack,
                            onRetry = { if (state.link is LinkState.Waiting) flow.retryNow() else connectNow() },
                            onConnect = connectNow,
                            onEditKey = { screen = SetupScreen.KEY },
                            onPickBand = { screen = SetupScreen.BAND },
                            onPickLogs = launchPickLogs,
                            onPaste = {
                                screen = SetupScreen.KEY
                                pasting = true
                            },
                            onBluetooth = { runCatching { bluetooth.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) } },
                            onAllowNearby = { askNearby = true },
                            onFinish = finish,
                        ),
                    )
                }
            }
        }
    }

    if (pasting) {
        PasteKeySheet(state = state, flow = flow, onSave = { save(state.keyInput, state.band?.address) }, onDismiss = { pasting = false })
    }
    (state.import as? ImportStatus.Choose)?.let { choose ->
        ImportChoiceSheet(choose.options, onPick = flow::chooseImported, onDismiss = flow::dismissImport)
    }
    if (askNearby) {
        PermissionSheet(
            spec = nearbyPermissionSpec(),
            onAllow = {
                askNearby = false
                nearbyThenConnect.launch(Manifest.permission.BLUETOOTH_CONNECT)
            },
            onDismiss = {
                askNearby = false
                proceed()
            },
        )
    }
}

/** What the log picker offers: the zip, and the plain-text log some phones save instead. */
private val LOG_TYPES = arrayOf("application/zip", "application/x-zip-compressed", "text/plain", "application/octet-stream")
