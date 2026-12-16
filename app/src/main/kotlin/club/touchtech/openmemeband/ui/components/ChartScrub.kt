package club.touchtech.openmemeband.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.ui.theme.Omb
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/** How long a picked value stays up after the finger lifts. */
private const val PICK_SHOWN_MS = 4_000L

/**
 * Makes a chart readable by touch. Tap it, or press and hold and then slide, and the nearest of
 * its [slots] (bars, points, stages) is picked: a bubble above the chart says what [tip] gives for
 * that slot, and [content] gets the picked index to highlight it. Slots [tip] has nothing to say
 * about (null) can't be picked. The pick clears itself a few seconds after the last touch.
 *
 * Only tap and hold-then-slide are used, so a pager or list around the chart still scrolls.
 * [tapToPick] false leaves plain taps to whatever is underneath: for charts on a tile that opens a
 * screen. A tap on the slot already picked calls [onOpen], when there is one.
 *
 * [center] is where a slot sits across the chart, 0..1 (evenly spread by default); [slotAt] turns
 * a touch position, 0..1, into a slot (the nearest [center] by default). [guide] draws a vertical
 * line through the picked slot, for line charts.
 */
@Composable
fun ChartScrub(
    slots: Int,
    tip: @Composable (Int) -> String?,
    modifier: Modifier = Modifier,
    center: (Int) -> Float = { (it + 0.5f) / slots },
    slotAt: ((Float) -> Int)? = null,
    tapToPick: Boolean = true,
    guide: Color? = null,
    onOpen: ((Int) -> Unit)? = null,
    content: @Composable (picked: Int?) -> Unit,
) {
    var picked by remember(slots) { mutableStateOf<Int?>(null) }
    var touches by remember { mutableIntStateOf(0) }
    var holding by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    val centerNow by rememberUpdatedState(center)
    val slotAtNow by rememberUpdatedState(slotAt)
    val openNow by rememberUpdatedState(onOpen)

    val asked = picked?.takeIf { it in 0 until slots }
    val text = asked?.let { tip(it) }
    // The slot on show; none while there's nothing to say about the one touched.
    val shown = asked.takeIf { text != null }
    LaunchedEffect(asked, text) { if (asked != null && text == null && !holding) picked = null }
    LaunchedEffect(picked, touches, holding) {
        if (picked != null && !holding) {
            delay(PICK_SHOWN_MS)
            picked = null
        }
    }

    Box(
        modifier
            .pointerInput(slots, tapToPick) {
                if (slots <= 0) return@pointerInput
                fun slot(x: Float): Int {
                    val f = (x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    slotAtNow?.let { return it(f).coerceIn(0, slots - 1) }
                    return (0 until slots).minByOrNull { abs(centerNow(it) - f) } ?: 0
                }
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val held = awaitLongPressOrCancellation(down.id)
                    if (held != null) {
                        holding = true
                        picked = slot(held.position.x)
                        touches++
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        drag(held.id) { change ->
                            change.consume()
                            val i = slot(change.position.x)
                            if (i != picked) {
                                picked = i
                                haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
                            }
                        }
                        // The lift ends the hold; nothing underneath should take it for a tap.
                        currentEvent.changes.forEach { if (it.changedToUp()) it.consume() }
                        holding = false
                        touches++
                    } else if (tapToPick) {
                        // A plain tap: the finger went up again without anything else claiming it.
                        val up = currentEvent.changes.firstOrNull { it.id == down.id }
                        if (up != null && currentEvent.changes.all { it.changedToUp() }) {
                            up.consume()
                            val i = slot(up.position.x)
                            val open = openNow
                            touches++
                            when {
                                picked != i -> picked = i
                                open != null -> open(i)
                                else -> picked = null
                            }
                        }
                    }
                }
            }
            .then(
                if (guide != null && shown != null) {
                    Modifier.drawWithContent {
                        drawContent()
                        val x = size.width * centerNow(shown).coerceIn(0f, 1f)
                        drawLine(guide, Offset(x, 0f), Offset(x, size.height), 1.5.dp.toPx())
                    }
                } else {
                    Modifier
                },
            ),
    ) {
        content(shown)
        if (shown != null && text != null) {
            val at = center(shown).coerceIn(0f, 1f)
            // Sits just above the chart, centred on the slot and kept inside the chart's width.
            Box(
                Modifier.matchParentSize().layout { measurable, constraints ->
                    val bubble = measurable.measure(Constraints())
                    val x = (constraints.maxWidth * at - bubble.width / 2f).roundToInt()
                        .coerceIn(0, (constraints.maxWidth - bubble.width).coerceAtLeast(0))
                    layout(constraints.maxWidth, constraints.maxHeight) { bubble.place(x, -bubble.height - 6.dp.roundToPx()) }
                },
            ) {
                Text(
                    text,
                    style = Omb.text.meta.copy(fontWeight = FontWeight.ExtraBold),
                    color = Omb.colors.surface,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(Omb.colors.text)
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
    }
}

/** The colour of a bar while another one is picked. */
fun Color.dimmedUnless(mine: Boolean, anyPicked: Boolean): Color = if (anyPicked && !mine) copy(alpha = alpha * 0.4f) else this
