package club.touchtech.openmemeband.ui.components

import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Remembered locale-aware clock formatter honouring Android's 12/24-hour system preference.
 * Recomputed only when the system 24-hour setting or Compose locale changes.
 */
@Composable
fun rememberTimeFormatter(): DateTimeFormatter {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val h24 = DateFormat.is24HourFormat(context)
    return remember(h24, locale) {
        val pattern = DateFormat.getBestDateTimePattern(locale, if (h24) "Hm" else "hm")
        DateTimeFormatter.ofPattern(pattern, locale)
    }
}

/** Formats [time] in the phone's 12/24-hour clock style and UI locale. */
@Composable
fun formatClockTime(time: LocalTime): String = rememberTimeFormatter().format(time)

/** Formats [epochSeconds] as local time of day in the phone's 12/24-hour clock style and UI locale. */
@Composable
fun formatClockTime(epochSeconds: Long, zone: ZoneId = ZoneId.systemDefault()): String =
    rememberTimeFormatter().format(Instant.ofEpochSecond(epochSeconds).atZone(zone))

/** Formats [minuteOfDay] (0..1439) in the phone's 12/24-hour clock style and UI locale. */
@Composable
fun formatClockMinute(minuteOfDay: Int): String =
    formatClockTime(LocalTime.of(minuteOfDay / 60 % 24, minuteOfDay % 60))
