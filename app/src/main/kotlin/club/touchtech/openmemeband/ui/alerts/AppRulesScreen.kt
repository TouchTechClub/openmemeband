package club.touchtech.openmemeband.ui.alerts

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.rules.AppRule
import club.touchtech.openmemeband.protocol.rules.ChatTypeFilter
import club.touchtech.openmemeband.protocol.rules.DisplayMode
import club.touchtech.openmemeband.protocol.rules.FilterMode
import club.touchtech.openmemeband.protocol.rules.MatchScope
import club.touchtech.openmemeband.protocol.rules.NotificationRules
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SwitchListRow
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb

/** Changes one app's rule from the latest saved state; entries matching the default ruleset are dropped. */
internal fun FeaturesViewModel.editRule(packageName: String, change: (AppRule) -> AppRule) = update { s ->
    val r = change(s.ruleFor(packageName)).normalized()
    s.copy(appRules = if (r == s.defaultAppRule.normalized()) s.appRules - packageName else s.appRules + (packageName to r))
}

/** Changes the default ruleset shared by every app without a custom override. */
internal fun FeaturesViewModel.editDefaultRule(change: (AppRule) -> AppRule) = update { s ->
    val next = change(s.defaultAppRule).normalized()
    s.copy(
        defaultAppRule = next,
        appRules = s.appRules.filterValues { it.normalized() != next },
    )
}

/** "Direct messages only · 2 channels muted · title only", or "No rules". */
@Composable
internal fun ruleSummary(r: AppRule): String {
    if (r.isDefault) return stringResource(R.string.nr_no_rules)
    val parts = buildList {
        if (r.channelIds.isNotEmpty()) {
            val res = if (r.channelMode == FilterMode.INCLUDE) R.plurals.alerts_rules_channels_only else R.plurals.alerts_rules_channels_muted
            add(pluralStringResource(res, r.channelIds.size, r.channelIds.size).lowercase())
        }
        when (r.chatType) {
            ChatTypeFilter.DIRECT_ONLY -> add(stringResource(R.string.alerts_rules_s_chat_direct))
            ChatTypeFilter.GROUPS_ONLY -> add(stringResource(R.string.alerts_rules_s_chat_groups))
            ChatTypeFilter.ALL -> Unit
        }
        if (r.priority) add(stringResource(R.string.alerts_rules_s_priority))
        if (r.onlyIf.isNotEmpty()) {
            val res = when (r.onlyIfScope) {
                MatchScope.ANY -> R.string.alerts_rules_s_only
                MatchScope.TITLE -> R.string.alerts_rules_s_only_title
                MatchScope.BODY -> R.string.alerts_rules_s_only_body
            }
            add(stringResource(res, r.onlyIf.size))
        }
        if (r.neverIf.isNotEmpty()) {
            val res = when (r.neverIfScope) {
                MatchScope.ANY -> R.string.alerts_rules_s_never
                MatchScope.TITLE -> R.string.alerts_rules_s_never_title
                MatchScope.BODY -> R.string.alerts_rules_s_never_body
            }
            add(stringResource(res, r.neverIf.size))
        }
        when (r.displayMode) {
            DisplayMode.TITLE_ONLY -> add(stringResource(R.string.alerts_rules_s_title_only))
            DisplayMode.APP_ONLY -> add(stringResource(R.string.alerts_rules_s_app_only))
            DisplayMode.FULL -> Unit
        }
        if (r.cooldownSeconds > 0) add(stringResource(R.string.alerts_rules_s_cooldown, durationLabel(r.cooldownSeconds)))
        if (r.repeatTimes > 0) add(stringResource(R.string.alerts_rules_s_repeat, r.repeatTimes, r.repeatEveryMinutes))
    }
    return parts.joinToString(" · ").replaceFirstChar { it.uppercase() }
}

