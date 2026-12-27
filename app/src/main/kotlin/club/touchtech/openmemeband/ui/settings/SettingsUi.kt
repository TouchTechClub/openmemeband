package club.touchtech.openmemeband.ui.settings

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.data.PairedDevices
import club.touchtech.openmemeband.protocol.features.DayTime
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.ui.components.BandCard
import club.touchtech.openmemeband.ui.components.BandState
import club.touchtech.openmemeband.ui.components.BandStateRow
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.OmbSwitch
import club.touchtech.openmemeband.ui.components.OmbTimePickerDialog
import club.touchtech.openmemeband.ui.components.PermissionSheet
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.RowGroupScope
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.formatClockTime
import club.touchtech.openmemeband.ui.components.nearbyPermissionSpec
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.setup.SetupViewModel
import club.touchtech.openmemeband.ui.theme.Omb
import java.time.LocalTime

// ------------------------------------------------------------------ Small helpers

/** Counts resumes, so permission checks re-run when the user comes back from system settings. */
@Composable
internal fun rememberSettingsResumeTick(): Int {
    var tick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick++ }
    return tick
}

internal fun Context.hasPermission(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

internal fun Context.openSafely(intent: Intent) {
    runCatching { startActivity(intent) }
}

internal fun Context.openAppDetails() =
    openSafely(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))

internal fun Context.findActivity(): ComponentActivity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is ComponentActivity) return c
        c = c.baseContext
    }
    return null
}

@Composable
internal fun bandConnected(): Boolean {
    val context = LocalContext.current
    val link by context.bandManager.link.collectAsStateWithLifecycle()
    return link is LinkState.Connected
}

@Composable
internal fun formatDayTime(t: DayTime): String = formatClockTime(LocalTime.of(t.hour, t.minute))

// ------------------------------------------------------------------ Rows

/**
 * A Settings row that opens something: an optional [icon] tile, title, sub and the designs'
 * 20 dp chevron.
 */
@Composable
internal fun SettingsNavRow(
    title: String,
    subtitle: String?,
    @DrawableRes icon: Int? = null,
    iconContainer: Color = Omb.colors.primaryContainer,
    iconContent: Color = Omb.colors.onPrimaryContainer,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    ListRow(
        title = title,
        subtitle = subtitle,
        enabled = enabled,
        onClick = onClick,
        leading = icon?.let { { IconTile(it, container = iconContainer, content = iconContent) } },
        trailing = { Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(20.dp), tint = Omb.colors.textSecondary) },
    )
}

/**
 * A Settings row with a switch and an optional [icon] tile. Tapping the row runs [onRowClick]
 * when given (e.g. to open the times), otherwise it flips the switch.
 */
@Composable
internal fun SettingsSwitchRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    @DrawableRes icon: Int? = null,
    iconContainer: Color = Omb.colors.primaryContainer,
    iconContent: Color = Omb.colors.onPrimaryContainer,
    enabled: Boolean = true,
    switchEnabled: Boolean = enabled,
    onRowClick: (() -> Unit)? = null,
    onChange: (Boolean) -> Unit,
) {
    ListRow(
        title = title,
        subtitle = subtitle,
        enabled = enabled,
        onClick = onRowClick ?: { onChange(!checked) },
        leading = icon?.let { { IconTile(it, container = iconContainer, content = iconContent) } },
        trailing = { OmbSwitch(checked, onChange, switchEnabled) },
    )
}

/** A titled group: eyebrow, then the rounded rows, 8 dp apart as in the design. */
internal fun LazyListScope.settingsSection(@StringRes title: Int, build: RowGroupScope.() -> Unit) {
    item {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionTitle(stringResource(title))
            RowGroup(build = build)
        }
    }
}

/** Rows inside a card, on the surface colour with hairlines between them; on a sheet ([onSheet]) the two colours swap. */
@Composable
internal fun InnerGroup(onSheet: Boolean = false, build: RowGroupScope.() -> Unit) {
    val c = Omb.colors
    RowGroup(
        container = if (onSheet) c.surfaceContainer else c.surface,
        divider = if (onSheet) c.surface else c.surfaceContainer,
        shape = OmbShapes.inner,
        build = build,
    )
}

/** A compact switch row for inside a card's [InnerGroup]. */
@Composable
internal fun InnerSwitch(title: String, subtitle: String?, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .clickable(enabled = enabled, role = Role.Switch) { onChange(!checked) }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            val alpha = if (enabled) 1f else 0.5f
            Text(title, style = Omb.text.rowTitle, color = Omb.colors.text.copy(alpha = alpha))
            if (subtitle != null) Text(subtitle, style = Omb.text.rowSub, color = Omb.colors.textSecondary.copy(alpha = alpha))
        }
        OmbSwitch(checked, onChange, enabled)
    }
}

/** A label above a chip choice, inside a card. */
@Composable
internal fun ChoiceLabel(text: String) {
    Text(text, style = Omb.text.chip, color = Omb.colors.text, modifier = Modifier.padding(horizontal = 4.dp))
}

