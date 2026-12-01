package club.touchtech.openmemeband.ui.components

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow

/**
 * A [TextFieldState] for a field whose text is hoisted as a plain [value]: typing reports through
 * [onValueChange], and a [value] changed from outside (cleared, reloaded, reformatted) replaces
 * what the field shows. Not saved across recreation; the caller's [value] is the saved copy.
 */
@Composable
fun rememberHoistedTextFieldState(value: String, onValueChange: (String) -> Unit): TextFieldState {
    val state = remember { TextFieldState(value) }
    // The last text both sides agreed on, so our own echo of a keystroke never overwrites a newer one.
    val agreed = remember { mutableStateOf(value) }
    val change by rememberUpdatedState(onValueChange)
    LaunchedEffect(state) {
        snapshotFlow { state.text.toString() }.collect { text ->
            if (text != agreed.value) {
                agreed.value = text
                change(text)
            }
        }
    }
    LaunchedEffect(value) {
        if (value != agreed.value) {
            agreed.value = value
            state.setTextAndPlaceCursorAtEnd(value)
        }
    }
    return state
}
