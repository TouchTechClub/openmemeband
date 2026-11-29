package club.touchtech.openmemeband.ui.band

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.Shared
import club.touchtech.openmemeband.SharedToApp
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features.BundledApp
import club.touchtech.openmemeband.features.CodeImages
import club.touchtech.openmemeband.features.FileJob
import club.touchtech.openmemeband.features.QrCodes
import club.touchtech.openmemeband.features.SavedCode
import club.touchtech.openmemeband.protocol.features.BandApp
import club.touchtech.openmemeband.protocol.features.BandCode
import club.touchtech.openmemeband.protocol.features.BandCodes
import club.touchtech.openmemeband.protocol.features.CodeKind
import club.touchtech.openmemeband.ui.bandsettings.DragHandle
import club.touchtech.openmemeband.ui.bandsettings.ReorderColumn
import club.touchtech.openmemeband.ui.bandsettings.rememberReorderScroll
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.lists.FilledField
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb
import java.net.URI
import java.net.URLDecoder

private const val CODES = "codes"

/**
 * QR codes for the QR codes band app: add them from a picture, typed text or a Wi-Fi network,
 * reorder, rename, delete, and open one on the band. The band app itself (install, update, remove)
 * sits at the top while it's missing and at the bottom once it's there.
 */
@Composable
fun QrCodesScreen(vm: QrCodesViewModel = viewModel(), files: FacesAppsViewModel = viewModel()) {
    val navigator = nav
    val codes by vm.codes.collectAsStateWithLifecycle()
    val found by vm.found.collectAsStateWithLifecycle()
    val reading by vm.reading.collectAsStateWithLifecycle()
    val apps by files.apps.collectAsStateWithLifecycle()
    val bundled by files.bundledQr.collectAsStateWithLifecycle()
    val job by files.job.collectAsStateWithLifecycle()
    val fileName by files.fileName.collectAsStateWithLifecycle()
    val link by vm.link.collectAsStateWithLifecycle()
    val connected = link is LinkState.Connected
    val working = job is FileJob.Working
    val app = apps?.firstOrNull { it.packageName == QrCodes.APP }
    val list = rememberLazyListState()
    CollectBandMessages(vm.messages)
    CollectBandMessages(files.messages)

    var adding by remember { mutableStateOf(false) }
    var typing by remember { mutableStateOf<CodeDraft?>(null) }
    var wifi by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<SavedCode?>(null) }
    var confirmRemove by remember { mutableStateOf(false) }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? -> uri?.let(vm::readPicture) }

    // The band's app list is read on demand; read it here so Install / Update show.
    LaunchedEffect(connected) { if (connected && apps == null) files.refresh() }
    // Shared from another app.
    val shared by SharedToApp.pending.collectAsStateWithLifecycle()
    LaunchedEffect(shared) {
        when (val s = SharedToApp.consume()) {
            is Shared.Picture -> vm.readPicture(s.uri)
            is Shared.Text -> typing = CodeDraft(s.text, QR, "")
            null -> Unit
        }
    }

    val subtitle = when {
        codes.isEmpty() -> null
        else -> pluralStringResource(R.plurals.qrc_row_count, codes.size, codes.size)
    }

    Box(Modifier.fillMaxSize()) {
        PushedScreen(title = stringResource(R.string.qrc_title), onBack = { navigator.back() }, subtitle = subtitle, state = list) {
            if (job != FileJob.Idle) item(key = "job") { JobCard(job, fileName, files::clearResult) }
            if (apps != null && app == null) item(key = "install") { InstallCard(bundled, busy = working) { files.installBundled(bundled) } }
            if (reading) item(key = "reading") { ReadingRow() }
            if (codes.isEmpty()) {
                item(key = "empty") { EmptyCard() }
            } else {
                item(key = CODES) {
                    val reorder = rememberReorderScroll(list, CODES)
                    Box(reorder.itemModifier) {
                        ReorderColumn(
                            items = codes,
                            key = { it.id },
                            canDrag = { codes.size > 1 },
                            move = { order, from, to -> order.toMutableList().apply { add(to, removeAt(from)) } },
                            onChange = { order -> vm.reorder(order.map { it.id }) },
                            scroll = reorder,
                        ) { code, r ->
                            CodeRow(code, onClick = { editing = code }) { if (codes.size > 1) DragHandle(code.name, r) }
                        }
                    }
                }
                if (app != null) item(key = "note") { Footnote(stringResource(R.string.qrc_synced_note)) }
            }
            if (app != null) {
                item(key = "app-head") { SectionTitle(stringResource(R.string.qrc_on_band)) }
                item(key = "app") { BandAppGroup(app, bundled, enabled = !working, onUpdate = { files.installBundled(bundled) }, onRemove = { confirmRemove = true }) }
            }
            item { Spacer(Modifier.height(72.dp)) }
        }
        ExtendedFab(
            stringResource(R.string.qrc_add),
            R.drawable.ic_add,
            onClick = { if (vm.full) vm.sayFull() else adding = true },
            modifier = Modifier.align(Alignment.BottomEnd).windowInsetsPadding(WindowInsets.navigationBars).padding(end = 16.dp, bottom = 24.dp),
            dimmed = codes.size >= BandCodes.MAX_CODES,
        )
    }

    if (adding) {
        AddSheet(
            onPicture = {
                adding = false
                pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
            onText = {
                adding = false
                typing = CodeDraft("", QR, "")
            },
            onWifi = {
                adding = false
                wifi = true
            },
            onDismiss = { adding = false },
        )
    }
    found?.let { draft ->
        SaveSheet(R.string.qrc_found_title, draft, canEditText = false, vm = vm, onDone = { vm.dismissFound() })
    }
    typing?.let { draft ->
        SaveSheet(R.string.qrc_new_title, draft, canEditText = true, vm = vm, onDone = { typing = null })
    }
    if (wifi) WifiSheet(vm, onDone = { wifi = false })
    editing?.let { code ->
        EditSheet(
            code = code,
            canShow = app != null && connected,
            onShow = { vm.showOnBand(code) },
            onSave = { name -> vm.rename(code, name) },
            onDelete = { vm.delete(code) },
            onDismiss = { editing = null },
        )
    }
    if (confirmRemove && app != null) {
        ConfirmDialog(
            question = stringResource(R.string.qrc_remove_q),
            confirm = stringResource(R.string.fa_remove),
            onConfirm = {
                confirmRemove = false
                files.uninstallApp(app)
            },
            onDismiss = { confirmRemove = false },
        )
    }
}

