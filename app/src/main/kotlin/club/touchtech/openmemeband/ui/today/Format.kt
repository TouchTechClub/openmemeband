package club.touchtech.openmemeband.ui.today

import android.icu.text.DateIntervalFormat
import android.icu.util.DateInterval
import android.icu.util.TimeZone
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.UnitSystem
import club.touchtech.openmemeband.features.Units
import club.touchtech.openmemeband.ui.LocalUnits
import club.touchtech.openmemeband.ui.components.rememberTimeFormatter
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

/** 8412 → "8,412" in the active UI locale. */
@Composable
fun formatInt(value: Int): String = NumberFormat.getIntegerInstance(LocalConfiguration.current.locales[0]).format(value)

/** 444 → "7h 24m"; under an hour "38m", using localized duration strings. */
@Composable
fun formatMinutes(minutes: Int): String =
    if (minutes >= 60) stringResource(R.string.trends_dur_hm, minutes / 60, minutes % 60) else stringResource(R.string.trends_dur_m, minutes)

/** Metres as kilometres or miles with one decimal and unit: "6.1 km" or "3.8 mi". */
@Composable
fun formatDistance(metres: Int, system: UnitSystem = LocalUnits.current.system): String {
    val locale = LocalConfiguration.current.locales[0]
    val formatted = Units.formatDistance(metres, system, decimals = 1, locale = locale)
    return stringResource(if (system == UnitSystem.IMPERIAL) R.string.today_mi else R.string.today_km, formatted)
}

/** Formats times of day the way the phone is set (24 h or AM/PM). */
class Clock(private val pattern: DateTimeFormatter, private val zone: ZoneId) {
    fun at(epochSeconds: Long): String = pattern.format(Instant.ofEpochSecond(epochSeconds).atZone(zone))

    /** Seconds since local midnight of [day]. */
    fun ofDay(day: LocalDate, seconds: Int): String = at(day.atStartOfDay(zone).toEpochSecond() + seconds)

    fun hour(hour: Int): String = pattern.format(LocalTime.of(hour.coerceIn(0, 23), 0))
}

@Composable
fun rememberClock(): Clock {
    val formatter = rememberTimeFormatter()
    return remember(formatter) { Clock(formatter, ZoneId.systemDefault()) }
}

/** "Thursday" for a day this week, otherwise a short date. */
@Composable
fun dayTitle(day: LocalDate): String {
    val locale = LocalConfiguration.current.locales[0]
    return if (!day.isBefore(LocalDate.now().minusDays(6))) {
        day.dayOfWeek.getDisplayName(TextStyle.FULL, locale)
    } else {
        DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).format(day)
    }
}

/** "Today", "Yesterday" or "Mon 24 Nov" for detail screen subtitles. */
@Composable
fun dayName(day: LocalDate): String {
    val locale = LocalConfiguration.current.locales[0]
    return when (day) {
        LocalDate.now() -> stringResource(R.string.h_today)
        LocalDate.now().minusDays(1) -> stringResource(R.string.h_yesterday)
        else -> DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "EEEdMMM"), locale).format(day)
    }
}

/** "Today, 08:40" for a reading's time. */
@Composable
fun readingTime(epochSeconds: Long, clock: Clock): String {
    val date = Instant.ofEpochSecond(epochSeconds).atZone(ZoneId.systemDefault()).toLocalDate()
    return stringResource(R.string.today_reading_at, dayName(date), clock.at(epochSeconds))
}

/** One-letter weekday labels in the phone's language. */
@Composable
fun weekdayLetter(day: LocalDate): String = day.dayOfWeek.getDisplayName(TextStyle.NARROW, LocalConfiguration.current.locales[0])

/**
 * "24–30 Nov", or "29 Sep – 5 Oct" across months, the way the app's language writes it; with the
 * year when it isn't this one.
 */
@Composable
fun dateRange(first: LocalDate, last: LocalDate): String {
    val locale = LocalConfiguration.current.locales[0]
    val thisYear = LocalDate.now().year
    val skeleton = if (first.year == thisYear && last.year == thisYear) "MMMd" else "yMMMd"
    val format = remember(locale, skeleton) { DateIntervalFormat.getInstance(skeleton, locale).apply { timeZone = TimeZone.GMT_ZONE } }
    fun millis(day: LocalDate) = day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    return format.format(DateInterval(millis(first), millis(last)))
}

/** "October 2026". */
@Composable
fun monthName(first: LocalDate): String {
    val locale = LocalConfiguration.current.locales[0]
    return DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "yLLLL"), locale).format(first)
}
