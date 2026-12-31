package club.touchtech.openmemeband.ui.alerts

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Icon
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.rules.AppOverride
import club.touchtech.openmemeband.protocol.rules.AppRule
import club.touchtech.openmemeband.protocol.rules.Buzzing
import club.touchtech.openmemeband.protocol.rules.ChannelFilter
import club.touchtech.openmemeband.protocol.rules.ChatTypeFilter
import club.touchtech.openmemeband.protocol.rules.DisplayMode
import club.touchtech.openmemeband.protocol.rules.MatchScope
import club.touchtech.openmemeband.protocol.rules.NotificationInput
import club.touchtech.openmemeband.protocol.rules.NotificationRules
import club.touchtech.openmemeband.protocol.rules.PatternProblem
import club.touchtech.openmemeband.protocol.rules.Patterns
import club.touchtech.openmemeband.protocol.rules.WordFilter
import club.touchtech.openmemeband.protocol.rules.WordRules
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.theme.Omb
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** "Direct messages only". */
@Composable
internal fun chatsLabel(chats: ChatTypeFilter): String = stringResource(
    when (chats) {
        ChatTypeFilter.ALL -> R.string.alerts_rules_chat_all
        ChatTypeFilter.DIRECT_ONLY -> R.string.alerts_rules_chat_direct
        ChatTypeFilter.GROUPS_ONLY -> R.string.alerts_rules_chat_groups
    },
)

@Composable
internal fun displayLabel(mode: DisplayMode): String = stringResource(
    when (mode) {
        DisplayMode.FULL -> R.string.alerts_rules_display_full
        DisplayMode.TITLE_ONLY -> R.string.alerts_rules_display_title
        DisplayMode.APP_ONLY -> R.string.alerts_rules_display_app
    },
)

/** "Every message", "At most every 5 min · again 3× every 5 min". */
@Composable
internal fun buzzingLabel(buzzing: Buzzing): String {
    val often = when (buzzing.cooldownSeconds) {
        0 -> stringResource(R.string.alerts_rules_buzz_every)
        60 -> stringResource(R.string.alerts_rules_buzz_minute)
        else -> stringResource(R.string.alerts_rules_buzz_gap, durationLabel(buzzing.cooldownSeconds))
    }
    if (buzzing.repeatTimes <= 0) return often
    return "$often · ${stringResource(R.string.alerts_rules_buzz_again, buzzing.repeatTimes, buzzing.repeatEveryMinutes)}"
}

@Composable
internal fun durationLabel(seconds: Int): String =
    if (seconds < 60) stringResource(R.string.alerts_rules_seconds, seconds) else stringResource(R.string.alerts_rules_minutes, seconds / 60)

/** "Never “sale” · only “otp” +2". */
@Composable
internal fun wordsLabel(words: WordRules): String {
    val parts = buildList {
        if (!words.never.isEmpty) add(stringResource(R.string.alerts_rules_words_never, firstOf(words.never)))
        if (!words.only.isEmpty) add(stringResource(R.string.alerts_rules_words_only, firstOf(words.only)))
    }
    return if (parts.isEmpty()) stringResource(R.string.alerts_rules_words_none) else parts.joinToString(" · ").capitalized(LocalConfiguration.current.locales[0])
}

private fun firstOf(filter: WordFilter): String {
    val first = filter.words.firstOrNull()?.let { "“${it.shortened()}”" } ?: "/${filter.patterns.first().shortened()}/"
    return if (filter.size > 1) "$first +${filter.size - 1}" else first
}

private fun String.shortened(): String = if (length > 20) take(19).trimEnd() + "…" else this

private fun String.capitalized(locale: Locale): String = replaceFirstChar { it.titlecase(locale) }

/** "All on", "2 off", "Only 1 on". */
@Composable
internal fun channelsLabel(channels: ChannelFilter): String {
    val n = channels.ids.size
    return when {
        channels.isOpen -> stringResource(R.string.alerts_rules_channels_all)
        channels.newOn -> stringResource(R.string.alerts_rules_channels_off, n)
        n == 0 -> stringResource(R.string.alerts_rules_channels_none)
        else -> stringResource(R.string.alerts_rules_channels_only, n)
    }
}

