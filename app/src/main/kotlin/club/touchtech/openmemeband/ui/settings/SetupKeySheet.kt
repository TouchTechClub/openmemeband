package club.touchtech.openmemeband.ui.settings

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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.delete
import androidx.compose.foundation.text.input.insert
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.keyimport.FoundKey
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.corners
import club.touchtech.openmemeband.ui.components.rememberHoistedTextFieldState
import club.touchtech.openmemeband.ui.setup.KeyValidation
import club.touchtech.openmemeband.ui.setup.SetupFlow
import club.touchtech.openmemeband.ui.setup.SetupUiState
import club.touchtech.openmemeband.ui.theme.Omb
import kotlinx.coroutines.launch

// ------------------------------------------------------------------ Paste a key

/** "Paste auth key": the key field, paste from the clipboard, then save and connect. */
@Composable
internal fun PasteKeySheet(state: SetupUiState, flow: SetupFlow, onSave: () -> Unit, onDismiss: () -> Unit) {
    val c = Omb.colors
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val bandName = state.band?.name ?: stringResource(R.string.band_your_band)
    OmbSheet(onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.setup_paste_title),
                    style = Omb.text.sheetTitle,
                    color = c.text,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                SetupIconButton(R.drawable.ic_close, stringResource(R.string.setup_close), onDismiss)
            }
            Text(stringResource(R.string.setup_paste_body, bandName), style = Omb.text.rowSub, color = c.textSecondary)
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            KeyField(state, flow)
            ValidationLine(state)
        }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            PillButton(
                stringResource(R.string.setup_paste_clipboard),
                {
                    scope.launch {
                        val text = clipboard.getClipEntry()?.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text
                        if (text != null) flow.onKeyInputChanged(text.toString().filterNot { it.isWhitespace() }.lowercase())
                    }
                },
                Modifier.fillMaxWidth().heightIn(min = 48.dp),
                style = PillStyle.TONAL,
                icon = R.drawable.ic_content_paste,
                container = c.primaryContainer,
                content = c.onPrimaryContainer,
            )
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.sunContainer).padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(painterResource(R.drawable.ic_error), null, Modifier.size(18.dp), tint = c.onSunContainer)
                Text(stringResource(R.string.setup_paste_close_app), style = Omb.text.rowSub.copy(fontWeight = FontWeight.Bold), color = c.onSunContainer)
            }
        }
        Column {
            PillButton(
                stringResource(R.string.settings_setup_save),
                onSave,
                Modifier.fillMaxWidth().heightIn(min = 56.dp),
                large = true,
                enabled = state.keyValidation == KeyValidation.Valid,
            )
            SetupCaption(stringResource(R.string.settings_setup_footer))
        }
    }
}

/** The key field: monospace in groups of four; hidden, it shows dots and the last four characters. */
@Composable
private fun KeyField(state: SetupUiState, flow: SetupFlow) {
    val c = Omb.colors
    val focus = LocalFocusManager.current
    var visible by rememberSaveable { mutableStateOf(false) }
    val validation = state.keyValidation
    val bad = validation is KeyValidation.NotHex || validation is KeyValidation.WrongLength
    val keyDescription = stringResource(R.string.key_card_title)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .clip(corners(16.dp, 16.dp, 6.dp, 6.dp))
            .background(c.surfaceContainer)
            .drawUnderline(if (bad) c.error else c.primary)
            .padding(start = 14.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                stringResource(R.string.key_card_title).uppercase(),
                style = Omb.text.meta.copy(fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.6.sp),
                color = if (bad) c.error else c.primary,
            )
            val key = rememberHoistedTextFieldState(state.keyInput, flow::onKeyInputChanged)
            val mono = Omb.text.chip.copy(fontFamily = FontFamily.Monospace, fontSize = 16.sp, lineHeight = 1.45.em, letterSpacing = 0.4.sp)
            BasicTextField(
                state = key,
                inputTransformation = KeyInput,
                textStyle = mono.copy(fontWeight = FontWeight.Bold, color = c.text),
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
                            Text(stringResource(R.string.settings_setup_key_placeholder), style = mono, color = c.textSecondary.copy(alpha = 0.6f))
                        }
                        inner()
                    }
                },
            )
        }
        Box(
            Modifier.size(48.dp).clip(CircleShape).clickable { visible = !visible },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(if (visible) R.drawable.ic_visibility_off else R.drawable.ic_visibility),
                stringResource(if (visible) R.string.key_hide else R.string.key_show),
                Modifier.size(20.dp),
                tint = c.textSecondary,
            )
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
        validation == KeyValidation.Valid -> Triple(R.drawable.ic_check_circle, stringResource(R.string.setup_paste_valid), c.onMintContainer)
        validation == KeyValidation.NotHex -> Triple(R.drawable.ic_error, stringResource(R.string.key_error_not_hex), c.error)
        validation is KeyValidation.WrongLength -> Triple(R.drawable.ic_error, stringResource(R.string.key_error_length, validation.hexDigits), c.error)
        state.savedKey != null -> Triple(R.drawable.ic_check_circle, stringResource(R.string.settings_setup_saved_key, state.savedKey.toHex().takeLast(4)), c.textSecondary)
        else -> return
    }
    Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(painterResource(icon), null, Modifier.size(16.dp), tint = color)
        Text(text, style = Omb.text.rowSub.copy(fontWeight = FontWeight.ExtraBold), color = color)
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

/** Shows the key in groups of 4 ("8e1d 47c2 …"); hidden, as dots but for the last [KEY_SHOWN] characters. */
private fun keyGroups(visible: Boolean) = OutputTransformation {
    if (!visible) {
        for (i in 0 until length - KEY_SHOWN) replace(i, i + 1, "•")
    }
    // From the end, so the offsets still to come don't move.
    for (i in (length - 1) / KEY_GROUP * KEY_GROUP downTo KEY_GROUP step KEY_GROUP) insert(i, " ")
}

private const val KEY_GROUP = 4
private const val KEY_SHOWN = 4

// ------------------------------------------------------------------ Several keys in one file

@Composable
private fun FoundKey.label(): String {
    val title = name.trim().ifEmpty { model.ifEmpty { stringResource(R.string.import_unknown_device) } }
    return if (maskedMac.isNotBlank()) stringResource(R.string.import_device, title, maskedMac) else title
}

/** The log file held keys for several devices: pick the one to use. */
@Composable
internal fun ImportChoiceSheet(options: List<FoundKey>, onPick: (FoundKey) -> Unit, onDismiss: () -> Unit) {
    val c = Omb.colors
    OmbSheet(onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.import_choose_title), style = Omb.text.sheetTitle, color = c.text, modifier = Modifier.semantics { heading() })
            Text(stringResource(R.string.import_choose_text), style = Omb.text.body, color = c.textSecondary)
        }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(c.surfaceContainer)) {
            options.forEachIndexed { i, option ->
                if (i > 0) Box(Modifier.fillMaxWidth().heightIn(min = 1.dp, max = 1.dp).background(c.surface))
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
