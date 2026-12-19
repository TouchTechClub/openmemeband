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
        val key = prefs[SEALED_KEY]
            ?.let(KeyVault::open)
            ?.let { (AuthKey.parse(it) as? AuthKey.ParseResult.Valid)?.key }
        BandSettings(band, key, prefs[KEEP_CONNECTED] == true)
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

    suspend fun saveAuthKey(key: AuthKey) {
        val sealed = KeyVault.seal(key.toHex())
        context.bandDataStore.edit { it[SEALED_KEY] = sealed }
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
