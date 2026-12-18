package club.touchtech.openmemeband.ui.band

import android.os.SystemClock
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.BundledApp
import club.touchtech.openmemeband.features.FileJob
import club.touchtech.openmemeband.features.MapsNavigation
import club.touchtech.openmemeband.features.Picture
import club.touchtech.openmemeband.features.QrCodes
import club.touchtech.openmemeband.lastSeen
import club.touchtech.openmemeband.protocol.features.BandApp
import club.touchtech.openmemeband.protocol.features.StorageSpace
import club.touchtech.openmemeband.protocol.features.WatchFace
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.Indicator
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbDialog
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.StatusBanner
import club.touchtech.openmemeband.ui.components.Tone
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.setup.SetupViewModel
import club.touchtech.openmemeband.ui.theme.Omb
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

@Composable
fun FacesAppsScreen(vm: FacesAppsViewModel = viewModel(), setup: SetupViewModel = viewModel()) {
    val navigator = nav
    val faces by vm.faces.collectAsStateWithLifecycle()
    val apps by vm.apps.collectAsStateWithLifecycle()
    val job by vm.job.collectAsStateWithLifecycle()
    val jobFrom by vm.jobFrom.collectAsStateWithLifecycle()
    val fileName by vm.fileName.collectAsStateWithLifecycle()
    val bundledNav by vm.bundledNav.collectAsStateWithLifecycle()
    val bundledQr by vm.bundledQr.collectAsStateWithLifecycle()
    val appsUnavailable by vm.bandAppsUnavailable.collectAsStateWithLifecycle()
    val previews by vm.facePreviews.collectAsStateWithLifecycle()
    val appIcons by vm.appIcons.collectAsStateWithLifecycle()
    val storage by vm.storage.collectAsStateWithLifecycle()
    val roomHint by vm.roomHint.collectAsStateWithLifecycle()
    val link by vm.link.collectAsStateWithLifecycle()
    val editMaps by vm.faceEditMaps.collectAsStateWithLifecycle()
    val stylePreviews by vm.stylePreviews.collectAsStateWithLifecycle()
    val editIntroSeen by vm.editIntroSeen.collectAsStateWithLifecycle()
    val jobIsEdit by vm.jobIsEdit.collectAsStateWithLifecycle()
    val seen by androidx.compose.ui.platform.LocalContext.current.lastSeen.value.collectAsStateWithLifecycle()
    val lastBattery = (link as? club.touchtech.openmemeband.data.LinkState.Connected)?.battery?.levelPercent ?: seen.battery
    val setupState by setup.state.collectAsStateWithLifecycle()
    val (phase, retry) = rememberListPhase(link, setupState.isReady, faces != null && apps != null)
    val connect = rememberConnectAction(setup)
    var confirmFace by remember { mutableStateOf<WatchFace?>(null) }
    var confirmApp by remember { mutableStateOf<BandApp?>(null) }
    // The face whose edit sheet is open, by ID, so the sheet follows the band's latest report for it.
    var editId by rememberSaveable { mutableStateOf<String?>(null) }
    val editing = editId?.let { id -> faces?.firstOrNull { it.id == id } }
    val working = job is FileJob.Working
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    // The progress card is at the top; bring it into view when an install starts from further down.
    val installNav: () -> Unit = {
        vm.installBundled(bundledNav, Route.FacesApps)
        scope.launch { list.animateScrollToItem(0) }
    }
    val installQr: () -> Unit = {
        vm.installBundled(bundledQr, Route.FacesApps)
        scope.launch { list.animateScrollToItem(0) }
    }
    CollectBandMessages(vm.messages)

    // Once per visit (not again on rotation): check the list against the band's faces. Before the
    // lists are in, the ones read at connect are on their way and there's nothing to check.
    var checkedFaces by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!checkedFaces) {
            checkedFaces = true
            vm.onOpen()
        }
    }
    // The room left: read once per visit and connection, once the lists are in.
    val ready = phase == ListPhase.READY
    var storageAsked by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(ready) {
        if (!ready) {
            storageAsked = false
        } else if (!storageAsked) {
            storageAsked = true
            vm.refreshStorage()
        }
    }

    val pickFace = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { vm.installFace(it, Route.FacesApps) } }
    val pickApp = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { vm.installApp(it, Route.FacesApps) } }
    val pickEditFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val face = editing
        if (uri != null && face != null) vm.readFaceFile(face, uri)
    }

    PushedScreen(title = stringResource(R.string.band_row_faces), onBack = { navigator.back() }, state = list) {
        if (job != FileJob.Idle && jobFrom == Route.FacesApps) item(key = "job") { JobCard(job, fileName, vm::clearResult, edit = jobIsEdit) }
        val f = faces
        val a = apps
        if (phase != ListPhase.READY || f == null || a == null) {
            item {
                ListStateCard(stringResource(R.string.band_row_faces), phase, onConnect = connect) {
                    vm.refresh()
                    retry()
                }
            }
            return@PushedScreen
        }

        item(key = "faces-head") { ListHeading(stringResource(R.string.fa_faces), stringResource(R.string.band_on_band, f.size)) }
        item(key = "faces") {
            if (f.isEmpty()) {
                Footnote(stringResource(R.string.fa_none))
            } else {
                val anyRemovable = f.any { it.canRemove }
                RowGroup {
                    f.forEachIndexed { i, face ->
                        row {
                            FaceRow(
                                face,
                                index = i,
                                preview = previews[face.id],
                                aspect = faceAspect(seen.model),
                                enabled = !working,
                                reserveDelete = anyRemovable,
                                onUse = { vm.setFace(face, Route.FacesApps) },
                                onDelete = { confirmFace = face },
                                onEdit = if (face.canEdit) {
                                    { editId = face.id }
                                } else {
                                    null
                                },
                            )
                        }
                    }
                }
            }
        }
        item { Footnote(stringResource(R.string.band_styles_note)) }

        item(key = "apps-head") { ListHeading(stringResource(R.string.band_apps_title), null) }
        item(key = "apps") {
            if (a.isEmpty()) {
                Footnote(stringResource(R.string.fa_none))
            } else {
                RowGroup {
                    a.forEach { app ->
                        row {
                            if (app.packageName == MapsNavigation.NAV_APP) {
                                OurAppRow(
                                    app, bundledNav.takeUnless { appsUnavailable }, appIcons[app.packageName], R.drawable.ic_navigation,
                                    name = stringResource(R.string.band_nav_app_name),
                                    sub = stringResource(R.string.band_nav_app_settings),
                                    enabled = !working,
                                    onOpen = { navigator.push(Route.Navigation) },
                                    onUpdate = installNav,
                                )
                            } else if (app.packageName == QrCodes.APP) {
                                OurAppRow(
                                    app, bundledQr.takeUnless { appsUnavailable }, appIcons[app.packageName], R.drawable.ic_qr_code,
                                    name = stringResource(R.string.qrc_title),
                                    sub = stringResource(R.string.qrc_app_open),
                                    enabled = !working,
                                    onOpen = { navigator.push(Route.QrCodes) },
                                    onUpdate = installQr,
                                )
                            } else {
                                AppRow(app, appIcons[app.packageName], enabled = !working) { confirmApp = app }
                            }
                        }
                    }
                }
            }
        }
        val suggestNav = !appsUnavailable && bundledNav != null && a.none { it.packageName == MapsNavigation.NAV_APP }
        val suggestQr = !appsUnavailable && bundledQr != null && a.none { it.packageName == QrCodes.APP }
        if (appsUnavailable) {
            item(key = "apps-unavailable") {
                StatusBanner(
                    Tone.INFO,
                    Indicator.DASHED,
                    stringResource(R.string.band_apps_unavailable_title),
                    stringResource(R.string.band_apps_unavailable_body),
                    null,
                    {},
                )
            }
        }
        if (suggestNav || suggestQr) {
            item(key = "suggested-head") { SectionTitle(stringResource(R.string.band_suggested)) }
            item(key = "suggested") {
                RowGroup {
                    if (suggestNav) row {
                        SuggestedAppRow(
                            stringResource(R.string.band_nav_app_name), stringResource(R.string.band_nav_app_desc),
                            appIcons[MapsNavigation.NAV_APP], R.drawable.ic_navigation, enabled = !working, onInstall = installNav,
                        )
                    }
                    if (suggestQr) row {
                        SuggestedAppRow(
                            stringResource(R.string.qrc_title), stringResource(R.string.qrc_app_desc),
                            appIcons[QrCodes.APP], R.drawable.ic_qr_code, enabled = !working, onInstall = installQr,
                        )
                    }
                }
            }
        }
        item(key = "install") {
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PillButton(
                    stringResource(R.string.band_install_face),
                    { pickFace.launch(arrayOf("*/*")) },
                    Modifier.weight(1f),
                    large = true,
                    enabled = !working,
                    icon = R.drawable.ic_upload_file,
                )
                if (!appsUnavailable) {
                    PillButton(
                        stringResource(R.string.band_install_app),
                        { pickApp.launch(arrayOf("*/*")) },
                        Modifier.weight(1f),
                        style = PillStyle.OUTLINED,
                        large = true,
                        enabled = !working,
                        icon = R.drawable.ic_upload_file,
                        content = Omb.colors.primary,
                    )
                }
            }
        }
        storage?.let { space -> item(key = "storage") { StorageLine(space) } }
        // Only when the band is low: big files need it above about 20 %.
        if ((lastBattery ?: 100) < 30) item(key = "battery") {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(horizontal = 4.dp)) {
                Icon(painterResource(R.drawable.ic_battery_charging), null, Modifier.size(16.dp), tint = Omb.colors.textSecondary)
                Text(stringResource(R.string.band_battery_note), style = Omb.text.meta.copy(fontWeight = Omb.text.rowSub.fontWeight), color = Omb.colors.textSecondary)
            }
        }
    }

    // Each time a sheet opens: read that face again, so it shows what the band has now.
    LaunchedEffect(editId) { editing?.let(vm::onEditOpen) }
    editing?.let { face ->
        val name = faceName(face)
        FaceEditSheet(
            face = face,
            map = editMaps[face.id],
            stylePreviews = stylePreviews[face.id].orEmpty(),
            aspect = faceAspect(seen.model),
            introSeen = editIntroSeen,
            enabled = !working && link is club.touchtech.openmemeband.data.LinkState.Connected,
            onIntroDone = vm::editIntroDone,
            onPickFile = { pickEditFile.launch(arrayOf("*/*")) },
            onChoices = vm::logEditChoices,
            onSend = { edit ->
                vm.editFace(face, edit, name, Route.FacesApps)
                editId = null
                scope.launch { list.animateScrollToItem(0) }
            },
            onDismiss = { editId = null },
        )
    }
    confirmFace?.let { face ->
        ConfirmDialog(
            question = stringResource(R.string.fa_delete_face_q, faceName(face)),
            confirm = stringResource(R.string.alarms_delete),
            onConfirm = {
                vm.deleteFace(face, Route.FacesApps)
                confirmFace = null
            },
            onDismiss = { confirmFace = null },
        )
    }
    roomHint?.let { hint ->
        RoomHintDialog(hint, onInstall = { vm.installAnyway(Route.FacesApps) }, onDismiss = vm::dismissRoomHint)
    }
    confirmApp?.let { app ->
        ConfirmDialog(
            question = stringResource(R.string.fa_remove_app_q, app.name.ifBlank { app.packageName }),
            confirm = stringResource(R.string.fa_remove),
            onConfirm = {
                vm.uninstallApp(app, Route.FacesApps)
                confirmApp = null
            },
            onDismiss = { confirmApp = null },
        )
    }
}

