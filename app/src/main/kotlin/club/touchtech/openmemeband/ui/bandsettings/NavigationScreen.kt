package club.touchtech.openmemeband.ui.bandsettings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features.MapsNavigation
import club.touchtech.openmemeband.features.NotificationForwarder
import club.touchtech.openmemeband.ui.alerts.Perm
import club.touchtech.openmemeband.ui.alerts.PermissionSheets
import club.touchtech.openmemeband.ui.alerts.rememberPermissionFlow
import club.touchtech.openmemeband.ui.alerts.rememberResumeTick
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SwitchListRow
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb

private enum class NavState { READY, ACTIVE, OFF, MISSING, NO_ACCESS }

/** Google Maps directions on the band's Navigate app: status, the two switches, and what it shows. */
@Composable
fun NavigationScreen() {
    val viewModel: FeaturesViewModel = viewModel()
    val s by viewModel.settings.collectAsStateWithLifecycle()
    val status by viewModel.navigation.collectAsStateWithLifecycle()
    val apps by viewModel.bandApps.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val link by context.bandManager.link.collectAsStateWithLifecycle()
    val navigator = nav
    val perms = rememberPermissionFlow()
    val resume = rememberResumeTick()
    val hasAccess = remember(resume) { NotificationForwarder.hasAccess(context) }
    // The band's app list is read after login; until then, trust what the navigation feature last saw.
    val installed = apps?.any { it.packageName == MapsNavigation.NAV_APP } ?: status.bandAppInstalled
    val state = when {
        !installed -> NavState.MISSING
        !s.navOn -> NavState.OFF
        !hasAccess -> NavState.NO_ACCESS
        status.active && link is LinkState.Connected -> NavState.ACTIVE
        else -> NavState.READY
    }
    PermissionSheets(perms)

    PushedScreen(stringResource(R.string.bandsettings_nav_title), onBack = { navigator.back() }) {
        item {
            PreviewCard(
                state = state,
                autoOpen = s.navAutoOpen,
                onFix = {
                    when (state) {
                        NavState.MISSING -> navigator.push(Route.FacesApps)
                        NavState.NO_ACCESS -> perms.ask(Perm.NOTIFICATION_ACCESS)
                        else -> Unit
                    }
                },
            )
        }
        item {
            RowGroup {
                row {
                    SwitchListRow(stringResource(R.string.bandsettings_nav_send), stringResource(R.string.bandsettings_nav_send_sub), checked = s.navOn) { on ->
                        viewModel.update { it.copy(navOn = on) }
                    }
                }
                row {
                    SwitchListRow(
                        stringResource(R.string.bandsettings_nav_auto),
                        stringResource(R.string.bandsettings_nav_auto_sub),
                        checked = s.navAutoOpen,
                        enabled = s.navOn,
                    ) { on -> viewModel.update { it.copy(navAutoOpen = on) } }
                }
            }
        }
        item { ShowsCard() }
        item {
            Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Note(R.drawable.ic_notifications_active, stringResource(R.string.bandsettings_nav_note_access), onClick = if (hasAccess) null else ({ perms.ask(Perm.NOTIFICATION_ACCESS) }))
                Note(R.drawable.ic_shield, stringResource(R.string.bandsettings_nav_note_logs))
            }
        }
    }
}

