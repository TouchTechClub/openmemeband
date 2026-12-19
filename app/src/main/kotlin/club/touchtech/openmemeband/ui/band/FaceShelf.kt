package club.touchtech.openmemeband.ui.band

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.FileJob
import club.touchtech.openmemeband.features.Picture
import club.touchtech.openmemeband.lastSeen
import club.touchtech.openmemeband.protocol.features.WatchFace
import club.touchtech.openmemeband.ui.alerts.SearchField
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.setup.SetupViewModel
import club.touchtech.openmemeband.ui.theme.Omb

/** About how many faces the shelf shows without scrolling on a phone. */
private const val SHELF_FITS = 4

/**
 * A face as just its preview, with no bezel or label; the face in use gets a primary ring.
 * Without a preview it is a tile in [swatch] with a watch mark. [frame] is the band's screen
 * ([faceFrame]), so faces keep its shape.
 */
@Composable
internal fun ShelfFace(
    picture: Picture?,
    current: Boolean,
    swatch: Color,
    name: String,
    width: Dp,
    frame: FaceFrame,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = Omb.colors
    val image = rememberPicture(picture)
    val pill = frame.shape
    val ring = 3.dp
    val gap = 3.dp
    val label = stringResource(R.string.band_preview_of, name)
    Box(
        modifier
            .size(width + (ring + gap) * 2, width / frame.aspect + (ring + gap) * 2)
            .then(if (current) Modifier.border(ring, c.primary, pill) else Modifier)
            .padding(ring + gap)
            .clip(pill)
            .background(if (image != null) Color.Black else swatch)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = label
                selected = current
            },
        contentAlignment = Alignment.Center,
    ) {
        if (image != null) {
            Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, filterQuality = FilterQuality.Medium)
        } else {
            NoPreviewMark(current, width * 0.44f)
        }
    }
}

/**
 * The faces card on Faces & apps: a sideways shelf of previews in band order (starting at the face
 * in use), "All N" for the full page, and Discover and Design below the shelf.
 */
