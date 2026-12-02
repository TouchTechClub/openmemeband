package club.touchtech.openmemeband.features

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import android.os.Looper
import android.os.SystemClock
import club.touchtech.openmemeband.R
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.roundToLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The phone's rough position, for the weather place only. Coordinates are rounded to about a
 * kilometre before anything else sees them, and never go to the logs.
 */
object PhoneLocation {

    /** Coarse is enough; fine (granted for workout GPS) works too. */
    fun allowed(context: Context): Boolean =
        granted(context, Manifest.permission.ACCESS_COARSE_LOCATION) || granted(context, Manifest.permission.ACCESS_FINE_LOCATION)

    /** "Allow all the time": following keeps up while the app is closed. */
    fun allowedInBackground(context: Context): Boolean =
        allowed(context) && granted(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION)

    /**
     * A rough fix: the newest last-known location if it is younger than [maxAgeMs], else (with
     * [wait]) a new one, else a last-known one up to a day old. Null without permission or a fix.
     */
    suspend fun roughFix(context: Context, maxAgeMs: Long, wait: Boolean): Location? {
        if (!allowed(context)) return null
        val lm = context.getSystemService(LocationManager::class.java) ?: return null
        val last = lastKnown(lm)
        if (last != null && ageMs(last) <= maxAgeMs) return last
        if (wait) current(lm)?.let { return it }
        return last?.takeIf { ageMs(it) <= STALE_MS }
    }

    /**
     * A place for a fix: rounded coordinates and a city name from the phone's Geocoder.
     * Without a Geocoder, or when it finds nothing, the name is "Current location".
     */
    suspend fun placeFor(context: Context, fix: Location): WeatherPlace {
        val lat = round(fix.latitude)
        val lon = round(fix.longitude)
        val name = runCatching { cityName(context, lat, lon) }.getOrNull()
        return WeatherPlace(name ?: context.getString(R.string.bandsettings_place_current_fallback), lat, lon)
    }

    /** Kilometres between a place and a fix. */
    fun distanceKm(place: WeatherPlace, fix: Location): Float {
        val out = FloatArray(1)
        Location.distanceBetween(place.latitude, place.longitude, fix.latitude, fix.longitude, out)
        return out[0] / 1000f
    }

    private fun granted(context: Context, permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun ageMs(location: Location) = (SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos) / 1_000_000

    /** Two decimals: about 1 km, plenty for weather. */
    private fun round(degrees: Double) = (degrees * 100).roundToLong() / 100.0

    private fun providers(lm: LocationManager): List<String> = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationManager.FUSED_PROVIDER)
        add(LocationManager.NETWORK_PROVIDER)
        add(LocationManager.GPS_PROVIDER)
        add(LocationManager.PASSIVE_PROVIDER)
    }.filter { p -> runCatching { p in lm.allProviders }.getOrDefault(false) }

    // Callers check the permission first; a revoked one surfaces as a SecurityException, caught below.
    @SuppressLint("MissingPermission")
    private fun lastKnown(lm: LocationManager): Location? =
        providers(lm)
            // A coarse-only app may be refused a provider (GPS before Android 12).
            .mapNotNull { p -> runCatching { lm.getLastKnownLocation(p) }.getOrNull() }
            .maxByOrNull { it.elapsedRealtimeNanos }

    /** One new fix from the first enabled provider, or null after [FIX_TIMEOUT_MS]. */
    @SuppressLint("MissingPermission")
    private suspend fun current(lm: LocationManager): Location? {
        val provider = providers(lm).firstOrNull { it != LocationManager.PASSIVE_PROVIDER && runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
            ?: return null
        return withTimeoutOrNull(FIX_TIMEOUT_MS) {
            suspendCancellableCoroutine { cont ->
                runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        val cancel = CancellationSignal()
                        cont.invokeOnCancellation { cancel.cancel() }
                        lm.getCurrentLocation(provider, cancel, { it.run() }) { if (cont.isActive) cont.resume(it) }
                    } else {
                        val listener = LocationListener { if (cont.isActive) cont.resume(it) }
                        cont.invokeOnCancellation { lm.removeUpdates(listener) }
                        @Suppress("DEPRECATION") // getCurrentLocation is API 30+
                        lm.requestSingleUpdate(provider, listener, Looper.getMainLooper())
                    }
                }.onFailure { if (cont.isActive) cont.resume(null) }
            }
        }
    }

    /** "City, region, country", as the city search shows places; null when the Geocoder can't say. */
    private suspend fun cityName(context: Context, lat: Double, lon: Double): String? {
        if (!Geocoder.isPresent()) return null
        val geocoder = Geocoder(context, Locale.getDefault())
        val address: Address? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            withTimeoutOrNull(GEOCODE_TIMEOUT_MS) {
                suspendCancellableCoroutine { cont ->
                    geocoder.getFromLocation(
                        lat,
                        lon,
                        1,
                        object : Geocoder.GeocodeListener {
                            override fun onGeocode(addresses: MutableList<Address>) {
                                if (cont.isActive) cont.resume(addresses.firstOrNull())
                            }

                            override fun onError(errorMessage: String?) {
                                if (cont.isActive) cont.resume(null)
                            }
                        },
                    )
                }
            }
        } else {
            withTimeoutOrNull(GEOCODE_TIMEOUT_MS) {
                runInterruptible(Dispatchers.IO) {
                    @Suppress("DEPRECATION") // the listener overload is API 33+
                    geocoder.getFromLocation(lat, lon, 1)?.firstOrNull()
                }
            }
        }
        address ?: return null
        val city = address.locality ?: address.subAdminArea ?: address.adminArea
        return listOfNotNull(city, address.adminArea, address.countryName)
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString(", ")
            .takeIf { it.isNotBlank() }
    }

    private const val FIX_TIMEOUT_MS = 20_000L
    private const val GEOCODE_TIMEOUT_MS = 10_000L
    private const val STALE_MS = 24 * 3600_000L
}
