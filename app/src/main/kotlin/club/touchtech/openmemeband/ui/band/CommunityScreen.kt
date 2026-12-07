package club.touchtech.openmemeband.ui.band

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features.FileJob
import club.touchtech.openmemeband.features.Picture
import club.touchtech.openmemeband.protocol.features.FaceStore
import club.touchtech.openmemeband.protocol.features.StoreFace
import club.touchtech.openmemeband.protocol.features.StoreInstallState
import club.touchtech.openmemeband.protocol.features.StoreReportReason
import club.touchtech.openmemeband.ui.components.BandCard
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.InfoChip
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PermissionSheetContent
import club.touchtech.openmemeband.ui.components.PermissionSpec
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb

private const val COLUMNS = 3

/** Community faces: a grid of the store's faces, after a one-time opt-in. */
@Composable
fun CommunityScreen(vm: CommunityViewModel = viewModel()) {
    val navigator = nav
    val enabled by vm.enabled.collectAsStateWithLifecycle()
    val state by vm.catalog.collectAsStateWithLifecycle()
    val faces by vm.visible.collectAsStateWithLifecycle()
    val tags by vm.tags.collectAsStateWithLifecycle()
    val query by vm.query.collectAsStateWithLifecycle()
    val tag by vm.tag.collectAsStateWithLifecycle()
    val job by vm.job.collectAsStateWithLifecycle()
    val fileName by vm.fileName.collectAsStateWithLifecycle()
    val onBand by vm.onBand.collectAsStateWithLifecycle()
    CollectBandMessages(vm.messages)

    PushedScreen(
        title = stringResource(R.string.store_title),
        onBack = { navigator.back() },
        actions = { if (enabled) RoundIconButton(R.drawable.ic_refresh, stringResource(R.string.store_refresh), enabled = !state.loading, onClick = vm::refresh) },
    ) {
        if (!enabled) {
            item(key = "optin") { OptIn(onAllow = { vm.setEnabled(true) }, onLater = { navigator.back() }) }
            return@PushedScreen
        }
        if (job != FileJob.Idle) item(key = "job") { JobCard(job, fileName, vm::clearResult) }
        val catalog = state.catalog
        if (catalog == null) {
            item(key = "state") {
                BandCard(stringResource(R.string.store_title), where = null) {
                    if (state.failed) {
                        ListRow(
                            title = stringResource(R.string.store_failed_title),
                            subtitle = stringResource(R.string.store_failed_sub),
                            trailing = { PillButton(stringResource(R.string.store_retry), vm::refresh) },
                        )
                    } else {
                        ListRow(title = stringResource(R.string.store_loading))
                    }
                }
            }
            return@PushedScreen
        }
        if (state.failed) item(key = "offline") { Footnote(stringResource(R.string.store_offline_note)) }
        if (catalog.faces.isNotEmpty()) {
            item(key = "search") { SearchField(query, stringResource(R.string.store_search), vm::setQuery) }
            if (tags.size > 1) item(key = "tags") { TagRow(tags, tag, vm::setTag) }
        }
        if (faces.isEmpty()) {
            item(key = "none") { Footnote(stringResource(if (catalog.faces.isEmpty()) R.string.store_empty else R.string.store_no_match)) }
        }
        faces.chunked(COLUMNS).forEach { row ->
            item(key = "row-" + row.first().slug) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { face ->
                        FaceCell(
                            face,
                            onBand?.let { FaceStore.state(face, it) },
                            vm,
                            Modifier.weight(1f),
                        ) { navigator.push(Route.CommunityFace(face.slug)) }
                    }
                    repeat(COLUMNS - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        item(key = "checked") { Footnote(stringResource(R.string.store_checked_note)) }
    }
}

/** One store face: details, style previews, install or update, report. */
@Composable
fun CommunityFaceScreen(slug: String, vm: CommunityViewModel = viewModel()) {
    val navigator = nav
    val state by vm.catalog.collectAsStateWithLifecycle()
    val job by vm.job.collectAsStateWithLifecycle()
    val fileName by vm.fileName.collectAsStateWithLifecycle()
    val onBand by vm.onBand.collectAsStateWithLifecycle()
    val link by vm.link.collectAsStateWithLifecycle()
    val face = remember(state, slug) { vm.face(slug) }
    var reporting by rememberSaveable { mutableStateOf(false) }
    CollectBandMessages(vm.messages)

    PushedScreen(
        title = face?.name ?: stringResource(R.string.store_title),
        subtitle = face?.authorName?.takeIf { it.isNotBlank() }?.let { stringResource(R.string.store_by, it) },
        onBack = { navigator.back() },
    ) {
        if (face == null) {
            item(key = "gone") { Footnote(stringResource(R.string.store_gone)) }
            return@PushedScreen
        }
        if (job != FileJob.Idle) item(key = "job") { JobCard(job, fileName, vm::clearResult) }
        item(key = "previews") { PreviewPager(face, vm) }
        item(key = "action") {
            val install = onBand?.let { FaceStore.state(face, it) } ?: StoreInstallState.NOT_INSTALLED
            val connected = link is LinkState.Connected
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (install == StoreInstallState.INSTALLED) {
                    PillButton(stringResource(R.string.store_installed), {}, Modifier.fillMaxWidth(), large = true, enabled = false, icon = R.drawable.ic_check)
                } else {
                    PillButton(
                        stringResource(if (install == StoreInstallState.UPDATE) R.string.store_update else R.string.store_install),
                        { vm.install(face) },
                        Modifier.fillMaxWidth(),
                        large = true,
                        enabled = connected && job !is FileJob.Working,
                        icon = if (install == StoreInstallState.UPDATE) R.drawable.ic_sync else R.drawable.ic_download,
                    )
                }
                when {
                    !connected && install != StoreInstallState.INSTALLED -> Footnote(stringResource(R.string.store_connect_first))
                    install == StoreInstallState.UPDATE -> Footnote(stringResource(R.string.store_update_note))
                }
            }
        }
        if (face.description.isNotBlank()) {
            item(key = "desc") { Text(face.description, style = Omb.text.body, color = Omb.colors.text, modifier = Modifier.padding(horizontal = 4.dp)) }
        }
        item(key = "facts") { Facts(face, tagsOnly = false) }
        if (face.tags.isNotEmpty()) item(key = "tags") { Facts(face, tagsOnly = true) }
        item(key = "report") {
            PillButton(stringResource(R.string.store_report), { reporting = true }, style = PillStyle.TEXT, icon = R.drawable.ic_flag)
        }
    }

    if (reporting && face != null) {
        ReportSheet(
            onSend = { reason, note ->
                vm.report(face, reason, note)
                reporting = false
            },
            onDismiss = { reporting = false },
        )
    }
}

// ------------------------------------------------------------------ Parts

@Composable
private fun OptIn(onAllow: () -> Unit, onLater: () -> Unit) {
    val spec = PermissionSpec(
        icon = R.drawable.ic_public,
        eyebrow = stringResource(R.string.store_optin_eyebrow),
        title = stringResource(R.string.store_optin_title),
        body = stringResource(R.string.store_optin_body),
        reasons = listOf(
            stringResource(R.string.store_optin_reason_previews),
            stringResource(R.string.store_optin_reason_install),
            stringResource(R.string.store_optin_reason_update),
        ),
        privacy = stringResource(R.string.store_optin_privacy),
        allowLabel = stringResource(R.string.store_optin_allow),
        laterLabel = stringResource(R.string.store_optin_later),
    )
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        PermissionSheetContent(spec, onAllow = onAllow, onLater = onLater)
    }
}

