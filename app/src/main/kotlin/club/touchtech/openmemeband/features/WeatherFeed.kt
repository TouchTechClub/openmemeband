package club.touchtech.openmemeband.features

import android.content.Context
import androidx.annotation.StringRes
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.BandConnection
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.CurrentWeather
import club.touchtech.openmemeband.protocol.features.DailyWeather
import club.touchtech.openmemeband.protocol.features.HourlyWeather
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.Weather
import club.touchtech.openmemeband.protocol.features.WeatherLocation
import club.touchtech.openmemeband.protocol.features.WeatherMeta
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** What we last fetched, in the shape the band wants. */
data class WeatherSnapshot(
    val place: WeatherPlace,
    val fetchedAt: Instant,
    val current: CurrentWeather,
    val daily: List<DailyWeather>,
    val hourly: List<HourlyWeather>,
    val offset: ZoneOffset,
)

/** Why a weather or place request failed: no answer from the server, or [detail], a short technical reason. */
data class WebError(val detail: String?) {
    fun text(context: Context): String = detail ?: context.getString(R.string.web_unreachable)

    override fun toString() = detail ?: "unreachable"

    companion object {
        fun of(e: Throwable) = WebError(
            when (e) {
                is HttpStatus -> "HTTP ${e.code}"
                is IOException -> null
                else -> e.javaClass.simpleName
            },
        )
    }
}

private class HttpStatus(val code: Int) : IOException("HTTP $code")

@StringRes
fun aqiLabelRes(category: Weather.AqiCategory): Int = when (category) {
    Weather.AqiCategory.UNKNOWN -> R.string.bandsettings_aqi_unknown
    Weather.AqiCategory.GOOD -> R.string.bandsettings_aqi_good
    Weather.AqiCategory.MODERATE -> R.string.bandsettings_aqi_moderate
    Weather.AqiCategory.UNHEALTHY_SENSITIVE -> R.string.bandsettings_aqi_unhealthy_sensitive
    Weather.AqiCategory.UNHEALTHY -> R.string.bandsettings_aqi_unhealthy
    Weather.AqiCategory.VERY_UNHEALTHY -> R.string.bandsettings_aqi_very_unhealthy
    Weather.AqiCategory.HAZARDOUS -> R.string.bandsettings_aqi_hazardous
}

/**
 * Weather for the band, from Open-Meteo (free, no key): forecast, current conditions and AQI.
 * One location, ours; leftovers from other apps are removed from the band so it stops asking for them.
 * In follow mode that location is wherever the phone was last found (see [follow]).
 */
