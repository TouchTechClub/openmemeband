package club.touchtech.openmemeband.ui.band

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.theme.Omb
import kotlinx.coroutines.launch

/**
 * The prompt people paste into their own AI agent to make a face with Facekit.
 * The store website shows the same text: keep the two copies identical.
 */
const val AI_FACE_PROMPT =
    "Make me a watch face for my Xiaomi Smart Band 10 with OpenMemeBand Facekit. " +
        "Read https://store.omb.touchtech.club/facekit.md first and follow it: ask me what I want, build it, " +
        "show me the previews until I'm happy, then ask whether to publish it to the OpenMemeBand store."

/**
 * An AI agent the sheet can hand the prompt to, shown with its product logo (the marks belong to
 * their owners; they're only used to link to the apps). [link] opens the agent itself when the app
 * handles it; `{prompt}` in it becomes the URL-encoded prompt. [web] says the link also works in a
 * browser when the app isn't installed.
 */
internal class AiAgent(
    val name: String,
    @param:DrawableRes val logo: Int,
    val packageName: String,
    val link: String? = null,
    val web: Boolean = false,
)

/** Personal agents with their own cloud computer. */
internal val PERSONAL_AGENTS = listOf(
    AiAgent("Dots", R.drawable.ai_dots, "com.openai.chatgpt", "https://chatgpt.com/dots"),
    AiAgent("Duet", R.drawable.ai_duet, "com.anthropic.aibo", "https://claude.ai/duet"),
    // Spark is now Tasks inside the Gemini app.
    AiAgent("Gemini", R.drawable.ai_gemini, "com.google.android.apps.bard", "https://gemini.google.com/app"),
    AiAgent("Grok Bot", R.drawable.ai_grok_bot, "ai.x.grok.bot", "grokbot://app/v1/prompt?text={prompt}"),
    AiAgent("Muse", R.drawable.ai_muse, "com.facebook.aura"),
    AiAgent("Manus", R.drawable.ai_manus, "tech.butterfly.app"),
    AiAgent("OpenClaw", R.drawable.ai_openclaw, "ai.openclaw.app"),
)

/** Coding agents that work in a cloud sandbox and can be started from the phone. */
internal val CODING_AGENTS = listOf(
    AiAgent("Claude Code", R.drawable.ai_claude_code, "com.anthropic.claude", "https://claude.ai/code/new?q={prompt}", web = true),
    AiAgent("Codex", R.drawable.ai_codex, "com.openai.chatgpt", "https://chatgpt.com/codex"),
    AiAgent("Copilot", R.drawable.ai_copilot, "com.github.android"),
    AiAgent("Replit", R.drawable.ai_replit, "com.replit.app"),
)

private fun promptIntent(): Intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, AI_FACE_PROMPT)

private fun Context.tryStart(intent: Intent): Boolean = try {
    startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
}

/**
 * Opens [agent] as directly as it allows: its own link (with the prompt where the link takes one),
 * else a text share into the app, else the app itself, else the link in a browser or the app's
 * Play Store page.
 */
private fun openAgent(context: Context, agent: AiAgent) {
    val link = agent.link?.replace("{prompt}", Uri.encode(AI_FACE_PROMPT))?.toUri()
    if (link != null && context.tryStart(Intent(Intent.ACTION_VIEW, link).setPackage(agent.packageName))) return
    val pm = context.packageManager
    val launch = pm.getLaunchIntentForPackage(agent.packageName)
    if (launch != null) {
        val share = promptIntent().setPackage(agent.packageName)
        if (link == null && pm.queryIntentActivities(share, 0).isNotEmpty() && context.tryStart(share)) return
        if (context.tryStart(launch)) return
    }
    if (link != null && agent.web && context.tryStart(Intent(Intent.ACTION_VIEW, link))) return
    if (context.tryStart(Intent(Intent.ACTION_VIEW, "market://details?id=${agent.packageName}".toUri()))) return
    context.tryStart(Intent(Intent.ACTION_VIEW, "https://play.google.com/store/apps/details?id=${agent.packageName}".toUri()))
}

