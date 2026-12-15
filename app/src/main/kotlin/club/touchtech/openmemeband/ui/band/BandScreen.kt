package club.touchtech.openmemeband.ui.band

import android.text.format.DateUtils
import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.LastSeen
import club.touchtech.openmemeband.data.LinkError
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features.BandSupport
import club.touchtech.openmemeband.features.FeatureHub
import club.touchtech.openmemeband.protocol.devices.SupportTier
import club.touchtech.openmemeband.protocol.features.RaiseToWakeSettings
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.ui.components.ConnectionBanner
import club.touchtech.openmemeband.ui.components.Indicator
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.StatusBanner
import club.touchtech.openmemeband.ui.components.TabHeader
import club.touchtech.openmemeband.ui.components.TabScreen
import club.touchtech.openmemeband.ui.components.TierBadge
import club.touchtech.openmemeband.ui.components.Tone
import club.touchtech.openmemeband.ui.components.corners
import club.touchtech.openmemeband.ui.lists.CycleBandRow
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.setup.SetupUiState
import club.touchtech.openmemeband.ui.setup.SetupViewModel
import club.touchtech.openmemeband.ui.theme.Omb
import java.time.LocalDateTime
import java.time.ZonedDateTime
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/** What the device card shows, from the link and setup state. */
internal sealed interface CardMode {
    data object Connected : CardMode
    data object NotSetUp : CardMode

    /** The user turned the connection off. */
    data object Stopped : CardMode

    /** Connecting or between attempts; the connection banner above says how it's going. */
    data object Busy : CardMode

    /** Something failed; the card explains it and offers the fix. */
    data class Error(val error: LinkError) : CardMode
}

internal fun cardMode(state: SetupUiState): CardMode {
    if (!state.isReady) return CardMode.NotSetUp
    return when (val link = state.link) {
        is LinkState.Connected -> CardMode.Connected
        is LinkState.Failed -> CardMode.Error(link.error)
        is LinkState.Waiting -> if (link.lastError == LinkError.CANT_REACH) CardMode.Error(LinkError.CANT_REACH) else CardMode.Busy
        LinkState.Idle -> if (state.keepConnected) CardMode.Busy else CardMode.Stopped
        LinkState.Connecting, is LinkState.LoggingIn -> CardMode.Busy
    }
}

/** The error the link is in right now, if any. */
internal fun currentError(link: LinkState): LinkError? = when (link) {
    is LinkState.Failed -> link.error
    is LinkState.Waiting -> link.lastError
    else -> null
}

/** Ticks once every [periodMs], for clocks on screen. */
@Composable
internal fun rememberNow(periodMs: Long = 15_000L): ZonedDateTime {
    val now by produceState(ZonedDateTime.now()) {
        while (true) {
            delay(periodMs)
            value = ZonedDateTime.now()
        }
    }
    return now
}

