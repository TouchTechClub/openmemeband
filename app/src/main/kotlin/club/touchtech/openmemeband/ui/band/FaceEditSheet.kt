package club.touchtech.openmemeband.ui.band

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.Picture
import club.touchtech.openmemeband.protocol.features.FaceEdit
import club.touchtech.openmemeband.protocol.features.FaceEditChoices
import club.touchtech.openmemeband.protocol.features.FaceFileMap
import club.touchtech.openmemeband.protocol.features.WatchFace
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.theme.Omb

/**
 * Editing a face on the band from the phone: its style, style colour and slot widgets. Offers only
 * what the band reported for the face and its file lists ([FaceEditChoices]), one change at a time,
 * sent only on Send. The first time it explains that this is experimental instead.
 */
@Composable
internal fun FaceEditSheet(
    face: WatchFace,
    map: FaceFileMap?,
    stylePreviews: Map<Int, Picture>,
    aspect: Float,
    introSeen: Boolean,
    enabled: Boolean,
    onIntroDone: () -> Unit,
    onPickFile: () -> Unit,
    onChoices: (FaceEditChoices) -> Unit,
    onSend: (FaceEdit) -> Unit,
    onDismiss: () -> Unit,
) {
    val c = Omb.colors
    OmbSheet(onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                stringResource(R.string.fe_experimental).uppercase(),
                style = Omb.text.meta.copy(fontWeight = Omb.text.eyebrow.fontWeight, letterSpacing = Omb.text.eyebrow.letterSpacing),
                color = c.primary,
            )
            Text(stringResource(R.string.fe_edit_named, faceName(face)), style = Omb.text.sheetTitle, color = c.text)
        }
        when {
            !introSeen -> Intro(onIntroDone, onDismiss)
            map == null -> NeedsFile(onPickFile, onDismiss)
            else -> Editor(face, map, stylePreviews, aspect, enabled, onChoices, onSend, onDismiss)
        }
    }
}

@Composable
private fun Intro(onOk: () -> Unit, onCancel: () -> Unit) {
    val c = Omb.colors
    Text(stringResource(R.string.fe_intro_title), style = Omb.text.rowTitle, color = c.text)
    Text(stringResource(R.string.fe_intro_body), style = Omb.text.body, color = c.textSecondary)
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(c.surfaceContainer).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        listOf(R.string.fe_intro_one, R.string.fe_intro_only, R.string.fe_intro_undo).forEach { line ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(painterResource(R.drawable.ic_check), null, Modifier.size(18.dp), tint = c.primary)
                Text(stringResource(line), style = Omb.text.chip.copy(fontWeight = Omb.text.rowTitle.fontWeight), color = c.text, modifier = Modifier.weight(1f))
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PillButton(stringResource(R.string.fe_intro_ok), onOk, Modifier.fillMaxWidth(), large = true)
        PillButton(stringResource(R.string.cancel), onCancel, Modifier.fillMaxWidth(), style = PillStyle.TEXT)
    }
}

@Composable
private fun NeedsFile(onPick: () -> Unit, onCancel: () -> Unit) {
    val c = Omb.colors
    Text(stringResource(R.string.fe_no_map_title), style = Omb.text.rowTitle, color = c.text)
    Text(stringResource(R.string.fe_no_map_body), style = Omb.text.body, color = c.textSecondary)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PillButton(stringResource(R.string.fe_pick_file), onPick, Modifier.fillMaxWidth(), large = true, icon = R.drawable.ic_upload_file)
        PillButton(stringResource(R.string.cancel), onCancel, Modifier.fillMaxWidth(), style = PillStyle.TEXT)
    }
}

