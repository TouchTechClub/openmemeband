package club.touchtech.openmemeband.ui.band

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.CodeImages
import club.touchtech.openmemeband.protocol.features.BandCodes
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.rememberHoistedTextFieldState
import club.touchtech.openmemeband.ui.theme.Omb

internal val QR = com.google.zxing.BarcodeFormat.QR_CODE.name
private val CODE_128 = com.google.zxing.BarcodeFormat.CODE_128.name
private val EAN_13 = com.google.zxing.BarcodeFormat.EAN_13.name

/** What the web link's protocol menu offers; https first. */
private val PROTOCOLS = listOf("https://", "http://")

/** A typed number with a valid EAN-13 check digit is most likely a shop barcode; anything else is Code 128. */
internal fun barcodeFormat(text: String): String {
    if (text.length == 13 && text.all { it.isDigit() }) {
        val sum = text.take(12).mapIndexed { i, ch -> (ch - '0') * if (i % 2 == 0) 1 else 3 }.sum()
        if ((10 - sum % 10) % 10 == text[12] - '0') return EAN_13
    }
    return CODE_128
}

/** Splits "https://example.com" into the menu's protocol and the rest; null when it has neither. */
private fun splitProtocol(text: String): Pair<String, String>? {
    val t = text.trim()
    val p = PROTOCOLS.firstOrNull { t.startsWith(it, ignoreCase = true) } ?: return null
    return p to t.substring(p.length)
}

/**
 * Make a code: pick its kind (web link, text, Wi-Fi, barcode) and fill in just what that kind
 * needs, or scan one from a picture. [initial] is text shared from another app. The preview is
 * there on request.
 */
@Composable
internal fun AddCodeSheet(initial: String?, vm: QrCodesViewModel, onPicture: () -> Unit, onDone: () -> Unit) {
    val c = Omb.colors
    val start = remember {
        val t = initial?.trim().orEmpty()
        when {
            t.isEmpty() -> CodeType.LINK
            splitProtocol(t) != null -> CodeType.LINK
            else -> CodeType.TEXT
        }
    }
    var type by remember { mutableStateOf(start) }
    var protocol by remember { mutableStateOf(initial?.let(::splitProtocol)?.first ?: PROTOCOLS.first()) }
    var address by remember { mutableStateOf(initial?.let(::splitProtocol)?.second.orEmpty()) }
    var text by remember { mutableStateOf(if (start == CodeType.TEXT) initial.orEmpty() else "") }
    var number by remember { mutableStateOf("") }
    var ssid by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var named by remember { mutableStateOf(false) }

    val content = when (type) {
        CodeType.LINK -> address.trim().takeIf { it.isNotEmpty() }?.let { protocol + it }.orEmpty()
        CodeType.WIFI -> if (ssid.isBlank()) "" else BandCodes.wifi(ssid.trim(), password)
        CodeType.BARCODE -> number.trim()
        else -> text.trim()
    }
    val format = if (type == CodeType.BARCODE) barcodeFormat(content) else QR
    val linkBad = type == CodeType.LINK && address.trim().any { it.isWhitespace() }
    val ok = content.isNotEmpty() && !linkBad
    var showPreview by remember { mutableStateOf(false) }
    val preview = remember(content, format, ok, showPreview) { if (ok && showPreview) CodeImages.encode(content, format).getOrNull() else null }
    val suggested = if (type == CodeType.WIFI) ssid.trim().take(BandCodes.NAME_MAX) else if (ok) suggestedName(content, format) else ""
    val shownName = if (named) name else suggested

    OmbSheet(onDone) {
        Text(stringResource(R.string.qrc_new_title), style = BandType.sheetTitle, color = c.text)
        PillButton(
            stringResource(R.string.qrc_scan_picture),
            onPicture,
            Modifier.fillMaxWidth(),
            style = PillStyle.OUTLINED,
            large = true,
            icon = R.drawable.ic_image,
            content = c.primary,
        )
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionTitle(stringResource(R.string.qrc_or_make), Modifier.padding(top = 0.dp))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CodeType.makeable.forEach { t -> TypeChoice(t, t == type) { type = t } }
            }
        }
        when (type) {
            CodeType.LINK -> CodeField(
                stringResource(R.string.qrc_field_address),
                address,
                { v ->
                    // A pasted full link sets the protocol too.
                    val split = splitProtocol(v)
                    if (split != null) {
                        protocol = split.first
                        address = split.second
                    } else {
                        address = v
                    }
                },
                placeholder = stringResource(R.string.qrc_address_hint),
                keyboardType = KeyboardType.Uri,
                error = if (linkBad) stringResource(R.string.qrc_address_bad) else null,
                leading = { ProtocolMenu(protocol) { protocol = it } },
            )
            CodeType.WIFI -> {
                CodeField(stringResource(R.string.qrc_field_ssid), ssid, { ssid = it })
                CodeField(stringResource(R.string.qrc_field_password), password, { password = it }, keyboardType = KeyboardType.Password, hint = stringResource(R.string.qrc_password_hint), secret = true)
            }
            CodeType.BARCODE -> CodeField(
                stringResource(R.string.qrc_field_number),
                number,
                { number = it },
                hint = stringResource(R.string.qrc_number_hint),
            )
            else -> CodeField(
                stringResource(R.string.qrc_field_text),
                text,
                { text = it },
                singleLine = false,
                capitalization = KeyboardCapitalization.Sentences,
            )
        }
        if (ok) PreviewToggle(showPreview) { showPreview = it }
        preview?.let { PreviewPanel(it) }
        CodeField(
            stringResource(R.string.qrc_field_name),
            shownName,
            {
                named = true
                name = it.take(BandCodes.NAME_MAX)
            },
            capitalization = KeyboardCapitalization.Sentences,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Spacer(Modifier.weight(1f))
            PillButton(stringResource(R.string.cancel), onDone, large = true, style = PillStyle.TEXT)
            PillButton(
                stringResource(R.string.qrc_save),
                { if (vm.save(CodeDraft(content, format, shownName))) onDone() },
                large = true,
                enabled = ok,
            )
        }
    }
}