@Composable
fun BandTab(vm: BandTabViewModel = viewModel(), setup: SetupViewModel = viewModel()) {
    val navigator = nav
    val state by setup.state.collectAsStateWithLifecycle()
    val s by vm.settings.collectAsStateWithLifecycle()
    val lastSeen by vm.lastSeen.collectAsStateWithLifecycle()
    val wearing by vm.wearingMode.collectAsStateWithLifecycle()
    val finding by vm.findingBand.collectAsStateWithLifecycle()
    val ringing by vm.phoneRinging.collectAsStateWithLifecycle()
    val alarms by vm.alarms.collectAsStateWithLifecycle()
    val tasks by vm.tasks.collectAsStateWithLifecycle()
    val clocks by vm.clocks.collectAsStateWithLifecycle()
    val faces by vm.faces.collectAsStateWithLifecycle()
    val apps by vm.apps.collectAsStateWithLifecycle()
    val facePreviews by vm.facePreviews.collectAsStateWithLifecycle()
    val cities by vm.cities.collectAsStateWithLifecycle()
    val weather by vm.weather.collectAsStateWithLifecycle()
    val bandSettings by vm.bandSettings.collectAsStateWithLifecycle()
    val unsupported by vm.unsupportedSettings.collectAsStateWithLifecycle()
    val profile by vm.profile.collectAsStateWithLifecycle()
    val known by vm.support.collectAsStateWithLifecycle()
    // Shown unless the band said it doesn't offer them.
    val alarmsShown = known[BandSupport.ALARMS] != false
    val tasksShown = known[BandSupport.TASKS] != false
    val clocksShown = known[BandSupport.WORLD_CLOCKS] != false
    val now = rememberNow()
    var showErrors by rememberSaveable { mutableStateOf(false) }
    CollectBandMessages(vm.messages)

    val mode = cardMode(state)
    val connected = mode == CardMode.Connected
    val connect = rememberConnectAction(setup)
    val fix = rememberFixAction(setup, connect)

    TabScreen {
        item {
            TabHeader(stringResource(R.string.tab_band)) {
                Box(
                    Modifier.size(44.dp).clip(CircleShape).background(Omb.colors.surfaceContainer).clickable(role = Role.Button) { navigator.push(Route.Settings) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(R.drawable.ic_settings), stringResource(R.string.band_settings), Modifier.size(22.dp), tint = Omb.colors.text)
                }
            }
        }
        if (ringing) {
            item {
                StatusBanner(
                    tone = Tone.WARN,
                    indicator = Indicator.DOT,
                    title = stringResource(R.string.band_ringing_title),
                    subtitle = stringResource(R.string.band_ringing_sub),
                    action = stringResource(R.string.find_phone_found),
                    onAction = vm::stopRinging,
                )
            }
        }
        if (mode == CardMode.NotSetUp || mode == CardMode.Busy) {
            item { ConnectionBanner(onOpenDetails = { showErrors = true }, vm = setup) }
        }
        item {
            DeviceCard(
                mode = mode,
                state = state,
                lastSeen = lastSeen,
                tier = profile?.tier?.takeIf { state.band != null },
                wearing = wearing,
                now = now,
                onRefresh = setup::refreshBattery,
                onDisconnect = setup::disconnect,
                onConnect = connect,
                onFix = fix,
                onWhy = { showErrors = true },
            )
        }
        item {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FindBandTile(connected, finding, Modifier.weight(1f).fillMaxHeight()) { vm.findBand(!finding) }
                TestAlertTile(connected, Modifier.weight(1f).fillMaxHeight(), vm::sendTestAlert)
            }
        }
        item {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (alarmsShown) AlarmsTile(alarms, connected, Modifier.weight(1f).fillMaxHeight()) { navigator.push(Route.Alarms) }
                FacesTile(faces, facePreviews, faceAspect(lastSeen.model), apps?.size, connected, Modifier.weight(1f).fillMaxHeight()) { navigator.push(Route.FacesApps) }
            }
        }
        item { SectionTitle(stringResource(R.string.band_section_daily)) }
        item {
            val c = Omb.colors
            val notReadSub = stringResource(if (connected) R.string.band_reading else R.string.band_connect_to_read)
            val alertsSub = alertsSubtitle(s.notificationsOn, s.allowedApps.size, s.quietHours.enabled, s.quietHours.startMinute, s.quietHours.endMinute)
            val tasksSub = tasks?.let { tasksSubtitle(it) } ?: notReadSub
            // Cycle tracking is hidden when the profile says male.
            val cycleShown = FeatureHub.cycleAllowed(s)
            val clocksSub = clocks?.let { clocksSubtitle(it, cities, now) } ?: notReadSub
            val weatherSub = weatherSubtitle(s.weatherOn, weather?.place?.name ?: s.weatherPlace?.name, weather?.current?.temperatureC, s.fahrenheit, s.musicOn)
            RowGroup {
                row {
                    NavRow(stringResource(R.string.band_row_alerts), alertsSub, R.drawable.ic_notifications, c.roseContainer, c.onRoseContainer) {
                        navigator.push(Route.Alerts)
                    }
                }
                row {
                    NavRow(stringResource(R.string.band_row_weather), weatherSub, R.drawable.ic_cloud, c.sunContainer, c.onSunContainer) {
                        navigator.push(Route.WeatherMusic)
                    }
                }
                if (tasksShown) row {
                    NavRow(stringResource(R.string.band_tasks_title), tasksSub, R.drawable.ic_check_circle, c.mintContainer, c.onMintContainer) {
                        navigator.push(Route.Tasks)
                    }
                }
                if (clocksShown) row {
                    NavRow(stringResource(R.string.wc_title), clocksSub, R.drawable.ic_public, c.primaryContainer, c.onPrimaryContainer) {
                        navigator.push(Route.WorldClocks)
                    }
                }
                if (cycleShown) row { CycleBandRow() }
            }
        }
        item { SectionTitle(stringResource(R.string.band_section_customise)) }
        item {
            val c = Omb.colors
            val displaySub = displaySubtitle(bandSettings[SettingKind.RAISE_TO_WAKE], SettingKind.RAISE_TO_WAKE in unsupported)
            RowGroup {
                row {
                    NavRow(stringResource(R.string.band_row_display), displaySub, R.drawable.ic_brightness_high, c.sunContainer, c.onSunContainer) {
                        navigator.push(Route.DisplayLock)
                    }
                }
                row {
                    NavRow(
                        stringResource(R.string.bandsettings_layout_title),
                        stringResource(R.string.bandsettings_layout_row_sub),
                        R.drawable.ic_tune,
                        c.primaryContainer,
                        c.onPrimaryContainer,
                    ) { navigator.push(Route.BandLayout) }
                }
            }
        }
        if (mode != CardMode.NotSetUp) item { EraseBandGroup(connected, vm::eraseAndUnpair) }
    }

    if (showErrors) {
        val attempts by vm.attempts.collectAsStateWithLifecycle()
        ConnectionErrorsSheet(
            link = state.link,
            attempts = attempts,
            onFix = fix,
            onDismiss = { showErrors = false },
        )
    }
}

