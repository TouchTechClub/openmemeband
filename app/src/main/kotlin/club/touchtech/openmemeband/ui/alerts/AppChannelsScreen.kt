package club.touchtech.openmemeband.ui.alerts

import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.ChannelCatalog
import club.touchtech.openmemeband.features.ChannelInfo
import club.touchtech.openmemeband.protocol.rules.ChannelFilter
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.OmbLoader
import club.touchtech.openmemeband.ui.components.OmbSwitch
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.SwitchListRow
import club.touchtech.openmemeband.ui.components.corners
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb

/** A switch for each of one app's Android notification channels: on means it reaches the band. */
@Composable
fun AppChannelsScreen(packageName: String) {
    val viewModel: FeaturesViewModel = viewModel()
    val s by viewModel.settings.collectAsStateWithLifecycle()
    val navigator = nav
    val label = rememberAppLabel(packageName)
    val resume = rememberResumeTick()
    val c = Omb.colors

    val catalog by produceState<ChannelCatalog?>(null, packageName, resume) {
        value = viewModel.loadChannels(packageName)
    }
    var query by rememberSaveable(packageName) { mutableStateOf("") }
    val channels = s.ruleFor(packageName).channels

    /** Silent channels are off while those are skipped, unless they're turned on here. */
    fun skipped(ch: ChannelInfo) = s.skipSilentNotifications && ch.isSilentOnPhone

    fun edit(change: (ChannelFilter) -> ChannelFilter) = viewModel.editApp(packageName) { it.copy(channels = change(it.channels)) }

    Column(Modifier.screenSurface(c.surface).imePadding()) {
        AlertsTopBar(
            title = stringResource(R.string.alerts_channels_title),
            subtitle = label,
            onBack = { navigator.back() },
            icon = { AppIcon(packageName, 32.dp, RoundedCornerShape(10.dp)) },
        )
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp),
        ) {
            item { Footnote(stringResource(R.string.alerts_channels_intro)) }

            val loaded = catalog
            if (loaded == null) {
                item {
                    Box(Modifier.fillMaxWidth().padding(top = 24.dp), contentAlignment = Alignment.Center) {
                        OmbLoader(color = c.primary)
                    }
                }
            } else {
                if (loaded.needsCompanion) {
                    item {
                        Box(Modifier.padding(top = 16.dp)) {
                            RowGroup {
                                row {
                                    HintRow(
                                        stringResource(R.string.alerts_channels_companion_hint, stringResource(R.string.companion_title)),
                                        stringResource(R.string.settings_connection_hub_title),
                                    ) { navigator.push(Route.SettingsSub(SettingsPage.CONNECTION)) }
                                }
                            }
                        }
                    }
                }

                val knownIds = loaded.channels.mapTo(mutableSetOf()) { it.id }
                val missing = channels.ids.filter { it !in knownIds }.sorted()
                val totalCount = loaded.channels.size + missing.size

                if (totalCount > SEARCH_THRESHOLD) {
                    item {
                        Box(Modifier.padding(top = 16.dp)) {
                            SearchField(query, { query = it }, stringResource(R.string.alerts_channels_search))
                        }
                    }
                }

                val needle = query.trim()
                val shownChannels = loaded.channels.filter { ch ->
                    needle.isEmpty() || ch.label.contains(needle, ignoreCase = true) || ch.id.contains(needle, ignoreCase = true)
                }
                val shownMissing = missing.filter { id ->
                    needle.isEmpty() || id.contains(needle, ignoreCase = true)
                }

                if (shownMissing.isNotEmpty()) {
                    channelGroup(
                        key = "missing",
                        title = { stringResource(R.string.alerts_channels_saved_missing) },
                        items = shownMissing.map { ChannelInfo(id = it, name = it) },
                        isOn = { channels.isOn(it.id) },
                        showStatus = false,
                        onToggle = { ch -> edit { it.toggled(ch.id) } },
                    )
                }

                if (shownChannels.isNotEmpty()) {
                    channelGroup(
                        key = "channels",
                        title = null,
                        items = shownChannels,
                        isOn = { channels.isOn(it.id, skipped(it)) },
                        showStatus = true,
                        onToggle = { ch -> edit { it.toggled(ch.id, skipped(ch)) } },
                    )
                }

                if (totalCount == 0) {
                    item { Footnote(stringResource(R.string.alerts_channels_empty), Modifier.padding(top = 16.dp)) }
                } else if (shownChannels.isEmpty() && shownMissing.isEmpty()) {
                    item { Footnote(stringResource(R.string.alerts_channels_none), Modifier.padding(top = 16.dp)) }
                }

                if (totalCount > 0 && needle.isEmpty()) {
                    item {
                        Box(Modifier.padding(top = 16.dp)) {
                            RowGroup {
                                row {
                                    SwitchListRow(
                                        stringResource(R.string.alerts_channels_new),
                                        stringResource(R.string.alerts_channels_new_sub, label),
                                        checked = channels.newOn,
                                        icon = R.drawable.ic_add,
                                    ) { on -> edit { it.withNew(on, knownIds) } }
                                }
                            }
                        }
                    }
                }

                val allOn = channels.newOn && missing.all { channels.isOn(it) } && loaded.channels.all { channels.isOn(it.id, skipped(it)) }
                if (!allOn) {
                    item {
                        Box(Modifier.padding(top = 16.dp)) {
                            PillButton(
                                stringResource(R.string.alerts_channels_clear),
                                onClick = {
                                    val silent = loaded.channels.filter(::skipped).mapTo(mutableSetOf()) { it.id }
                                    edit { it.allOn(silent) }
                                },
                                modifier = Modifier.heightIn(min = 48.dp),
                                style = PillStyle.TEXT,
                                content = c.onRoseContainer,
                            )
                        }
                    }
                }
            }

            item { Spacer(Modifier.windowInsetsPadding(WindowInsets.navigationBars)) }
        }
    }
}

