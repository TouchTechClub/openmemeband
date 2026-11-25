package club.touchtech.openmemeband.ui.features

import android.Manifest
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.produceState
import androidx.compose.ui.res.pluralStringResource
import club.touchtech.openmemeband.features.FeatureState
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features.BandNotificationListener
import club.touchtech.openmemeband.features.CallAlerts
import club.touchtech.openmemeband.features.NotificationForwarder
import club.touchtech.openmemeband.ui.setup.BodyText
import club.touchtech.openmemeband.ui.setup.InfoRow
import club.touchtech.openmemeband.ui.setup.NoteText
import club.touchtech.openmemeband.ui.setup.SectionCard
import club.touchtech.openmemeband.ui.setup.SetupUiState
import club.touchtech.openmemeband.ui.setup.TabColumn

/** Counts resumes, so permission checks re-run when the user comes back from Settings. */
@Composable
internal fun rememberResumeTick(): Int {
    var tick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick++ }
    return tick
}

@Composable
internal fun ToastHost(viewModel: FeaturesViewModel) {
    val context = LocalContext.current
    val toast by viewModel.toast.collectAsStateWithLifecycle()
    LaunchedEffect(toast) {
        toast?.let {
            Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
            viewModel.toastShown()
        }
    }
}

@Composable
internal fun SwitchRow(title: String, subtitle: String?, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled) { onChange(!checked) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

internal fun Context.granted(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

private fun Context.openSafely(intent: Intent) {
    runCatching { startActivity(intent) }
}

private fun Context.openAppInfo() =
    openSafely(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))

private fun Context.openListenerSettings() {
    val component = ComponentName(this, BandNotificationListener::class.java)
    val detail = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
            .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component.flattenToString())
    } else {
        null
    }
    if (detail == null || runCatching { startActivity(detail) }.isFailure) {
        openSafely(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    }
}

/** Shown when a feature needs notification access, with the sideloading "restricted settings" hint. */
@Composable
private fun NotificationAccessBlock() {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        NoteText(stringResource(R.string.feat_access_needed), error = true)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { context.openListenerSettings() }) { Text(stringResource(R.string.feat_access_grant)) }
            OutlinedButton(onClick = { context.openAppInfo() }) { Text(stringResource(R.string.feat_app_info)) }
        }
        NoteText(stringResource(R.string.feat_access_restricted_hint))
    }
}

// ---------------------------------------------------------------- Band tab extras

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
fun LazyListScope.bandExtras(state: SetupUiState) {
    if (state.band == null || state.savedKey == null) return
    item { FindCard(connected = state.link is LinkState.Connected) }
    item { AlarmsCard(connected = state.link is LinkState.Connected) }
    item { RemindersCard(connected = state.link is LinkState.Connected) }
    item { WorldClocksCard(connected = state.link is LinkState.Connected) }
    item { FacesAppsCard(connected = state.link is LinkState.Connected) }
    item { NavigationCard(connected = state.link is LinkState.Connected) }
    item { BandAppTestCard(connected = state.link is LinkState.Connected) }
    item { DisplayCard(connected = state.link is LinkState.Connected) }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun FindCard(connected: Boolean, viewModel: FeaturesViewModel = viewModel()) {
    val finding by viewModel.findingBand.collectAsStateWithLifecycle()
    val ringing by viewModel.phoneRinging.collectAsStateWithLifecycle()
    val wearing by viewModel.wearingMode.collectAsStateWithLifecycle()
    ToastHost(viewModel)
    SectionCard(stringResource(R.string.feat_find_title)) {
        if (ringing) {
            BodyText(stringResource(R.string.feat_phone_ringing))
            Button(onClick = viewModel::stopRinging, shapes = ButtonDefaults.shapes(), modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.find_phone_found))
            }
        }
        if (finding) {
            BodyText(stringResource(R.string.feat_finding_band))
            LinearWavyProgressIndicator(Modifier.fillMaxWidth())
            OutlinedButton(onClick = { viewModel.findBand(false) }, shapes = ButtonDefaults.shapes()) {
                Text(stringResource(R.string.feat_find_band_stop))
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = { viewModel.findBand(true) }, enabled = connected, shapes = ButtonDefaults.shapes()) {
                    Text(stringResource(R.string.feat_find_band))
                }
                OutlinedButton(onClick = viewModel::sendTestNotification, enabled = connected, shapes = ButtonDefaults.shapes()) {
                    Text(stringResource(R.string.feat_test_notification))
                }
            }
        }
        wearing?.let {
            InfoRow(
                stringResource(R.string.feat_wearing),
                stringResource(
                    when (it) {
                        0 -> R.string.feat_wearing_wrist
                        1 -> R.string.feat_wearing_clip
                        2 -> R.string.feat_wearing_necklace
                        else -> R.string.feat_wearing_other
                    },
                ),
            )
        }
    }
}

