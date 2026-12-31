package club.touchtech.openmemeband.ui

import androidx.activity.compose.PredictiveBackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.rememberLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.SharedToApp
import club.touchtech.openmemeband.features.UnitPrefs
import club.touchtech.openmemeband.ui.alerts.AlertsScreen
import club.touchtech.openmemeband.ui.alerts.AppChannelsScreen
import club.touchtech.openmemeband.ui.alerts.AppRulesScreen
import club.touchtech.openmemeband.ui.alerts.AppsScreen
import club.touchtech.openmemeband.ui.alerts.CallsScreen
import club.touchtech.openmemeband.ui.alerts.FavouriteContactsScreen
import club.touchtech.openmemeband.ui.alerts.HeldBackScreen
import club.touchtech.openmemeband.ui.alerts.QuickRepliesScreen
import club.touchtech.openmemeband.ui.alerts.WhenToBuzzScreen
import club.touchtech.openmemeband.ui.band.AlarmsScreen
import club.touchtech.openmemeband.ui.band.AllFacesScreen
import club.touchtech.openmemeband.ui.band.BandTab
import club.touchtech.openmemeband.ui.band.FacesAppsScreen
import club.touchtech.openmemeband.ui.band.QrCodesScreen
import club.touchtech.openmemeband.ui.band.StoreScreen
import club.touchtech.openmemeband.ui.band.TasksScreen
import club.touchtech.openmemeband.ui.band.WorldClocksScreen
import club.touchtech.openmemeband.ui.bandsettings.BandLayoutScreen
import club.touchtech.openmemeband.ui.bandsettings.DisplayLockScreen
import club.touchtech.openmemeband.ui.bandsettings.NavigationScreen
import club.touchtech.openmemeband.ui.bandsettings.WeatherMusicScreen
import club.touchtech.openmemeband.ui.components.ChartBackdrop
import club.touchtech.openmemeband.ui.components.ChartFocus
import club.touchtech.openmemeband.ui.components.LocalChartFocus
import club.touchtech.openmemeband.ui.components.LocalChartLayer
import club.touchtech.openmemeband.ui.components.OmbSnackbar
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.health.HealthAlertsScreen
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.lists.CycleScreen
import club.touchtech.openmemeband.ui.lists.SosContactsScreen
import club.touchtech.openmemeband.ui.nav.LocalNav
import club.touchtech.openmemeband.ui.nav.Navigator
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.Tab
import club.touchtech.openmemeband.ui.settings.SettingsScreen
import club.touchtech.openmemeband.ui.settings.SettingsSubScreen
import club.touchtech.openmemeband.ui.settings.SetupFlowScreen
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.MetricDetailScreen
import club.touchtech.openmemeband.ui.today.TodayTab
import club.touchtech.openmemeband.ui.trends.SleepScreen
import club.touchtech.openmemeband.ui.trends.TrendsTab
import club.touchtech.openmemeband.ui.update.UpdateHost
import club.touchtech.openmemeband.ui.workouts.WorkoutDetailScreen
import club.touchtech.openmemeband.ui.workouts.WorkoutsTab
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

/** Shows a short message at the bottom of the app (the designs' snackbar). */
val LocalSnackbar = staticCompositionLocalOf<SnackbarHostState> { error("No snackbar host") }

/** How many floating action buttons are on screen; while there's one, snackbars sit above it. */
val LocalFabCount = staticCompositionLocalOf<androidx.compose.runtime.MutableIntState> { error("No FAB counter") }

/** Active display units (metric/imperial and °C/°F), provided at the activity root. */
val LocalUnits = staticCompositionLocalOf { UnitPrefs() }

/** A pushed screen and how deep in the stack it is (1 = right on top of a tab). */
private data class PushedEntry(val depth: Int, val route: Route)

private const val PUSH_MS = 400
private const val POP_MS = 350

/** How far the screen underneath shifts aside, as a share of the width. */
private const val UNDER_SHIFT = 0.3f

/** Material's emphasized easing: a quick start and a long, soft landing. */
private val Emphasized = CubicBezierEasing(0.2f, 0f, 0f, 1f)

/**
 * Which pushed screens are drawn and how far the move between them has got. One number places
 * everything, so a move cut short by the next one (Back, then straight into another screen) can't
 * leave a screen half way.
 */
@Stable
private class ScreenSlide(start: PushedEntry?) {
    /** The screen on show, or the one being moved to. Null is the tabs. */
    var to by mutableStateOf(start)
        private set

    /** The screen being left, while [moving]. */
    var from by mutableStateOf<PushedEntry?>(null)
        private set

    var moving by mutableStateOf(false)
        private set

