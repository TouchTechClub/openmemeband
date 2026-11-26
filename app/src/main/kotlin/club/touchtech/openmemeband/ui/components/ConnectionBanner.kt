package club.touchtech.openmemeband.ui.components

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.LinkError
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.setup.SetupUiState
import club.touchtech.openmemeband.ui.setup.SetupViewModel
import kotlinx.coroutines.delay

/** What a connection banner's action does. */
enum class BannerAction { SET_UP, CONNECT, STOP, RETRY_NOW, TURN_ON_BLUETOOTH, ALLOW_NEARBY, FIX_KEY, TRY_AGAIN }

/** One banner's content. */
data class BannerContent(
    val tone: Tone,
    val indicator: Indicator,
    val title: String,
    val subtitle: String?,
    val action: String?,
    val onAction: BannerAction?,
    val actionFilled: Boolean = tone != Tone.INFO,
    val count: String? = null,
)

/** The short "why" line for an error, as the banners and the errors sheet word it. */
@Composable
fun LinkError.shortReason(): String = stringResource(
    when (this) {
        LinkError.CANT_REACH -> R.string.why_cant_reach
        LinkError.TIMEOUT -> R.string.why_timeout
        LinkError.WRONG_KEY -> R.string.why_wrong_key
        LinkError.NOT_BOUND -> R.string.why_not_bound
        LinkError.UNSUPPORTED -> R.string.why_unsupported
        LinkError.REJECTED -> R.string.why_rejected
        LinkError.PROTOCOL -> R.string.why_protocol
        LinkError.DISCONNECTED -> R.string.why_disconnected
        LinkError.BLUETOOTH_OFF -> R.string.why_bluetooth_off
        LinkError.NO_PERMISSION -> R.string.why_no_permission
    },
)

/** Which banner, if any, a connection state shows. Null when connected. */
@Composable
fun bannerFor(state: SetupUiState, now: Long): BannerContent? {
    if (!state.isReady) {
        return BannerContent(Tone.WARN, Indicator.DOT, stringResource(R.string.bn_not_set_up), stringResource(R.string.bn_not_set_up_sub), stringResource(R.string.bn_set_up), BannerAction.SET_UP)
    }
    return when (val link = state.link) {
        is LinkState.Connected -> null
        LinkState.Idle -> if (state.keepConnected) {
            BannerContent(Tone.INFO, Indicator.SPINNER, stringResource(R.string.bn_connecting), stringResource(R.string.bn_connecting_sub), stringResource(R.string.conn_stop), BannerAction.STOP)
        } else {
            BannerContent(Tone.WARN, Indicator.DOT, stringResource(R.string.bn_stopped), stringResource(R.string.bn_stopped_sub), stringResource(R.string.conn_connect), BannerAction.CONNECT)
        }
        LinkState.Connecting ->
            BannerContent(Tone.INFO, Indicator.SPINNER, stringResource(R.string.bn_connecting), stringResource(R.string.bn_connecting_sub), stringResource(R.string.conn_stop), BannerAction.STOP)
        is LinkState.LoggingIn ->
            BannerContent(Tone.INFO, Indicator.SPINNER, stringResource(R.string.bn_logging_in), stringResource(R.string.bn_logging_in_sub), stringResource(R.string.conn_stop), BannerAction.STOP)
        is LinkState.Waiting -> when {
            link.lastError == LinkError.BLUETOOTH_OFF ->
                BannerContent(Tone.WARN, Indicator.DOT, stringResource(R.string.bn_bluetooth_off), stringResource(R.string.bn_bluetooth_off_sub), stringResource(R.string.bn_turn_on), BannerAction.TURN_ON_BLUETOOTH)
            link.lastError == LinkError.NO_PERMISSION ->
                BannerContent(Tone.WARN, Indicator.DOT, stringResource(R.string.bn_allow_nearby), stringResource(R.string.bn_allow_nearby_sub), stringResource(R.string.band_grant_permission), BannerAction.ALLOW_NEARBY)
            link.retryAtMillis != null && link.retryAtMillis > now -> {
                val seconds = ((link.retryAtMillis - now + 999) / 1000).toInt()
                BannerContent(
                    Tone.INFO, Indicator.COUNTDOWN, stringResource(R.string.bn_retrying_in, seconds),
                    link.lastError?.shortReason(), stringResource(R.string.conn_retry_now), BannerAction.RETRY_NOW,
                    actionFilled = true, count = seconds.toString(),
                )
            }
            else -> BannerContent(
                Tone.INFO, Indicator.SPINNER, stringResource(R.string.bn_reconnecting),
                link.lastError?.shortReason() ?: stringResource(R.string.why_disconnected), stringResource(R.string.conn_stop), BannerAction.STOP,
            )
        }
        is LinkState.Failed -> when (link.error) {
            LinkError.WRONG_KEY ->
                BannerContent(Tone.ERROR, Indicator.DIAMOND, stringResource(R.string.bn_wrong_key), stringResource(R.string.bn_wrong_key_sub), stringResource(R.string.bn_fix_key), BannerAction.FIX_KEY)
            LinkError.NO_PERMISSION ->
                BannerContent(Tone.WARN, Indicator.DOT, stringResource(R.string.bn_allow_nearby), stringResource(R.string.bn_allow_nearby_sub), stringResource(R.string.band_grant_permission), BannerAction.ALLOW_NEARBY)
            LinkError.BLUETOOTH_OFF ->
                BannerContent(Tone.WARN, Indicator.DOT, stringResource(R.string.bn_bluetooth_off), stringResource(R.string.bn_bluetooth_off_sub), stringResource(R.string.bn_turn_on), BannerAction.TURN_ON_BLUETOOTH)
            LinkError.CANT_REACH ->
                BannerContent(Tone.ERROR, Indicator.DIAMOND, stringResource(R.string.bn_cant_reach), stringResource(R.string.bn_cant_reach_sub), stringResource(R.string.conn_retry), BannerAction.TRY_AGAIN)
            LinkError.NOT_BOUND ->
                BannerContent(Tone.ERROR, Indicator.DIAMOND, stringResource(R.string.bn_not_bound), link.error.shortReason(), stringResource(R.string.bn_fix_key), BannerAction.FIX_KEY)
            else ->
                BannerContent(Tone.ERROR, Indicator.DIAMOND, stringResource(R.string.bn_failed), link.error.shortReason(), stringResource(R.string.conn_retry), BannerAction.TRY_AGAIN)
        }
    }
}