// ------------------------------------------------------------------ Device card

@Composable
private fun DeviceCard(
    mode: CardMode,
    state: SetupUiState,
    lastSeen: LastSeen,
    tier: SupportTier?,
    wearing: Int?,
    now: ZonedDateTime,
    onRefresh: () -> Unit,
    onDisconnect: () -> Unit,
    onConnect: () -> Unit,
    onFix: (LinkError) -> Unit,
    onWhy: () -> Unit,
) {
    val c = Omb.colors
    val link = state.link as? LinkState.Connected
    val info = link?.info
    val battery = link?.battery?.levelPercent ?: lastSeen.battery
    val charging = if (link != null) link.battery?.charging == true else false
    val name = bandModelName(info?.model ?: lastSeen.model, state.band?.name) ?: stringResource(R.string.band_your_band)

    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.hero).background(c.primaryContainer).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            BandRender(if (mode == CardMode.Connected) clockText(now.hour, now.minute, is24Hour(), locale()).time else "– –")
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                StatusChip(mode, state)
                Text(name, style = Omb.text.cardTitle.copy(fontSize = 20.sp, lineHeight = 1.2.em), color = c.onPrimaryContainer)
                if (tier != null) TierBadge(tier)
                if (battery != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.width(64.dp).height(12.dp).clip(CircleShape).background(c.surface)) {
                            Box(Modifier.fillMaxWidth(battery.coerceIn(0, 100) / 100f).fillMaxHeight().clip(CircleShape).background(c.primary))
                        }
                        val ago = if (link == null) lastSeen.batteryAt?.let { at ->
                            DateUtils.getRelativeTimeSpanString(at, now.toInstant().toEpochMilli(), DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString()
                        } else null
                        Text(
                            stringResource(R.string.conn_battery_value, battery) + (ago?.let { " · $it" } ?: ""),
                            style = Omb.text.figureS.copy(fontSize = 15.sp, letterSpacing = 0.sp),
                            color = c.onPrimaryContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (charging) Icon(painterResource(R.drawable.ic_bolt), stringResource(R.string.band_charging), Modifier.size(16.dp), tint = c.onPrimaryContainer)
                    }
                }
                val meta = listOfNotNull(
                    (info?.firmware ?: lastSeen.firmware)?.let { stringResource(R.string.band_firmware, it) },
                    info?.serialNumber?.let(::serialTail) ?: lastSeen.serialTail,
                    wearing?.let { stringResource(wornAs(it)) },
                )
                if (meta.isNotEmpty()) Text(meta.joinToString(" · "), style = Omb.text.meta, color = c.onPrimaryContainer)
            }
        }
        val note = when (mode) {
            is CardMode.Error -> errorNoteText(mode.error)
            CardMode.Stopped -> stringResource(R.string.bn_stopped_sub)
            else -> null
        }
        if (note != null) Text(note, style = Omb.text.rowSub, color = c.onPrimaryContainer)
        when (mode) {
            CardMode.Connected -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val dark = c.isDark
                DeviceButton(
                    stringResource(R.string.conn_refresh), R.drawable.ic_refresh, onRefresh, Modifier.weight(1f),
                    container = if (dark) c.onPrimaryContainer else c.surface, content = if (dark) c.primaryContainer else c.onPrimaryContainer,
                )
                DeviceButton(stringResource(R.string.conn_disconnect), R.drawable.ic_link_off, onDisconnect, Modifier.weight(1f), outlined = true)
            }
            CardMode.Stopped -> DeviceButton(
                stringResource(R.string.conn_connect), R.drawable.ic_refresh, onConnect, Modifier.fillMaxWidth(),
                container = c.primary, content = c.onPrimary,
            )
            is CardMode.Error -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DeviceButton(
                    stringResource(fixLabel(mode.error)), R.drawable.ic_refresh, { onFix(mode.error) }, Modifier.weight(1f),
                    container = c.primary, content = c.onPrimary,
                )
                DeviceButton(stringResource(R.string.band_why), R.drawable.ic_help_outline, onWhy, Modifier.weight(1f), outlined = true)
            }
            CardMode.NotSetUp, CardMode.Busy -> Unit
        }
    }
}

