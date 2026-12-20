package club.touchtech.openmemeband.ui.bandsettings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features.BundledApp
import club.touchtech.openmemeband.features.FileJob
import club.touchtech.openmemeband.features.MapsNavigation
import club.touchtech.openmemeband.features.NotificationForwarder
import club.touchtech.openmemeband.features.UnitSystem
import club.touchtech.openmemeband.features.Units
import club.touchtech.openmemeband.protocol.features.BandApp
import club.touchtech.openmemeband.protocol.features.NavCue
import club.touchtech.openmemeband.ui.LocalUnits
import club.touchtech.openmemeband.ui.alerts.Perm
import club.touchtech.openmemeband.ui.alerts.PermissionSheets
import club.touchtech.openmemeband.ui.alerts.clockText
import club.touchtech.openmemeband.ui.alerts.rememberPermissionFlow
import club.touchtech.openmemeband.ui.alerts.rememberResumeTick
import club.touchtech.openmemeband.ui.band.CollectBandMessages
import club.touchtech.openmemeband.ui.band.ConfirmDialog
import club.touchtech.openmemeband.ui.band.FacesAppsViewModel
import club.touchtech.openmemeband.ui.band.JobCard
import club.touchtech.openmemeband.ui.band.navUpdateAvailable
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.SwitchListRow
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb

private enum class NavState { READY, ACTIVE, OFF, MISSING, NO_ACCESS }

/**
 * The Navigate band app's page, opened from Faces & apps: whether directions reach the band, the
 * two switches, what it shows, and the app itself (version, Update, Remove). When the band doesn't
 * have it, the card offers to install the copy inside this APK.
 */
