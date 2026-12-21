package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A weather location on the band. [code] is an opaque key the band files data under. */
public data class WeatherLocation(val code: String, val name: String)

/** Who published the data, and for which band location. */
public data class WeatherMeta(val publishedAt: OffsetDateTime, val location: WeatherLocation, val isCurrentLocation: Boolean)

public data class CurrentWeather(
    /** Band condition code 0–33 (see [Weather.MAX_CONDITION]). */
    val condition: Int,
    val temperatureC: Int,
    val humidityPercent: Int,
    val windBeaufort: Int,
    val windDirectionDegrees: Int,
    val uvIndex: Int,
    val aqi: Int?,
    val aqiLabel: String,
    val pressurePa: Float?,
)

public data class DailyWeather(
    val dayCondition: Int,
    val nightCondition: Int,
    val maxC: Int,
    val minC: Int,
    val sunrise: OffsetDateTime?,
    val sunset: OffsetDateTime?,
    val aqi: Int?,
    val aqiLabel: String,
)

public data class HourlyWeather(val condition: Int, val temperatureC: Int)

/** Weather service, type 10, Command field 12. See docs/protocol/spec-weather-music-schedule.md §1. */
public object Weather {
    public const val MAX_CONDITION: Int = 33
    private const val CELSIUS = "℃"
    private val STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssxxx", Locale.ROOT)

    /** 10/0 */
    public fun current(meta: WeatherMeta, w: CurrentWeather): ByteArray {
        val body = ProtoWriter()
            .message(1, meta(meta))
            .uint(2, w.condition.coerceIn(0, MAX_CONDITION))
            .message(3, unitValue(CELSIUS, w.temperatureC))
            .message(4, unitValue("%", w.humidityPercent))
            .message(5, unitValue(w.windDirectionDegrees.toString(), w.windBeaufort))
            .message(6, unitValue("", w.uvIndex))
            .message(7, unitValue(w.aqiLabel, w.aqi ?: 0))
            .message(8, ProtoWriter())
        if (w.pressurePa != null) body.float(9, w.pressurePa)
        return weatherCommand(SUB_CURRENT) { message(F_CURRENT, body) }
    }

    /** 10/1: entry 0 is today. */
    public fun daily(meta: WeatherMeta, days: List<DailyWeather>): ByteArray {
        val entries = ProtoWriter()
        days.take(MAX_DAYS).forEach { d ->
            entries.message(
                1,
                ProtoWriter()
                    .message(1, unitValue(d.aqiLabel, d.aqi ?: 0))
                    .message(2, range(d.dayCondition.coerceIn(0, MAX_CONDITION), d.nightCondition.coerceIn(0, MAX_CONDITION)))
                    .message(3, range(d.maxC, d.minC))
                    .string(4, CELSIUS)
                    .message(5, ProtoWriter().string(1, d.sunrise?.let(STAMP::format).orEmpty()).string(2, d.sunset?.let(STAMP::format).orEmpty())),
            )
        }
        return weatherCommand(SUB_DAILY) { message(F_FORECAST, ProtoWriter().message(1, meta(meta)).message(2, entries)) }
    }

    /** 10/2: entry 0 is the current hour. */
    public fun hourly(meta: WeatherMeta, hours: List<HourlyWeather>): ByteArray {
        val entries = ProtoWriter()
        hours.take(MAX_HOURS).forEach { h ->
            entries.message(
                1,
                ProtoWriter()
                    .message(1, unitValue("Unknown", 0))
                    .message(2, range(0, h.condition.coerceIn(0, MAX_CONDITION)))
                    .message(3, range(0, h.temperatureC))
                    .string(4, CELSIUS),
            )
        }
        return weatherCommand(SUB_HOURLY) { message(F_FORECAST, ProtoWriter().message(1, meta(meta)).message(2, entries)) }
    }

    /** 10/10: the band converts to °F itself for display. */
    public fun setPrefs(fahrenheit: Boolean): ByteArray =
        weatherCommand(SUB_SET_PREFS) { message(F_PREFS, ProtoWriter().uint(1, if (fahrenheit) 2 else 1)) }

    /** 10/5: asks for the band's location list. */
    public fun locationsRequest(): ByteArray = weatherCommand(SUB_GET_LOCATIONS) {}

    /** 10/7 */
    public fun addLocation(location: WeatherLocation): ByteArray =
        weatherCommand(SUB_ADD_LOCATION) { message(F_LOCATION, location(location)) }

    /** 10/8 */
    public fun removeLocations(locations: List<WeatherLocation>): ByteArray =
        weatherCommand(SUB_REMOVE_LOCATIONS) { message(F_LOCATIONS, locationList(locations)) }

    /** 10/6: display order, first is the default. */
    public fun setLocations(locations: List<WeatherLocation>): ByteArray =
        weatherCommand(SUB_SET_LOCATIONS) { message(F_LOCATIONS, locationList(locations)) }

    /**
     * Band code from a WMO weather code (what Open-Meteo and most free APIs return).
     * Our own mapping onto the band's icon set.
     */
    public fun conditionFromWmo(wmo: Int): Int = when (wmo) {
        0 -> 0
        1, 2 -> 1
        3 -> 2
        45, 48 -> 18
        51, 53, 55, 61 -> 7
        63 -> 8
        65 -> 9
        56, 57, 66, 67 -> 19
        71, 77 -> 14
        73 -> 15
        75 -> 16
        80, 81 -> 3
        82 -> 10
        85, 86 -> 13
        95 -> 4
        96, 99 -> 5
        else -> 1
    }

