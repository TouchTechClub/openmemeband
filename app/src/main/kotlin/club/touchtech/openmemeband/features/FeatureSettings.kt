package club.touchtech.openmemeband.features

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** Where the weather comes from. */
data class WeatherPlace(val name: String, val latitude: Double, val longitude: Double)

data class FeatureState(
    val notificationsOn: Boolean = false,
    /** Packages whose notifications go to the band. Empty means none. */
    val allowedApps: Set<String> = emptySet(),
    val skipWhenScreenOn: Boolean = false,
    /** Clearing a notification on the band also clears it on the phone. */
    val dismissOnPhone: Boolean = true,
    val callsOn: Boolean = false,
    val findPhoneOn: Boolean = true,
    val silentSyncOn: Boolean = false,
    val musicOn: Boolean = true,
    val weatherOn: Boolean = false,
    /** Null: use the phone's last known location. */
    val weatherPlace: WeatherPlace? = null,
    val fahrenheit: Boolean = false,
)

private val Context.featureStore: DataStore<Preferences> by preferencesDataStore(name = "features")

class FeatureSettings(private val context: Context) {

    val state: Flow<FeatureState> = context.featureStore.data.map(::read)

    suspend fun current(): FeatureState = state.first()

    suspend fun update(change: (FeatureState) -> FeatureState) {
        context.featureStore.edit { p ->
            val old = read(p)
            val new = change(old)
            p[NOTIFICATIONS] = new.notificationsOn
            p[ALLOWED] = new.allowedApps
            p[SKIP_SCREEN_ON] = new.skipWhenScreenOn
            p[DISMISS_ON_PHONE] = new.dismissOnPhone
            p[CALLS] = new.callsOn
            p[FIND_PHONE] = new.findPhoneOn
            p[SILENT] = new.silentSyncOn
            p[MUSIC] = new.musicOn
            p[WEATHER] = new.weatherOn
            if (new.weatherPlace != null) p[PLACE] = encodePlace(new.weatherPlace) else p.remove(PLACE)
            p[FAHRENHEIT] = new.fahrenheit
        }
    }

    private fun read(p: Preferences) = FeatureState(
        notificationsOn = p[NOTIFICATIONS] == true,
        allowedApps = p[ALLOWED].orEmpty(),
        skipWhenScreenOn = p[SKIP_SCREEN_ON] == true,
        dismissOnPhone = p[DISMISS_ON_PHONE] != false,
        callsOn = p[CALLS] == true,
        findPhoneOn = p[FIND_PHONE] != false,
        silentSyncOn = p[SILENT] == true,
        musicOn = p[MUSIC] != false,
        weatherOn = p[WEATHER] == true,
        weatherPlace = p[PLACE]?.let(::decodePlace),
        fahrenheit = p[FAHRENHEIT] == true,
    )

    private fun encodePlace(place: WeatherPlace) = "${place.latitude};${place.longitude};${place.name}"

    private fun decodePlace(raw: String): WeatherPlace? {
        val parts = raw.split(';', limit = 3)
        if (parts.size != 3) return null
        return WeatherPlace(parts[2], parts[0].toDoubleOrNull() ?: return null, parts[1].toDoubleOrNull() ?: return null)
    }

    private companion object {
        val NOTIFICATIONS = booleanPreferencesKey("notifications")
        val ALLOWED = stringSetPreferencesKey("allowed_apps")
        val SKIP_SCREEN_ON = booleanPreferencesKey("skip_screen_on")
        val DISMISS_ON_PHONE = booleanPreferencesKey("dismiss_on_phone")
        val CALLS = booleanPreferencesKey("calls")
        val FIND_PHONE = booleanPreferencesKey("find_phone")
        val SILENT = booleanPreferencesKey("silent_sync")
        val MUSIC = booleanPreferencesKey("music")
        val WEATHER = booleanPreferencesKey("weather")
        val PLACE = stringPreferencesKey("weather_place")
        val FAHRENHEIT = booleanPreferencesKey("fahrenheit")
    }
}
