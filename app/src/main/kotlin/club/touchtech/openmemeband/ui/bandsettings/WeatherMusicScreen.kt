package club.touchtech.openmemeband.ui.bandsettings

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.features.FeatureState
import club.touchtech.openmemeband.features.NotificationForwarder
import club.touchtech.openmemeband.features.PhoneLocation
import club.touchtech.openmemeband.features.Units
import club.touchtech.openmemeband.features.WeatherSnapshot
import club.touchtech.openmemeband.features.WebError
import club.touchtech.openmemeband.features.aqiLabelRes
import club.touchtech.openmemeband.protocol.features.Weather
import club.touchtech.openmemeband.ui.alerts.CardSwitch
import club.touchtech.openmemeband.ui.alerts.Chevron
import club.touchtech.openmemeband.ui.alerts.HintRow
import club.touchtech.openmemeband.ui.alerts.Perm
import club.touchtech.openmemeband.ui.alerts.PermissionSheets
import club.touchtech.openmemeband.ui.alerts.SearchField
import club.touchtech.openmemeband.ui.alerts.openAppInfo
import club.touchtech.openmemeband.ui.alerts.rememberPermissionFlow
import club.touchtech.openmemeband.ui.alerts.rememberResumeTick
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PermissionSheet
import club.touchtech.openmemeband.ui.components.PermissionSpec
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.SwitchListRow
import club.touchtech.openmemeband.ui.components.formatClockTime
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.features.PlaceSearch
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb
import java.time.ZoneId