/** [channelsLabel], plus what happens to the silent ones while those are skipped. */
@Composable
internal fun channelsLabel(channels: ChannelFilter, skipSilent: Boolean): String {
    val label = channelsLabel(channels)
    if (!skipSilent) return label
    val n = channels.silentOn.size
    val silent = if (n == 0) stringResource(R.string.alerts_when_to_buzz_silent) else stringResource(R.string.alerts_rules_channels_silent_on, n)
    return "$label · $silent"
}

/** What an app has set for itself: "Channels: 2 off · Direct messages only", or that it's the same as all apps. */
@Composable
internal fun overrideSummary(own: AppOverride?): String {
    if (own == null || own.isEmpty) return stringResource(R.string.alerts_rules_same)
    val parts = buildList {
        if (!own.channels.isOpen) add(stringResource(R.string.alerts_rules_channels_summary, channelsLabel(own.channels).lowercase(LocalConfiguration.current.locales[0])))
        if (own.channels.silentOn.isNotEmpty()) add(stringResource(R.string.alerts_rules_channels_silent_on, own.channels.silentOn.size))
        own.chatType?.let { add(chatsLabel(it)) }
        own.words?.let { add(wordsLabel(it)) }
        own.displayMode?.let { add(displayLabel(it)) }
        own.buzzing?.let { add(buzzingLabel(it)) }
        if (own.priority) add(stringResource(R.string.alerts_let_through))
    }
    return parts.joinToString(" · ")
}

/** What the rule all apps share does: "Full message · every message". */
@Composable
internal fun sharedSummary(rule: AppRule): String {
    val parts = buildList {
        add(displayLabel(rule.displayMode))
        add(buzzingLabel(rule.buzzing))
        if (rule.chatType != ChatTypeFilter.ALL) add(chatsLabel(rule.chatType))
        if (!rule.words.isEmpty) add(wordsLabel(rule.words))
    }
    return parts.joinToString(" · ")
}

/** Changes what one app has set for itself, from the latest saved state. */
internal fun FeaturesViewModel.editApp(packageName: String, change: (AppOverride) -> AppOverride) = update { s ->
    val next = change(s.appRules[packageName] ?: AppOverride())
    s.copy(appRules = if (next.isEmpty) s.appRules - packageName else s.appRules + (packageName to next))
}

/** Changes the rule all apps share; apps keep what they have set for themselves. */
internal fun FeaturesViewModel.editShared(change: (AppRule) -> AppRule) = update { it.copy(sharedRule = change(it.sharedRule).shared()) }