/** A store preview, downloaded once and then read from the phone's cache. */
@Composable
private fun rememberStorePicture(url: String?, vm: CommunityViewModel): Picture? {
    val picture by produceState<Picture?>(null, url) { value = url?.let { vm.preview(it) } }
    return picture
}

@Composable
private fun FaceCell(face: StoreFace, install: StoreInstallState?, vm: CommunityViewModel, modifier: Modifier, onOpen: () -> Unit) {
    val c = Omb.colors
    Column(
        modifier
            .clip(RoundedCornerShape(24.dp))
            .background(c.surfaceContainer)
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(start = 8.dp, end = 8.dp, top = 12.dp, bottom = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        FaceThumb(
            picture = rememberStorePicture(face.previews.firstOrNull(), vm),
            current = false,
            swatch = c.surface,
            screenWidth = 64.dp,
            contentDescription = stringResource(R.string.band_preview_of, face.name),
        )
        Text(face.name, style = Omb.text.chip, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        when (install) {
            StoreInstallState.INSTALLED -> IconChip(stringResource(R.string.store_badge_installed), R.drawable.ic_check, c.mintContainer, c.onMintContainer)
            StoreInstallState.UPDATE -> IconChip(stringResource(R.string.store_badge_update), R.drawable.ic_sync, c.primary, c.onPrimary)
            else -> if (face.authorName.isNotBlank()) {
                Text(face.authorName, style = Omb.text.meta, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            }
        }
    }
}

/** Every style's preview, then the AOD one, as a swipeable band. */
@Composable
private fun PreviewPager(face: StoreFace, vm: CommunityViewModel) {
    val c = Omb.colors
    val aod = stringResource(R.string.store_aod)
    val pages = face.previews.mapIndexed { i, url -> url to face.styles.getOrNull(i).orEmpty() } +
        listOfNotNull(face.aodPreview?.let { it to aod })
    val pager = rememberPagerState { pages.size.coerceAtLeast(1) }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(32.dp)).background(c.surfaceContainer).padding(vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        HorizontalPager(pager, Modifier.fillMaxWidth()) { i ->
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                FaceThumb(
                    picture = rememberStorePicture(pages.getOrNull(i)?.first, vm),
                    current = false,
                    swatch = c.surface,
                    screenWidth = 140.dp,
                    contentDescription = stringResource(R.string.band_preview_of, face.name),
                )
            }
        }
        val label = pages.getOrNull(pager.currentPage)?.second.orEmpty()
        if (label.isNotBlank()) Text(label, style = Omb.text.rowTitle, color = c.text)
        if (pages.size > 1) {
            val of = stringResource(R.string.store_page_of, pager.currentPage + 1, pages.size)
            Row(Modifier.semantics { contentDescription = of }, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                repeat(pages.size) { i ->
                    Box(Modifier.size(if (i == pager.currentPage) 8.dp else 6.dp).clip(CircleShape).background(if (i == pager.currentPage) c.primary else c.textSecondary.copy(alpha = 0.4f)))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Facts(face: StoreFace, tagsOnly: Boolean) {
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val chip = Omb.colors.surfaceContainer
        if (tagsOnly) {
            face.tags.forEach { InfoChip("#$it", container = chip) }
        } else {
            if (face.version.isNotBlank()) InfoChip(stringResource(R.string.store_fact_version) + " " + face.version, container = chip)
            InfoChip(sizeText(face.size), container = chip)
            if (face.styles.size > 1) InfoChip(stringResource(R.string.store_fact_styles) + " " + face.styles.size, container = chip)
            if (face.license.isNotBlank()) InfoChip(stringResource(R.string.store_fact_licence) + " " + face.license, container = chip)
        }
    }
}

@Composable
private fun sizeText(bytes: Long): String =
    if (bytes >= 1024 * 1024) {
        stringResource(R.string.store_size_mb, bytes / (1024.0 * 1024.0))
    } else {
        stringResource(R.string.store_size_kb, ((bytes + 1023) / 1024).toInt())
    }

@Composable
private fun TagRow(tags: List<String>, selected: String?, onSelect: (String?) -> Unit) {
    val c = Omb.colors
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val options = listOf<String?>(null) + tags
        options.forEach { t ->
            val on = t == selected
            PillButton(
                t ?: stringResource(R.string.store_all),
                { onSelect(t) },
                Modifier.semantics { this.selected = on },
                style = if (on) PillStyle.FILLED else PillStyle.TONAL,
                container = if (on) null else c.surfaceContainer,
            )
        }
    }
}

@Composable
private fun RoundIconButton(@DrawableRes icon: Int, label: String, enabled: Boolean, size: Dp = 44.dp, onClick: () -> Unit) {
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), null, Modifier.size(22.dp), tint = Omb.colors.text.copy(alpha = if (enabled) 1f else 0.4f))
    }
}

@Composable
private fun ReportSheet(onSend: (StoreReportReason, String) -> Unit, onDismiss: () -> Unit) {
    val c = Omb.colors
    var reason by rememberSaveable { mutableStateOf<StoreReportReason?>(null) }
    var note by rememberSaveable { mutableStateOf("") }
    OmbSheet(onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.store_report_title), style = Omb.text.sheetTitle, color = c.text)
            Text(stringResource(R.string.store_report_body), style = Omb.text.body, color = c.textSecondary)
        }
        RowGroup {
            StoreReportReason.entries.forEach { r ->
                row {
                    val on = reason == r
                    ListRow(
                        title = stringResource(reasonLabel(r)),
                        modifier = Modifier.semantics { selected = on },
                        onClick = { reason = r },
                        trailing = {
                            if (on) Icon(painterResource(R.drawable.ic_check_circle), null, Modifier.size(22.dp), tint = c.primary)
                        },
                    )
                }
            }
        }
        CodeField(stringResource(R.string.store_report_note), note, { note = it.take(FaceStore.NOTE_MAX) }, singleLine = false)
        PillButton(
            stringResource(R.string.store_report_send),
            { reason?.let { onSend(it, note) } },
            Modifier.fillMaxWidth(),
            large = true,
            enabled = reason != null,
            icon = R.drawable.ic_send,
        )
    }
}

private fun reasonLabel(r: StoreReportReason): Int = when (r) {
    StoreReportReason.NSFW -> R.string.store_report_nsfw
    StoreReportReason.HATE -> R.string.store_report_hate
    StoreReportReason.VIOLENCE -> R.string.store_report_violence
    StoreReportReason.IP_BRAND -> R.string.store_report_ip_brand
    StoreReportReason.SPAM -> R.string.store_report_spam
    StoreReportReason.BROKEN -> R.string.store_report_broken
    StoreReportReason.OTHER -> R.string.store_report_other
}