    /** Beaufort force from wind speed in m/s. */
    public fun beaufort(metresPerSecond: Double): Int {
        val limits = doubleArrayOf(0.5, 1.6, 3.4, 5.5, 8.0, 10.8, 13.9, 17.2, 20.8, 24.5, 28.5, 32.7)
        return limits.indexOfFirst { metresPerSecond < it }.let { if (it < 0) 12 else it }
    }

    /** US EPA AQI categories. */
    public enum class AqiCategory {
        UNKNOWN,
        GOOD,
        MODERATE,
        UNHEALTHY_SENSITIVE,
        UNHEALTHY,
        VERY_UNHEALTHY,
        HAZARDOUS,
    }

    /** US EPA category for an AQI value. */
    public fun aqiCategory(aqi: Int?): AqiCategory = when {
        aqi == null -> AqiCategory.UNKNOWN
        aqi <= 50 -> AqiCategory.GOOD
        aqi <= 100 -> AqiCategory.MODERATE
        aqi <= 150 -> AqiCategory.UNHEALTHY_SENSITIVE
        aqi <= 200 -> AqiCategory.UNHEALTHY
        aqi <= 300 -> AqiCategory.VERY_UNHEALTHY
        else -> AqiCategory.HAZARDOUS
    }

    /** US EPA category name for an AQI value (English wire default). */
    public fun aqiLabel(aqi: Int?): String = when (aqiCategory(aqi)) {
        AqiCategory.UNKNOWN -> "Unknown"
        AqiCategory.GOOD -> "Good"
        AqiCategory.MODERATE -> "Moderate"
        AqiCategory.UNHEALTHY_SENSITIVE -> "Unhealthy for sensitive groups"
        AqiCategory.UNHEALTHY -> "Unhealthy"
        AqiCategory.VERY_UNHEALTHY -> "Very unhealthy"
        AqiCategory.HAZARDOUS -> "Hazardous"
    }

    private fun meta(m: WeatherMeta) = ProtoWriter()
        .string(1, STAMP.format(m.publishedAt))
        .string(2, m.location.name)
        .string(3, m.location.name)
        .string(4, m.location.code)
        .bool(5, m.isCurrentLocation)

    private fun unitValue(unit: String, value: Int) = ProtoWriter().string(1, unit).sint(2, value)

    private fun range(from: Int, to: Int) = ProtoWriter().sint(1, from).sint(2, to)

    private fun location(l: WeatherLocation) = ProtoWriter().string(1, l.code).string(2, l.name)

    private fun locationList(list: List<WeatherLocation>) = ProtoWriter().apply { list.forEach { message(1, location(it)) } }

    private inline fun weatherCommand(subtype: Int, body: ProtoWriter.() -> Unit): ByteArray =
        ProtoWriter().uint(1, TYPE).uint(2, subtype).message(F_COMMAND, ProtoWriter().apply(body)).toByteArray()

    private const val MAX_DAYS = 7
    private const val MAX_HOURS = 23

    internal const val TYPE = 10
    internal const val F_COMMAND = 12
    internal const val SUB_CURRENT = 0
    internal const val SUB_DAILY = 1
    internal const val SUB_HOURLY = 2
    internal const val SUB_REQUEST = 3
    internal const val SUB_GET_LOCATIONS = 5
    internal const val SUB_SET_LOCATIONS = 6
    internal const val SUB_ADD_LOCATION = 7
    internal const val SUB_REMOVE_LOCATIONS = 8
    internal const val SUB_SET_PREFS = 10
    internal const val F_CURRENT = 1
    internal const val F_FORECAST = 2
    internal const val F_LOCATIONS = 4
    internal const val F_LOCATION = 5
    internal const val F_PREFS = 6
}

public enum class PlayState(internal val wire: Int) { NOTHING(0), PLAYING(1), PAUSED(2) }

public data class NowPlaying(
    val state: PlayState,
    val volumePercent: Int,
    val title: String = "",
    val artist: String = "",
    val positionSeconds: Int = 0,
    val durationSeconds: Int = 0,
)

/** Music control, type 18, Command field 20. See the spec §2. */
public object Music {
    public const val KEY_PLAY: Int = 0
    public const val KEY_PAUSE: Int = 1
    public const val KEY_TOGGLE: Int = 2
    public const val KEY_PREVIOUS: Int = 3
    public const val KEY_NEXT: Int = 4
    public const val KEY_VOLUME: Int = 5

    /** 18/1: the reply to the band's 18/0, and the push whenever anything changes. */
    public fun nowPlaying(np: NowPlaying): ByteArray {
        val info = ProtoWriter().uint(1, np.state.wire).uint(2, np.volumePercent.coerceIn(0, 100))
        if (np.state != PlayState.NOTHING) {
            info.string(3, "")
                .string(4, Alerts.clip(np.title, Alerts.MAX_TITLE_BYTES * 2))
                .string(5, Alerts.clip(np.artist, Alerts.MAX_TITLE_BYTES * 2))
                .uint(6, np.positionSeconds.coerceAtLeast(0))
                .uint(7, np.durationSeconds.coerceAtLeast(0))
        }
        return ProtoWriter().uint(1, TYPE).uint(2, SUB_INFO).message(F_COMMAND, ProtoWriter().message(1, info)).toByteArray()
    }

    internal const val TYPE = 18
    internal const val F_COMMAND = 20
    internal const val SUB_REQUEST = 0
    internal const val SUB_INFO = 1
    internal const val SUB_KEY = 2
}
