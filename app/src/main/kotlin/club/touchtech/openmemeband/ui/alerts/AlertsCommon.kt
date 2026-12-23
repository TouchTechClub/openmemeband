package club.touchtech.openmemeband.ui.alerts

import android.Manifest
import android.content.ComponentName
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.CalendarContract
import android.provider.Settings
import android.util.LruCache
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.BandNotificationListener
import club.touchtech.openmemeband.protocol.features.CalendarSync
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.OmbTimePickerDialog
import club.touchtech.openmemeband.ui.components.PermissionSheet
import club.touchtech.openmemeband.ui.components.PermissionSpec
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.formatClockMinute
import club.touchtech.openmemeband.ui.components.rememberHoistedTextFieldState
import club.touchtech.openmemeband.ui.settings.MultiPermissionItem
import club.touchtech.openmemeband.ui.settings.MultiPermissionSheet
import club.touchtech.openmemeband.ui.theme.Omb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// ------------------------------------------------------------------ System helpers

/** Counts resumes, so permission checks re-run when the user comes back from Settings. */
@Composable
fun rememberResumeTick(): Int {
    var tick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick++ }
    return tick
}

fun Context.granted(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

fun Context.openSafely(intent: Intent) {
    runCatching { startActivity(intent) }
}

fun Context.openAppInfo() =
    openSafely(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))

/** The listener's own settings page where the system has one, else the list of listeners. */
fun Context.openListenerSettings() {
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

/** A minute of the day in the phone's 12/24-hour time format ("23:00", "11:00 PM"). */
@Composable
fun clockText(minuteOfDay: Int): String = formatClockMinute(minuteOfDay)

/** The app's label, or the package name if it's gone. */
fun Context.appLabel(packageName: String): String = runCatching {
    packageManager.getApplicationLabel(packageManager.getApplicationInfo(packageName, 0)).toString()
}.getOrDefault(packageName)

/**
 * How many calendar events the band gets: the same window and filters as CalendarFeed (visible,
 * not cancelled, not over), capped at the band's maximum. Reads times only, never titles.
 */
suspend fun countUpcomingEvents(context: Context): Int = withContext(Dispatchers.IO) {
    if (!context.granted(Manifest.permission.READ_CALENDAR)) return@withContext 0
    runCatching {
        val now = System.currentTimeMillis()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, now - 6 * 3600_000L)
            ContentUris.appendId(it, now + 14 * 86_400_000L)
        }.build()
        val cols = arrayOf(
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.VISIBLE,
            CalendarContract.Instances.STATUS,
        )
        var n = 0
        context.contentResolver.query(uri, cols, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                if (c.getInt(2) == 0) continue
                if (c.getInt(3) == CalendarContract.Instances.STATUS_CANCELED) continue
                // All-day ends are UTC midnights; a day's slack is close enough for a count.
                val end = c.getLong(0) + if (c.getInt(1) == 1) 86_400_000L else 0L
                if (end < now) continue
                n++
            }
        }
        n.coerceAtMost(CalendarSync.MAX_EVENTS)
    }.getOrDefault(0)
}

// ------------------------------------------------------------------ App icons

private object AppIconCache {
    private val cache = LruCache<String, ImageBitmap>(96)

    fun get(pkg: String): ImageBitmap? = cache.get(pkg)

    fun load(context: Context, pkg: String): ImageBitmap? = runCatching {
        context.packageManager.getApplicationIcon(pkg).toBitmap(ICON_PX, ICON_PX).asImageBitmap()
    }.getOrNull()?.also { cache.put(pkg, it) }

    const val ICON_PX = 96
}

/** The installed app's real icon, drawn into [shape] on the surface colour. */
@Composable
fun AppIcon(packageName: String, size: Dp, shape: Shape, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val bitmap by produceState(AppIconCache.get(packageName), packageName) {
        if (value == null) value = withContext(Dispatchers.IO) { AppIconCache.load(context.applicationContext, packageName) }
    }
    Box(modifier.size(size).clip(shape).background(Omb.colors.surface), contentAlignment = Alignment.Center) {
        bitmap?.let { Image(it, null, Modifier.fillMaxSize()) }
    }
}

// ------------------------------------------------------------------ Layout pieces

