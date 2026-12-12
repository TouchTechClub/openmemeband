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
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.theme.Omb

/**
 * Asked before a face from a file or a link goes to the band: those skip the store's checks.
 * [script] when the face runs a script, which gets the stronger warning. Dismissing means no.
 */
@Composable
internal fun UntrustedFaceSheet(script: Boolean, onInstall: () -> Unit, onCancel: () -> Unit) {
    OmbSheet(onCancel) { UntrustedFaceContent(script, onInstall, onCancel) }
}

@Composable
internal fun ColumnScope.UntrustedFaceContent(script: Boolean, onInstall: () -> Unit, onCancel: () -> Unit) {
    val c = Omb.colors
    Box(
        Modifier.size(64.dp).clip(RoundedCornerShape(22.dp)).background(if (script) c.roseContainer else c.sunContainer),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(if (script) R.drawable.ic_error else R.drawable.ic_shield),
            null,
            Modifier.size(30.dp),
            tint = if (script) c.onRoseContainer else c.onSunContainer,
        )
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.fa_untrusted_title), style = BandType.sheetTitle, color = c.text)
        Text(
            stringResource(if (script) R.string.fa_untrusted_script_body else R.string.fa_untrusted_body),
            style = Omb.text.body,
            color = c.textSecondary,
        )
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (script) {
            PillButton(
                stringResource(R.string.fa_untrusted_script_install),
                onInstall,
                Modifier.fillMaxWidth(),
                style = PillStyle.TONAL,
                large = true,
                container = c.roseContainer,
                content = c.onRoseContainer,
            )
        } else {
            PillButton(stringResource(R.string.fa_untrusted_install), onInstall, Modifier.fillMaxWidth(), large = true)
        }
        PillButton(stringResource(R.string.cancel), onCancel, Modifier.fillMaxWidth(), style = PillStyle.TEXT)
    }
}
