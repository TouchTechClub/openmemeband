package club.touchtech.openmemeband.ui.band

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.CircleShape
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.communityStore
import club.touchtech.openmemeband.protocol.devices.DeviceProfile
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.theme.Omb
import kotlinx.coroutines.launch

/**
 * The prompt people paste into their own AI agent to make a face with Facekit. It names the saved
 * band's [device] and its Facekit target when both are known; otherwise the agent asks which
 * device the user has. The store website shows the text for an unknown device: keep the two in step.
 */
fun aiFacePrompt(device: DeviceProfile?): String {
    val target = device?.faceTarget
    return if (device != null && target != null) {
        "Make me a watch face for my ${device.retailName} (Facekit target $target) with OpenMemeBand Facekit. " +
            "Read https://store.omb.touchtech.club/facekit.md first and follow it: ask me what I want, build it for that target, " +
            "show me the previews until I'm happy, then ask whether to publish it to the OpenMemeBand store."
    } else {
        "Make me a watch face with OpenMemeBand Facekit. " +
            "Read https://store.omb.touchtech.club/facekit.md first and follow it: ask me which Xiaomi band or watch I have " +
            "and what I want, build it for that device, " +
            "show me the previews until I'm happy, then ask whether to publish it to the OpenMemeBand store."
    }
}

/**
 * An AI agent the sheet can hand the prompt to. Its icon is the installed app's own, or the store's
 * copy at `/app-icons/[key].webp` (see [AgentIcons]); none ship with the app. [link] opens the
 * agent itself, in its app unless [inBrowser]; `{prompt}` in it becomes the URL-encoded prompt.
 * [web] says the link also works in a browser when the app isn't installed.
 */
internal class AiAgent(
    val name: String,
    val key: String,
    val packageName: String,
    val link: String? = null,
    val web: Boolean = false,
    val inBrowser: Boolean = false,
)

/** Agents with a computer of their own (or yours), so they can run Facekit. */
internal val AGENTS = listOf(
    // lmt3tfy.com types the prompt out, then opens T3 Code with it drafted.
    AiAgent("T3 Code", "t3-code", "com.t3tools.t3code", "https://lmt3tfy.com/?prompt={prompt}", web = true, inBrowser = true),
    AiAgent("Dots", "dots", "com.openai.chatgpt", "https://chatgpt.com/dots"),
    AiAgent("Duet", "duet", "com.anthropic.aibo", "https://claude.ai/duet"),
    // Spark is now Tasks inside the Gemini app.
    AiAgent("Gemini", "gemini", "com.google.android.apps.bard", "https://gemini.google.com/app"),
    AiAgent("Grok Bot", "grok-bot", "ai.x.grok.bot", "grokbot://app/v1/prompt?text={prompt}"),
    AiAgent("Muse", "muse", "com.facebook.aura"),
    AiAgent("Manus", "manus", "tech.butterfly.app"),
    AiAgent("OpenClaw", "openclaw", "ai.openclaw.app"),
)

/** Coding agents on a computer, named by the prompt: paste it into any of them. */
private val CODING_AGENTS = listOf("Claude Code", "Codex", "Antigravity", "OpenCode")

private fun promptIntent(prompt: String): Intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, prompt)

private fun Context.tryStart(intent: Intent): Boolean = try {
    startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
}

/**
 * Opens [agent] as directly as it allows: its own link (with [prompt] where the link takes one),
 * else a text share into the app, else the app itself, else the link in a browser or the app's
 * Play Store page.
 */
private fun openAgent(context: Context, agent: AiAgent, prompt: String) {
    val link = agent.link?.replace("{prompt}", Uri.encode(prompt))?.toUri()
    if (link != null && agent.inBrowser && context.tryStart(Intent(Intent.ACTION_VIEW, link))) return
    if (link != null && context.tryStart(Intent(Intent.ACTION_VIEW, link).setPackage(agent.packageName))) return
    val pm = context.packageManager
    val launch = pm.getLaunchIntentForPackage(agent.packageName)
    if (launch != null) {
        val share = promptIntent(prompt).setPackage(agent.packageName)
        if (link == null && pm.queryIntentActivities(share, 0).isNotEmpty() && context.tryStart(share)) return
        if (context.tryStart(launch)) return
    }
    if (link != null && agent.web && context.tryStart(Intent(Intent.ACTION_VIEW, link))) return
    if (context.tryStart(Intent(Intent.ACTION_VIEW, "market://details?id=${agent.packageName}".toUri()))) return
    context.tryStart(Intent(Intent.ACTION_VIEW, "https://play.google.com/store/apps/details?id=${agent.packageName}".toUri()))
}

