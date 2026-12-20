package club.touchtech.openmemeband.ui.settings

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.theme.Omb

// Small pieces the setup screens share: page frame, top bar, headings, notes and links.

/**
 * One setup screen: an optional [topBar], the [content] scrolling in the middle (centred when
 * [centered]) and the [footer] pinned to the bottom.
 */
@Composable
internal fun SetupPage(
    topBar: (@Composable () -> Unit)?,
    centered: Boolean = false,
    footer: @Composable ColumnScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        topBar?.invoke()
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
            content = content,
        )
        Column(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            content = footer,
        )
    }
}

/** The setup top bar: back on the left, [center] in the middle, an optional [trailing] button. */
@Composable
internal fun SetupTopBar(onBack: (() -> Unit)?, trailing: (@Composable () -> Unit)? = null, center: @Composable () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
            if (onBack != null) SetupIconButton(R.drawable.ic_arrow_back, stringResource(R.string.nav_back), onBack, filled = false)
        }
        Box(Modifier.weight(1f).padding(horizontal = 8.dp), contentAlignment = Alignment.Center) { center() }
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { trailing?.invoke() }
    }
}

/** A round icon-only button with a 48 dp touch target; [filled] puts it on a surface-container disc. */
@Composable
internal fun SetupIconButton(@DrawableRes icon: Int, description: String, onClick: () -> Unit, filled: Boolean = true) {
    val c = Omb.colors
    Box(
        Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = description, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(if (filled) c.surfaceContainer else Color.Transparent),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(icon), description, Modifier.size(22.dp), tint = c.text)
        }
    }
}

/** The two-segment progress at the top of the band and key screens. */
@Composable
internal fun SetupProgress(step: Int, total: Int = 2) {
    val c = Omb.colors
    val description = stringResource(R.string.settings_setup_step, step, total)
    Row(
        Modifier.widthIn(max = 128.dp).fillMaxWidth().semantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        repeat(total) { i ->
            Box(Modifier.weight(1f).height(5.dp).clip(CircleShape).background(if (i < step) c.primary else c.primaryContainer))
        }
    }
}

/** A screen's big heading, read out as a heading. */
@Composable
internal fun SetupHeading(text: String, modifier: Modifier = Modifier, size: Int = 30, center: Boolean = false) {
    Text(
        text,
        style = Omb.text.screenTitle.copy(fontSize = size.sp, fontWeight = FontWeight.Black, lineHeight = 1.12.em, letterSpacing = (-0.03 * size).sp),
        color = Omb.colors.text,
        textAlign = if (center) TextAlign.Center else TextAlign.Start,
        modifier = modifier.semantics { heading() },
    )
}

/** The line under a heading. */
@Composable
internal fun SetupLead(text: String, modifier: Modifier = Modifier, center: Boolean = false) {
    Text(
        text,
        style = Omb.text.body.copy(lineHeight = 1.4.em),
        color = Omb.colors.textSecondary,
        textAlign = if (center) TextAlign.Center else TextAlign.Start,
        modifier = modifier,
    )
}

/** A string resource with `<b>` marks, as styled text. */
@Composable
internal fun htmlString(@StringRes id: Int, vararg args: Any): AnnotatedString {
    val raw = stringResource(id, *args)
    return remember(raw) { AnnotatedString.fromHtml(raw, TextLinkStyles()) }
}

/** The colour family of a status pill. */
internal enum class PillTone { NEUTRAL, MINT, SUN, ROSE }

/** The small rounded status above a result's title: a dot (a spinner, a diamond) and a word or two. */
@Composable
internal fun StatusPill(tone: PillTone, label: String, mark: PillMark = PillMark.DOT) {
    val c = Omb.colors
    val (container, content) = when (tone) {
        PillTone.NEUTRAL -> c.primaryContainer to c.onPrimaryContainer
        PillTone.MINT -> c.mintContainer to c.onMintContainer
        PillTone.SUN -> c.sunContainer to c.onSunContainer
        PillTone.ROSE -> c.roseContainer to c.onRoseContainer
    }
    Row(
        Modifier.clip(CircleShape).background(container).padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        when (mark) {
            PillMark.DOT -> Box(Modifier.size(8.dp).clip(CircleShape).background(content))
            PillMark.DIAMOND -> Box(Modifier.size(8.dp).rotate(45f).clip(RoundedCornerShape(1.5.dp)).background(content))
            PillMark.SPINNER -> CircularProgressIndicator(Modifier.size(12.dp), color = content, strokeWidth = 2.dp, trackColor = Color.Transparent)
        }
        Text(label, style = Omb.text.meta.copy(fontSize = 13.sp, fontWeight = FontWeight.ExtraBold), color = content, maxLines = 1)
    }
}

internal enum class PillMark { DOT, DIAMOND, SPINNER }

/** One numbered fix: a bold [title] and a line of [body]. */
internal data class Fix(val title: String, val body: String)

