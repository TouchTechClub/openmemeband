package club.touchtech.openmemeband.ui.alerts

import android.Manifest
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.QuickReplies
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SwitchListRow
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb

/** Incoming calls on the band: showing, answering and turning them down with a text. */
@Composable
fun CallsScreen() {
    val viewModel: FeaturesViewModel = viewModel()
    val s by viewModel.settings.collectAsStateWithLifecycle()
    val replies by viewModel.quickReplies.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val navigator = nav
    val resume = rememberResumeTick()
    var permTick by remember { mutableIntStateOf(0) }
    val callsGranted = remember(resume, permTick) { context.granted(Manifest.permission.READ_PHONE_STATE) }
    val numberGranted = remember(resume, permTick) { context.granted(Manifest.permission.READ_CALL_LOG) }
    var asking by remember { mutableStateOf(false) }
    val active = s.callsOn && callsGranted

    PushedScreen(stringResource(R.string.alerts_calls), onBack = { navigator.back() }) {
        item {
            RowGroup {
                row {
                    SwitchListRow(
                        stringResource(R.string.alerts_calls_on),
                        stringResource(R.string.alerts_calls_on_sub),
                        checked = active,
                        icon = R.drawable.ic_phone,
                        iconContainer = Omb.colors.mintContainer,
                        iconContent = Omb.colors.onMintContainer,
                    ) { on -> if (on && !callsGranted) asking = true else viewModel.update { it.copy(callsOn = on) } }
                }
                if (active && !numberGranted) {
                    row { HintRow(stringResource(R.string.alerts_calls_no_log), stringResource(R.string.alerts_allow)) { asking = true } }
                }
                row {
                    SwitchListRow(
                        stringResource(R.string.alerts_calls_skip_in_use),
                        stringResource(R.string.alerts_calls_skip_in_use_sub),
                        checked = s.skipCallsWhenScreenOn,
                        enabled = active,
                        icon = R.drawable.ic_phone_android,
                    ) { on -> viewModel.update { it.copy(skipCallsWhenScreenOn = on) } }
                }
                row {
                    SwitchListRow(
                        stringResource(R.string.alerts_answer),
                        stringResource(R.string.alerts_answer_sub),
                        checked = s.answerFromBand,
                        enabled = active,
                        icon = R.drawable.ic_phone,
                    ) { on -> viewModel.setAnswerFromBand(on) }
                }
                row {
                    NavRow(
                        stringResource(R.string.alerts_quick_replies),
                        repliesSummary(replies, viewModel),
                        icon = R.drawable.ic_sms,
                        iconContainer = Omb.colors.sunContainer,
                        iconContent = Omb.colors.onSunContainer,
                    ) { navigator.push(Route.QuickReplies) }
                }
            }
        }
    }

    if (asking) {
        CallPermissionSheet(
            CallPerms.CALLS,
            onPhoneAllowed = { viewModel.update { it.copy(callsOn = true) } },
            onDone = {
                asking = false
                permTick++
            },
        )
    }
}

/** "Off", or "On · answer from the band · 4 replies". */
@Composable
internal fun callsSummary(on: Boolean, answer: Boolean, replies: QuickReplies?, viewModel: FeaturesViewModel): String {
    if (!on) return stringResource(R.string.alerts_favourites_off)
    val parts = buildList {
        add(stringResource(R.string.alerts_calls_summary_on))
        if (answer) add(stringResource(R.string.alerts_calls_summary_answer))
        if (replies != null && replies.supported) {
            val n = viewModel.smsRepliesFor(replies.replies).size
            add(pluralStringResource(R.plurals.alerts_replies_count, n, n))
        }
    }
    return parts.joinToString(" · ")
}

@Composable
private fun repliesSummary(replies: QuickReplies?, viewModel: FeaturesViewModel): String = when {
    replies == null -> stringResource(R.string.alerts_replies_not_read)
    !replies.supported -> stringResource(R.string.alerts_replies_unsupported)
    else -> {
        val n = viewModel.smsRepliesFor(replies.replies).size
        val count = pluralStringResource(R.plurals.alerts_replies_count, n, n)
        if (replies.replies.any(viewModel::isAnswerReply)) stringResource(R.string.alerts_replies_answer_first, count) else count
    }
}
