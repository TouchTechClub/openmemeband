package club.touchtech.openmemeband.ui.alerts

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.OmbLoader
import club.touchtech.openmemeband.ui.components.OmbSwitch
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.corners
import club.touchtech.openmemeband.ui.features.AppEntry
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb

/**
 * Every app in one list: its switch sends its notifications to the band, and tapping an app that's
 * on opens its rules. The rule all apps share is on top.
 */
@Composable
fun AppsScreen() {
    val viewModel: FeaturesViewModel = viewModel()
    val s by viewModel.settings.collectAsStateWithLifecycle()
    val apps by viewModel.apps.collectAsStateWithLifecycle()
    val recent by viewModel.recentApps.collectAsStateWithLifecycle()
    val navigator = nav
    val context = LocalContext.current
    val c = Omb.colors
    var query by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(Unit) { viewModel.loadApps() }
    // The groups stay as they were when the screen opened, so an app doesn't jump away when it's switched.
    val startedOn = remember { s.allowedApps }
    val startedRecent = remember { recent }
    val entries = remember(apps) {
        apps?.let { launchable ->
            val known = launchable.mapTo(mutableSetOf()) { it.packageName }
            // Chosen before, but without a launcher icon (or gone): still listed, so it can be switched off.
            (launchable + (startedOn - known).map { AppEntry(it, context.appLabel(it)) }).sortedBy { it.label.lowercase() }
        }
    }
    val onTitle = stringResource(R.string.alerts_apps_on)
    val recentTitle = stringResource(R.string.alerts_picker_recent)
    val allTitle = stringResource(R.string.alerts_picker_all)

    Column(Modifier.screenSurface(c.surface).imePadding()) {
        val n = s.allowedApps.size
        AlertsTopBar(
            title = stringResource(R.string.alerts_apps_and_rules),
            subtitle = if (n == 0) stringResource(R.string.alerts_no_apps) else pluralStringResource(R.plurals.alerts_apps_sending, n, n),
            onBack = { navigator.back() },
        )
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp),
        ) {
            item { SearchField(query, { query = it }) }
            val needle = query.trim()
            if (needle.isEmpty()) {
                item {
                    RowGroup(Modifier.padding(top = 12.dp)) {
                        row {
                            NavRow(
                                stringResource(R.string.alerts_rules_shared_title),
                                sharedSummary(s.sharedRule),
                                icon = R.drawable.ic_tune,
                                iconContainer = c.sunContainer,
                                iconContent = c.onSunContainer,
                            ) { navigator.push(Route.SharedRules) }
                        }
                    }
                }
            }
            if (entries == null) {
                item {
                    Box(Modifier.fillMaxWidth().padding(top = 32.dp), contentAlignment = Alignment.Center) { OmbLoader(color = c.primary) }
                }
            } else {
                val shown = entries.filter { it.label.contains(needle, ignoreCase = true) || it.packageName.contains(needle, ignoreCase = true) }
                val (on, others) = shown.partition { it.packageName in startedOn }
                val byPackage = others.associateBy { it.packageName }
                val recentShown = startedRecent.distinct().mapNotNull { byPackage[it] }
                val rest = others - recentShown.toSet()
                val row: @Composable (AppEntry) -> Unit = { app ->
                    AppRow(
                        app = app,
                        on = app.packageName in s.allowedApps,
                        summary = overrideSummary(s.appRules[app.packageName]),
                        custom = app.packageName in s.appRules,
                        onSwitch = { viewModel.setAppAllowed(app.packageName, it) },
                        onRules = { navigator.push(Route.AppRules(app.packageName)) },
                    )
                }
                appGroup("on", onTitle, on, row)
                appGroup("recent", recentTitle, recentShown, row)
                appGroup("all", allTitle, rest, row)
                if (shown.isEmpty()) item { Footnote(stringResource(R.string.alerts_picker_none), Modifier.padding(top = 16.dp)) }
            }
            item { Spacer(Modifier.windowInsetsPadding(WindowInsets.navigationBars)) }
        }
    }
}

/** A titled group with one lazy item per row, so long app lists stay cheap. */
private fun LazyListScope.appGroup(key: String, title: String, apps: List<AppEntry>, row: @Composable (AppEntry) -> Unit) {
    if (apps.isEmpty()) return
    item(key = "$key-title") { SectionTitle(title, Modifier.padding(top = 16.dp, bottom = 8.dp)) }
    itemsIndexed(apps, key = { _, app -> "$key-${app.packageName}" }) { i, app ->
        val top = if (i == 0) 28.dp else 0.dp
        val bottom = if (i == apps.lastIndex) 28.dp else 0.dp
        Column(Modifier.fillMaxWidth().clip(corners(top, top, bottom, bottom)).background(Omb.colors.surfaceContainer)) {
            if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(Omb.colors.surface))
            row(app)
        }
    }
}

/** While off, the whole row is the switch; once on, the row opens the rules and only the switch switches. */
@Composable
private fun AppRow(app: AppEntry, on: Boolean, summary: String, custom: Boolean, onSwitch: (Boolean) -> Unit, onRules: () -> Unit) {
    val c = Omb.colors
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .then(
                if (on) {
                    Modifier.clickable(role = Role.Button, onClickLabel = stringResource(R.string.alerts_picker_rules, app.label), onClick = onRules)
                } else {
                    Modifier.toggleable(value = false, role = Role.Switch, onValueChange = onSwitch)
                },
            )
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        AppIcon(app.packageName, 36.dp, CircleShape)
        Column(Modifier.weight(1f)) {
            Text(app.label, style = Omb.text.rowTitle, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (on) Text(summary, style = Omb.text.rowSub, color = if (custom) c.primary else c.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        // Only shows that there's more behind the row: the row itself is the button.
        if (on) Icon(painterResource(R.drawable.ic_settings), null, Modifier.size(22.dp), tint = c.textSecondary)
        val description = stringResource(R.string.alerts_apps_switch, app.label)
        if (on) OmbSwitch(true, onSwitch, modifier = Modifier.semantics { contentDescription = description }) else OmbSwitch(false, null)
    }
}