/** Weather sent to the band (place, units) and the band's music controls. */
@Composable
fun WeatherMusicScreen() {
    val viewModel: FeaturesViewModel = viewModel()
    val music: NowPlayingViewModel = viewModel()
    val s by viewModel.settings.collectAsStateWithLifecycle()
    val snapshot by viewModel.weather.collectAsStateWithLifecycle()
    val error by viewModel.weatherError.collectAsStateWithLifecycle()
    val now by music.now.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val navigator = nav
    val perms = rememberPermissionFlow()
    val resume = rememberResumeTick()
    val hasAccess = remember(resume) { NotificationForwarder.hasAccess(context) }
    var placeSheet by rememberSaveable { mutableStateOf(false) }
    PermissionSheets(perms)

    // "Use my location" / "Current location": coarse location, asked through our sheet first.
    val places: WeatherPlaceViewModel = viewModel()
    val locate by places.state.collectAsStateWithLifecycle()
    var locationSheet by rememberSaveable { mutableStateOf(false) }
    var pendingFollow by rememberSaveable { mutableStateOf(false) }
    // Following also wants "Allow all the time", so it keeps up while the app is closed.
    var backgroundSheet by rememberSaveable { mutableStateOf(false) }
    val backgroundPrompt = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
        places.locate(true)
        placeSheet = true
    }
    val locationPrompt = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted && pendingFollow && !PhoneLocation.allowedInBackground(context)) {
            backgroundSheet = true
        } else {
            // Allowed: find the place. Refused: the place sheet says so and offers App info.
            places.locate(pendingFollow)
            placeSheet = true
        }
    }
    val onLocate = { follow: Boolean ->
        pendingFollow = follow
        when {
            !PhoneLocation.allowed(context) -> {
                placeSheet = false
                locationSheet = true
            }
            follow && !PhoneLocation.allowedInBackground(context) -> {
                placeSheet = false
                backgroundSheet = true
            }
            else -> places.locate(follow)
        }
    }
    LaunchedEffect(Unit) { places.refreshFollowed() }
    LaunchedEffect(locate) {
        if (locate == Locate.DONE) {
            placeSheet = false
            places.reset()
            viewModel.clearSearch()
        }
    }

    val watch = hasAccess && s.musicOn
    DisposableEffect(watch) {
        if (watch) music.start()
        onDispose { music.stop() }
    }

    PushedScreen(stringResource(R.string.bandsettings_weather_title), onBack = { navigator.back() }) {
        item { WeatherHero(s, snapshot, error) }
        item {
            RowGroup {
                row {
                    SwitchListRow(
                        stringResource(R.string.bandsettings_weather_on),
                        stringResource(R.string.bandsettings_weather_on_sub),
                        checked = s.weatherOn,
                        icon = R.drawable.ic_sunny,
                        iconContainer = Omb.colors.sunContainer,
                        iconContent = Omb.colors.onSunContainer,
                    ) { on -> viewModel.update { it.copy(weatherOn = on) } }
                }
                row {
                    val place = s.weatherPlace
                    val snap = snapshot
                    val name = place?.let { if (s.weatherFollow) stringResource(R.string.bandsettings_place_following, it.name) else it.name }
                    ListRow(
                        title = stringResource(R.string.bandsettings_weather_place),
                        subtitle = when {
                            locate == Locate.LOCATING -> stringResource(R.string.bandsettings_place_locating)
                            name == null && s.weatherFollow -> stringResource(R.string.bandsettings_place_following_wait)
                            name == null -> stringResource(R.string.feat_weather_no_place)
                            snap != null && snap.place == place -> stringResource(
                                R.string.bandsettings_weather_place_sub,
                                name,
                                formatClockTime(snap.fetchedAt.atZone(ZoneId.systemDefault()).toLocalTime()),
                            )
                            else -> name
                        },
                        onClick = { placeSheet = true },
                        leading = { IconTile(R.drawable.ic_public, Omb.colors.primaryContainer, Omb.colors.onPrimaryContainer) },
                        trailing = { Chevron() },
                    )
                }
                row {
                    SwitchListRow(
                        stringResource(R.string.bandsettings_weather_f),
                        stringResource(if (s.fahrenheit) R.string.bandsettings_weather_f_on else R.string.bandsettings_weather_f_off),
                        checked = s.fahrenheit,
                        icon = R.drawable.ic_thermostat,
                        iconContainer = Omb.colors.mintContainer,
                        iconContent = Omb.colors.onMintContainer,
                    ) { on -> viewModel.update { it.copy(fahrenheit = on) } }
                }
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(painterResource(R.drawable.ic_shield), null, Modifier.padding(top = 1.dp).size(16.dp), tint = Omb.colors.textSecondary)
                    Text(
                        stringResource(R.string.bandsettings_weather_privacy_short),
                        style = Omb.text.meta.copy(fontWeight = Omb.text.rowSub.fontWeight, lineHeight = 17.sp),
                        color = Omb.colors.textSecondary,
                    )
                }
                PillButton(
                    stringResource(R.string.bandsettings_weather_send),
                    onClick = viewModel::sendWeatherNow,
                    modifier = Modifier.heightIn(min = 40.dp),
                    style = PillStyle.OUTLINED,
                    enabled = s.weatherPlace != null,
                    icon = R.drawable.ic_send,
                    content = Omb.colors.primary,
                )
            }
        }
        item {
            MusicCard(
                on = s.musicOn,
                hasAccess = hasAccess,
                now = now,
                onSwitch = { on -> viewModel.update { it.copy(musicOn = on) } },
                onAccess = { perms.ask(Perm.NOTIFICATION_ACCESS) },
                onPrevious = music::previous,
                onPlayPause = music::playPause,
                onNext = music::next,
            )
        }
    }

    if (placeSheet) {
        PlaceSheet(viewModel, s, locate, onLocate = onLocate, onAppInfo = { context.openAppInfo() }) {
            placeSheet = false
            places.reset()
            viewModel.clearSearch()
        }
    }
    if (locationSheet) {
        PermissionSheet(
            spec = locationPermissionSpec(),
            onAllow = {
                locationSheet = false
                locationPrompt.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
            },
            onDismiss = {
                // Back to the picker, where a city can still be searched.
                locationSheet = false
                placeSheet = true
            },
        )
    }
    if (backgroundSheet) {
        PermissionSheet(
            spec = backgroundPermissionSpec(),
            onAllow = {
                backgroundSheet = false
                backgroundPrompt.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            },
            onDismiss = {
                // Follows while the app is open only.
                backgroundSheet = false
                places.locate(true)
                placeSheet = true
            },
        )
    }
}

