package club.touchtech.openmemeband.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.theme.Omb

// ------------------------------------------------------------------ Shapes

/** Rounded corners, one radius each, as the designs' asymmetric tiles use (e.g. 32/32/64/32). */
fun corners(topStart: Dp, topEnd: Dp, bottomEnd: Dp, bottomStart: Dp): Shape =
    RoundedCornerShape(topStart = topStart, topEnd = topEnd, bottomEnd = bottomEnd, bottomStart = bottomStart)

object OmbShapes {
    /** Big hero cards (goal card, live workout): 36. */
    val hero = RoundedCornerShape(36.dp)

    /** Health tiles: 32. */
    val tile = RoundedCornerShape(32.dp)

    /** Grouped list sections and state cards: 28. */
    val group = RoundedCornerShape(28.dp)

    /** Banners: 24. */
    val banner = RoundedCornerShape(24.dp)

    /** Inner state rows: 20. */
    val inner = RoundedCornerShape(20.dp)

    /** Snackbars and square icon buttons: 16. */
    val small = RoundedCornerShape(16.dp)

    /** Bottom sheets: 32 on top. */
    val sheet = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)
}

// ------------------------------------------------------------------ Screens

/**
 * A tab root (Today, Trends, Workouts, Band): a lazy column under the status bar, with the
 * designs' 16 dp side gutter. The tab's own header is the first item.
 */
@Composable
fun TabScreen(content: LazyListScope.() -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().background(Omb.colors.surface).windowInsetsPadding(WindowInsets.statusBars),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

/** The header of a tab root: big title, optional sync line, optional trailing control. */
@Composable
fun TabHeader(title: String, subtitle: String? = null, trailing: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = Omb.text.screenTitle, color = Omb.colors.text, modifier = Modifier.semantics { heading() })
            if (subtitle != null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(painterResource(R.drawable.ic_sync), null, Modifier.size(14.dp), tint = Omb.colors.textSecondary)
                    Text(subtitle, style = Omb.text.rowSub, color = Omb.colors.textSecondary)
                }
            }
        }
        trailing()
    }
}

/** A 64 dp top bar with a back arrow, title (and optional subtitle) and trailing actions. */
@Composable
fun OmbTopBar(title: String, onBack: () -> Unit, subtitle: String? = null, actions: @Composable RowScope.() -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.nav_back), tint = Omb.colors.text)
        }
        Column(Modifier.weight(1f).padding(start = 4.dp)) {
            Text(title, style = Omb.text.barTitle, color = Omb.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
            if (subtitle != null) Text(subtitle, style = Omb.text.rowSub, color = Omb.colors.textSecondary)
        }
        actions()
        Spacer(Modifier.width(8.dp))
    }
}

/** A pushed screen (no bottom bar): top bar with back, then a lazy column with the 16 dp gutter. */
@Composable
fun PushedScreen(
    title: String,
    onBack: () -> Unit,
    subtitle: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
    state: LazyListState = rememberLazyListState(),
    content: LazyListScope.() -> Unit,
) {
    Column(Modifier.fillMaxSize().background(Omb.colors.surface).windowInsetsPadding(WindowInsets.statusBars)) {
        OmbTopBar(title, onBack, subtitle, actions)
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = state,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = {
                content()
                item { Spacer(Modifier.windowInsetsPadding(WindowInsets.navigationBars)) }
            },
        )
    }
}

// ------------------------------------------------------------------ Grouped lists

/** A section eyebrow above a group ("WHEN TO BUZZ"). */
@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(),
        style = Omb.text.eyebrow,
        color = Omb.colors.primary,
        modifier = modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp).semantics { heading() },
    )
}

class RowGroupScope internal constructor() {
    internal val rows = mutableListOf<@Composable () -> Unit>()

    /** Adds one row; rows are separated by a hairline in the surface colour. */
    fun row(content: @Composable () -> Unit) {
        rows += content
    }
}

/** A rounded group of rows on [container] colour (the designs' "Section Group"). */
@Composable
fun RowGroup(
    modifier: Modifier = Modifier,
    container: Color = Omb.colors.surfaceContainer,
    divider: Color = Omb.colors.surface,
    shape: Shape = OmbShapes.group,
    build: RowGroupScope.() -> Unit,
) {
    val scope = RowGroupScope().apply(build)
    Column(modifier.fillMaxWidth().clip(shape).background(container)) {
        scope.rows.forEachIndexed { i, row ->
            if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(divider))
            row()
        }
    }
}