// ---------------------------------------------------------------- Alerts tab

@Composable
fun AlertsTab(padding: PaddingValues, viewModel: FeaturesViewModel = viewModel()) {
    val s by viewModel.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val tick = rememberResumeTick()
    val hasAccess = remember(tick) { NotificationForwarder.hasAccess(context) }
    var showPicker by rememberSaveable { mutableStateOf(false) }
    ToastHost(viewModel)

    val callPermissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result[Manifest.permission.READ_PHONE_STATE] == true) viewModel.update { it.copy(callsOn = true) }
    }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}

    TabColumn(padding) {
        item {
            SectionCard(stringResource(R.string.feat_notifications_title)) {
                SwitchRow(
                    stringResource(R.string.feat_notifications_on),
                    stringResource(R.string.feat_notifications_on_sub),
                    checked = s.notificationsOn,
                ) { on -> viewModel.update { it.copy(notificationsOn = on) } }
                if (!hasAccess) NotificationAccessBlock()
                if (s.notificationsOn) {
                    InfoRow(stringResource(R.string.feat_apps_allowed), s.allowedApps.size.toString())
                    FilledTonalButton(onClick = { viewModel.loadApps(); showPicker = true }) {
                        Text(stringResource(R.string.feat_choose_apps))
                    }
                    if (s.allowedApps.isEmpty()) NoteText(stringResource(R.string.feat_no_apps_yet), error = true)
                    SwitchRow(
                        stringResource(R.string.feat_skip_screen_on),
                        stringResource(R.string.feat_skip_screen_on_sub),
                        checked = s.skipWhenScreenOn,
                    ) { on -> viewModel.update { it.copy(skipWhenScreenOn = on) } }
                    SwitchRow(
                        stringResource(R.string.feat_dismiss_on_phone),
                        stringResource(R.string.feat_dismiss_on_phone_sub),
                        checked = s.dismissOnPhone,
                    ) { on -> viewModel.update { it.copy(dismissOnPhone = on) } }
                    SwitchRow(
                        stringResource(R.string.feat_reply_from_band),
                        stringResource(R.string.feat_reply_from_band_sub),
                        checked = s.replyFromBand,
                    ) { on -> viewModel.update { it.copy(replyFromBand = on) } }
                    NotificationRulesBlock(s, viewModel)
                }
            }
        }
        item {
            val callsGranted = remember(tick) { context.granted(Manifest.permission.READ_PHONE_STATE) }
            val numberGranted = remember(tick) { context.granted(Manifest.permission.READ_CALL_LOG) }
            SectionCard(stringResource(R.string.feat_calls_title)) {
                SwitchRow(
                    stringResource(R.string.feat_calls_on),
                    stringResource(R.string.feat_calls_on_sub),
                    checked = s.callsOn && callsGranted,
                ) { on ->
                    if (on && !callsGranted) {
                        callPermissions.launch(CallAlerts.PERMISSIONS)
                    } else {
                        viewModel.update { it.copy(callsOn = on) }
                    }
                }
                if (s.callsOn && callsGranted && !numberGranted) {
                    NoteText(stringResource(R.string.feat_calls_no_number))
                    TextButton(onClick = { callPermissions.launch(CallAlerts.PERMISSIONS) }) {
                        Text(stringResource(R.string.feat_calls_allow_more))
                    }
                }
                if (s.callsOn && callsGranted) {
                    HorizontalDivider()
                    QuickRepliesBlock(viewModel, tick)
                }
            }
        }
        item {
            val notificationsAllowed = remember(tick) {
                context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
            }
            val dndAccess = remember(tick) {
                context.getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted
            }
            SectionCard(stringResource(R.string.feat_phone_title)) {
                SwitchRow(
                    stringResource(R.string.feat_find_phone_on),
                    stringResource(R.string.feat_find_phone_on_sub),
                    checked = s.findPhoneOn,
                ) { on -> viewModel.update { it.copy(findPhoneOn = on) } }
                if (s.findPhoneOn && !notificationsAllowed && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    NoteText(stringResource(R.string.feat_find_phone_notif_hint))
                    TextButton(onClick = { notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS) }) {
                        Text(stringResource(R.string.feat_allow_notifications))
                    }
                }
                HorizontalDivider()
                SwitchRow(
                    stringResource(R.string.feat_silent_on),
                    stringResource(R.string.feat_silent_on_sub),
                    checked = s.silentSyncOn,
                ) { on -> viewModel.update { it.copy(silentSyncOn = on) } }
                if (s.silentSyncOn && !dndAccess) {
                    NoteText(stringResource(R.string.feat_silent_dnd_hint))
                    TextButton(onClick = { context.openSafely(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) }) {
                        Text(stringResource(R.string.feat_allow_dnd))
                    }
                }
            }
        }
        item { CalendarContactsCard(viewModel, s, tick) }
    }

    if (showPicker) AppPickerDialog(viewModel, s.allowedApps) { showPicker = false }
}

