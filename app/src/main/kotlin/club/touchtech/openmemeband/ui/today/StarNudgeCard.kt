package club.touchtech.openmemeband.ui.today

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.StarNudge
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.theme.Omb

/** The one-time card asking for a star on GitHub. Either button hides it for good. */
@Composable
fun StarNudgeCard(onDone: () -> Unit, modifier: Modifier = Modifier) {
    val c = Omb.colors
    val context = LocalContext.current
    Row(
        modifier.fillMaxWidth().clip(OmbShapes.banner).background(c.surfaceContainer).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(44.dp).clip(CircleShape).background(c.sunContainer), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_star), null, Modifier.size(22.dp), tint = c.onSunContainer)
        }
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.star_nudge_title), style = Omb.text.tileLabel, color = c.text)
            Text(stringResource(R.string.star_nudge_sub), style = Omb.text.rowSub, color = c.textSecondary)
        }
        PillButton(
            stringResource(R.string.star_nudge_action),
            onClick = {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(StarNudge.REPO_URL))) }
                onDone()
            },
        )
        Icon(
            painterResource(R.drawable.ic_close),
            stringResource(R.string.star_nudge_close),
            Modifier.size(32.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onDone).padding(6.dp),
            tint = c.textSecondary,
        )
    }
}
