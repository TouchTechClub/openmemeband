package club.touchtech.openmemeband.ui.alerts

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.ChannelCatalog
import club.touchtech.openmemeband.features.ChannelInfo
import club.touchtech.openmemeband.protocol.rules.FilterMode
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.corners
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb

/** Pick which Android notification channels of one app are muted or allowed. */
@Composable
fun AppChannelsScreen(packageName: String) {
    val viewModel: FeaturesViewModel = viewModel()
    val s by viewModel.settings.collectAsStateWithLifecycle()
    val navigator = nav
    val context = LocalContext.current
    val label = remember(packageName) { context.appLabel(packageName) }
    val rule = s.ruleFor(packageName)
    val resume = rememberResumeTick()
    val c = Omb.colors

    val catalog by produceState<ChannelCatalog?>(null, packageName, resume) {
        value = viewModel.loadChannels(packageName)
    }
    var mode by rememberSaveable(packageName) {
        mutableStateOf(if (rule.channelIds.isNotEmpty()) rule.channelMode else FilterMode.EXCLUDE)
    }
    var query by rememberSaveable(packageName) { mutableStateOf("") }

    fun setMode(next: FilterMode) {
        mode = next
        if (rule.channelIds.isNotEmpty()) {
            viewModel.editRule(packageName) { it.copy(channelMode = next) }
        }
    }

    fun toggleChannel(id: String) {
        viewModel.editRule(packageName) { current ->
            val next = if (id in current.channelIds) current.channelIds - id else current.channelIds + id
            current.copy(
                channelIds = next,
                channelMode = if (next.isEmpty()) FilterMode.EXCLUDE else mode,
            )
        }
    }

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
            item {
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(c.surfaceContainer).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SegmentedPill(
                        options = listOf(
                            FilterMode.EXCLUDE to stringResource(R.string.alerts_channels_mute),
                            FilterMode.INCLUDE to stringResource(R.string.alerts_channels_only),
                        ),
                        selected = mode,
                        onSelect = ::setMode,
                    )
                    Text(
                        stringResource(if (mode == FilterMode.INCLUDE) R.string.alerts_channels_only_hint else R.string.alerts_channels_mute_hint),
                        style = Omb.text.rowSub,
                        color = c.textSecondary,
                    )
                }
            }

            val loaded = catalog
            if (loaded == null) {
                item {
                    Box(Modifier.fillMaxWidth().padding(top = 24.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = c.primary)
                    }
                }
            } else {
                if (loaded.needsCompanion) {
                    item {
                        Box(Modifier.padding(top = 16.dp)) {
                            RowGroup {
                                row {
                                    HintRow(
                                        stringResource(R.string.alerts_channels_companion_hint),
                                        stringResource(R.string.alerts_channels_open_connection),
                                    ) { navigator.push(Route.SettingsSub(SettingsPage.CONNECTION)) }
                                }
                            }
                        }
                    }
                }

                val knownIds = loaded.channels.mapTo(mutableSetOf()) { it.id }
                val missing = rule.channelIds.filter { it !in knownIds }.sorted()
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
                    needle.isEmpty() || ch.name.contains(needle, ignoreCase = true) || ch.id.contains(needle, ignoreCase = true)
                }
                val shownMissing = missing.filter { id ->
                    needle.isEmpty() || id.contains(needle, ignoreCase = true)
                }

                if (shownMissing.isNotEmpty()) {
                    channelGroup(
                        key = "missing",
                        title = { stringResource(R.string.alerts_channels_saved_missing) },
                        items = shownMissing.map { ChannelInfo(id = it, name = it) },
                        selected = rule.channelIds,
                        showStatus = false,
                        onToggle = ::toggleChannel,
                    )
                }

                if (shownChannels.isNotEmpty()) {
                    channelGroup(
                        key = "channels",
                        title = null,
                        items = shownChannels,
                        selected = rule.channelIds,
                        showStatus = true,
                        onToggle = ::toggleChannel,
                    )
                }

                if (totalCount == 0) {
                    item { Footnote(stringResource(R.string.alerts_channels_empty), Modifier.padding(top = 16.dp)) }
                } else if (shownChannels.isEmpty() && shownMissing.isEmpty()) {
                    item { Footnote(stringResource(R.string.alerts_channels_none), Modifier.padding(top = 16.dp)) }
                }

                if (rule.channelIds.isNotEmpty()) {
                    item {
                        Box(Modifier.padding(top = 16.dp)) {
                            PillButton(
                                stringResource(R.string.alerts_channels_clear),
                                onClick = {
                                    mode = FilterMode.EXCLUDE
                                    viewModel.editRule(packageName) { it.copy(channelIds = emptySet(), channelMode = FilterMode.EXCLUDE) }
                                },
                                modifier = Modifier.heightIn(min = 44.dp),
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
    selected: Set<String>,
    showStatus: Boolean,
    onToggle: (String) -> Unit,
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
            ChannelRow(ch, checked = ch.id in selected, showStatus = showStatus, onToggle = { onToggle(ch.id) })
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
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = { onToggle() })
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(ch.name, style = Omb.text.rowTitle, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (status != null) {
                Text(status, style = Omb.text.rowSub, color = c.textSecondary, maxLines = 1)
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

private const val SEARCH_THRESHOLD = 8