/** Calendar events and starred contacts on the band. */
@Composable
private fun CalendarContactsCard(viewModel: FeaturesViewModel, s: FeatureState, tick: Int) {
    val context = LocalContext.current
    val calendarGranted = remember(tick) { context.granted(Manifest.permission.READ_CALENDAR) }
    val contactsGranted = remember(tick) { context.granted(Manifest.permission.READ_CONTACTS) }
    val calendarPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) viewModel.update { it.copy(calendarOn = true) }
    }
    val contactsPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) viewModel.update { it.copy(favouritesOn = true) }
    }
    val starred by produceState<Int?>(null, tick, s.favouritesOn, contactsGranted) { value = viewModel.starredCount() }
    SectionCard(stringResource(R.string.feat_calendar_contacts_title)) {
        SwitchRow(
            stringResource(R.string.feat_calendar_on),
            stringResource(R.string.feat_calendar_on_sub),
            checked = s.calendarOn && calendarGranted,
        ) { on ->
            if (on && !calendarGranted) calendarPermission.launch(Manifest.permission.READ_CALENDAR) else viewModel.update { it.copy(calendarOn = on) }
        }
        HorizontalDivider()
        SwitchRow(
            stringResource(R.string.feat_favourites_on),
            stringResource(R.string.feat_favourites_on_sub),
            checked = s.favouritesOn && contactsGranted,
        ) { on ->
            if (on && !contactsGranted) contactsPermission.launch(Manifest.permission.READ_CONTACTS) else viewModel.update { it.copy(favouritesOn = on) }
        }
        if (s.favouritesOn && contactsGranted) {
            starred?.let { n ->
                NoteText(
                    if (n == 0) stringResource(R.string.feat_favourites_none) else pluralStringResource(R.plurals.feat_favourites_count, n, n),
                    error = n == 0,
                )
            }
        }
    }
}