private val QR = com.google.zxing.BarcodeFormat.QR_CODE.name
private val CODE_128 = com.google.zxing.BarcodeFormat.CODE_128.name
private val EAN_13 = com.google.zxing.BarcodeFormat.EAN_13.name

/** A typed number with a valid EAN-13 check digit is most likely a shop barcode. */
private fun barcodeFormat(text: String): String {
    if (text.length == 13 && text.all { it.isDigit() }) {
        val sum = text.take(12).mapIndexed { i, ch -> (ch - '0') * if (i % 2 == 0) 1 else 3 }.sum()
        if ((10 - sum % 10) % 10 == text[12] - '0') return EAN_13
    }
    return CODE_128
}

// ------------------------------------------------------------------ What a code holds

private class CodeType(@DrawableRes val icon: Int, val label: Int, val detail: String?)

private fun typeOf(text: String, format: String): CodeType {
    if (format != QR && format != "AZTEC" && format != "DATA_MATRIX") {
        return CodeType(R.drawable.ic_credit_card, R.string.qrc_type_barcode, text)
    }
    val lower = text.lowercase()
    return when {
        lower.startsWith("http://") || lower.startsWith("https://") ->
            CodeType(R.drawable.ic_link, R.string.qrc_type_link, runCatching { URI(text).host }.getOrNull()?.removePrefix("www.") ?: text)
        lower.startsWith("wifi:") -> CodeType(R.drawable.ic_wifi, R.string.qrc_type_wifi, BandCodes.wifiName(text))
        lower.startsWith("upi://") -> CodeType(R.drawable.ic_credit_card, R.string.qrc_type_upi, upiPayee(text))
        lower.startsWith("begin:vcard") || lower.startsWith("mecard:") -> CodeType(R.drawable.ic_contacts, R.string.qrc_type_contact, null)
        lower.startsWith("mailto:") -> CodeType(R.drawable.ic_send, R.string.qrc_type_email, text.drop(7).substringBefore('?'))
        lower.startsWith("tel:") -> CodeType(R.drawable.ic_phone, R.string.qrc_type_phone, text.drop(4))
        else -> CodeType(R.drawable.ic_qr_code, R.string.qrc_type_text, text.lineSequence().firstOrNull()?.take(60))
    }
}