@Composable
fun NavigationScreen() {
    val viewModel: FeaturesViewModel = viewModel()
    val files: FacesAppsViewModel = viewModel()
    val s by viewModel.settings.collectAsStateWithLifecycle()
    val status by viewModel.navigation.collectAsStateWithLifecycle()
    val apps by viewModel.bandApps.collectAsStateWithLifecycle()
    val bundled by files.bundledNav.collectAsStateWithLifecycle()
    val appsUnavailable by files.bandAppsUnavailable.collectAsStateWithLifecycle()
    val job by files.job.collectAsStateWithLifecycle()
    val jobFrom by files.jobFrom.collectAsStateWithLifecycle()
    val fileName by files.fileName.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val link by context.bandManager.link.collectAsStateWithLifecycle()
    val capabilities by context.bandManager.connection.capabilities.collectAsStateWithLifecycle()
    val canPreviewVibration = link is LinkState.Connected && capabilities?.vibrationPatterns == true
    val navigator = nav
    val perms = rememberPermissionFlow()
    val resume = rememberResumeTick()
    val hasAccess = remember(resume) { NotificationForwarder.hasAccess(context) }
    var confirmRemove by remember { mutableStateOf(false) }
    CollectBandMessages(files.messages)
    // The band's app list is read after login; until then, trust what the navigation feature last saw.
    val app = apps?.firstOrNull { it.packageName == MapsNavigation.NAV_APP }
    val installed = apps?.let { app != null } ?: status.bandAppInstalled
    val working = job is FileJob.Working
    val state = when {
        !installed -> NavState.MISSING
        !s.navOn -> NavState.OFF
        !hasAccess -> NavState.NO_ACCESS
        status.active && link is LinkState.Connected -> NavState.ACTIVE
        else -> NavState.READY
    }
    // Nothing to install or update on a band that can't take band apps.
    val shipped = bundled.takeUnless { appsUnavailable }
    val version = app?.versionCode
    val subtitle = when {
        !installed -> stringResource(R.string.bandsettings_nav_app_sub_missing)
        version != null && shipped != null && shipped.manifest.versionCode == version -> stringResource(R.string.bandsettings_nav_app_sub, shipped.manifest.versionName)
        version != null -> stringResource(R.string.bandsettings_nav_app_sub_build, version)
        else -> null
    }
    PermissionSheets(perms)

    PushedScreen(stringResource(R.string.bandsettings_nav_title), onBack = { navigator.back() }, subtitle = subtitle) {
        if (job != FileJob.Idle && jobFrom == Route.Navigation) item(key = "job") { JobCard(job, fileName, files::clearResult) }
        item {
            PreviewCard(
                state = state,
                autoOpen = s.navAutoOpen,
                canInstall = shipped != null,
                appsUnavailable = appsUnavailable,
                busy = working,
                onFix = {
                    when (state) {
                        NavState.MISSING -> files.installBundled(shipped, Route.Navigation)
                        NavState.NO_ACCESS -> perms.ask(Perm.NOTIFICATION_ACCESS)
                        else -> Unit
                    }
                },
            )
        }
        item {
            RowGroup {
                row {
                    SwitchListRow(stringResource(R.string.bandsettings_nav_send), stringResource(R.string.bandsettings_nav_send_sub), checked = s.navOn) { on ->
                        viewModel.update { it.copy(navOn = on) }
                    }
                }
                row {
                    SwitchListRow(
                        stringResource(R.string.bandsettings_nav_auto),
                        stringResource(R.string.bandsettings_nav_auto_sub),
                        checked = s.navAutoOpen,
                        enabled = s.navOn,
                    ) { on -> viewModel.update { it.copy(navAutoOpen = on) } }
                }
                row {
                    SwitchListRow(
                        stringResource(R.string.bandsettings_nav_vibration),
                        stringResource(R.string.bandsettings_nav_vibration_sub),
                        checked = s.navVibration,
                        enabled = s.navOn,
                    ) { on -> viewModel.update { it.copy(navVibration = on) } }
                }
            }
        }
        val needsVibUpdate = installed && !appsUnavailable && version != null && version < MapsNavigation.VIBRATION_APP_MIN_VERSION
        if (s.navOn && s.navVibration) {
            item {
                VibrationPatternsCard(
                    canPreview = canPreviewVibration,
                    needsUpdate = needsVibUpdate,
                    onPreview = { viewModel.previewNavVibration(it) },
                )
            }
        }
        item { ShowsCard() }
        if (app != null) {
            item { SectionTitle(stringResource(R.string.bandsettings_nav_app)) }
            item {
                AppGroup(
                    app = app,
                    bundled = shipped,
                    enabled = !working,
                    onUpdate = { files.installBundled(shipped, Route.Navigation) },
                    onRemove = { confirmRemove = true },
                )
            }
        }
        item {
            Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // Only while it's missing: without it there are no directions to show.
                if (!hasAccess) Note(R.drawable.ic_notifications_active, stringResource(R.string.bandsettings_nav_note_access), onClick = { perms.ask(Perm.NOTIFICATION_ACCESS) })
            }
        }
    }

    if (confirmRemove && app != null) {
        ConfirmDialog(
            question = stringResource(R.string.bandsettings_nav_remove_q),
            confirm = stringResource(R.string.fa_remove),
            onConfirm = {
                confirmRemove = false
                files.uninstallApp(app, Route.Navigation)
            },
            onDismiss = { confirmRemove = false },
        )
    }
}

/** Version, Update (when this APK has a newer Navigate) and Remove. */
@Composable
private fun AppGroup(app: BandApp, bundled: BundledApp?, enabled: Boolean, onUpdate: () -> Unit, onRemove: () -> Unit) {
    val c = Omb.colors
    val code = app.versionCode
    val update = navUpdateAvailable(app, bundled)
    RowGroup {
        row {
            val value = when {
                code == null -> null
                bundled != null && bundled.manifest.versionCode == code -> stringResource(R.string.bandsettings_nav_version_value, bundled.manifest.versionName, code)
                else -> stringResource(R.string.bandsettings_nav_build, code)
            }
            ListRow(
                title = stringResource(R.string.bandsettings_nav_version),
                subtitle = value,
                leading = { IconTile(R.drawable.ic_navigation) },
            )
        }
        if (update && bundled != null) {
            row {
                ListRow(
                    title = stringResource(R.string.bandsettings_nav_update, bundled.manifest.versionName),
                    subtitle = stringResource(R.string.bandsettings_nav_update_sub),
                    enabled = enabled,
                    onClick = onUpdate,
                    leading = { IconTile(R.drawable.ic_sync) },
                    trailing = { PillButton(stringResource(R.string.band_update), onUpdate, enabled = enabled) },
                )
            }
        }
        if (app.canRemove) {
            row {
                ListRow(
                    title = stringResource(R.string.bandsettings_nav_remove),
                    subtitle = stringResource(R.string.bandsettings_nav_remove_sub),
                    enabled = enabled,
                    onClick = onRemove,
                    leading = { IconTile(R.drawable.ic_delete_outline, container = c.roseContainer, content = c.onRoseContainer) },
                )
            }
        }
    }
}

