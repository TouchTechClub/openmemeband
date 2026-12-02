package club.touchtech.openmemeband.ui.band

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.ui.LocalSnackbar
import club.touchtech.openmemeband.ui.components.BandCard
import club.touchtech.openmemeband.ui.components.BandState
import club.touchtech.openmemeband.ui.components.BandStateRow
import club.touchtech.openmemeband.ui.components.PermissionSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.nearbyPermissionSpec
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.setup.SetupViewModel
import club.touchtech.openmemeband.ui.theme.Omb
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

// ------------------------------------------------------------------ Type

/** Figure sizes the band screens use beyond the shared scale. */
internal object BandType {
    /** Alarm times in the list: 44 / Bricolage 800. */
    val alarmTime = Omb.text.figureXL.copy(fontSize = 44.sp, lineHeight = 1.045.em, letterSpacing = (-1.1).sp)

    /** The home clock on World clocks: 56. */
    val homeTime = Omb.text.figureXL.copy(fontSize = 56.sp, lineHeight = 1.036.em, letterSpacing = (-1.4).sp)

    /** The hour and minute boxes of the alarm editor: 64. */
    val editorTime = Omb.text.figureXL.copy(fontSize = 64.sp, lineHeight = 1.2.em, letterSpacing = 0.sp)

    /** List titles such as "On your band": 18 / 800. */
    val listTitle = Omb.text.cardTitle.copy(fontSize = 18.sp)

    /** Sheet titles: 24 / 800. */
    val sheetTitle = Omb.text.sheetTitle.copy(fontSize = 24.sp, letterSpacing = 0.sp)
}

// ------------------------------------------------------------------ Messages

/** Shows a screen's one-off messages as snackbars; an action runs the message's retry. */
@Composable
internal fun CollectBandMessages(messages: Flow<BandMessage>) {
    val host = LocalSnackbar.current
    val resources = LocalResources.current
    LaunchedEffect(messages) {
        messages.collect { m ->
            launch {
                val text = if (m.quantity != null) {
                    resources.getQuantityString(m.text, m.quantity, *m.args.toTypedArray())
                } else {
                    resources.getString(m.text, *m.args.toTypedArray())
                }
                val duration = if (m.long) SnackbarDuration.Long else SnackbarDuration.Short
                val result = host.showSnackbar(text, m.action?.let(resources::getString), duration = duration)
                if (result == SnackbarResult.ActionPerformed) m.onAction?.invoke()
            }
        }
    }
}

// ------------------------------------------------------------------ Connection

/** What the band-backed list screens show while their data isn't there. */
internal enum class ListPhase { NOT_SET_UP, CONNECT_FIRST, LOADING, DIDNT_ANSWER, READY }

/**
 * The phase of a list read from the band: connect first, reading (for up to [timeoutMs]), the
 * band didn't answer, or ready. [retry] asks again and restarts the wait.
 */
@Composable
internal fun rememberListPhase(link: LinkState, ready: Boolean, loaded: Boolean, timeoutMs: Long = 10_000L): Pair<ListPhase, () -> Unit> {
    var attempt by remember { mutableIntStateOf(0) }
    var timedOut by remember { mutableStateOf(false) }
    val connected = link is LinkState.Connected
    LaunchedEffect(connected, loaded, attempt) {
        timedOut = false
        if (connected && !loaded) {
            delay(timeoutMs)
            timedOut = true
        }
    }
    val phase = when {
        !ready -> ListPhase.NOT_SET_UP
        !connected -> ListPhase.CONNECT_FIRST
        loaded -> ListPhase.READY
        timedOut -> ListPhase.DIDNT_ANSWER
        else -> ListPhase.LOADING
    }
    return phase to { attempt++ }
}

/** Connect, asking for Nearby devices first when needed, or open Setup when there's no band yet. */
@Composable
internal fun rememberConnectAction(setup: SetupViewModel = viewModel()): () -> Unit {
    val state by setup.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val navigator = nav
    var ask by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> if (granted) setup.connect() }
    if (ask) {
        PermissionSheet(
            spec = nearbyPermissionSpec(),
            onAllow = {
                ask = false
                launcher.launch(Manifest.permission.BLUETOOTH_CONNECT)
            },
            onDismiss = { ask = false },
        )
    }
    return {
        when {
            !state.isReady -> navigator.push(Route.Setup)
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED -> ask = true
            else -> setup.connect()
        }
    }
}

/** The card a band list shows instead of its content: connect first, reading, or didn't answer. */
@Composable
internal fun ListStateCard(title: String, phase: ListPhase, onConnect: () -> Unit, onRetry: () -> Unit) {
    BandCard(title) {
        when (phase) {
            ListPhase.NOT_SET_UP -> BandStateRow(
                BandState.CONNECT_FIRST, stringResource(R.string.bn_not_set_up), stringResource(R.string.bn_not_set_up_sub),
                stringResource(R.string.bn_set_up), onConnect,
            )
            ListPhase.CONNECT_FIRST -> BandStateRow(
                BandState.CONNECT_FIRST, stringResource(R.string.band_state_connect), stringResource(R.string.band_state_connect_sub),
                stringResource(R.string.conn_connect), onConnect,
            )
            ListPhase.LOADING -> BandStateRow(
                BandState.LOADING, stringResource(R.string.band_state_loading), stringResource(R.string.band_state_loading_sub), null, {},
            )
            ListPhase.DIDNT_ANSWER -> BandStateRow(
                BandState.DIDNT_ANSWER, stringResource(R.string.band_state_no_answer), stringResource(R.string.band_state_no_answer_sub),
                stringResource(R.string.conn_retry), onRetry,
            )
            ListPhase.READY -> Unit
        }
    }
}

