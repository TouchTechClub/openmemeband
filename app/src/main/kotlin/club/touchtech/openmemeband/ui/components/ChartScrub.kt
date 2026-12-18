package club.touchtech.openmemeband.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import club.touchtech.openmemeband.R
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
 * Only tap and hold-then-slide are used, so a pager or list around the chart still scrolls. While
 * the chart is held it has the touch to itself (nothing around it scrolls or swipes) and its card
 * comes forward over the dimmed app; see [chartCard] and [ChartBackdrop].
 * [tapToPick] false leaves plain taps to whatever is underneath: for charts on a tile that opens a
 * screen. A tap on the slot already picked, or on its bubble, calls [onOpen], when there is one.
 *
 * [center] is where a slot sits across the chart, 0..1 (evenly spread by default); [slotAt] turns
 * a touch position, 0..1, into a slot (the nearest [center] by default). Both count from the left,
 * as a drawn chart does; [mirrorInRtl] is for charts laid out as a row, whose first slot is on the
 * right in a right-to-left layout. [guide] draws a vertical line through the picked slot, for line
 * charts.
 *
 * With TalkBack or a keyboard the chart offers "next value" and "previous value" actions, which
 * step through the slots [tip] has something to say about; the picked one is read out as the
 * chart's state, and "open" calls [onOpen] on it.
 */
