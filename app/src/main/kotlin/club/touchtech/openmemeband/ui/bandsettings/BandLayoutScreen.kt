package club.touchtech.openmemeband.ui.bandsettings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.health.SportCodes
import club.touchtech.openmemeband.protocol.features.AppLayoutSettings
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
 * The band's app list (order, rarely used, hidden), its look, and the workout list. Reordering
 * and switches change a draft; Save writes each changed list once. The look is written at once.
 */
@Composable
fun BandLayoutScreen() {
    val features: FeaturesViewModel = viewModel()
    val navigator = nav
    val context = LocalContext.current
    val link by context.bandManager.link.collectAsStateWithLifecycle()
    val values by features.bandSettings.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(0) }

    // Read the lists again on opening, so a save never writes back what was changed on the band
    // since login. One read at a time: the band drops a second request to the same service.
    val connected = link is LinkState.Connected
    LaunchedEffect(connected) {
        if (!connected) return@LaunchedEffect
        listOf(SettingKind.APP_MENU, SettingKind.WORKOUT_LIST, SettingKind.APP_LAYOUT).forEach {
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
            item {
                BandSettingCard(stringResource(R.string.bandsettings_layout_style), SettingKind.APP_LAYOUT, features) { raw ->
                    val layout = AppLayoutSettings.read(raw)
                    val options = buildList {
                        add(AppLayoutSettings.ICONS to stringResource(R.string.bandsettings_layout_icons))
                        if (layout.iconsAndTextOffered) add(AppLayoutSettings.ICONS_AND_TEXT to stringResource(R.string.bandsettings_layout_icons_text))
                        add(AppLayoutSettings.LIST to stringResource(R.string.bandsettings_layout_list))
                    }
                    Segmented(options, layout.style, { style ->
                        if (style != layout.style) features.writeSetting(SettingKind.APP_LAYOUT, layout.withStyle(style).applyTo(raw))
                    })
                }
            }
            item {
                BandSettingCard(stringResource(R.string.bandsettings_layout_apps), SettingKind.APP_MENU, features) {
                    val m = menu
                    val d = menuDraft
                    if (m != null && d != null) AppMenuEditor(m, d) { menuDraft = it }
                }
            }
            item { Footnote(stringResource(R.string.bandsettings_layout_apps_note)) }
        } else {
            item {
                BandSettingCard(stringResource(R.string.bandsettings_layout_workouts), SettingKind.WORKOUT_LIST, features) {
                    val s = sports
                    val d = sportsDraft
                    if (s != null && d != null) WorkoutEditor(s, d) { sportsDraft = it }
                }
            }
        }
    }
}

private const val READ_SPACING_MS = 400L

/** The band's items grouped main, rarely used, hidden, each group in the band's order. */
private fun grouped(menu: BandMenu): List<Pair<Int, Place>> =
    menu.items.map { it.index to menu.placeOf(it) }.sortedBy { it.second.ordinal }

// ------------------------------------------------------------------ apps

