package club.touchtech.openmemeband.ui

import androidx.activity.compose.PredictiveBackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.SharedToApp
import club.touchtech.openmemeband.ui.alerts.AlertsScreen
import club.touchtech.openmemeband.ui.alerts.AppPickerScreen
import club.touchtech.openmemeband.ui.alerts.AppRulesListScreen
import club.touchtech.openmemeband.ui.alerts.AppRulesScreen
import club.touchtech.openmemeband.ui.alerts.FavouriteContactsScreen
import club.touchtech.openmemeband.ui.alerts.QuickRepliesScreen
import club.touchtech.openmemeband.ui.band.AlarmsScreen
import club.touchtech.openmemeband.ui.band.BandTab
import club.touchtech.openmemeband.ui.band.FacesAppsScreen
import club.touchtech.openmemeband.ui.band.QrCodesScreen
import club.touchtech.openmemeband.ui.band.TasksScreen
import club.touchtech.openmemeband.ui.band.WorldClocksScreen
import club.touchtech.openmemeband.ui.bandsettings.BandLayoutScreen
import club.touchtech.openmemeband.ui.bandsettings.DisplayLockScreen
import club.touchtech.openmemeband.ui.bandsettings.NavigationScreen
import club.touchtech.openmemeband.ui.bandsettings.WeatherMusicScreen
import club.touchtech.openmemeband.ui.components.OmbSnackbar
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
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
import kotlinx.coroutines.launch

/** Shows a short message at the bottom of the app (the designs' snackbar). */
val LocalSnackbar = staticCompositionLocalOf<SnackbarHostState> { error("No snackbar host") }

/** How many floating action buttons are on screen; while there's one, snackbars sit above it. */
val LocalFabCount = staticCompositionLocalOf<androidx.compose.runtime.MutableIntState> { error("No FAB counter") }

/** A pushed screen and how deep in the stack it is (1 = right on top of a tab). */
private data class PushedEntry(val depth: Int, val route: Route)

private const val PUSH_MS = 400
private const val POP_MS = 350
private const val TAB_OUT_MS = 90
private const val TAB_IN_MS = 220

/** How far the screen underneath shifts aside, as a share of the width. */
private const val UNDER_SHIFT = 0.3f

/** Material's emphasized easing: a quick start and a long, soft landing. */
private val Emphasized = CubicBezierEasing(0.2f, 0f, 0f, 1f)

private fun <T> pushSpec() = tween<T>(PUSH_MS, easing = Emphasized)

/** Back starts gently, so a back swipe moves the screen about as far as the finger went. */
private fun <T> popSpec() = tween<T>(POP_MS, easing = FastOutSlowInEasing)

private val tabs = listOf(
    Triple(Tab.TODAY, R.string.tab_today, R.drawable.ic_nav_today),
    Triple(Tab.TRENDS, R.string.tab_trends, R.drawable.ic_nav_trends),
    Triple(Tab.WORKOUTS, R.string.tab_workouts, R.drawable.ic_nav_workouts),
    Triple(Tab.BAND, R.string.tab_band, R.drawable.ic_nav_band),
)

/**
 * Four tabs (Today, Trends, Workouts, Band); everything else is pushed over them without the
 * bottom bar. Until a band and key are saved, Setup is shown instead of the tabs.
 */
