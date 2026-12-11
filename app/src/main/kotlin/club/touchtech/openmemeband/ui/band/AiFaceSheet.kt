package club.touchtech.openmemeband.ui.band

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.theme.Omb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The prompt people paste into their own AI agent to make a face with Facekit.
 * The store website shows the same text: keep the two copies identical.
 */
const val AI_FACE_PROMPT =
    "Make me a watch face for my Xiaomi Smart Band 10 with OpenMemeBand Facekit. " +
        "Read https://store.omb.touchtech.club/facekit.md first and follow it: ask me what I want, build it, " +
        "show me the previews until I'm happy, then ask whether to publish it to the OpenMemeBand store."

/**
 * AI apps the sheet offers when they're installed, in this order. Only installed ones show,
 * with the phone's own icon and name for them, so nothing here ships a logo.
 */
internal val AI_APP_PACKAGES = listOf(
    "com.openai.chatgpt",
    "com.anthropic.claude",
    "com.google.android.apps.bard", // Gemini
    "ai.x.grok",
    "com.facebook.stella", // Meta AI
    "ai.perplexity.app.android",
    "com.microsoft.copilot",
    "com.deepseek.chat",
    "ai.mistral.chat", // Le Chat
)

/** An installed AI app: its package, the name and icon the phone shows for it. */
internal class AiApp(val packageName: String, val label: String, val icon: ImageBitmap)

private fun installedAiApps(context: Context): List<AiApp> {
    val pm = context.packageManager
    return AI_APP_PACKAGES.mapNotNull { pkg ->
        try {
            val info = pm.getApplicationInfo(pkg, 0)
            if (!info.enabled) return@mapNotNull null
            AiApp(pkg, pm.getApplicationLabel(info).toString(), pm.getApplicationIcon(info).toBitmap(144, 144).asImageBitmap())
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
    }
}

private fun promptIntent(): Intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, AI_FACE_PROMPT)

/** Opens [pkg] with the prompt in a new chat; apps that don't take shared text just open. */
private fun openWithPrompt(context: Context, pkg: String) {
    try {
        context.startActivity(promptIntent().setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        context.packageManager.getLaunchIntentForPackage(pkg)?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}

/** The "design your own face" sheet. Plain text and intents: no band, store or network needed. */
@Composable
internal fun AiFaceSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var copied by remember { mutableStateOf(false) }
    val apps by produceState(emptyList<AiApp>()) { value = withContext(Dispatchers.IO) { installedAiApps(context) } }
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
            apps = apps,
            copied = copied,
            onCopy = copy,
            onOpen = { app ->
                copy()
                openWithPrompt(context, app.packageName)
            },
            onShare = {
                copy()
                context.startActivity(Intent.createChooser(promptIntent(), shareTitle).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            },
            onClose = onDismiss,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ColumnScope.AiFaceSheetContent(
    apps: List<AiApp>,
    copied: Boolean,
    onCopy: () -> Unit,
    onOpen: (AiApp) -> Unit,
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

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.fa_ai_apps).uppercase(), style = eyebrow, color = c.textSecondary)
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            apps.forEach { app ->
                AppTile(app.label, onClick = { onOpen(app) }) {
                    Image(app.icon, null, Modifier.size(56.dp).clip(RoundedCornerShape(18.dp)))
                }
            }
            AppTile(stringResource(R.string.fa_ai_more), onClick = onShare) {
                Box(Modifier.size(56.dp).clip(RoundedCornerShape(18.dp)).background(c.surfaceContainer), contentAlignment = Alignment.Center) {
                    Icon(painterResource(R.drawable.ic_ios_share), null, Modifier.size(24.dp), tint = c.text)
                }
            }
        }
        Text(stringResource(R.string.fa_ai_apps_note), style = Omb.text.rowSub, color = c.textSecondary)
    }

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

@Composable
private fun AppTile(label: String, onClick: () -> Unit, icon: @Composable () -> Unit) {
    Column(
        Modifier.width(76.dp).clip(RoundedCornerShape(20.dp)).clickable(role = Role.Button, onClick = onClick).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        icon()
        Text(label, style = Omb.text.meta, color = Omb.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}