@Composable
private fun AppMenuEditor(menu: BandMenu, draft: List<Pair<Int, Place>>, onChange: (List<Pair<Int, Place>>) -> Unit) {
    val places = buildList {
        add(Place.MAIN to R.string.bandsettings_layout_main)
        if (menu.hasRarelyUsed) add(Place.RARELY_USED to R.string.bandsettings_layout_rare)
        add(Place.HIDDEN to R.string.bandsettings_layout_hidden)
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        places.forEach { (place, title) ->
            SectionTitle(stringResource(title))
            val rows = draft.withIndex().filter { it.value.second == place }
            if (rows.isEmpty()) {
                Footnote(stringResource(R.string.bandsettings_layout_none))
            } else {
                RowGroup {
                    rows.forEach { (pos, entry) ->
                        row {
                            val item = menu.items[entry.first]
                            val name = item.name.ifEmpty { item.code }
                            ListRow(
                                title = name,
                                subtitle = if (item.locked) stringResource(R.string.bandsettings_layout_locked) else null,
                                trailing = {
                                    if (place != Place.HIDDEN) {
                                        MoveButtons(
                                            name = name,
                                            up = moveUp(draft, pos),
                                            down = moveDown(menu, draft, pos),
                                            onChange = onChange,
                                        )
                                    }
                                    val canToggle = if (place == Place.HIDDEN) true else menu.allows(item, Place.HIDDEN)
                                    OmbSwitch(place != Place.HIDDEN, { on -> onChange(toggle(draft, pos, on)) }, enabled = canToggle)
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** The draft with the row at [pos] moved up, or null when it can't go further. */
private fun moveUp(draft: List<Pair<Int, Place>>, pos: Int): List<Pair<Int, Place>>? {
    if (pos == 0) return null
    val (index, place) = draft[pos]
    val above = draft[pos - 1].second
    return when {
        above == place -> draft.toMutableList().apply { add(pos - 1, removeAt(pos)) }
        // Top of the rarely-used folder: back to the end of the main list.
        place == Place.RARELY_USED && above == Place.MAIN -> draft.toMutableList().apply { this[pos] = index to Place.MAIN }
        else -> null
    }
}

/** The draft with the row at [pos] moved down, or null when it can't go further. */
private fun moveDown(menu: BandMenu, draft: List<Pair<Int, Place>>, pos: Int): List<Pair<Int, Place>>? {
    val (index, place) = draft[pos]
    val below = draft.getOrNull(pos + 1)?.second
    return when {
        below == place -> draft.toMutableList().apply { add(pos + 1, removeAt(pos)) }
        // End of the main list: into the rarely-used folder, if this app may go there.
        place == Place.MAIN && menu.allows(menu.items[index], Place.RARELY_USED) ->
            draft.toMutableList().apply { this[pos] = index to Place.RARELY_USED }
        else -> null
    }
}

/** Shown → top of the hidden group; hidden → end of the main list. */
private fun toggle(draft: List<Pair<Int, Place>>, pos: Int, show: Boolean): List<Pair<Int, Place>> {
    val list = draft.toMutableList()
    val (index, _) = list.removeAt(pos)
    if (show) {
        val at = list.indexOfLast { it.second == Place.MAIN } + 1
        list.add(at, index to Place.MAIN)
    } else {
        val at = list.indexOfFirst { it.second == Place.HIDDEN }.let { if (it < 0) list.size else it }
        list.add(at, index to Place.HIDDEN)
    }
    return list
}

// ------------------------------------------------------------------ workouts

@Composable
private fun WorkoutEditor(list: WorkoutList, shown: List<Int>, onChange: (List<Int>) -> Unit) {
    val names = list.items.associate { it.index to sportName(it.code) }
    val full = shown.size >= maxOf(WorkoutList.MAX_SHOWN, list.shownCount)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle(stringResource(R.string.bandsettings_layout_shown, shown.size, maxOf(WorkoutList.MAX_SHOWN, list.shownCount)))
        RowGroup {
            shown.forEachIndexed { pos, index ->
                row {
                    val name = names.getValue(index)
                    val canHide = shown.size > 1 && list.canHide(list.items[index])
                    ListRow(
                        title = name,
                        subtitle = if (shown.size == 1) stringResource(R.string.bandsettings_layout_keep_one) else null,
                        trailing = {
                            MoveButtons(
                                name = name,
                                up = if (pos > 0) shown.toMutableList().apply { add(pos - 1, removeAt(pos)) } else null,
                                down = if (pos < shown.lastIndex) shown.toMutableList().apply { add(pos + 1, removeAt(pos)) } else null,
                                onChange = onChange,
                            )
                            OmbSwitch(true, { onChange(shown - index) }, enabled = canHide)
                        },
                    )
                }
            }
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

/** Up and down arrows; a null target disables that arrow. */
@Composable
private fun <T> MoveButtons(name: String, up: T?, down: T?, onChange: (T) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        ArrowButton(R.drawable.ic_expand_less, stringResource(R.string.bandsettings_layout_move_up, name), up, onChange)
        ArrowButton(R.drawable.ic_expand_more, stringResource(R.string.bandsettings_layout_move_down, name), down, onChange)
    }
}

@Composable
private fun <T> ArrowButton(icon: Int, label: String, target: T?, onChange: (T) -> Unit) {
    Box(
        Modifier
            .size(40.dp)
            .clip(CircleShape)
            .clickable(enabled = target != null, role = Role.Button) { target?.let(onChange) }
            .alpha(if (target != null) 1f else 0.3f),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), label, Modifier.size(22.dp), tint = Omb.colors.textSecondary)
    }
}