/**
 * One list row: optional leading (icon tile or avatar), title and subtitle, trailing slot.
 * Min height 68, padding 16/12 as in the designs.
 */
@Composable
fun ListRow(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 68.dp)
            .then(if (onClick != null) Modifier.clickable(enabled = enabled, onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        leading?.invoke()
        Column(Modifier.weight(1f)) {
            val alpha = if (enabled) 1f else 0.5f
            Text(title, style = Omb.text.rowTitle, color = Omb.colors.text.copy(alpha = alpha))
            if (!subtitle.isNullOrEmpty()) Text(subtitle, style = Omb.text.rowSub, color = Omb.colors.textSecondary.copy(alpha = alpha))
        }
        trailing?.invoke(this)
    }
}

/** A row that opens another screen: chevron on the right. */
@Composable
fun NavRow(
    title: String,
    subtitle: String? = null,
    @DrawableRes icon: Int? = null,
    iconContainer: Color = Omb.colors.primaryContainer,
    iconContent: Color = Omb.colors.onPrimaryContainer,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    ListRow(
        title = title,
        subtitle = subtitle,
        enabled = enabled,
        onClick = onClick,
        leading = icon?.let { { IconTile(it, container = iconContainer, content = iconContent) } },
        trailing = { Icon(painterResource(R.drawable.ic_chevron_right), null, tint = Omb.colors.textSecondary) },
    )
}

/** A row with a switch; tapping anywhere toggles it. */
@Composable
fun SwitchListRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    enabled: Boolean = true,
    @DrawableRes icon: Int? = null,
    iconContainer: Color = Omb.colors.primaryContainer,
    iconContent: Color = Omb.colors.onPrimaryContainer,
    onChange: (Boolean) -> Unit,
) {
    ListRow(
        title = title,
        subtitle = subtitle,
        enabled = enabled,
        onClick = { onChange(!checked) },
        leading = icon?.let { { IconTile(it, container = iconContainer, content = iconContent) } },
        trailing = { OmbSwitch(checked, onChange, enabled) },
    )
}

/** The 40 dp rounded icon square that leads list rows (primary container). */
@Composable
fun IconTile(@DrawableRes icon: Int, container: Color = Omb.colors.primaryContainer, content: Color = Omb.colors.onPrimaryContainer, size: Dp = 40.dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(12.dp)).background(container), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), null, Modifier.size(size * 0.55f), tint = content)
    }
}

/** The designs' 52×32 switch: filled primary when on, outlined when off. A null [onChange] leaves the tapping to its row. */
@Composable
fun OmbSwitch(checked: Boolean, onChange: ((Boolean) -> Unit)?, enabled: Boolean = true, modifier: Modifier = Modifier) {
    val c = Omb.colors
    Switch(
        checked = checked,
        onCheckedChange = onChange,
        modifier = modifier,
        enabled = enabled,
        colors = SwitchDefaults.colors(
            checkedThumbColor = c.onPrimary,
            checkedTrackColor = c.primary,
            checkedBorderColor = c.primary,
            uncheckedThumbColor = c.textSecondary,
            uncheckedTrackColor = Color.Transparent,
            uncheckedBorderColor = c.textSecondary,
        ),
    )
}

// ------------------------------------------------------------------ Buttons and chips

enum class PillStyle { FILLED, TONAL, OUTLINED, TEXT }

/**
 * The designs' pill buttons (36 dp small, 52 dp large). [container]/[content] override the
 * colours, e.g. on-sun-container on a sun banner.
 */
