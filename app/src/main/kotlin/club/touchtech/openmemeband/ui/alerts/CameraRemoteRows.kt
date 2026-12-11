package club.touchtech.openmemeband.ui.alerts

import android.app.Application
import android.content.Context
import android.content.Intent
import android.provider.MediaStore
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.CameraRemoteStatus
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.RowGroupScope
import club.touchtech.openmemeband.ui.components.SwitchListRow
import club.touchtech.openmemeband.ui.theme.Omb

class CameraRemoteViewModel(application: Application) : AndroidViewModel(application) {
    private val camera = application.features.camera
    val status = camera.status
    val visible = camera.visible
    val link = application.bandManager.link

    fun refresh() = camera.refresh()
    fun set(enabled: Boolean) = camera.set(enabled)
}

/** What the camera-remote rows show; collected once by the screen so its row builder can branch on it. */
class CameraRemoteUi(
    val connected: Boolean,
    val visible: Boolean,
    val status: CameraRemoteStatus,
    val onSet: (Boolean) -> Unit,
)

@Composable
fun rememberCameraRemote(): CameraRemoteUi {
    val vm: CameraRemoteViewModel = viewModel()
    val status by vm.status.collectAsStateWithLifecycle()
    val visible by vm.visible.collectAsStateWithLifecycle()
    val link by vm.link.collectAsStateWithLifecycle()
    val connected = link is LinkState.Connected
    // Read once per connection (after login, or here if that hasn't happened yet).
    LaunchedEffect(connected) { if (connected) vm.refresh() }
    return CameraRemoteUi(connected, visible, status, onSet = { vm.set(it) })
}

/**
 * "Camera remote" switch: lets the band's Camera app press the shutter of the phone's camera app.
 * Nothing shows until the band has answered the read, now or in an earlier session.
 */
fun RowGroupScope.cameraRemoteRows(ui: CameraRemoteUi) {
    if (!ui.visible) return
    val s = ui.status
    row {
        val known = s as? CameraRemoteStatus.Known
        SwitchListRow(
            stringResource(R.string.camera_remote),
            stringResource(
                when {
                    !ui.connected -> R.string.camera_remote_offline
                    known == null -> R.string.camera_remote_reading
                    known.saving -> R.string.camera_remote_saving
                    else -> R.string.camera_remote_sub
                },
            ),
            checked = known?.enabled == true,
            enabled = ui.connected && known != null && !known.saving,
            icon = R.drawable.ic_image,
            iconContainer = Omb.colors.roseContainer,
            iconContent = Omb.colors.onRoseContainer,
        ) { on -> ui.onSet(on) }
    }
    if ((s as? CameraRemoteStatus.Known)?.enabled == true) {
        row {
            val context = LocalContext.current
            ListRow(
                title = stringResource(R.string.camera_remote_open),
                subtitle = stringResource(R.string.camera_remote_open_sub),
                onClick = { openPhoneCamera(context) },
                leading = { IconTile(R.drawable.ic_open_in_new, Omb.colors.primaryContainer, Omb.colors.onPrimaryContainer) },
                trailing = { Icon(painterResource(R.drawable.ic_open_in_new), null, Modifier.size(20.dp), tint = Omb.colors.textSecondary) },
            )
        }
    }
}

/** The phone's own camera app, in photo mode; the band's shutter presses its capture button. */
private fun openPhoneCamera(context: Context) {
    runCatching {
        context.startActivity(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.onFailure { LogBook.w("No camera app to open", it) }
}