/** Asked after approximate location when following: Android's "Allow all the time". */
@Composable
private fun backgroundPermissionSpec() = PermissionSpec(
    icon = R.drawable.ic_gps_fixed,
    eyebrow = stringResource(R.string.bandsettings_perm_loc_eyebrow),
    title = stringResource(R.string.bandsettings_perm_bg_title),
    body = stringResource(R.string.bandsettings_perm_bg_body),
    reasons = listOf(stringResource(R.string.bandsettings_perm_bg_why1), stringResource(R.string.bandsettings_perm_bg_why2)),
    privacy = stringResource(R.string.bandsettings_perm_loc_privacy),
    allowLabel = stringResource(R.string.bandsettings_perm_bg_allow),
    laterLabel = stringResource(R.string.perm_not_now),
)

/** The location sheet, worded for weather; same layout as the workout GPS one. */
@Composable
private fun locationPermissionSpec() = PermissionSpec(
    icon = R.drawable.ic_shield_check,
    eyebrow = stringResource(R.string.bandsettings_perm_loc_eyebrow),
    title = stringResource(R.string.bandsettings_perm_loc_title),
    body = stringResource(R.string.bandsettings_perm_loc_body),
    reasons = listOf(stringResource(R.string.bandsettings_perm_loc_why1), stringResource(R.string.bandsettings_perm_loc_why2)),
    privacy = stringResource(R.string.bandsettings_perm_loc_privacy),
    allowLabel = stringResource(R.string.alerts_allow),
    laterLabel = stringResource(R.string.perm_not_now),
)

private fun FeatureState.shown(celsius: Int): Int = Units.temperatureInt(celsius, fahrenheit)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WeatherHero(s: FeatureState, snapshot: WeatherSnapshot?, error: WebError?) {
    val c = Omb.colors
    val snap = snapshot?.takeIf { it.place == s.weatherPlace }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(32.dp)).background(c.primary).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                val place = s.weatherPlace
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (s.weatherFollow) Icon(painterResource(R.drawable.ic_gps_fixed), stringResource(R.string.bandsettings_place_follow), Modifier.size(14.dp), tint = c.onPrimary)
                    Text(
                        if (place != null) stringResource(R.string.bandsettings_weather_place_now, place.name) else stringResource(R.string.feat_weather_no_place),
                        style = Omb.text.chip,
                        color = c.onPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    if (snap != null) stringResource(R.string.bandsettings_weather_temp, s.shown(snap.current.temperatureC)) else stringResource(R.string.bandsettings_weather_no_temp),
                    style = Omb.text.figureHero.copy(fontSize = 64.sp, lineHeight = 64.sp, letterSpacing = (-1.6).sp),
                    color = c.onPrimary,
                )
                val today = snap?.daily?.firstOrNull()
                Text(
                    when {
                        snap != null && today != null -> stringResource(R.string.bandsettings_weather_range, s.shown(today.maxC), s.shown(today.minC), snap.current.humidityPercent)
                        snap != null -> stringResource(R.string.bandsettings_weather_humidity, snap.current.humidityPercent)
                        place == null -> stringResource(R.string.bandsettings_weather_pick_place)
                        else -> stringResource(R.string.bandsettings_weather_waiting)
                    },
                    style = Omb.text.chip.copy(fontWeight = Omb.text.meta.fontWeight),
                    color = c.onPrimary,
                )
            }
            Icon(painterResource(conditionIcon(snap?.current?.condition)), null, Modifier.size(56.dp), tint = c.sunContainer)
        }
        val aqi = snap?.current?.aqi
        if (snap != null || error != null) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (aqi != null) {
                    val aqiText = stringResource(aqiLabelRes(Weather.aqiCategory(aqi))).lowercase(LocalConfiguration.current.locales[0])
                    HeroChip(stringResource(R.string.bandsettings_weather_aqi, aqi, aqiText), c.sunContainer, c.onSunContainer, bold = true)
                }
                if (error != null) HeroChip(stringResource(R.string.bandsettings_weather_failed), c.roseContainer, c.onRoseContainer, bold = true)
            }
        }
    }
}

@Composable
private fun HeroChip(text: String, container: Color, content: Color, bold: Boolean = false) {
    Box(Modifier.height(30.dp).clip(CircleShape).background(container).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
        Text(text, style = Omb.text.rowSub.copy(fontWeight = if (bold) Omb.text.rowTitle.fontWeight else Omb.text.meta.fontWeight), color = content)
    }
}