@Composable
fun PillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: PillStyle = PillStyle.FILLED,
    large: Boolean = false,
    enabled: Boolean = true,
    @DrawableRes icon: Int? = null,
    container: Color? = null,
    content: Color? = null,
) {
    val c = Omb.colors
    val bg = when (style) {
        PillStyle.FILLED -> container ?: c.primary
        PillStyle.TONAL -> container ?: c.surface
        PillStyle.OUTLINED, PillStyle.TEXT -> Color.Transparent
    }
    val fg = content ?: when (style) {
        PillStyle.FILLED -> c.onPrimary
        PillStyle.TONAL -> c.text
        PillStyle.OUTLINED -> c.text
        PillStyle.TEXT -> c.primary
    }
    Row(
        modifier
            .heightIn(min = if (large) 52.dp else 36.dp)
            .clip(CircleShape)
            .background(bg.copy(alpha = if (enabled) bg.alpha else bg.alpha * 0.4f))
            .then(if (style == PillStyle.OUTLINED) Modifier.border(BorderStroke(1.5.dp, fg), CircleShape) else Modifier)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = if (large) 24.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        val tint = fg.copy(alpha = if (enabled) 1f else 0.5f)
        if (icon != null) Icon(painterResource(icon), null, Modifier.size(18.dp), tint = tint)
        Text(text, style = if (large) Omb.text.button else Omb.text.chip, color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A small rounded chip with an optional leading icon (distance "6.1 km", "Deep 1h 31m"). */
@Composable
fun InfoChip(text: String, @DrawableRes icon: Int? = null, container: Color = Omb.colors.surface, content: Color = Omb.colors.text, modifier: Modifier = Modifier) {
    Row(
        modifier.height(32.dp).clip(CircleShape).background(container).padding(start = if (icon != null) 10.dp else 12.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (icon != null) Icon(painterResource(icon), null, Modifier.size(16.dp), tint = content)
        Text(text, style = Omb.text.rowSub.copy(fontWeight = Omb.text.chip.fontWeight), color = content)
    }
}

/** A two-or-three-way segmented choice in a pill track (Week / Month, Light / Dark / System). */
@Composable
fun <T> Segmented(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.clip(CircleShape).background(Omb.colors.surfaceContainer).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        options.forEach { (value, label) ->
            val on = value == selected
            Box(
                Modifier
                    .clip(CircleShape)
                    .background(if (on) Omb.colors.primary else Color.Transparent)
                    .clickable(role = Role.Tab) { onSelect(value) }
                    .padding(horizontal = 18.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, style = Omb.text.chip, color = if (on) Omb.colors.onPrimary else Omb.colors.textSecondary)
            }
        }
    }
}

// ------------------------------------------------------------------ Status pieces

/** What the indicator disc of a banner or state row shows. */
enum class Indicator { SPINNER, DOT, DIAMOND, COUNTDOWN, DASHED }

/** Material 3 Expressive morphing loader used consistently across the app. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun OmbLoader(modifier: Modifier = Modifier, size: Dp = 48.dp, color: Color = Omb.colors.primary) {
    LoadingIndicator(modifier.size(size), color = color)
}

/** The 44 dp (banner) / 40 dp (state row) disc with its mark. */
@Composable
fun IndicatorDisc(kind: Indicator, mark: Color, disc: Color, size: Dp = 44.dp, count: String? = null) {
    Box(Modifier.size(size).clip(CircleShape).background(disc), contentAlignment = Alignment.Center) {
        when (kind) {
            Indicator.SPINNER -> OmbLoader(size = size * 0.65f, color = mark)
            Indicator.DOT -> Box(Modifier.size(14.dp).clip(CircleShape).background(mark))
            Indicator.DIAMOND -> Box(Modifier.size(14.dp).rotate(45f).clip(RoundedCornerShape(3.dp)).background(mark))
            Indicator.COUNTDOWN -> {
                Canvas(Modifier.size(size - 8.dp)) {
                    drawCircle(mark, style = Stroke(width = 2.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 5f))))
                }
                if (count != null) Text(count, style = Omb.text.figureS.copy(fontSize = Omb.text.rowSub.fontSize), color = mark)
            }
            Indicator.DASHED -> {
                Canvas(Modifier.size(size)) {
                    drawCircle(mark, radius = this.size.minDimension / 2 - 1.dp.toPx(), style = Stroke(width = 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 5f))))
                }
                Box(Modifier.width(14.dp).height(2.dp).clip(CircleShape).background(mark))
            }
        }
    }
}

/** The colour family a banner or state uses. */
enum class Tone { INFO, WARN, ERROR }

@Composable
private fun Tone.colors(): Pair<Color, Color> = when (this) {
    Tone.INFO -> Omb.colors.primaryContainer to Omb.colors.onPrimaryContainer
    Tone.WARN -> Omb.colors.sunContainer to Omb.colors.onSunContainer
    Tone.ERROR -> Omb.colors.roseContainer to Omb.colors.onRoseContainer
}

