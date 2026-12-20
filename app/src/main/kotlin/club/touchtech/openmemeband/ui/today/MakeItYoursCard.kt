package club.touchtech.openmemeband.ui.today

import android.Manifest
import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.CompanionLink
import club.touchtech.openmemeband.health.HealthConnectExport
import club.touchtech.openmemeband.ui.LocalSnackbar
import club.touchtech.openmemeband.ui.alerts.Chevron
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.PermissionSheet
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.settings.MultiPermissionSheet
import club.touchtech.openmemeband.ui.settings.ProfileEditorSheet
import club.touchtech.openmemeband.ui.settings.companionPermissionSpec
import club.touchtech.openmemeband.ui.settings.firstRunPermissionItems
import club.touchtech.openmemeband.ui.settings.healthConnectPermissionSpec
import club.touchtech.openmemeband.ui.settings.profileSummary
import club.touchtech.openmemeband.ui.settings.rememberSettingsResumeTick
import club.touchtech.openmemeband.ui.theme.Omb
import kotlinx.coroutines.launch

/**
 * The "Make it yours" card on Today, once setup is done: Health Connect, call and message alerts,
 * wake on nearby band, and profile and goals, each optional. A row that gets done stays, ticked,
 * until the card goes; the card goes for good when dismissed or once all of them are done.
 * Shows nothing while any of that is still loading, so it never flashes up for someone set up.
 */
@Composable
fun MakeItYoursCard(
    modifier: Modifier = Modifier,
    vm: MakeItYoursViewModel = viewModel(),
    features: FeaturesViewModel = viewModel(),
    health: HealthViewModel = viewModel(),
) {
    val c = Omb.colors
    val context = LocalContext.current
    val resources = LocalResources.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val tick = rememberSettingsResumeTick()
    val base by vm.base.collectAsStateWithLifecycle()
    val bandAddress = base?.bandAddress
    val profile = base?.profile

    var askHc by remember { mutableStateOf(false) }
    var showAlertsPerms by remember { mutableStateOf(false) }
    var askCompanion by remember { mutableStateOf(false) }
    var editingProfile by remember { mutableStateOf(false) }
    var permRefresh by remember { mutableIntStateOf(0) }
    var companionRefresh by remember { mutableIntStateOf(0) }

    // Registered before anything is hidden, so a result that finishes the card still lands.
    val hcLauncher = rememberLauncherForActivityResult(HealthConnectExport.permissionContract()) { result ->
        if (result.isNotEmpty()) health.setHealthConnect(true)
    }
    val companionDialog = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK && bandAddress != null) {
            // Android 10–12 report the new association only through this result.
            CompanionLink.observe(context, bandAddress)
        }
        companionRefresh++
    }
    val permItems = firstRunPermissionItems()

    val available = remember(tick) { health.healthConnectAvailability() == HealthConnectExport.Availability.AVAILABLE }
    val hcEnabled by health.healthConnectEnabledFlow.collectAsStateWithLifecycle()
    val hcStatus by health.healthConnect.collectAsStateWithLifecycle()
    // Null until first read, so the card waits rather than showing Health Connect as not done.
    // Not read at all once the card is over (or before setup), since Today is always composed.
    val active = base != null
    val hcGranted by produceState<Set<String>?>(null, tick, hcStatus, available, active) {
        value = when {
            !active -> null
            available -> runCatching { health.healthConnectGranted() }.getOrDefault(emptySet())
            else -> emptySet()
        }
    }
    val grantedPerms = remember(tick, permRefresh, permItems) { permItems.count { it.granted(context) } }
    val allPerms = grantedPerms == permItems.size && permItems.isNotEmpty()
    val associated = remember(bandAddress, tick, companionRefresh) {
        bandAddress != null && runCatching { CompanionLink.isAssociated(context, bandAddress) }.getOrDefault(false)
    }
    val granted = hcGranted
    val hcDone = hcEnabled && !granted.isNullOrEmpty()
    val profileDone = profile != null
    // Health Connect missing from the phone counts as nothing left to do there.
    val allDone = (!available || hcDone) && allPerms && associated && profileDone
    val ready = active && granted != null

    LaunchedEffect(ready, allDone) { if (ready && allDone) vm.finish() }

    if (ready && !allDone) {
        Column(
            modifier
                .fillMaxWidth()
                .clip(OmbShapes.banner)
                .border(1.dp, c.textSecondary.copy(alpha = 0.3f), OmbShapes.banner)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Header(onDismiss = vm::finish)
            if (available) {
                EssentialRow(
                    icon = R.drawable.ic_sync,
                    tile = c.mintContainer,
                    mark = c.onMintContainer,
                    title = stringResource(R.string.h_hc_title),
                    subtitle = if (hcDone) {
                        stringResource(R.string.miy_hc_done, granted.orEmpty().size, HealthConnectExport.PERMISSIONS.size)
                    } else {
                        stringResource(R.string.miy_hc_sub)
                    },
                    done = hcDone,
                    onClick = { if (granted.isNullOrEmpty()) askHc = true else health.setHealthConnect(true) },
                )
            }
            EssentialRow(
                icon = R.drawable.ic_notifications,
                tile = c.primaryContainer,
                mark = c.onPrimaryContainer,
                title = stringResource(R.string.miy_alerts_title),
                subtitle = if (grantedPerms > 0) {
                    stringResource(R.string.miy_alerts_some, grantedPerms, permItems.size)
                } else {
                    stringResource(R.string.miy_alerts_sub)
                },
                done = allPerms,
                onClick = { showAlertsPerms = true },
            )
            EssentialRow(
                icon = R.drawable.ic_watch,
                tile = c.mintContainer,
                mark = c.onMintContainer,
                title = stringResource(R.string.companion_title),
                subtitle = stringResource(if (associated) R.string.miy_companion_done else R.string.settings_companion_sub),
                done = associated,
                onClick = { if (!associated) askCompanion = true },
            )
            EssentialRow(
                icon = R.drawable.ic_accessibility,
                tile = c.sunContainer,
                mark = c.onSunContainer,
                title = stringResource(R.string.miy_profile_title),
                subtitle = if (profile != null) profileSummary(profile) else stringResource(R.string.miy_profile_sub),
                done = profileDone,
                onClick = { editingProfile = true },
            )
        }
    }

    // The sheets live outside the card, so finishing the last row doesn't pull one away mid-use.
    if (showAlertsPerms) {
        MultiPermissionSheet(
            eyebrow = stringResource(R.string.settings_perms_eyebrow),
            title = stringResource(R.string.settings_perms_title),
            body = stringResource(R.string.settings_perms_body),
            privacy = stringResource(R.string.settings_perms_privacy),
            items = permItems,
            onResult = { result ->
                // As the Alerts screen does: call alerts turn on once the phone state is readable.
                if (result[Manifest.permission.READ_PHONE_STATE] == true) features.update { it.copy(callsOn = true) }
                permRefresh++
            },
            onDone = {
                showAlertsPerms = false
                permRefresh++
            },
        )
    }
    if (askHc) {
        PermissionSheet(
            spec = healthConnectPermissionSpec(),
            onAllow = {
                askHc = false
                hcLauncher.launch(HealthConnectExport.PERMISSIONS)
            },
            onDismiss = { askHc = false },
        )
    }
    if (askCompanion && bandAddress != null) {
        PermissionSheet(
            spec = companionPermissionSpec(),
            onAllow = {
                askCompanion = false
                CompanionLink.associate(
                    activityContext = context,
                    address = bandAddress,
                    launch = { companionDialog.launch(IntentSenderRequest.Builder(it).build()) },
                    onDone = { companionRefresh++ },
                    onFailed = { error -> scope.launch { snackbar.showSnackbar(resources.getString(R.string.companion_failed, error?.toString() ?: "?")) } },
                )
            },
            onDismiss = { askCompanion = false },
        )
    }
    if (editingProfile) {
        ProfileEditorSheet(
            profile,
            onSave = {
                features.saveProfile(it)
                editingProfile = false
            },
            onDismiss = { editingProfile = false },
        )
    }
}

