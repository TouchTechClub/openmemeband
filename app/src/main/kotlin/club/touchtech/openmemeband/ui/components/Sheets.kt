package club.touchtech.openmemeband.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.theme.Omb

/** The drag handle at the top of the designs' sheets: 36×4, text-secondary at 40%. */
@Composable
fun SheetHandle() {
    Box(Modifier.fillMaxWidth().padding(top = 12.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.width(36.dp).height(4.dp).clip(CircleShape).background(Omb.colors.textSecondary.copy(alpha = 0.4f)))
    }
}

/**
 * A modal bottom sheet in the designs' style: surface colour, 32 dp top corners, our handle,
 * 24 dp side padding. The content scrolls when it is taller than the screen.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OmbSheet(onDismiss: () -> Unit, skipPartiallyExpanded: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = skipPartiallyExpanded),
        shape = OmbShapes.sheet,
        containerColor = Omb.colors.surface,
        contentColor = Omb.colors.text,
        dragHandle = { SheetHandle() },
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            content = content,
        )
    }
}

/** What a permission sheet says. */
data class PermissionSpec(
    @DrawableRes val icon: Int,
    /** Small upper-case line above the title ("Needed to connect"). */
    val eyebrow: String,
    val title: String,
    val body: String,
    /** What allowing it makes possible; each gets a check mark. */
    val reasons: List<String>,
    /** A privacy reassurance under the list, with a shield. */
    val privacy: String?,
    val allowLabel: String,
    val laterLabel: String,
)

/** The body of a permission sheet; put it in an [OmbSheet]. */
@Composable
fun PermissionSheetContent(spec: PermissionSpec, onAllow: () -> Unit, onLater: () -> Unit) {
    val c = Omb.colors
    Box(Modifier.size(64.dp).clip(RoundedCornerShape(22.dp)).background(c.primaryContainer), contentAlignment = Alignment.Center) {
        Icon(painterResource(spec.icon), null, Modifier.size(30.dp), tint = c.onPrimaryContainer)
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(spec.eyebrow.uppercase(), style = Omb.text.meta.copy(fontWeight = Omb.text.eyebrow.fontWeight, letterSpacing = Omb.text.eyebrow.letterSpacing), color = c.primary)
        Text(spec.title, style = Omb.text.sheetTitle, color = c.text)
        Text(spec.body, style = Omb.text.body, color = c.textSecondary)
    }
    if (spec.reasons.isNotEmpty()) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(c.surfaceContainer).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            spec.reasons.forEach { reason ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(painterResource(R.drawable.ic_check), null, Modifier.size(18.dp), tint = c.primary)
                    Text(reason, style = Omb.text.chip.copy(fontWeight = Omb.text.rowTitle.fontWeight), color = c.text, modifier = Modifier.weight(1f))
                }
            }
        }
    }
    if (spec.privacy != null) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(painterResource(R.drawable.ic_shield), null, Modifier.size(14.dp), tint = c.textSecondary)
            Text(spec.privacy, style = Omb.text.meta.copy(fontWeight = Omb.text.rowSub.fontWeight), color = c.textSecondary)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PillButton(spec.allowLabel, onAllow, Modifier.fillMaxWidth(), large = true)
        PillButton(spec.laterLabel, onLater, Modifier.fillMaxWidth(), style = PillStyle.TEXT)
    }
}

/** A permission sheet: explains why, then hands over to the system prompt on Allow. */
@Composable
fun PermissionSheet(spec: PermissionSpec, onAllow: () -> Unit, onDismiss: () -> Unit) {
    OmbSheet(onDismiss) { PermissionSheetContent(spec, onAllow = onAllow, onLater = onDismiss) }
}

/** The designs' snackbar: inverse surface, 16 dp corners, action in the inverse primary. */
@Composable
fun OmbSnackbar(data: SnackbarData) {
    Snackbar(
        snackbarData = data,
        shape = OmbShapes.small,
        containerColor = Omb.colors.inverseSurface,
        contentColor = Omb.colors.inverseOnSurface,
        actionColor = Omb.colors.inversePrimary,
        dismissActionContentColor = Omb.colors.inverseOnSurface,
    )
}