/** "Show preview" / "Hide preview": the code is checked either way; this is only to look at it. */
@Composable
internal fun PreviewToggle(shown: Boolean, onChange: (Boolean) -> Unit) {
    PillButton(
        stringResource(if (shown) R.string.qrc_preview_hide else R.string.qrc_preview_show),
        { onChange(!shown) },
        style = PillStyle.TEXT,
        icon = if (shown) R.drawable.ic_visibility_off else R.drawable.ic_visibility,
    )
}

/** "https:// ▾": the web link's protocol, with a menu for the others. */
@Composable
private fun ProtocolMenu(protocol: String, onPick: (String) -> Unit) {
    val c = Omb.colors
    var open by remember { mutableStateOf(false) }
    val label = stringResource(R.string.qrc_protocol)
    Box {
        Row(
            Modifier
                .height(32.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(c.surface)
                .clickable(role = Role.DropdownList) { open = true }
                .semantics { contentDescription = "$label $protocol" }
                .padding(start = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(protocol, style = Omb.text.body.copy(fontSize = 15.sp, fontWeight = Omb.text.rowTitle.fontWeight), color = c.text)
            Icon(painterResource(R.drawable.ic_expand_more), null, Modifier.size(18.dp), tint = c.textSecondary)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = c.surfaceContainer) {
            PROTOCOLS.forEach { p ->
                DropdownMenuItem(
                    text = { Text(p, style = Omb.text.body, color = c.text) },
                    onClick = {
                        onPick(p)
                        open = false
                    },
                )
            }
        }
    }
}

/**
 * The designs' filled field (as FilledField) with what typing a code needs: a placeholder, a
 * leading slot (the protocol menu), several lines, a hint or an error under it.
 */
@Composable
internal fun CodeField(
    label: String,
    value: String,
    onValue: (String) -> Unit,
    placeholder: String? = null,
    singleLine: Boolean = true,
    keyboardType: KeyboardType = KeyboardType.Text,
    capitalization: KeyboardCapitalization = KeyboardCapitalization.None,
    hint: String? = null,
    error: String? = null,
    secret: Boolean = false,
    leading: (@Composable () -> Unit)? = null,
) {
    val c = Omb.colors
    var focused by remember { mutableStateOf(false) }
    val accent = when {
        error != null -> c.onRoseContainer
        focused -> c.primary
        else -> c.textSecondary
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                .background(c.surfaceContainer)
                .drawBehind {
                    val w = (if (focused || error != null) 2.dp else 1.dp).toPx()
                    val line = if (focused || error != null) accent else c.textSecondary.copy(alpha = 0.5f)
                    drawLine(line, Offset(0f, size.height - w / 2), Offset(size.width, size.height - w / 2), w)
                }
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            Text(label, style = Omb.text.meta.copy(fontWeight = Omb.text.chip.fontWeight), color = accent)
            Row(Modifier.fillMaxWidth().padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                leading?.invoke()
                val style = Omb.text.body.copy(fontSize = 17.sp, fontWeight = Omb.text.rowTitle.fontWeight, color = c.text)
                val state = rememberHoistedTextFieldState(value, onValue)
                val keyboard = KeyboardOptions(
                    capitalization = capitalization,
                    keyboardType = keyboardType,
                    autoCorrectEnabled = keyboardType == KeyboardType.Text && capitalization != KeyboardCapitalization.None,
                    imeAction = if (singleLine) ImeAction.Done else ImeAction.Default,
                )
                val fieldModifier = Modifier
                    .weight(1f)
                    .semantics { contentDescription = label }
                    .onFocusChanged { focused = it.isFocused }
                val decorator = TextFieldDecorator { inner ->
                    Box {
                        if (state.text.isEmpty() && placeholder != null) Text(placeholder, style = style, color = c.textSecondary.copy(alpha = 0.6f))
                        inner()
                    }
                }
                if (secret) {
                    BasicSecureTextField(
                        state = state,
                        textStyle = style,
                        cursorBrush = SolidColor(c.primary),
                        textObfuscationMode = TextObfuscationMode.Hidden,
                        keyboardOptions = keyboard,
                        modifier = fieldModifier,
                        decorator = decorator,
                    )
                } else {
                    BasicTextField(
                        state = state,
                        lineLimits = if (singleLine) TextFieldLineLimits.SingleLine else TextFieldLineLimits.MultiLine(minHeightInLines = 3),
                        textStyle = style,
                        cursorBrush = SolidColor(c.primary),
                        keyboardOptions = keyboard,
                        modifier = fieldModifier,
                        decorator = decorator,
                    )
                }
            }
        }
        val note = error ?: hint
        if (note != null) {
            Text(note, style = Omb.text.meta, color = if (error != null) c.onRoseContainer else c.textSecondary, modifier = Modifier.padding(horizontal = 4.dp))
        }
    }
}
