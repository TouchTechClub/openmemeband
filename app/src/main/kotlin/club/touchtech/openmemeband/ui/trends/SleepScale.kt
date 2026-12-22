package club.touchtech.openmemeband.ui.trends

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import club.touchtech.openmemeband.ui.theme.Omb
import kotlin.math.roundToInt

// The parts of the sleep screen's scales: HRV over a night, bedtimes and wake-ups over a week or month.

/** A rounded stretch of the scale from [start] to [end] (0..1), centred on its height. */
internal fun DrawScope.scaleBar(start: Float, end: Float, thickness: Dp, corner: Dp, color: Color) {
    val h = thickness.toPx()
    val w = maxOf(size.width * (end - start), h)
    val x = (size.width * start).coerceAtMost(size.width - w)
    drawRoundRect(color, Offset(x, (size.height - h) / 2), Size(w, h), CornerRadius(corner.toPx()))
}

/** The upright marker [at] 0..1, cut out of what is behind it by a [halo] in the card's colour. */
internal fun DrawScope.scaleMarker(at: Float, color: Color, halo: Color) {
    val w = 5.dp.toPx()
    val gap = 3.dp.toPx()
    val x = (size.width * at - w / 2).coerceIn(0f, size.width - w)
    drawRect(halo, Offset(x - gap, 0f), Size(w + 2 * gap, size.height))
    drawRoundRect(color, Offset(x, 0f), Size(w, size.height), CornerRadius(w / 2))
}

/** The thin line between two parts of a card. */
@Composable
internal fun CardDivider() {
    Box(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 12.dp).height(1.dp).background(Omb.colors.textSecondary.copy(alpha = 0.2f)))
}

/** A label under the scale: [at] is what it names, 0..1, and [anchor] the part of the label that sits there. */
internal class ScaleKey(val at: Float, val anchor: Float, val figure: String, val label: String)

/** Each key under what it names, moved only as far as needed to stay on the card and off the others. */
@Composable
internal fun ScaleKeys(keys: List<ScaleKey>) {
    val c = Omb.colors
    Layout(
        modifier = Modifier.fillMaxWidth().padding(top = 5.dp),
        content = {
            keys.forEach {
                Column(Modifier.semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(it.figure, style = Omb.text.figureS.copy(fontSize = 16.sp), color = c.text, maxLines = 1, softWrap = false)
                    Text(it.label, style = Omb.text.meta, color = c.textSecondary, maxLines = 1, softWrap = false)
                }
            }
        },
    ) { measurables, constraints ->
        val placeables = measurables.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
        val width = constraints.maxWidth
        val gap = 10.dp.roundToPx()
        val rowHeight = placeables.maxOfOrNull { it.height } ?: 0
        val fits = placeables.sumOf { it.width } + gap * (placeables.size - 1) <= width
        val xs = IntArray(placeables.size) { i ->
            val w = placeables[i].width
            (keys[i].at * width - w * keys[i].anchor).roundToInt().coerceIn(0, (width - w).coerceAtLeast(0))
        }
        if (fits) {
            for (i in 1 until xs.size) xs[i] = maxOf(xs[i], xs[i - 1] + placeables[i - 1].width + gap)
            var right = width
            for (i in xs.indices.reversed()) {
                xs[i] = minOf(xs[i], right - placeables[i].width)
                right = xs[i] - gap
            }
        }
        // With very large text they no longer fit side by side, so each gets its own line.
        layout(width, if (fits) rowHeight else placeables.sumOf { it.height }) {
            var y = 0
            placeables.forEachIndexed { i, p ->
                p.place(xs[i], y)
                if (!fits) y += p.height
            }
        }
    }
}
