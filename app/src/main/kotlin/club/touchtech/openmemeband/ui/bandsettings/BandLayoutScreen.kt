package club.touchtech.openmemeband.ui.bandsettings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.health.SportCodes
import club.touchtech.openmemeband.protocol.features.BandMenu
import club.touchtech.openmemeband.protocol.features.BandMenu.Place
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.protocol.features.WorkoutList
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbSwitch
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.Segmented
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.settings.BandSettingCard
import club.touchtech.openmemeband.ui.theme.Omb
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The band's app list (order, rarely used, hidden) and its workout list. Dragging rows and the
 * switches change a draft; Save writes each changed list once, Undo drops the draft.
 */
@Composable
fun BandLayoutScreen() {
    val features: FeaturesViewModel = viewModel()
    val navigator = nav
    val context = LocalContext.current
    val link by context.bandManager.link.collectAsStateWithLifecycle()
    val values by features.bandSettings.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val listState = rememberLazyListState()

    // Read the lists again on opening, so a save never writes back what was changed on the band
    // since login. One read at a time: the band drops a second request to the same service.
    val connected = link is LinkState.Connected
    LaunchedEffect(connected) {
        if (!connected) return@LaunchedEffect
        listOf(SettingKind.APP_MENU, SettingKind.WORKOUT_LIST).forEach {
            features.retrySetting(it)
            delay(READ_SPACING_MS)
        }
    }

    val menuRaw = values[SettingKind.APP_MENU].takeIf { connected }
    val menuKey = menuRaw?.contentHashCode()
    val menu = remember(menuKey) { menuRaw?.let { runCatching { BandMenu.read(it) }.getOrNull() } }
    val menuStart = remember(menuKey) { menu?.let(::grouped) }
    var menuDraft by remember(menuKey) { mutableStateOf(menuStart) }

    val sportsRaw = values[SettingKind.WORKOUT_LIST].takeIf { connected }
    val sportsKey = sportsRaw?.contentHashCode()
    val sports = remember(sportsKey) { sportsRaw?.let { runCatching { WorkoutList.read(it) }.getOrNull() } }
    val sportsStart = remember(sportsKey) { sports?.items?.filter { it.shown }?.map { it.index } }
    var sportsDraft by remember(sportsKey) { mutableStateOf(sportsStart) }

    val menuDirty = menuDraft != menuStart
    val sportsDirty = sportsDraft != sportsStart

    val snackbar = club.touchtech.openmemeband.ui.LocalSnackbar.current
    val resources = androidx.compose.ui.platform.LocalResources.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    fun save() {
        // Not connected: writeSetting already says so.
        if (connected) scope.launch { snackbar.showSnackbar(resources.getString(R.string.bandsettings_layout_saved)) }
        val m = menu
        val md = menuDraft
        if (menuDirty && m != null && menuRaw != null && md != null) {
            runCatching { m.applyTo(menuRaw, md) }.onSuccess { features.writeSetting(SettingKind.APP_MENU, it) }
        }
        val s = sports
        val sd = sportsDraft
        if (sportsDirty && s != null && sportsRaw != null && sd != null) {
            runCatching { s.applyTo(sportsRaw, sd) }.onSuccess { features.writeSetting(SettingKind.WORKOUT_LIST, it) }
        }
    }

    PushedScreen(
        stringResource(R.string.bandsettings_layout_title),
        onBack = { navigator.back() },
        actions = {
            if (menuDirty || sportsDirty) {
                PillButton(stringResource(R.string.bandsettings_layout_undo), {
                    menuDraft = menuStart
                    sportsDraft = sportsStart
                }, style = PillStyle.TEXT)
                PillButton(stringResource(R.string.bandsettings_layout_save), ::save, enabled = connected)
            }
        },
        state = listState,
    ) {
        item {
            Segmented(
                listOf(0 to stringResource(R.string.bandsettings_layout_tab_apps), 1 to stringResource(R.string.bandsettings_layout_tab_workouts)),
                tab,
                { tab = it },
            )
        }
        if (menuDirty || sportsDirty) item { Footnote(stringResource(R.string.bandsettings_layout_unsaved)) }
        if (tab == 0) {
            item(key = APPS) {
                val reorder = rememberReorderScroll(listState, APPS)
                Box(reorder.itemModifier) {
                    BandSettingCard(stringResource(R.string.bandsettings_layout_apps), SettingKind.APP_MENU, features) {
                        val m = menu
                        val d = menuDraft
                        // Reads the state at call time: a drag can move several rows before the next frame.
                        if (m != null && d != null) AppMenuEditor(m, d, reorder, { menuDraft }) { menuDraft = it }
                    }
                }
            }
            item { Footnote(stringResource(R.string.bandsettings_layout_apps_note)) }
        } else {
            item(key = WORKOUTS) {
                val reorder = rememberReorderScroll(listState, WORKOUTS)
                Box(reorder.itemModifier) {
                    BandSettingCard(stringResource(R.string.bandsettings_layout_workouts), SettingKind.WORKOUT_LIST, features) {
                        val s = sports
                        val d = sportsDraft
                        if (s != null && d != null) WorkoutEditor(s, d, reorder) { sportsDraft = it }
                    }
                }
            }
        }
    }
}

