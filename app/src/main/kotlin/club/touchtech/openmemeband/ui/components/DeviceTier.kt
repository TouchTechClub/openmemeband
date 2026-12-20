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
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.devices.SupportTier
import club.touchtech.openmemeband.protocol.devices.Unsupported
import club.touchtech.openmemeband.ui.theme.Omb

@StringRes
private fun SupportTier.label(): Int = when (this) {
    SupportTier.TESTED -> R.string.device_tier_tested
    SupportTier.COMMUNITY_TESTED -> R.string.device_tier_community
    SupportTier.UNKNOWN -> R.string.device_tier_unknown
}

@DrawableRes
private fun SupportTier.icon(): Int = when (this) {
    SupportTier.TESTED -> R.drawable.ic_check
    SupportTier.COMMUNITY_TESTED -> R.drawable.ic_flag
    SupportTier.UNKNOWN -> R.drawable.ic_help_outline
}

/**
 * The tier as a plain coloured tag, for lists of devices to choose from: Tested in mint,
 * Community-tested in sun, Untested in rose, so the three read apart at a glance.
 */
@Composable
fun TierTag(tier: SupportTier, modifier: Modifier = Modifier) {
    val c = Omb.colors
    val (container, content) = when (tier) {
        SupportTier.TESTED -> c.mintContainer to c.onMintContainer
        SupportTier.COMMUNITY_TESTED -> c.sunContainer to c.onSunContainer
        SupportTier.UNKNOWN -> c.roseContainer to c.onRoseContainer
    }
    Text(
        stringResource(tier.label()),
        style = Omb.text.meta.copy(fontWeight = FontWeight.ExtraBold),
        color = content,
        maxLines = 1,
        modifier = modifier.clip(CircleShape).background(container).padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

/**
 * "Not supported yet" for a device that may work one day (Bluetooth LE, pairing without a Xiaomi
 * account), "Not supported" for one that won't.
 */
@StringRes
fun Unsupported.label(): Int = when (this) {
    Unsupported.BLUETOOTH_LE_ONLY -> R.string.device_unsupported_yet
    Unsupported.WEAR_OS -> R.string.device_unsupported
    Unsupported.LOCAL_PAIRING -> R.string.device_unsupported_yet
}

/** The reason in a few words, for a list row. */
@StringRes
fun Unsupported.shortReason(): Int = when (this) {
    Unsupported.BLUETOOTH_LE_ONLY -> R.string.device_unsupported_ble_short
    Unsupported.WEAR_OS -> R.string.device_unsupported_wear_os_short
    Unsupported.LOCAL_PAIRING -> R.string.device_unsupported_local_pairing_short
}

/**
 * In place of a [TierTag] for a device that can't work with the app: a muted tag, so it reads as
 * switched off rather than as one more tier.
 */
@Composable
fun UnsupportedTag(reason: Unsupported, modifier: Modifier = Modifier) {
    val c = Omb.colors
    Text(
        stringResource(reason.label()),
        style = Omb.text.meta.copy(fontWeight = FontWeight.ExtraBold),
        color = c.textSecondary,
        maxLines = 1,
        modifier = modifier.clip(CircleShape).background(c.textSecondary.copy(alpha = 0.14f)).padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

/**
 * [DeviceTierNote] in one compact strip ("Community-tested: Not checked by the team, …"), for
 * screens that should stay light. Shows nothing for a tested device.
 */
@Composable
fun DeviceTierStrip(tier: SupportTier, modifier: Modifier = Modifier) {
    val body = when (tier) {
        SupportTier.TESTED -> return
        SupportTier.COMMUNITY_TESTED -> R.string.device_note_community_body
        SupportTier.UNKNOWN -> R.string.device_note_unknown_body
    }
    val c = Omb.colors
    val label = stringResource(R.string.device_tier_label, stringResource(tier.label()))
    val text = stringResource(body)
    Row(
        modifier.fillMaxWidth().clip(OmbShapes.small).background(c.sunContainer).padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(painterResource(tier.icon()), null, Modifier.padding(top = 1.dp).size(16.dp), tint = c.onSunContainer)
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold)) { append(label) }
                append(' ')
                append(text)
            },
            style = Omb.text.rowSub.copy(lineHeight = 1.35.em),
            color = c.onSunContainer,
            modifier = Modifier.weight(1f),
        )
    }
}