/** A sketch of the band showing a sample notification the way [rule] would send it. */
@Composable
internal fun BandPreview(rule: AppRule, packageName: String?, appName: String, chat: Boolean) {
    val sample = NotificationInput(
        title = stringResource(if (chat) R.string.alerts_preview_sender else R.string.alerts_preview_title),
        body = stringResource(if (chat) R.string.alerts_preview_message else R.string.alerts_preview_body),
    )
    val shown = NotificationRules.format(rule, appName, sample, stringResource(R.string.alerts_rules_hidden_body, appName))
    val description = stringResource(R.string.alerts_preview_description, shown.title, shown.body)
    Column(
        Modifier
            .size(width = 108.dp, height = 212.dp)
            .clip(CircleShape)
            .background(BandCase)
            .padding(5.dp)
            .clip(CircleShape)
            .background(Color.Black)
            .padding(start = 8.dp, end = 8.dp, top = 26.dp, bottom = 14.dp)
            .clearAndSetSemantics { contentDescription = description },
        verticalArrangement = Arrangement.spacedBy(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (packageName != null) AppIcon(packageName, 26.dp, CircleShape) else IconTile(R.drawable.ic_notifications, size = 26.dp)
        Text(appName, style = PreviewSmall, color = BandDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(shown.title, style = PreviewSmall.copy(fontSize = 13.sp, fontWeight = FontWeight.ExtraBold), color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        Text(shown.body, style = PreviewSmall, color = BandText, maxLines = 5, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}

/** The band's screen is always dark, whatever the app's theme. */
private val BandCase = Color(0xFF2B2E36)
private val BandDim = Color(0xFFA9ADBA)
private val BandText = Color(0xFFD8DAE2)
private val PreviewSmall = Omb.text.meta.copy(fontSize = 11.sp, lineHeight = 14.sp)

// ------------------------------------------------------------------ Sheets

/** The bottom of a rule sheet: back to the shared setting (when [reset] is given) and Done. */
@Composable
private fun SheetFooter(reset: String?, onReset: () -> Unit, doneEnabled: Boolean = true, onDone: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (reset != null) PillButton(reset, onReset, Modifier.heightIn(min = 48.dp), style = PillStyle.TEXT)
        Spacer(Modifier.weight(1f))
        PillButton(stringResource(R.string.alerts_picker_done), onDone, Modifier.heightIn(min = 48.dp), enabled = doneEnabled)
    }
}

@Composable
private fun SheetTitle(text: String) {
    Text(text, style = Omb.text.sheetTitle.copy(fontSize = 22.sp), color = Omb.colors.text, modifier = Modifier.semantics { heading() })
}

/** Pick one of a few options; [sub] says what an option does and [note] what to know about all of them. */
@Composable
internal fun <T> ChoiceSheet(
    title: String,
    options: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    sub: @Composable (T) -> String?,
    reset: String?,
    onSelect: (T) -> Unit,
    onReset: () -> Unit,
    onDone: () -> Unit,
    note: String? = null,
) = OmbSheet(onDone) {
    SheetTitle(title)
    RowGroup(Modifier.selectableGroup()) {
        options.forEach { option ->
            row {
                val on = option == selected
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 64.dp)
                        .selectable(selected = on, role = Role.RadioButton) { onSelect(option) }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(label(option), style = Omb.text.rowTitle, color = Omb.colors.text)
                        sub(option)?.let { Text(it, style = Omb.text.rowSub, color = Omb.colors.textSecondary) }
                    }
                    RadioButton(selected = on, onClick = null, colors = RadioButtonDefaults.colors(selectedColor = Omb.colors.primary, unselectedColor = Omb.colors.textSecondary))
                }
            }
        }
    }
    if (note != null) Footnote(note)
    SheetFooter(reset, onReset, onDone = onDone)
}

private val COOLDOWNS = listOf(0, 60, 300, 900)
private val EVERY_MINUTES = listOf(1, 2, 3, 5, 10, 15, 20, 30, 60)
private const val MAX_REPEATS = 10
private const val DEFAULT_EVERY = 5

/** How often an app buzzes, and whether it buzzes again while unread. */
@Composable
internal fun BuzzingSheet(buzzing: Buzzing, reset: String?, onChange: ((Buzzing) -> Buzzing) -> Unit, onReset: () -> Unit, onDone: () -> Unit) = OmbSheet(onDone) {
    val c = Omb.colors
    var everyIdle by rememberSaveable { mutableIntStateOf(if (buzzing.repeatEveryMinutes > 0) buzzing.repeatEveryMinutes else DEFAULT_EVERY) }
    val repeating = buzzing.repeatTimes > 0
    val every = if (repeating && buzzing.repeatEveryMinutes > 0) buzzing.repeatEveryMinutes else everyIdle
    fun stepEvery(up: Boolean) {
        val options = (EVERY_MINUTES + every).distinct().sorted()
        val i = options.indexOf(every)
        val next = options[(if (up) i + 1 else i - 1).coerceIn(0, options.lastIndex)]
        everyIdle = next
        if (repeating) onChange { it.copy(repeatEveryMinutes = next) }
    }
    fun stepTimes(up: Boolean) {
        val next = (buzzing.repeatTimes + if (up) 1 else -1).coerceIn(0, MAX_REPEATS)
        onChange { if (next == 0) it.copy(repeatTimes = 0, repeatEveryMinutes = 0) else it.copy(repeatTimes = next, repeatEveryMinutes = every) }
    }

    SheetTitle(stringResource(R.string.alerts_rules_buzzing))
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.alerts_rules_cooldown), style = Omb.text.chip, color = c.text)
        SegmentedPill(
            options = (COOLDOWNS + buzzing.cooldownSeconds).distinct().sorted().map { seconds ->
                seconds to if (seconds == 0) stringResource(R.string.nr_off) else durationLabel(seconds)
            },
            selected = buzzing.cooldownSeconds,
            onSelect = { seconds -> onChange { it.copy(cooldownSeconds = seconds) } },
            track = c.surfaceContainer,
        )
        Text(stringResource(R.string.alerts_rules_cooldown_sub), style = Omb.text.rowSub, color = c.textSecondary)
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
                value = if (repeating) pluralStringResource(R.plurals.alerts_rules_times, buzzing.repeatTimes, buzzing.repeatTimes) else stringResource(R.string.nr_off),
                dimmed = false,
                onDown = { stepTimes(false) },
                onUp = { stepTimes(true) },
                modifier = Modifier.weight(1f),
            )
        }
    }
    SheetFooter(reset, onReset, onDone = onDone)
}

