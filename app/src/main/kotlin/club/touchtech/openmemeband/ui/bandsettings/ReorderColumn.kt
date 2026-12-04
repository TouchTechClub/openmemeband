package club.touchtech.openmemeband.ui.bandsettings

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.theme.Omb
import kotlinx.coroutines.isActive

/*
 * Drag-and-drop reordering for a short list inside a lazy screen. Our own code on Compose's
 * foundation gestures (no library): a long press on a row, or a drag on its handle, picks it up;
 * it follows the finger, swaps with a neighbour once it passes that neighbour's middle (with a
 * haptic tick), and the screen scrolls when it's dragged near the top or bottom edge.
 */

/** Where the list sits in its lazy screen, so a drag near the screen's edges can scroll it. */
internal class ReorderScroll(val state: LazyListState, private val itemKey: Any) {
    private var itemTop = 0f

    /** Goes on the lazy item that holds the list. */
    val itemModifier: Modifier = Modifier.onGloballyPositioned { itemTop = it.positionInRoot().y }

    /** The lazy list's visible top and bottom in root coordinates, or null when the item isn't laid out. */
    fun viewport(): Pair<Float, Float>? {
        val info = state.layoutInfo
        val item = info.visibleItemsInfo.firstOrNull { it.key == itemKey } ?: return null
        val top = itemTop - (item.offset - info.viewportStartOffset)
        return top to top + info.viewportSize.height
    }
}

@Composable
internal fun rememberReorderScroll(state: LazyListState, itemKey: Any): ReorderScroll = remember(state, itemKey) { ReorderScroll(state, itemKey) }

/** What a row gets: [handle] goes on its drag handle; [moveUp] and [moveDown] are for accessibility actions. */
internal class ReorderRow(val handle: Modifier, val dragging: Boolean, val moveUp: (() -> Unit)?, val moveDown: (() -> Unit)?)

private class DragState {
    var key by mutableStateOf<Any?>(null)
    var offset by mutableFloatStateOf(0f)
    var working: List<Any?> = emptyList()
    var columnTop = 0f
    val tops = HashMap<Any, Float>()
    val heights = HashMap<Any, Int>()
}

/**
 * [items] as one rounded group with dividers, like RowGroup. [move] returns the list with the row
 * at `from` moved to `to` (a neighbour), or null when that isn't allowed; every accepted move is
 * passed to [onChange] right away. Rows for which [canDrag] is false (a section label) stay put
 * but can be passed by others.
 */