@Composable
private fun PreviewCard(state: NavState, autoOpen: Boolean, canInstall: Boolean, appsUnavailable: Boolean, busy: Boolean, onFix: () -> Unit) {
    val c = Omb.colors
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(32.dp)).background(c.mintContainer).padding(20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        BandPreview()
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val ok = state == NavState.READY || state == NavState.ACTIVE
            Row(
                Modifier.height(26.dp).clip(CircleShape).background(c.surface).padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(painterResource(if (ok) R.drawable.ic_check_circle else R.drawable.ic_error), null, Modifier.size(14.dp), tint = c.onMintContainer)
                Text(
                    stringResource(
                        when (state) {
                            NavState.READY -> R.string.bandsettings_nav_ready
                            NavState.ACTIVE -> R.string.bandsettings_nav_active
                            NavState.OFF -> R.string.bandsettings_nav_off
                            NavState.MISSING -> R.string.bandsettings_nav_missing
                            NavState.NO_ACCESS -> R.string.bandsettings_nav_no_access
                        },
                    ),
                    style = Omb.text.meta.copy(fontWeight = Omb.text.chip.fontWeight),
                    color = c.onMintContainer,
                )
            }
            Text(stringResource(R.string.bandsettings_nav_hero), style = Omb.text.cardTitle.copy(fontSize = 20.sp, lineHeight = 25.sp), color = c.onMintContainer)
            Text(
                stringResource(
                    when (state) {
                        NavState.READY -> if (autoOpen) R.string.bandsettings_nav_body_ready else R.string.bandsettings_nav_body_manual
                        NavState.ACTIVE -> R.string.bandsettings_nav_body_active
                        NavState.OFF -> R.string.bandsettings_nav_body_off
                        NavState.MISSING -> when {
                            appsUnavailable -> R.string.band_apps_unavailable_body
                            canInstall -> R.string.bandsettings_nav_body_missing
                            else -> R.string.bandsettings_nav_body_missing_no_file
                        }
                        NavState.NO_ACCESS -> R.string.bandsettings_nav_body_no_access
                    },
                ),
                style = Omb.text.rowSub.copy(lineHeight = 19.sp),
                color = c.onMintContainer,
            )
            when (state) {
                NavState.MISSING -> if (canInstall) {
                    PillButton(
                        stringResource(R.string.bandsettings_nav_install),
                        onFix,
                        enabled = !busy,
                        icon = R.drawable.ic_upload_file,
                        container = c.onMintContainer,
                        content = c.mintContainer,
                    )
                }
                NavState.NO_ACCESS -> PillButton(stringResource(R.string.alerts_allow), onFix, container = c.onMintContainer, content = c.mintContainer)
                else -> Unit
            }
        }
    }
}

