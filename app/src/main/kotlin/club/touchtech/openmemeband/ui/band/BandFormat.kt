package club.touchtech.openmemeband.ui.band

import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.devices.DeviceRegistry
import club.touchtech.openmemeband.protocol.features.AlarmRepeat
import club.touchtech.openmemeband.protocol.features.BandAlarm
import club.touchtech.openmemeband.protocol.features.BandTask
import club.touchtech.openmemeband.protocol.features.TaskRepeat
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs

/** Day masks as the band uses them: bit 0 Monday … bit 6 Sunday. */
internal const val ALL_DAYS = 0x7F
internal const val WEEKDAYS = 0x1F

internal fun DayOfWeek.bit(): Int = 1 shl (value - 1)

/**
 * The band's retail name when it's a known device, by the model code it reports or else its
 * Bluetooth [name]; otherwise the raw model code, else the name.
 */
internal fun bandModelName(model: String?, name: String?): String? {
    val m = model?.trim().orEmpty()
    return DeviceRegistry.known(m, name)?.retailName ?: m.ifEmpty { null } ?: name?.trim()?.ifEmpty { null }
}

/** "…7K2F": only the last four characters of a serial are ever shown. */
internal fun serialTail(serial: String?): String? = serial?.trim()?.takeIf { it.length >= 4 }?.let { "…" + it.takeLast(4) }

/**
 * A clock time in the phone's 12/24-hour style: "06:30" or "6:30" plus the AM/PM marker, which some
 * languages put first ([markerFirst]).
 */
data class ClockText(val time: String, val amPm: String?, val markerFirst: Boolean = false) {
    override fun toString(): String = when {
        amPm == null -> time
        markerFirst -> "$amPm $time"
        else -> "$time $amPm"
    }
}

@Composable
@ReadOnlyComposable
internal fun is24Hour(): Boolean = DateFormat.is24HourFormat(LocalContext.current)

@Composable
@ReadOnlyComposable
internal fun locale(): Locale = LocalConfiguration.current.locales[0]

/** Languages that write 下午3:30, not 3:30 下午. */
private val MARKER_FIRST = setOf("zh", "ja", "ko")

internal fun clockText(hour: Int, minute: Int, is24: Boolean, locale: Locale): ClockText {
    val h = hour.coerceIn(0, 23)
    val m = minute.coerceIn(0, 59)
    if (is24) return ClockText(String.format(locale, "%02d:%02d", h, m), null)
    val time = LocalTime.of(h, m)
    return ClockText(
        time.format(DateTimeFormatter.ofPattern("h:mm", locale)),
        time.format(DateTimeFormatter.ofPattern("a", locale)),
        markerFirst = locale.language in MARKER_FIRST,
    )
}

/** "UTC +5:30", "UTC −8", "UTC +0". */
internal fun utcOffsetLabel(zone: ZoneId, at: Instant = Instant.now()): String {
    val seconds = zone.rules.getOffset(at).totalSeconds
    return "UTC " + signedHours(seconds, zeroSign = "+")
}

private fun signedHours(seconds: Int, zeroSign: String): String {
    val sign = when {
        seconds > 0 -> "+"
        seconds < 0 -> "−"
        else -> zeroSign
    }
    val h = abs(seconds) / 3600
    val m = abs(seconds) % 3600 / 60
    return if (m == 0) "$sign$h" else String.format(Locale.ROOT, "%s%d:%02d", sign, h, m)
}

/** "3:30" style difference between two zones right now, without a sign; null when equal. */
internal fun zoneDifference(zone: ZoneId, home: ZoneId, at: Instant = Instant.now()): Pair<String, Boolean>? {
    val diff = zone.rules.getOffset(at).totalSeconds - home.rules.getOffset(at).totalSeconds
    if (diff == 0) return null
    val h = abs(diff) / 3600
    val m = abs(diff) % 3600 / 60
    return String.format(Locale.ROOT, "%d:%02d", h, m) to (diff > 0)
}

/** The city part of a zone id: "Asia/Kolkata" → "Kolkata". */
internal fun zoneCity(zone: ZoneId): String = zone.id.substringAfterLast('/').replace('_', ' ')

/** The days an alarm rings on, as a mask; OTHER and ONCE have none we know of. */
internal fun BandAlarm.dayMask(): Int = when (repeat) {
    AlarmRepeat.DAILY -> ALL_DAYS
    AlarmRepeat.MON_TO_FRI -> WEEKDAYS
    AlarmRepeat.CUSTOM -> days and ALL_DAYS
    AlarmRepeat.ONCE, AlarmRepeat.OTHER -> 0
}

/** When an enabled alarm next rings, or null if it is off or we can't tell. */
internal fun BandAlarm.nextRing(now: LocalDateTime = LocalDateTime.now()): LocalDateTime? {
    if (!enabled) return null
    val time = LocalTime.of(hour.coerceIn(0, 23), minute.coerceIn(0, 59))
    val mask = dayMask()
    for (offset in 0..7) {
        val day = now.toLocalDate().plusDays(offset.toLong())
        val at = day.atTime(time)
        if (!at.isAfter(now)) continue
        val rings = when (repeat) {
            AlarmRepeat.ONCE, AlarmRepeat.OTHER -> true
            else -> mask and day.dayOfWeek.bit() != 0
        }
        if (rings) return at
    }
    return null
}

