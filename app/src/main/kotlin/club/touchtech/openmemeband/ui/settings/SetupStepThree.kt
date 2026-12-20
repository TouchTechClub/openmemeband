package club.touchtech.openmemeband.ui.settings

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.LinkError
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.protocol.devices.DeviceRegistry
import club.touchtech.openmemeband.protocol.devices.SupportTier
import club.touchtech.openmemeband.protocol.devices.Unsupported
import club.touchtech.openmemeband.ui.components.BadgeMorph
import club.touchtech.openmemeband.ui.components.BadgeTone
import club.touchtech.openmemeband.ui.components.BandBadge
import club.touchtech.openmemeband.ui.components.BandFace
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.TierTag
import club.touchtech.openmemeband.ui.components.UnsupportedTag
import club.touchtech.openmemeband.ui.components.label
import club.touchtech.openmemeband.ui.components.rememberBadgeMorph
import club.touchtech.openmemeband.ui.setup.ProtocolRefusal
import club.touchtech.openmemeband.ui.setup.SetupFlow
import club.touchtech.openmemeband.ui.setup.SetupUiState
import club.touchtech.openmemeband.ui.theme.Omb

// ------------------------------------------------------------------ Step 3: the connection result (first run only)

/** Which result screen the live link calls for. */
internal enum class SetupResult { CONNECTING, IDLE, CONNECTED, CANT_REACH, WRONG_KEY, NOT_BOUND, BLUETOOTH_OFF, NO_PERMISSION, UNSUPPORTED }

/** Reads [link] as a first-run check: connected, still connecting, or what to fix. */
internal fun setupResult(link: LinkState): SetupResult = when (link) {
    is LinkState.Connected -> SetupResult.CONNECTED
    LinkState.Connecting, is LinkState.LoggingIn -> SetupResult.CONNECTING
    is LinkState.Waiting -> when (link.lastError) {
        null -> SetupResult.CONNECTING
        LinkError.BLUETOOTH_OFF -> SetupResult.BLUETOOTH_OFF
        else -> SetupResult.CANT_REACH
    }
    is LinkState.Failed -> when (link.error) {
        LinkError.WRONG_KEY, LinkError.REJECTED -> SetupResult.WRONG_KEY
        LinkError.NOT_BOUND -> SetupResult.NOT_BOUND
        LinkError.NO_PERMISSION -> SetupResult.NO_PERMISSION
        LinkError.BLUETOOTH_OFF -> SetupResult.BLUETOOTH_OFF
        LinkError.UNSUPPORTED -> SetupResult.UNSUPPORTED
        else -> SetupResult.CANT_REACH
    }
    LinkState.Idle -> SetupResult.IDLE
}

/** What the result screens' buttons do; the setup flow wires them. */
internal class ResultActions(
    val onBack: () -> Unit,
    /** Nudges a waiting link, or connects again after a stop. */
    val onRetry: () -> Unit,
    val onConnect: () -> Unit,
    val onEditKey: () -> Unit,
    val onPickBand: () -> Unit,
    val onPickLogs: () -> Unit,
    val onPaste: () -> Unit,
    val onBluetooth: () -> Unit,
    val onAllowNearby: () -> Unit,
    /** Leaves setup for the app. */
    val onFinish: () -> Unit,
)

/**
 * The last first-run screen: the live connection, as one full screen per outcome. [connecting]:
 * a new attempt has started and the link still shows the previous one's outcome.
 */