@Composable
private fun channelsSummary(rule: AppRule): String = when {
    rule.channelIds.isEmpty() -> stringResource(R.string.alerts_rules_channels_all)
    rule.channelMode == FilterMode.INCLUDE -> pluralStringResource(R.plurals.alerts_rules_channels_only, rule.channelIds.size, rule.channelIds.size)
    else -> pluralStringResource(R.plurals.alerts_rules_channels_muted, rule.channelIds.size, rule.channelIds.size)
}

@Composable
private fun durationLabel(seconds: Int): String =
    if (seconds < 60) stringResource(R.string.alerts_rules_seconds, seconds) else stringResource(R.string.alerts_rules_minutes, seconds / 60)

private val COOLDOWNS = listOf(0, 60, 300, 900)
private val EVERY_MINUTES = listOf(1, 2, 3, 5, 10, 15, 20, 30, 60)
private const val MAX_REPEATS = 10
private const val DEFAULT_EVERY = 5

/**
 * Notification rules editor. When [packageName] is null, edits the default ruleset for all apps;
 * otherwise edits that app's override.
 */
@Composable
fun AppRulesScreen(packageName: String?) {
    val viewModel: FeaturesViewModel = viewModel()
    val s by viewModel.settings.collectAsStateWithLifecycle()
    val navigator = nav
    val context = LocalContext.current
    val isDefaultEditor = packageName == null
    val label = remember(packageName) { packageName?.let { context.appLabel(it) } }
    val rule = if (packageName == null) s.defaultAppRule else s.ruleFor(packageName)
    val hasOverride = packageName != null && s.hasCustomRule(packageName)
    val c = Omb.colors
    var resetTick by rememberSaveable(packageName) { mutableIntStateOf(0) }

    fun edit(change: (AppRule) -> AppRule) {
        if (packageName == null) viewModel.editDefaultRule(change) else viewModel.editRule(packageName, change)
    }

    val summaryText = when {
        isDefaultEditor && rule.isDefault -> stringResource(R.string.alerts_rules_default_none)
        isDefaultEditor -> ruleSummary(rule)
        !hasOverride && !s.defaultAppRule.isDefault -> stringResource(R.string.alerts_rules_using_default, ruleSummary(rule))
        rule.isDefault -> stringResource(R.string.alerts_rules_none)
        else -> ruleSummary(rule)
    }

    Column(Modifier.screenSurface(c.surface)) {
        AlertsTopBar(
            title = if (label == null) stringResource(R.string.alerts_rules_default_title) else stringResource(R.string.alerts_rules_title, label),
            onBack = { navigator.back() },
            icon = {
                if (packageName != null) {
                    AppIcon(packageName, 32.dp, RoundedCornerShape(10.dp))
                } else {
                    IconTile(R.drawable.ic_tune, size = 32.dp, container = c.sunContainer, content = c.onSunContainer)
                }
            },
        )
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(c.primary).padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        stringResource(R.string.alerts_rules_in_short).uppercase(),
                        style = Omb.text.meta.copy(fontWeight = Omb.text.eyebrow.fontWeight, letterSpacing = 1.2.sp),
                        color = c.onPrimary,
                    )
                    Text(
                        summaryText,
                        style = Omb.text.cardTitle.copy(fontSize = 17.sp, lineHeight = 23.sp),
                        color = c.onPrimary,
                    )
                }
            }
            item {
                RowGroup {
                    if (packageName != null) {
                        row {
                            NavRow(
                                title = stringResource(R.string.alerts_rules_channels),
                                subtitle = channelsSummary(rule),
                                icon = R.drawable.ic_notifications,
                            ) { navigator.push(Route.AppChannels(packageName)) }
                        }
                    }
                    row {
                        ChatTypeRow(rule.chatType) { next -> edit { it.copy(chatType = next) } }
                    }
                }
            }
            item {
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(c.surfaceContainer).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    WordsField(
                        label = stringResource(R.string.alerts_rules_only),
                        words = rule.onlyIf,
                        scope = rule.onlyIfScope,
                        resetTick = resetTick,
                        onScope = { scope -> edit { it.copy(onlyIfScope = scope) } },
                        onAdd = { add, scope -> edit { it.copy(onlyIf = (it.onlyIf + add).distinct(), onlyIfScope = scope) } },
                        onRemove = { w -> edit { it.copy(onlyIf = it.onlyIf - w) } },
                    )
                    WordsField(
                        label = stringResource(R.string.alerts_rules_never),
                        words = rule.neverIf,
                        scope = rule.neverIfScope,
                        resetTick = resetTick,
                        onScope = { scope -> edit { it.copy(neverIfScope = scope) } },
                        onAdd = { add, scope -> edit { it.copy(neverIf = (it.neverIf + add).distinct(), neverIfScope = scope) } },
                        onRemove = { w -> edit { it.copy(neverIf = it.neverIf - w) } },
                    )
                }
            }
            item {
                RowGroup {
                    row {
                        DisplayModeRow(rule.displayMode) { next -> edit { it.copy(displayMode = next) } }
                    }
                    row {
                        SwitchListRow(
                            stringResource(R.string.alerts_rules_priority),
                            stringResource(R.string.alerts_rules_priority_sub),
                            checked = rule.priority,
                        ) { on -> edit { it.copy(priority = on) } }
                    }
                }
            }
            item { BuzzCard(rule, ::edit) }
            if ((isDefaultEditor && !rule.isDefault) || hasOverride) {
                item {
                    val resetLabel = if (!isDefaultEditor && !s.defaultAppRule.isDefault) {
                        stringResource(R.string.alerts_rules_reset_default)
                    } else {
                        stringResource(R.string.alerts_rules_clear)
                    }
                    PillButton(
                        resetLabel,
                        onClick = {
                            resetTick++
                            if (packageName == null) {
                                viewModel.editDefaultRule { AppRule() }
                            } else {
                                viewModel.update { it.copy(appRules = it.appRules - packageName) }
                            }
                        },
                        modifier = Modifier.heightIn(min = 44.dp),
                        style = PillStyle.TEXT,
                        content = c.onRoseContainer,
                    )
                }
            }
            item { Spacer(Modifier.windowInsetsPadding(WindowInsets.navigationBars)) }
        }
    }
}