@Composable
private fun Editor(
    face: WatchFace,
    map: FaceFileMap,
    stylePreviews: Map<Int, Picture>,
    aspect: Float,
    enabled: Boolean,
    onChoices: (FaceEditChoices) -> Unit,
    onSend: (FaceEdit) -> Unit,
    onCancel: () -> Unit,
) {
    val c = Omb.colors
    val choices = remember(face, map) { FaceEditChoices.of(face, map) }
    LaunchedEffect(choices) { onChoices(choices) }
    // The one change to send; picking something in another section replaces it.
    var pending by remember(choices) { mutableStateOf<FaceEdit?>(null) }

    if (!choices.any) {
        Footnote(stringResource(R.string.fe_nothing))
        PillButton(stringResource(R.string.cancel), onCancel, Modifier.fillMaxWidth(), style = PillStyle.TEXT)
        return
    }

    if (choices.styles.isNotEmpty()) {
        Heading(stringResource(R.string.fe_style))
        val shown = (pending as? FaceEdit.Style)?.name ?: choices.currentStyle
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            choices.styles.forEachIndexed { i, name ->
                StyleChoice(
                    name = name,
                    picture = choices.styleIndex[name]?.let(stylePreviews::get),
                    swatch = faceSwatch(i, false),
                    aspect = aspect,
                    selected = name == shown,
                    onNow = name == choices.currentStyle,
                ) { pending = if (name == choices.currentStyle) null else FaceEdit.Style(name) }
            }
        }
    }

    if (choices.colours.isNotEmpty()) {
        Heading(stringResource(R.string.fe_colour))
        val shown = (pending as? FaceEdit.StyleColour)?.index ?: choices.currentColour
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            choices.colours.forEachIndexed { i, rgb ->
                ColourDot(Color(0xFF000000.toInt() or rgb), stringResource(R.string.fe_colour_n, i + 1), selected = i == shown) {
                    pending = if (i == choices.currentColour) null else FaceEdit.StyleColour(i)
                }
            }
        }
    }

    choices.slots.forEachIndexed { n, slot ->
        Heading(stringResource(R.string.fe_slot_n, n + 1))
        val shown = (pending as? FaceEdit.Slots)?.items?.firstOrNull { it.slotId == slot.slotId }?.widgetId ?: slot.current
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            slot.options.forEachIndexed { i, option ->
                ChoiceChip(option.label ?: stringResource(R.string.fe_option_n, i + 1), selected = option.widgetId == shown) {
                    pending = if (option.widgetId == slot.current) null else choices.slotEdit(slot.slotId, option.widgetId)
                }
            }
        }
    }

    if (choices.notes.isNotEmpty()) Footnote(stringResource(R.string.fe_partial))
    Footnote(stringResource(R.string.fe_one_change))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Spacer(Modifier.weight(1f))
        PillButton(stringResource(R.string.cancel), onCancel, large = true, style = PillStyle.TEXT)
        PillButton(
            stringResource(R.string.fe_send),
            { pending?.let(onSend) },
            large = true,
            enabled = enabled && pending?.let { choices.problem(it) == null } == true,
        )
    }
}

@Composable
private fun Heading(text: String) {
    Text(text, style = Omb.text.rowTitle, color = Omb.colors.text, modifier = Modifier.padding(top = 4.dp))
}

/** A style: its preview as a little band (or a colour tile), its name, and "On now" under the current one. */
@Composable
private fun StyleChoice(name: String, picture: Picture?, swatch: Color, aspect: Float, selected: Boolean, onNow: Boolean, onClick: () -> Unit) {
    val c = Omb.colors
    Column(
        Modifier
            .width(76.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(role = Role.RadioButton, onClick = onClick)
            .semantics { this.selected = selected }
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        FaceThumb(picture = picture, current = selected, swatch = swatch, screenWidth = 44.dp, contentDescription = null, aspect = aspect)
        Text(
            name,
            style = Omb.text.chip.copy(fontWeight = if (selected) Omb.text.chip.fontWeight else Omb.text.meta.fontWeight),
            color = if (selected) c.primary else c.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
        if (onNow) Text(stringResource(R.string.fe_on_now), style = Omb.text.meta, color = c.textSecondary, maxLines = 1)
    }
}

@Composable
private fun ColourDot(colour: Color, label: String, selected: Boolean, onClick: () -> Unit) {
    val c = Omb.colors
    Box(
        Modifier
            .size(44.dp)
            .clip(CircleShape)
            .border(BorderStroke(if (selected) 3.dp else 1.dp, if (selected) c.primary else c.textSecondary.copy(alpha = 0.4f)), CircleShape)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .semantics {
                this.selected = selected
                contentDescription = label
            }
            .padding(if (selected) 6.dp else 4.dp)
            .clip(CircleShape)
            .background(colour),
    )
}