/** The band's condition codes (from WMO) grouped into a few glyphs. */
private fun conditionIcon(condition: Int?): Int = when (condition) {
    null -> R.drawable.ic_cloud
    0 -> R.drawable.ic_sunny
    4, 5, 6 -> R.drawable.ic_bolt
    in 13..17 -> R.drawable.ic_ac_unit
    3, in 7..12, 19 -> R.drawable.ic_water_drop
    else -> R.drawable.ic_cloud
}

@Composable
private fun MusicCard(
    on: Boolean,
    hasAccess: Boolean,
    now: NowPlayingUi?,
    onSwitch: (Boolean) -> Unit,
    onAccess: () -> Unit,
    onPrevious: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
) {
    val c = Omb.colors
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(32.dp)).background(c.roseContainer).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Switch) { onSwitch(!on) },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.bandsettings_music_title), style = Omb.text.cardTitle.copy(fontSize = 17.sp), color = c.onRoseContainer)
                Text(stringResource(R.string.bandsettings_music_sub), style = Omb.text.rowSub, color = c.onRoseContainer)
            }
            CardSwitch(on, onSwitch, on = c.onRoseContainer, off = c.roseContainer)
        }
        if (on) {
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(c.surface)) {
                when {
                    !hasAccess -> HintRow(stringResource(R.string.bandsettings_music_needs_access), stringResource(R.string.alerts_allow), onAccess)
                    now == null -> Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        ArtDisc()
                        Text(stringResource(R.string.bandsettings_music_nothing), style = Omb.text.rowSub, color = c.textSecondary)
                    }
                    else -> NowPlayingRow(now, onPrevious, onPlayPause, onNext)
                }
            }
        }
    }
}

@Composable
private fun ArtDisc() {
    val c = Omb.colors
    Box(Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(c.onRoseContainer), contentAlignment = Alignment.Center) {
        Icon(painterResource(R.drawable.ic_music_note), null, Modifier.size(24.dp), tint = c.roseContainer)
    }
}

@Composable
private fun NowPlayingRow(now: NowPlayingUi, onPrevious: () -> Unit, onPlayPause: () -> Unit, onNext: () -> Unit) {
    val c = Omb.colors
    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        ArtDisc()
        Column(Modifier.weight(1f)) {
            Text(
                now.title.ifBlank { stringResource(R.string.bandsettings_music_unknown_title) },
                style = Omb.text.rowTitle,
                color = c.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                stringResource(
                    R.string.bandsettings_music_now,
                    now.artist,
                    stringResource(if (now.playing) R.string.bandsettings_music_playing else R.string.bandsettings_music_paused),
                    now.volumePercent,
                ).removePrefix(" · "),
                style = Omb.text.rowSub,
                color = c.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            MediaButton(R.drawable.ic_skip_previous, stringResource(R.string.bandsettings_music_previous), onPrevious)
            Box(
                Modifier.size(36.dp).clip(CircleShape).background(c.onRoseContainer).clickable(role = Role.Button, onClick = onPlayPause),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(if (now.playing) R.drawable.ic_pause else R.drawable.ic_play_arrow),
                    stringResource(if (now.playing) R.string.bandsettings_music_pause else R.string.bandsettings_music_play),
                    Modifier.size(20.dp),
                    tint = c.roseContainer,
                )
            }
            MediaButton(R.drawable.ic_skip_next, stringResource(R.string.bandsettings_music_next), onNext)
        }
    }
}

@Composable
private fun MediaButton(icon: Int, description: String, onClick: () -> Unit) {
    Box(Modifier.size(32.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), description, Modifier.size(22.dp), tint = Omb.colors.text)
    }
}

/**
 * The band's weather place: the phone's location (following it, or saved once) or a searched city.
 * Only the typed query goes to Open-Meteo's geocoder; the phone's own Geocoder names a location.
 */