@Composable
private fun PreviewCard(state: NavState, autoOpen: Boolean, onFix: () -> Unit) {
    val c = Omb.colors
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(32.dp)).background(c.mintContainer).padding(20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        BandPreview()
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val ok = state == NavState.READY || state == NavState.ACTIVE
            Row(
                Modifier.height(26.dp).clip(CircleShape).background(c.surface).padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(painterResource(if (ok) R.drawable.ic_check_circle else R.drawable.ic_error), null, Modifier.size(14.dp), tint = c.onMintContainer)
                Text(
                    stringResource(
                        when (state) {
                            NavState.READY -> R.string.bandsettings_nav_ready
                            NavState.ACTIVE -> R.string.bandsettings_nav_active
                            NavState.OFF -> R.string.bandsettings_nav_off
                            NavState.MISSING -> R.string.bandsettings_nav_missing
                            NavState.NO_ACCESS -> R.string.bandsettings_nav_no_access
                        },
                    ),
                    style = Omb.text.meta.copy(fontWeight = Omb.text.chip.fontWeight),
                    color = c.onMintContainer,
                )
            }
            Text(stringResource(R.string.bandsettings_nav_hero), style = Omb.text.cardTitle.copy(fontSize = 20.sp, lineHeight = 25.sp), color = c.onMintContainer)
            Text(
                stringResource(
                    when (state) {
                        NavState.READY -> if (autoOpen) R.string.bandsettings_nav_body_ready else R.string.bandsettings_nav_body_manual
                        NavState.ACTIVE -> R.string.bandsettings_nav_body_active
                        NavState.OFF -> R.string.bandsettings_nav_body_off
                        NavState.MISSING -> R.string.bandsettings_nav_body_missing
                        NavState.NO_ACCESS -> R.string.bandsettings_nav_body_no_access
                    },
                ),
                style = Omb.text.rowSub.copy(lineHeight = 19.sp),
                color = c.onMintContainer,
            )
            when (state) {
                NavState.MISSING -> PillButton(stringResource(R.string.bandsettings_nav_open_faces), onFix, container = c.onMintContainer, content = c.mintContainer)
                NavState.NO_ACCESS -> PillButton(stringResource(R.string.alerts_allow), onFix, container = c.onMintContainer, content = c.mintContainer)
                else -> Unit
            }
        }
    }
}

/** A drawing of the band showing a turn, as Navigate does. */
@Composable
private fun BandPreview() {
    val c = Omb.colors
    Box(Modifier.width(124.dp).height(200.dp).clip(RoundedCornerShape(44.dp)).background(c.text).padding(8.dp)) {
        Column(
            Modifier.fillMaxSize().clip(RoundedCornerShape(36.dp)).background(c.inverseSurface).padding(horizontal = 10.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(painterResource(R.drawable.ic_turn_left), null, Modifier.size(40.dp), tint = c.mintContainer)
            Text(stringResource(R.string.bandsettings_nav_preview_distance), style = Omb.text.figureM.copy(fontSize = 24.sp, lineHeight = 26.sp), color = c.inverseOnSurface)
            Text(stringResource(R.string.bandsettings_nav_preview_street), style = Omb.text.meta.copy(lineHeight = 15.sp), color = c.inverseOnSurface, textAlign = TextAlign.Center)
            Spacer(Modifier.weight(1f))
            Text(stringResource(R.string.bandsettings_nav_preview_eta), style = Omb.text.meta, color = c.mintContainer)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ShowsCard() {
    val c = Omb.colors
    val items = listOf(
        R.string.bandsettings_nav_shows_arrow, R.string.bandsettings_nav_shows_distance, R.string.bandsettings_nav_shows_street,
        R.string.bandsettings_nav_shows_arrival, R.string.bandsettings_nav_shows_left, R.string.bandsettings_nav_shows_time_left,
        R.string.bandsettings_nav_shows_phone, R.string.bandsettings_nav_shows_arrived,
    )
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(c.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(stringResource(R.string.bandsettings_nav_shows), style = Omb.text.rowTitle, color = c.text)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items.forEach {
                Box(Modifier.height(30.dp).clip(CircleShape).background(c.surface).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                    Text(stringResource(it), style = Omb.text.rowSub.copy(fontWeight = Omb.text.meta.fontWeight), color = c.text)
                }
            }
        }
    }
}

/** An icon and a line of secondary text; tappable when [onClick] is set. */
@Composable
internal fun Note(icon: Int, text: String, onClick: (() -> Unit)? = null) {
    val c = Omb.colors
    Row(
        if (onClick != null) Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onClick) else Modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(painterResource(icon), null, Modifier.size(16.dp), tint = if (onClick != null) c.primary else c.textSecondary)
        Text(text, style = Omb.text.rowSub, color = if (onClick != null) c.primary else c.textSecondary)
    }
}
