package club.touchtech.openmemeband.ui.update

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import club.touchtech.openmemeband.BuildConfig
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.NudgeCard
import club.touchtech.openmemeband.ui.components.OmbDialog
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.PermissionSheet
import club.touchtech.openmemeband.ui.components.PermissionSpec
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.update.UpdateChannel
import club.touchtech.openmemeband.update.UpdateError
import club.touchtech.openmemeband.update.UpdateInfo
import club.touchtech.openmemeband.update.UpdateState
import club.touchtech.openmemeband.update.info
import club.touchtech.openmemeband.updater

/**
 * Lives at the top of the app: checks for an update when one is due, and opens the system's
 * install prompt when the installer asks for it.
 */
@Composable
fun UpdateHost() {
    val context = LocalContext.current
    val updater = context.updater
    if (!updater.enabled) return
    // The band service keeps the process alive for days, so check on each return to the app.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { updater.checkIfDue() }
    val confirm by updater.confirm.collectAsStateWithLifecycle()
    LaunchedEffect(confirm) {
        val intent = confirm ?: return@LaunchedEffect
        runCatching { context.startActivity(intent) }
        updater.confirmShown()
    }
}

/**
 * Starts the download and install, first asking for Android's "install unknown apps" permission
 * if it isn't granted yet (then carrying on when the user comes back with it).
 */
@Composable
fun rememberStartUpdate(): () -> Unit {
    val context = LocalContext.current
    val updater = context.updater
    var ask by remember { mutableStateOf(false) }
    var waiting by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (waiting && context.packageManager.canRequestPackageInstalls()) {
            waiting = false
            updater.downloadAndInstall()
        }
    }
    if (ask) {
        PermissionSheet(
            spec = PermissionSpec(
                icon = R.drawable.ic_download,
                eyebrow = stringResource(R.string.upd_perm_eyebrow),
                title = stringResource(R.string.upd_perm_title),
                body = stringResource(R.string.upd_perm_body),
                reasons = listOf(stringResource(R.string.upd_perm_why1), stringResource(R.string.upd_perm_why2)),
                privacy = stringResource(R.string.upd_perm_privacy),
                allowLabel = stringResource(R.string.upd_perm_allow),
                laterLabel = stringResource(R.string.perm_not_now),
            ),
            onAllow = {
                ask = false
                waiting = true
                val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                runCatching { context.startActivity(intent) }
            },
            onDismiss = { ask = false },
        )
    }
    return {
        if (context.packageManager.canRequestPackageInstalls()) updater.downloadAndInstall() else ask = true
    }
}

/** The line describing where an update stands, or null when there's nothing to say. */
@Composable
private fun statusLine(state: UpdateState): String? {
    val name = state.info?.versionName.orEmpty()
    return when (state) {
        UpdateState.Idle -> stringResource(R.string.upd_not_checked)
        UpdateState.Checking -> stringResource(R.string.upd_checking)
        is UpdateState.UpToDate -> stringResource(R.string.upd_up_to_date)
        UpdateState.NoRelease -> stringResource(R.string.upd_no_release)
        is UpdateState.Available -> stringResource(R.string.upd_available, name)
        is UpdateState.Downloading -> state.progress?.let { stringResource(R.string.upd_downloading, name, (it * 100).toInt()) }
            ?: stringResource(R.string.upd_downloading_unknown, name)
        is UpdateState.Ready -> stringResource(R.string.upd_ready, name)
        is UpdateState.Installing -> stringResource(R.string.upd_installing, name)
        is UpdateState.Failed -> stringResource(
            when (state.error) {
                UpdateError.CHECK_FAILED -> R.string.upd_err_check
                UpdateError.DOWNLOAD_FAILED -> R.string.upd_err_download
                UpdateError.BAD_FILE -> R.string.upd_err_bad_file
                UpdateError.INSTALL_FAILED -> R.string.upd_err_install
            },
        )
    }
}

/** The one button for a state: download, install or retry. Null while busy or when there's no update. */
@Composable
private fun actionLabel(state: UpdateState): String? = when (state) {
    is UpdateState.Available -> stringResource(R.string.upd_update)
    is UpdateState.Ready -> stringResource(R.string.upd_install)
    is UpdateState.Failed -> if (state.info != null) stringResource(R.string.upd_retry) else null
    else -> null
}