@Composable
private fun PlaceSheet(
    viewModel: FeaturesViewModel,
    s: FeatureState,
    locate: Locate,
    onLocate: (follow: Boolean) -> Unit,
    onAppInfo: () -> Unit,
    onDismiss: () -> Unit,
) {
    val search by viewModel.search.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    val c = Omb.colors
    val busy = locate == Locate.LOCATING
    OmbSheet(onDismiss) {
        Text(stringResource(R.string.bandsettings_place_sheet_title), style = Omb.text.sheetTitle, color = c.text)
        RowGroup {
            row {
                ListRow(
                    title = stringResource(R.string.bandsettings_place_follow),
                    subtitle = stringResource(
                        if (s.weatherFollow && !PhoneLocation.allowedInBackground(LocalContext.current)) R.string.bandsettings_place_follow_open_only
                        else R.string.bandsettings_place_follow_sub,
                    ),
                    enabled = !busy,
                    onClick = { onLocate(true) },
                    leading = { IconTile(R.drawable.ic_gps_fixed) },
                    trailing = if (s.weatherFollow) ({ InUse() }) else null,
                )
            }
            row {
                ListRow(
                    title = stringResource(R.string.bandsettings_place_here),
                    subtitle = stringResource(R.string.bandsettings_place_here_sub),
                    enabled = !busy,
                    onClick = { onLocate(false) },
                    leading = { IconTile(R.drawable.ic_navigation) },
                )
            }
            val fixed = s.weatherPlace
            if (!s.weatherFollow && fixed != null) {
                row {
                    ListRow(
                        title = fixed.name,
                        subtitle = stringResource(R.string.bandsettings_place_fixed_sub),
                        leading = { IconTile(R.drawable.ic_public) },
                        trailing = { InUse() },
                    )
                }
            }
        }
        when (locate) {
            Locate.LOCATING -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CircularProgressIndicator(Modifier.size(18.dp), color = c.primary, strokeWidth = 2.dp)
                Text(stringResource(R.string.bandsettings_place_locating), style = Omb.text.rowSub, color = c.textSecondary)
            }
            Locate.NO_FIX -> Text(stringResource(R.string.bandsettings_place_no_fix), style = Omb.text.rowSub, color = c.error)
            Locate.NO_PERMISSION -> Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(c.surfaceContainer)) {
                HintRow(stringResource(R.string.bandsettings_place_blocked), stringResource(R.string.alerts_perm_app_info), onAppInfo)
            }
            Locate.IDLE, Locate.DONE -> Unit
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(painterResource(R.drawable.ic_shield), null, Modifier.padding(top = 1.dp).size(14.dp), tint = c.textSecondary)
            Text(stringResource(R.string.bandsettings_place_location_note), style = Omb.text.meta.copy(fontWeight = Omb.text.rowSub.fontWeight), color = c.textSecondary)
        }
        SectionTitle(stringResource(R.string.bandsettings_place_or_search))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) {
                SearchField(query, { query = it }, placeholder = stringResource(R.string.bandsettings_place_search), onSearch = { viewModel.searchPlaces(query) })
            }
            PillButton(
                stringResource(R.string.feat_weather_search_button),
                onClick = { viewModel.searchPlaces(query) },
                large = true,
                enabled = query.isNotBlank(),
            )
        }
        when (val r = search) {
            PlaceSearch.Idle -> Unit
            PlaceSearch.Searching -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = c.primary) }
            is PlaceSearch.Error -> Text(stringResource(R.string.feat_weather_search_failed, r.reason.text(LocalContext.current)), style = Omb.text.rowSub, color = c.error)
            is PlaceSearch.Results -> if (r.places.isEmpty()) {
                Text(stringResource(R.string.feat_weather_no_results), style = Omb.text.rowSub, color = c.textSecondary)
            } else {
                RowGroup {
                    r.places.forEach { place ->
                        row {
                            ListRow(title = place.name, onClick = {
                                // A searched city is a fixed place: following stops.
                                LogBook.i("Weather place chosen")
                                viewModel.update { it.copy(weatherPlace = place, weatherOn = true, weatherFollow = false) }
                                onDismiss()
                            })
                        }
                    }
                }
            }
        }
    }
}

/** The tick on the place in use. */
@Composable
private fun InUse() {
    Icon(painterResource(R.drawable.ic_check_circle), stringResource(R.string.bandsettings_place_active), Modifier.size(22.dp), tint = Omb.colors.primary)
}
