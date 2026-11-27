package club.touchtech.openmemeband.ui.band

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import club.touchtech.openmemeband.features.Picture
import club.touchtech.openmemeband.features.MapsNavigation
import club.touchtech.openmemeband.protocol.features.BandApp
import club.touchtech.openmemeband.protocol.features.WatchFace
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.setup.SetupViewModel
import club.touchtech.openmemeband.ui.theme.Omb
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun FacesAppsScreen(vm: FacesAppsViewModel = viewModel(), setup: SetupViewModel = viewModel()) {
    val navigator = nav
    val faces by vm.faces.collectAsStateWithLifecycle()
    val apps by vm.apps.collectAsStateWithLifecycle()
    val job by vm.job.collectAsStateWithLifecycle()
    val fileName by vm.fileName.collectAsStateWithLifecycle()
    val bundledNav by vm.bundledNav.collectAsStateWithLifecycle()
    val previews by vm.facePreviews.collectAsStateWithLifecycle()
    val appIcons by vm.appIcons.collectAsStateWithLifecycle()
    // The face whose tile was tapped, while the file picker is open for it.
    var previewFor by rememberSaveable { mutableStateOf<String?>(null) }
    val link by vm.link.collectAsStateWithLifecycle()
    val setupState by setup.state.collectAsStateWithLifecycle()
    val (phase, retry) = rememberListPhase(link, setupState.isReady, faces != null && apps != null)
    val connect = rememberConnectAction(setup)
    var confirmFace by remember { mutableStateOf<WatchFace?>(null) }
    var confirmApp by remember { mutableStateOf<BandApp?>(null) }
    val working = job is FileJob.Working
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    // The progress card is at the top; bring it into view when an install starts from further down.
    val installNav: () -> Unit = {
        vm.installBundledNav()
        scope.launch { list.animateScrollToItem(0) }
    }
    CollectBandMessages(vm.messages)

    val pickFace = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(vm::installFace) }
    val pickApp = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(vm::installApp) }
    val pickPreview = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val face = faces?.firstOrNull { it.id == previewFor }
        previewFor = null
        if (uri != null && face != null) vm.addPreview(face, uri)
    }

    PushedScreen(title = stringResource(R.string.band_row_faces), onBack = { navigator.back() }, state = list) {
        if (job != FileJob.Idle) item(key = "job") { JobCard(job, fileName, vm::clearResult) }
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
                RowGroup {
                    f.forEachIndexed { i, face ->
                        row {
                            FaceRow(
                                face,
                                index = i,
                                preview = previews[face.id],
                                enabled = !working,
                                onUse = { vm.setFace(face) },
                                onDelete = { confirmFace = face },
                                // Built-in faces have no file anyone could pick.
                                onAddPreview = if (face.canRemove) {
                                    {
                                        previewFor = face.id
                                        pickPreview.launch(arrayOf("*/*"))
                                    }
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
        if (f.any { it.canRemove && it.id !in previews }) item(key = "preview-hint") { Footnote(stringResource(R.string.band_preview_hint)) }

        item(key = "apps-head") { ListHeading(stringResource(R.string.band_apps_title), null) }
        item(key = "apps") {
            if (a.isEmpty()) {
                Footnote(stringResource(R.string.fa_none))
            } else {
                RowGroup {
                    a.forEach { app ->
                        row {
                            if (app.packageName == MapsNavigation.NAV_APP) {
                                NavAppRow(app, bundledNav, appIcons[app.packageName], enabled = !working, onOpen = { navigator.push(Route.Navigation) }, onUpdate = installNav)
                            } else {
                                AppRow(app, appIcons[app.packageName], enabled = !working) { confirmApp = app }
                            }
                        }
                    }
                }
            }
        }
        val bundled = bundledNav
        if (bundled != null && a.none { it.packageName == MapsNavigation.NAV_APP }) {
            item(key = "suggested-head") { SectionTitle(stringResource(R.string.band_suggested)) }
            item(key = "suggested") {
                RowGroup { row { SuggestedNavRow(appIcons[MapsNavigation.NAV_APP], enabled = !working, onInstall = installNav) } }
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
        item(key = "battery") {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(horizontal = 4.dp)) {
                Icon(painterResource(R.drawable.ic_battery_charging), null, Modifier.size(16.dp), tint = Omb.colors.textSecondary)
                Text(stringResource(R.string.band_battery_note), style = Omb.text.meta.copy(fontWeight = Omb.text.rowSub.fontWeight), color = Omb.colors.textSecondary)
            }
        }
    }

    confirmFace?.let { face ->
        ConfirmDialog(
            question = stringResource(R.string.fa_delete_face_q, faceName(face)),
            confirm = stringResource(R.string.alarms_delete),
            onConfirm = {
                vm.deleteFace(face)
                confirmFace = null
            },
            onDismiss = { confirmFace = null },
        )
    }
    confirmApp?.let { app ->
        ConfirmDialog(
            question = stringResource(R.string.fa_remove_app_q, app.name.ifBlank { app.packageName }),
            confirm = stringResource(R.string.fa_remove),
            onConfirm = {
                vm.uninstallApp(app)
                confirmApp = null
            },
            onDismiss = { confirmApp = null },
        )
    }
}

@Composable
private fun ListHeading(title: String, count: String?) {
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = Omb.text.cardTitle.copy(fontSize = 20.sp), color = Omb.colors.text, modifier = Modifier.weight(1f))
        if (count != null) Text(count, style = Omb.text.rowSub, color = Omb.colors.textSecondary)
    }
}

/** Install progress, or how the last install went, with an X to clear a finished result. */
@Composable
internal fun JobCard(job: FileJob, fileName: String?, onClear: () -> Unit) {
    val c = Omb.colors
    val (bg, fg) = when (job) {
        is FileJob.Failed -> c.roseContainer to c.onRoseContainer
        is FileJob.Done -> c.mintContainer to c.onMintContainer
        else -> c.primaryContainer to c.onPrimaryContainer
    }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(bg).padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                val title = when (job) {
                    is FileJob.Working -> fileName?.let { stringResource(R.string.band_installing_named, it) } ?: stringResource(R.string.band_installing)
                    is FileJob.Done -> stringResource(R.string.band_install_done)
                    is FileJob.Failed -> stringResource(R.string.band_install_failed)
                    FileJob.Idle -> ""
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

/** A rounded progress bar; with no progress known it shows a short sliver. */
@Composable
private fun ProgressBar(progress: Float?, fill: Color, track: Color) {
    Box(Modifier.fillMaxWidth().padding(end = 4.dp).height(8.dp).clip(CircleShape).background(track)) {
        Box(Modifier.fillMaxWidth((progress ?: 0.08f).coerceIn(0.04f, 1f)).height(8.dp).clip(CircleShape).background(fill))
    }
}

/** The swatch (and its glyph colour) for a face with no preview: primary for the current one, else cycling. */
@Composable
internal fun faceSwatch(index: Int, current: Boolean): Pair<Color, Color> {
    val c = Omb.colors
    if (current) return c.primary to c.onPrimary
    val swatches = listOf(
        c.mintContainer to c.onMintContainer,
        c.sunContainer to c.onSunContainer,
        c.roseContainer to c.onRoseContainer,
        c.primaryContainer to c.onPrimaryContainer,
    )
    return swatches[index % swatches.size]
}

@Composable
private fun FaceRow(
    face: WatchFace,
    index: Int,
    preview: Picture?,
    enabled: Boolean,
    onUse: () -> Unit,
    onDelete: () -> Unit,
    onAddPreview: (() -> Unit)?,
) {
    val c = Omb.colors
    val (swatch, onSwatch) = faceSwatch(index, face.current)
    val name = faceName(face)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 84.dp).padding(start = 14.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // A little band: the face's preview, or its colour and initial. Tapping it adds a preview from the .bin.
        FaceThumb(
            name = face.name,
            picture = preview,
            current = face.current,
            swatch = swatch,
            onSwatch = onSwatch,
            contentDescription = stringResource(R.string.band_preview_of, name),
            onClickLabel = stringResource(R.string.band_preview_add),
            onClick = onAddPreview?.takeIf { enabled },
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
            if (face.canRemove) TrashButton(stringResource(R.string.alarms_delete), enabled, onDelete)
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

/** True when the band's Navigate is older than the one inside this APK. */
internal fun navUpdateAvailable(installed: BandApp?, bundled: BundledApp?): Boolean {
    val have = installed?.versionCode ?: return false
    return bundled != null && have < bundled.manifest.versionCode
}

/** Navigate on the band: opens its settings; offers Update when this APK carries a newer one. */
@Composable
private fun NavAppRow(app: BandApp, bundled: BundledApp?, icon: Picture?, enabled: Boolean, onOpen: () -> Unit, onUpdate: () -> Unit) {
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
        AppIcon(icon) { IconTile(R.drawable.ic_navigation) }
        Column(Modifier.weight(1f)) {
            Text(app.name.ifBlank { stringResource(R.string.band_nav_app_name) }, style = Omb.text.rowTitle, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                if (update && bundled != null) stringResource(R.string.band_nav_app_update, bundled.manifest.versionName) else stringResource(R.string.band_nav_app_settings),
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
private fun SuggestedNavRow(icon: Picture?, enabled: Boolean, onInstall: () -> Unit) {
    ListRow(
        title = stringResource(R.string.band_nav_app_name),
        subtitle = stringResource(R.string.band_nav_app_desc),
        leading = { AppIcon(icon) { IconTile(R.drawable.ic_navigation) } },
        trailing = { PillButton(stringResource(R.string.band_install), onInstall, enabled = enabled, icon = R.drawable.ic_upload_file) },
    )
}

@Composable
private fun TrashButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(44.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(R.drawable.ic_delete_outline), null, Modifier.size(22.dp), tint = Omb.colors.text.copy(alpha = if (enabled) 1f else 0.4f))
    }
}
