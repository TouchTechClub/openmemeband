package club.touchtech.openmemeband.ui.today

import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import club.touchtech.openmemeband.ui.health.DayData
import club.touchtech.openmemeband.ui.health.HealthViewModel
import java.time.DayOfWeek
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

/**
 * The scroll position of one [page] of [pager]. A page that isn't the settled one goes back to its
 * top, so every period you step to starts there, also one you scrolled before. The settled page
 * keeps its place, through a rotation or a screen opened from it too.
 */
@Composable
fun rememberPageListState(pager: PagerState, page: Int): LazyListState {
    val list = rememberLazyListState()
    if (pager.settledPage != page) SideEffect { list.requestScrollToItem(0) }
    return list
}

/**
 * One day's data for a pager page: what was loaded before shows at once (a day you've been on, or
 * one read ahead), then the page follows the store.
 */
@Composable
fun dayDataOf(health: HealthViewModel, date: LocalDate): DayData? {
    val flow = remember(health, date) { health.dayData(date) }
    val initial = remember(health, date) { health.cachedDay(date) }
    val data by flow.collectAsStateWithLifecycle(initial)
    return data
}

/** The same for a day's extras (sleep, workouts, readiness). */
@Composable
fun dayExtrasOf(vm: TodayViewModel, date: LocalDate): DayExtras? {
    val flow = remember(vm, date) { vm.extras(date) }
    val initial = remember(vm, date) { vm.cachedExtras(date) }
    val extras by flow.collectAsStateWithLifecycle(initial)
    return extras
}

/** The calendar week holding [date], for the "This week" card; null until it has loaded once. */
@Composable
fun weekOf(vm: TodayViewModel, date: LocalDate, firstDay: DayOfWeek): List<WeekDay>? {
    val start = Period.WEEK.startOf(date, firstDay)
    // Collected per week, so one week's values never stand in for another's while those load.
    return key(vm, start) {
        val flow = remember { vm.week(start) }
        val initial = remember { vm.cachedWeek(start) }
        val week by flow.collectAsStateWithLifecycle(initial)
        week
    }
}

/** Reads the days either side of [day] ahead, so a swipe or an arrow lands on a page that is already filled in. */
@Composable
fun WarmNeighbourDays(health: HealthViewModel, vm: TodayViewModel, day: LocalDate) {
    LaunchedEffect(health, vm, day) {
        health.warmAround(day)
        vm.warmAround(day)
    }
}
