package club.touchtech.openmemeband.ui.today

import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import club.touchtech.openmemeband.R
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

/** 8412 → "8,412" in the phone's locale. */
fun formatInt(value: Int): String = NumberFormat.getIntegerInstance().format(value)

/** 444 → "7h 24m"; under an hour "38m". */
fun formatMinutes(minutes: Int): String = if (minutes >= 60) "${minutes / 60}h ${minutes % 60}m" else "${minutes}m"

/** Metres as kilometres with one decimal: "6.1". */
fun formatKm(metres: Int): String = "%.1f".format(Locale.getDefault(), metres / 1000.0)

/** Formats times of day the way the phone is set (24 h or AM/PM). */
class Clock(private val pattern: DateTimeFormatter, private val zone: ZoneId) {
    fun at(epochSeconds: Long): String = pattern.format(Instant.ofEpochSecond(epochSeconds).atZone(zone))

    /** Seconds since local midnight of [day]. */
    fun ofDay(day: LocalDate, seconds: Int): String = at(day.atStartOfDay(zone).toEpochSecond() + seconds)

    fun hour(hour: Int): String = pattern.format(LocalTime.of(hour.coerceIn(0, 23), 0))
}

@Composable
fun rememberClock(): Clock {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val h24 = DateFormat.is24HourFormat(context)
    return remember(h24, locale) {
        Clock(DateTimeFormatter.ofPattern(if (h24) "HH:mm" else "h:mm a", locale), ZoneId.systemDefault())
    }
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
        else -> DateTimeFormatter.ofPattern("EEE d MMM", locale).format(day)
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

/** "24–30 Nov", or "29 Sep – 5 Oct" across months, in the phone's language. */
@Composable
fun dateRange(first: LocalDate, last: LocalDate): String {
    val locale = LocalConfiguration.current.locales[0]
    val dayMonth = DateTimeFormatter.ofPattern("d MMM", locale)
    return if (first.month == last.month) {
        stringResource(R.string.today_day_range, first.dayOfMonth.toString(), dayMonth.format(last))
    } else {
        stringResource(R.string.today_date_range, dayMonth.format(first), dayMonth.format(last))
    }
}

/** "October 2026". */
@Composable
fun monthName(first: LocalDate): String = DateTimeFormatter.ofPattern("LLLL yyyy", LocalConfiguration.current.locales[0]).format(first)