private fun LazyListScope.channelGroup(
    key: String,
    title: (@Composable () -> String)?,
    items: List<ChannelInfo>,
    isOn: (ChannelInfo) -> Boolean,
    showStatus: Boolean,
    onToggle: (ChannelInfo) -> Unit,
) {
    if (title != null) {
        item(key = "$key-title") { SectionTitle(title(), Modifier.padding(top = 16.dp, bottom = 8.dp)) }
    } else {
        item(key = "$key-spacer") { Spacer(Modifier.height(16.dp)) }
    }
    itemsIndexed(items, key = { _, ch -> "$key-${ch.id}" }) { i, ch ->
        val first = i == 0
        val last = i == items.lastIndex
        val r = 28.dp
        val shape = corners(if (first) r else 0.dp, if (first) r else 0.dp, if (last) r else 0.dp, if (last) r else 0.dp)
        Column(Modifier.fillMaxWidth().clip(shape).background(Omb.colors.surfaceContainer)) {
            if (!first) Box(Modifier.fillMaxWidth().height(1.dp).background(Omb.colors.surface))
            ChannelRow(ch, checked = isOn(ch), showStatus = showStatus, onToggle = { onToggle(ch) })
        }
    }
}

@Composable
private fun ChannelRow(ch: ChannelInfo, checked: Boolean, showStatus: Boolean, onToggle: () -> Unit) {
    val c = Omb.colors
    val status = when {
        !showStatus -> null
        ch.isMutedOnPhone -> stringResource(R.string.alerts_channels_muted_phone)
        ch.isSilentOnPhone -> stringResource(R.string.alerts_channels_silent)
        else -> null
    }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .toggleable(value = checked, role = Role.Switch, onValueChange = { onToggle() })
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(ch.label, style = Omb.text.rowTitle, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (status != null) {
                Text(status, style = Omb.text.rowSub, color = c.textSecondary, maxLines = 1)
            }
        }
        OmbSwitch(checked, null)
    }
}

private const val SEARCH_THRESHOLD = 8
