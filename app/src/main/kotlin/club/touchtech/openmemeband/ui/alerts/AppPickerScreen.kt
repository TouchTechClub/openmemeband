package club.touchtech.openmemeband.ui.alerts

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.corners
import club.touchtech.openmemeband.ui.components.rememberHoistedTextFieldState
import club.touchtech.openmemeband.ui.features.AppEntry
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb

/** Pick which apps' notifications go to the band. Selected apps come first, then recently-notifying apps. */
@Composable
fun AppPickerScreen() {
    val viewModel: FeaturesViewModel = viewModel()
    val s by viewModel.settings.collectAsStateWithLifecycle()
    val apps by viewModel.apps.collectAsStateWithLifecycle()
    val recent by viewModel.recentApps.collectAsStateWithLifecycle()
    val navigator = nav
    var filter by rememberSaveable { mutableStateOf("") }
    val c = Omb.colors
    LaunchedEffect(Unit) { viewModel.loadApps() }
    val selectedTitle = stringResource(R.string.alerts_picker_selected)
    val recentTitle = stringResource(R.string.alerts_picker_recent)
    val allTitle = stringResource(R.string.alerts_picker_all)

    Column(Modifier.screenSurface(c.surface).imePadding()) {
        AlertsTopBar(
            title = stringResource(R.string.alerts_picker_title),
            subtitle = stringResource(R.string.alerts_picker_chosen, s.allowedApps.size),
            onBack = { navigator.back() },
            navIcon = R.drawable.ic_close,
            navLabel = stringResource(R.string.alerts_picker_close),
            titleSize = 20,
        ) {
            PillButton(stringResource(R.string.alerts_picker_done), { navigator.back() }, Modifier.heightIn(min = 40.dp))
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp),
        ) {
            item { SearchField(filter, { filter = it }) }
            val list = apps
            if (list == null) {
                item {
                    Box(Modifier.fillMaxWidth().padding(top = 32.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = c.primary)
                    }
                }
            } else {
                val shown = list.filter { filter.isBlank() || it.label.contains(filter, ignoreCase = true) || it.packageName.contains(filter, ignoreCase = true) }
                val selectedShown = shown.filter { it.packageName in s.allowedApps }
                val selectedSet = selectedShown.mapTo(mutableSetOf()) { it.packageName }
                val byPackage = shown.associateBy { it.packageName }
                val recentShown = recent.mapNotNull { pkg -> byPackage[pkg]?.takeIf { pkg !in selectedSet } }
                val recentSet = recentShown.mapTo(mutableSetOf()) { it.packageName }
                val rest = shown.filter { it.packageName !in selectedSet && it.packageName !in recentSet }
                val toggle = { app: AppEntry -> viewModel.setAppAllowed(app.packageName, app.packageName !in s.allowedApps) }
                val rules = { app: AppEntry -> navigator.push(Route.AppRules(app.packageName)) }
                if (selectedShown.isNotEmpty()) {
                    pickGroup("selected", selectedTitle, selectedShown, s.allowedApps, toggle, rules)
                }
                if (recentShown.isNotEmpty()) {
                    pickGroup("recent", recentTitle, recentShown, s.allowedApps, toggle, rules)
                }
                if (rest.isNotEmpty()) {
                    pickGroup("all", allTitle, rest, s.allowedApps, toggle, rules)
                }
                if (shown.isEmpty()) item { Footnote(stringResource(R.string.alerts_picker_none), Modifier.padding(top = 16.dp)) }
            }
            item { Spacer(Modifier.windowInsetsPadding(WindowInsets.navigationBars)) }
        }
    }
}

/** The designs' 56 dp pill search field on the container colour; [clearable] adds an X while there's text. */
@Composable
internal fun SearchField(
    value: String,
    onChange: (String) -> Unit,
    placeholder: String = stringResource(R.string.alerts_picker_search),
    onSearch: (() -> Unit)? = null,
    label: String? = null,
    clearable: Boolean = false,
) {
    val c = Omb.colors
    Row(
        Modifier.fillMaxWidth().height(56.dp).clip(CircleShape).background(c.surfaceContainer).padding(start = 16.dp, end = if (clearable) 6.dp else 16.dp),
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
            modifier = Modifier.weight(1f).semantics { if (label != null) contentDescription = label },
            decorator = { inner ->
                Box {
                    if (state.text.isEmpty()) Text(placeholder, style = style, color = c.textSecondary)
                    inner()
                }
            },
        )
        if (clearable && value.isNotEmpty()) {
            val clear = stringResource(R.string.band_clear)
            Box(
                Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button) { onChange("") }.semantics { contentDescription = clear },
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(R.drawable.ic_close), null, Modifier.size(22.dp), tint = c.text)
            }
        }
    }
}

/** A titled group of pick rows, one lazy item per row so long app lists stay cheap. */
private fun LazyListScope.pickGroup(
    key: String,
    title: String,
    apps: List<AppEntry>,
    allowed: Set<String>,
    onToggle: (AppEntry) -> Unit,
    onRules: (AppEntry) -> Unit,
) {
    item(key = "$key-title") { SectionTitle(title, Modifier.padding(top = 16.dp, bottom = 8.dp)) }
    itemsIndexed(apps, key = { _, app -> "$key-${app.packageName}" }) { i, app ->
        val first = i == 0
        val last = i == apps.lastIndex
        val r = 28.dp
        val shape = corners(if (first) r else 0.dp, if (first) r else 0.dp, if (last) r else 0.dp, if (last) r else 0.dp)
        Column(Modifier.fillMaxWidth().clip(shape).background(Omb.colors.surfaceContainer)) {
            if (!first) Box(Modifier.fillMaxWidth().height(1.dp).background(Omb.colors.surface))
            PickRow(app, checked = app.packageName in allowed, onToggle = { onToggle(app) }, onRules = { onRules(app) })
        }
    }
}

@Composable
private fun PickRow(app: AppEntry, checked: Boolean, onToggle: () -> Unit, onRules: () -> Unit) {
    val c = Omb.colors
    Row(
        Modifier
            .fillMaxWidth()
            .height(60.dp)
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = { onToggle() })
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        AppIcon(app.packageName, 36.dp, RoundedCornerShape(12.dp))
        Text(app.label, style = Omb.text.rowTitle, color = c.text, maxLines = 1, modifier = Modifier.weight(1f))
        if (checked) {
            Box(
                Modifier.size(36.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onRules),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(R.drawable.ic_tune), stringResource(R.string.alerts_picker_rules, app.label), Modifier.size(20.dp), tint = c.textSecondary)
            }
        }
        if (checked) {
            Box(Modifier.size(24.dp).clip(RoundedCornerShape(7.dp)).background(c.primary), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_check), null, Modifier.size(18.dp), tint = c.onPrimary)
            }
        } else {
            Box(Modifier.size(24.dp).border(2.dp, c.textSecondary, RoundedCornerShape(7.dp)))
        }
    }
}