private const val READ_SPACING_MS = 400L
private const val APPS = "apps"
private const val WORKOUTS = "workouts"

/** The band's items grouped main, rarely used, hidden, each group in the band's order. */
private fun grouped(menu: BandMenu): List<Pair<Int, Place>> =
    menu.items.map { it.index to menu.placeOf(it) }.sortedBy { it.second.ordinal }

// ------------------------------------------------------------------ apps

/** A row of the app list being dragged: an app, or the "Rarely used" label between the two groups. */
private sealed interface MenuRow {
    data class App(val index: Int) : MenuRow
    data object RareLabel : MenuRow
}

/** Shown apps (main, then the rarely-used label and folder) as rows to drag. */
private fun rowsOf(menu: BandMenu, draft: List<Pair<Int, Place>>): List<MenuRow> = buildList {
    draft.filter { it.second == Place.MAIN }.forEach { add(MenuRow.App(it.first)) }
    if (menu.hasRarelyUsed) {
        add(MenuRow.RareLabel)
        draft.filter { it.second == Place.RARELY_USED }.forEach { add(MenuRow.App(it.first)) }
    }
}

/** Back from rows to the draft: above the label is the main list, below it the folder; hidden apps stay as they were. */
private fun draftOf(rows: List<MenuRow>, draft: List<Pair<Int, Place>>): List<Pair<Int, Place>> {
    var place = Place.MAIN
    val shown = rows.mapNotNull { r ->
        when (r) {
            MenuRow.RareLabel -> {
                place = Place.RARELY_USED
                null
            }
            is MenuRow.App -> r.index to place
        }
    }
    return shown + draft.filter { it.second == Place.HIDDEN }
}

/** [rows] with the app at [from] moved to [to]; passing the label changes its group, where the band allows it. */
private fun moveApp(menu: BandMenu, rows: List<MenuRow>, from: Int, to: Int): List<MenuRow>? {
    val app = rows[from] as? MenuRow.App ?: return null
    val other = rows.getOrNull(to) ?: return null
    if (other == MenuRow.RareLabel) {
        val place = if (to > from) Place.RARELY_USED else Place.MAIN
        if (!menu.allows(menu.items[app.index], place)) return null
    }
    return rows.toMutableList().apply { add(to, removeAt(from)) }
}