/** The little band drawing with the time on its screen. */
@Composable
private fun BandRender(time: String) {
    val c = Omb.colors
    val strap = c.onPrimaryContainer.copy(alpha = 0.25f)
    val body = if (c.isDark) c.surface else c.onPrimaryContainer
    val screen = c.primary
    Box(Modifier.width(64.dp).height(112.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.width(64.dp).height(112.dp)) {
            val u = size.width / 64f
            drawRoundRect(strap, Offset(20 * u, 0f), Size(24 * u, 112 * u), CornerRadius(12 * u))
            drawRoundRect(body, Offset(8 * u, 20 * u), Size(48 * u, 72 * u), CornerRadius(20 * u))
            drawRoundRect(screen, Offset(13 * u, 25 * u), Size(38 * u, 62 * u), CornerRadius(16 * u))
        }
        Text(time, style = Omb.text.rowSub.copy(fontWeight = Omb.text.chip.fontWeight), color = c.onPrimary, maxLines = 1)
    }
}

@Composable
private fun StatusChip(mode: CardMode, state: SetupUiState) {
    val c = Omb.colors
    val (bg, fg) = when (mode) {
        CardMode.Connected -> c.mintContainer to c.onMintContainer
        CardMode.NotSetUp, CardMode.Stopped -> c.sunContainer to c.onSunContainer
        is CardMode.Error -> c.roseContainer to c.onRoseContainer
        CardMode.Busy -> c.surface to c.onPrimaryContainer
    }
    val text = when (mode) {
        CardMode.Connected -> stringResource(R.string.band_connected)
        CardMode.NotSetUp -> stringResource(R.string.bn_not_set_up)
        CardMode.Stopped -> stringResource(R.string.band_not_connected_chip)
        is CardMode.Error -> stringResource(errorTitle(mode.error))
        CardMode.Busy -> stringResource(if (state.link is LinkState.Waiting) R.string.bn_reconnecting else R.string.bn_connecting)
    }
    Box(Modifier.height(24.dp).clip(CircleShape).background(bg).padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
        Text(text, style = Omb.text.meta.copy(fontWeight = Omb.text.chip.fontWeight), color = fg, maxLines = 1)
    }
}

