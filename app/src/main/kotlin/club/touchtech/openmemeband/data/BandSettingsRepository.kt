package club.touchtech.openmemeband.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import club.touchtech.openmemeband.protocol.auth.AuthKey
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** The band the user picked. The address is the Bluetooth Classic MAC. */
data class SavedBand(val address: String, val name: String?)

/** [keepConnected]: the user turned the background connection on and hasn't turned it off. */
data class BandSettings(val band: SavedBand?, val authKey: AuthKey?, val keepConnected: Boolean = false)

private val Context.bandDataStore: DataStore<Preferences> by preferencesDataStore(name = "band")

/** Persists the chosen band and its auth key. The key is stored encrypted via [KeyVault]. */
class BandSettingsRepository(private val context: Context) {

    val settings: Flow<BandSettings> = context.bandDataStore.data.map { prefs ->
        val band = prefs[ADDRESS]?.let { SavedBand(it, prefs[NAME]) }
        BandSettings(band, openKey(prefs), prefs[KEEP_CONNECTED] == true)
    }

    /** A key and what it was opened from, or nothing. Not a data class, so it can't be printed by accident. */
    private class OpenedKey(val sealed: String? = null, val address: String? = null, val key: AuthKey? = null)

    /** The last key opened; only [openKey] touches it. */
    private val opened = AtomicReference(OpenedKey())

    /**
     * The band's key. While the background connection is on, which needs the key anyway, it's
     * remembered, so the many collectors of [settings] don't each call the Keystore. It's forgotten
     * once the connection is off, the key is gone or changed, or another band is chosen. A failed
     * open isn't remembered, so the next read tries again.
     */
    private fun openKey(prefs: Preferences): AuthKey? {
        val sealed = prefs[SEALED_KEY]
        val address = prefs[ADDRESS]
        val remember = sealed != null && prefs[KEEP_CONNECTED] == true
        val last = opened.get()
        if (remember && last.sealed == sealed && last.address == address) return last.key
        // Forget first, then open without a lock: reads never wait for each other, and one that
        // was overtaken by a newer read (the key was cleared, say) doesn't put its key back.
        val turn = OpenedKey()
        opened.set(turn)
        val key = sealed?.let(KeyVault::open)?.let { (AuthKey.parse(it) as? AuthKey.ParseResult.Valid)?.key }
        if (remember && key != null) opened.compareAndSet(turn, OpenedKey(sealed, address, key))
        return key
    }

    /**
     * Saves the chosen band. Another band than the saved one also drops the saved key and turns the
     * background connection off, in the same write: the key belongs to the band it was saved for.
     * Returns true when the band changed.
     */
    suspend fun saveBand(band: SavedBand): Boolean {
        var changed = false
        context.bandDataStore.edit { prefs ->
            changed = !band.address.equals(prefs[ADDRESS], ignoreCase = true)
            prefs[ADDRESS] = band.address
            if (band.name != null) prefs[NAME] = band.name else prefs.remove(NAME)
            if (changed) {
                prefs.remove(SEALED_KEY)
                prefs[KEEP_CONNECTED] = false
            }
        }
        return changed
    }

    /**
     * Saves [key] for the band at [forAddress], only if that band is still the chosen one when the
     * key is written: checked in the same write, so a key never lands under a band chosen meanwhile.
     * Returns false, saving nothing, when another band (or none) is chosen by then.
     */
    suspend fun saveAuthKey(key: AuthKey, forAddress: String?): Boolean {
        val sealed = KeyVault.seal(key.toHex())
        var saved = false
        context.bandDataStore.edit { prefs ->
            saved = forAddress != null && forAddress.equals(prefs[ADDRESS], ignoreCase = true)
            if (saved) prefs[SEALED_KEY] = sealed
        }
        return saved
    }

    suspend fun setKeepConnected(on: Boolean) {
        context.bandDataStore.edit { it[KEEP_CONNECTED] = on }
    }

    /** Forgets the band's key (after erase and unpair). */
    suspend fun clearAuthKey() {
        context.bandDataStore.edit { it.remove(SEALED_KEY) }
    }

    private companion object {
        val ADDRESS = stringPreferencesKey("address")
        val NAME = stringPreferencesKey("name")
        val SEALED_KEY = stringPreferencesKey("auth_key_sealed")
        val KEEP_CONNECTED = booleanPreferencesKey("keep_connected")
    }
}