    /** 0 with [from] in place, 1 with [to] in place. */
    private val progress = Animatable(1f)

    /** Going deeper (or swapping one screen for another), as against going back. */
    private val forward get() = to.let { it != null && it.depth >= (from?.depth ?: 0) }

    /** Where [entry] sits, in screen widths: 0 in place, 1 fully off at the end side. */
    fun offsetOf(entry: PushedEntry): Float {
        if (!moving) return 0f
        val p = progress.value
        return if (forward) {
            if (entry == to) 1f - p else -UNDER_SHIFT * p
        } else {
            if (entry == from) p else -UNDER_SHIFT * (1f - p)
        }
    }

    /** How covered the tabs are, 0..1. */
    val covered: Float
        get() = when {
            !moving -> if (to != null) 1f else 0f
            from == null -> progress.value
            to == null -> 1f - progress.value
            else -> 1f
        }

    /** Pushed screens hide the tabs completely: one at rest, or two moving, which never leave a gap. */
    val hidesTabs get() = to != null && (!moving || from != null)

    /** Where the screen stood when a back swipe took hold of it: not 0 if it was still coming in. */
    private var swipeFrom = 0f

    /** A back swipe has begun on [top], uncovering [below]. */
    suspend fun startSwipe(top: PushedEntry?, below: PushedEntry?) {
        // Caught while still sliding in over [below]: the swipe carries on from where it is.
        swipeFrom = if (moving && to == top && from == below) 1f - progress.value else 0f
        from = top
        to = below
        moving = true
        progress.snapTo(swipeFrom)
    }

    suspend fun swipeTo(fraction: Float) = progress.snapTo(swipeFrom + (1f - swipeFrom) * fraction.coerceIn(0f, 1f))

    /** Moves to [entry], the screen the navigator now has on top, from wherever things are. */
    suspend fun settle(entry: PushedEntry?) {
        when {
            // Already there, or on the way (a back swipe that went through).
            entry == to -> if (!moving) return
            // Turned around mid-move: a back swipe let go, or Back during a push.
            moving && entry == from -> {
                from = to
                to = entry
                progress.snapTo(1f - progress.value)
            }
            else -> {
                from = to
                to = entry
                moving = true
                progress.snapTo(0f)
            }
        }
        val left = 1f - progress.value
        val spec = when {
            // Picked up part way: finish in the time that part would take, slowing to a stop.
            left < 1f -> tween((POP_MS * left).toInt(), easing = LinearOutSlowInEasing)
            forward -> tween(PUSH_MS, easing = Emphasized)
            else -> tween<Float>(POP_MS, easing = FastOutSlowInEasing)
        }
        progress.animateTo(1f, spec)
        moving = false
        from = null
    }
}

private val tabs = listOf(
    Triple(Tab.TODAY, R.string.tab_today, R.drawable.ic_nav_today),
    Triple(Tab.TRENDS, R.string.tab_trends, R.drawable.ic_nav_trends),
    Triple(Tab.WORKOUTS, R.string.tab_workouts, R.drawable.ic_directions_run),
    Triple(Tab.BAND, R.string.tab_band, R.drawable.ic_nav_band),
)

/**
 * Four tabs (Today, Trends, Workouts, Band); everything else is pushed over them without the
 * bottom bar. Until a band and key are saved, Setup is shown instead of the tabs.
 */