/** The payee's name in a UPI payment link (`pn=`). */
private fun upiPayee(text: String): String? =
    text.substringAfter('?', "").split('&').firstOrNull { it.startsWith("pn=", ignoreCase = true) }
        ?.substring(3)?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() }?.takeIf { it.isNotBlank() }

/** A name to start from: the payee, the network, the site, or the start of the text. */
private fun suggestedName(text: String, format: String): String {
    val t = typeOf(text, format)
    return (t.detail ?: text).trim().take(BandCodes.NAME_MAX)
}

// ------------------------------------------------------------------ Pieces

@Composable
private fun CodeRow(code: SavedCode, onClick: () -> Unit, handle: @Composable () -> Unit) {
    val t = typeOf(code.text, code.format)
    val kind = stringResource(t.label)
    ListRow(
        title = code.name.ifBlank { kind },
        subtitle = listOfNotNull(kind, t.detail?.takeIf { it != code.name }).joinToString(" · "),
        onClick = onClick,
        leading = { CodeThumb(code.band, 44.dp) },
        trailing = { handle() },
    )
}

/** The code on white, as the band shows it (barcodes upright, as on paper). */
@Composable
private fun CodePicture(code: BandCode?, modifier: Modifier = Modifier, label: String? = null) {
    val desc = label ?: stringResource(R.string.qrc_preview)
    Canvas(modifier.background(Color.White).semantics { contentDescription = desc }) {
        code ?: return@Canvas
        val bits = BandCodes.bits(code.width, code.height, code.hex)
        if (code.kind == CodeKind.MATRIX) {
            val cell = minOf(size.width / code.width, size.height / code.height)
            val left = (size.width - cell * code.width) / 2
            val top = (size.height - cell * code.height) / 2
            for (y in 0 until code.height) for (x in 0 until code.width) {
                if (bits[x, y]) drawRect(Color.Black, Offset(left + x * cell, top + y * cell), Size(cell + 0.5f, cell + 0.5f))
            }
        } else {
            // The band turns barcodes a quarter; on the phone they read left to right.
            val cell = size.width / code.height
            for (y in 0 until code.height) {
                if (bits[0, y]) drawRect(Color.Black, Offset(y * cell, size.height * 0.1f), Size(cell + 0.5f, size.height * 0.8f))
            }
        }
    }
}

@Composable
private fun CodeThumb(code: BandCode?, size: Dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(10.dp)).background(Color.White).padding(3.dp)) {
        CodePicture(code, Modifier.fillMaxSize())
    }
}