/**
 * The "design your own face" sheet, its prompt for the saved band's [device] (null when not known).
 * Plain text and intents: no band needed, and the network only for icons while the store is on.
 */
@Composable
internal fun AiFaceSheet(device: DeviceProfile?, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val prompt = remember(device) { aiFacePrompt(device) }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var copied by remember { mutableStateOf(false) }
    // Every way out copies the prompt too, so it can be pasted if an app opens without it.
    val copy: () -> Unit = {
        scope.launch {
            clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Facekit prompt", prompt)))
            copied = true
        }
    }
    val shareTitle = stringResource(R.string.fa_ai_share_title)
    val storeOn by context.communityStore.enabled.collectAsStateWithLifecycle()
    OmbSheet(onDismiss) {
        AiFaceSheetContent(
            prompt = prompt,
            copied = copied,
            storeOn = storeOn,
            onCopy = copy,
            onOpen = { agent ->
                copy()
                openAgent(context, agent, prompt)
            },
            onShare = {
                copy()
                context.tryStart(Intent.createChooser(promptIntent(prompt), shareTitle))
            },
            onClose = onDismiss,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ColumnScope.AiFaceSheetContent(
    prompt: String,
    copied: Boolean,
    storeOn: Boolean,
    onCopy: () -> Unit,
    onOpen: (AiAgent) -> Unit,
    onShare: () -> Unit,
    onClose: () -> Unit,
) {
    val c = Omb.colors

    Box(Modifier.size(64.dp).clip(RoundedCornerShape(22.dp)).background(c.sunContainer), contentAlignment = Alignment.Center) {
        Icon(painterResource(R.drawable.ic_auto_awesome), null, Modifier.size(32.dp), tint = c.onSunContainer)
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.fa_ai_title), style = BandType.sheetTitle, color = c.text)
        Text(stringResource(R.string.fa_ai_body), style = Omb.text.body, color = c.textSecondary)
    }

    AgentGroup(stringResource(R.string.fa_ai_agents), AGENTS, storeOn, onOpen) { tile ->
        AppTile(stringResource(R.string.fa_ai_more), tile, onClick = onShare) {
            Box(Modifier.size(56.dp).clip(RoundedCornerShape(18.dp)).background(c.surfaceContainer), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_ios_share), null, Modifier.size(24.dp), tint = c.text)
            }
        }
    }

    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(c.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.fa_ai_coding), style = Omb.text.rowSub, color = c.textSecondary)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                CODING_AGENTS.forEach { name ->
                    Text(
                        name,
                        style = Omb.text.meta.copy(fontWeight = Omb.text.chip.fontWeight),
                        color = c.text,
                        modifier = Modifier.clip(CircleShape).background(c.surface).padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }
        }
        SelectionContainer { Text(prompt, style = Omb.text.body, color = c.text) }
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
private fun AgentGroup(title: String, agents: List<AiAgent>, storeOn: Boolean, onOpen: (AiAgent) -> Unit, extra: @Composable (Dp) -> Unit = {}) {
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
                    AppTile(agent.name, tile, onClick = { onOpen(agent) }) { AgentIcon(agent, storeOn) }
                }
                extra(tile)
            }
        }
    }
}

/** The agent's icon (see [rememberAgentIcon]), or its first letter on a tile. */
@Composable
private fun AgentIcon(agent: AiAgent, storeOn: Boolean) {
    val icon = rememberAgentIcon(agent, storeOn)
    val shape = RoundedCornerShape(18.dp)
    if (icon != null) {
        Image(icon, null, Modifier.size(56.dp).clip(shape))
    } else {
        Box(Modifier.size(56.dp).clip(shape).background(Omb.colors.surfaceContainer), contentAlignment = Alignment.Center) {
            Text(agent.name.take(1), style = Omb.text.figureM, color = Omb.colors.textSecondary)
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
