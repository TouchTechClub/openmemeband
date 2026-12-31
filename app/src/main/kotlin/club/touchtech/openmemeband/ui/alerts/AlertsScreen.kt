package club.touchtech.openmemeband.ui.alerts

import android.Manifest
import android.app.NotificationManager
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.FeatureState
import club.touchtech.openmemeband.features.NotificationForwarder
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.RowGroupScope
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.SwitchListRow
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.lists.ListsEntryViewModel
import club.touchtech.openmemeband.ui.lists.SosAlertsRow
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb

/** Notifications, calls, phone controls, calendar and contacts: everything the band is told about. */
@Composable
fun AlertsScreen() {
    val viewModel: FeaturesViewModel = viewModel()
    val s by viewModel.settings.collectAsStateWithLifecycle()
    val replies by viewModel.quickReplies.collectAsStateWithLifecycle()
    val held by viewModel.heldBack.collectAsStateWithLifecycle()
    val recent by viewModel.recentApps.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val navigator = nav
    val perms = rememberPermissionFlow()
    val resume = rememberResumeTick()
    var permTick by remember { mutableIntStateOf(0) }

    val hasAccess = remember(resume, permTick) { NotificationForwarder.hasAccess(context) }
    val callsGranted = remember(resume, permTick) { context.granted(Manifest.permission.READ_PHONE_STATE) }
    val calendarGranted = remember(resume, permTick) { context.granted(Manifest.permission.READ_CALENDAR) }
    val contactsGranted = remember(resume, permTick) { context.granted(Manifest.permission.READ_CONTACTS) }
    val notificationsAllowed = remember(resume, permTick) { context.getSystemService(NotificationManager::class.java).areNotificationsEnabled() }
    val dndAccess = remember(resume, permTick) { context.getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted }
    val events by produceState<Int?>(null, resume, permTick, s.calendarOn) {
        value = if (s.calendarOn && calendarGranted) countUpcomingEvents(context) else null
    }
    val starred by produceState<Int?>(null, resume, permTick, s.favouritesOn) {
        value = if (s.favouritesOn && contactsGranted) viewModel.starredCount() else null
    }
    val camera = rememberCameraRemote()
    val entries: ListsEntryViewModel = viewModel()
    val sosShown by entries.sosVisible.collectAsStateWithLifecycle()

    PermissionSheets(perms) { perm, ok ->
        permTick++
        if (ok) {
            when (perm) {
                Perm.CALENDAR -> viewModel.update { it.copy(calendarOn = true) }
                else -> Unit
            }
        }
    }

    PushedScreen(stringResource(R.string.alerts_title), onBack = { navigator.back() }) {
        item {
            Hero(
                s = s,
                hasAccess = hasAccess,
                recent = recent,
                onSwitch = { on ->
                    if (on && !hasAccess) perms.ask(Perm.NOTIFICATION_ACCESS)
                    viewModel.update { it.copy(notificationsOn = on) }
                },
                onAccess = { perms.ask(Perm.NOTIFICATION_ACCESS) },
                onChoose = { navigator.push(Route.Apps) },
            )
        }

        section(R.string.alerts_notifications_section) {
            row {
                NavRow(
                    stringResource(R.string.alerts_when_to_buzz),
                    whenToBuzzSummary(s),
                    icon = R.drawable.ic_bedtime,
                    iconContainer = Omb.colors.sunContainer,
                    iconContent = Omb.colors.onSunContainer,
                ) { navigator.push(Route.WhenToBuzz) }
            }
            row {
                val today = remember(held) { held.count { isToday(it.atMillis) } }
                NavRow(
                    stringResource(R.string.alerts_held_title),
                    if (today == 0) stringResource(R.string.alerts_held_none_today) else stringResource(R.string.alerts_held_count_today, today),
                    icon = R.drawable.ic_history,
                ) { navigator.push(Route.HeldBack) }
            }
        }

        section(R.string.alerts_calls) {
            row {
                NavRow(
                    stringResource(R.string.alerts_calls),
                    callsSummary(s.callsOn && callsGranted, s.answerFromBand, replies, viewModel),
                    icon = R.drawable.ic_phone,
                    iconContainer = Omb.colors.mintContainer,
                    iconContent = Omb.colors.onMintContainer,
                ) { navigator.push(Route.Calls) }
            }
        }

        section(R.string.alerts_phone) {
            row {
                SwitchListRow(stringResource(R.string.alerts_find_phone), stringResource(R.string.alerts_find_phone_sub), checked = s.findPhoneOn, icon = R.drawable.ic_vibration) { on ->
                    viewModel.update { it.copy(findPhoneOn = on) }
                }
            }
            if (s.findPhoneOn && !notificationsAllowed && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                row { HintRow(stringResource(R.string.alerts_find_phone_hint), stringResource(R.string.alerts_allow)) { perms.ask(Perm.POST_NOTIFICATIONS) } }
            }
            row {
                SwitchListRow(
                    stringResource(R.string.alerts_mute),
                    stringResource(if (dndAccess) R.string.alerts_mute_dnd_ok else R.string.alerts_mute_dnd_missing),
                    checked = s.silentSyncOn,
                    icon = R.drawable.ic_notifications_active,
                    iconContainer = Omb.colors.sunContainer,
                    iconContent = Omb.colors.onSunContainer,
                ) { on -> viewModel.update { it.copy(silentSyncOn = on) } }
            }
            if (s.silentSyncOn && !dndAccess) {
                row { HintRow(stringResource(R.string.alerts_mute_hint), stringResource(R.string.alerts_allow)) { perms.ask(Perm.DND) } }
            }
            cameraRemoteRows(camera)
        }

        section(R.string.alerts_calendar_contacts) {
            row {
                val n = events
                SwitchListRow(
                    stringResource(R.string.alerts_calendar),
                    if (n != null) pluralStringResource(R.plurals.alerts_calendar_count, n, n) else stringResource(R.string.alerts_calendar_sub),
                    checked = s.calendarOn && calendarGranted,
                    icon = R.drawable.ic_calendar_today,
                    iconContainer = Omb.colors.mintContainer,
                    iconContent = Omb.colors.onMintContainer,
                ) { on ->
                    if (on && !calendarGranted) perms.ask(Perm.CALENDAR) else viewModel.update { it.copy(calendarOn = on) }
                }
            }
            row {
                val n = starred
                NavRow(
                    stringResource(R.string.alerts_favourites),
                    when {
                        !(s.favouritesOn && contactsGranted) -> stringResource(R.string.alerts_favourites_off)
                        n == null -> null
                        n == 0 -> stringResource(R.string.alerts_favourites_none)
                        else -> pluralStringResource(R.plurals.alerts_favourites_sent, n, n)
                    },
                    icon = R.drawable.ic_contacts,
                ) { navigator.push(Route.FavouriteContacts) }
            }
            if (sosShown) row { SosAlertsRow(entries) }
        }
    }
}

