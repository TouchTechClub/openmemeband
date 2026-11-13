package club.touchtech.openmemeband.ui.setup

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.result.IntentSenderRequest
import androidx.compose.runtime.produceState
import club.touchtech.openmemeband.data.CompanionLink
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.diagnostics.LogExport
import club.touchtech.openmemeband.data.SavedBand
import club.touchtech.openmemeband.protocol.keyimport.FoundKey
import club.touchtech.openmemeband.service.BandService
import kotlinx.coroutines.delay
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.LinkError
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.data.PairedDevice
import club.touchtech.openmemeband.data.PairedDevices
import kotlinx.coroutines.launch

/** Band tab: the link itself, plus the Band-related actions supplied by the caller. */
@Composable
fun BandTab(padding: PaddingValues, viewModel: SetupViewModel = viewModel(), extra: LazyListScope.(SetupUiState) -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    TabColumn(padding) {
        item {
            ConnectionCard(
                state = state,
                onConnect = viewModel::connect,
                onDisconnect = viewModel::disconnect,
                onRetryNow = viewModel::retryNow,
                onRefresh = viewModel::refreshBattery,
            )
        }
        extra(state)
    }
}

/** Setup tab: choosing the band and key, background helpers, and the developer inspector. */
@Composable
fun SetupTab(padding: PaddingValues, viewModel: SetupViewModel = viewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    TabColumn(padding) {
        item {
            Text(
                stringResource(R.string.setup_subtitle),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        item { BandCard(state, onOpenPicker = viewModel::openPicker) }
        item {
            KeyCard(
                state = state,
                onInputChanged = viewModel::onKeyInputChanged,
                onSave = viewModel::saveKey,
                onClear = viewModel::clearKey,
                onImport = viewModel::importLogs,
            )
        }
        state.band?.takeIf { state.savedKey != null }?.let { band ->
            item { CompanionCard(band) }
        }
        if (state.link is LinkState.Connected || state.inbox.isNotEmpty()) {
            item {
                InspectorCard(
                    state = state,
                    onSend = viewModel::sendRequest,
                    onClear = viewModel::clearInbox,
                )
            }
        }
        item { HelpCard() }
    }

    state.picker?.let { devices ->
        BandPickerDialog(devices, onPick = viewModel::chooseBand, onDismiss = viewModel::closePicker)
    }
    (state.import as? ImportStatus.Choose)?.let { choose ->
        ImportChoiceDialog(choose.options, onPick = viewModel::chooseImported, onDismiss = viewModel::dismissImport)
    }
}

/** The scrolling column every tab uses. */
@Composable
fun TabColumn(padding: PaddingValues, content: LazyListScope.() -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = padding.calculateTopPadding() + 8.dp,
            bottom = padding.calculateBottomPadding() + 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

/** Two taps from anywhere: this, then the app to send it to. */
@Composable
fun ShareLogsButton() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    TextButton(
        enabled = !busy,
        onClick = {
            busy = true
            scope.launch {
                runCatching { LogExport.share(context) }
                    .onFailure { LogBook.w("Log export failed", it) }
                busy = false
            }
        },
    ) { Text(stringResource(R.string.share_logs)) }
}

@Composable
fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            content()
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun BandCard(state: SetupUiState, onOpenPicker: () -> Unit) {
    val context = LocalContext.current
    var hasPermission by remember { mutableStateOf(PairedDevices.hasPermission(context)) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasPermission = granted
        if (granted && PairedDevices.isBluetoothOn(context)) onOpenPicker()
    }

    SectionCard(stringResource(R.string.band_card_title)) {
        val band = state.band
        if (band == null) {
            Text(stringResource(R.string.band_none_selected), style = MaterialTheme.typography.bodyLarge)
        } else {
            Text(band.name ?: stringResource(R.string.band_unnamed), style = MaterialTheme.typography.headlineSmall)
            Text(band.address, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
        }
        when {
            !hasPermission -> Text(
                stringResource(R.string.band_permission_needed),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            !PairedDevices.isBluetoothOn(context) -> Text(
                stringResource(R.string.band_bluetooth_off),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Button(
            onClick = {
                if (hasPermission) {
                    onOpenPicker()
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    permissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                }
            },
            shapes = ButtonDefaults.shapes(),
        ) {
            Text(
                stringResource(
                    when {
                        !hasPermission -> R.string.band_grant_permission
                        band == null -> R.string.band_choose
                        else -> R.string.band_change
                    },
                ),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun KeyCard(
    state: SetupUiState,
    onInputChanged: (String) -> Unit,
    onSave: () -> Unit,
    onClear: () -> Unit,
    onImport: (Uri) -> Unit,
) {
    val clipboard = LocalClipboard.current
    val pickLogs = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onImport(uri)
    }
    val scope = rememberCoroutineScope()
    var visible by rememberSaveable { mutableStateOf(false) }

    SectionCard(stringResource(R.string.key_card_title)) {
        state.savedKey?.let { saved ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.key_saved, saved.toHex().takeLast(4)),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onClear) { Text(stringResource(R.string.key_remove)) }
            }
        }

        val validation = state.keyValidation
        OutlinedTextField(
            value = state.keyInput,
            onValueChange = onInputChanged,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.key_field_label)) },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
            visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
            isError = validation is KeyValidation.NotHex || validation is KeyValidation.WrongLength,
            supportingText = {
                when (validation) {
                    KeyValidation.Empty -> Unit
                    KeyValidation.Valid -> Text(stringResource(R.string.key_hint_valid))
                    KeyValidation.NotHex -> Text(stringResource(R.string.key_error_not_hex))
                    is KeyValidation.WrongLength -> Text(stringResource(R.string.key_error_length, validation.hexDigits))
                }
            },
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = onSave, enabled = validation == KeyValidation.Valid, shapes = ButtonDefaults.shapes()) {
                Text(stringResource(R.string.key_save))
            }
            FilledTonalButton(
                onClick = {
                    scope.launch {
                        val text = clipboard.getClipEntry()?.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text
                        if (text != null) onInputChanged(text.toString())
                    }
                },
                shapes = ButtonDefaults.shapes(),
            ) { Text(stringResource(R.string.key_paste)) }
            OutlinedButton(onClick = { visible = !visible }, shapes = ButtonDefaults.shapes()) {
                Text(stringResource(if (visible) R.string.key_hide else R.string.key_show))
            }
        }

        OutlinedButton(
            onClick = { pickLogs.launch(arrayOf("application/zip", "application/x-zip-compressed", "text/plain", "application/octet-stream")) },
            enabled = state.import != ImportStatus.Working,
            shapes = ButtonDefaults.shapes(),
        ) { Text(stringResource(R.string.import_logs)) }
        when (val status = state.import) {
            ImportStatus.None, is ImportStatus.Choose -> Unit
            ImportStatus.Working -> LinearWavyProgressIndicator(Modifier.fillMaxWidth())
            ImportStatus.NothingFound -> NoteText(stringResource(R.string.import_nothing), error = true)
            is ImportStatus.Error -> NoteText(stringResource(R.string.import_error, status.message), error = true)
            is ImportStatus.Filled -> NoteText(stringResource(R.string.import_filled, status.from.label()))
        }
    }
}

@Composable
private fun FoundKey.label(): String {
    val title = name.trim().ifEmpty { model.ifEmpty { stringResource(R.string.import_unknown_device) } }
    return if (maskedMac.isNotBlank()) stringResource(R.string.import_device, title, maskedMac) else title
}

@Composable
fun NoteText(text: String, error: Boolean = false) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun ImportChoiceDialog(options: List<FoundKey>, onPick: (FoundKey) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.import_choose_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.import_choose_text), style = MaterialTheme.typography.bodyMedium)
                options.forEach { option ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onPick(option) }
                            .padding(vertical = 10.dp),
                    ) {
                        Text(option.label(), style = MaterialTheme.typography.bodyLarge)
                        if (option.model.isNotBlank()) {
                            Text(
                                option.model,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ConnectionCard(
    state: SetupUiState,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onRetryNow: () -> Unit,
    onRefresh: () -> Unit,
) {
    val context = LocalContext.current
    var showLog by rememberSaveable { mutableStateOf(false) }

    val connect = onConnect

    SectionCard(stringResource(R.string.conn_card_title)) {
        when {
            state.band == null -> BodyText(stringResource(R.string.status_need_band))
            state.savedKey == null -> BodyText(stringResource(R.string.status_need_key))
            else -> when (val link = state.link) {
                LinkState.Idle -> {
                    val allowed = PairedDevices.hasPermission(context)
                    BodyText(stringResource(if (allowed) R.string.conn_idle else R.string.conn_need_permission))
                    Button(onClick = connect, enabled = allowed, shapes = ButtonDefaults.shapes()) {
                        Text(stringResource(R.string.conn_connect))
                    }
                }
                LinkState.Connecting, is LinkState.LoggingIn -> {
                    BodyText(
                        stringResource(
                            if (link == LinkState.Connecting) R.string.conn_connecting else R.string.conn_logging_in,
                        ),
                    )
                    LinearWavyProgressIndicator(Modifier.fillMaxWidth())
                    OutlinedButton(onClick = onDisconnect, shapes = ButtonDefaults.shapes()) {
                        Text(stringResource(R.string.conn_stop))
                    }
                }
                is LinkState.Waiting -> {
                    val secondsLeft = link.retryAtMillis?.let { rememberSecondsUntil(it) }
                    BodyText(
                        when {
                            link.lastError == LinkError.BLUETOOTH_OFF -> stringResource(R.string.conn_waiting_bluetooth)
                            secondsLeft != null && secondsLeft > 0 -> stringResource(R.string.conn_waiting_retry, secondsLeft)
                            else -> stringResource(R.string.conn_waiting_now)
                        },
                    )
                    link.lastError?.takeIf { it != LinkError.BLUETOOTH_OFF }?.let {
                        Text(
                            stringResource(R.string.conn_last_error, stringResource(it.message())),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = onRetryNow, shapes = ButtonDefaults.shapes()) {
                            Text(stringResource(R.string.conn_retry_now))
                        }
                        OutlinedButton(onClick = onDisconnect, shapes = ButtonDefaults.shapes()) {
                            Text(stringResource(R.string.conn_stop))
                        }
                    }
                }
                is LinkState.Connected -> {
                    Text(
                        stringResource(R.string.conn_connected),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    val waiting = stringResource(R.string.conn_waiting)
                    InfoRow(stringResource(R.string.conn_battery), link.battery?.let {
                        stringResource(
                            if (it.charging == true) R.string.conn_battery_charging else R.string.conn_battery_value,
                            it.levelPercent,
                        )
                    } ?: waiting)
                    InfoRow(stringResource(R.string.conn_model), link.info?.model ?: waiting)
                    InfoRow(stringResource(R.string.conn_firmware), link.info?.firmware ?: waiting)
                    InfoRow(stringResource(R.string.conn_serial), link.info?.serialNumber ?: waiting)
                    Text(
                        stringResource(R.string.conn_clock_synced),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = onRefresh, shapes = ButtonDefaults.shapes()) {
                            Text(stringResource(R.string.conn_refresh))
                        }
                        OutlinedButton(onClick = onDisconnect, shapes = ButtonDefaults.shapes()) {
                            Text(stringResource(R.string.conn_disconnect))
                        }
                    }
                }
                is LinkState.Failed -> {
                    Text(
                        stringResource(link.error.message()),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Button(onClick = connect, shapes = ButtonDefaults.shapes()) {
                        Text(stringResource(R.string.conn_retry))
                    }
                }
            }
        }

        if (state.keepConnected && state.link !is LinkState.Failed) {
            HideNotificationButton()
        }

        if (state.log.isNotEmpty()) {
            TextButton(onClick = { showLog = !showLog }) {
                Text(stringResource(if (showLog) R.string.conn_log_hide else R.string.conn_log_show))
            }
            if (showLog) {
                Text(
                    state.log.joinToString("\n"),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * Android requires a notification for the background connection, but lets the user switch its
 * channel off; the service keeps running. This opens that channel's settings.
 */
@Composable
private fun HideNotificationButton() {
    val context = LocalContext.current
    Column {
        TextButton(
            onClick = {
                val intent = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    .putExtra(Settings.EXTRA_CHANNEL_ID, BandService.CHANNEL_ID)
                runCatching { context.startActivity(intent) }
            },
        ) { Text(stringResource(R.string.conn_hide_notification)) }
        NoteText(stringResource(R.string.conn_hide_notification_hint))
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun InspectorCard(state: SetupUiState, onSend: (Int, Int) -> Boolean, onClear: () -> Unit) {
    var type by rememberSaveable { mutableStateOf("") }
    var subtype by rememberSaveable { mutableStateOf("") }
    var notConnected by remember { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }

    SectionCard(stringResource(R.string.inspector_title)) {
        NoteText(stringResource(R.string.inspector_hint))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = type,
                onValueChange = { type = it.filter(Char::isDigit).take(3) },
                label = { Text(stringResource(R.string.inspector_type)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = subtype,
                onValueChange = { subtype = it.filter(Char::isDigit).take(3) },
                label = { Text(stringResource(R.string.inspector_subtype)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(
                onClick = { notConnected = !onSend(type.toInt(), subtype.toInt()) },
                enabled = type.isNotEmpty() && subtype.isNotEmpty(),
                shapes = ButtonDefaults.shapes(),
            ) { Text(stringResource(R.string.inspector_send)) }
            if (state.inbox.isNotEmpty()) {
                TextButton(onClick = onClear) { Text(stringResource(R.string.inspector_clear)) }
            }
        }
        if (notConnected) NoteText(stringResource(R.string.inspector_not_connected), error = true)

        if (state.inbox.isEmpty()) {
            NoteText(stringResource(R.string.inspector_empty))
        }
        state.inbox.forEach { cmd ->
            val id = "${cmd.time}/${cmd.type}/${cmd.subtype}/${cmd.dump.hashCode()}"
            Column(
                Modifier
                    .fillMaxWidth()
                    .clickable { expanded = if (expanded == id) null else id }
                    .padding(vertical = 6.dp),
            ) {
                Text(
                    "${cmd.time}  ${cmd.type}/${cmd.subtype}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontFamily = FontFamily.Monospace,
                )
                if (expanded == id) {
                    Text(
                        cmd.dump,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** Seconds until [targetMillis], ticking once a second. */
@Composable
private fun rememberSecondsUntil(targetMillis: Long): Int {
    val seconds by produceState(initialValue = secondsUntil(targetMillis), targetMillis) {
        while (true) {
            value = secondsUntil(targetMillis)
            if (value <= 0) break
            delay(1_000)
        }
    }
    return seconds
}

private fun secondsUntil(targetMillis: Long): Int =
    ((targetMillis - System.currentTimeMillis() + 999) / 1000).toInt().coerceAtLeast(0)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun CompanionCard(band: SavedBand) {
    val context = LocalContext.current
    var associated by remember(band.address) { mutableStateOf(CompanionLink.isAssociated(context, band.address)) }
    var error by remember { mutableStateOf<String?>(null) }
    val dialog = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            // Android 10–12 report the new association only through this result.
            CompanionLink.observe(context, band.address)
            associated = CompanionLink.isAssociated(context, band.address)
        }
    }

    SectionCard(stringResource(R.string.companion_title)) {
        BodyText(stringResource(if (associated) R.string.companion_on else R.string.companion_off))
        error?.let {
            Text(
                stringResource(R.string.companion_failed, it),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
        if (!associated) {
            FilledTonalButton(
                onClick = {
                    error = null
                    CompanionLink.associate(
                        activityContext = context,
                        address = band.address,
                        launch = { dialog.launch(IntentSenderRequest.Builder(it).build()) },
                        onDone = { associated = true },
                        onFailed = { error = it?.toString() ?: "unknown error" },
                    )
                },
                shapes = ButtonDefaults.shapes(),
            ) { Text(stringResource(R.string.companion_allow)) }
        }
    }
}

private fun LinkError.message(): Int = when (this) {
    LinkError.CANT_REACH -> R.string.err_cant_reach
    LinkError.TIMEOUT -> R.string.err_timeout
    LinkError.WRONG_KEY -> R.string.err_wrong_key
    LinkError.NOT_BOUND -> R.string.err_not_bound
    LinkError.UNSUPPORTED -> R.string.err_unsupported
    LinkError.REJECTED -> R.string.err_rejected
    LinkError.PROTOCOL -> R.string.err_protocol
    LinkError.DISCONNECTED -> R.string.err_disconnected
    LinkError.BLUETOOTH_OFF -> R.string.err_bluetooth_off
    LinkError.NO_PERMISSION -> R.string.err_no_permission
}

@Composable
fun BodyText(text: String) {
    Text(text, style = MaterialTheme.typography.bodyLarge)
}

@Composable
fun InfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun HelpCard() {
    SectionCard(stringResource(R.string.help_card_title)) {
        listOf(R.string.help_from_notify, R.string.help_from_mifitness, R.string.help_one_app).forEach {
            Text(stringResource(it), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun BandPickerDialog(devices: List<PairedDevice>, onPick: (PairedDevice) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.band_picker_title)) },
        text = {
            if (devices.isEmpty()) {
                Text(stringResource(R.string.band_picker_empty))
            } else {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    val (bands, others) = devices.partition { it.isMiBand10 }
                    if (bands.isNotEmpty()) {
                        PickerHeader(stringResource(R.string.band_picker_recommended))
                        bands.forEach { DeviceRow(it, onPick) }
                    }
                    if (others.isNotEmpty()) {
                        if (bands.isNotEmpty()) HorizontalDivider(Modifier.padding(vertical = 8.dp))
                        PickerHeader(stringResource(R.string.band_picker_other))
                        others.forEach { DeviceRow(it, onPick) }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun PickerHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(vertical = 4.dp),
    )
}

@Composable
private fun DeviceRow(device: PairedDevice, onPick: (PairedDevice) -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clickable { onPick(device) }
            .padding(vertical = 10.dp),
    ) {
        Text(device.name ?: stringResource(R.string.band_unnamed), style = MaterialTheme.typography.bodyLarge)
        Text(
            device.address,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
