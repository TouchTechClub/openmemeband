package club.touchtech.openmemeband.ui.band

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.OutsideFile
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.theme.Omb

/**
 * Asked before a face or app from a file or a link goes to the band; [file] says which, and
 * whether a face runs a script. Dismissing means no.
 */
@Composable
internal fun UntrustedFileSheet(file: OutsideFile, onInstall: () -> Unit, onCancel: () -> Unit) {
    OmbSheet(onCancel) { UntrustedFileContent(file, onInstall, onCancel) }
}

@Composable
internal fun ColumnScope.UntrustedFileContent(file: OutsideFile, onInstall: () -> Unit, onCancel: () -> Unit) {
    val c = Omb.colors
    val (title, body) = when (file) {
        OutsideFile.FACE -> R.string.fa_untrusted_title to R.string.fa_untrusted_body
        OutsideFile.FACE_WITH_SCRIPT -> R.string.fa_untrusted_script_title to R.string.fa_untrusted_script_body
        OutsideFile.FACE_MAYBE_SCRIPT -> R.string.fa_untrusted_maybe_script_title to R.string.fa_untrusted_maybe_script_body
        OutsideFile.APP -> R.string.fa_untrusted_app_title to R.string.fa_untrusted_app_body
    }
    Box(Modifier.size(64.dp).clip(RoundedCornerShape(22.dp)).background(c.sunContainer), contentAlignment = Alignment.Center) {
        Icon(painterResource(R.drawable.ic_shield), null, Modifier.size(30.dp), tint = c.onSunContainer)
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(title), style = BandType.sheetTitle, color = c.text)
        Text(stringResource(body), style = Omb.text.body, color = c.textSecondary)
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PillButton(stringResource(R.string.fa_untrusted_install), onInstall, Modifier.fillMaxWidth(), large = true)
        PillButton(stringResource(R.string.cancel), onCancel, Modifier.fillMaxWidth(), style = PillStyle.TEXT)
    }
}
