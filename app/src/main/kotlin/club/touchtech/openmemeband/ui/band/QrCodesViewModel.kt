package club.touchtech.openmemeband.ui.band

import android.app.Application
import android.net.Uri
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.CodeError
import club.touchtech.openmemeband.features.CodeImages
import club.touchtech.openmemeband.features.CodeProblem
import club.touchtech.openmemeband.features.SavedCode
import club.touchtech.openmemeband.protocol.features.BandCodes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A code about to be saved: read from a picture, typed, or a Wi-Fi network. */
data class CodeDraft(val text: String, val format: String, val name: String, val fromPicture: Boolean = false)

class QrCodesViewModel(application: Application) : BandScreenViewModel(application) {
    private val qr = hub.qrCodes
    val codes: StateFlow<List<SavedCode>> = qr.codes

    private val _found = MutableStateFlow<CodeDraft?>(null)

    /** A code just read from a picture, waiting for a name. */
    val found: StateFlow<CodeDraft?> = _found.asStateFlow()

    private val _reading = MutableStateFlow(false)
    val reading: StateFlow<Boolean> = _reading.asStateFlow()

    fun readPicture(uri: Uri) {
        if (_reading.value) return
        _reading.value = true
        viewModelScope.launch {
            val code = withContext(Dispatchers.Default) { runCatching { CodeImages.read(getApplication(), uri) }.getOrNull() }
            _reading.value = false
            if (code == null) {
                say(BandMessage(R.string.qrc_none_found, long = true))
                return@launch
            }
            // Check it fits the band before asking for a name.
            val problem = (CodeImages.encode(code.text, code.format).exceptionOrNull() as? CodeError)?.problem
            if (problem != null) {
                say(BandMessage(problemText(problem), long = true))
                return@launch
            }
            _found.value = CodeDraft(code.text, code.format, "", fromPicture = true)
        }
    }

    fun dismissFound() {
        _found.value = null
    }

    /** Null when [draft] can go to the band, else the message to show. */
    fun problem(draft: CodeDraft): Int? =
        (CodeImages.encode(draft.text, draft.format).exceptionOrNull() as? CodeError)?.problem?.let(::problemText)

    fun save(draft: CodeDraft): Boolean {
        problem(draft)?.let {
            say(BandMessage(it, long = true))
            return false
        }
        if (!qr.add(draft.name, draft.text, draft.format)) {
            say(BandMessage(R.string.qrc_full, listOf(BandCodes.MAX_CODES)))
            return false
        }
        _found.value = null
        say(R.string.qrc_saved)
        return true
    }

    fun rename(code: SavedCode, name: String) {
        if (name.trim() != code.name) qr.rename(code.id, name)
    }

    fun delete(code: SavedCode) {
        val (removed, index) = qr.delete(code.id) ?: return
        say(BandMessage(R.string.qrc_deleted, action = R.string.band_undo, long = true) { qr.restore(removed, index) })
    }

    fun reorder(ids: List<String>) = qr.reorder(ids)

    fun showOnBand(code: SavedCode) {
        say(if (qr.showOnBand(code.id)) R.string.qrc_shown else R.string.band_not_connected)
    }

    val full: Boolean get() = qr.full

    fun sayFull() = say(BandMessage(R.string.qrc_full, listOf(BandCodes.MAX_CODES)))

    private fun problemText(p: CodeProblem): Int = when (p) {
        CodeProblem.UNSUPPORTED -> R.string.qrc_unsupported
        CodeProblem.TOO_BIG -> R.string.qrc_too_big
        CodeProblem.INVALID -> R.string.qrc_invalid
    }
}