/** A wrapping row of pill choices: the selected one filled in primary, the others in [off]. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun <T> ChoicePills(options: List<Pair<T, String>>, selected: T, enabled: Boolean = true, off: Color = Omb.colors.surface, onSelect: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (value, label) ->
            val on = value == selected
            Box(
                Modifier
                    .heightIn(min = 36.dp)
                    .clip(CircleShape)
                    .background(if (on) Omb.colors.primary else off)
                    .clickable(enabled = enabled, role = Role.RadioButton) { if (!on) onSelect(value) }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                val fg = if (on) Omb.colors.onPrimary else Omb.colors.text
                Text(label, style = Omb.text.chip, color = if (enabled) fg else fg.copy(alpha = 0.5f))
            }
        }
    }
}

/** A "From 09:00" row that opens the time picker. */
@Composable
internal fun TimePickRow(label: String, time: DayTime, enabled: Boolean = true, onChange: (DayTime) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(enabled = enabled) { picking = true }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val alpha = if (enabled) 1f else 0.5f
        Text(label, style = Omb.text.rowTitle, color = Omb.colors.text.copy(alpha = alpha), modifier = Modifier.weight(1f))
        Text(formatDayTime(time), style = Omb.text.figureS, color = Omb.colors.primary.copy(alpha = alpha))
    }
    if (picking) {
        OmbTimePickerDialog(
            hour = time.hour,
            minute = time.minute,
            onPick = { h, m ->
                picking = false
                val picked = DayTime(h, m)
                if (picked != time) onChange(picked)
            },
            onDismiss = { picking = false },
        )
    }
}

// ------------------------------------------------------------------ Band-backed cards

/** Where a band setting stands, for the card's state row or a row's subtitle. */
internal enum class BandValueState { NOT_CONNECTED, CONNECTING, NO_ANSWER, READING, READY }

/** The raw bytes the band sent for [kind] (null until it has), and why there are none. */
@Composable
internal fun rememberBandSetting(kind: SettingKind, features: FeaturesViewModel): Pair<BandValueState, ByteArray?> {
    val context = LocalContext.current
    val link by context.bandManager.link.collectAsStateWithLifecycle()
    val values by features.bandSettings.collectAsStateWithLifecycle()
    val unsupported by features.unsupportedSettings.collectAsStateWithLifecycle()
    val noAnswer by features.noAnswerSettings.collectAsStateWithLifecycle()
    val raw = values[kind]
    val state = when {
        link !is LinkState.Connected -> when (link) {
            LinkState.Connecting, is LinkState.LoggingIn -> BandValueState.CONNECTING
            else -> BandValueState.NOT_CONNECTED
        }
        raw == null && (kind in unsupported || kind in noAnswer) -> BandValueState.NO_ANSWER
        raw == null -> BandValueState.READING
        else -> BandValueState.READY
    }
    return state to raw.takeIf { state == BandValueState.READY }
}

/**
 * Marks a page that shows [kinds]: while it's open and the band is connected, settings this band
 * hasn't answered yet get their first read (`BandSettingsSync.askOnOpen`). Never at connect.
 */
@Composable
internal fun AskOnOpen(features: FeaturesViewModel, vararg kinds: SettingKind) {
    val link by LocalContext.current.bandManager.link.collectAsStateWithLifecycle()
    val connected = link is LinkState.Connected
    LaunchedEffect(connected) { if (connected) features.pageOpened(*kinds) }
}

/** The subtitle a Settings row shows while its band value isn't there. */
@Composable
internal fun BandValueState.rowNote(): String = stringResource(
    when (this) {
        BandValueState.NOT_CONNECTED -> R.string.settings_note_connect
        BandValueState.CONNECTING -> R.string.settings_note_connecting
        BandValueState.NO_ANSWER -> R.string.settings_note_no_answer
        BandValueState.READING, BandValueState.READY -> R.string.set_reading
    },
)

/**
 * A card for one band setting: the state row until the band has answered, then [content] with
 * the raw bytes it sent. [content] writes back with `features.writeSetting(kind, view.applyTo(raw))`.
 */
@Composable
internal fun BandSettingCard(
    title: String,
    kind: SettingKind,
    features: FeaturesViewModel,
    content: @Composable ColumnScope.(raw: ByteArray) -> Unit,
) {
    val (state, raw) = rememberBandSetting(kind, features)
    BandCard(title) { if (raw != null) content(raw) else BandSettingState(state, kind, features) }
}

/** Why a band setting isn't there yet: connecting, still reading, no answer (with "Try again"), or not connected. */
@Composable
internal fun BandSettingState(state: BandValueState, kind: SettingKind, features: FeaturesViewModel) {
    when (state) {
        BandValueState.NOT_CONNECTED -> ConnectFirstRow()
        BandValueState.CONNECTING -> BandStateRow(BandState.LOADING, stringResource(R.string.bn_connecting), stringResource(R.string.settings_state_connecting_sub), null) {}
        BandValueState.NO_ANSWER -> BandStateRow(
            BandState.DIDNT_ANSWER,
            stringResource(R.string.settings_state_no_answer),
            stringResource(R.string.settings_state_no_answer_sub),
            stringResource(R.string.set_try_again),
        ) { features.retrySetting(kind) }
        BandValueState.READING -> BandStateRow(BandState.LOADING, stringResource(R.string.set_reading), null, null) {}
        BandValueState.READY -> Unit
    }
}

/** "Connect to change this": connects, asks for Nearby devices first, or opens Setup. */
@Composable
internal fun ConnectFirstRow() {
    val setup: SetupViewModel = viewModel()
    val state by setup.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val navigator = nav
    var askNearby by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> if (granted) setup.connect() }
    BandStateRow(
        BandState.CONNECT_FIRST,
        stringResource(R.string.settings_state_connect),
        stringResource(R.string.settings_state_connect_sub),
        stringResource(R.string.conn_connect),
    ) {
        when {
            !state.isReady -> navigator.push(Route.Setup)
            !PairedDevices.hasPermission(context) -> askNearby = true
            else -> setup.connect()
        }
    }
    if (askNearby) {
        PermissionSheet(
            spec = nearbyPermissionSpec(),
            onAllow = {
                askNearby = false
                launcher.launch(Manifest.permission.BLUETOOTH_CONNECT)
            },
            onDismiss = { askNearby = false },
        )
    }
}