/** A top bar like the shared one, with an optional leading [icon] slot between back and title. */
@Composable
fun AlertsTopBar(
    title: String,
    onBack: () -> Unit,
    subtitle: String? = null,
    navIcon: Int = R.drawable.ic_arrow_back,
    navLabel: String = stringResource(R.string.nav_back),
    titleSize: Int = 22,
    icon: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (icon != null) 8.dp else 4.dp),
    ) {
        Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onBack), contentAlignment = Alignment.Center) {
            Icon(painterResource(navIcon), navLabel, tint = Omb.colors.text)
        }
        icon?.invoke()
        Column(Modifier.weight(1f).padding(start = if (icon != null) 0.dp else 4.dp)) {
            Text(
                title,
                style = Omb.text.barTitle.copy(fontSize = titleSize.sp),
                color = Omb.colors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            if (subtitle != null) Text(subtitle, style = Omb.text.rowSub, color = Omb.colors.textSecondary)
        }
        actions()
        Spacer(Modifier.width(8.dp))
    }
}

/** Status-bar padding and surface background for screens that build their own list. */
@Composable
fun Modifier.screenSurface(surface: Color): Modifier =
    fillMaxSize().background(surface).windowInsetsPadding(WindowInsets.statusBars)

/** The designs' 56 dp pill search field on the container colour. */
@Composable
internal fun SearchField(
    value: String,
    onChange: (String) -> Unit,
    placeholder: String = stringResource(R.string.alerts_picker_search),
    onSearch: (() -> Unit)? = null,
) {
    val c = Omb.colors
    Row(
        Modifier.fillMaxWidth().height(56.dp).clip(CircleShape).background(c.surfaceContainer).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(painterResource(R.drawable.ic_search), null, Modifier.size(22.dp), tint = c.textSecondary)
        val style = Omb.text.body.copy(fontSize = 16.sp, lineHeight = 22.sp, color = c.text)
        val state = rememberHoistedTextFieldState(value, onChange)
        BasicTextField(
            state = state,
            lineLimits = TextFieldLineLimits.SingleLine,
            textStyle = style,
            cursorBrush = SolidColor(c.primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            onKeyboardAction = onSearch?.let { search -> KeyboardActionHandler { search() } },
            modifier = Modifier.weight(1f),
            decorator = { inner ->
                Box {
                    if (state.text.isEmpty()) Text(placeholder, style = style, color = c.textSecondary)
                    inner()
                }
            },
        )
    }
}

/** Pill-shaped single choice with equal parts, for a short list of options inside a card or sheet. */
@Composable
internal fun <T> SegmentedPill(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit, track: Color = Omb.colors.surface) {
    val c = Omb.colors
    Row(Modifier.fillMaxWidth().height(48.dp).clip(CircleShape).background(track).padding(4.dp).selectableGroup()) {
        options.forEach { (value, label) ->
            val on = value == selected
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(if (on) c.primary else track)
                    .selectable(selected = on, role = Role.RadioButton) { onSelect(value) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    style = if (on) Omb.text.chip else Omb.text.chip.copy(fontWeight = Omb.text.meta.fontWeight),
                    color = if (on) c.onPrimary else c.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** A row inside a group that explains what's missing, with one small action. */
@Composable
fun HintRow(text: String, action: String, onAction: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(painterResource(R.drawable.ic_error), null, Modifier.size(18.dp), tint = Omb.colors.textSecondary)
        Text(text, style = Omb.text.rowSub, color = Omb.colors.textSecondary, modifier = Modifier.weight(1f))
        PillButton(action, onAction, style = PillStyle.TONAL)
    }
}

/** The 52×32 switch in custom colours, for switches on coloured cards (hero, music). */
@Composable
fun CardSwitch(checked: Boolean, onChange: (Boolean) -> Unit, on: Color, off: Color) {
    androidx.compose.material3.Switch(
        checked = checked,
        onCheckedChange = onChange,
        colors = androidx.compose.material3.SwitchDefaults.colors(
            checkedThumbColor = off,
            checkedTrackColor = on,
            checkedBorderColor = on,
            uncheckedThumbColor = on,
            uncheckedTrackColor = Color.Transparent,
            uncheckedBorderColor = on,
        ),
    )
}

/** The designs' time field: clock icon, small label, big time; tap to pick. */
@Composable
fun TimeField(label: String, time: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val c = Omb.colors
    Row(
        modifier
            .height(60.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(c.surface)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(painterResource(R.drawable.ic_schedule), null, Modifier.size(20.dp), tint = c.primary)
        Column {
            Text(label, style = Omb.text.meta, color = c.textSecondary)
            Text(time, style = Omb.text.figureM, color = c.text)
        }
    }
}

/** A Material time picker in a dialog; [minute] is minutes after midnight. */
@Composable
fun TimePickerDialog(minute: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    OmbTimePickerDialog(
        hour = minute / 60 % 24,
        minute = minute % 60,
        onPick = { h, m -> onPick(h * 60 + m) },
        onDismiss = onDismiss,
    )
}

// ------------------------------------------------------------------ Permissions

/** The permissions these screens ask for, each with its own sheet. */
enum class Perm { NOTIFICATION_ACCESS, POST_NOTIFICATIONS, CONTACTS, CALENDAR, DND }

/** Which sheet is open; [ask] opens one. Show the sheets with [PermissionSheets]. */
class PermissionFlow {
    var showing by mutableStateOf<Perm?>(null)
    internal var pending: Perm? = null

    fun ask(perm: Perm) {
        showing = perm
    }
}

@Composable
fun rememberPermissionFlow(): PermissionFlow = remember { PermissionFlow() }

/**
 * Shows the open permission sheet and, on Allow, the system prompt or settings page.
 * [onResult] gets runtime-permission answers (true when it was granted).
 */
@Composable
fun PermissionSheets(flow: PermissionFlow, onResult: (Perm, Boolean) -> Unit = { _, _ -> }) {
    val context = LocalContext.current
    val result by rememberUpdatedState(onResult)
    val single = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        flow.pending?.let { result(it, ok) }
        flow.pending = null
    }
    val perm = flow.showing ?: return
    val close = { flow.showing = null }
    if (perm == Perm.NOTIFICATION_ACCESS) {
        NotificationAccessSheet(
            onOpen = {
                close()
                context.openListenerSettings()
            },
            onAppInfo = { context.openAppInfo() },
            onDismiss = close,
        )
        return
    }
    PermissionSheet(
        spec = permissionSpec(perm),
        onAllow = {
            close()
            flow.pending = perm
            when (perm) {
                Perm.CONTACTS -> single.launch(Manifest.permission.READ_CONTACTS)
                Perm.CALENDAR -> single.launch(Manifest.permission.READ_CALENDAR)
                Perm.POST_NOTIFICATIONS -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    single.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                Perm.DND -> {
                    flow.pending = null
                    context.openSafely(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
                }
                Perm.NOTIFICATION_ACCESS -> Unit
            }
        },
        onDismiss = close,
    )
}

@Composable
private fun permissionSpec(perm: Perm): PermissionSpec {
    val ids = when (perm) {
        Perm.POST_NOTIFICATIONS -> listOf(
            R.string.alerts_perm_pn_eyebrow, R.string.alerts_perm_pn_title, R.string.alerts_perm_pn_body,
            R.string.alerts_perm_pn_why1, R.string.alerts_perm_pn_why2, R.string.alerts_perm_pn_privacy,
        )
        Perm.CONTACTS -> listOf(
            R.string.alerts_perm_contacts_eyebrow, R.string.alerts_perm_contacts_title, R.string.alerts_perm_contacts_body,
            R.string.alerts_perm_contacts_why1, R.string.alerts_perm_contacts_why2, R.string.alerts_perm_contacts_privacy,
        )
        Perm.CALENDAR -> listOf(
            R.string.alerts_perm_cal_eyebrow, R.string.alerts_perm_cal_title, R.string.alerts_perm_cal_body,
            R.string.alerts_perm_cal_why1, R.string.alerts_perm_cal_why2, R.string.alerts_perm_cal_privacy,
        )
        Perm.DND, Perm.NOTIFICATION_ACCESS -> listOf(
            R.string.alerts_perm_dnd_eyebrow, R.string.alerts_perm_dnd_title, R.string.alerts_perm_dnd_body,
            R.string.alerts_perm_dnd_why1, R.string.alerts_perm_dnd_why2, R.string.alerts_perm_dnd_privacy,
        )
    }
    return PermissionSpec(
        icon = R.drawable.ic_shield_check,
        eyebrow = stringResource(ids[0]),
        title = stringResource(ids[1]),
        body = stringResource(ids[2]),
        reasons = listOf(stringResource(ids[3]), stringResource(ids[4])),
        privacy = stringResource(ids[5]),
        allowLabel = stringResource(if (perm == Perm.DND) R.string.alerts_perm_open_settings else R.string.alerts_allow),
        laterLabel = stringResource(R.string.perm_not_now),
    )
}

// ------------------------------------------------------------------ Call permissions together

/** What a [CallPermissionSheet] is for: turning on call alerts, or SMS quick replies. */
enum class CallPerms { CALLS, REPLIES }

/**
 * Calls need several permissions at once, so they're asked in one multi-permission sheet:
 * phone (state, call log, answering), contacts for names, SMS for quick replies. For [CallPerms.REPLIES]
 * SMS is the needed one and the phone line is there because a reply needs the caller's number.
 * [onPhoneAllowed] runs when the phone state permission is granted here.
 */
@Composable
fun CallPermissionSheet(purpose: CallPerms, onPhoneAllowed: () -> Unit, onDone: () -> Unit) {
    val phone = MultiPermissionItem(
        R.drawable.ic_phone,
        stringResource(R.string.settings_perms_phone),
        stringResource(R.string.settings_perms_phone_why),
        listOf(Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG, Manifest.permission.ANSWER_PHONE_CALLS),
        needed = true,
    )
    val sms = MultiPermissionItem(R.drawable.ic_sms, stringResource(R.string.settings_perms_sms), stringResource(R.string.settings_perms_sms_why), listOf(Manifest.permission.SEND_SMS))
    val contacts = MultiPermissionItem(
        R.drawable.ic_contacts,
        stringResource(R.string.settings_perms_contacts),
        stringResource(R.string.settings_perms_contacts_why),
        listOf(Manifest.permission.READ_CONTACTS),
    )
    val calls = purpose == CallPerms.CALLS
    MultiPermissionSheet(
        eyebrow = stringResource(if (calls) R.string.alerts_perm_calls_eyebrow else R.string.alerts_perm_sms_eyebrow),
        title = stringResource(if (calls) R.string.alerts_perms_calls_title else R.string.alerts_perms_replies_title),
        body = stringResource(if (calls) R.string.alerts_perms_calls_body else R.string.alerts_perms_replies_body),
        privacy = stringResource(R.string.alerts_perm_calls_privacy),
        items = if (calls) listOf(phone, contacts, sms) else listOf(sms.copy(needed = true), phone.copy(needed = false)),
        onResult = { result -> if (result[Manifest.permission.READ_PHONE_STATE] == true) onPhoneAllowed() },
        onDone = onDone,
    )
}

/** The notification access sheet: the shared layout plus the "restricted settings" hint for sideloaded installs. */
@Composable
private fun NotificationAccessSheet(onOpen: () -> Unit, onAppInfo: () -> Unit, onDismiss: () -> Unit) {
    val c = Omb.colors
    OmbSheet(onDismiss) {
        Box(Modifier.size(64.dp).clip(RoundedCornerShape(22.dp)).background(c.primaryContainer), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_shield_check), null, Modifier.size(30.dp), tint = c.onPrimaryContainer)
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                stringResource(R.string.alerts_perm_na_eyebrow).uppercase(),
                style = Omb.text.meta.copy(fontWeight = Omb.text.eyebrow.fontWeight, letterSpacing = Omb.text.eyebrow.letterSpacing),
                color = c.primary,
            )
            Text(stringResource(R.string.alerts_perm_na_title), style = Omb.text.sheetTitle, color = c.text)
            Text(stringResource(R.string.alerts_perm_na_body), style = Omb.text.body, color = c.textSecondary)
        }
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(c.surfaceContainer).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            listOf(R.string.alerts_perm_na_why1, R.string.alerts_perm_na_why2).forEach { reason ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(painterResource(R.drawable.ic_check), null, Modifier.size(18.dp), tint = c.primary)
                    Text(
                        stringResource(reason),
                        style = Omb.text.chip.copy(fontWeight = Omb.text.rowTitle.fontWeight),
                        color = c.text,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(painterResource(R.drawable.ic_shield), null, Modifier.size(14.dp), tint = c.textSecondary)
            Text(stringResource(R.string.alerts_perm_na_privacy), style = Omb.text.meta.copy(fontWeight = Omb.text.rowSub.fontWeight), color = c.textSecondary)
        }
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(c.sunContainer).padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                stringResource(R.string.alerts_perm_na_restricted),
                style = Omb.text.rowSub.copy(fontWeight = Omb.text.meta.fontWeight, lineHeight = 18.sp),
                color = c.onSunContainer,
                modifier = Modifier.weight(1f),
            )
            PillButton(
                stringResource(R.string.alerts_perm_app_info),
                onAppInfo,
                container = c.onSunContainer,
                content = c.sunContainer,
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(stringResource(R.string.alerts_perm_open_settings), onOpen, Modifier.fillMaxWidth(), large = true)
            PillButton(stringResource(R.string.perm_not_now), onDismiss, Modifier.fillMaxWidth(), style = PillStyle.TEXT)
        }
    }
}
