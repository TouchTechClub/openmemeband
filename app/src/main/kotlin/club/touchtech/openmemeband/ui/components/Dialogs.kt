package club.touchtech.openmemeband.ui.components

import android.text.format.DateFormat
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.theme.Omb

/**
 * A consistent dialog in the app's style: surface container, group shape (28 dp), card title,
 * and pill actions. The content scrolls as a whole; pass [scrollable] = false when only a part of
 * it should, and give that part its own scrolling and a weight.
 */
@Composable
fun OmbDialog(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    scrollable: Boolean = true,
    title: (@Composable () -> Unit)? = null,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = modifier,
        shape = OmbShapes.group,
        containerColor = Omb.colors.surface,
        titleContentColor = Omb.colors.text,
        textContentColor = Omb.colors.text,
        title = title,
        text = {
            Column(
                Modifier.fillMaxWidth().then(if (scrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                content = content,
            )
        },
        confirmButton = confirmButton,
        dismissButton = dismissButton,
    )
}

/**
 * A small 32 dp round info button for card headers. Opens an explanation dialog without crowding
 * the card.
 */
@Composable
fun InfoButton(description: String, tint: Color, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(32.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(R.drawable.ic_help_outline), null, Modifier.size(18.dp), tint = tint.copy(alpha = 0.72f))
    }
}

/** One labelled section inside an [OmbInfoDialog] (e.g. "What it is", "How to read it"). */
data class InfoSection(val heading: String, val body: String)

/**
 * An explanation dialog for a metric: icon + title, plain-language sections in a calm container,
 * and a single dismiss action.
 */
@Composable
fun OmbInfoDialog(
    @DrawableRes icon: Int,
    title: String,
    sections: List<InfoSection>,
    onDismiss: () -> Unit,
) {
    val c = Omb.colors
    OmbDialog(
        onDismiss = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                IconTile(icon, size = 36.dp)
                Text(title, style = Omb.text.cardTitle, color = c.text)
            }
        },
        confirmButton = { PillButton(stringResource(R.string.ok), onDismiss) },
    ) {
        sections.forEach { section ->
            Column(
                Modifier.fillMaxWidth().clip(OmbShapes.inner).background(c.surfaceContainer).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(section.heading.uppercase(), style = Omb.text.eyebrow, color = c.primary)
                Text(section.body, style = Omb.text.body, color = c.text)
            }
        }
    }
}

/** One consistent Material time picker dialog used across Alerts, Band settings, Lists and Settings. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OmbTimePickerDialog(
    hour: Int,
    minute: Int,
    onPick: (hour: Int, minute: Int) -> Unit,
    onDismiss: () -> Unit,
    is24Hour: Boolean = DateFormat.is24HourFormat(LocalContext.current),
) {
    val state = rememberTimePickerState(hour.coerceIn(0, 23), minute.coerceIn(0, 59), is24Hour = is24Hour)
    OmbDialog(
        onDismiss = onDismiss,
        title = { Text(stringResource(R.string.set_pick_time), style = Omb.text.cardTitle, color = Omb.colors.text) },
        confirmButton = { PillButton(stringResource(R.string.ok), { onPick(state.hour, state.minute) }, style = PillStyle.TEXT) },
        dismissButton = { PillButton(stringResource(R.string.cancel), onDismiss, style = PillStyle.TEXT) },
    ) {
        TimePicker(state = state)
    }
}
