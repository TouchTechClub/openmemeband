package club.touchtech.openmemeband.ui.alerts

import android.Manifest
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features.QuickReplies
import club.touchtech.openmemeband.ui.band.ListPhase
import club.touchtech.openmemeband.ui.band.rememberConnectAction
import club.touchtech.openmemeband.ui.band.rememberListPhase
import club.touchtech.openmemeband.ui.components.BandState
import club.touchtech.openmemeband.ui.components.BandStateRow
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.rememberHoistedTextFieldState
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb

private const val MAX_EDIT_SLOTS = 16

/** The band's quick SMS replies for calls: read from the band, edited here, saved back. */
@Composable
fun QuickRepliesScreen() {
    val viewModel: FeaturesViewModel = viewModel()
    val replies by viewModel.quickReplies.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val link by context.bandManager.link.collectAsStateWithLifecycle()
    val connected = link is LinkState.Connected
    // With no band set up the connect row is right too: its button opens Setup.
    val (phase, retry) = rememberListPhase(link, ready = true, loaded = replies != null)
    val connect = rememberConnectAction()
    val navigator = nav
    val resume = rememberResumeTick()
    var permTick by remember { mutableIntStateOf(0) }
    val smsGranted = remember(resume, permTick) { context.granted(Manifest.permission.SEND_SMS) }
    var replyPerms by remember { mutableStateOf(false) }
    if (replyPerms) {
        CallPermissionSheet(CallPerms.REPLIES, onPhoneAllowed = {}, onDone = {
            replyPerms = false
            permTick++
        })
    }

    PushedScreen(stringResource(R.string.qr_title), onBack = { navigator.back() }, subtitle = stringResource(R.string.stored_on_band)) {
        item { Footnote(stringResource(R.string.alerts_qr_sub)) }
        val current = replies
        when {
            current == null -> item {
                StateCard {
                    when (phase) {
                        ListPhase.NOT_SET_UP, ListPhase.CONNECT_FIRST -> BandStateRow(
                            BandState.CONNECT_FIRST,
                            stringResource(R.string.alerts_state_connect),
                            stringResource(R.string.alerts_qr_connect_sub),
                            stringResource(R.string.conn_connect),
                            connect,
                        )
                        ListPhase.LOADING, ListPhase.READY ->
                            BandStateRow(BandState.LOADING, stringResource(R.string.alerts_state_reading), stringResource(R.string.alerts_qr_reading_sub), null) {}
                        ListPhase.DIDNT_ANSWER -> BandStateRow(
                            BandState.DIDNT_ANSWER,
                            stringResource(R.string.alerts_state_no_answer),
                            stringResource(R.string.alerts_state_no_answer_sub),
                            stringResource(R.string.set_try_again),
                        ) {
                            viewModel.retryQuickReplies()
                            retry()
                        }
                    }
                }
            }
            !current.supported -> item {
                StateCard {
                    BandStateRow(BandState.NOT_OFFERED, stringResource(R.string.alerts_state_not_offered), stringResource(R.string.alerts_qr_unsupported_sub), null) {}
                }
            }
            else -> item {
                Editor(
                    current = current,
                    connected = connected,
                    smsGranted = smsGranted,
                    answerEntry = current.replies.firstOrNull(viewModel::isAnswerReply),
                    smsReplies = viewModel.smsRepliesFor(current.replies),
                    onAskSms = { replyPerms = true },
                    onSave = viewModel::setQuickReplies,
                )
            }
        }
    }
}

@Composable
private fun StateCard(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth().clip(OmbShapes.group).background(Omb.colors.surfaceContainer).padding(16.dp)) { content() }
}

@Composable
private fun Editor(
    current: QuickReplies,
    connected: Boolean,
    smsGranted: Boolean,
    answerEntry: String?,
    smsReplies: List<String>,
    onAskSms: () -> Unit,
    onSave: (List<String>) -> Unit,
) {
    val c = Omb.colors
    val hasAnswer = answerEntry != null
    // "Answer call" takes one of the band's slots and isn't edited here.
    val slots = (current.max - if (hasAnswer) 1 else 0).coerceIn(0, MAX_EDIT_SLOTS)
    val original = remember(current, smsReplies) {
        smsReplies.take(slots).let { it + List(slots - it.size) { "" } }
    }
    val fields = remember(current, smsReplies) { mutableStateListOf<String>().apply { addAll(original) } }
    val dirty = fields.map { it.trim() } != original.map { it.trim() }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (answerEntry != null) {
            RowGroup {
                row { ListRow(title = "“$answerEntry”", subtitle = stringResource(R.string.alerts_qr_answer_row)) }
            }
        }
        RowGroup {
            fields.forEachIndexed { i, value ->
                row {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("${i + 1}", style = Omb.text.figureS, color = c.primary, modifier = Modifier.width(28.dp))
                        val state = rememberHoistedTextFieldState(value) { fields[i] = it.replace('\n', ' ') }
                        BasicTextField(
                            state = state,
                            lineLimits = TextFieldLineLimits.SingleLine,
                            textStyle = Omb.text.rowTitle.copy(color = c.text),
                            cursorBrush = SolidColor(c.primary),
                            keyboardOptions = KeyboardOptions(imeAction = if (i < fields.lastIndex) ImeAction.Next else ImeAction.Done),
                            modifier = Modifier.weight(1f),
                            decorator = { inner ->
                                Box {
                                    if (state.text.isEmpty()) Text(stringResource(R.string.alerts_qr_reply_n, i + 1), style = Omb.text.rowTitle, color = c.textSecondary)
                                    inner()
                                }
                            },
                        )
                    }
                }
            }
            if (!smsGranted) {
                row { HintRow(stringResource(R.string.alerts_qr_sms_needed), stringResource(R.string.alerts_allow), onAskSms) }
            }
        }
        Footnote(stringResource(R.string.qr_limit, slots))
        PillButton(
            stringResource(R.string.alerts_qr_save),
            onClick = { onSave(fields.toList()) },
            modifier = Modifier.fillMaxWidth(),
            large = true,
            enabled = connected && dirty,
        )
    }
}
