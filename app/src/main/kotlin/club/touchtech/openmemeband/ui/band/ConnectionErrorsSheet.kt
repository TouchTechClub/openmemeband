package club.touchtech.openmemeband.ui.band

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkError
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.diagnostics.LogExport
import club.touchtech.openmemeband.ui.components.Indicator
import club.touchtech.openmemeband.ui.components.IndicatorDisc
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.setup.SetupViewModel
import club.touchtech.openmemeband.ui.theme.Omb
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.launch

/** Every way a connection can fail, in the order the sheet lists them. */
private val ALL_ERRORS = listOf(
    LinkError.CANT_REACH, LinkError.TIMEOUT, LinkError.WRONG_KEY, LinkError.NOT_BOUND, LinkError.UNSUPPORTED,
    LinkError.REJECTED, LinkError.PROTOCOL, LinkError.DISCONNECTED, LinkError.BLUETOOTH_OFF, LinkError.NO_PERMISSION,
)

@StringRes
internal fun errorTitle(e: LinkError): Int = when (e) {
    LinkError.CANT_REACH -> R.string.bn_cant_reach
    LinkError.TIMEOUT -> R.string.band_err_timeout
    LinkError.WRONG_KEY -> R.string.bn_wrong_key
    LinkError.NOT_BOUND -> R.string.bn_not_bound
    LinkError.UNSUPPORTED -> R.string.band_err_unsupported
    LinkError.REJECTED -> R.string.band_err_rejected
    LinkError.PROTOCOL -> R.string.band_err_protocol
    LinkError.DISCONNECTED -> R.string.band_err_disconnected
    LinkError.BLUETOOTH_OFF -> R.string.band_err_bluetooth_off
    LinkError.NO_PERMISSION -> R.string.band_err_no_permission
}

/** The one-line explanation in the list. */
@StringRes
private fun errorSub(e: LinkError): Int = when (e) {
    LinkError.CANT_REACH -> R.string.band_err_cant_reach_sub
    LinkError.TIMEOUT -> R.string.band_err_timeout_sub
    LinkError.WRONG_KEY -> R.string.band_err_wrong_key_sub
    LinkError.NOT_BOUND -> R.string.band_err_not_bound_sub
    LinkError.UNSUPPORTED -> R.string.band_err_unsupported_sub
    LinkError.REJECTED -> R.string.band_err_rejected_sub
    LinkError.PROTOCOL -> R.string.band_err_protocol_sub
    LinkError.DISCONNECTED -> R.string.band_err_disconnected_sub
    LinkError.BLUETOOTH_OFF -> R.string.band_err_bluetooth_off_sub
    LinkError.NO_PERMISSION -> R.string.band_err_no_permission_sub
}

/** The longer note on the device card and the sheet's current-error card. */
@StringRes
internal fun errorNote(e: LinkError): Int = when (e) {
    LinkError.CANT_REACH -> R.string.band_err_cant_reach_note
    LinkError.TIMEOUT -> R.string.err_timeout
    LinkError.WRONG_KEY -> R.string.err_wrong_key
    LinkError.NOT_BOUND -> R.string.err_not_bound
    LinkError.UNSUPPORTED -> R.string.err_unsupported
    LinkError.REJECTED -> R.string.err_rejected
    LinkError.PROTOCOL -> R.string.err_protocol
    LinkError.DISCONNECTED -> R.string.band_err_disconnected_sub
    LinkError.BLUETOOTH_OFF -> R.string.band_err_bluetooth_off_sub
    LinkError.NO_PERMISSION -> R.string.band_err_no_permission_sub
}

/**
 * [errorNote] as text. For an unsupported band it says which transport version the band answered
 * with, when this run of the app saw it.
 */
@Composable
internal fun errorNoteText(e: LinkError): String {
    if (e != LinkError.UNSUPPORTED) return stringResource(errorNote(e))
    val seen by LocalContext.current.bandManager.connection.unsupportedTransport.collectAsState()
    val refusal = seen ?: return stringResource(errorNote(e))
    return refusal.version?.let { stringResource(R.string.band_err_unsupported_version, it) }
        ?: stringResource(R.string.band_err_unsupported_no_version)
}

/** The label of the action that helps with [e]. */
@StringRes
internal fun fixLabel(e: LinkError): Int = when (e) {
    LinkError.WRONG_KEY -> R.string.bn_fix_key
    LinkError.NOT_BOUND -> R.string.band_how_to
    LinkError.BLUETOOTH_OFF -> R.string.bn_turn_on
    LinkError.NO_PERMISSION -> R.string.band_allow
    LinkError.TIMEOUT -> R.string.conn_retry_now
    else -> R.string.conn_retry
}

