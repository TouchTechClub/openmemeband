package club.touchtech.openmemeband.ui.band

import android.content.ClipData
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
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

/** Shows the "make a face with AI" prompt with a Copy button. Plain text: no band, store or network needed. */
@Composable
internal fun AiFaceSheet(onDismiss: () -> Unit) {
    val c = Omb.colors
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var copied by remember { mutableStateOf(false) }
    OmbSheet(onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.fa_ai_title), style = BandType.sheetTitle, color = c.text)
            Text(stringResource(R.string.fa_ai_body), style = Omb.text.body, color = c.textSecondary)
        }
        SelectionContainer {
            Text(
                AI_FACE_PROMPT,
                Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(c.surfaceContainer).padding(16.dp),
                style = Omb.text.body,
                color = c.text,
            )
        }
        Text(stringResource(R.string.fa_ai_note), style = Omb.text.meta, color = c.textSecondary)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(
                stringResource(if (copied) R.string.fa_ai_copied else R.string.fa_ai_copy),
                {
                    scope.launch {
                        clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(AI_FACE_PROMPT.take(40), AI_FACE_PROMPT)))
                        copied = true
                    }
                },
                Modifier.fillMaxWidth(),
                large = true,
                icon = R.drawable.ic_content_copy,
            )
            PillButton(stringResource(R.string.fa_ai_close), onDismiss, Modifier.fillMaxWidth(), style = PillStyle.TEXT)
        }
    }
}
