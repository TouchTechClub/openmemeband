package club.touchtech.openmemeband.ui.settings

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.FoundBand
import club.touchtech.openmemeband.data.PairError
import club.touchtech.openmemeband.data.PairState
import club.touchtech.openmemeband.data.PairedDevices
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.diagnostics.LogExport
import club.touchtech.openmemeband.protocol.session.BindStage
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.setup.PairNewViewModel
import club.touchtech.openmemeband.ui.theme.Omb
import kotlinx.coroutines.launch

/**
 * Pairs a new or factory-reset band right here, with no Mi Fitness and no account: search, pick,
 * confirm on the band. [onPaired] runs after the band and its key are saved.
 */
@Composable
internal fun PairNewBandSheet(onDismiss: () -> Unit, onPaired: () -> Unit, vm: PairNewViewModel = viewModel()) {
    val context = LocalContext.current
    val c = Omb.colors
    val state by vm.pairState.collectAsStateWithLifecycle()
    val found by vm.found.collectAsStateWithLifecycle()
    val scanning by vm.scanning.collectAsStateWithLifecycle()
    var refresh by remember { mutableIntStateOf(0) }
    val allowed = remember(refresh) { vm.hasScanPermission() && PairedDevices.hasPermission(context) }
    val bluetoothOn = remember(refresh) { runCatching { PairedDevices.isBluetoothOn(context) }.getOrDefault(false) }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh++ }
    val scope = rememberCoroutineScope()

    LaunchedEffect(allowed, bluetoothOn) {
        if (allowed && bluetoothOn && state == PairState.Idle) vm.startScan()
    }

    val close = {
        vm.cancel()
        onDismiss()
    }

    OmbSheet(onDismiss = close) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.pair_new_eyebrow).uppercase(), style = Omb.text.eyebrow, color = c.primary)
            Text(stringResource(R.string.pair_new_title), style = Omb.text.sheetTitle, color = c.text)
        }

        when (val s = state) {
            PairState.Idle -> {
                Text(stringResource(R.string.pair_new_body), style = Omb.text.body, color = c.textSecondary)
                when {
                    !allowed -> {
                        Text(stringResource(R.string.pair_new_permission), style = Omb.text.rowSub, color = c.textSecondary)
                        PillButton(stringResource(R.string.band_grant_permission), {
                            val wanted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
                            } else {
                                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
                            }
                            permissions.launch(wanted)
                        })
                    }
                    !bluetoothOn -> Text(stringResource(R.string.band_bluetooth_off), style = Omb.text.rowSub, color = c.textSecondary)
                    else -> BandList(found, scanning, onPick = vm::pair)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (allowed && bluetoothOn && !scanning) PillButton(stringResource(R.string.settings_setup_refresh), { vm.startScan() }, style = PillStyle.TONAL)
                    PillButton(
                        stringResource(R.string.pair_new_bt_settings),
                        { context.openSafely(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) },
                        style = PillStyle.TEXT,
                    )
                }
            }
            PairState.Bonding -> Working(stringResource(R.string.pair_new_bonding), stringResource(R.string.pair_new_bonding_sub))
            PairState.Connecting -> Working(stringResource(R.string.pair_new_connecting), null)
            is PairState.Working -> Working(stageLabel(s.stage), null)
            PairState.ConfirmOnBand -> Working(stringResource(R.string.pair_new_confirm), stringResource(R.string.pair_new_confirm_sub))
            is PairState.NeedCode -> CodeEntry(s.wrong, vm::submitCode)
            is PairState.Done -> {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(c.mintContainer).padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(painterResource(R.drawable.ic_check_circle), null, Modifier.size(24.dp), tint = c.onMintContainer)
                    Text(stringResource(R.string.pair_new_done), style = Omb.text.rowTitle, color = c.onMintContainer)
                }
                PillButton(stringResource(R.string.pair_new_finish), {
                    vm.cancel()
                    onPaired()
                }, large = true, modifier = Modifier.fillMaxWidth())
            }
            is PairState.Failed -> {
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(c.roseContainer).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(failureTitle(s.error), style = Omb.text.rowTitle, color = c.onRoseContainer)
                    Text(failureBody(s.error), style = Omb.text.rowSub, color = c.onRoseContainer)
                    Text(s.detail, style = Omb.text.meta.copy(fontFamily = FontFamily.Monospace), color = c.onRoseContainer)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton(stringResource(R.string.pair_new_retry), {
                        vm.cancel()
                        refresh++
                        vm.startScan()
                    })
                    PillButton(stringResource(R.string.pair_new_share_logs), {
                        scope.launch { runCatching { LogExport.share(context) }.onFailure { LogBook.w("Log export failed", it) } }
                    }, style = PillStyle.TONAL)
                }
            }
        }
    }
}

