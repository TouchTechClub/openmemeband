package club.touchtech.openmemeband.ui.band

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.Picture
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.theme.Omb

/** What the small badge on an app icon says. */
internal enum class AppBadge { UPDATE, NOT_INSTALLED }

/** One icon in the band apps grid. */
internal class AppCell(
    val key: String,
    val name: String,
    val icon: Picture?,
    @param:DrawableRes val fallback: Int?,
    val badge: AppBadge? = null,
    val onClick: () -> Unit,
)

/** Band apps as icons only, as many to a row as fit; tapping one opens its sheet. */
@Composable
internal fun AppGrid(cells: List<AppCell>) {
    Box(Modifier.fillMaxWidth().clip(OmbShapes.group).background(Omb.colors.surfaceContainer).padding(horizontal = 8.dp, vertical = 14.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = (maxWidth / 68.dp).toInt().coerceIn(4, 8)
            val cell = maxWidth / columns
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                cells.chunked(columns).forEach { row ->
                    Row {
                        row.forEach { app ->
                            Box(Modifier.width(cell), contentAlignment = Alignment.Center) { AppGridIcon(app) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppGridIcon(app: AppCell) {
    val c = Omb.colors
    val label = when (app.badge) {
        AppBadge.UPDATE -> stringResource(R.string.fa_update_available, app.name)
        AppBadge.NOT_INSTALLED -> stringResource(R.string.fa_not_installed, app.name)
        null -> app.name
    }
    // Only the icon is clipped round, so the badge on its corner stays whole.
    Box(Modifier.size(60.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .size(52.dp)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = app.onClick)
                .semantics { contentDescription = label }
                .alpha(if (app.badge == AppBadge.NOT_INSTALLED) 0.5f else 1f),
        ) { AppGlyph(app.icon, app.fallback, app.name, 52.dp) }
        if (app.badge != null) {
            val (bg, fg, icon) = when (app.badge) {
                AppBadge.UPDATE -> Triple(c.primary, c.onPrimary, R.drawable.ic_sync)
                AppBadge.NOT_INSTALLED -> Triple(c.text, c.surface, R.drawable.ic_download)
            }
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 2.dp, y = (-2).dp)
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(bg)
                    .border(2.dp, c.surfaceContainer, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(icon), null, Modifier.size(13.dp), tint = fg)
            }
        }
    }
}

/**
 * An app's icon: its own picture (round, as on the band), our drawable for apps we ship, or the
 * first letter of its name.
 */
@Composable
internal fun AppGlyph(icon: Picture?, @DrawableRes fallback: Int?, name: String, size: Dp) {
    val c = Omb.colors
    AppIcon(icon, size) {
        Box(Modifier.size(size).clip(CircleShape).background(c.primaryContainer), contentAlignment = Alignment.Center) {
            if (fallback != null) {
                Icon(painterResource(fallback), null, Modifier.size(size * 0.5f), tint = c.onPrimaryContainer)
            } else {
                Text(name.trim().firstOrNull()?.uppercase() ?: "?", style = Omb.text.figureM, color = c.onPrimaryContainer)
            }
        }
    }
}

/**
 * A tapped app: its icon and name, and what you can do with it. [main] is the filled button
 * (Update, Install), [open] opens its screen in this app, and [onRemove] removes it from the band.
 */
@Composable
internal fun AppSheet(
    name: String,
    sub: String?,
    icon: Picture?,
    @DrawableRes fallback: Int?,
    enabled: Boolean,
    builtIn: Boolean,
    main: Pair<String, () -> Unit>?,
    @DrawableRes mainIcon: Int,
    open: Pair<String, () -> Unit>?,
    onRemove: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    OmbSheet(onDismiss) { AppSheetContent(name, sub, icon, fallback, enabled, builtIn, main, mainIcon, open, onRemove) }
}

@Composable
internal fun ColumnScope.AppSheetContent(
    name: String,
    sub: String?,
    icon: Picture?,
    @DrawableRes fallback: Int?,
    enabled: Boolean,
    builtIn: Boolean,
    main: Pair<String, () -> Unit>?,
    @DrawableRes mainIcon: Int,
    open: Pair<String, () -> Unit>?,
    onRemove: (() -> Unit)?,
) {
    val c = Omb.colors
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        AppGlyph(icon, fallback, name, 64.dp)
        Column(Modifier.weight(1f)) {
            Text(name, style = BandType.sheetTitle, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!sub.isNullOrBlank()) Text(sub, style = Omb.text.rowSub, color = c.textSecondary, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        main?.let { (label, action) ->
            PillButton(label, action, Modifier.fillMaxWidth(), large = true, enabled = enabled, icon = mainIcon)
        }
        open?.let { (label, action) ->
            PillButton(label, action, Modifier.fillMaxWidth(), style = PillStyle.TONAL, large = true, container = c.surfaceContainer, icon = R.drawable.ic_settings)
        }
        if (onRemove != null) {
            PillButton(
                stringResource(R.string.fa_remove),
                onRemove,
                Modifier.fillMaxWidth(),
                style = PillStyle.OUTLINED,
                large = true,
                enabled = enabled,
                icon = R.drawable.ic_delete_outline,
                content = c.error,
            )
        } else if (builtIn) {
            IconChip(stringResource(R.string.band_built_in), R.drawable.ic_lock, c.surfaceContainer, c.text, height = 32)
        }
    }
}