/** The device card's 44 dp buttons: filled, or outlined in the on-primary-container colour. */
@Composable
private fun DeviceButton(
    text: String,
    @DrawableRes icon: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    outlined: Boolean = false,
    container: Color = Color.Transparent,
    content: Color = Omb.colors.onPrimaryContainer,
) {
    Row(
        modifier
            .height(44.dp)
            .clip(CircleShape)
            .then(if (outlined) Modifier.border(BorderStroke(1.5.dp, content), CircleShape) else Modifier.background(container))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        Icon(painterResource(icon), null, Modifier.size(18.dp), tint = content)
        Text(text, style = Omb.text.chip, color = content, maxLines = 1)
    }
}

internal fun wornAs(mode: Int): Int = when (mode) {
    0 -> R.string.band_worn_wrist
    1 -> R.string.band_worn_clip
    2 -> R.string.band_worn_necklace
    else -> R.string.band_worn_other
}

// ------------------------------------------------------------------ Quick actions

@Composable
private fun FindBandTile(connected: Boolean, finding: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = Omb.colors
    Column(
        modifier
            .alpha(if (connected) 1f else 0.4f)
            .clip(corners(28.dp, 28.dp, 56.dp, 28.dp))
            .background(c.primary)
            .clickable(enabled = connected, role = Role.Button, onClick = onClick)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Box(Modifier.size(44.dp).clip(CircleShape).background(c.onPrimary.copy(alpha = 0.15f)), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_vibration), null, Modifier.size(22.dp), tint = c.onPrimary)
        }
        Column(Modifier.weight(1f, fill = false)) {
            Text(stringResource(if (finding) R.string.band_find_stop else R.string.feat_find_band), style = Omb.text.cardTitle, color = c.onPrimary)
            Text(
                stringResource(
                    when {
                        !connected -> R.string.band_connect_first
                        finding -> R.string.band_find_buzzing
                        else -> R.string.band_find_sub
                    },
                ),
                style = Omb.text.meta,
                color = c.onPrimary,
            )
        }
    }
}

@Composable
private fun TestAlertTile(connected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = Omb.colors
    Column(
        modifier
            .alpha(if (connected) 1f else 0.5f)
            .clip(corners(28.dp, 28.dp, 28.dp, 56.dp))
            .background(c.surfaceContainer)
            .clickable(enabled = connected, role = Role.Button, onClick = onClick)
            .padding(16.dp),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Box(Modifier.size(44.dp).clip(CircleShape).background(c.primaryContainer), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_notifications_active), null, Modifier.size(22.dp), tint = c.onPrimaryContainer)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(stringResource(R.string.band_test_alert), style = Omb.text.cardTitle, color = c.text)
            Text(stringResource(if (connected) R.string.band_test_alert_sub else R.string.band_connect_first), style = Omb.text.meta, color = c.textSecondary)
        }
    }
}