/** A card of one or two numbered things to try, each on a sun disc. */
@Composable
internal fun FixCard(fixes: List<Fix>) {
    val c = Omb.colors
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(c.surfaceContainer).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        fixes.forEachIndexed { i, fix ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.padding(top = 1.dp).size(22.dp).clip(CircleShape).background(c.sunContainer), contentAlignment = Alignment.Center) {
                    Text("${i + 1}", style = Omb.text.meta.copy(fontWeight = FontWeight.Black), color = c.onSunContainer)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(fix.title, style = Omb.text.chip, color = c.text)
                    Text(fix.body, style = Omb.text.rowSub.copy(lineHeight = 1.38.em), color = c.textSecondary)
                }
            }
        }
    }
}

/** A quiet note on surface-container: an icon and a line or two, `<b>` parts in the text colour. */
@Composable
internal fun CalmNote(text: AnnotatedString, @DrawableRes icon: Int, modifier: Modifier = Modifier) {
    val c = Omb.colors
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(c.surfaceContainer).padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(painterResource(icon), null, Modifier.padding(top = 1.dp).size(18.dp), tint = c.textSecondary)
        Text(text, style = Omb.text.rowSub.copy(lineHeight = 1.38.em), color = c.textSecondary, modifier = Modifier.weight(1f))
    }
}

/** A text link under the main button; [muted] for the less likely way out. */
@Composable
internal fun SetupLink(text: String, onClick: () -> Unit, muted: Boolean = false, @DrawableRes icon: Int? = null) {
    val c = Omb.colors
    val color = if (muted) c.textSecondary else c.primary
    Row(
        Modifier
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (icon != null) Icon(painterResource(icon), null, Modifier.size(16.dp), tint = color)
        Text(
            text,
            style = Omb.text.chip.copy(fontWeight = if (muted) FontWeight.Bold else FontWeight.ExtraBold),
            color = color,
            textAlign = TextAlign.Center,
        )
    }
}

/** Two links side by side with a dot between them; the second is muted. */
@Composable
internal fun SetupLinks(first: Pair<String, () -> Unit>, second: Pair<String, () -> Unit>? = null, @DrawableRes firstIcon: Int? = null, firstMuted: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center, modifier = Modifier.fillMaxWidth()) {
        Box(Modifier.weight(1f, fill = false)) { SetupLink(first.first, first.second, muted = firstMuted, icon = firstIcon) }
        if (second != null) {
            Box(Modifier.padding(horizontal = 2.dp).size(4.dp).clip(CircleShape).background(Omb.colors.textSecondary.copy(alpha = 0.4f)))
            Box(Modifier.weight(1f, fill = false)) { SetupLink(second.first, second.second, muted = true) }
        }
    }
}

/** The small centred line under a main button. */
@Composable
internal fun SetupCaption(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = Omb.text.meta.copy(fontWeight = FontWeight.SemiBold),
        color = Omb.colors.textSecondary,
        textAlign = TextAlign.Center,
        modifier = modifier.fillMaxWidth().padding(top = 8.dp),
    )
}

/** A centred chip in the top bar: the band and its key tail, or the band and its tier. */
@Composable
internal fun BandChip(name: String, keyTail: String?) {
    val c = Omb.colors
    val text = if (keyTail != null) stringResource(R.string.setup_band_chip, name, keyTail) else name
    Text(
        text,
        style = Omb.text.meta,
        color = c.textSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.clip(CircleShape).background(c.surfaceContainer).padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

/**
 * A state that stands in for a list or a button (no permission, Bluetooth off, nothing paired):
 * an icon disc, a line of text and an optional action.
 */
@Composable
internal fun SetupNotice(
    @DrawableRes icon: Int,
    text: String,
    action: String? = null,
    onAction: () -> Unit = {},
    tone: PillTone = PillTone.SUN,
) {
    val c = Omb.colors
    val (container, content) = when (tone) {
        PillTone.SUN -> c.sunContainer to c.onSunContainer
        PillTone.ROSE -> c.roseContainer to c.onRoseContainer
        PillTone.MINT -> c.mintContainer to c.onMintContainer
        PillTone.NEUTRAL -> c.primaryContainer to c.onPrimaryContainer
    }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(c.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).clip(CircleShape).background(container), contentAlignment = Alignment.Center) {
                Icon(painterResource(icon), null, Modifier.size(20.dp), tint = content)
            }
            Text(text, style = Omb.text.rowSub.copy(lineHeight = 1.38.em), color = c.text, modifier = Modifier.weight(1f))
        }
        if (action != null) {
            PillButton(action, onAction, Modifier.fillMaxWidth().heightIn(min = 44.dp))
        }
    }
}

/** Space between blocks on a setup screen. */
@Composable
internal fun Gap(height: Dp) = Spacer(Modifier.height(height))
