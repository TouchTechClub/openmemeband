package club.touchtech.openmemeband.ui.band

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.Downloads
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.theme.Omb

/** The faces and apps screen's overflow menu. */
@Composable
internal fun FacesAppsMenu(enabled: Boolean, onInstallLink: () -> Unit, onAiFace: () -> Unit) {
    val c = Omb.colors
    var open by remember { mutableStateOf(false) }
    val more = stringResource(R.string.fa_more)
    Box {
        Box(
            Modifier.size(40.dp).clip(CircleShape).clickable(onClickLabel = more, role = Role.Button) { open = true },
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.ic_more_vert), more, Modifier.size(22.dp), tint = c.text)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = c.surfaceContainer) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.fa_install_link), style = Omb.text.body, color = c.text) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_link), null, Modifier.size(20.dp), tint = c.textSecondary) },
                enabled = enabled,
                onClick = {
                    open = false
                    onInstallLink()
                },
            )
            // Just text to copy: works with no band, no store and no network.
            DropdownMenuItem(
                text = { Text(stringResource(R.string.fa_ai_title), style = Omb.text.body, color = c.text) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_auto_awesome), null, Modifier.size(20.dp), tint = c.textSecondary) },
                onClick = {
                    open = false
                    onAiFace()
                },
            )
        }
    }
}

/** Asks for an https link to a face or band app file, then installs it. */
@Composable
internal fun InstallLinkSheet(onInstall: (String) -> Unit, onDismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    val url = Downloads.httpsUrl(text)
    OmbSheet(onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.fa_install_link), style = BandType.sheetTitle, color = Omb.colors.text)
            Text(stringResource(R.string.fa_install_link_body), style = Omb.text.body, color = Omb.colors.textSecondary)
        }
        CodeField(
            stringResource(R.string.fa_install_link_field),
            text,
            { text = it },
            placeholder = "https://",
            keyboardType = KeyboardType.Uri,
            error = if (text.isNotBlank() && url == null) stringResource(R.string.fa_install_link_bad) else null,
        )
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(stringResource(R.string.fa_install_link_go), { url?.let(onInstall) }, Modifier.fillMaxWidth(), large = true, enabled = url != null)
            PillButton(stringResource(R.string.cancel), onDismiss, Modifier.fillMaxWidth(), style = PillStyle.TEXT)
        }
    }
}