@Composable
private fun BandList(found: List<FoundBand>, scanning: Boolean, onPick: (FoundBand) -> Unit) {
    val c = Omb.colors
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (scanning) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CircularProgressIndicator(Modifier.size(18.dp), color = c.primary, strokeWidth = 2.dp)
                Text(stringResource(R.string.pair_new_searching), style = Omb.text.rowSub, color = c.textSecondary)
            }
        }
        if (found.isEmpty() && !scanning) {
            Text(stringResource(R.string.pair_new_none), style = Omb.text.rowSub, color = c.textSecondary)
        }
        if (found.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(c.surfaceContainer)) {
                found.forEachIndexed { i, band ->
                    if (i > 0) Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp).heightIn(min = 1.dp).background(c.surface))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 64.dp)
                            .clickable(role = Role.Button) { onPick(band) }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(Modifier.size(36.dp).clip(CircleShape).background(c.primaryContainer), contentAlignment = Alignment.Center) {
                            Icon(painterResource(R.drawable.ic_bluetooth), null, Modifier.size(18.dp), tint = c.onPrimaryContainer)
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(band.name ?: stringResource(R.string.band_unnamed), style = Omb.text.rowTitle, color = c.text)
                            Text(
                                listOfNotNull(band.address, band.rssi?.let { "$it dBm" }, if (band.viaClassic) null else "LE").joinToString(" · "),
                                style = Omb.text.rowSub.copy(fontFamily = FontFamily.Monospace),
                                color = c.textSecondary,
                            )
                            if (band.bonded) Text(stringResource(R.string.pair_new_bonded_hint), style = Omb.text.meta, color = c.textSecondary)
                        }
                        Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(20.dp), tint = c.textSecondary)
                    }
                }
            }
        }
    }
}

@Composable
private fun Working(title: String, sub: String?) {
    val c = Omb.colors
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(c.primaryContainer).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        CircularProgressIndicator(Modifier.size(24.dp), color = c.onPrimaryContainer, strokeWidth = 3.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = Omb.text.rowTitle, color = c.onPrimaryContainer)
            if (sub != null) Text(sub, style = Omb.text.rowSub, color = c.onPrimaryContainer)
        }
    }
}

@Composable
private fun CodeEntry(wrong: Boolean, onSubmit: (String) -> Unit) {
    val c = Omb.colors
    var code by rememberSaveable { mutableStateOf("") }
    Text(stringResource(R.string.pair_new_code_body), style = Omb.text.body, color = c.textSecondary)
    OutlinedTextField(
        value = code,
        onValueChange = { code = it.trim().take(32) },
        label = { Text(stringResource(R.string.pair_new_code_label)) },
        isError = wrong,
        supportingText = if (wrong) {
            { Text(stringResource(R.string.pair_new_code_wrong)) }
        } else {
            null
        },
        singleLine = true,
        shape = OmbShapes.small,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
        modifier = Modifier.fillMaxWidth(),
    )
    PillButton(stringResource(R.string.pair_new_code_submit), { onSubmit(code) }, enabled = code.isNotBlank(), modifier = Modifier.fillMaxWidth())
}

@Composable
private fun stageLabel(stage: BindStage): String = stringResource(
    when (stage) {
        BindStage.VERSION, BindStage.SESSION -> R.string.pair_new_stage_link
        BindStage.BIND_INFO -> R.string.pair_new_stage_info
        BindStage.VERIFY -> R.string.pair_new_stage_keys
        BindStage.CONFIRM, BindStage.RESULT -> R.string.pair_new_stage_finish
        else -> R.string.pair_new_connecting
    },
)

@Composable
private fun failureTitle(error: PairError): String = stringResource(
    when (error) {
        PairError.ALREADY_BOUND -> R.string.pair_new_fail_bound
        PairError.UNSUPPORTED_MODE -> R.string.pair_new_fail_mode
        PairError.CANCELLED_ON_BAND -> R.string.pair_new_fail_cancelled
        PairError.TIMEOUT -> R.string.pair_new_fail_timeout
        PairError.CANT_REACH, PairError.BOND_FAILED -> R.string.pair_new_fail_reach
        else -> R.string.pair_new_fail_generic
    },
)

@Composable
private fun failureBody(error: PairError): String = stringResource(
    when (error) {
        PairError.ALREADY_BOUND -> R.string.pair_new_fail_bound_body
        PairError.UNSUPPORTED_MODE -> R.string.pair_new_fail_mode_body
        PairError.CANCELLED_ON_BAND -> R.string.pair_new_fail_cancelled_body
        PairError.CANT_REACH, PairError.BOND_FAILED -> R.string.pair_new_fail_reach_body
        else -> R.string.pair_new_fail_generic_body
    },
)
