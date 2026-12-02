package club.touchtech.openmemeband.ui.today

import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.StarNudge
import club.touchtech.openmemeband.ui.components.NudgeCard
import club.touchtech.openmemeband.ui.theme.Omb

/** The one-time card asking for a star on GitHub. Either button hides it for good. */
@Composable
fun StarNudgeCard(onDone: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    NudgeCard(
        icon = R.drawable.ic_star,
        title = stringResource(R.string.star_nudge_title),
        subtitle = stringResource(R.string.star_nudge_sub),
        action = stringResource(R.string.star_nudge_action),
        onAction = {
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(StarNudge.REPO_URL))) }
            onDone()
        },
        closeLabel = stringResource(R.string.star_nudge_close),
        onClose = onDone,
        modifier = modifier,
        disc = Omb.colors.sunContainer,
        mark = Omb.colors.onSunContainer,
    )
}