/** "1.2 MB free of 8 MB on the band", under the install buttons; shown only once the band has said. */
@Composable
private fun StorageLine(space: StorageSpace) {
    val context = LocalContext.current
    val free = Formatter.formatShortFileSize(context, space.free)
    val total = Formatter.formatShortFileSize(context, space.total)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(horizontal = 4.dp)) {
        Icon(painterResource(R.drawable.ic_sd_storage), null, Modifier.size(16.dp), tint = Omb.colors.textSecondary)
        Text(
            stringResource(R.string.band_storage_free, free, total),
            style = Omb.text.meta.copy(fontWeight = Omb.text.rowSub.fontWeight),
            color = Omb.colors.textSecondary,
        )
    }
}

/**
 * The picked file looks bigger than the room the band says it has left. Same advice as when the
 * band refuses for lack of room, plus the sizes; the band has the last word, so it can go ahead.
 */
@Composable
private fun RoomHintDialog(hint: RoomHint, onInstall: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    OmbDialog(
        onDismiss = onDismiss,
        title = { Text(stringResource(R.string.band_room_title)) },
        confirmButton = { PillButton(stringResource(R.string.band_install_anyway), onInstall, style = PillStyle.TEXT, content = Omb.colors.primary) },
        dismissButton = { PillButton(stringResource(R.string.cancel), onDismiss, style = PillStyle.TEXT) },
    ) {
        Text(stringResource(if (hint.app) R.string.band_app_no_space else R.string.band_face_no_space), style = Omb.text.body, color = Omb.colors.text)
        Text(
            stringResource(R.string.band_room_sizes, Formatter.formatShortFileSize(context, hint.size), Formatter.formatShortFileSize(context, hint.free)),
            style = Omb.text.body,
            color = Omb.colors.textSecondary,
        )
    }
}

