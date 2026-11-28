package club.touchtech.openmemeband.features

import android.content.Context
import androidx.core.content.edit
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.SettingKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * What the saved band has answered before, kept per band (by Bluetooth address) so a feature it
 * doesn't offer stays hidden from the first frame, even before it's connected. A feature counts as
 * offered once the band has answered its read, and as not offered once it said no, or stayed
 * silent without ever having answered. Silence never undoes an earlier answer: a busy band can stay
 * quiet for a while after login. Every connection still asks once, so a band that answers later
 * shows the feature from then on.
 */
class BandSupport(context: Context, scope: CoroutineScope, address: Flow<String?>) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val _known = MutableStateFlow<Map<String, Boolean>>(emptyMap())

    @Volatile private var band: String? = null

    /** Feature key → true (offered) or false (refused) for the saved band; missing means never answered. */
    val known: StateFlow<Map<String, Boolean>> = _known.asStateFlow()

    init {
        scope.launch {
            address.distinctUntilChanged().collect { a ->
                band = a
                _known.value = if (a == null) emptyMap() else load(a)
            }
        }
    }

    /** Stores what the band just said about [key]. Logs the feature and the answer only. */
    fun record(key: String, offered: Boolean) {
        val a = band ?: return
        if (_known.value[key] == offered) return
        _known.value = _known.value + (key to offered)
        prefs.edit { putBoolean(prefix(a) + key, offered) }
        LogBook.i("Remembered for this band: $key ${if (offered) "offered" else "refused"}")
    }

    private fun load(a: String): Map<String, Boolean> {
        val p = prefix(a)
        return prefs.all.entries.mapNotNull { (k, v) -> if (k.startsWith(p) && v is Boolean) k.removePrefix(p) to v else null }.toMap()
    }

    private fun prefix(a: String) = "${a.uppercase()}|"

    fun report(): List<String> = listOf(
        "Remembered for this band: " + _known.value.entries.sortedBy { it.key }
            .joinToString { "${it.key} ${if (it.value) "yes" else "no"}" }.ifEmpty { "nothing yet" },
    )

    companion object {
        private const val PREFS = "band_support"
        const val SOS = "sos"
        const val CAMERA_REMOTE = "camera_remote"

        fun setting(kind: SettingKind): String = "setting_" + kind.name.lowercase()
    }
}