@Composable
internal fun <T> ReorderColumn(
    items: List<T>,
    key: (T) -> Any,
    canDrag: (T) -> Boolean,
    move: (list: List<T>, from: Int, to: Int) -> List<T>?,
    onChange: (List<T>) -> Unit,
    scroll: ReorderScroll?,
    container: Color = Omb.colors.surfaceContainer,
    divider: Color = Omb.colors.surface,
    shape: Shape = OmbShapes.group,
    row: @Composable (item: T, r: ReorderRow) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val edge = with(density) { 72.dp.toPx() }
    val maxStep = with(density) { 14.dp.toPx() }
    val drag = remember { DragState() }
    val latestItems by rememberUpdatedState(items)
    val latestKey by rememberUpdatedState(key)
    val latestMove by rememberUpdatedState(move)
    val latestChange by rememberUpdatedState(onChange)

    @Suppress("UNCHECKED_CAST")
    fun working(): List<T> = drag.working as List<T>

    /** Moves the dragged row one place if it has passed a neighbour's middle. */
    fun swapIfPast() {
        val k = drag.key ?: return
        val list = working()
        val i = list.indexOfFirst { latestKey(it) == k }
        if (i < 0) return
        val top = drag.tops[k] ?: return
        val h = drag.heights[k] ?: return
        val center = top + drag.offset + h / 2f
        val next = list.getOrNull(i + 1)?.let(latestKey)
        val prev = list.getOrNull(i - 1)?.let(latestKey)
        val nTop = next?.let { drag.tops[it] }
        val nH = next?.let { drag.heights[it] }
        val pTop = prev?.let { drag.tops[it] }
        val pH = prev?.let { drag.heights[it] }
        if (next != null && nTop != null && nH != null && center > nTop + nH / 2f) {
            val moved = latestMove(list, i, i + 1) ?: return
            drag.working = moved
            // The row's own slot moves down by the neighbour's height; keep it under the finger.
            drag.offset -= (nTop + nH) - (top + h)
            drag.tops[next] = top
            drag.tops[k] = top + nH
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            latestChange(moved)
        } else if (prev != null && pTop != null && pH != null && center < pTop + pH / 2f) {
            val moved = latestMove(list, i, i - 1) ?: return
            drag.working = moved
            drag.offset += top - pTop
            drag.tops[k] = pTop
            drag.tops[prev] = pTop + h
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            latestChange(moved)
        }
    }

    fun start(k: Any) {
        drag.working = latestItems
        drag.offset = 0f
        drag.key = k
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
    }

    fun dragBy(change: PointerInputChange, amount: Offset) {
        change.consume()
        drag.offset += amount.y
        swapIfPast()
    }

    fun end() {
        drag.key = null
        drag.offset = 0f
    }

    /** One-step move for accessibility actions. */
    fun step(i: Int, to: Int): (() -> Unit)? {
        val list = latestItems
        if (to !in list.indices || !canDrag(list[i])) return null
        val moved = move(list, i, to) ?: return null
        return { onChange(moved) }
    }

    // Scroll while the row is held near the top or bottom edge.
    LaunchedEffect(drag.key, scroll) {
        val s = scroll ?: return@LaunchedEffect
        val k = drag.key ?: return@LaunchedEffect
        while (isActive) {
            withFrameNanos { }
            val (vTop, vBottom) = s.viewport() ?: continue
            val top = drag.columnTop + (drag.tops[k] ?: continue) + drag.offset
            val bottom = top + (drag.heights[k] ?: continue)
            val step = when {
                top < vTop + edge -> -maxStep * ((vTop + edge - top) / edge).coerceIn(0f, 1f)
                bottom > vBottom - edge -> maxStep * ((bottom - (vBottom - edge)) / edge).coerceIn(0f, 1f)
                else -> 0f
            }
            if (step == 0f) continue
            val used = s.state.scrollBy(step)
            if (used != 0f) {
                drag.offset += used
                swapIfPast()
            }
        }
    }

    val shown = if (drag.key != null) working() else items
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(container)
            .onGloballyPositioned { drag.columnTop = it.positionInRoot().y },
    ) {
        shown.forEachIndexed { i, item ->
            val k = key(item)
            key(k) {
                val dragging = drag.key == k
                val draggable = canDrag(item)
                val gesture = if (draggable) {
                    Modifier.pointerInput(k) {
                        detectDragGesturesAfterLongPress(onDragStart = { start(k) }, onDragEnd = ::end, onDragCancel = ::end, onDrag = ::dragBy)
                    }
                } else {
                    Modifier
                }
                val handle = if (draggable) {
                    Modifier.pointerInput(k) {
                        detectDragGestures(onDragStart = { start(k) }, onDragEnd = ::end, onDragCancel = ::end, onDrag = ::dragBy)
                    }
                } else {
                    Modifier
                }
                Box(
                    Modifier
                        // Measured before the drag translation, so this is the row's slot.
                        .onGloballyPositioned {
                            drag.tops[k] = it.positionInParent().y
                            drag.heights[k] = it.size.height
                        }
                        .zIndex(if (dragging) 1f else 0f)
                        .graphicsLayer {
                            translationY = if (dragging) drag.offset else 0f
                            shadowElevation = if (dragging) 8.dp.toPx() else 0f
                        }
                        .background(container)
                        .then(gesture),
                ) {
                    Column {
                        if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(divider))
                        row(item, ReorderRow(handle, dragging, if (draggable && drag.key == null) step(i, i - 1) else null, if (draggable && drag.key == null) step(i, i + 1) else null))
                    }
                }
            }
        }
    }
}

/** A row's drag handle, with Move up / Move down for accessibility. */
@Composable
internal fun DragHandle(name: String, r: ReorderRow) {
    val up = stringResource(R.string.bandsettings_layout_move_up, name)
    val down = stringResource(R.string.bandsettings_layout_move_down, name)
    Box(
        r.handle
            .size(40.dp)
            .semantics {
                customActions = listOfNotNull(
                    r.moveUp?.let { f -> CustomAccessibilityAction(up) { f(); true } },
                    r.moveDown?.let { f -> CustomAccessibilityAction(down) { f(); true } },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(R.drawable.ic_drag_indicator),
            null,
            Modifier.size(22.dp),
            tint = if (r.dragging) Omb.colors.primary else Omb.colors.textSecondary,
        )
    }
}
