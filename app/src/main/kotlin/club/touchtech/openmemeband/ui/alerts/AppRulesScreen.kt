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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.rules.AppRule
import club.touchtech.openmemeband.protocol.rules.NotificationRules
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SwitchListRow
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb

/** Changes one app's rule from the latest saved state; default rules are dropped from storage. */
internal fun FeaturesViewModel.editRule(packageName: String, change: (AppRule) -> AppRule) = update { s ->
    val r = change(s.ruleFor(packageName))
    s.copy(appRules = if (r.isDefault) s.appRules - packageName else s.appRules + (packageName to r))
}

/** "Priority · repeat 2× every 5 min", or "No rules". */
@Composable
internal fun ruleSummary(r: AppRule): String {
    if (r.isDefault) return stringResource(R.string.nr_no_rules)
    val parts = buildList {
        if (r.priority) add(stringResource(R.string.alerts_rules_s_priority))
        if (r.onlyIf.isNotEmpty()) add(stringResource(R.string.alerts_rules_s_only, r.onlyIf.size))
        if (r.neverIf.isNotEmpty()) add(stringResource(R.string.alerts_rules_s_never, r.neverIf.size))
        if (r.titleOnly) add(stringResource(R.string.alerts_rules_s_title_only))
        if (r.cooldownSeconds > 0) add(stringResource(R.string.alerts_rules_s_cooldown, durationLabel(r.cooldownSeconds)))
        if (r.repeatTimes > 0) add(stringResource(R.string.alerts_rules_s_repeat, r.repeatTimes, r.repeatEveryMinutes))
    }
    return parts.joinToString(" · ").replaceFirstChar { it.uppercase() }
}

@Composable
private fun durationLabel(seconds: Int): String =
    if (seconds < 60) stringResource(R.string.alerts_rules_seconds, seconds) else stringResource(R.string.alerts_rules_minutes, seconds / 60)

private val COOLDOWNS = listOf(0, 60, 300, 900)
private val EVERY_MINUTES = listOf(1, 2, 3, 5, 10, 15, 20, 30, 60)
private const val MAX_REPEATS = 10
private const val DEFAULT_EVERY = 5

/** One app's notification rules: words, priority, title only, cooldown and repeats. Changes save as you go. */
@Composable
fun AppRulesScreen(packageName: String) {
    val viewModel: FeaturesViewModel = viewModel()
    val s by viewModel.settings.collectAsStateWithLifecycle()
    val navigator = nav
    val context = LocalContext.current
    val label = remember(packageName, LocalConfiguration.current.locales) { context.appLabel(packageName) }
    val rule = s.ruleFor(packageName)
    val c = Omb.colors
    fun edit(change: (AppRule) -> AppRule) = viewModel.editRule(packageName, change)

    Column(Modifier.screenSurface(c.surface)) {
        AlertsTopBar(
            title = stringResource(R.string.alerts_rules_title, label),
            onBack = { navigator.back() },
            icon = { AppIcon(packageName, 32.dp, RoundedCornerShape(10.dp)) },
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
                        if (rule.isDefault) stringResource(R.string.alerts_rules_none) else ruleSummary(rule),
                        style = Omb.text.cardTitle.copy(fontSize = 17.sp, lineHeight = 23.sp),
                        color = c.onPrimary,
                    )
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
                        onAdd = { add -> edit { it.copy(onlyIf = (it.onlyIf + add).distinct()) } },
                        onRemove = { w -> edit { it.copy(onlyIf = it.onlyIf - w) } },
                    )
                    WordsField(
                        label = stringResource(R.string.alerts_rules_never),
                        words = rule.neverIf,
                        onAdd = { add -> edit { it.copy(neverIf = (it.neverIf + add).distinct()) } },
                        onRemove = { w -> edit { it.copy(neverIf = it.neverIf - w) } },
                    )
                }
            }
            item {
                RowGroup {
                    row {
                        SwitchListRow(
                            stringResource(R.string.alerts_rules_priority),
                            stringResource(R.string.alerts_rules_priority_sub),
                            checked = rule.priority,
                        ) { on -> edit { it.copy(priority = on) } }
                    }
                    row {
                        SwitchListRow(
                            stringResource(R.string.alerts_rules_title_only),
                            stringResource(R.string.alerts_rules_title_only_sub),
                            checked = rule.titleOnly,
                        ) { on -> edit { it.copy(titleOnly = on) } }
                    }
                }
            }
            item { BuzzCard(rule, ::edit) }
            if (!rule.isDefault) {
                item {
                    PillButton(
                        stringResource(R.string.alerts_rules_clear),
                        onClick = { edit { AppRule() } },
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
            Row(Modifier.fillMaxWidth().height(44.dp).clip(CircleShape).background(c.surface).padding(4.dp)) {
                options.forEach { seconds ->
                    val on = seconds == rule.cooldownSeconds
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .background(if (on) c.primary else c.surface)
                            .clickable(role = Role.RadioButton) { edit { it.copy(cooldownSeconds = seconds) } },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            if (seconds == 0) stringResource(R.string.nr_off) else durationLabel(seconds),
                            style = if (on) Omb.text.chip else Omb.text.chip.copy(fontWeight = Omb.text.meta.fontWeight),
                            color = if (on) c.onPrimary else c.textSecondary,
                        )
                    }
                }
            }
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

/** Words as removable chips, then a field: a comma or Done turns what's typed into chips. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WordsField(label: String, words: List<String>, onAdd: (List<String>) -> Unit, onRemove: (String) -> Unit) {
    val c = Omb.colors
    val text = rememberTextFieldState()
    val add by rememberUpdatedState(onAdd)
    fun commit(raw: String) {
        val found = NotificationRules.words(raw)
        if (found.isNotEmpty()) add(found)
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
