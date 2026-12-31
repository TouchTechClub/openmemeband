package club.touchtech.openmemeband.ui.alerts

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.rules.AppOverride
import club.touchtech.openmemeband.protocol.rules.AppRule
import club.touchtech.openmemeband.protocol.rules.ChannelFilter
import club.touchtech.openmemeband.protocol.rules.ChatTypeFilter
import club.touchtech.openmemeband.protocol.rules.DisplayMode
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SwitchListRow
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb

/** The parts of a rule that open a sheet. */
private enum class RulePart { CHATS, WORDS, DISPLAY, BUZZING }

/**
 * One app's rules, or with a null [packageName] the rule all apps share. Each row shows the setting
 * in force and opens a sheet to change it; what an app hasn't set itself follows all apps.
 */
@Composable
fun AppRulesScreen(packageName: String?) {
    val viewModel: FeaturesViewModel = viewModel()
    val s by viewModel.settings.collectAsStateWithLifecycle()
    val navigator = nav
    val c = Omb.colors
    val shared = packageName == null
    val label = packageName?.let { rememberAppLabel(it) } ?: stringResource(R.string.alerts_rules_shared_title)
    val own = packageName?.let { s.appRules[it] } ?: AppOverride()
    val rule = if (packageName == null) s.sharedRule else s.ruleFor(packageName)
    val postsChats = remember(packageName) { packageName == null || viewModel.postsChats(packageName) }
    val chats = postsChats || own.chatType != null
    val changed = if (shared) rule != AppRule() else !own.isEmpty
    var open by rememberSaveable { mutableStateOf<RulePart?>(null) }

    /** Sets one part, for the app or for all of them; null goes back to following all apps. */
    fun <T : Any> setPart(value: T?, forApp: AppOverride.(T?) -> AppOverride, forAll: AppRule.(T) -> AppRule) {
        if (packageName != null) {
            viewModel.editApp(packageName) { it.forApp(value) }
        } else if (value != null) {
            viewModel.editShared { it.forAll(value) }
        }
    }

    Column(Modifier.screenSurface(c.surface)) {
        AlertsTopBar(
            title = label,
            subtitle = stringResource(if (shared) R.string.alerts_rules_shared_sub else R.string.alerts_rules_app_sub),
            onBack = { navigator.back() },
            icon = {
                if (packageName != null) {
                    AppIcon(packageName, 36.dp, CircleShape)
                } else {
                    IconTile(R.drawable.ic_tune, size = 36.dp, container = c.sunContainer, content = c.onSunContainer)
                }
            },
        )
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (packageName != null && packageName !in s.allowedApps) {
                item {
                    RowGroup {
                        row {
                            HintRow(stringResource(R.string.alerts_rules_app_off, label), stringResource(R.string.alerts_rules_app_turn_on)) {
                                viewModel.setAppAllowed(packageName, true)
                            }
                        }
                    }
                }
            }
            item {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(32.dp)).background(c.primaryContainer).padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    BandPreview(rule, packageName, if (shared) stringResource(R.string.alerts_preview_app) else label, chats)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(displayLabel(rule.displayMode), style = Omb.text.cardTitle.copy(fontSize = 17.sp, lineHeight = 22.sp), color = c.onPrimaryContainer)
                        Text(buzzingLabel(rule.buzzing), style = Omb.text.rowSub, color = c.onPrimaryContainer)
                        if (rule.chatType != ChatTypeFilter.ALL) Text(chatsLabel(rule.chatType), style = Omb.text.rowSub, color = c.onPrimaryContainer)
                        if (!rule.words.isEmpty) Text(wordsLabel(rule.words), style = Omb.text.rowSub, color = c.onPrimaryContainer)
                    }
                }
            }
            item {
                SectionBlock(stringResource(R.string.alerts_rules_through_section)) {
                    if (chats) {
                        row {
                            PartRow(R.string.alerts_rules_chat_type, chatsLabel(rule.chatType), shared, own.chatType != null, R.drawable.ic_sms, c.mintContainer, c.onMintContainer) {
                                open = RulePart.CHATS
                            }
                        }
                    }
                    if (packageName != null) {
                        row {
                            ValueRow(
                                R.string.alerts_rules_channels,
                                channelsLabel(rule.channels, s.skipSilentNotifications),
                                rule.channels != ChannelFilter(),
                                R.drawable.ic_notifications,
                            ) {
                                navigator.push(Route.AppChannels(packageName))
                            }
                        }
                    }
                    row {
                        PartRow(R.string.alerts_rules_words, wordsLabel(rule.words), shared, own.words != null, R.drawable.ic_search) { open = RulePart.WORDS }
                    }
                }
            }
            item {
                SectionBlock(stringResource(R.string.alerts_rules_wrist_section)) {
                    row {
                        PartRow(R.string.alerts_rules_display, displayLabel(rule.displayMode), shared, own.displayMode != null, R.drawable.ic_visibility) {
                            open = RulePart.DISPLAY
                        }
                    }
                    row {
                        PartRow(R.string.alerts_rules_buzzing, buzzingLabel(rule.buzzing), shared, own.buzzing != null, R.drawable.ic_vibration, c.sunContainer, c.onSunContainer) {
                            open = RulePart.BUZZING
                        }
                    }
                    if (packageName != null) {
                        row {
                            SwitchListRow(
                                stringResource(R.string.alerts_let_through),
                                stringResource(R.string.alerts_rules_priority_sub),
                                checked = rule.priority,
                                icon = R.drawable.ic_bedtime,
                                iconContainer = c.roseContainer,
                                iconContent = c.onRoseContainer,
                            ) { on -> viewModel.editApp(packageName) { it.copy(priority = on) } }
                        }
                    }
                }
            }
            if (changed) {
                item {
                    PillButton(
                        stringResource(if (shared) R.string.alerts_rules_clear else R.string.alerts_rules_follow_all),
                        onClick = {
                            if (packageName == null) viewModel.editShared { AppRule() } else viewModel.editApp(packageName) { AppOverride() }
                        },
                        modifier = Modifier.heightIn(min = 48.dp),
                        style = PillStyle.TEXT,
                        content = c.onRoseContainer,
                    )
                }
            }
            item { Spacer(Modifier.windowInsetsPadding(WindowInsets.navigationBars)) }
        }
    }

    val close = { open = null }
    val follow = stringResource(R.string.alerts_rules_same)
    when (open) {
        null -> Unit
        RulePart.CHATS -> {
            val change = { v: ChatTypeFilter? -> setPart(v, { copy(chatType = it) }, { copy(chatType = it) }) }
            ChoiceSheet(
                title = stringResource(R.string.alerts_rules_chat_type),
                // Groups only would block every other app if it were the rule for all of them.
                options = if (shared) listOf(ChatTypeFilter.ALL, ChatTypeFilter.DIRECT_ONLY) else ChatTypeFilter.entries,
                selected = rule.chatType,
                label = { chatsLabel(it) },
                sub = {
                    when (it) {
                        ChatTypeFilter.ALL -> null
                        ChatTypeFilter.DIRECT_ONLY -> stringResource(R.string.alerts_rules_chat_direct_sub)
                        ChatTypeFilter.GROUPS_ONLY -> stringResource(R.string.alerts_rules_chat_groups_sub)
                    }
                },
                reset = follow.takeIf { own.chatType != null },
                onSelect = { change(it) },
                onReset = { change(null) },
                onDone = close,
                note = stringResource(R.string.alerts_rules_chat_note),
            )
        }
        RulePart.DISPLAY -> {
            val change = { v: DisplayMode? -> setPart(v, { copy(displayMode = it) }, { copy(displayMode = it) }) }
            ChoiceSheet(
                title = stringResource(R.string.alerts_rules_display),
                options = DisplayMode.entries,
                selected = rule.displayMode,
                label = { displayLabel(it) },
                sub = {
                    stringResource(
                        when (it) {
                            DisplayMode.FULL -> R.string.alerts_rules_display_full_sub
                            DisplayMode.TITLE_ONLY -> R.string.alerts_rules_display_title_sub
                            DisplayMode.APP_ONLY -> R.string.alerts_rules_display_app_sub
                        },
                    )
                },
                reset = follow.takeIf { own.displayMode != null },
                onSelect = { change(it) },
                onReset = { change(null) },
                onDone = close,
            )
        }
        RulePart.BUZZING -> BuzzingSheet(
            buzzing = rule.buzzing,
            reset = follow.takeIf { own.buzzing != null },
            onChange = { edit ->
                if (packageName == null) {
                    viewModel.editShared { it.copy(buzzing = edit(it.buzzing)) }
                } else {
                    viewModel.editApp(packageName) { it.copy(buzzing = edit(it.buzzing ?: s.sharedRule.buzzing)) }
                }
            },
            onReset = { if (packageName != null) viewModel.editApp(packageName) { it.copy(buzzing = null) } },
            onDone = close,
        )
        RulePart.WORDS -> WordsSheet(
            words = rule.words,
            reset = follow.takeIf { own.words != null },
            onChange = { edit ->
                if (packageName == null) {
                    viewModel.editShared { it.copy(words = edit(it.words).normalized()) }
                } else {
                    viewModel.editApp(packageName) { it.copy(words = edit(it.words ?: s.sharedRule.words).normalized()) }
                }
            },
            onReset = { if (packageName != null) viewModel.editApp(packageName) { it.copy(words = null) } },
            onDone = close,
        )
    }
}

/** A part that can follow all apps: the subtitle says so, or stands out when it's the app's [own]. */
@Composable
private fun PartRow(
    title: Int,
    value: String,
    shared: Boolean,
    own: Boolean,
    icon: Int,
    container: Color = Omb.colors.primaryContainer,
    content: Color = Omb.colors.onPrimaryContainer,
    onClick: () -> Unit,
) = ValueRow(title, if (shared || own) value else stringResource(R.string.alerts_rules_from_all, value), own, icon, container, content, onClick)

/** A row whose subtitle is its value, in the accent colour when [accent]. */
@Composable
private fun ValueRow(
    title: Int,
    value: String,
    accent: Boolean,
    icon: Int,
    container: Color = Omb.colors.primaryContainer,
    content: Color = Omb.colors.onPrimaryContainer,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 68.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        IconTile(icon, container = container, content = content)
        Column(Modifier.weight(1f)) {
            Text(stringResource(title), style = Omb.text.rowTitle, color = Omb.colors.text)
            Text(value, style = Omb.text.rowSub, color = if (accent) Omb.colors.primary else Omb.colors.textSecondary)
        }
        Chevron()
    }
}
