package club.touchtech.openmemeband.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.components.PermissionSpec

/** "Allow location all the time", for the phone's GPS during band workouts. */
@Composable
internal fun locationPermissionSpec() = PermissionSpec(
    icon = R.drawable.ic_shield_check,
    eyebrow = stringResource(R.string.settings_perm_location_eyebrow),
    title = stringResource(R.string.settings_perm_location_title),
    body = stringResource(R.string.settings_perm_location_body),
    reasons = listOf(stringResource(R.string.settings_perm_location_why1), stringResource(R.string.settings_perm_location_why2)),
    privacy = stringResource(R.string.settings_perm_location_privacy),
    allowLabel = stringResource(R.string.settings_perm_open_settings),
    laterLabel = stringResource(R.string.perm_not_now),
)

/** "Allow Health Connect", before the system's own kind-by-kind screen. */
@Composable
internal fun healthConnectPermissionSpec() = PermissionSpec(
    icon = R.drawable.ic_shield_check,
    eyebrow = stringResource(R.string.settings_perm_hc_eyebrow),
    title = stringResource(R.string.settings_perm_hc_title),
    body = stringResource(R.string.settings_perm_hc_body),
    reasons = listOf(stringResource(R.string.settings_perm_hc_why1), stringResource(R.string.settings_perm_hc_why2)),
    privacy = stringResource(R.string.settings_perm_hc_privacy),
    allowLabel = stringResource(R.string.settings_perm_hc_allow),
    laterLabel = stringResource(R.string.perm_not_now),
)

/** "Wake the app near your band", before Android's companion device dialog. */
@Composable
internal fun companionPermissionSpec() = PermissionSpec(
    icon = R.drawable.ic_shield_check,
    eyebrow = stringResource(R.string.settings_perm_companion_eyebrow),
    title = stringResource(R.string.settings_perm_companion_title),
    body = stringResource(R.string.settings_perm_companion_body),
    reasons = listOf(stringResource(R.string.settings_perm_companion_why1), stringResource(R.string.settings_perm_companion_why2)),
    privacy = stringResource(R.string.settings_perm_companion_privacy),
    allowLabel = stringResource(R.string.band_grant_permission),
    laterLabel = stringResource(R.string.perm_not_now),
)