@Composable
fun AppShell(startOnSetup: Boolean) {
    val navigator: Navigator = viewModel()
    navigator.start(startOnSetup)
    val snackbar = remember { SnackbarHostState() }
    val fabs = remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val saveable = rememberSaveableStateHolder()
    SnackbarBridge(snackbar)
    UpdateHost()
    // Shared from another app: open QR codes, which takes the picture or text.
    val shared by SharedToApp.pending.collectAsState()
    LaunchedEffect(shared, navigator.setupRoot) {
        if (shared != null && !navigator.setupRoot && navigator.top != Route.QrCodes) {
            navigator.select(Tab.BAND)
            navigator.push(Route.QrCodes)
        }
    }
    // A watch face file opened from another app: Faces & apps installs it.
    val faceFile by SharedToApp.faceFile.collectAsState()
    LaunchedEffect(faceFile, navigator.setupRoot) {
        if (faceFile != null && !navigator.setupRoot && navigator.top != Route.FacesApps) {
            navigator.select(Tab.BAND)
            navigator.push(Route.FacesApps)
        }
    }
    val storeLink by SharedToApp.storeLink.collectAsState()
    LaunchedEffect(storeLink, navigator.setupRoot) {
        if (storeLink != null && !navigator.setupRoot) {
            navigator.select(Tab.BAND)
            navigator.push(Route.Store(SharedToApp.consumeStoreLink() ?: "/"))
        }
    }
    val entry = navigator.top?.let { PushedEntry(navigator.stack.size, it) }
    val slide = remember { ScreenSlide(entry) }
    val chartFocus = remember { ChartFocus() }
    // How far a back swipe has got, 0..1; below zero while there is none.
    var backSwipe by remember { mutableFloatStateOf(-1f) }
    PredictiveBackHandler(enabled = navigator.stack.isNotEmpty()) { swipe ->
        try {
            swipe.collect { backSwipe = it.progress }
            backSwipe = -1f
            navigator.back()
        } catch (e: CancellationException) {
            backSwipe = -1f
            throw e
        }
    }
    // Read through this, so the shell isn't recomposed for every step of the swipe.
    val swiping by remember { derivedStateOf { backSwipe >= 0f } }
    LaunchedEffect(entry, swiping) {
        if (swiping) {
            // The screen follows the swipe, showing what Back would return to.
            val below = navigator.stack.getOrNull(navigator.stack.lastIndex - 1)?.let { PushedEntry(navigator.stack.size - 1, it) }
            slide.startSwipe(entry, below)
            snapshotFlow { backSwipe }.collect { if (it >= 0f) slide.swipeTo(it) }
        } else {
            slide.settle(entry)
        }
    }

    CompositionLocalProvider(
        LocalNav provides navigator,
        LocalSnackbar provides snackbar,
        LocalFabCount provides fabs,
        LocalChartFocus provides chartFocus,
    ) {
        Box(Modifier.fillMaxSize().background(Omb.colors.surface)) {
            val top = navigator.top
            val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
            val dir = if (rtl) -1f else 1f
            // The tab stays composed under a pushed screen, so its scroll position survives Back. It
            // shifts aside a little as a screen comes in over it.
            Column(Modifier.fillMaxSize().graphicsLayer { translationX = -dir * size.width * UNDER_SHIFT * slide.covered }) {
                Box(Modifier.weight(1f)) {
                    if (navigator.setupRoot) {
                        SetupFlowScreen(asRoot = true)
                    } else {
                        // Each tab keeps its saveable state (scroll position, expanded rows) when you switch away.
                        val tab = navigator.tab
                        saveable.SaveableStateProvider("tab:${tab.name}") {
                            when (tab) {
                                Tab.TODAY -> PausedWhile(hidden = entry != null && slide.hidesTabs) { TodayTab() }
                                Tab.TRENDS -> TrendsTab()
                                Tab.WORKOUTS -> WorkoutsTab()
                                Tab.BAND -> BandTab()
                            }
                        }
                    }
                }
                if (!navigator.setupRoot) BottomBar(navigator.tab) { navigator.select(it) }
            }
            // Pushed screens slide in from the end over what they cover, which shifts aside a little;
            // Back slides them out the way they came. The deeper screen is always the one on top.
            val layers = listOfNotNull(slide.from.takeIf { slide.moving }, slide.to).distinct().sortedBy { it.depth }
            val surface = Omb.colors.surface
            layers.forEach { shown ->
                key(shown) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .graphicsLayer { translationX = dir * size.width * slide.offsetOf(shown) }
                            .background(surface)
                            // Touches on a screen's empty parts stop here, not on what it covers.
                            .pointerInput(Unit) {},
                    ) {
                        // Keyed by stack position, so a screen you come back to keeps its scroll position.
                        saveable.SaveableStateProvider("route:${shown.depth}:${shown.route}") {
                            CompositionLocalProvider(LocalChartLayer provides shown) { RouteScreen(shown.route) }
                        }
                        // A screen on its way out (or being covered) takes no taps: a second Back on one
                        // sliding away would pop the screen under it too. Laid over it, so it gets them first.
                        if (slide.moving && shown != slide.to) {
                            Box(
                                Modifier.matchParentSize().pointerInput(Unit) {
                                    awaitPointerEventScope {
                                        while (true) awaitPointerEvent().changes.forEach { it.consume() }
                                    }
                                },
                            )
                        }
                    }
                }
            }
            // Forget the saved state of screens that were popped, so reopening one starts fresh. Waits
            // until the slide has caught up with the stack and stopped, so the popped screen is gone
            // (it saves its state once more as it goes) and one pushed again meanwhile is left alone.
            val live = navigator.stack.mapIndexed { i, r -> "route:${i + 1}:$r" }.toSet()
            val seen = remember { mutableSetOf<String>() }
            val settled = !slide.moving && slide.to == entry
            LaunchedEffect(live, settled) {
                seen.addAll(live)
                if (!settled) return@LaunchedEffect
                (seen - live).forEach { saveable.removeState(it) }
                seen.retainAll(live)
            }
            ChartBackdrop(chartFocus)
            SnackbarHost(
                snackbar,
                Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.navigationBars).padding(
                    start = 16.dp,
                    end = 16.dp,
                    // Above the bottom bar on a tab, above the add button where there is one.
                    bottom = when {
                        top == null -> 88.dp
                        fabs.intValue > 0 -> 96.dp
                        else -> 16.dp
                    },
                ),
            ) { OmbSnackbar(it) }
        }
    }
}

