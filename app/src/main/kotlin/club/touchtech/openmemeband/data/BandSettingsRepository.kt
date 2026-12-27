package club.touchtech.openmemeband.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import club.touchtech.openmemeband.protocol.auth.AuthKey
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
        BandSettings(band, openKey(prefs[SEALED_KEY]), prefs[KEEP_CONNECTED] == true)
    }

    /** A key and the sealed text it was opened from. Not a data class, so it can't be printed by accident. */
    private class OpenedKey(val sealed: String, val key: AuthKey)

    /** The last key opened; only [openKey] touches it. */
    private var opened: OpenedKey? = null

    /**
     * The key in [sealed], opened once however many collectors [settings] has: each open is a call
     * into the Keystore. Locked, so collectors on several threads share one open. A failed open
     * isn't remembered, so the next read tries again.
     */
    @Synchronized
    private fun openKey(sealed: String?): AuthKey? {
        opened?.let { if (it.sealed == sealed) return it.key }
        opened = null
        if (sealed == null) return null
        val key = KeyVault.open(sealed)?.let { (AuthKey.parse(it) as? AuthKey.ParseResult.Valid)?.key }
        if (key != null) opened = OpenedKey(sealed, key)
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