/** "Make it yours" · Optional, Dismiss on the right, then the one-line explanation. */
@Composable
private fun Header(onDismiss: () -> Unit) {
    val c = Omb.colors
    Column {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.miy_title), style = Omb.text.cardTitle, color = c.text, modifier = Modifier.padding(start = 4.dp))
            Text(
                stringResource(R.string.miy_optional),
                style = Omb.text.meta,
                color = c.textSecondary,
                modifier = Modifier.clip(CircleShape).background(c.surfaceContainer).padding(horizontal = 8.dp, vertical = 2.dp),
            )
            Box(Modifier.weight(1f))
            Text(
                stringResource(R.string.miy_dismiss),
                style = Omb.text.meta.copy(fontWeight = Omb.text.chip.fontWeight),
                color = c.textSecondary,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onDismiss)
                    .heightIn(min = 36.dp)
                    .padding(horizontal = 10.dp, vertical = 10.dp),
            )
        }
        Text(stringResource(R.string.miy_sub), style = Omb.text.rowSub, color = c.textSecondary, modifier = Modifier.padding(start = 4.dp))
    }
}

/** One extra: tinted icon square, title and line, then a chevron, or a tick (muted) once done. */
@Composable
private fun EssentialRow(
    @DrawableRes icon: Int,
    tile: Color,
    mark: Color,
    title: String,
    subtitle: String,
    done: Boolean,
    onClick: () -> Unit,
) {
    val c = Omb.colors
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .clip(OmbShapes.small)
            .background(c.surfaceContainer)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val muted = Modifier.alpha(if (done) 0.6f else 1f)
        Box(muted) { IconTile(icon, tile, mark, size = 36.dp) }
        Column(Modifier.weight(1f).then(muted)) {
            Text(title, style = Omb.text.rowTitle, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = Omb.text.rowSub, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (done) {
            Box(Modifier.size(24.dp).clip(CircleShape).background(c.mintContainer), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_check), stringResource(R.string.miy_done), Modifier.size(16.dp), tint = c.onMintContainer)
            }
        } else {
            Chevron()
        }
    }
}
