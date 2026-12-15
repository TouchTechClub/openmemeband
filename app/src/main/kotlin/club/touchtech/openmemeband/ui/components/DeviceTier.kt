package club.touchtech.openmemeband.ui.components

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.devices.SupportTier
import club.touchtech.openmemeband.ui.theme.Omb

@StringRes
private fun SupportTier.label(): Int = when (this) {
    SupportTier.TESTED -> R.string.device_tier_tested
    SupportTier.COMMUNITY_REPORTED -> R.string.device_tier_community
    SupportTier.UNKNOWN -> R.string.device_tier_unknown
}

@DrawableRes
private fun SupportTier.icon(): Int = when (this) {
    SupportTier.TESTED -> R.drawable.ic_check
    SupportTier.COMMUNITY_REPORTED -> R.drawable.ic_flag
    SupportTier.UNKNOWN -> R.drawable.ic_help_outline
}

@Composable
private fun SupportTier.colors(): Pair<Color, Color> = when (this) {
    SupportTier.TESTED -> Omb.colors.mintContainer to Omb.colors.onMintContainer
    SupportTier.COMMUNITY_REPORTED -> Omb.colors.surfaceContainer to Omb.colors.text
    SupportTier.UNKNOWN -> Omb.colors.sunContainer to Omb.colors.onSunContainer
}

/** "Tested", "Community-reported" or "Untested": the small pill next to a device's name. */
@Composable
fun TierBadge(tier: SupportTier, modifier: Modifier = Modifier) {
    val (container, content) = tier.colors()
    val label = stringResource(tier.label())
    Row(
        modifier
            .height(24.dp)
            .clip(CircleShape)
            .background(container)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(painterResource(tier.icon()), null, Modifier.size(12.dp), tint = content)
        Text(label, style = Omb.text.meta.copy(fontWeight = Omb.text.chip.fontWeight), color = content, maxLines = 1)
    }
}

/**
 * What a community-reported or untested device means for the user: some features may be missing
 * or hidden, and a device report helps. Shows nothing for a tested device. Never blocks anything.
 */
@Composable
fun DeviceTierNote(tier: SupportTier, modifier: Modifier = Modifier) {
    val (title, body) = when (tier) {
        SupportTier.TESTED -> return
        SupportTier.COMMUNITY_REPORTED -> R.string.device_note_community_title to R.string.device_note_community_body
        SupportTier.UNKNOWN -> R.string.device_note_unknown_title to R.string.device_note_unknown_body
    }
    val c = Omb.colors
    Row(
        modifier.fillMaxWidth().clip(OmbShapes.banner).background(c.sunContainer).padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(painterResource(tier.icon()), null, Modifier.padding(top = 2.dp).size(20.dp), tint = c.onSunContainer)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(title), style = Omb.text.rowTitle, color = c.onSunContainer)
            Text(stringResource(body), style = Omb.text.rowSub, color = c.onSunContainer)
        }
    }
}