/** Prompt dialog showing the version, size and changelog before downloading/installing an update. */
@Composable
private fun UpdatePromptDialog(
    state: UpdateState,
    info: UpdateInfo,
    onStart: () -> Unit,
    onDismiss: () -> Unit,
) {
    val c = Omb.colors
    val locale = LocalConfiguration.current.locales[0]
    val busy = state is UpdateState.Downloading || state is UpdateState.Installing
    val sizeText = info.size.takeIf { it > 0 }?.let {
        stringResource(R.string.upd_size_mb, String.format(locale, "%.1f", it / (1024.0 * 1024.0)))
    }
    val meta = listOfNotNull(info.versionName, sizeText).joinToString(" · ")
    val confirmText = when (state) {
        is UpdateState.Ready -> stringResource(R.string.upd_install)
        is UpdateState.Failed -> stringResource(R.string.upd_retry)
        else -> stringResource(R.string.upd_download_install)
    }
    OmbDialog(
        onDismiss = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                IconTile(R.drawable.ic_download, size = 36.dp)
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(if (state is UpdateState.Ready) R.string.upd_dialog_ready else R.string.upd_card_title),
                        style = Omb.text.cardTitle,
                        color = c.text,
                    )
                    Text(meta, style = Omb.text.rowSub, color = c.textSecondary)
                }
            }
        },
        confirmButton = {
            if (!busy) {
                PillButton(confirmText, onStart)
            }
        },
        dismissButton = {
            PillButton(
                stringResource(if (busy) R.string.upd_close else R.string.upd_later),
                onDismiss,
                style = PillStyle.TEXT,
            )
        },
    ) {
        Column(
            Modifier.fillMaxWidth().clip(OmbShapes.inner).background(c.surfaceContainer).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(stringResource(R.string.upd_whats_new).uppercase(), style = Omb.text.eyebrow, color = c.primary)
            Text(
                info.changelog ?: stringResource(R.string.upd_no_changelog),
                style = Omb.text.body,
                color = c.text,
            )
        }
        when (state) {
            is UpdateState.Downloading -> {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val p = state.progress
                    if (p != null) {
                        LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth(), color = c.primary, trackColor = c.surfaceContainer)
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = c.primary, trackColor = c.surfaceContainer)
                    }
                    statusLine(state)?.let { Text(it, style = Omb.text.rowSub, color = c.textSecondary) }
                }
            }
            is UpdateState.Installing -> {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = c.primary, trackColor = c.surfaceContainer)
                statusLine(state)?.let { Text(it, style = Omb.text.rowSub, color = c.textSecondary) }
            }
            is UpdateState.Failed -> {
                statusLine(state)?.let { Text(it, style = Omb.text.rowSub, color = c.error) }
            }
            else -> Unit
        }
    }
}

/** Today's card for a newer build, until it's installed or closed for that version. */
@Composable
fun UpdateCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val updater = context.updater
    if (!updater.enabled) return
    val state by updater.state.collectAsStateWithLifecycle()
    val dismissed by updater.dismissedVersion.collectAsStateWithLifecycle()
    val start = rememberStartUpdate()
    var showDialog by remember { mutableStateOf(false) }
    val info = state.info ?: return
    if (info.versionCode == dismissed) return
    NudgeCard(
        icon = R.drawable.ic_download,
        title = stringResource(R.string.upd_card_title),
        subtitle = statusLine(state),
        action = actionLabel(state),
        onAction = { showDialog = true },
        closeLabel = stringResource(R.string.upd_card_close),
        onClose = { updater.dismiss(info.versionCode) },
        modifier = modifier,
        onClick = { showDialog = true },
    )
    if (showDialog) {
        UpdatePromptDialog(state, info, onStart = start, onDismiss = { showDialog = false })
    }
}

/** Settings: the installed version, where updates stand, and the matching button. */
@Composable
fun UpdateStatusRow() {
    val updater = LocalContext.current.updater
    val state by updater.state.collectAsStateWithLifecycle()
    val channel by updater.channel.collectAsStateWithLifecycle()
    val start = rememberStartUpdate()
    var showDialog by remember { mutableStateOf(false) }
    // A nightly build following Stable stays put until a release is numbered above it.
    val waitingForStable = channel == UpdateChannel.STABLE && updater.builtFor == UpdateChannel.NIGHTLY &&
        (state is UpdateState.UpToDate || state is UpdateState.NoRelease)
    val info = state.info
    ListRow(
        title = stringResource(R.string.upd_row_title, BuildConfig.VERSION_NAME),
        subtitle = if (waitingForStable) stringResource(R.string.upd_waiting_for_stable) else statusLine(state),
        onClick = if (info != null) ({ showDialog = true }) else null,
        trailing = {
            val label = actionLabel(state)
            when {
                label != null -> PillButton(label, { showDialog = true }, modifier = Modifier.padding(start = 4.dp))
                state !is UpdateState.Checking && state !is UpdateState.Downloading && state !is UpdateState.Installing ->
                    PillButton(stringResource(R.string.upd_check), { updater.check() }, modifier = Modifier.padding(start = 4.dp), style = PillStyle.TONAL)
            }
        },
    )
    if (showDialog && info != null) {
        UpdatePromptDialog(state, info, onStart = start, onDismiss = { showDialog = false })
    }
}