/** The "design your own face" sheet. Plain text and intents: no band, store or network needed. */
@Composable
internal fun AiFaceSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var copied by remember { mutableStateOf(false) }
    // Every way out copies the prompt too, so it can be pasted if an app opens without it.
    val copy: () -> Unit = {
        scope.launch {
            clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Facekit prompt", AI_FACE_PROMPT)))
            copied = true
        }
    }
    val shareTitle = stringResource(R.string.fa_ai_share_title)
    OmbSheet(onDismiss) {
        AiFaceSheetContent(
            copied = copied,
            onCopy = copy,
            onOpen = { agent ->
                copy()
                openAgent(context, agent)
            },
            onShare = {
                copy()
                context.tryStart(Intent.createChooser(promptIntent(), shareTitle))
            },
            onClose = onDismiss,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ColumnScope.AiFaceSheetContent(
    copied: Boolean,
    onCopy: () -> Unit,
    onOpen: (AiAgent) -> Unit,
    onShare: () -> Unit,
    onClose: () -> Unit,
) {
    val c = Omb.colors
    val eyebrow = Omb.text.meta.copy(fontWeight = Omb.text.eyebrow.fontWeight, letterSpacing = Omb.text.eyebrow.letterSpacing)

    Box(Modifier.size(64.dp).clip(RoundedCornerShape(22.dp)).background(c.sunContainer), contentAlignment = Alignment.Center) {
        Icon(painterResource(R.drawable.ic_auto_awesome), null, Modifier.size(32.dp), tint = c.onSunContainer)
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.fa_ai_eyebrow).uppercase(), style = eyebrow, color = c.primary)
        Text(stringResource(R.string.fa_ai_title), style = BandType.sheetTitle, color = c.text)
        Text(stringResource(R.string.fa_ai_body), style = Omb.text.body, color = c.textSecondary)
    }

    AgentGroup(stringResource(R.string.fa_ai_personal), PERSONAL_AGENTS, onOpen)
    AgentGroup(stringResource(R.string.fa_ai_coding), CODING_AGENTS, onOpen) { tile ->
        AppTile(stringResource(R.string.fa_ai_more), tile, onClick = onShare) {
            Box(Modifier.size(56.dp).clip(RoundedCornerShape(18.dp)).background(c.surfaceContainer), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_ios_share), null, Modifier.size(24.dp), tint = c.text)
            }
        }
    }
    Text(stringResource(R.string.fa_ai_apps_note), style = Omb.text.rowSub, color = c.textSecondary)

    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(c.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.fa_ai_prompt).uppercase(), style = eyebrow, color = c.textSecondary)
        SelectionContainer { Text(AI_FACE_PROMPT, style = Omb.text.body, color = c.text) }
    }

    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(c.primaryContainer).padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(painterResource(R.drawable.ic_terminal), null, Modifier.size(24.dp), tint = c.onPrimaryContainer)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.fa_ai_agent_title), style = Omb.text.rowTitle, color = c.onPrimaryContainer)
            Text(stringResource(R.string.fa_ai_agent_body), style = Omb.text.rowSub, color = c.onPrimaryContainer)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PillButton(
            stringResource(if (copied) R.string.fa_ai_copied else R.string.fa_ai_copy),
            onCopy,
            Modifier.fillMaxWidth(),
            large = true,
            icon = R.drawable.ic_content_copy,
        )
        PillButton(stringResource(R.string.fa_ai_close), onClose, Modifier.fillMaxWidth(), style = PillStyle.TEXT)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AgentGroup(title: String, agents: List<AiAgent>, onOpen: (AiAgent) -> Unit, extra: @Composable (Dp) -> Unit = {}) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            title.uppercase(),
            style = Omb.text.meta.copy(fontWeight = Omb.text.eyebrow.fontWeight, letterSpacing = Omb.text.eyebrow.letterSpacing),
            color = Omb.colors.textSecondary,
        )
        // Five tiles to a row, each a fifth of the width.
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val tile = maxWidth / 5
            FlowRow(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                agents.forEach { agent ->
                    AppTile(agent.name, tile, onClick = { onOpen(agent) }) {
                        Image(painterResource(agent.logo), null, Modifier.size(56.dp).clip(RoundedCornerShape(18.dp)))
                    }
                }
                extra(tile)
            }
        }
    }
}

@Composable
private fun AppTile(label: String, width: Dp, onClick: () -> Unit, icon: @Composable () -> Unit) {
    Column(
        Modifier.width(width).clip(RoundedCornerShape(20.dp)).clickable(role = Role.Button, onClick = onClick).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        icon()
        Text(label, style = Omb.text.meta, color = Omb.colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}