/**
 * Today, with its live stats, minute syncs and reloads stopped while it is [hidden]. [content] only
 * gets a paused lifecycle: it stays composed, so its scroll position and last data are still there
 * when it shows again.
 */
@Composable
private fun PausedWhile(hidden: Boolean, content: @Composable () -> Unit) {
    val owner = rememberLifecycleOwner(if (hidden) Lifecycle.State.CREATED else Lifecycle.State.RESUMED)
    CompositionLocalProvider(LocalLifecycleOwner provides owner, content = content)
}

@Composable
private fun RouteScreen(route: Route) {
    when (route) {
        Route.Sleep -> SleepScreen()
        is Route.MetricDetail -> MetricDetailScreen(route.metric)
        is Route.Workout -> WorkoutDetailScreen(route.start)
        is Route.HealthAlerts -> HealthAlertsScreen(route.metric)
        Route.Alarms -> AlarmsScreen()
        Route.Tasks -> TasksScreen()
        Route.WorldClocks -> WorldClocksScreen()
        Route.FacesApps -> FacesAppsScreen()
        Route.Faces -> AllFacesScreen()
        is Route.Store -> StoreScreen(route.path)
        Route.Navigation -> NavigationScreen()
        Route.QrCodes -> QrCodesScreen()
        Route.DisplayLock -> DisplayLockScreen()
        Route.BandLayout -> BandLayoutScreen()
        Route.WeatherMusic -> WeatherMusicScreen()
        Route.Cycle -> CycleScreen()
        Route.Alerts -> AlertsScreen()
        Route.WhenToBuzz -> WhenToBuzzScreen()
        Route.HeldBack -> HeldBackScreen()
        Route.Apps -> AppsScreen()
        Route.SharedRules -> AppRulesScreen(packageName = null)
        is Route.AppRules -> AppRulesScreen(route.packageName)
        is Route.AppChannels -> AppChannelsScreen(route.packageName)
        Route.Calls -> CallsScreen()
        Route.QuickReplies -> QuickRepliesScreen()
        Route.FavouriteContacts -> FavouriteContactsScreen()
        Route.SosContacts -> SosContactsScreen()
        Route.Settings -> SettingsScreen()
        is Route.SettingsSub -> SettingsSubScreen(route.page)
        Route.Setup -> SetupFlowScreen(asRoot = false)
    }
}

/** The designs' 80 dp navigation bar: pill indicator behind the selected icon. */
@Composable
private fun BottomBar(selected: Tab, onSelect: (Tab) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(Omb.colors.surfaceContainer)
            .windowInsetsPadding(WindowInsets.navigationBars)
            .height(80.dp)
            .padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.SpaceAround,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEach { (tab, @StringRes label, @DrawableRes icon) ->
            val on = tab == selected
            Column(
                Modifier
                    .weight(1f)
                    .clip(CircleShape)
                    .clickable(role = Role.Tab) { onSelect(tab) }
                    .padding(horizontal = 2.dp)
                    .semantics { this.selected = on },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Box(
                    Modifier.width(56.dp).height(32.dp).clip(CircleShape).background(if (on) Omb.colors.primaryContainer else Omb.colors.surfaceContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(icon), null, Modifier.size(22.dp), tint = if (on) Omb.colors.onPrimaryContainer else Omb.colors.textSecondary)
                }
                Text(
                    stringResource(label),
                    style = Omb.text.navLabel.copy(fontWeight = if (on) FontWeight.ExtraBold else FontWeight.Bold),
                    color = if (on) Omb.colors.text else Omb.colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Turns the view models' one-off messages into snackbars. */
@Composable
private fun SnackbarBridge(host: SnackbarHostState) {
    val features: FeaturesViewModel = viewModel()
    val health: HealthViewModel = viewModel()
    // Collected rather than used as effect keys: clearing a message must not cancel showing it, and
    // showing one must not hold up the next, or a repeat of the same text is missed.
    LaunchedEffect(features) {
        features.toast.filterNotNull().collect {
            features.toastShown()
            launch { host.showSnackbar(it) }
        }
    }
    LaunchedEffect(health) {
        health.toast.filterNotNull().collect {
            health.toastShown()
            launch { host.showSnackbar(it) }
        }
    }
}