/** Runs the fix for an error: setup for key problems, Bluetooth on, permission, or try again. */
@Composable
internal fun rememberFixAction(setup: SetupViewModel, connect: () -> Unit): (LinkError) -> Unit {
    val context = LocalContext.current
    val navigator = nav
    val bluetooth = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { }
    return { error ->
        when (error) {
            LinkError.WRONG_KEY, LinkError.NOT_BOUND -> navigator.push(Route.Setup)
            LinkError.BLUETOOTH_OFF -> {
                val allowed = context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
                if (allowed) runCatching { bluetooth.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) } else connect()
            }
            else -> if (setup.state.value.link is LinkState.Waiting) setup.retryNow() else connect()
        }
    }
}

/** What went wrong and what to do: the current error on top, then the other reasons. */
@Composable
internal fun ConnectionErrorsSheet(link: LinkState, attempts: Attempts, onFix: (LinkError) -> Unit, onDismiss: () -> Unit) {
    val c = Omb.colors
    val current = currentError(link)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val shareLogs: () -> Unit = {
        scope.launch { runCatching { LogExport.share(context) }.onFailure { LogBook.w("Log export failed", it) } }
    }
    var expanded by remember { mutableStateOf<LinkError?>(null) }

    OmbSheet(onDismiss) {
        if (current != null) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(c.roseContainer).padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    IndicatorDisc(Indicator.DIAMOND, c.onRoseContainer, c.surface)
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(errorTitle(current)), style = Omb.text.cardTitle.copy(fontSize = 20.sp, lineHeight = 1.2.em), color = c.onRoseContainer)
                        attempts.lastTriedAt?.let { at ->
                            val t = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault())
                            val time = clockText(t.hour, t.minute, is24Hour(), locale()).toString()
                            Text(
                                stringResource(R.string.band_last_tried, time) +
                                    if (attempts.count > 0) " · " + pluralStringResource(R.plurals.band_attempts, attempts.count, attempts.count) else "",
                                style = Omb.text.rowSub,
                                color = c.onRoseContainer,
                            )
                        }
                    }
                }
                Text(errorNoteText(current), style = Omb.text.chip.copy(fontWeight = Omb.text.rowSub.fontWeight, lineHeight = 1.43.em), color = c.onRoseContainer)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (current != LinkError.DISCONNECTED && current != LinkError.PROTOCOL) {
                        PillButton(stringResource(fixLabel(current)), { onFix(current) }, Modifier.heightIn(min = 40.dp), container = c.onRoseContainer, content = c.roseContainer)
                    }
                    PillButton(stringResource(R.string.share_logs), shareLogs, Modifier.heightIn(min = 40.dp), style = PillStyle.OUTLINED, content = c.onRoseContainer)
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionTitle(stringResource(if (current != null) R.string.band_err_other else R.string.band_err_all), Modifier.padding(top = 0.dp))
            RowGroup {
                ALL_ERRORS.filter { it != current }.forEach { e ->
                    row {
                        ErrorRow(
                            e,
                            expanded = expanded == e,
                            onAction = when (e) {
                                LinkError.DISCONNECTED -> null
                                LinkError.PROTOCOL -> shareLogs
                                LinkError.UNSUPPORTED -> ({ expanded = if (expanded == e) null else e })
                                else -> ({ onFix(e) })
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ErrorRow(e: LinkError, expanded: Boolean, onAction: (() -> Unit)?) {
    val c = Omb.colors
    val action = when (e) {
        LinkError.DISCONNECTED -> null
        LinkError.PROTOCOL -> stringResource(R.string.share_logs)
        LinkError.UNSUPPORTED -> stringResource(R.string.band_details)
        else -> stringResource(fixLabel(e))
    }
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (onAction != null) Modifier.clickable(role = Role.Button, onClick = onAction) else Modifier)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(10.dp).rotate(45f).clip(RoundedCornerShape(2.dp)).background(c.onRoseContainer.copy(alpha = 0.6f)))
        Column(Modifier.weight(1f)) {
            Text(stringResource(errorTitle(e)), style = Omb.text.rowTitle, color = c.text)
            Text(stringResource(errorSub(e)), style = Omb.text.rowSub.copy(lineHeight = 1.38.em), color = c.textSecondary)
            if (expanded) Text(errorNoteText(e), style = Omb.text.rowSub.copy(lineHeight = 1.38.em), color = c.text, modifier = Modifier.padding(top = 4.dp))
        }
        if (action != null) Text(action, style = Omb.text.rowSub.copy(fontWeight = Omb.text.chip.fontWeight), color = c.primary, maxLines = 1)
    }
}
