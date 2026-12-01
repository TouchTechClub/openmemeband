package club.touchtech.openmemeband.ui.alerts

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features.BundledApp
import club.touchtech.openmemeband.features.CallAlerts
import club.touchtech.openmemeband.features.FileJob
import club.touchtech.openmemeband.features.MessageReplies
import club.touchtech.openmemeband.features.NotificationForwarder
import club.touchtech.openmemeband.protocol.features.BandApp
import club.touchtech.openmemeband.ui.band.CollectBandMessages
import club.touchtech.openmemeband.ui.band.ConfirmDialog
import club.touchtech.openmemeband.ui.band.FacesAppsViewModel
import club.touchtech.openmemeband.ui.band.JobCard
import club.touchtech.openmemeband.ui.band.navUpdateAvailable
import club.touchtech.openmemeband.ui.components.Footnote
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

private enum class MsgState { READY, MISSING, NO_ACCESS, NO_APPS }

/**
 * The Messages band app's page, opened from Alerts & calls or Faces & apps: whether replies from
 * the band work, where the suggested replies come from, and the app itself (version, Update,
 * Remove). When the band doesn't have it, the card offers to install the copy inside this APK.
 */
@Composable
fun MessagesScreen() {
    val viewModel: FeaturesViewModel = viewModel()
    val files: FacesAppsViewModel = viewModel()
    val s by viewModel.settings.collectAsStateWithLifecycle()
    val replies by viewModel.quickReplies.collectAsStateWithLifecycle()
    val chats by viewModel.messageChats.collectAsStateWithLifecycle()
    val apps by files.apps.collectAsStateWithLifecycle()
    val bundled by files.bundledMsg.collectAsStateWithLifecycle()
    val job by files.job.collectAsStateWithLifecycle()
    val fileName by files.fileName.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val link by context.bandManager.link.collectAsStateWithLifecycle()
    val connected = link is LinkState.Connected
    val navigator = nav
    val perms = rememberPermissionFlow()
    val resume = rememberResumeTick()
    val hasAccess = remember(resume) { NotificationForwarder.hasAccess(context) }
    var confirmRemove by remember { mutableStateOf(false) }
    CollectBandMessages(files.messages)
    // The band's app list is read on demand; read it here so Install / Update show.
    LaunchedEffect(connected) { if (connected && apps == null) files.refresh() }
    LaunchedEffect(resume, s.allowedApps, s.notificationsOn) { viewModel.refreshMessages() }

    val app = apps?.firstOrNull { it.packageName == MessageReplies.APP }
    val working = job is FileJob.Working
    val state = when {
        apps != null && app == null -> MsgState.MISSING
        !hasAccess -> MsgState.NO_ACCESS
        !s.notificationsOn || s.allowedApps.isEmpty() -> MsgState.NO_APPS
        else -> MsgState.READY
    }
    val shipped = bundled
    val version = app?.versionCode
    val subtitle = when {
        apps != null && app == null -> stringResource(R.string.bandsettings_nav_app_sub_missing)
        version != null && shipped != null && shipped.manifest.versionCode == version -> stringResource(R.string.bandsettings_nav_app_sub, shipped.manifest.versionName)
        version != null -> stringResource(R.string.bandsettings_nav_app_sub_build, version)
        else -> null
    }
    PermissionSheets(perms)

    PushedScreen(stringResource(R.string.msg_title), onBack = { navigator.back() }, subtitle = subtitle) {
        if (job != FileJob.Idle) item(key = "job") { JobCard(job, fileName, files::clearResult) }
        item {
            HeroCard(
                state = state,
                chats = chats,
                canInstall = shipped != null,
                busy = working,
                onFix = {
                    when (state) {
                        MsgState.MISSING -> files.installBundled(shipped)
                        MsgState.NO_ACCESS -> perms.ask(Perm.NOTIFICATION_ACCESS)
                        MsgState.NO_APPS -> navigator.push(Route.AppPicker)
                        MsgState.READY -> Unit
                    }
                },
            )
        }
        item {
            SectionBlock(stringResource(R.string.msg_replies_section)) {
                row {
                    val quick = replies
                    ListRow(
                        title = stringResource(R.string.msg_quick),
                        subtitle = if (quick == null) {
                            stringResource(R.string.alerts_replies_not_read)
                        } else {
                            val n = CallAlerts.smsReplies(quick.replies).size
                            pluralStringResource(R.plurals.alerts_replies_count, n, n)
                        },
                        onClick = { navigator.push(Route.QuickReplies) },
                        trailing = { Chevron() },
                    )
                }
                row {
                    val n = s.allowedApps.size
                    ListRow(
                        title = stringResource(R.string.msg_apps),
                        subtitle = if (n == 0) stringResource(R.string.alerts_no_apps) else pluralStringResource(R.plurals.alerts_apps_count, n, n),
                        onClick = { navigator.push(Route.AppPicker) },
                        trailing = { Chevron() },
                    )
                }
                row {
                    SwitchListRow(stringResource(R.string.msg_mark_read), stringResource(R.string.msg_mark_read_sub), checked = s.msgMarkRead) { on ->
                        viewModel.update { it.copy(msgMarkRead = on) }
                    }
                }
            }
        }
        item { Footnote(stringResource(R.string.msg_how)) }
        item { Footnote(stringResource(R.string.msg_privacy)) }
        if (app != null) {
            item { SectionTitle(stringResource(R.string.msg_on_band)) }
            item {
                AppGroup(
                    app = app,
                    bundled = shipped,
                    enabled = !working,
                    onUpdate = { files.installBundled(shipped) },
                    onRemove = { confirmRemove = true },
                )
            }
        }
    }

    if (confirmRemove && app != null) {
        ConfirmDialog(
            question = stringResource(R.string.msg_remove_q),
            confirm = stringResource(R.string.fa_remove),
            onConfirm = {
                confirmRemove = false
                files.uninstallApp(app)
            },
            onDismiss = { confirmRemove = false },
        )
    }
}