@Composable
private fun ListHeading(title: String, count: String?) {
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title.uppercase(), style = Omb.text.eyebrow, color = Omb.colors.primary, modifier = Modifier.weight(1f))
        if (count != null) Text(count, style = Omb.text.meta, color = Omb.colors.textSecondary)
    }
}

/**
 * Install progress, or how the last install went. A finished result clears itself: its colour
 * drains from right to left as the timer runs (longer for a failure, and as long as the phone's
 * accessibility settings ask for), and the X clears it straight away.
 */
@Composable
internal fun JobCard(job: FileJob, fileName: String?, onClear: () -> Unit, edit: Boolean = false) {
    val c = Omb.colors
    val (bg, fg) = when (job) {
        is FileJob.Failed -> c.roseContainer to c.onRoseContainer
        is FileJob.Done -> c.mintContainer to c.onMintContainer
        else -> c.primaryContainer to c.onPrimaryContainer
    }
    val finished = job as? FileJob.Finished
    val a11y = LocalAccessibilityManager.current
    val base = if (job is FileJob.Failed) FAILED_SHOWN_MS else DONE_SHOWN_MS
    val total = a11y?.calculateRecommendedTimeoutMillis(base, containsIcons = true, containsText = true, containsControls = true) ?: base
    // A setting that asks for very long timeouts means: let me close it myself.
    val timed = finished != null && total <= MAX_AUTO_MS
    // The timer runs from when the result came in, so leaving the screen and coming back doesn't restart it.
    val remaining = if (timed) total - (SystemClock.elapsedRealtime() - finished!!.at) else total
    val left = remember(job) { Animatable((remaining.toFloat() / total).coerceIn(0f, 1f)) }
    val clear by rememberUpdatedState(onClear)
    LaunchedEffect(job) {
        if (!timed) return@LaunchedEffect
        if (remaining > 0) left.animateTo(0f, tween(remaining.toInt(), easing = LinearEasing))
        clear()
    }
    // Ran out while you were elsewhere: it's going, so don't flash it.
    if (timed && remaining <= 0) return
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .drawBehind {
                if (finished != null) {
                    drawRect(bg.copy(alpha = DRAINED_ALPHA))
                    drawRect(bg, size = Size(size.width * left.value, size.height))
                } else {
                    drawRect(bg)
                }
            }
            .padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                val title = when {
                    edit -> when (job) {
                        is FileJob.Working -> fileName?.let { stringResource(R.string.fe_editing, it) } ?: stringResource(R.string.fe_editing_face)
                        is FileJob.Done -> stringResource(R.string.fe_edited)
                        is FileJob.Failed -> stringResource(R.string.fe_edit_failed)
                        FileJob.Idle -> ""
                    }
                    else -> when (job) {
                        is FileJob.Working -> fileName?.let { stringResource(R.string.band_installing_named, it) } ?: stringResource(R.string.band_installing)
                        is FileJob.Done -> stringResource(R.string.band_install_done)
                        is FileJob.Failed -> stringResource(R.string.band_install_failed)
                        FileJob.Idle -> ""
                    }
                }
                Text(title, style = Omb.text.rowTitle, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val sub = when (job) {
                    is FileJob.Working -> job.progress?.let { stringResource(R.string.band_step_percent, job.step, (it * 100).roundToInt()) } ?: job.step
                    is FileJob.Done -> job.message
                    is FileJob.Failed -> job.message
                    FileJob.Idle -> ""
                }
                Text(sub, style = Omb.text.rowSub.copy(fontWeight = Omb.text.chip.fontWeight), color = fg)
            }
            if (job !is FileJob.Working) {
                val clear = stringResource(R.string.band_clear)
                Box(
                    Modifier.size(40.dp).clip(CircleShape).background(c.surface).clickable(role = Role.Button, onClick = onClear).semantics { contentDescription = clear },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(R.drawable.ic_close), null, Modifier.size(20.dp), tint = c.text)
                }
            }
        }
        if (job is FileJob.Working) ProgressBar(job.progress, c.primary, c.surface)
    }
}

