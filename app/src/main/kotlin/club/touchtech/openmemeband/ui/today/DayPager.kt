package club.touchtech.openmemeband.ui.today

import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import java.time.LocalDate
import kotlin.math.abs

/**
 * Keeps a day pager (last page = [today]) and the app's selected [day] in step. A swipe that
 * settles on another page selects its day through [onDay]; a day picked anywhere else (the week
 * strip, the arrows, another screen) scrolls the pager there. Only swipes report back, so a
 * scroll we started ourselves can never pick a day on its own.
 */
@Composable
fun SyncDayPager(pager: PagerState, day: LocalDate, today: LocalDate, onDay: (LocalDate) -> Unit) {
    val report by rememberUpdatedState(onDay)
    val swiped = remember { booleanArrayOf(false) }
    LaunchedEffect(pager) {
        pager.interactionSource.interactions.collect { if (it is DragInteraction.Start) swiped[0] = true }
    }
    LaunchedEffect(pager, today) {
        snapshotFlow { pager.isScrollInProgress }.collect { scrolling ->
            if (!scrolling && swiped[0]) {
                swiped[0] = false
                report(Period.DAY.startAt(pager.currentPage, today))
            }
        }
    }
    LaunchedEffect(pager, day, today) {
        val target = Period.DAY.pageOf(day, today)
        if (pager.currentPage != target) {
            if (abs(target - pager.currentPage) <= 7) pager.animateScrollToPage(target) else pager.scrollToPage(target)
        }
    }
}

/** The last non-null [value] this page saw, so a page sliding out keeps its content. */
@Composable
fun <T : Any> kept(value: T?): T? {
    var last by remember { mutableStateOf(value) }
    if (value != null && value != last) SideEffect { last = value }
    return value ?: last
}