@Composable
fun ChartScrub(
    slots: Int,
    tip: @Composable (Int) -> String?,
    modifier: Modifier = Modifier,
    center: (Int) -> Float = { (it + 0.5f) / slots },
    slotAt: ((Float) -> Int)? = null,
    tapToPick: Boolean = true,
    mirrorInRtl: Boolean = false,
    guide: Color? = null,
    onOpen: ((Int) -> Unit)? = null,
    content: @Composable (picked: Int?) -> Unit,
) {
    var picked by remember(slots) { mutableStateOf<Int?>(null) }
    var touches by remember { mutableIntStateOf(0) }
    var holding by remember { mutableStateOf(false) }
    // Which way an accessibility action is stepping past slots with nothing to say (0 for a touch).
    var stepping by remember(slots) { mutableIntStateOf(0) }
    // The last slot shown, so stepping carries on from it after the pick has cleared itself.
    var lastShown by remember(slots) { mutableStateOf<Int?>(null) }
    val haptics = LocalHapticFeedback.current
    val focus = LocalChartFocus.current
    val layer = LocalChartLayer.current
    val me = remember { Any() }
    // Where the chart and its bubble are on screen, for the backdrop to leave them lit.
    val chartAt = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val bubbleAt = remember { arrayOfNulls<LayoutCoordinates>(1) }
    DisposableEffect(focus) { onDispose { focus?.release(me) } }
    val centerNow by rememberUpdatedState(center)
    val slotAtNow by rememberUpdatedState(slotAt)
    val mirrored by rememberUpdatedState(mirrorInRtl && LocalLayoutDirection.current == LayoutDirection.Rtl)

    // Where a slot is across the chart as it is on screen, 0 at the left.
    fun onScreen(slot: Int) = centerNow(slot).coerceIn(0f, 1f).let { if (mirrored) 1f - it else it }
    val openNow by rememberUpdatedState(onOpen)

    val asked = picked?.takeIf { it in 0 until slots }
    val text = asked?.let { tip(it) }
    // The slot on show; none while there's nothing to say about the one touched.
    val shown = asked.takeIf { text != null }
    LaunchedEffect(asked, text, holding) {
        when {
            asked == null || holding -> Unit
            text != null -> {
                stepping = 0
                lastShown = asked
            }
            // Stepping by accessibility action: go on to the next slot that has something to say.
            stepping != 0 -> picked = (asked + stepping).takeIf { it in 0 until slots }.also { if (it == null) stepping = 0 }
            else -> picked = null
        }
    }
    fun step(by: Int) {
        if (slots <= 0) return
        val from = picked ?: lastShown
        val next = if (from == null) (if (by > 0) 0 else slots - 1) else from + by
        if (next !in 0 until slots) return
        stepping = by
        touches++
        picked = next
    }
    val nextLabel = stringResource(R.string.chart_next_value)
    val previousLabel = stringResource(R.string.chart_previous_value)
    val openLabel = stringResource(R.string.chart_open_value)
    LaunchedEffect(picked, touches, holding) {
        if (picked != null && !holding) {
            delay(PICK_SHOWN_MS)
            picked = null
        }
    }

    // Held with nothing to say about the slot: no bubble for the backdrop to keep lit.
    SideEffect { if (text == null) focus?.bubble(me, null) }

    Box(
        modifier
            .semantics {
                if (slots > 0) {
                    customActions = listOfNotNull(
                        CustomAccessibilityAction(nextLabel) { step(1); true },
                        CustomAccessibilityAction(previousLabel) { step(-1); true },
                        if (onOpen != null && shown != null) CustomAccessibilityAction(openLabel) { openNow?.invoke(shown); true } else null,
                    )
                }
                if (text != null) stateDescription = text
            }
            .onGloballyPositioned {
                chartAt[0] = it
                focus?.chart(me, it.boundsInRoot())
            }
            .pointerInput(slots, tapToPick) {
                if (slots <= 0) return@pointerInput
                fun slot(x: Float): Int {
                    val f = (x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f).let { if (mirrored) 1f - it else it }
                    slotAtNow?.let { return it(f).coerceIn(0, slots - 1) }
                    return (0 until slots).minByOrNull { abs(centerNow(it) - f) } ?: 0
                }
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val held = awaitLongPressOrCancellation(down.id)
                    if (held != null) {
                        try {
                            holding = true
                            picked = slot(held.position.x)
                            touches++
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            chartAt[0]?.takeIf { it.isAttached }?.let { chart ->
                                focus?.hold(me, layer, chart.boundsInRoot(), bubbleAt[0]?.takeIf { it.isAttached }?.boundsInRoot())
                            }
                            // Every move is taken here, so the pager and the list around the chart stay put.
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
                        } finally {
                            holding = false
                            touches++
                            focus?.release(me)
                        }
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
                        val x = size.width * onScreen(shown)
                        drawLine(guide, Offset(x, 0f), Offset(x, size.height), 1.5.dp.toPx())
                    }
                } else {
                    Modifier
                },
            ),
    ) {
        content(shown)
        if (shown != null && text != null) {
            val at = onScreen(shown)
            // Sits just above the chart, centred on the slot and kept inside the chart's width.
            Box(
                Modifier.matchParentSize().layout { measurable, constraints ->
                    // No wider than the chart: a longer text is cut short rather than cut off by the card.
                    val bubble = measurable.measure(Constraints(maxWidth = constraints.maxWidth))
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
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        // Before the padding, so it is the whole pill that is measured.
                        .onGloballyPositioned {
                            bubbleAt[0] = it
                            focus?.bubble(me, it.boundsInRoot())
                        }
                        .clip(RoundedCornerShape(BUBBLE_CORNER))
                        // Where a picked slot can be opened, its bubble opens it too.
                        .then(if (onOpen != null) Modifier.clickable(role = Role.Button) { openNow?.invoke(shown) } else Modifier)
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

/** How much bigger a card gets while its chart is held. */
private const val LIFT_SCALE = 0.03f

/** A card a held chart can bring forward: where it is, its outline, and how far it has come. */
internal class ChartCard {
    var at: LayoutCoordinates? = null
    var shape: Shape = RectangleShape

    /** The screen it is on; see [LocalChartLayer]. */
    var layer: Any? = null
    var lift: State<Float>? = null

    val scale: Float get() = 1f + LIFT_SCALE * (lift?.value ?: 0f)
}

/**
 * The chart being held, if any. One for the whole app: [ChartScrub] reports to it, cards marked
 * with [chartCard] sign up with it, and [ChartBackdrop] dims everything but the held chart's card.
 */
@Stable
class ChartFocus {
    private val cards = mutableListOf<ChartCard>()

    internal var holder by mutableStateOf<Any?>(null)
        private set

    /** The card the held chart is on, if it is on one. Stays while the dim fades out, like the rest. */
    internal var card by mutableStateOf<ChartCard?>(null)
        private set

    /** The whole card at its normal size, and the part of it on show; in the app's root coordinates. */
    internal var cardAt by mutableStateOf(Rect.Zero)
        private set
    internal var cardShown by mutableStateOf(Rect.Zero)
        private set

    /** The held chart and its bubble, in the app's root coordinates with the card at its normal size. */
    internal var chart by mutableStateOf(Rect.Zero)
        private set
    internal var bubble by mutableStateOf<Rect?>(null)
        private set

    internal fun add(card: ChartCard) {
        cards += card
    }

    internal fun remove(card: ChartCard) {
        cards -= card
    }

    internal fun lifted(card: ChartCard) = holder != null && this.card === card

    internal fun hold(who: Any, layer: Any?, chart: Rect, bubble: Rect?) {
        // The card is the smallest marked one on the chart's own screen that the chart sits on.
        val on = cards
            .filter { it.layer == layer }
            .mapNotNull { c -> c.at?.takeIf { it.isAttached }?.let { c to it } }
            .filter { (_, at) -> at.boundsInRoot().contains(chart.center) }
            .minByOrNull { (_, at) -> at.size.width.toLong() * at.size.height }
        card = on?.first
        if (on != null) {
            // Growing keeps a card's middle where it is, so the middle and the laid-out size give
            // its normal place whatever size it is drawn at just now.
            val size = on.second.size.toSize()
            val middle = on.second.localToRoot(size.center)
            cardAt = Rect(middle - size.center, size)
            cardShown = on.second.boundsInRoot()
        }
        holder = who
        this.chart = chart
        this.bubble = bubble?.let(::atNormalSize)
    }

    internal fun chart(who: Any, at: Rect) {
        if (holder === who) chart = at
    }

    internal fun bubble(who: Any, at: Rect?) {
        if (holder === who) bubble = at?.let(::atNormalSize)
    }

    internal fun release(who: Any) {
        if (holder === who) holder = null
    }

    /** Lets go of the last held card once the dim has faded out, so a screen long gone isn't kept. */
    internal fun forget() {
        if (holder == null) card = null
    }

    /** [at] as it would be with the card not grown; the backdrop grows it again along with the card. */
    private fun atNormalSize(at: Rect): Rect {
        val scale = card?.scale ?: return at
        val c = cardAt.center
        return Rect(c.x + (at.left - c.x) / scale, c.y + (at.top - c.y) / scale, c.x + (at.right - c.x) / scale, c.y + (at.bottom - c.y) / scale)
    }
}

val LocalChartFocus = staticCompositionLocalOf<ChartFocus?> { null }

/**
 * Which of the app's stacked screens a chart or card is on: the tabs (null) or a pushed screen.
 * The tabs stay laid out under a pushed screen, so place alone can't tell a card on the screen in
 * front from one hidden behind it.
 */
val LocalChartLayer = staticCompositionLocalOf<Any?> { null }

/**
 * Marks a card that holds a chart. While the chart is held the whole card comes forward, like a
 * dialog: it grows a little and the rest of the app dims behind it. [shape] is the card's outline;
 * put this right before the card's clip.
 */
fun Modifier.chartCard(shape: Shape): Modifier = composed {
    val focus = LocalChartFocus.current ?: return@composed Modifier
    val card = remember { ChartCard() }
    card.shape = shape
    card.layer = LocalChartLayer.current
    DisposableEffect(focus) {
        focus.add(card)
        onDispose {
            focus.remove(card)
            card.at = null
        }
    }
    val lift = animateFloatAsState(
        if (focus.lifted(card)) 1f else 0f,
        spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMediumLow),
        label = "chartCardLift",
    )
    card.lift = lift
    onGloballyPositioned { card.at = it }.graphicsLayer {
        scaleX = card.scale
        scaleY = card.scale
    }
}

/**
 * Dims the whole app while a chart is held, leaving its card (see [chartCard]) and its bubble lit,
 * so the card stands forward. A chart on no card is lit by itself. Goes over everything else in
 * the app's root; it takes no touches.
 */
@Composable
fun ChartBackdrop(focus: ChartFocus, modifier: Modifier = Modifier) {
    val dim by animateFloatAsState(if (focus.holder != null) 1f else 0f, tween(if (focus.holder != null) 150 else 220), label = "chartBackdrop")
    if (dim == 0f) {
        SideEffect { focus.forget() }
        return
    }
    var origin by remember { mutableStateOf(Offset.Zero) }
    val shade = Color.Black.copy(alpha = if (Omb.colors.isDark) 0.62f else 0.45f)
    Canvas(
        modifier
            .fillMaxSize()
            .onGloballyPositioned { origin = it.positionInRoot() }
            // Its own layer, so the lit parts can be cut out of the shade.
            .graphicsLayer {
                alpha = dim
                compositingStrategy = CompositingStrategy.Offscreen
            },
    ) {
        drawRect(shade)
        val card = focus.card
        val scale = card?.scale ?: 1f
        val middle = focus.cardAt.center - origin
        if (card != null) {
            val whole = focus.cardAt.translate(-origin.x, -origin.y)
            val shown = focus.cardShown.translate(-origin.x, -origin.y)
            // Lit to the card's own outline, grown with it, but not past where a list cuts it off.
            val slack = 1.dp.toPx()
            clipRect(
                left = if (shown.left > whole.left + slack) shown.left else -size.width,
                top = if (shown.top > whole.top + slack) shown.top else -size.height,
                right = if (shown.right < whole.right - slack) shown.right else size.width * 2,
                bottom = if (shown.bottom < whole.bottom - slack) shown.bottom else size.height * 2,
            ) {
                withTransform({
                    scale(scale, scale, middle)
                    translate(whole.left, whole.top)
                }) {
                    drawOutline(card.shape.createOutline(whole.size, layoutDirection, this), Color.Black, blendMode = BlendMode.DstOut)
                }
            }
        } else {
            // The chart, with a little room around it and a soft edge so nothing next to it is cut hard.
            val chart = focus.chart.translate(-origin.x, -origin.y)
            val room = 8.dp.toPx()
            val soft = 18.dp.toPx()
            val corner = 14.dp.toPx()
            for (ring in SOFT_RINGS downTo 0) {
                val grow = room + soft * ring / SOFT_RINGS
                val lit = chart.inflate(grow)
                drawRoundRect(
                    Color.Black.copy(alpha = if (ring == 0) 1f else 0.25f),
                    lit.topLeft,
                    lit.size,
                    CornerRadius(corner + grow - room),
                    blendMode = BlendMode.DstOut,
                )
            }
        }
        // The bubble can stick out above its card.
        focus.bubble?.translate(-origin.x, -origin.y)?.let {
            withTransform({ scale(scale, scale, middle) }) {
                drawRoundRect(Color.Black, it.topLeft, it.size, CornerRadius(BUBBLE_CORNER.toPx()), blendMode = BlendMode.DstOut)
            }
        }
    }
}

/** How many steps the lit area's soft edge fades over. */
private const val SOFT_RINGS = 8

private val BUBBLE_CORNER = 10.dp