@Composable
private fun AppMenuEditor(
    menu: BandMenu,
    draft: List<Pair<Int, Place>>,
    reorder: ReorderScroll,
    current: () -> List<Pair<Int, Place>>?,
    onChange: (List<Pair<Int, Place>>) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle(stringResource(R.string.bandsettings_layout_main))
        ReorderColumn(
            items = rowsOf(menu, draft),
            key = { if (it is MenuRow.App) it.index else "rare" },
            canDrag = { it is MenuRow.App },
            move = { rows, from, to -> moveApp(menu, rows, from, to) },
            onChange = { rows -> current()?.let { onChange(draftOf(rows, it)) } },
            scroll = reorder,
        ) { row, r ->
            when (row) {
                MenuRow.RareLabel -> SectionTitle(stringResource(R.string.bandsettings_layout_rare), Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
                is MenuRow.App -> {
                    val item = menu.items[row.index]
                    val name = item.name.ifEmpty { item.code }
                    ListRow(
                        title = name,
                        subtitle = if (item.locked) stringResource(R.string.bandsettings_layout_locked) else null,
                        leading = { DragHandle(name, r) },
                        trailing = {
                            OmbSwitch(true, { hide(current() ?: draft, row.index)?.let(onChange) }, enabled = menu.allows(item, Place.HIDDEN))
                        },
                    )
                }
            }
        }
        SectionTitle(stringResource(R.string.bandsettings_layout_hidden))
        val hidden = draft.filter { it.second == Place.HIDDEN }
        if (hidden.isEmpty()) {
            Footnote(stringResource(R.string.bandsettings_layout_none))
        } else {
            RowGroup {
                hidden.forEach { (index, _) ->
                    row {
                        val item = menu.items[index]
                        ListRow(
                            title = item.name.ifEmpty { item.code },
                            trailing = { OmbSwitch(false, { onChange(show(current() ?: draft, index)) }) },
                        )
                    }
                }
            }
        }
    }
}

/** Shown → top of the hidden group, or null when the app can't be hidden. */
private fun hide(draft: List<Pair<Int, Place>>, index: Int): List<Pair<Int, Place>>? {
    val list = draft.toMutableList()
    if (!list.removeIf { it.first == index }) return null
    val at = list.indexOfFirst { it.second == Place.HIDDEN }.let { if (it < 0) list.size else it }
    list.add(at, index to Place.HIDDEN)
    return list
}

/** Hidden → end of the main list. */
private fun show(draft: List<Pair<Int, Place>>, index: Int): List<Pair<Int, Place>> {
    val list = draft.toMutableList()
    list.removeIf { it.first == index }
    list.add(list.indexOfLast { it.second == Place.MAIN } + 1, index to Place.MAIN)
    return list
}

// ------------------------------------------------------------------ workouts

@Composable
private fun WorkoutEditor(list: WorkoutList, shown: List<Int>, reorder: ReorderScroll, onChange: (List<Int>) -> Unit) {
    val names = list.items.associate { it.index to sportName(it.code) }
    val limit = maxOf(WorkoutList.MAX_SHOWN, list.shownCount)
    val full = shown.size >= limit
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle(stringResource(R.string.bandsettings_layout_shown, shown.size, limit))
        ReorderColumn(
            items = shown,
            key = { it },
            canDrag = { true },
            move = { order, from, to -> order.toMutableList().apply { add(to, removeAt(from)) } },
            onChange = onChange,
            scroll = reorder,
        ) { index, r ->
            val name = names.getValue(index)
            ListRow(
                title = name,
                subtitle = if (shown.size == 1) stringResource(R.string.bandsettings_layout_keep_one) else null,
                leading = { DragHandle(name, r) },
                trailing = { OmbSwitch(true, { onChange(shown - index) }, enabled = shown.size > 1 && list.canHide(list.items[index])) },
            )
        }
        SectionTitle(stringResource(R.string.bandsettings_layout_not_shown))
        if (full) Footnote(stringResource(R.string.bandsettings_layout_full))
        val rest = list.items.filter { it.index !in shown }.sortedBy { names.getValue(it.index) }
        if (rest.isEmpty()) {
            Footnote(stringResource(R.string.bandsettings_layout_none))
        } else {
            RowGroup {
                rest.forEach { item ->
                    row {
                        ListRow(
                            title = names.getValue(item.index),
                            enabled = !full,
                            trailing = { OmbSwitch(false, { onChange(shown + item.index) }, enabled = !full) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun sportName(code: Int): String = SportCodes.byCode(code)?.name ?: stringResource(R.string.bandsettings_layout_sport_code, code)

// ------------------------------------------------------------------ shared

/** The ⋮⋮ handle: drag it to move the row (or long-press anywhere on the row). Screen readers get Move up / Move down. */
@Composable
private fun DragHandle(name: String, r: ReorderRow) {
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
