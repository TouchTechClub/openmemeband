package club.touchtech.openmemeband.ui.band

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.theme.Omb
import java.text.Normalizer
import java.util.Locale

/**
 * The end of the Band tab: "More options", folded so that erasing and unpairing the band isn't a tap away.
 * Its row opens a sheet that spells out what's lost and only goes ahead once the word is typed.
 */
@Composable
internal fun EraseBandGroup(connected: Boolean, onErase: () -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var open by rememberSaveable { mutableStateOf(false) }
    val state = stringResource(if (expanded) R.string.band_more_shown else R.string.band_more_hidden)
    RowGroup(Modifier.animateContentSize()) {
        row {
            ListRow(
                title = stringResource(R.string.band_more_options),
                modifier = Modifier.semantics { stateDescription = state },
                onClick = { expanded = !expanded },
                trailing = {
                    Icon(
                        painterResource(if (expanded) R.drawable.ic_expand_less else R.drawable.ic_expand_more),
                        null,
                        Modifier.size(22.dp),
                        tint = Omb.colors.textSecondary,
                    )
                },
            )
        }
        if (expanded) row {
            ListRow(
                title = stringResource(R.string.band_erase_row),
                subtitle = stringResource(if (connected) R.string.band_erase_row_sub else R.string.band_connect_to_erase),
                enabled = connected,
                onClick = { open = true },
                leading = { IconTile(R.drawable.ic_delete_outline, container = Omb.colors.roseContainer, content = Omb.colors.onRoseContainer) },
            )
        }
    }
    if (open && connected) {
        EraseBandSheet(
            onErase = {
                open = false
                onErase()
            },
            onDismiss = { open = false },
        )
    }
}

/**
 * Whether [typed] is [word], whatever the case and accents: XÓA and XOÁ are both spelled right, and
 * not every keyboard makes the same İ.
 */
internal fun typedMatches(typed: String, word: String): Boolean = plain(typed) == plain(word)

private fun plain(text: String): String =
    Normalizer.normalize(text.trim().uppercase(Locale.ROOT), Normalizer.Form.NFKD).replace(ACCENTS, "")

private val ACCENTS = Regex("\\p{Mn}+")

@Composable
private fun EraseBandSheet(onErase: () -> Unit, onDismiss: () -> Unit) {
    val word = stringResource(R.string.band_erase_word)
    var typed by rememberSaveable { mutableStateOf("") }
    val matches = typedMatches(typed, word)
    OmbSheet(onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.band_erase_title), style = Omb.text.sheetTitle, color = Omb.colors.text)
            Text(stringResource(R.string.band_erase_body), style = Omb.text.body, color = Omb.colors.textSecondary)
        }
        OutlinedTextField(
            value = typed,
            onValueChange = { typed = it },
            singleLine = true,
            label = { Text(stringResource(R.string.band_erase_type, word)) },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false),
            shape = OmbShapes.small,
            modifier = Modifier.fillMaxWidth(),
        )
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(
                stringResource(R.string.band_erase_button),
                onErase,
                Modifier.fillMaxWidth(),
                large = true,
                enabled = matches,
                container = Omb.colors.error,
                content = Omb.colors.surface,
            )
            PillButton(stringResource(R.string.cancel), onDismiss, Modifier.fillMaxWidth(), style = PillStyle.TEXT)
        }
    }
}