/**
 * A status banner (connection states): disc, title and sub, one action. INFO banners have an
 * outlined action unless [actionFilled]; WARN and ERROR banners a filled one in the on-colour.
 */
@Composable
fun StatusBanner(
    tone: Tone,
    indicator: Indicator,
    title: String,
    subtitle: String?,
    action: String?,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
    actionFilled: Boolean = tone != Tone.INFO,
    count: String? = null,
    onClick: (() -> Unit)? = null,
) {
    val (bg, fg) = tone.colors()
    val mark = if (tone == Tone.INFO) Omb.colors.primary else fg
    Row(
        modifier
            .fillMaxWidth()
            .clip(OmbShapes.banner)
            .background(bg)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        IndicatorDisc(indicator, mark = if (indicator == Indicator.COUNTDOWN) Omb.colors.primary else mark, disc = Omb.colors.surface, count = count)
        Column(Modifier.weight(1f)) {
            Text(title, style = Omb.text.tileLabel, color = fg)
            if (subtitle != null) Text(subtitle, style = Omb.text.rowSub, color = fg)
        }
        if (action != null) {
            when {
                tone == Tone.INFO && actionFilled -> PillButton(action, onAction)
                tone == Tone.INFO -> PillButton(action, onAction, style = PillStyle.OUTLINED, content = fg)
                else -> PillButton(action, onAction, container = fg, content = bg)
            }
        }
    }
}

/** The state of a card whose content lives on the band. */
enum class BandState { CONNECT_FIRST, LOADING, NOT_OFFERED, DIDNT_ANSWER }

/** The inner state row of a band-backed card: "Connect to change this", "Reading from the band…", … */
@Composable
fun BandStateRow(state: BandState, title: String, subtitle: String?, action: String?, onAction: () -> Unit) {
    val c = Omb.colors
    Row(
        Modifier.fillMaxWidth().clip(OmbShapes.inner).background(c.surface).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when (state) {
            BandState.CONNECT_FIRST -> IndicatorDisc(Indicator.DOT, c.onSunContainer, c.sunContainer, 40.dp)
            BandState.LOADING -> IndicatorDisc(Indicator.SPINNER, c.primary, c.primaryContainer, 40.dp)
            BandState.NOT_OFFERED -> IndicatorDisc(Indicator.DASHED, c.textSecondary, Color.Transparent, 40.dp)
            BandState.DIDNT_ANSWER -> IndicatorDisc(Indicator.DIAMOND, c.onRoseContainer, c.roseContainer, 40.dp)
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = Omb.text.chip, color = c.text)
            if (subtitle != null) Text(subtitle, style = Omb.text.rowSub, color = c.textSecondary)
        }
        if (action != null) {
            when (state) {
                BandState.CONNECT_FIRST -> PillButton(action, onAction)
                BandState.DIDNT_ANSWER -> PillButton(action, onAction, container = c.onRoseContainer, content = c.roseContainer)
                else -> PillButton(action, onAction, style = PillStyle.TEXT)
            }
        }
    }
}

/** A card for a band-backed setting: title, "Stored on band" note, then content or a state row. */
@Composable
fun BandCard(title: String, modifier: Modifier = Modifier, where: String? = stringResource(R.string.stored_on_band), content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().clip(OmbShapes.group).background(Omb.colors.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = Omb.text.cardTitle, color = Omb.colors.text, modifier = Modifier.weight(1f))
            if (where != null) Text(where, style = Omb.text.meta, color = Omb.colors.textSecondary)
        }
        content()
    }
}

/** Plain secondary text, e.g. a footnote under a group. */
@Composable
fun Footnote(text: String, modifier: Modifier = Modifier) {
    Text(text, style = Omb.text.meta.copy(fontWeight = Omb.text.rowSub.fontWeight), color = Omb.colors.textSecondary, modifier = modifier.padding(horizontal = 4.dp))
}

/** A small icon with a line of secondary text beside it. */
@Composable
fun IconNote(@DrawableRes icon: Int, text: String, modifier: Modifier = Modifier, iconSize: Dp = 16.dp) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(painterResource(icon), null, Modifier.size(iconSize), tint = Omb.colors.textSecondary)
        Text(text, style = Omb.text.meta.copy(fontWeight = Omb.text.rowSub.fontWeight), color = Omb.colors.textSecondary)
    }
}
