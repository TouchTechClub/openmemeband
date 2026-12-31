package club.touchtech.openmemeband.ui.trends

import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.health.ActivitySyncer
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.chartCard
import club.touchtech.openmemeband.ui.components.dimmedUnless
import club.touchtech.openmemeband.ui.components.formatClockTime
import club.touchtech.openmemeband.ui.theme.Omb
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay

/** The UI locale, read so Compose recomposes when it changes. */
@Composable
@ReadOnlyComposable
internal fun uiLocale(): Locale = LocalConfiguration.current.locales[0]

@Composable
internal fun bandConnected(): Boolean {
    val link by LocalContext.current.bandManager.link.collectAsStateWithLifecycle()
    return link is LinkState.Connected
}

/** "7h 24m" / "28m", as the designs write durations. */
@Composable
internal fun hm(minutes: Int): String =
    if (minutes >= 60) stringResource(R.string.trends_dur_hm, minutes / 60, minutes % 60) else stringResource(R.string.trends_dur_m, minutes)

/** "1 h 12 min" / "36 min", for sentences. */
@Composable
internal fun span(minutes: Int): String =
    if (minutes >= 60) stringResource(R.string.trends_span_hmin, minutes / 60, minutes % 60) else stringResource(R.string.trends_span_min, minutes)

@Composable
internal fun clock(seconds: Long): String = formatClockTime(seconds)

@Composable
internal fun formatLocalTime(time: LocalTime): String = formatClockTime(time)

/** "Synced 4 min ago" (or lower-case, to follow another phrase); ticks every minute. */
@Composable
internal fun syncText(status: ActivitySyncer.Status, lower: Boolean): String {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000)
            now = System.currentTimeMillis()
        }
    }
    val last = status.lastSyncMillis
    return when {
        status.running -> stringResource(if (lower) R.string.trends_syncing_lower else R.string.trends_syncing)
        last == null -> stringResource(if (lower) R.string.trends_never_synced_lower else R.string.trends_never_synced)
        else -> {
            val ago = DateUtils.getRelativeTimeSpanString(last, maxOf(now, last), DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString()
            stringResource(if (lower) R.string.trends_synced_lower else R.string.trends_synced, ago)
        }
    }
}

/** A tile's title: 18 dp icon and a 15/800 label. */
@Composable
internal fun TileTitle(@DrawableRes icon: Int, label: String, iconTint: Color, labelColor: Color = iconTint) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(painterResource(icon), null, Modifier.size(18.dp), tint = iconTint)
        Text(label, style = Omb.text.tileLabel, color = labelColor)
    }
}

/** One tile of a grid; [chart] lifts it while its chart is being read. */
@Composable
internal fun Tile(color: Color, shape: Shape, modifier: Modifier, end: Boolean = false, chart: Boolean = false, onClick: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxHeight().then(if (chart) Modifier.chartCard(shape) else Modifier).clip(shape).background(color).clickable(role = Role.Button, onClick = onClick).padding(16.dp),
        horizontalAlignment = if (end) Alignment.End else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

/** The tiles' figure: Bricolage 28. */
internal val tileFigure get() = Omb.text.figureL.copy(fontSize = 28.sp, letterSpacing = (-0.7).sp)

/**
 * A row of bottom-aligned bars, one per day. A day without data gets a faint stub. When [barWidth]
 * is set the bars have that width (SpO₂ dots), otherwise they share the row.
 *
 * With [tip] the bars can be touched: a tap, or a hold and slide, picks a day and shows what [tip]
 * says about it. [tapToPick] false keeps plain taps for the tile the chart sits on.
 */
@Composable
internal fun DayBars(
    values: List<Int?>,
    height: Dp,
    gap: Dp,
    corner: Dp,
    scale: (Int) -> Float,
    color: (Int) -> Color,
    stub: Color,
    modifier: Modifier = Modifier,
    barWidth: Dp? = null,
    tapToPick: Boolean = true,
    tip: (@Composable (Int) -> String?)? = null,
) {
    val width = if (barWidth == null) Modifier.fillMaxWidth() else Modifier
    val bars: @Composable (Modifier, Int?) -> Unit = { rowModifier, picked ->
        Row(rowModifier.height(height).then(width), horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.Bottom) {
            values.forEachIndexed { i, v ->
                val h = if (v == null) 4.dp else (height * scale(v).coerceIn(0.08f, 1f))
                val shape = RoundedCornerShape(corner)
                val w = if (barWidth != null) Modifier.width(barWidth) else Modifier.weight(1f)
                Box(w.height(h).clip(shape).background(if (v == null) stub else color(v).dimmedUnless(i == picked, picked != null)))
            }
        }
    }
    if (tip == null) {
        bars(modifier, null)
    } else {
        // Nothing to read on any day: no hold either (it would dim the app over an empty chart).
        ChartScrub(slots = if (values.all { it == null }) 0 else values.size, tip = tip, modifier = modifier.then(width), tapToPick = tapToPick, mirrorInRtl = true) { picked -> bars(Modifier, picked) }
    }
}

/** "Wed · 8,412" (a week) or "3 Dec · 8,412" (a month): what a touched day of a trends chart says. */
@Composable
internal fun dayTip(t: Trends, index: Int, value: String?): String? {
    val day = t.days.getOrNull(index) ?: return null
    if (value == null) return null
    val locale = uiLocale()
    val name = if (t.range == TrendRange.WEEK) {
        day.date.dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, locale)
    } else {
        DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "dMMM"), locale).format(day.date)
    }
    return stringResource(R.string.today_sub, name, value)
}

/** A 40 dp round arrow button (previous / next period or night). */
@Composable
internal fun RoundNav(@DrawableRes icon: Int, description: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(Omb.colors.surfaceContainer)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = description, onClick = onClick)
            .alpha(if (enabled) 1f else 0.38f),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), description, Modifier.size(22.dp), tint = Omb.colors.text)
    }
}