@Composable
private fun AppPickerDialog(viewModel: FeaturesViewModel, allowed: Set<String>, onDismiss: () -> Unit) {
    val apps by viewModel.apps.collectAsStateWithLifecycle()
    val recent by viewModel.recentApps.collectAsStateWithLifecycle()
    var filter by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.feat_choose_apps)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = filter,
                    onValueChange = { filter = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.feat_search_apps)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                val list = apps
                if (list == null) {
                    LinearWavyProgressIndicatorCompat()
                } else {
                    // Apps that notified recently first, then the selected ones, then everything else.
                    val order = recent.withIndex().associate { it.value to it.index }
                    val shown = list
                        .filter { filter.isBlank() || it.label.contains(filter, ignoreCase = true) || it.packageName.contains(filter, ignoreCase = true) }
                        .sortedWith(compareBy({ order[it.packageName] ?: Int.MAX_VALUE }, { it.packageName !in allowed }, { it.label.lowercase() }))
                    LazyColumn(Modifier.heightIn(max = 420.dp)) {
                        items(shown, key = { it.packageName }) { app ->
                            val checked = app.packageName in allowed
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { viewModel.setAppAllowed(app.packageName, !checked) }
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(checked = checked, onCheckedChange = { viewModel.setAppAllowed(app.packageName, it) })
                                Column(Modifier.weight(1f)) {
                                    Text(app.label, style = MaterialTheme.typography.bodyLarge)
                                    if (app.packageName in order) {
                                        Text(
                                            stringResource(R.string.feat_recently_notified),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.feat_done)) } },
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun LinearWavyProgressIndicatorCompat() = LinearWavyProgressIndicator(Modifier.fillMaxWidth())

// ---------------------------------------------------------------- Weather & music tab

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun WeatherMusicTab(padding: PaddingValues, viewModel: FeaturesViewModel = viewModel()) {
    val s by viewModel.settings.collectAsStateWithLifecycle()
    val snapshot by viewModel.weather.collectAsStateWithLifecycle()
    val error by viewModel.weatherError.collectAsStateWithLifecycle()
    val search by viewModel.search.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val tick = rememberResumeTick()
    val hasAccess = remember(tick) { NotificationForwarder.hasAccess(context) }
    var query by rememberSaveable { mutableStateOf("") }
    ToastHost(viewModel)

    TabColumn(padding) {
        item {
            SectionCard(stringResource(R.string.feat_weather_title)) {
                SwitchRow(
                    stringResource(R.string.feat_weather_on),
                    stringResource(R.string.feat_weather_on_sub),
                    checked = s.weatherOn,
                ) { on -> viewModel.update { it.copy(weatherOn = on) } }
                InfoRow(stringResource(R.string.feat_weather_place), s.weatherPlace?.name ?: stringResource(R.string.feat_weather_no_place))
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.feat_weather_search)) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { viewModel.searchPlaces(query) }),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = { viewModel.searchPlaces(query) }, enabled = query.isNotBlank(), shapes = ButtonDefaults.shapes()) {
                        Text(stringResource(R.string.feat_weather_search_button))
                    }
                    if (s.weatherPlace != null) {
                        OutlinedButton(onClick = viewModel::sendWeatherNow, shapes = ButtonDefaults.shapes()) {
                            Text(stringResource(R.string.feat_weather_send))
                        }
                    }
                }
                when (val r = search) {
                    PlaceSearch.Idle -> Unit
                    PlaceSearch.Searching -> LinearWavyProgressIndicator(Modifier.fillMaxWidth())
                    is PlaceSearch.Error -> NoteText(stringResource(R.string.feat_weather_search_failed, r.message), error = true)
                    is PlaceSearch.Results -> {
                        if (r.places.isEmpty()) NoteText(stringResource(R.string.feat_weather_no_results))
                        r.places.forEach { place ->
                            Text(
                                place.name,
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { viewModel.choosePlace(place); query = "" }
                                    .padding(vertical = 10.dp),
                            )
                        }
                    }
                }
                SwitchRow(stringResource(R.string.feat_weather_fahrenheit), null, checked = s.fahrenheit) { on ->
                    viewModel.update { it.copy(fahrenheit = on) }
                }
                snapshot?.let { snap ->
                    HorizontalDivider()
                    InfoRow(
                        stringResource(R.string.feat_weather_now),
                        stringResource(R.string.feat_weather_now_value, snap.current.temperatureC, snap.current.humidityPercent),
                    )
                    snap.daily.firstOrNull()?.let {
                        InfoRow(stringResource(R.string.feat_weather_today), stringResource(R.string.feat_weather_range, it.maxC, it.minC))
                    }
                    snap.current.aqi?.let { InfoRow(stringResource(R.string.feat_weather_aqi), it.toString()) }
                }
                error?.let { NoteText(stringResource(R.string.feat_weather_error, it), error = true) }
                NoteText(stringResource(R.string.feat_weather_privacy))
            }
        }
        item {
            SectionCard(stringResource(R.string.feat_music_title)) {
                SwitchRow(
                    stringResource(R.string.feat_music_on),
                    stringResource(R.string.feat_music_on_sub),
                    checked = s.musicOn,
                ) { on -> viewModel.update { it.copy(musicOn = on) } }
                if (s.musicOn && !hasAccess) NotificationAccessBlock()
            }
        }
    }
}