@Composable
private fun ChatTypeRow(selected: ChatTypeFilter, onSelect: (ChatTypeFilter) -> Unit) {
    val c = Omb.colors
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.alerts_rules_chat_type), style = Omb.text.chip, color = c.text)
        SegmentedPill(
            options = listOf(
                ChatTypeFilter.ALL to stringResource(R.string.alerts_rules_chat_all),
                ChatTypeFilter.DIRECT_ONLY to stringResource(R.string.alerts_rules_chat_direct),
                ChatTypeFilter.GROUPS_ONLY to stringResource(R.string.alerts_rules_chat_groups),
            ),
            selected = selected,
            onSelect = onSelect,
        )
        val note = when (selected) {
            ChatTypeFilter.DIRECT_ONLY -> stringResource(R.string.alerts_rules_chat_direct_sub)
            ChatTypeFilter.GROUPS_ONLY -> stringResource(R.string.alerts_rules_chat_groups_sub)
            ChatTypeFilter.ALL -> null
        }
        if (note != null) Text(note, style = Omb.text.rowSub, color = c.textSecondary)
    }
}

@Composable
private fun DisplayModeRow(selected: DisplayMode, onSelect: (DisplayMode) -> Unit) {
    val c = Omb.colors
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.alerts_rules_display), style = Omb.text.chip, color = c.text)
        SegmentedPill(
            options = listOf(
                DisplayMode.FULL to stringResource(R.string.alerts_rules_display_full),
                DisplayMode.TITLE_ONLY to stringResource(R.string.alerts_rules_display_title),
                DisplayMode.APP_ONLY to stringResource(R.string.alerts_rules_display_app),
            ),
            selected = selected,
            onSelect = onSelect,
        )
        val sub = when (selected) {
            DisplayMode.FULL -> stringResource(R.string.alerts_rules_display_full_sub)
            DisplayMode.TITLE_ONLY -> stringResource(R.string.alerts_rules_display_title_sub)
            DisplayMode.APP_ONLY -> stringResource(R.string.alerts_rules_display_app_sub)
        }
        Text(sub, style = Omb.text.rowSub, color = c.textSecondary)
    }
}