/** A drawing of the band showing a turn, as Navigate does. */
@Composable
private fun BandPreview() {
    val c = Omb.colors
    val units = LocalUnits.current
    val locale = LocalConfiguration.current.locales[0]
    val etaDistance = if (units.imperial) {
        stringResource(R.string.workouts_value_mi, Units.formatDistance(2_400, UnitSystem.IMPERIAL, locale = locale))
    } else {
        stringResource(R.string.workouts_value_km, Units.formatDistance(2_400, UnitSystem.METRIC, locale = locale))
    }
    Box(Modifier.width(124.dp).height(200.dp).clip(RoundedCornerShape(44.dp)).background(c.text).padding(8.dp)) {
        Column(
            Modifier.fillMaxSize().clip(RoundedCornerShape(36.dp)).background(c.inverseSurface).padding(horizontal = 10.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(painterResource(R.drawable.ic_turn_left), null, Modifier.size(40.dp), tint = c.mintContainer)
            Text(
                stringResource(if (units.imperial) R.string.bandsettings_nav_preview_distance_imperial else R.string.bandsettings_nav_preview_distance),
                style = Omb.text.figureM.copy(fontSize = 24.sp, lineHeight = 26.sp),
                color = c.inverseOnSurface,
            )
            Text(stringResource(R.string.bandsettings_nav_preview_street), style = Omb.text.meta.copy(lineHeight = 15.sp), color = c.inverseOnSurface, textAlign = TextAlign.Center)
            Spacer(Modifier.weight(1f))
            Text(stringResource(R.string.bandsettings_nav_preview_eta, clockText(14 * 60 + 52), etaDistance), style = Omb.text.meta, color = c.mintContainer)
        }
    }
}

@Composable
private fun VibrationPatternsCard(canPreview: Boolean, needsUpdate: Boolean, onPreview: (NavCue) -> Unit) {
    val c = Omb.colors
    val rows = listOf(
        Triple(NavCue.LEFT, R.string.bandsettings_nav_vib_left, R.string.bandsettings_nav_vib_left_rhythm),
        Triple(NavCue.RIGHT, R.string.bandsettings_nav_vib_right, R.string.bandsettings_nav_vib_right_rhythm),
        Triple(NavCue.UTURN, R.string.bandsettings_nav_vib_uturn, R.string.bandsettings_nav_vib_uturn_rhythm),
        Triple(NavCue.STRAIGHT, R.string.bandsettings_nav_vib_straight, R.string.bandsettings_nav_vib_straight_rhythm),
        Triple(NavCue.ARRIVAL, R.string.bandsettings_nav_vib_arrival, R.string.bandsettings_nav_vib_arrival_rhythm),
    )
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(c.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(painterResource(R.drawable.ic_vibration), null, Modifier.size(18.dp), tint = c.primary)
            Text(stringResource(R.string.bandsettings_nav_vib_legend), style = Omb.text.rowTitle, color = c.text)
        }
        rows.forEach { (cue, titleRes, rhythmRes) ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(c.surface)
                    .then(if (canPreview) Modifier.clickable(role = Role.Button) { onPreview(cue) } else Modifier)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(stringResource(titleRes), style = Omb.text.rowTitle, color = c.text)
                    Text(stringResource(rhythmRes), style = Omb.text.meta, color = c.textSecondary)
                }
                PulseBars(cue.durationsMs)
                if (canPreview) {
                    Icon(painterResource(R.drawable.ic_play_arrow), null, Modifier.size(16.dp), tint = c.textSecondary)
                }
            }
        }
        if (needsUpdate) {
            Text(stringResource(R.string.bandsettings_nav_vib_update_note), style = Omb.text.meta, color = c.primary)
        }
        Text(
            stringResource(if (canPreview) R.string.bandsettings_nav_vib_hint_test else R.string.bandsettings_nav_vib_hint),
            style = Omb.text.meta,
            color = c.textSecondary,
        )
    }
}

/** Visual dot/dash bars representing motor-on segments (index 0, 2, 4…) in [durationsMs]. */
@Composable
private fun PulseBars(durationsMs: List<Int>) {
    val c = Omb.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        durationsMs.forEachIndexed { index, ms ->
            if (index % 2 == 0) {
                Box(
                    Modifier
                        .width(if (ms > 200) 24.dp else 8.dp)
                        .height(8.dp)
                        .clip(CircleShape)
                        .background(c.primary),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ShowsCard() {
    val c = Omb.colors
    val items = listOf(
        R.string.bandsettings_nav_shows_arrow, R.string.bandsettings_nav_shows_distance, R.string.bandsettings_nav_shows_street,
        R.string.bandsettings_nav_shows_arrival, R.string.bandsettings_nav_shows_left, R.string.bandsettings_nav_shows_time_left,
        R.string.bandsettings_nav_shows_phone, R.string.bandsettings_nav_shows_arrived,
    )
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(c.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(stringResource(R.string.bandsettings_nav_shows), style = Omb.text.rowTitle, color = c.text)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items.forEach {
                Box(Modifier.height(30.dp).clip(CircleShape).background(c.surface).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                    Text(stringResource(it), style = Omb.text.rowSub.copy(fontWeight = Omb.text.meta.fontWeight), color = c.text)
                }
            }
        }
    }
}

/** An icon and a line of secondary text; tappable when [onClick] is set. */
@Composable
internal fun Note(icon: Int, text: String, onClick: (() -> Unit)? = null) {
    val c = Omb.colors
    Row(
        if (onClick != null) Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onClick) else Modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(painterResource(icon), null, Modifier.size(16.dp), tint = if (onClick != null) c.primary else c.textSecondary)
        Text(text, style = Omb.text.rowSub, color = if (onClick != null) c.primary else c.textSecondary)
    }
}