@Composable
internal fun SetupStepThree(state: SetupUiState, flow: SetupFlow, connecting: Boolean, actions: ResultActions) {
    val profile by flow.profile.collectAsStateWithLifecycle()
    // A device the registry knows can't work gets its reason, not "can't reach"; one that
    // connected after all shows as connected.
    val result = when {
        connecting -> SetupResult.CONNECTING
        profile?.unsupported != null && state.link !is LinkState.Connected -> SetupResult.UNSUPPORTED
        else -> setupResult(state.link)
    }
    val refusal by flow.refusal.collectAsStateWithLifecycle()
    val name = state.band?.name ?: stringResource(R.string.band_your_band)
    val keyTail = state.savedKey?.toHex()?.takeLast(4)
    val tier = profile?.tier
    // The loading shape behind the band: it changes while connecting, and every outcome holds the shape it stopped on.
    val morph = rememberBadgeMorph(running = result == SetupResult.CONNECTING)
    val bandBar: @Composable () -> Unit = {
        SetupTopBar(onBack = actions.onBack) { BandChip(name, keyTail) }
    }

    when (result) {
        SetupResult.CONNECTED -> ResultPage(
            topBar = null,
            badge = { BandBadge(BadgeTone.MINT, BandFace.Battery((state.link as? LinkState.Connected)?.battery?.levelPercent), Modifier.size(184.dp), morph = morph) },
            pill = { StatusPill(PillTone.MINT, stringResource(R.string.settings_setup_conn_connected)) },
            title = stringResource(R.string.setup_connected_title),
            lead = name,
            body = {
                ConnectedChips((state.link as? LinkState.Connected)?.battery?.levelPercent, keyTail)
                when (tier) {
                    SupportTier.COMMUNITY_TESTED -> CalmNote(htmlString(R.string.setup_connected_note_community), R.drawable.ic_flag)
                    SupportTier.UNKNOWN -> CalmNote(htmlString(R.string.setup_connected_note_unknown), R.drawable.ic_flag)
                    SupportTier.TESTED, null -> Unit
                }
            },
            footer = {
                MainButton(stringResource(R.string.settings_setup_open_app), actions.onFinish)
                SetupCaption(stringResource(R.string.setup_connected_caption))
            },
        )
        SetupResult.CONNECTING, SetupResult.IDLE -> {
            val idle = result == SetupResult.IDLE
            ResultPage(
                topBar = { SetupTopBar(onBack = actions.onBack) },
                badge = { BandBadge(BadgeTone.NEUTRAL, BandFace.Searching, Modifier.size(164.dp), animate = !idle, morph = morph) },
                pill = {
                    if (idle) {
                        StatusPill(PillTone.NEUTRAL, stringResource(R.string.setup_idle_pill))
                    } else {
                        StatusPill(PillTone.NEUTRAL, stringResource(R.string.setup_connecting_pill), PillMark.SPINNER)
                    }
                },
                title = stringResource(if (idle) R.string.settings_setup_conn_idle else R.string.setup_connecting_title),
                lead = if (idle) stringResource(R.string.settings_setup_conn_idle_sub) else name,
                body = {
                    if (!idle) CalmNote(AnnotatedString(stringResource(R.string.setup_connecting_note)), R.drawable.ic_schedule)
                },
                footer = {
                    if (idle) MainButton(stringResource(R.string.conn_connect), actions.onConnect, R.drawable.ic_bluetooth)
                    SetupLinks(
                        first = stringResource(R.string.setup_edit_key) to actions.onEditKey,
                        second = stringResource(R.string.setup_pick_band) to actions.onPickBand,
                    )
                },
            )
        }
        SetupResult.CANT_REACH -> ResultPage(
            topBar = bandBar,
            badge = { ProblemBadge(BadgeTone.SUN, morph) },
            pill = { StatusPill(PillTone.SUN, stringResource(R.string.setup_cant_reach_pill)) },
            title = stringResource(R.string.setup_cant_reach_title),
            lead = stringResource(R.string.setup_cant_reach_body),
            body = {
                FixCard(
                    listOf(
                        Fix(stringResource(R.string.setup_cant_reach_fix1_title), stringResource(R.string.setup_cant_reach_fix1_body)),
                        Fix(stringResource(R.string.setup_cant_reach_fix2_title), stringResource(R.string.setup_cant_reach_fix2_body)),
                    ),
                )
            },
            footer = {
                MainButton(stringResource(R.string.settings_setup_conn_retry), actions.onRetry, R.drawable.ic_refresh)
                SetupLinks(
                    first = stringResource(R.string.setup_edit_key) to actions.onEditKey,
                    second = stringResource(R.string.setup_pick_band) to actions.onPickBand,
                )
            },
        )
        SetupResult.WRONG_KEY -> ResultPage(
            topBar = bandBar,
            badge = { ProblemBadge(BadgeTone.SUN, morph) },
            pill = { StatusPill(PillTone.ROSE, stringResource(R.string.setup_wrong_key_pill)) },
            title = stringResource(R.string.setup_wrong_key_title),
            lead = stringResource(R.string.setup_wrong_key_body),
            body = {
                FixCard(
                    listOf(
                        Fix(stringResource(R.string.setup_wrong_key_fix1_title), stringResource(R.string.setup_wrong_key_fix1_body)),
                        Fix(stringResource(R.string.setup_wrong_key_fix2_title), stringResource(R.string.setup_wrong_key_fix2_body)),
                    ),
                )
            },
            footer = {
                MainButton(stringResource(R.string.setup_wrong_key_pick), actions.onPickLogs, R.drawable.ic_upload_file)
                SetupLinks(
                    first = stringResource(R.string.setup_wrong_key_paste) to actions.onPaste,
                    second = stringResource(R.string.setup_pick_band) to actions.onPickBand,
                )
            },
        )
        // The band was reset or unpaired: its old key can't work again, so retrying won't help.
        SetupResult.NOT_BOUND -> ResultPage(
            topBar = bandBar,
            badge = { ProblemBadge(BadgeTone.SUN, morph) },
            pill = { StatusPill(PillTone.ROSE, stringResource(R.string.bn_not_bound)) },
            title = stringResource(R.string.setup_not_bound_title),
            lead = stringResource(R.string.err_not_bound),
            body = {
                FixCard(
                    listOf(
                        Fix(stringResource(R.string.why_not_bound), stringResource(R.string.setup_not_bound_fix1_body)),
                        Fix(stringResource(R.string.setup_wrong_key_fix1_title), stringResource(R.string.setup_wrong_key_fix1_body)),
                    ),
                )
            },
            footer = {
                MainButton(stringResource(R.string.setup_wrong_key_pick), actions.onPickLogs, R.drawable.ic_upload_file)
                SetupLinks(
                    first = stringResource(R.string.setup_wrong_key_paste) to actions.onPaste,
                    second = stringResource(R.string.setup_pick_band) to actions.onPickBand,
                )
            },
        )
        SetupResult.BLUETOOTH_OFF -> ResultPage(
            topBar = bandBar,
            badge = { ProblemBadge(BadgeTone.SUN, morph) },
            pill = { StatusPill(PillTone.SUN, stringResource(R.string.settings_setup_conn_bt_off)) },
            title = stringResource(R.string.setup_bt_off_title),
            lead = stringResource(R.string.setup_bt_off_body),
            body = {
                FixCard(
                    listOf(
                        Fix(stringResource(R.string.setup_bt_off_fix1_title), stringResource(R.string.setup_bt_off_fix1_body)),
                        Fix(stringResource(R.string.setup_bt_off_fix2_title), stringResource(R.string.setup_bt_off_fix2_body)),
                    ),
                )
            },
            footer = {
                MainButton(stringResource(R.string.setup_bt_off_fix1_title), actions.onBluetooth, R.drawable.ic_bluetooth)
                SetupLinks(
                    first = stringResource(R.string.settings_setup_conn_retry) to actions.onRetry,
                    second = stringResource(R.string.setup_pick_band) to actions.onPickBand,
                )
            },
        )
        SetupResult.NO_PERMISSION -> ResultPage(
            topBar = bandBar,
            badge = { ProblemBadge(BadgeTone.SUN, morph) },
            pill = { StatusPill(PillTone.SUN, stringResource(R.string.settings_setup_conn_nearby)) },
            title = stringResource(R.string.perm_nearby_title),
            lead = stringResource(R.string.settings_setup_conn_nearby_sub),
            body = {
                FixCard(listOf(Fix(stringResource(R.string.setup_nearby_fix_title), stringResource(R.string.setup_nearby_fix_body))))
            },
            footer = {
                MainButton(stringResource(R.string.band_grant_permission), actions.onAllowNearby, R.drawable.ic_shield_check)
                SetupLinks(first = stringResource(R.string.setup_pick_band) to actions.onPickBand, firstMuted = true)
            },
        )
        SetupResult.UNSUPPORTED -> UnsupportedPage(
            name = name,
            tier = tier,
            reason = profile?.unsupported,
            refusal = refusal,
            morph = morph,
            onBack = actions.onBack,
            onPickBand = actions.onPickBand,
            leave = stringResource(R.string.settings_setup_skip) to actions.onFinish,
        )
    }
}