class WeatherFeed(
    private val context: Context,
    private val connection: BandConnection,
    private val scope: CoroutineScope,
    private val settings: () -> FeatureState,
    private val update: ((FeatureState) -> FeatureState) -> Unit,
    /** The band's language, for the air-quality words it shows. */
    private val bandLocale: () -> Locale,
) {
    private val _snapshot = MutableStateFlow<WeatherSnapshot?>(null)
    val snapshot: StateFlow<WeatherSnapshot?> = _snapshot.asStateFlow()

    private val _lastError = MutableStateFlow<WebError?>(null)
    val lastError: StateFlow<WebError?> = _lastError.asStateFlow()

    private val fetchLock = Mutex()
    private var pushes = 0
    private var requests = 0
    private var moves = 0

    private val location: WeatherLocation?
        get() = settings().weatherPlace?.let { WeatherLocation(codeFor(it), it.name.take(40)) }

    /** Last time a band request made us push, per code; a safety net against request/push loops. */
    private val lastAnswered = HashMap<String, Long>()

    /** After login: units, then tidy the band's location list (answered in [onBand]). */
    fun onReady() {
        if (!settings().weatherOn || settings().weatherPlace == null) return
        connection.send(Weather.setPrefs(settings().fahrenheit), "weather units")
        connection.send(Weather.locationsRequest(), "weather locations request")
    }

    fun onBand(event: Incoming) {
        when (event) {
            is Incoming.WeatherLocations -> tidyLocations(event)
            is Incoming.WeatherRequest -> {
                requests++
                val code = event.location.code
                if (code != location?.code) return LogBook.i("Band asked weather for a location that isn't ours")
                val now = System.currentTimeMillis()
                if (now - (lastAnswered[code] ?: 0L) < MIN_ANSWER_GAP_MS) return
                lastAnswered[code] = now
                scope.launch { pushFresh() }
            }
            else -> Unit
        }
    }

    private fun tidyLocations(event: Incoming.WeatherLocations) {
        val ours = location ?: return
        if (!settings().weatherOn) return
        if (event.status == 1) {
            LogBook.i("Band keeps a single weather location")
            connection.send(Weather.addLocation(ours), "weather location add")
        } else {
            val others = event.locations.filter { it.code != ours.code }
            if (others.isNotEmpty()) connection.send(Weather.removeLocations(others), "remove ${others.size} other weather locations")
            if (event.locations.none { it.code == ours.code }) connection.send(Weather.addLocation(ours), "weather location add")
            connection.send(Weather.setLocations(listOf(ours)), "weather location order")
        }
        scope.launch { pushFresh() }
    }

    /** Fetches if what we have is old, then sends current, daily and hourly. */
    suspend fun pushFresh(force: Boolean = false) {
        if (!settings().weatherOn) return
        val moved = follow()
        if (moved != null) {
            // The place change redoes the band setup (FeatureHub), which pushes this fetch.
            fetchLock.withLock { fetch(moved) }
            return
        }
        val place = settings().weatherPlace ?: return
        val snap = fetchLock.withLock {
            val have = _snapshot.value
            if (!force && have != null && have.place == place && have.fetchedAt.isAfter(Instant.now().minusSeconds(MAX_AGE_S))) {
                have
            } else {
                fetch(place)
            }
        } ?: return
        push(snap, force)
    }

    /**
     * Follow mode: if the phone's last known rough position is [MOVE_KM] or more from the saved
     * place, saves the new place and returns it. A last-known fix up to 2 h old is used; older, it
     * asks for one new rough fix. While the app is closed Android only answers if location is
     * allowed all the time.
     */
    private suspend fun follow(): WeatherPlace? {
        val s = settings()
        if (!s.weatherFollow) return null
        val fix = PhoneLocation.roughFix(context, maxAgeMs = FOLLOW_FIX_AGE_MS, wait = true) ?: return null
        val old = s.weatherPlace
        if (old != null && PhoneLocation.distanceKm(old, fix) < MOVE_KM) return null
        val place = PhoneLocation.placeFor(context, fix)
        if (place == old) return null
        moves++
        LogBook.i("Weather place follows the phone: moved")
        update { if (it.weatherFollow) it.copy(weatherPlace = place) else it }
        return place
    }

    @Volatile private var lastPushed: Pair<WeatherSnapshot, Long>? = null

    private fun push(snap: WeatherSnapshot, force: Boolean) {
        val ours = location ?: return
        if (!connection.isReady) return
        // The band's own request and our location setup both land right after login; send once.
        val now = System.currentTimeMillis()
        val last = lastPushed
        if (!force && last != null && last.first === snap && now - last.second < REPEAT_GAP_MS) return
        lastPushed = snap to now
        val meta = WeatherMeta(OffsetDateTime.ofInstant(snap.fetchedAt, snap.offset), ours, isCurrentLocation = settings().weatherFollow)
        val words = AppLocales.forLocale(context, bandLocale())
        fun aqiLabel(aqi: Int?) = words.getString(aqiLabelRes(Weather.aqiCategory(aqi)))
        val current = snap.current.copy(aqiLabel = aqiLabel(snap.current.aqi))
        val daily = snap.daily.map { it.copy(aqiLabel = aqiLabel(it.aqi)) }
        val ok = connection.send(Weather.current(meta, current), "weather now") &&
            connection.send(Weather.daily(meta, daily), "weather daily (${snap.daily.size})") &&
            connection.send(Weather.hourly(meta, snap.hourly), "weather hourly (${snap.hourly.size})")
        if (ok) pushes++
    }

    private suspend fun fetch(place: WeatherPlace): WeatherSnapshot? = withContext(Dispatchers.IO) {
        runCatching {
            val lat = "%.4f".format(Locale.ROOT, place.latitude)
            val lon = "%.4f".format(Locale.ROOT, place.longitude)
            val forecast = JSONObject(
                get(
                    "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                        "&current=temperature_2m,relative_humidity_2m,weather_code,wind_speed_10m,wind_direction_10m,surface_pressure,uv_index,is_day" +
                        "&hourly=temperature_2m,weather_code&daily=weather_code,temperature_2m_max,temperature_2m_min,sunrise,sunset" +
                        "&timezone=auto&forecast_days=7&forecast_hours=25&past_hours=1&wind_speed_unit=ms&timeformat=unixtime",
                ),
            )
            val aqi = runCatching {
                JSONObject(get("https://air-quality-api.open-meteo.com/v1/air-quality?latitude=$lat&longitude=$lon&current=us_aqi"))
                    .getJSONObject("current").optDouble("us_aqi").takeIf { !it.isNaN() }?.roundToInt()
            }.getOrNull()
            parse(place, forecast, aqi)
        }.onSuccess {
            _lastError.value = null
            LogBook.i("Weather fetched: ${it.daily.size} days, ${it.hourly.size} hours, aqi ${it.current.aqi != null}")
        }.onFailure {
            _lastError.value = WebError.of(it)
            LogBook.w("Weather fetch failed", it)
        }.getOrNull()?.also { _snapshot.value = it }
    }

    private fun parse(place: WeatherPlace, json: JSONObject, aqi: Int?): WeatherSnapshot {
        val offset = ZoneOffset.ofTotalSeconds(json.optInt("utc_offset_seconds", 0))
        val cur = json.getJSONObject("current")
        val current = CurrentWeather(
            condition = Weather.conditionFromWmo(cur.getInt("weather_code")),
            temperatureC = cur.getDouble("temperature_2m").roundToInt(),
            humidityPercent = cur.optDouble("relative_humidity_2m", 0.0).roundToInt(),
            windBeaufort = Weather.beaufort(cur.optDouble("wind_speed_10m", 0.0)),
            windDirectionDegrees = cur.optDouble("wind_direction_10m", 0.0).roundToInt(),
            uvIndex = cur.optDouble("uv_index", 0.0).roundToInt(),
            aqi = aqi,
            aqiLabel = Weather.aqiLabel(aqi),
            pressurePa = cur.optDouble("surface_pressure").takeIf { !it.isNaN() }?.let { (it * 100).toFloat() },
        )

        val d = json.getJSONObject("daily")
        val codes = d.getJSONArray("weather_code")
        val daily = (0 until codes.length()).map { i ->
            val code = Weather.conditionFromWmo(codes.getInt(i))
            DailyWeather(
                dayCondition = code,
                nightCondition = code,
                maxC = d.getJSONArray("temperature_2m_max").getDouble(i).roundToInt(),
                minC = d.getJSONArray("temperature_2m_min").getDouble(i).roundToInt(),
                sunrise = d.optJSONArray("sunrise")?.optLong(i)?.takeIf { it > 0 }?.let { OffsetDateTime.ofInstant(Instant.ofEpochSecond(it), offset) },
                sunset = d.optJSONArray("sunset")?.optLong(i)?.takeIf { it > 0 }?.let { OffsetDateTime.ofInstant(Instant.ofEpochSecond(it), offset) },
                aqi = if (i == 0) aqi else null,
                aqiLabel = Weather.aqiLabel(if (i == 0) aqi else null),
            )
        }

        val h = json.getJSONObject("hourly")
        val times = h.getJSONArray("time")
        // The request includes the past hour because at offsets like -3:30 the server's "current" hour can be the next one.
        val thisHour = LocalDateTime.now(offset).withMinute(0).withSecond(0).withNano(0).toEpochSecond(offset)
        val start = (0 until times.length()).firstOrNull { times.getLong(it) >= thisHour } ?: 0
        val hourly = (start until minOf(start + 23, times.length())).map { i ->
            HourlyWeather(
                condition = Weather.conditionFromWmo(h.getJSONArray("weather_code").getInt(i)),
                temperatureC = h.getJSONArray("temperature_2m").getDouble(i).roundToInt(),
            )
        }
        return WeatherSnapshot(place, Instant.now(), current, daily, hourly, offset)
    }

    fun report(): List<String> = listOf(
        "Weather on: ${settings().weatherOn}, place set: ${settings().weatherPlace != null}, follow: ${settings().weatherFollow} (moves $moves), °F: ${settings().fahrenheit}; " +
            "band requests: $requests, pushes: $pushes, last fetch: ${_snapshot.value?.fetchedAt ?: "-"}, last error: ${_lastError.value ?: "-"}",
    )

    companion object {
        private const val MIN_ANSWER_GAP_MS = 60_000L
        private const val REPEAT_GAP_MS = 30_000L
        private const val FOLLOW_FIX_AGE_MS = 2 * 3600_000L
        private const val MOVE_KM = 5f

        /**
         * A new code per place, so changing city makes the band drop the old entry (and its name)
         * instead of keeping it under the same key.
         */
        fun codeFor(place: WeatherPlace): String =
            "omb:" + Integer.toHexString("%.3f,%.3f".format(Locale.ROOT, place.latitude, place.longitude).hashCode())
        private const val MAX_AGE_S = 30 * 60L

        /** City search for the settings screen. Returns at most 8 places. */
        suspend fun search(query: String): List<WeatherPlace> = withContext(Dispatchers.IO) {
            val q = URLEncoder.encode(query.trim(), "UTF-8")
            val json = JSONObject(get("https://geocoding-api.open-meteo.com/v1/search?name=$q&count=8&format=json"))
            val results = json.optJSONArray("results") ?: return@withContext emptyList()
            (0 until results.length()).map { i ->
                val r = results.getJSONObject(i)
                val label = listOfNotNull(r.optString("name").takeIf { it.isNotBlank() }, r.optString("admin1").takeIf { it.isNotBlank() }, r.optString("country").takeIf { it.isNotBlank() })
                    .distinct().joinToString(", ")
                WeatherPlace(label, r.getDouble("latitude"), r.getDouble("longitude"))
            }
        }

        private fun get(url: String): String {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 15_000
            conn.readTimeout = 15_000
            conn.setRequestProperty("User-Agent", "OpenMemeBand")
            try {
                val code = conn.responseCode
                if (code != 200) throw HttpStatus(code)
                return conn.inputStream.bufferedReader().use { it.readText() }
            } finally {
                conn.disconnect()
            }
        }
    }
}
