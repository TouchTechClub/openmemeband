package club.touchtech.openmemeband.ui.settings

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.BandNotificationListener
import club.touchtech.openmemeband.features.NotificationForwarder
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.theme.Omb

/** One line of a [MultiPermissionSheet]. */
data class MultiPermissionItem(
    @DrawableRes val icon: Int,
    val title: String,
    /** Why the app wants it. */
    val why: String,
    /** Runtime permissions asked together; empty for one turned on in system settings. */
    val permissions: List<String>,
    /** Shows the "Needed" tag. */
    val needed: Boolean = false,
    /** For a system-settings item: whether it is on, and how to get there. */
    val systemGranted: ((Context) -> Boolean)? = null,
    val openSystem: ((Context) -> Unit)? = null,
) {
    fun granted(context: Context): Boolean =
        systemGranted?.invoke(context) ?: permissions.all { context.hasPermission(it) }
}

/**
 * Several permissions in one sheet (the designs' "A few permissions first"): runtime ones are
 * ticked and asked together, in order, on Allow; ones Android won't ask again send the user to
 * App info; system-settings ones open their screen. [onResult] gets the runtime results.
 */
@Composable
fun MultiPermissionSheet(
    eyebrow: String,
    title: String,
    body: String,
    privacy: String?,
    items: List<MultiPermissionItem>,
    onResult: (Map<String, Boolean>) -> Unit = {},
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    val c = Omb.colors
    val tick = rememberSettingsResumeTick()
    var refresh by remember { mutableIntStateOf(0) }
    var asked by remember { mutableStateOf(emptySet<String>()) }
    val granted = remember(tick, refresh) { items.map { it.granted(context) } }
    val activity = context.findActivity()
    // Asked once and refused with "don't ask again": Android won't show its prompt any more.
    val blocked = remember(tick, refresh, asked) {
        items.map { item ->
            item.systemGranted == null && !item.granted(context) && item.permissions.any { p ->
                p in asked && !context.hasPermission(p) && activity?.shouldShowRequestPermissionRationale(p) == false
            }
        }
    }
    var selected by remember { mutableStateOf(items.indices.filter { items[it].systemGranted == null }.toSet()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        asked = asked + result.keys
        refresh++
        onResult(result)
    }
    val toAsk = items.indices.filter { it in selected && !granted[it] && !blocked[it] && items[it].systemGranted == null }

    OmbSheet(onDone) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(eyebrow.uppercase(), style = Omb.text.meta.copy(fontWeight = Omb.text.eyebrow.fontWeight, letterSpacing = Omb.text.eyebrow.letterSpacing), color = c.primary)
            Text(title, style = Omb.text.sheetTitle, color = c.text)
            Text(body, style = Omb.text.body, color = c.textSecondary)
        }
        // Progress: one segment per permission, filled when allowed.
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                granted.forEach { on ->
                    Box(Modifier.weight(1f).height(6.dp).clip(CircleShape).background(if (on) c.onMintContainer else c.textSecondary.copy(alpha = 0.2f)))
                }
            }
            Text(stringResource(R.string.settings_perms_progress, granted.count { it }, items.size), style = Omb.text.meta, color = c.textSecondary)
        }
        val runtime = items.indices.filter { items[it].systemGranted == null }
        val system = items.indices.filter { items[it].systemGranted != null }
        if (runtime.isNotEmpty()) {
            GroupTitle(stringResource(R.string.settings_perms_in_app))
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(c.surfaceContainer)) {
                runtime.forEachIndexed { n, i ->
                    if (n > 0) Box(Modifier.fillMaxWidth().height(2.dp).background(c.surface))
                    val item = items[i]
                    when {
                        granted[i] -> PermRow(item, c.mintContainer, c.onMintContainer, why = item.why) { AllowedChip() }
                        blocked[i] -> PermRow(item, c.roseContainer, c.onRoseContainer, why = stringResource(R.string.settings_perms_blocked)) {
                            SmallPill(stringResource(R.string.settings_perms_app_info), c.roseContainer, c.onRoseContainer) { context.openAppDetails() }
                        }
                        else -> PermRow(item, c.primaryContainer, c.onPrimaryContainer, why = item.why, onClick = {
                            selected = if (i in selected) selected - i else selected + i
                        }) { CheckBox(i in selected) }
                    }
                }
            }
        }
        if (system.isNotEmpty()) {
            GroupTitle(stringResource(R.string.settings_perms_in_system))
            system.forEach { i ->
                val item = items[i]
                Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(c.surfaceContainer)) {
                    PermRow(item, if (granted[i]) c.mintContainer else c.sunContainer, if (granted[i]) c.onMintContainer else c.onSunContainer, why = item.why) {
                        if (granted[i]) {
                            AllowedChip()
                        } else {
                            SmallPill(stringResource(R.string.settings_perms_open), c.primaryContainer, c.onPrimaryContainer, R.drawable.ic_open_in_new) { item.openSystem?.invoke(context) }
                        }
                    }
                }
            }
        }
        if (privacy != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(painterResource(R.drawable.ic_shield), null, Modifier.size(14.dp), tint = c.textSecondary)
                Text(privacy, style = Omb.text.meta.copy(fontWeight = Omb.text.rowSub.fontWeight), color = c.textSecondary)
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (toAsk.isNotEmpty()) {
                PillButton(
                    stringResource(R.string.settings_perms_allow_n, toAsk.size),
                    { launcher.launch(toAsk.flatMap { items[it].permissions }.distinct().toTypedArray()) },
                    Modifier.fillMaxWidth(),
                    large = true,
                )
                PillButton(stringResource(R.string.perm_not_now), onDone, Modifier.fillMaxWidth(), style = PillStyle.TEXT)
            } else {
                PillButton(stringResource(R.string.settings_perms_done), onDone, Modifier.fillMaxWidth(), large = true)
            }
        }
    }
}