@Composable
private fun Stepper(label: String, value: String, dimmed: Boolean, onDown: () -> Unit, onUp: () -> Unit, modifier: Modifier = Modifier) {
    val c = Omb.colors
    Row(
        modifier.height(60.dp).clip(RoundedCornerShape(18.dp)).background(c.surfaceContainer),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StepButton(R.drawable.ic_remove, "${stringResource(R.string.alerts_rules_decrease)}: $label", onDown)
        Column(Modifier.weight(1f).alpha(if (dimmed) 0.5f else 1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, style = Omb.text.meta, color = c.textSecondary)
            Text(value, style = Omb.text.rowTitle.copy(fontSize = 16.sp, lineHeight = 18.sp), color = c.text, maxLines = 1)
        }
        StepButton(R.drawable.ic_add, "${stringResource(R.string.alerts_rules_increase)}: $label", onUp)
    }
}

@Composable
private fun StepButton(icon: Int, description: String, onClick: () -> Unit) {
    Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), description, Modifier.size(18.dp), tint = Omb.colors.primary)
    }
}

/**
 * Words and regular expressions, one list at a time: what is never sent, and what must be there.
 * Nothing typed becomes a filter until it's added with the button, the keyboard's Done or the
 * sheet's Done; closing the sheet any other way drops it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WordsSheet(words: WordRules, reset: String?, onChange: ((WordRules) -> WordRules) -> Unit, onReset: () -> Unit, onDone: () -> Unit) = OmbSheet(onDone) {
    val c = Omb.colors
    val scope = rememberCoroutineScope()
    val text = rememberTextFieldState()
    var only by rememberSaveable { mutableStateOf(words.never.isEmpty && !words.only.isEmpty) }
    var regex by rememberSaveable { mutableStateOf(false) }
    var problem by remember { mutableStateOf<PatternProblem?>(null) }
    var checking by remember { mutableStateOf(false) }
    val filter = if (only) words.only else words.never
    // Kept here while the list is empty: a place to look in without anything to look for isn't saved.
    var lookIn by rememberSaveable(only, reset == null) { mutableStateOf(filter.scope) }

    fun change(edit: (WordFilter) -> WordFilter) {
        val toOnly = only
        onChange { if (toOnly) it.copy(only = edit(it.only)) else it.copy(never = edit(it.never)) }
    }

    /** Adds what's typed, then runs [then]; a pattern that can't be used stays in the field with the reason. */
    fun add(then: () -> Unit = {}) {
        val typed = text.text.toString().trim()
        val place = lookIn
        when {
            checking -> Unit
            typed.isEmpty() -> then()
            !regex -> {
                change { it.copy(words = (it.words + WordFilter.words(typed)).distinct(), scope = place) }
                text.clearText()
                then()
            }
            else -> {
                checking = true
                scope.launch {
                    val found = withContext(Dispatchers.Default) { Patterns.check(typed) }
                    checking = false
                    problem = found
                    if (found == null) {
                        change { it.copy(patterns = (it.patterns + typed).distinct(), scope = place) }
                        text.clearText()
                        then()
                    }
                }
            }
        }
    }
    LaunchedEffect(text, regex, only) {
        snapshotFlow { text.text.toString() }.collect { if (it.isNotEmpty()) problem = null }
    }

    SheetTitle(stringResource(R.string.alerts_rules_words))
    SegmentedPill(
        options = listOf(false to stringResource(R.string.alerts_rules_never), true to stringResource(R.string.alerts_rules_only)),
        selected = only,
        onSelect = { only = it },
        track = c.surfaceContainer,
    )
    Text(stringResource(if (only) R.string.alerts_rules_only_sub else R.string.alerts_rules_never_sub), style = Omb.text.rowSub, color = c.textSecondary)
    if (!filter.isEmpty) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            filter.words.forEach { word -> FilterChip(word, mono = false) { change { it.copy(words = it.words - word) } } }
            filter.patterns.forEach { pattern -> FilterChip(pattern, mono = true) { change { it.copy(patterns = it.patterns - pattern) } } }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SegmentedPill(
            options = listOf(false to stringResource(R.string.alerts_rules_words), true to stringResource(R.string.alerts_rules_regex)),
            selected = regex,
            onSelect = {
                regex = it
                problem = null
            },
            track = c.surfaceContainer,
        )
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(18.dp)).background(c.surfaceContainer).padding(start = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val style = Omb.text.body.copy(color = c.text, fontFamily = if (regex) FontFamily.Monospace else Omb.text.body.fontFamily)
            val hint = stringResource(if (regex) R.string.alerts_rules_add_regex else R.string.alerts_rules_add_word)
            BasicTextField(
                state = text,
                lineLimits = TextFieldLineLimits.SingleLine,
                textStyle = style,
                cursorBrush = SolidColor(c.primary),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = !regex,
                    imeAction = ImeAction.Done,
                ),
                onKeyboardAction = { add() },
                modifier = Modifier.weight(1f).semantics { contentDescription = hint },
                decorator = { inner ->
                    Box {
                        if (text.text.isEmpty()) Text(hint, style = style, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        inner()
                    }
                },
            )
            PillButton(stringResource(R.string.alerts_rules_add), { add() }, Modifier.heightIn(min = 44.dp), style = PillStyle.TONAL, enabled = !checking)
        }
        val wrong = problem
        Text(
            when (wrong) {
                null -> stringResource(if (regex) R.string.alerts_rules_regex_hint else R.string.alerts_rules_words_hint)
                PatternProblem.INVALID -> stringResource(R.string.alerts_rules_regex_invalid)
                PatternProblem.TOO_LONG -> stringResource(R.string.alerts_rules_regex_long, Patterns.MAX_LENGTH)
                PatternProblem.MATCHES_EVERYTHING -> stringResource(R.string.alerts_rules_regex_everything)
                PatternProblem.TOO_SLOW -> stringResource(R.string.alerts_rules_regex_slow)
            },
            style = Omb.text.rowSub,
            color = if (wrong == null) c.textSecondary else c.error,
            modifier = Modifier.semantics { if (wrong != null) liveRegion = LiveRegionMode.Polite },
        )
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.alerts_rules_scope), style = Omb.text.chip, color = c.text)
        SegmentedPill(
            options = listOf(
                MatchScope.ANY to stringResource(R.string.alerts_rules_scope_any),
                MatchScope.TITLE to stringResource(R.string.alerts_rules_scope_title),
                MatchScope.BODY to stringResource(R.string.alerts_rules_scope_body),
            ),
            selected = lookIn,
            onSelect = { place ->
                lookIn = place
                if (!filter.isEmpty) change { it.copy(scope = place) }
            },
            track = c.surfaceContainer,
        )
    }
    SheetFooter(reset, onReset, doneEnabled = !checking) { add(onDone) }
}

/** A word or pattern in a list; tap to remove it. */
@Composable
private fun FilterChip(text: String, mono: Boolean, onRemove: () -> Unit) {
    val c = Omb.colors
    val remove = stringResource(R.string.alerts_rules_remove_word, text)
    Row(
        Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(c.primaryContainer)
            .clickable(role = Role.Button, onClickLabel = remove, onClick = onRemove)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val style = Omb.text.chip.copy(fontWeight = Omb.text.meta.fontWeight)
        Text(
            if (mono) "/$text/" else text,
            style = if (mono) style.copy(fontFamily = FontFamily.Monospace) else style,
            color = c.onPrimaryContainer,
            modifier = Modifier.weight(1f, fill = false),
        )
        Icon(painterResource(R.drawable.ic_close), null, Modifier.size(16.dp), tint = c.onPrimaryContainer)
    }
}