/** "Quiet 22:00–07:00 · Do Not Disturb · except WhatsApp", or "Any time". */
@Composable
private fun whenToBuzzSummary(s: FeatureState): String {
    val context = LocalContext.current
    val through = s.allowedApps.filter { s.appRules[it]?.priority == true }
    val parts = buildList {
        if (s.quietHours.enabled) add(stringResource(R.string.alerts_when_to_buzz_quiet, clockText(s.quietHours.startMinute), clockText(s.quietHours.endMinute)))
        if (s.followPhoneDnd) add(stringResource(R.string.alerts_when_to_buzz_dnd))
        if (s.skipWhenScreenOn) add(stringResource(R.string.alerts_when_to_buzz_screen_off))
        if (isNotEmpty() && through.isNotEmpty()) {
            val who = if (through.size == 1) context.appLabel(through.first()) else pluralStringResource(R.plurals.alerts_apps_count, through.size, through.size)
            add(stringResource(R.string.alerts_when_to_buzz_except, who))
        }
        // Last, because the apps above aren't an exception to this one.
        if (s.skipSilentNotifications) add(stringResource(R.string.alerts_when_to_buzz_silent))
    }
    return if (parts.isEmpty()) stringResource(R.string.alerts_when_to_buzz_always) else parts.joinToString(" · ")
}

/** An eyebrow over a rounded group; the eyebrow's own top padding makes the 20 dp gap between sections. */
private fun LazyListScope.section(title: Int, build: RowGroupScope.() -> Unit) {
    item { SectionBlock(stringResource(title), build) }
}

@Composable
internal fun SectionBlock(title: String, build: RowGroupScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle(title)
        RowGroup(build = build)
    }
}

@Composable
internal fun Chevron() {
    Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(20.dp), tint = Omb.colors.textSecondary)
}

/** The blue card on top: master switch, access state, chosen apps and "Apps & rules". */
@Composable
private fun Hero(
    s: FeatureState,
    hasAccess: Boolean,
    recent: List<String>,
    onSwitch: (Boolean) -> Unit,
    onAccess: () -> Unit,
    onChoose: () -> Unit,
) {
    val c = Omb.colors
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(36.dp)).background(c.primary).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    stringResource(R.string.alerts_hero_title),
                    style = Omb.text.barTitle.copy(lineHeight = 27.sp, letterSpacing = (-0.55).sp),
                    color = c.onPrimary,
                )
                Row(
                    Modifier.then(if (hasAccess) Modifier else Modifier.clip(CircleShape).clickable(role = Role.Button, onClick = onAccess)),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(painterResource(if (hasAccess) R.drawable.ic_check_circle else R.drawable.ic_error), null, Modifier.size(14.dp), tint = c.onPrimary)
                    Text(
                        stringResource(if (hasAccess) R.string.alerts_access_ok else R.string.alerts_access_missing),
                        style = Omb.text.rowSub.copy(fontWeight = Omb.text.meta.fontWeight),
                        color = c.onPrimary,
                    )
                }
            }
            CardSwitch(s.notificationsOn, onSwitch, on = c.onPrimary, off = c.primary)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val order = recent.withIndex().associate { it.value to it.index }
            val shown = s.allowedApps.sortedWith(compareBy({ order[it] ?: Int.MAX_VALUE }, { it })).take(MAX_HERO_ICONS)
            if (shown.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy((-8).dp)) {
                    shown.forEach { pkg ->
                        Box(Modifier.size(36.dp).clip(CircleShape).background(c.primary).padding(2.dp)) {
                            AppIcon(pkg, 32.dp, CircleShape)
                        }
                    }
                }
            }
            val n = s.allowedApps.size
            Text(
                if (n == 0) stringResource(R.string.alerts_no_apps) else pluralStringResource(R.plurals.alerts_apps_count, n, n),
                style = Omb.text.chip.copy(fontWeight = Omb.text.meta.fontWeight),
                color = c.onPrimary,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
            PillButton(
                stringResource(R.string.alerts_apps_and_rules),
                onChoose,
                Modifier.heightIn(min = 40.dp),
                container = if (c.isDark) c.onPrimary else c.sunContainer,
                content = if (c.isDark) c.primary else c.onSunContainer,
            )
        }
    }
}

private const val MAX_HERO_ICONS = 5