/** "Mon – Fri", "Every day", "Sat, Sun", "Once · tomorrow". OTHER gives null (a chip says it). */
@Composable
internal fun alarmRepeatText(alarm: BandAlarm): String? {
    val loc = locale()
    return when (alarm.repeat) {
        AlarmRepeat.DAILY -> stringResource(R.string.band_every_day)
        AlarmRepeat.MON_TO_FRI -> stringResource(R.string.band_mon_fri)
        AlarmRepeat.CUSTOM -> daysText(alarm.days, loc)
        AlarmRepeat.OTHER -> null
        AlarmRepeat.ONCE -> {
            val next = alarm.copy(enabled = true).nextRing()?.toLocalDate()
            val today = LocalDate.now()
            val day = when (next) {
                today -> stringResource(R.string.band_today)
                today.plusDays(1) -> stringResource(R.string.band_tomorrow)
                else -> null
            }
            if (day == null) stringResource(R.string.band_once) else stringResource(R.string.band_once_on, day)
        }
    }
}

/** "Mon, Wed, Fri" from a day mask, Monday first. */
internal fun daysText(mask: Int, locale: Locale): String =
    DayOfWeek.entries.filter { mask and it.bit() != 0 }.joinToString(", ") { it.getDisplayName(TextStyle.SHORT, locale) }

/** One-letter day labels, Monday first, in the phone's language. */
internal fun dayLetters(locale: Locale): List<String> = DayOfWeek.entries.map { it.getDisplayName(TextStyle.NARROW, locale) }

/** The next time a task's reminder fires at or after [now], or null if it has no time, or is past and doesn't repeat. */
internal fun BandTask.nextFire(now: ZonedDateTime = ZonedDateTime.now()): ZonedDateTime? {
    val first = start?.atZone(now.zone) ?: return null
    if (!first.isBefore(now)) return first
    val time = first.toLocalTime()
    return when (repeat) {
        TaskRepeat.ONCE, TaskRepeat.OTHER, TaskRepeat.NO_TIME -> null
        TaskRepeat.DAILY -> {
            val today = now.toLocalDate().atTime(time).atZone(now.zone)
            if (today.isBefore(now)) today.plusDays(1) else today
        }
        TaskRepeat.WEEKLY -> {
            val mask = if (days and ALL_DAYS == 0) first.dayOfWeek.bit() else days
            (0..7).map { now.toLocalDate().plusDays(it.toLong()).atTime(time).atZone(now.zone) }
                .firstOrNull { !it.isBefore(now) && mask and it.dayOfWeek.bit() != 0 }
        }
        TaskRepeat.MONTHLY -> {
            var month = now.toLocalDate().withDayOfMonth(1)
            repeat(24) {
                val day = first.dayOfMonth
                if (day <= month.lengthOfMonth()) {
                    val at = month.withDayOfMonth(day).atTime(time).atZone(now.zone)
                    if (!at.isBefore(now)) return at
                }
                month = month.plusMonths(1)
            }
            null
        }
        TaskRepeat.YEARLY -> {
            (0..8).asSequence().mapNotNull { y ->
                runCatching { first.toLocalDate().withYear(now.year + y).atTime(time).atZone(now.zone) }.getOrNull()
            }.firstOrNull { !it.isBefore(now) && it.dayOfMonth == first.dayOfMonth }
        }
    }
}

/** "Fri 27 Nov" style short date, with "Today" / "Tomorrow" for the next two days. */
@Composable
internal fun shortDate(date: LocalDate): String {
    val today = LocalDate.now()
    return when (date) {
        today -> stringResource(R.string.band_today)
        today.plusDays(1) -> stringResource(R.string.band_tomorrow)
        else -> {
            val pattern = if (date.year == today.year) "EEE d MMM" else "EEE d MMM yyyy"
            date.format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale(), pattern), locale()))
        }
    }
}

/** When a task rings, as a list subtitle: "Weekly · Mon, Wed, Fri · 16:00". Null for a task without a time. */
@Composable
internal fun reminderWhen(r: BandTask, longRepeat: Boolean = false): String? {
    val zone = ZoneId.systemDefault()
    val local = r.start?.atZone(zone) ?: return null
    val clock = clockText(local.hour, local.minute, is24Hour(), locale()).toString()
    val loc = locale()
    return when (r.repeat) {
        TaskRepeat.ONCE, TaskRepeat.NO_TIME -> shortDate(local.toLocalDate()) + " · " + clock
        TaskRepeat.DAILY -> stringResource(R.string.band_every_day) + " · " + clock
        TaskRepeat.WEEKLY -> {
            val mask = if (r.days and ALL_DAYS == 0) local.dayOfWeek.bit() else r.days
            if (mask and ALL_DAYS == ALL_DAYS) {
                stringResource(R.string.band_every_day) + " · " + clock
            } else {
                stringResource(R.string.band_weekly) + " · " + daysText(mask, loc) + " · " + clock
            }
        }
        TaskRepeat.MONTHLY -> {
            if (longRepeat) {
                (r.nextFire()?.let { shortDate(it.toLocalDate()) + " · " } ?: "") + clock + " · " +
                    stringResource(R.string.band_monthly_on_day, local.dayOfMonth)
            } else {
                stringResource(R.string.band_monthly_on_day_cap, local.dayOfMonth) + " · " + clock
            }
        }
        TaskRepeat.YEARLY -> stringResource(R.string.band_yearly) + " · " +
            local.toLocalDate().format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(loc, "d MMM"), loc)) + " · " + clock
        TaskRepeat.OTHER -> shortDate(local.toLocalDate()) + " · " + clock
    }
}