@Composable
internal fun FaceShelfCard(
    faces: List<WatchFace>,
    previews: Map<String, Picture>,
    storeOn: Boolean,
    frame: FaceFrame,
    onFace: (WatchFace) -> Unit,
    onAll: () -> Unit,
    onDiscover: () -> Unit,
    onDesign: () -> Unit,
) {
    val c = Omb.colors
    Column(Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.surfaceContainer).padding(vertical = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.fa_faces).uppercase(), style = Omb.text.eyebrow, color = c.primary)
                Text(stringResource(R.string.band_on_band, faces.size), style = Omb.text.meta, color = c.textSecondary)
            }
            // Only when the shelf can't show them all at once.
            if (faces.size > SHELF_FITS) {
                val desc = stringResource(R.string.fa_all_faces_desc, faces.size)
                Row(
                    Modifier
                        .height(36.dp)
                        .clip(CircleShape)
                        .background(c.surface)
                        .clickable(role = Role.Button, onClick = onAll)
                        .semantics { contentDescription = desc }
                        .padding(start = 14.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(stringResource(R.string.fa_all_faces, faces.size), style = Omb.text.chip, color = c.primary)
                    Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(20.dp), tint = c.primary)
                }
            }
        }
        if (faces.isEmpty()) {
            Footnote(stringResource(R.string.fa_none), Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        } else {
            val start = faces.indexOfFirst { it.current }.coerceAtLeast(0)
            // Open on the face in use, with the one before it peeking in.
            val shelf = rememberLazyListState(initialFirstVisibleItemIndex = (start - 1).coerceAtLeast(0))
            LazyRow(
                Modifier.fillMaxWidth().padding(top = 12.dp),
                state = shelf,
                contentPadding = PaddingValues(horizontal = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                itemsIndexed(faces, key = { _, f -> f.id }) { i, face ->
                    ShelfFace(
                        picture = previews[face.id],
                        current = face.current,
                        swatch = faceSwatch(i, face.current),
                        name = faceName(face),
                        width = 50.dp,
                        frame = frame,
                        onClick = { onFace(face) },
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ShelfAction(
                title = stringResource(R.string.fa_shelf_discover),
                sub = stringResource(if (storeOn) R.string.fa_shelf_discover_sub else R.string.fa_shelf_discover_off),
                icon = R.drawable.ic_public,
                container = c.primaryContainer,
                content = c.onPrimaryContainer,
                onClick = onDiscover,
                modifier = Modifier.weight(1f),
            )
            ShelfAction(
                title = stringResource(R.string.fa_shelf_design),
                sub = stringResource(R.string.fa_shelf_design_sub),
                icon = R.drawable.ic_auto_awesome,
                container = c.sunContainer,
                content = c.onSunContainer,
                onClick = onDesign,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun ShelfAction(
    title: String,
    sub: String,
    @DrawableRes icon: Int,
    container: Color,
    content: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = Omb.colors
    Row(
        modifier
            .clip(RoundedCornerShape(20.dp))
            .background(c.surface)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(36.dp).clip(RoundedCornerShape(12.dp)).background(container), contentAlignment = Alignment.Center) {
            Icon(painterResource(icon), null, Modifier.size(20.dp), tint = content)
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = Omb.text.rowTitle, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub, style = Omb.text.meta, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A tapped face: a large preview, what it is, Use, and Delete when the band lets it go. */
@Composable
internal fun FaceSheet(
    face: WatchFace,
    index: Int,
    preview: Picture?,
    frame: FaceFrame,
    enabled: Boolean,
    onUse: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    OmbSheet(onDismiss) { FaceSheetContent(face, index, preview, frame, enabled, onUse, onDelete) }
}

@Composable
internal fun ColumnScope.FaceSheetContent(face: WatchFace, index: Int, preview: Picture?, frame: FaceFrame, enabled: Boolean, onUse: () -> Unit, onDelete: () -> Unit) {
    val c = Omb.colors
    val name = faceName(face)
    Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
        FaceThumb(
            picture = preview,
            current = face.current,
            swatch = faceSwatch(index, face.current),
            screenWidth = 84.dp,
            contentDescription = stringResource(R.string.band_preview_of, name),
            frame = frame,
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column {
                Text(name, style = BandType.sheetTitle, color = c.text, maxLines = 3, overflow = TextOverflow.Ellipsis)
                val status = when {
                    face.current -> stringResource(R.string.band_in_use)
                    !face.canRemove -> stringResource(R.string.band_built_in)
                    else -> stringResource(R.string.fa_face_on_band)
                }
                Text(status, style = Omb.text.rowSub, color = if (face.current) c.primary else c.textSecondary)
            }
            if (!face.current) {
                PillButton(stringResource(R.string.fa_use_face), onUse, Modifier.fillMaxWidth(), large = true, enabled = enabled, icon = R.drawable.ic_check)
            }
            if (face.canRemove && !face.current) {
                PillButton(
                    stringResource(R.string.alarms_delete),
                    onDelete,
                    Modifier.fillMaxWidth(),
                    style = PillStyle.OUTLINED,
                    large = true,
                    enabled = enabled,
                    icon = R.drawable.ic_delete_outline,
                    content = c.error,
                )
            }
        }
    }
    Footnote(stringResource(R.string.band_styles_note))
}

/** The sheet for a tapped face and the delete question ([confirm]), shared by both face screens. */
@Composable
internal fun FaceActions(
    face: WatchFace?,
    faces: List<WatchFace>,
    previews: Map<String, Picture>,
    frame: FaceFrame,
    enabled: Boolean,
    from: Route,
    vm: FacesAppsViewModel,
    confirm: WatchFace?,
    onConfirm: (WatchFace?) -> Unit,
    onClose: () -> Unit,
) {
    face?.let { f ->
        FaceSheet(
            f,
            index = faces.indexOfFirst { it.id == f.id }.coerceAtLeast(0),
            preview = previews[f.id],
            frame = frame,
            enabled = enabled,
            onUse = {
                vm.setFace(f, from)
                onClose()
            },
            onDelete = {
                onConfirm(f)
                onClose()
            },
            onDismiss = onClose,
        )
    }
    confirm?.let { f ->
        ConfirmDialog(
            question = stringResource(R.string.fa_delete_face_q, faceName(f)),
            confirm = stringResource(R.string.alarms_delete),
            onConfirm = {
                vm.deleteFace(f, from)
                onConfirm(null)
            },
            onDismiss = { onConfirm(null) },
        )
    }
}

internal enum class FaceFilter { ALL, REMOVABLE, BUILT_IN }

/** Every face on the band, as a grid or a list, with search and filters for big collections. */
@Composable
fun AllFacesScreen(vm: FacesAppsViewModel = viewModel(), setup: SetupViewModel = viewModel()) {
    val seen by androidx.compose.ui.platform.LocalContext.current.lastSeen.value.collectAsStateWithLifecycle()
    val navigator = nav
    val faces by vm.faces.collectAsStateWithLifecycle()
    val previews by vm.facePreviews.collectAsStateWithLifecycle()
    val job by vm.job.collectAsStateWithLifecycle()
    val jobFrom by vm.jobFrom.collectAsStateWithLifecycle()
    val fileName by vm.fileName.collectAsStateWithLifecycle()
    val link by vm.link.collectAsStateWithLifecycle()
    val setupState by setup.state.collectAsStateWithLifecycle()
    val (phase, retry) = rememberListPhase(link, setupState.isReady, faces != null)
    val connect = rememberConnectAction(setup)
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(FaceFilter.ALL) }
    var grid by rememberSaveable { mutableStateOf(true) }
    var tapped by remember { mutableStateOf<WatchFace?>(null) }
    var deleting by remember { mutableStateOf<WatchFace?>(null) }
    val working = job is FileJob.Working
    val frame = faceFrame(seen.model, setupState.band?.name)
    CollectBandMessages(vm.messages)

    val f = faces
    val shown = f.orEmpty().withIndex().filter { (_, face) ->
        when (filter) {
            FaceFilter.ALL -> true
            FaceFilter.REMOVABLE -> face.canRemove
            FaceFilter.BUILT_IN -> !face.canRemove
        }
    }
    val q = query.trim()
    val matching = if (q.isEmpty()) shown else shown.filter { (_, face) -> faceName(face).contains(q, ignoreCase = true) }
    val columns = faceGridColumns()
    // The open sheet follows the band's list, so it closes if the face goes away.
    LaunchedEffect(f) { tapped = tapped?.let { t -> f?.firstOrNull { it.id == t.id } } }

    PushedScreen(
        title = stringResource(R.string.fa_faces),
        subtitle = f?.let { stringResource(R.string.band_on_band, it.size) },
        onBack = { navigator.back() },
        actions = {
            if (f != null && f.isNotEmpty()) {
                val label = stringResource(if (grid) R.string.fa_view_list else R.string.fa_view_grid)
                Box(
                    Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button) { grid = !grid }
                        .semantics { contentDescription = label },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(if (grid) R.drawable.ic_view_list else R.drawable.ic_grid_view), null, tint = Omb.colors.text)
                }
            }
        },
    ) {
        if (job != FileJob.Idle && jobFrom == Route.Faces) item(key = "job") { JobCard(job, fileName, vm::clearResult) }
        if (phase != ListPhase.READY || f == null) {
            item {
                ListStateCard(stringResource(R.string.fa_faces), phase, onConnect = connect) {
                    vm.refresh()
                    retry()
                }
            }
            return@PushedScreen
        }
        if (f.size > SEARCH_FROM) item(key = "search") { SearchField(query, { query = it }, stringResource(R.string.fa_search_faces)) }
        val removable = f.count { it.canRemove }
        if (removable in 1 until f.size) {
            item(key = "filters") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ChoiceChip(stringResource(R.string.fa_filter_all, f.size), filter == FaceFilter.ALL) { filter = FaceFilter.ALL }
                    ChoiceChip(stringResource(R.string.fa_filter_removable, removable), filter == FaceFilter.REMOVABLE) { filter = FaceFilter.REMOVABLE }
                    ChoiceChip(stringResource(R.string.fa_filter_built_in, f.size - removable), filter == FaceFilter.BUILT_IN) { filter = FaceFilter.BUILT_IN }
                }
            }
        }
        when {
            matching.isEmpty() -> item(key = "faces") { Footnote(stringResource(R.string.fa_no_match), Modifier.padding(top = 8.dp)) }
            // A row at a time, so only the rows on screen decode their previews.
            grid -> faceGrid(matching, columns, previews, frame) { tapped = it }
            else -> item(key = "faces") {
                val anyRemovable = matching.any { it.value.canRemove }
                RowGroup {
                    matching.forEach { (i, face) ->
                        row {
                            FaceRow(
                                face,
                                index = i,
                                preview = previews[face.id],
                                frame = frame,
                                enabled = !working,
                                reserveDelete = anyRemovable,
                                onUse = { vm.setFace(face, Route.Faces) },
                                onDelete = { deleting = face },
                            )
                        }
                    }
                }
            }
        }
        item { Footnote(stringResource(R.string.band_styles_note)) }
    }

    FaceActions(tapped, f.orEmpty(), previews, frame, enabled = !working, from = Route.Faces, vm = vm, confirm = deleting, onConfirm = { deleting = it }) { tapped = null }
}

/** Show search once there are more faces than fit on a screen or two. */
private const val SEARCH_FROM = 9

/** How many faces go in a grid row: three, or more on wide screens (the page is padded by 16 dp each side). */
@Composable
private fun faceGridColumns(): Int {
    val width = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() } - 32.dp
    return (width / 112.dp).toInt().coerceAtLeast(3)
}

/** Faces [columns] to a row, with their names under them; each row is its own item, so it's only composed on screen. */
private fun LazyListScope.faceGrid(faces: List<IndexedValue<WatchFace>>, columns: Int, previews: Map<String, Picture>, frame: FaceFrame, onFace: (WatchFace) -> Unit) {
    val rows = faces.chunked(columns)
    itemsIndexed(rows, key = { _, row -> "faces:" + row.first().value.id }) { n, row ->
        // The page spaces its items 12 dp apart; grid rows sit a little further apart.
        BoxWithConstraints(Modifier.fillMaxWidth().padding(top = if (n == 0) 0.dp else 4.dp)) {
            val cell = maxWidth / columns
            Row {
                row.forEach { (i, face) ->
                    val name = faceName(face)
                    Column(Modifier.width(cell), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        ShelfFace(
                            picture = previews[face.id],
                            current = face.current,
                            swatch = faceSwatch(i, face.current),
                            name = name,
                            width = (cell - 40.dp).coerceAtMost(84.dp),
                            frame = frame,
                            onClick = { onFace(face) },
                        )
                        Text(
                            name,
                            style = Omb.text.meta,
                            color = if (face.current) Omb.colors.primary else Omb.colors.text,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
            }
        }
    }
}