@Composable
private fun GroupTitle(text: String) {
    Text(
        text.uppercase(),
        style = Omb.text.meta.copy(fontWeight = Omb.text.eyebrow.fontWeight, letterSpacing = Omb.text.eyebrow.letterSpacing),
        color = Omb.colors.textSecondary,
        modifier = Modifier.padding(horizontal = 4.dp),
    )
}

@Composable
private fun PermRow(item: MultiPermissionItem, tile: Color, onTile: Color, why: String, onClick: (() -> Unit)? = null, trailing: @Composable () -> Unit) {
    val c = Omb.colors
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(role = Role.Checkbox, onClick = onClick) else Modifier)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(tile), contentAlignment = Alignment.Center) {
            Icon(painterResource(item.icon), null, Modifier.size(20.dp), tint = onTile)
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(item.title, style = Omb.text.rowTitle, color = c.text)
                if (item.needed) {
                    Text(
                        stringResource(R.string.settings_perms_needed),
                        style = Omb.text.meta.copy(fontWeight = Omb.text.chip.fontWeight),
                        color = c.onPrimaryContainer,
                        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(c.primaryContainer).padding(horizontal = 6.dp),
                    )
                }
            }
            Text(why, style = Omb.text.rowSub, color = c.textSecondary)
        }
        trailing()
    }
}

@Composable
private fun AllowedChip() {
    val c = Omb.colors
    Row(
        Modifier.height(28.dp).clip(CircleShape).background(c.mintContainer).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(painterResource(R.drawable.ic_check), null, Modifier.size(14.dp), tint = c.onMintContainer)
        Text(stringResource(R.string.settings_perms_allowed), style = Omb.text.meta.copy(fontWeight = Omb.text.chip.fontWeight), color = c.onMintContainer)
    }
}

@Composable
private fun SmallPill(text: String, bg: Color, fg: Color, @DrawableRes icon: Int? = null, onClick: () -> Unit) {
    Row(
        Modifier.height(32.dp).clip(CircleShape).background(bg).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(text, style = Omb.text.meta.copy(fontWeight = Omb.text.chip.fontWeight), color = fg)
        if (icon != null) Icon(painterResource(icon), null, Modifier.size(14.dp), tint = fg)
    }
}

@Composable
private fun CheckBox(on: Boolean) {
    val c = Omb.colors
    Box(
        Modifier
            .size(24.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(if (on) c.primary else Color.Transparent)
            .then(if (on) Modifier else Modifier.border(2.dp, c.textSecondary, RoundedCornerShape(6.dp))),
        contentAlignment = Alignment.Center,
    ) {
        if (on) Icon(painterResource(R.drawable.ic_check), null, Modifier.size(18.dp), tint = c.onPrimary)
    }
}

// ------------------------------------------------------------------ First run

/**
 * The first-run "call and message alerts" permissions, offered once the key is saved: the
 * runtime ones the alerts use, then notification access in system settings.
 */
@Composable
internal fun firstRunPermissionItems(): List<MultiPermissionItem> = buildList {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        add(MultiPermissionItem(R.drawable.ic_notifications, stringResource(R.string.settings_perms_notifications), stringResource(R.string.settings_perms_notifications_why), listOf(Manifest.permission.POST_NOTIFICATIONS)))
    }
    add(
        MultiPermissionItem(
            R.drawable.ic_phone,
            stringResource(R.string.settings_perms_phone),
            stringResource(R.string.settings_perms_phone_why),
            listOf(Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG, Manifest.permission.ANSWER_PHONE_CALLS),
            needed = true,
        ),
    )
    add(MultiPermissionItem(R.drawable.ic_contacts, stringResource(R.string.settings_perms_contacts), stringResource(R.string.settings_perms_contacts_why), listOf(Manifest.permission.READ_CONTACTS)))
    add(MultiPermissionItem(R.drawable.ic_sms, stringResource(R.string.settings_perms_sms), stringResource(R.string.settings_perms_sms_why), listOf(Manifest.permission.SEND_SMS)))
    add(
        MultiPermissionItem(
            R.drawable.ic_notifications_active,
            stringResource(R.string.settings_perms_access),
            stringResource(R.string.settings_perms_access_why),
            permissions = emptyList(),
            systemGranted = { NotificationForwarder.hasAccess(it) },
            openSystem = { it.openListenerSettings() },
        ),
    )
}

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