@Composable
private fun InstallCard(bundled: BundledApp?, busy: Boolean, onInstall: () -> Unit) {
    val c = Omb.colors
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(32.dp)).background(c.mintContainer).padding(20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.qrc_install_title), style = Omb.text.cardTitle, color = c.onMintContainer)
            Text(
                stringResource(if (bundled != null) R.string.qrc_install_body else R.string.qrc_install_missing),
                style = Omb.text.rowSub,
                color = c.onMintContainer,
            )
            if (bundled != null) {
                PillButton(stringResource(R.string.band_install), onInstall, enabled = !busy, icon = R.drawable.ic_upload_file, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

@Composable
private fun EmptyCard() {
    val c = Omb.colors
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(32.dp)).background(c.surfaceContainer).padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        IconTile(R.drawable.ic_qr_code, size = 56.dp)
        Text(stringResource(R.string.qrc_empty_title), style = Omb.text.cardTitle, color = c.text)
        Text(stringResource(R.string.qrc_empty_body), style = Omb.text.rowSub, color = c.textSecondary, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

@Composable
private fun ReadingRow() {
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        CircularProgressIndicator(Modifier.size(18.dp), color = Omb.colors.primary, strokeWidth = 2.dp)
        Text(stringResource(R.string.qrc_reading), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
    }
}

/** Version, Update (when this APK has a newer one) and Remove. */
@Composable
private fun BandAppGroup(app: BandApp, bundled: BundledApp?, enabled: Boolean, onUpdate: () -> Unit, onRemove: () -> Unit) {
    val c = Omb.colors
    val update = navUpdateAvailable(app, bundled)
    RowGroup {
        row {
            val code = app.versionCode
            ListRow(
                title = stringResource(R.string.qrc_version),
                subtitle = when {
                    code == null -> null
                    bundled != null && bundled.manifest.versionCode == code -> stringResource(R.string.bandsettings_nav_version_value, bundled.manifest.versionName, code)
                    else -> stringResource(R.string.bandsettings_nav_build, code)
                },
                leading = { IconTile(R.drawable.ic_qr_code) },
            )
        }
        if (update && bundled != null) {
            row {
                ListRow(
                    title = stringResource(R.string.qrc_update, bundled.manifest.versionName),
                    subtitle = stringResource(R.string.qrc_update_sub),
                    enabled = enabled,
                    onClick = onUpdate,
                    leading = { IconTile(R.drawable.ic_sync) },
                    trailing = { PillButton(stringResource(R.string.band_update), onUpdate, enabled = enabled) },
                )
            }
        }
        if (app.canRemove) {
            row {
                ListRow(
                    title = stringResource(R.string.qrc_remove),
                    subtitle = stringResource(R.string.qrc_remove_sub),
                    enabled = enabled,
                    onClick = onRemove,
                    leading = { IconTile(R.drawable.ic_delete_outline, container = c.roseContainer, content = c.onRoseContainer) },
                )
            }
        }
    }
}

// ------------------------------------------------------------------ Sheets

@Composable
private fun AddSheet(onPicture: () -> Unit, onText: () -> Unit, onWifi: () -> Unit, onDismiss: () -> Unit) {
    OmbSheet(onDismiss) {
        Text(stringResource(R.string.qrc_add), style = BandType.sheetTitle, color = Omb.colors.text)
        RowGroup {
            row { AddRow(R.drawable.ic_image, R.string.qrc_add_photo, R.string.qrc_add_photo_sub, onPicture) }
            row { AddRow(R.drawable.ic_edit, R.string.qrc_add_text, R.string.qrc_add_text_sub, onText) }
            row { AddRow(R.drawable.ic_wifi, R.string.qrc_add_wifi, R.string.qrc_add_wifi_sub, onWifi) }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun AddRow(@DrawableRes icon: Int, title: Int, sub: Int, onClick: () -> Unit) {
    ListRow(
        title = stringResource(title),
        subtitle = stringResource(sub),
        onClick = onClick,
        leading = { IconTile(icon) },
    )
}

/** Name a code before it's kept: one read from a picture, or typed (then the text and kind too). */
@Composable
private fun SaveSheet(title: Int, draft: CodeDraft, canEditText: Boolean, vm: QrCodesViewModel, onDone: () -> Unit) {
    val c = Omb.colors
    var text by remember { mutableStateOf(draft.text) }
    var barcode by remember { mutableStateOf(draft.format != QR && canEditText) }
    val format = if (!canEditText) draft.format else if (barcode) barcodeFormat(text.trim()) else QR
    var name by remember { mutableStateOf(draft.name) }
    var named by remember { mutableStateOf(draft.name.isNotEmpty()) }
    val shownName = if (named) name else suggestedName(text, format)
    val preview = remember(text, format) { CodeImages.encode(text.trim(), format).getOrNull() }

    OmbSheet(onDone) {
        Text(stringResource(title), style = BandType.sheetTitle, color = c.text)
        if (preview != null) PreviewPanel(preview)
        if (canEditText) {
            FilledField(stringResource(R.string.qrc_field_text), text, { text = it }, keyboardType = KeyboardType.Uri, capitalization = KeyboardCapitalization.None)
            KindChoice(barcode) { barcode = it }
        } else {
            val t = typeOf(draft.text, draft.format)
            Text(
                listOfNotNull(stringResource(t.label), t.detail).joinToString(" · "),
                style = Omb.text.rowSub,
                color = c.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        FilledField(stringResource(R.string.qrc_field_name), shownName, {
            named = true
            name = it.take(BandCodes.NAME_MAX)
        })
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Spacer(Modifier.weight(1f))
            PillButton(stringResource(R.string.cancel), onDone, large = true, style = PillStyle.TEXT)
            PillButton(
                stringResource(R.string.qrc_save),
                { if (vm.save(CodeDraft(text.trim(), format, shownName))) onDone() },
                large = true,
                enabled = text.isNotBlank(),
            )
        }
    }
}

@Composable
private fun WifiSheet(vm: QrCodesViewModel, onDone: () -> Unit) {
    val c = Omb.colors
    var ssid by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    OmbSheet(onDone) {
        Text(stringResource(R.string.qrc_wifi_title), style = BandType.sheetTitle, color = c.text)
        FilledField(stringResource(R.string.qrc_field_ssid), ssid, { ssid = it }, capitalization = KeyboardCapitalization.None)
        FilledField(stringResource(R.string.qrc_field_password), password, { password = it }, keyboardType = KeyboardType.Password, capitalization = KeyboardCapitalization.None)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Spacer(Modifier.weight(1f))
            PillButton(stringResource(R.string.cancel), onDone, large = true, style = PillStyle.TEXT)
            PillButton(
                stringResource(R.string.qrc_save),
                { if (vm.save(CodeDraft(BandCodes.wifi(ssid, password), QR, ssid.trim().take(BandCodes.NAME_MAX)))) onDone() },
                large = true,
                enabled = ssid.isNotBlank(),
            )
        }
    }
}

@Composable
private fun EditSheet(code: SavedCode, canShow: Boolean, onShow: () -> Unit, onSave: (String) -> Unit, onDelete: () -> Unit, onDismiss: () -> Unit) {
    val c = Omb.colors
    var name by remember { mutableStateOf(code.name) }
    var confirmDelete by remember { mutableStateOf(false) }
    OmbSheet(onDismiss) {
        Text(stringResource(R.string.qrc_edit_title), style = BandType.sheetTitle, color = c.text)
        code.band?.let { PreviewPanel(it) }
        val t = typeOf(code.text, code.format)
        Text(
            listOfNotNull(stringResource(t.label), t.detail).joinToString(" · "),
            style = Omb.text.rowSub,
            color = c.textSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        FilledField(stringResource(R.string.qrc_field_name), name, { name = it.take(BandCodes.NAME_MAX) })
        PillButton(
            stringResource(R.string.qrc_show_on_band),
            {
                onShow()
                onDismiss()
            },
            Modifier.fillMaxWidth(),
            style = PillStyle.OUTLINED,
            large = true,
            enabled = canShow,
            icon = R.drawable.ic_watch,
            content = c.primary,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(stringResource(R.string.alarms_delete), { confirmDelete = true }, large = true, style = PillStyle.TEXT, content = c.onRoseContainer)
            Spacer(Modifier.weight(1f))
            PillButton(stringResource(R.string.cancel), onDismiss, large = true, style = PillStyle.TEXT)
            PillButton(
                stringResource(R.string.qrc_save),
                {
                    onSave(name)
                    onDismiss()
                },
                large = true,
                enabled = name.isNotBlank(),
            )
        }
    }
    if (confirmDelete) {
        ConfirmDialog(
            question = stringResource(R.string.qrc_delete_q, code.name),
            confirm = stringResource(R.string.alarms_delete),
            onConfirm = {
                confirmDelete = false
                onDelete()
                onDismiss()
            },
            onDismiss = { confirmDelete = false },
        )
    }
}

/** The code at about the size and shape the band shows it, with a note when it'll be small there. */
@Composable
private fun PreviewPanel(code: BandCode) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val shape = RoundedCornerShape(20.dp)
        val mod = if (code.kind == CodeKind.MATRIX) Modifier.width(200.dp).aspectRatio(1f) else Modifier.fillMaxWidth().height(110.dp)
        Box(mod.clip(shape).background(Color.White).padding(10.dp)) { CodePicture(code, Modifier.fillMaxSize()) }
        if (code.modulePx < SMALL_PX) Text(stringResource(R.string.qrc_small_warning), style = Omb.text.meta, color = Omb.colors.textSecondary)
    }
}

/** Below this, scanning needs the band held close. */
private const val SMALL_PX = 4

@Composable
private fun KindChoice(barcode: Boolean, onChange: (Boolean) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ChoiceChip(stringResource(R.string.qrc_kind_qr), !barcode) { onChange(false) }
        ChoiceChip(stringResource(R.string.qrc_kind_barcode), barcode) { onChange(true) }
    }
}