/**
 * The connection banner for the top of Today and Band: shows nothing while connected, otherwise
 * the state and the one action that helps. [onOpenDetails] opens the connection-errors sheet.
 */
@Composable
fun ConnectionBanner(modifier: Modifier = Modifier, onOpenDetails: (() -> Unit)? = null, vm: SetupViewModel = viewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val navigator = nav
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val waiting = (state.link as? LinkState.Waiting)?.retryAtMillis
    LaunchedEffect(waiting) {
        while (waiting != null && now < waiting) {
            delay(1000)
            now = System.currentTimeMillis()
        }
    }
    var askNearby by remember { mutableStateOf(false) }
    val nearbyLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> if (granted) vm.connect() }
    val bluetoothLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { }

    val content = bannerFor(state, now) ?: return
    StatusBanner(
        tone = content.tone,
        indicator = content.indicator,
        title = content.title,
        subtitle = content.subtitle,
        action = content.action,
        actionFilled = content.actionFilled,
        count = content.count,
        modifier = modifier,
        onClick = onOpenDetails,
        onAction = {
            when (content.onAction) {
                BannerAction.SET_UP, BannerAction.FIX_KEY -> navigator.push(Route.Setup)
                BannerAction.CONNECT, BannerAction.TRY_AGAIN -> vm.connect()
                BannerAction.STOP -> vm.disconnect()
                BannerAction.RETRY_NOW -> vm.retryNow()
                BannerAction.TURN_ON_BLUETOOTH -> {
                    val allowed = context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
                    if (allowed) runCatching { bluetoothLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) } else askNearby = true
                }
                BannerAction.ALLOW_NEARBY -> askNearby = true
                null -> Unit
            }
        },
    )
    if (askNearby) {
        PermissionSheet(
            spec = nearbyPermissionSpec(),
            onAllow = {
                askNearby = false
                nearbyLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
            },
            onDismiss = { askNearby = false },
        )
    }
}

/** The Nearby devices permission sheet's text. */
@Composable
fun nearbyPermissionSpec() = PermissionSpec(
    icon = R.drawable.ic_shield_check,
    eyebrow = stringResource(R.string.perm_nearby_eyebrow),
    title = stringResource(R.string.perm_nearby_title),
    body = stringResource(R.string.perm_nearby_body),
    reasons = listOf(stringResource(R.string.perm_nearby_why1), stringResource(R.string.perm_nearby_why2)),
    privacy = stringResource(R.string.perm_nearby_privacy),
    allowLabel = stringResource(R.string.band_grant_permission),
    laterLabel = stringResource(R.string.perm_not_now),
)