/**
 * "This band isn't supported": the band refused the connection protocol ([refusal]), or the
 * registry knows the device can't work with the app ([reason]). Setup also shows it on its own,
 * in place of the key screen, for a chosen band that is known not to work. [leave]: the muted
 * link under "Pick another band".
 */
@Composable
internal fun UnsupportedPage(
    name: String,
    tier: SupportTier?,
    reason: Unsupported?,
    refusal: ProtocolRefusal?,
    morph: BadgeMorph,
    onBack: () -> Unit,
    onPickBand: () -> Unit,
    leave: Pair<String, () -> Unit>,
) {
    // A refusal is what the band actually answered, so it wins over what the registry expects.
    val known = reason.takeIf { refusal == null }
    ResultPage(
        topBar = {
            SetupTopBar(onBack = onBack) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        name,
                        style = Omb.text.meta.copy(fontWeight = FontWeight.ExtraBold),
                        color = Omb.colors.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    when {
                        reason != null -> UnsupportedTag(reason)
                        tier != null -> TierTag(tier)
                    }
                }
            }
        },
        badge = { BandBadge(BadgeTone.ROSE, if (known != null) BandFace.Blocked else BandFace.Version(refusal?.version), Modifier.size(164.dp), morph = morph) },
        pill = { StatusPill(PillTone.ROSE, stringResource(known?.label() ?: R.string.setup_unsupported_pill), PillMark.DIAMOND) },
        title = stringResource(if (known != null) R.string.setup_unsupported_device_title else R.string.band_err_unsupported),
        lead = null,
        body = {
            UnsupportedBox(refusal, known)
            CalmNote(AnnotatedString(knownDevicesText()), R.drawable.ic_help_outline)
        },
        footer = {
            MainButton(stringResource(R.string.setup_pick_band), onPickBand)
            SetupLinks(first = leave, firstMuted = true)
        },
    )
}