/** Pill-shaped single-select control shared across rule options. */
@Composable
internal fun <T> SegmentedPill(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    height: Dp = 44.dp,
) {
    val c = Omb.colors
    Row(Modifier.fillMaxWidth().height(height).clip(CircleShape).background(c.surface).padding(4.dp)) {
        options.forEach { (value, label) ->
            val on = value == selected
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(if (on) c.primary else c.surface)
                    .clickable(role = Role.RadioButton) { onSelect(value) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    style = if (on) Omb.text.chip else Omb.text.chip.copy(fontWeight = Omb.text.meta.fontWeight),
                    color = if (on) c.onPrimary else c.textSecondary,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun BuzzCard(rule: AppRule, edit: ((AppRule) -> AppRule) -> Unit) {
    val c = Omb.colors
    var everyIdle by rememberSaveable { mutableIntStateOf(if (rule.repeatEveryMinutes > 0) rule.repeatEveryMinutes else DEFAULT_EVERY) }
    val repeating = rule.repeatTimes > 0
    val every = if (repeating && rule.repeatEveryMinutes > 0) rule.repeatEveryMinutes else everyIdle
    fun stepEvery(up: Boolean) {
        val options = (EVERY_MINUTES + every).distinct().sorted()
        val i = options.indexOf(every)
        val next = options[(if (up) i + 1 else i - 1).coerceIn(0, options.lastIndex)]
        everyIdle = next
        if (repeating) edit { it.copy(repeatEveryMinutes = next) }
    }
    fun stepTimes(up: Boolean) {
        val next = (rule.repeatTimes + if (up) 1 else -1).coerceIn(0, MAX_REPEATS)
        edit { if (next == 0) it.copy(repeatTimes = 0, repeatEveryMinutes = 0) else it.copy(repeatTimes = next, repeatEveryMinutes = every) }
    }

    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(c.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.alerts_rules_cooldown), style = Omb.text.chip, color = c.text)
            val options = (COOLDOWNS + rule.cooldownSeconds).distinct().sorted()
            SegmentedPill(
                options = options.map { seconds ->
                    seconds to if (seconds == 0) stringResource(R.string.nr_off) else durationLabel(seconds)
                },
                selected = rule.cooldownSeconds,
                onSelect = { seconds -> edit { it.copy(cooldownSeconds = seconds) } },
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.alerts_rules_repeat), style = Omb.text.chip, color = c.text)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Stepper(
                    label = stringResource(R.string.alerts_rules_every),
                    value = stringResource(R.string.alerts_rules_minutes, every),
                    dimmed = !repeating,
                    onDown = { stepEvery(false) },
                    onUp = { stepEvery(true) },
                    modifier = Modifier.weight(1f),
                )
                Stepper(
                    label = stringResource(R.string.alerts_rules_up_to),
                    value = if (repeating) pluralStringResource(R.plurals.alerts_rules_times, rule.repeatTimes, rule.repeatTimes) else stringResource(R.string.nr_off),
                    dimmed = false,
                    onDown = { stepTimes(false) },
                    onUp = { stepTimes(true) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun Stepper(label: String, value: String, dimmed: Boolean, onDown: () -> Unit, onUp: () -> Unit, modifier: Modifier = Modifier) {
    val c = Omb.colors
    Row(
        modifier.height(56.dp).clip(RoundedCornerShape(18.dp)).background(c.surface).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StepButton(R.drawable.ic_remove, stringResource(R.string.alerts_rules_decrease), onDown)
        Column(Modifier.weight(1f).alpha(if (dimmed) 0.5f else 1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, style = Omb.text.meta, color = c.textSecondary)
            Text(value, style = Omb.text.rowTitle.copy(fontSize = 16.sp, lineHeight = 18.sp), color = c.text)
        }
        StepButton(R.drawable.ic_add, stringResource(R.string.alerts_rules_increase), onUp)
    }
}

@Composable
private fun StepButton(icon: Int, description: String, onClick: () -> Unit) {
    Box(Modifier.size(36.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), description, Modifier.size(18.dp), tint = Omb.colors.primary)
    }
}

/** Words as removable chips, a scope selector (anywhere/title/message), and a text field. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WordsField(
    label: String,
    words: List<String>,
    scope: MatchScope,
    resetTick: Int,
    onScope: (MatchScope) -> Unit,
    onAdd: (List<String>, MatchScope) -> Unit,
    onRemove: (String) -> Unit,
) {
    val c = Omb.colors
    val text = rememberTextFieldState()
    var selectedScope by rememberSaveable(label, resetTick) { mutableStateOf(scope) }
    // Keep in sync when saved words already carry a scope, without snapping back while the field is empty.
    LaunchedEffect(scope, words.isNotEmpty()) {
        if (words.isNotEmpty()) selectedScope = scope
    }
    val add by rememberUpdatedState(onAdd)
    val latestScope by rememberUpdatedState(selectedScope)
    fun commit(raw: String) {
        val found = NotificationRules.words(raw)
        if (found.isNotEmpty()) add(found, latestScope)
    }

    /** Turns what's typed into chips and empties the field. */
    fun commitTyped() {
        val typed = text.text.toString()
        text.clearText()
        if (typed.isNotBlank()) commit(typed)
    }
    // A comma or a pasted line break ends a word.
    LaunchedEffect(text) {
        snapshotFlow { text.text.toString() }.collect { if (it.contains(',') || it.contains('\n')) commitTyped() }
    }
    // Leaving the screen with a word still typed keeps it, as if Done was pressed.
    DisposableEffect(text) { onDispose { text.text.toString().let { if (it.isNotBlank()) commit(it) } } }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = Omb.text.chip, color = c.text)
        SegmentedPill(
            options = listOf(
                MatchScope.ANY to stringResource(R.string.alerts_rules_scope_any),
                MatchScope.TITLE to stringResource(R.string.alerts_rules_scope_title),
                MatchScope.BODY to stringResource(R.string.alerts_rules_scope_body),
            ),
            selected = selectedScope,
            onSelect = { next ->
                selectedScope = next
                if (words.isNotEmpty()) onScope(next)
            },
            height = 36.dp,
        )
        FlowRow(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(16.dp)).background(c.surface).padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            words.forEach { word ->
                Row(
                    Modifier.height(32.dp).clip(RoundedCornerShape(10.dp)).background(c.primaryContainer).padding(start = 12.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(word, style = Omb.text.chip.copy(fontWeight = Omb.text.meta.fontWeight), color = c.onPrimaryContainer)
                    Icon(
                        painterResource(R.drawable.ic_close),
                        stringResource(R.string.alerts_rules_remove_word, word),
                        Modifier.size(20.dp).clip(CircleShape).clickable(role = Role.Button) { onRemove(word) }.padding(3.dp),
                        tint = c.onPrimaryContainer,
                    )
                }
            }
            BasicTextField(
                state = text,
                lineLimits = TextFieldLineLimits.SingleLine,
                textStyle = Omb.text.chip.copy(fontWeight = Omb.text.rowSub.fontWeight, color = c.text),
                cursorBrush = SolidColor(c.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                onKeyboardAction = { commitTyped() },
                modifier = Modifier
                    .widthIn(min = 160.dp)
                    .padding(vertical = 6.dp)
                    .onFocusChanged { if (!it.isFocused) commitTyped() },
                decorator = { inner ->
                    Box {
                        if (text.text.isEmpty()) {
                            Text(stringResource(R.string.alerts_rules_add_word), style = Omb.text.chip.copy(fontWeight = Omb.text.rowSub.fontWeight), color = c.textSecondary)
                        }
                        inner()
                    }
                },
            )
        }
    }
}