private const val DONE_SHOWN_MS = 6_000L
private const val FAILED_SHOWN_MS = 10_000L
private const val MAX_AUTO_MS = 120_000L

/** How much of a result card's colour stays once its timer has drained it. */
private const val DRAINED_ALPHA = 0.4f

/** A rounded progress bar; with no progress known it shows a short sliver. */
@Composable
private fun ProgressBar(progress: Float?, fill: Color, track: Color) {
    Box(Modifier.fillMaxWidth().padding(end = 4.dp).height(8.dp).clip(CircleShape).background(track)) {
        Box(Modifier.fillMaxWidth((progress ?: 0.08f).coerceIn(0.04f, 1f)).height(8.dp).clip(CircleShape).background(fill))
    }
}

/** The colour of a face with no preview: primary for the current one, else cycling. */
@Composable
internal fun faceSwatch(index: Int, current: Boolean): Color {
    val c = Omb.colors
    if (current) return c.primary
    val swatches = listOf(c.mintContainer, c.sunContainer, c.roseContainer, c.primaryContainer)
    return swatches[index % swatches.size]
}

@Composable
private fun FaceRow(
    face: WatchFace,
    index: Int,
    preview: Picture?,
    aspect: Float,
    enabled: Boolean,
    reserveDelete: Boolean,
    onUse: () -> Unit,
    onDelete: () -> Unit,
    onEdit: (() -> Unit)?,
) {
    val c = Omb.colors
    val swatch = faceSwatch(index, face.current)
    val name = faceName(face)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 84.dp).padding(start = 14.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // A little band: the preview from the face's own file, or just its colour.
        FaceThumb(
            picture = preview,
            current = face.current,
            swatch = swatch,
            contentDescription = stringResource(R.string.band_preview_of, name),
            aspect = aspect,
        )
        Column(Modifier.weight(1f)) {
            Text(name, style = Omb.text.rowTitle, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val sub = when {
                face.current -> stringResource(R.string.band_current_face)
                face.name.isBlank() -> stringResource(R.string.band_face_no_name)
                !face.canRemove -> stringResource(R.string.band_built_in)
                else -> null
            }
            if (sub != null) Text(sub, style = Omb.text.rowSub, color = c.textSecondary)
        }
        if (onEdit != null) RowIconButton(R.drawable.ic_edit, stringResource(R.string.fe_edit_named, name), enabled, onEdit)
        if (face.current) {
            Row(
                Modifier.height(32.dp).clip(CircleShape).background(c.primary).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(painterResource(R.drawable.ic_check), null, Modifier.size(16.dp), tint = c.onPrimary)
                Text(stringResource(R.string.band_in_use), style = Omb.text.chip, color = c.onPrimary)
            }
        } else {
            PillButton(stringResource(R.string.fa_use), onUse, Modifier.height(32.dp), style = PillStyle.OUTLINED, enabled = enabled, content = c.primary)
            if (face.canRemove) {
                TrashButton(stringResource(R.string.alarms_delete), enabled, onDelete)
            } else if (reserveDelete) {
                Spacer(Modifier.size(44.dp))
            }
        }
    }
}