/** One result: badge, status pill, title and lead centred, then [body], with [footer] pinned below. */
@Composable
private fun ResultPage(
    topBar: (@Composable () -> Unit)?,
    badge: @Composable () -> Unit,
    pill: @Composable () -> Unit,
    title: String,
    lead: String?,
    body: @Composable ColumnScope.() -> Unit,
    footer: @Composable ColumnScope.() -> Unit,
) {
    SetupPage(topBar = topBar, centered = true, footer = footer) {
        Gap(if (topBar == null) 36.dp else 4.dp)
        badge()
        Gap(16.dp)
        pill()
        Gap(12.dp)
        SetupHeading(title, size = if (topBar == null) 30 else 26, center = true)
        if (lead != null) {
            Gap(8.dp)
            SetupLead(lead, center = true)
        }
        Gap(16.dp)
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally, content = body)
        Gap(12.dp)
    }
}

/** The band looking for its phone, on the loading shape where the wait ended, in [tone]. */
@Composable
private fun ProblemBadge(tone: BadgeTone, morph: BadgeMorph) = BandBadge(tone, BandFace.Searching, Modifier.size(156.dp), morph = morph)

@Composable
private fun MainButton(text: String, onClick: () -> Unit, @DrawableRes icon: Int? = null) {
    PillButton(text, onClick, Modifier.fillMaxWidth().heightIn(min = 56.dp), large = true, icon = icon)
}