@Composable
private fun HeroCard(state: MsgState, chats: Int, canInstall: Boolean, busy: Boolean, onFix: () -> Unit) {
    val c = Omb.colors
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(32.dp)).background(c.mintContainer).padding(20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        BandPreview()
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val ok = state == MsgState.READY
            Row(
                Modifier.height(26.dp).clip(CircleShape).background(c.surface).padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(painterResource(if (ok) R.drawable.ic_check_circle else R.drawable.ic_error), null, Modifier.size(14.dp), tint = c.onMintContainer)
                Text(
                    stringResource(
                        when (state) {
                            MsgState.READY -> R.string.bandsettings_nav_ready
                            MsgState.MISSING -> R.string.bandsettings_nav_missing
                            MsgState.NO_ACCESS -> R.string.bandsettings_nav_no_access
                            MsgState.NO_APPS -> R.string.msg_state_no_apps
                        },
                    ),
                    style = Omb.text.meta.copy(fontWeight = Omb.text.chip.fontWeight),
                    color = c.onMintContainer,
                )
            }
            Text(stringResource(R.string.msg_hero), style = Omb.text.cardTitle.copy(fontSize = 20.sp, lineHeight = 25.sp), color = c.onMintContainer)
            Text(
                stringResource(
                    when (state) {
                        MsgState.READY -> R.string.msg_body_ready
                        MsgState.MISSING -> if (canInstall) R.string.msg_body_missing else R.string.msg_body_missing_no_file
                        MsgState.NO_ACCESS -> R.string.msg_body_no_access
                        MsgState.NO_APPS -> R.string.msg_body_no_apps
                    },
                ),
                style = Omb.text.rowSub.copy(lineHeight = 19.sp),
                color = c.onMintContainer,
            )
            if (state == MsgState.READY && chats > 0) {
                Text(pluralStringResource(R.plurals.msg_chats_now, chats, chats), style = Omb.text.meta, color = c.onMintContainer)
            }
            val action = when (state) {
                MsgState.MISSING -> if (canInstall) R.string.band_install else null
                MsgState.NO_ACCESS -> R.string.alerts_allow
                MsgState.NO_APPS -> R.string.feat_choose_apps
                MsgState.READY -> null
            }
            if (action != null) {
                PillButton(
                    stringResource(action),
                    onFix,
                    enabled = !busy,
                    icon = if (state == MsgState.MISSING) R.drawable.ic_upload_file else null,
                    container = c.onMintContainer,
                    content = c.mintContainer,
                )
            }
        }
    }
}

/** A drawing of the band showing a chat, as Messages does. */
@Composable
private fun BandPreview() {
    val c = Omb.colors
    Box(Modifier.width(124.dp).height(200.dp).clip(RoundedCornerShape(44.dp)).background(c.text).padding(8.dp)) {
        Column(
            Modifier.fillMaxSize().clip(RoundedCornerShape(36.dp)).background(c.inverseSurface).padding(horizontal = 10.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(stringResource(R.string.msg_preview_name), style = Omb.text.meta.copy(fontWeight = Omb.text.chip.fontWeight), color = c.inverseOnSurface)
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.inverseOnSurface.copy(alpha = 0.12f)).padding(8.dp),
            ) {
                Text(stringResource(R.string.msg_preview_text), style = Omb.text.meta.copy(lineHeight = 15.sp), color = c.inverseOnSurface)
            }
            Spacer(Modifier.weight(1f))
            Box(Modifier.fillMaxWidth().height(28.dp).clip(CircleShape).background(c.mintContainer), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.msg_preview_reply), style = Omb.text.meta.copy(fontWeight = Omb.text.chip.fontWeight), color = c.onMintContainer)
            }
        }
    }
}

/** Version, Update (when this APK has a newer Messages) and Remove. */
@Composable
private fun AppGroup(app: BandApp, bundled: BundledApp?, enabled: Boolean, onUpdate: () -> Unit, onRemove: () -> Unit) {
    val c = Omb.colors
    val code = app.versionCode
    val update = navUpdateAvailable(app, bundled)
    RowGroup {
        row {
            ListRow(
                title = stringResource(R.string.msg_version),
                subtitle = when {
                    code == null -> null
                    bundled != null && bundled.manifest.versionCode == code -> stringResource(R.string.bandsettings_nav_version_value, bundled.manifest.versionName, code)
                    else -> stringResource(R.string.bandsettings_nav_build, code)
                },
                leading = { IconTile(R.drawable.ic_sms) },
            )
        }
        if (update && bundled != null) {
            row {
                ListRow(
                    title = stringResource(R.string.msg_update, bundled.manifest.versionName),
                    subtitle = stringResource(R.string.msg_update_sub),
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
                    title = stringResource(R.string.msg_remove),
                    subtitle = stringResource(R.string.msg_remove_sub),
                    enabled = enabled,
                    onClick = onRemove,
                    leading = { IconTile(R.drawable.ic_delete_outline, container = c.roseContainer, content = c.onRoseContainer) },
                )
            }
        }
    }
}