@Composable
private fun AlarmsTile(book: club.touchtech.openmemeband.features.AlarmBook?, connected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = Omb.colors
    val now = LocalDateTime.now()
    val next = book?.alarms?.mapNotNull { a -> a.nextRing(now)?.let { a to it } }?.minByOrNull { it.second }?.first
    val on = book?.alarms?.count { it.enabled } ?: 0
    val nextClock = next?.let { clockText(it.hour, it.minute, is24Hour(), locale()) }
    Column(
        modifier.clip(corners(28.dp, 56.dp, 28.dp, 28.dp)).background(c.sunContainer).clickable(role = Role.Button, onClick = onClick).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(painterResource(R.drawable.ic_alarm), null, Modifier.size(18.dp), tint = c.onSunContainer)
            Text(stringResource(R.string.band_alarms), style = Omb.text.chip, color = c.onSunContainer)
        }
        when {
            book == null -> Text("– –", style = Omb.text.figureL.copy(letterSpacing = 0.sp), color = c.onSunContainer, maxLines = 1)
            nextClock == null -> Text(stringResource(R.string.band_off), style = Omb.text.figureL.copy(letterSpacing = 0.sp), color = c.onSunContainer, maxLines = 1)
            else -> Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(nextClock.time, style = Omb.text.figureL.copy(letterSpacing = 0.sp), color = c.onSunContainer, maxLines = 1, softWrap = false)
                if (nextClock.amPm != null) {
                    Text(
                        nextClock.amPm,
                        style = Omb.text.figureS.copy(fontSize = 15.sp, letterSpacing = 0.sp),
                        color = c.onSunContainer,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(bottom = 3.dp),
                    )
                }
            }
        }
        Spacer(Modifier.weight(1f))
        when {
            book == null -> Text(stringResource(if (connected) R.string.band_reading else R.string.band_connect_to_read), style = Omb.text.meta, color = c.onSunContainer)
            next == null -> Text(stringResource(R.string.band_no_alarms_on), style = Omb.text.meta, color = c.onSunContainer)
            else -> Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                alarmRepeatText(next)?.let {
                    Text(it, style = Omb.text.meta, color = c.onSunContainer, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(
                    pluralStringResource(R.plurals.band_alarms_on, on, on),
                    style = Omb.text.meta,
                    color = c.onSunContainer.copy(alpha = 0.8f),
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

@Composable
private fun FacesTile(
    faces: List<club.touchtech.openmemeband.protocol.features.WatchFace>?,
    previews: Map<String, club.touchtech.openmemeband.features.Picture>,
    aspect: Float,
    appCount: Int?,
    connected: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val c = Omb.colors
    val current = faces?.firstOrNull { it.current }
    val preview = current?.let { previews[it.id] }
    val figure = when {
        faces == null -> "– –"
        current == null -> "–"
        else -> faceName(current)
    }
    val sub = if (faces == null) {
        stringResource(if (connected) R.string.band_reading else R.string.band_connect_to_read)
    } else {
        listOfNotNull(
            pluralStringResource(R.plurals.band_faces, faces.size, faces.size),
            appCount?.let { pluralStringResource(R.plurals.band_apps, it, it) },
        ).joinToString(" · ")
    }
    Column(
        modifier.clip(corners(56.dp, 28.dp, 28.dp, 28.dp)).background(c.roseContainer).clickable(role = Role.Button, onClick = onClick).padding(16.dp),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
        ) {
            Icon(painterResource(R.drawable.ic_nav_band), null, Modifier.size(18.dp), tint = c.onRoseContainer)
            Text(stringResource(R.string.band_row_faces), style = Omb.text.chip, color = c.onRoseContainer, maxLines = 1)
        }
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (current != null && preview != null) {
                FaceThumb(picture = preview, current = false, swatch = c.surface, screenWidth = 24.dp, aspect = aspect)
            }
            Text(
                figure,
                style = Omb.text.figureM.copy(fontSize = 19.sp, lineHeight = 23.sp, letterSpacing = (-0.2).sp),
                color = c.onRoseContainer,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.End,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.weight(1f))
        Text(
            sub,
            style = Omb.text.meta,
            color = c.onRoseContainer,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.End,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** A face's name, or "Face 2F1A" when the band has none for it. */
@Composable
internal fun faceName(face: club.touchtech.openmemeband.protocol.features.WatchFace): String =
    face.name.trim().ifEmpty { stringResource(R.string.band_face_unnamed, face.id.takeLast(4).uppercase()) }

// ------------------------------------------------------------------ Subtitles

@Composable
private fun alertsSubtitle(on: Boolean, apps: Int, quiet: Boolean, quietStart: Int, quietEnd: Int): String {
    if (!on) return stringResource(R.string.band_off)
    val parts = mutableListOf(pluralStringResource(R.plurals.band_apps, apps, apps))
    if (quiet) {
        val is24 = is24Hour()
        val loc = locale()
        val from = clockText(quietStart / 60, quietStart % 60, is24, loc).toString()
        val to = clockText(quietEnd / 60, quietEnd % 60, is24, loc).toString()
        parts += stringResource(R.string.band_quiet_range, from, to)
    }
    return parts.joinToString(" · ")
}

/** "3 open · next Fri 16:00", "All done" or "None set". */
@Composable
private fun tasksSubtitle(book: club.touchtech.openmemeband.features.TaskBook): String {
    if (book.tasks.isEmpty()) return stringResource(R.string.band_none_set)
    val open = book.tasks.filter { !it.done }
    if (open.isEmpty()) return stringResource(R.string.band_tasks_all_done)
    val now = ZonedDateTime.now()
    val next = open.mapNotNull { r -> r.nextFire(now) }.minOrNull()
    val count = pluralStringResource(R.plurals.band_tasks_open, open.size, open.size)
    if (next == null) return count
    val clock = clockText(next.hour, next.minute, is24Hour(), locale()).toString()
    return count + " · " + stringResource(R.string.band_next_at, shortDate(next.toLocalDate()) + " " + clock)
}

@Composable
private fun clocksSubtitle(codes: List<String>, cities: Map<String, club.touchtech.openmemeband.features.City>, now: ZonedDateTime): String {
    if (codes.isEmpty()) return stringResource(R.string.band_none_yet)
    val is24 = is24Hour()
    val loc = locale()
    return codes.take(2).joinToString(" · ") { code ->
        val city = cities[code] ?: return@joinToString code
        val t = now.withZoneSameInstant(city.zone)
        city.name + " " + clockText(t.hour, t.minute, is24, loc)
    }
}

@Composable
private fun displaySubtitle(raw: ByteArray?, unsupported: Boolean): String {
    if (raw == null || unsupported) return stringResource(R.string.band_display_sub)
    val wake = runCatching { RaiseToWakeSettings.read(raw) }.getOrNull() ?: return stringResource(R.string.band_display_sub)
    return when (wake.mode) {
        0 -> stringResource(R.string.band_raise_on)
        1 -> {
            val is24 = is24Hour()
            val loc = locale()
            stringResource(
                R.string.band_raise_range,
                clockText(wake.start.hour, wake.start.minute, is24, loc).toString(),
                clockText(wake.end.hour, wake.end.minute, is24, loc).toString(),
            )
        }
        else -> stringResource(R.string.band_raise_off)
    }
}

@Composable
private fun weatherSubtitle(on: Boolean, place: String?, tempC: Int?, fahrenheit: Boolean, music: Boolean): String {
    val weather = when {
        !on -> stringResource(R.string.band_weather_off)
        place != null && tempC != null -> {
            val t = if (fahrenheit) (tempC * 9 / 5.0 + 32).roundToInt() else tempC
            "$place $t°"
        }
        place != null -> place
        else -> stringResource(R.string.band_weather_on)
    }
    return weather + " · " + stringResource(if (music) R.string.band_music_on else R.string.band_music_off)
}