/** Connected: the battery level and the key's last four characters, as two small chips. */
@Composable
private fun ConnectedChips(battery: Int?, keyTail: String?) {
    if (battery == null && keyTail == null) return
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (battery != null) StatChip(R.drawable.ic_battery, stringResource(R.string.setup_connected_battery, battery), "$battery%", mono = false)
        if (keyTail != null) StatChip(R.drawable.ic_key, stringResource(R.string.setup_connected_key, keyTail), "····$keyTail", mono = true)
    }
}

@Composable
private fun StatChip(@DrawableRes icon: Int, description: String, text: String, mono: Boolean) {
    val c = Omb.colors
    Row(
        Modifier
            .clip(CircleShape)
            .background(c.surfaceContainer)
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .clearAndSetSemantics { contentDescription = description },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(painterResource(icon), null, Modifier.size(16.dp), tint = c.textSecondary)
        Text(
            text,
            style = if (mono) Omb.text.rowSub.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold) else Omb.text.figureS.copy(fontSize = Omb.text.chip.fontSize),
            color = c.text,
        )
    }
}

/**
 * The rose box under "This band isn't supported": which version it answered and why that's a no,
 * or why the registry knows the device can't work ([reason]).
 */
@Composable
private fun UnsupportedBox(refusal: ProtocolRefusal?, reason: Unsupported?) {
    val c = Omb.colors
    val version = refusal?.version
    val title = when {
        version != null -> stringResource(R.string.setup_unsupported_version, version)
        refusal != null -> stringResource(R.string.setup_unsupported_no_version)
        reason == Unsupported.BLUETOOTH_LE_ONLY -> stringResource(R.string.setup_unsupported_ble_title)
        reason == Unsupported.WEAR_OS -> stringResource(R.string.setup_unsupported_wear_os_title)
        reason == Unsupported.LOCAL_PAIRING -> stringResource(R.string.setup_unsupported_local_pairing_title)
        else -> stringResource(R.string.setup_unsupported_older)
    }
    val body = when {
        version != null -> stringResource(R.string.band_err_unsupported_version, version)
        refusal != null -> stringResource(R.string.band_err_unsupported_no_version)
        reason == Unsupported.BLUETOOTH_LE_ONLY -> stringResource(R.string.setup_unsupported_ble_body)
        reason == Unsupported.WEAR_OS -> stringResource(R.string.setup_unsupported_wear_os_body)
        reason == Unsupported.LOCAL_PAIRING -> stringResource(R.string.setup_unsupported_local_pairing_body)
        else -> stringResource(R.string.err_unsupported)
    }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(c.roseContainer).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(title, style = Omb.text.rowTitle.copy(fontWeight = FontWeight.Black), color = c.onRoseContainer)
        Text(body, style = Omb.text.rowSub.copy(lineHeight = 1.4.em), color = c.onRoseContainer)
    }
}

/** "Tested on …; community-tested on …", from the device registry. */
@Composable
private fun knownDevicesText(): String {
    val tested = DeviceRegistry.all.filter { it.tier == SupportTier.TESTED }.joinToString(", ") { it.retailName }
    val community = DeviceRegistry.all.filter { it.tier == SupportTier.COMMUNITY_TESTED }.joinToString(", ") { it.retailName }
    return stringResource(R.string.setup_unsupported_known, tested, community)
}
