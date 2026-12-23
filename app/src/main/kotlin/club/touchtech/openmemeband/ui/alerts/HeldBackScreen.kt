package club.touchtech.openmemeband.ui.alerts

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.Held
import club.touchtech.openmemeband.protocol.rules.Verdict
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.formatClockTime
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Entries of one app with the same reason on the same day, as one row. */
private data class HeldGroup(val packageName: String, val reason: Verdict, val today: Boolean, val latest: Long, val count: Int)

private fun List<Held>.grouped(): List<HeldGroup> = groupBy { Triple(it.packageName, it.reason, isToday(it.atMillis)) }
    .map { (key, entries) -> HeldGroup(key.first, key.second, key.third, entries.maxOf { it.atMillis }, entries.size) }
    .sortedByDescending { it.latest }

internal fun isToday(millis: Long): Boolean = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDate() == LocalDate.now()

/** Why notifications didn't reach the band, with a way to the setting that held them. Never shows what they said. */
@Composable
fun HeldBackScreen() {
    val viewModel: FeaturesViewModel = viewModel()
    val held by viewModel.heldBack.collectAsStateWithLifecycle()
    val navigator = nav
    val context = LocalContext.current
    val (today, earlier) = remember(held) { held.grouped().partition { it.today } }

    PushedScreen(stringResource(R.string.alerts_held_title), onBack = { navigator.back() }, subtitle = stringResource(R.string.alerts_held_sub)) {
        if (held.isEmpty()) item { Footnote(stringResource(R.string.alerts_held_empty), Modifier.padding(top = 8.dp)) }
        listOf(R.string.alerts_held_today to today, R.string.alerts_held_earlier to earlier).forEach { (title, groups) ->
            if (groups.isEmpty()) return@forEach
            item {
                SectionBlock(stringResource(title)) {
                    groups.forEach { group ->
                        row {
                            val label = remember(group.packageName) { context.appLabel(group.packageName) }
                            val time = stringResource(R.string.alerts_held_row, stringResource(reasonText(group.reason)), formatClockTime(group.latest / 1000))
                            val target = settingFor(group)
                            val open: (() -> Unit)? = if (target == null) null else ({ navigator.push(target) })
                            ListRow(
                                title = label,
                                subtitle = if (group.count > 1) stringResource(R.string.alerts_held_row, time, "${group.count}×") else time,
                                onClick = open,
                                leading = { AppIcon(group.packageName, 36.dp, CircleShape) },
                                trailing = { if (open != null) PillButton(stringResource(R.string.alerts_held_change), open, style = PillStyle.TONAL) },
                            )
                        }
                    }
                }
            }
        }
        if (held.any { it.reason == Verdict.DISCONNECTED }) item { Footnote(stringResource(R.string.alerts_held_disconnected_note)) }
        if (held.any { it.reason == Verdict.COOLDOWN }) item { Footnote(stringResource(R.string.alerts_held_cooldown_note)) }
    }
}

private fun reasonText(reason: Verdict): Int = when (reason) {
    Verdict.CHANNEL -> R.string.alerts_held_channel
    Verdict.CHAT_TYPE -> R.string.alerts_held_chat
    Verdict.WORDS -> R.string.alerts_held_words
    Verdict.QUIET_HOURS -> R.string.alerts_held_quiet
    Verdict.PHONE_DND -> R.string.alerts_held_dnd
    Verdict.SCREEN_ON -> R.string.alerts_held_screen
    Verdict.SILENT -> R.string.alerts_held_silent
    Verdict.COOLDOWN -> R.string.alerts_held_cooldown
    Verdict.SEND, Verdict.DISCONNECTED -> R.string.alerts_held_disconnected
}

/** The screen with the setting that held it back; null when no setting did. */
private fun settingFor(group: HeldGroup): Route? = when (group.reason) {
    Verdict.CHANNEL -> Route.AppChannels(group.packageName)
    Verdict.CHAT_TYPE, Verdict.WORDS, Verdict.COOLDOWN -> Route.AppRules(group.packageName)
    Verdict.QUIET_HOURS, Verdict.PHONE_DND, Verdict.SCREEN_ON, Verdict.SILENT -> Route.WhenToBuzz
    Verdict.SEND, Verdict.DISCONNECTED -> null
}