// ------------------------------------------------------------------ Pieces

/** The designs' extended FAB: 56 high, 18 corners, primary, with a shadow. */
@Composable
internal fun ExtendedFab(text: String, @DrawableRes icon: Int, onClick: () -> Unit, modifier: Modifier = Modifier, dimmed: Boolean = false) {
    // Tell the shell, so snackbars show above this button rather than over it.
    val fabs = club.touchtech.openmemeband.ui.LocalFabCount.current
    androidx.compose.runtime.DisposableEffect(fabs) {
        fabs.intValue++
        onDispose { fabs.intValue-- }
    }
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier
            .height(56.dp)
            .shadow(6.dp, shape)
            .clip(shape)
            .background(Omb.colors.primary.copy(alpha = if (dimmed) 0.5f else 1f))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = 16.dp, end = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(painterResource(icon), null, Modifier.size(24.dp), tint = Omb.colors.onPrimary)
        Text(text, style = Omb.text.button, color = Omb.colors.onPrimary)
    }
}

/** "4 of 10 on band": the small pill at the end of a top bar. */
@Composable
internal fun CapacityChip(text: String) {
    Box(
        Modifier.height(28.dp).clip(CircleShape).background(Omb.colors.surfaceContainer).padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = Omb.text.meta.copy(fontWeight = Omb.text.chip.fontWeight), color = Omb.colors.textSecondary)
    }
}

/** A filled-or-outlined choice chip with 12 dp corners (repeat options). */
@Composable
internal fun ChoiceChip(text: String, selected: Boolean, onClick: () -> Unit) {
    val c = Omb.colors
    val shape = RoundedCornerShape(12.dp)
    Box(
        Modifier
            .height(36.dp)
            .clip(shape)
            .then(if (selected) Modifier.background(c.primary) else Modifier.border(BorderStroke(1.dp, c.textSecondary.copy(alpha = 0.4f)), shape))
            .clickable(role = Role.RadioButton) { onClick() }
            .semantics { this.selected = selected }
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = Omb.text.chip.copy(fontWeight = if (selected) Omb.text.chip.fontWeight else Omb.text.meta.fontWeight),
            color = if (selected) c.onPrimary else c.text,
        )
    }
}

/** Seven 44 dp day circles, Monday first; filled when the day is in [mask]. */
@Composable
internal fun DayCircles(mask: Int, locale: Locale, onToggle: (Int) -> Unit) {
    val c = Omb.colors
    val letters = dayLetters(locale)
    val names = java.time.DayOfWeek.entries.map { it.getDisplayName(java.time.format.TextStyle.FULL, locale) }
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        letters.forEachIndexed { i, letter ->
            val bit = 1 shl i
            val on = mask and bit != 0
            Box(
                Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .then(if (on) Modifier.background(c.primaryContainer) else Modifier.border(BorderStroke(1.dp, c.textSecondary.copy(alpha = 0.4f)), CircleShape))
                    .clickable(role = Role.Checkbox) { onToggle(bit) }
                    .semantics {
                        selected = on
                        contentDescription = names[i]
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    letter,
                    style = Omb.text.tileLabel.copy(fontWeight = if (on) Omb.text.tileLabel.fontWeight else Omb.text.meta.fontWeight),
                    color = if (on) c.onPrimaryContainer else c.textSecondary,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** An editor sheet's bottom row: Delete on the left (when editing), Cancel and "Save to band". */
@Composable
internal fun SheetActions(onDelete: (() -> Unit)?, onCancel: () -> Unit, onSave: () -> Unit, saveEnabled: Boolean) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (onDelete != null) {
            PillButton(stringResource(R.string.alarms_delete), onDelete, large = true, style = PillStyle.TEXT, content = Omb.colors.onRoseContainer)
        }
        Spacer(Modifier.weight(1f))
        PillButton(stringResource(R.string.cancel), onCancel, large = true, style = PillStyle.TEXT)
        PillButton(stringResource(R.string.band_save_to_band), onSave, large = true, enabled = saveEnabled)
    }
}

/** "Delete this alarm?" and friends. */
@Composable
internal fun ConfirmDialog(question: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Omb.colors.surface,
        text = { Text(question, style = Omb.text.body, color = Omb.colors.text) },
        confirmButton = { PillButton(confirm, onConfirm, style = PillStyle.TEXT, content = Omb.colors.onRoseContainer) },
        dismissButton = { PillButton(stringResource(R.string.cancel), onDismiss, style = PillStyle.TEXT) },
    )
}

/** A small rounded chip with an icon (Smart wake, Built in). */
@Composable
internal fun IconChip(text: String, @DrawableRes icon: Int?, container: Color, content: Color, height: Int = 24) {
    Row(
        Modifier.height(height.dp).clip(CircleShape).background(container).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (icon != null) Icon(painterResource(icon), null, Modifier.size(12.dp), tint = content)
        Text(text, style = Omb.text.meta.copy(fontWeight = Omb.text.chip.fontWeight), color = content)
    }
}