@Composable
fun AppShell(startOnSetup: Boolean) {
    val navigator: Navigator = viewModel()
    val initialised = rememberSaveable { booleanArrayOf(false) }
    if (!initialised[0]) {
        navigator.setupRoot = startOnSetup
        initialised[0] = true
    }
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
    val entry = navigator.top?.let { PushedEntry(navigator.stack.size, it) }
    val pushed = remember { SeekableTransitionState(entry) }
    val transition = rememberTransition(pushed, label = "pushed")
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
    if (backSwipe >= 0f) {
        // The screen follows the swipe, showing what Back would return to.
        val below = navigator.stack.getOrNull(navigator.stack.lastIndex - 1)?.let { PushedEntry(navigator.stack.size - 1, it) }
        LaunchedEffect(backSwipe, below) { pushed.seekTo(backSwipe.coerceIn(0f, 1f), below) }
    } else {
        LaunchedEffect(entry) {
            if (pushed.currentState != entry) {
                pushed.animateTo(entry)
            } else if (pushed.targetState != entry || pushed.fraction > 0f) {
                // A back swipe was let go: run it back to where it started.
                val left = pushed.fraction
                animate(left, 0f, animationSpec = tween((left * POP_MS).toInt(), easing = LinearEasing)) { value, _ ->
                    launch { if (value > 0f) pushed.seekTo(value) else pushed.snapTo(entry) }
                }
            }
        }
    }

    CompositionLocalProvider(LocalNav provides navigator, LocalSnackbar provides snackbar, LocalFabCount provides fabs) {
        Box(Modifier.fillMaxSize().background(Omb.colors.surface)) {
            val top = navigator.top
            val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
            // 1 while a pushed screen covers the tabs; the tabs shift aside a little as it comes in.
            val covered by transition.animateFloat(
                transitionSpec = { if (targetState != null) pushSpec() else popSpec() },
                label = "covered",
            ) { if (it == null) 0f else 1f }
            // The tab stays composed under a pushed screen, so its scroll position survives Back.
            Column(Modifier.fillMaxSize().graphicsLayer { translationX = size.width * UNDER_SHIFT * covered * if (rtl) 1f else -1f }) {
                Box(Modifier.weight(1f)) {
                    if (navigator.setupRoot) {
                        SetupFlowScreen(asRoot = true)
                    } else {
                        // Tabs fade through: the old one out quickly, then the new one in.
                        AnimatedContent(
                            targetState = navigator.tab,
                            modifier = Modifier.fillMaxSize(),
                            transitionSpec = {
                                fadeIn(tween(TAB_IN_MS, delayMillis = TAB_OUT_MS, easing = LinearOutSlowInEasing)) togetherWith
                                    fadeOut(tween(TAB_OUT_MS, easing = FastOutLinearInEasing))
                            },
                            label = "tab",
                        ) { tab ->
                            // Each tab keeps its saveable state (scroll position, expanded rows) when you switch away.
                            saveable.SaveableStateProvider("tab:${tab.name}") {
                                when (tab) {
                                    Tab.TODAY -> TodayTab()
                                    Tab.TRENDS -> TrendsTab()
                                    Tab.WORKOUTS -> WorkoutsTab()
                                    Tab.BAND -> BandTab()
                                }
                            }
                        }
                    }
                }
                if (!navigator.setupRoot) BottomBar(navigator.tab) { navigator.select(it) }
            }
            // Pushed screens slide in from the end over what they cover, which shifts aside a little;
            // Back slides them out the way they came.
            transition.AnimatedContent(
                modifier = Modifier.fillMaxSize(),
                transitionSpec = {
                    val forward = (targetState?.depth ?: 0) > (initialState?.depth ?: 0)
                    val dir = if (rtl) -1 else 1
                    val moves = if (forward) {
                        slideInHorizontally(pushSpec()) { dir * it } togetherWith
                            slideOutHorizontally(pushSpec()) { -dir * (it * UNDER_SHIFT).toInt() }
                    } else {
                        slideInHorizontally(popSpec()) { -dir * (it * UNDER_SHIFT).toInt() } togetherWith
                            slideOutHorizontally(popSpec()) { dir * it }
                    }
                    // The deeper screen is always the one on top.
                    moves.apply { targetContentZIndex = (targetState?.depth ?: 0).toFloat() }
                },
            ) { shown ->
                if (shown == null) {
                    // Nothing pushed: an empty layer the size of the screen, so a screen leaving isn't cut off.
                    Box(Modifier.fillMaxSize())
                } else {
                    // Keyed by stack position, so a screen you come back to keeps its scroll position.
                    saveable.SaveableStateProvider("route:${shown.depth}:${shown.route}") {
                        Box(Modifier.fillMaxSize().background(Omb.colors.surface)) { RouteScreen(shown.route) }
                    }
                }
            }
            // Forget the saved state of screens that were popped, so reopening one starts fresh. Waits for
            // the screen to finish sliding out: it saves its state once more as it goes.
            val live = navigator.stack.mapIndexed { i, r -> "route:${i + 1}:$r" }.toSet()
            val seen = remember { mutableSetOf<String>() }
            val settled = pushed.currentState == pushed.targetState
            LaunchedEffect(live, settled) {
                if (!settled) return@LaunchedEffect
                (seen - live).forEach { saveable.removeState(it) }
                seen.clear()
                seen.addAll(live)
            }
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

@Composable
private fun RouteScreen(route: Route) {
    when (route) {
        Route.Sleep -> SleepScreen()
        is Route.MetricDetail -> MetricDetailScreen(route.metric)
        is Route.Workout -> WorkoutDetailScreen(route.start)
        Route.Alarms -> AlarmsScreen()
        Route.Tasks -> TasksScreen()
        Route.WorldClocks -> WorldClocksScreen()
        Route.FacesApps -> FacesAppsScreen()
        Route.Navigation -> NavigationScreen()
        Route.QrCodes -> QrCodesScreen()
        Route.DisplayLock -> DisplayLockScreen()
        Route.BandLayout -> BandLayoutScreen()
        Route.WeatherMusic -> WeatherMusicScreen()
        Route.Cycle -> CycleScreen()
        Route.Alerts -> AlertsScreen()
        Route.AppPicker -> AppPickerScreen()
        Route.AppRulesList -> AppRulesListScreen()
        is Route.AppRules -> AppRulesScreen(route.packageName)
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
                    .width(72.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Tab) { onSelect(tab) }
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
    val a by features.toast.collectAsStateWithLifecycle()
    val b by health.toast.collectAsStateWithLifecycle()
    LaunchedEffect(a) {
        a?.let {
            features.toastShown()
            host.showSnackbar(it)
        }
    }
    LaunchedEffect(b) {
        b?.let {
            health.toastShown()
            host.showSnackbar(it)
        }
    }
}