@Composable
private fun AppRow(app: BandApp, icon: Picture?, enabled: Boolean, onRemove: () -> Unit) {
    val c = Omb.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 68.dp).padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Only apps installed from a file through this app have an icon we know; the rest get a tile.
        AppIcon(icon) { IconTile(R.drawable.ic_apps) }
        Column(Modifier.weight(1f)) {
            Text(app.name.ifBlank { app.packageName }, style = Omb.text.rowTitle, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                app.packageName + (app.versionCode?.let { " · v$it" } ?: ""),
                style = Omb.text.rowSub,
                color = c.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (app.canRemove) {
            TrashButton(stringResource(R.string.fa_remove), enabled, onRemove)
        } else {
            Box(Modifier.padding(end = 8.dp)) {
                IconChip(stringResource(R.string.band_built_in), R.drawable.ic_lock, c.surface, c.text, height = 28)
            }
        }
    }
}

/** True when the band's copy of one of our apps is older than the one inside this APK. */
internal fun navUpdateAvailable(installed: BandApp?, bundled: BundledApp?): Boolean {
    val have = installed?.versionCode ?: return false
    return bundled != null && have < bundled.manifest.versionCode
}

/** One of our own band apps: opens its screen; offers Update when this APK carries a newer one. */
@Composable
private fun OurAppRow(
    app: BandApp,
    bundled: BundledApp?,
    icon: Picture?,
    @DrawableRes fallback: Int,
    name: String,
    sub: String,
    enabled: Boolean,
    onOpen: () -> Unit,
    onUpdate: () -> Unit,
) {
    val c = Omb.colors
    val update = navUpdateAvailable(app, bundled)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 68.dp)
            .clickable(onClick = onOpen)
            .padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AppIcon(icon) { IconTile(fallback) }
        Column(Modifier.weight(1f)) {
            Text(app.name.ifBlank { name }, style = Omb.text.rowTitle, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                if (update && bundled != null) stringResource(R.string.band_nav_app_update, bundled.manifest.versionName) else sub,
                style = Omb.text.rowSub,
                color = c.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (update) {
            PillButton(stringResource(R.string.band_update), onUpdate, enabled = enabled, icon = R.drawable.ic_sync)
        } else {
            Icon(painterResource(R.drawable.ic_chevron_right), null, tint = c.textSecondary)
        }
    }
}

/** "Suggested: Navigate" with Install, while the band doesn't have it. */
@Composable
private fun SuggestedAppRow(name: String, desc: String, icon: Picture?, @DrawableRes fallback: Int, enabled: Boolean, onInstall: () -> Unit) {
    ListRow(
        title = name,
        subtitle = desc,
        leading = { AppIcon(icon) { IconTile(fallback) } },
        trailing = { PillButton(stringResource(R.string.band_install), onInstall, enabled = enabled, icon = R.drawable.ic_upload_file) },
    )
}

@Composable
private fun TrashButton(label: String, enabled: Boolean, onClick: () -> Unit) = RowIconButton(R.drawable.ic_delete_outline, label, enabled, onClick)

/** A 44 dp round icon button at the end of a row. */
@Composable
private fun RowIconButton(@DrawableRes icon: Int, label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(44.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), null, Modifier.size(22.dp), tint = Omb.colors.text.copy(alpha = if (enabled) 1f else 0.4f))
    }
}
