package club.touchtech.openmemeband.features

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.BandConnection
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.CalendarEntry
import club.touchtech.openmemeband.protocol.features.CalendarSync
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Puts the phone's upcoming calendar events on the band (12/1). The whole list is sent each time:
 * after login, when a calendar changes, and every hour so past events drop off. Only counts are
 * logged, never titles.
 */
class CalendarFeed(
    private val context: Context,
    private val connection: BandConnection,
    private val scope: CoroutineScope,
    private val state: () -> FeatureState,
) {
    private var lastSent: List<CalendarEntry>? = null

    /** Whether the band holds events we sent, so turning the feature off clears only our own list. */
    private val prefs = context.getSharedPreferences("calendar_feed", Context.MODE_PRIVATE)
    private var pending: Job? = null
    private var sends = 0
    private var lastCount = 0

    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = schedule()
    }

    fun start() {
        if (canRead()) registerObserver()
        scope.launch {
            while (true) {
                delay(HOURLY_MS)
                if (connection.isReady) sync()
            }
        }
    }

    private var observing = false

    private fun registerObserver() {
        if (observing) return
        runCatching {
            context.contentResolver.registerContentObserver(CalendarContract.Events.CONTENT_URI, true, observer)
            observing = true
        }
    }

    fun canRead() = context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    fun onReady() {
        lastSent = null
        sync()
    }

    fun onDisconnected() {
        lastSent = null
    }

    /** Settings changed or permission granted: resend now. */
    fun refresh() {
        if (canRead()) registerObserver()
        lastSent = null
        if (connection.isReady) sync()
    }

    /** Calendar edits come in bursts; wait for them to settle. */
    private fun schedule() {
        pending?.cancel()
        pending = scope.launch {
            delay(SETTLE_MS)
            if (connection.isReady) sync()
        }
    }

    private fun sync() {
        if (!state().calendarOn) {
            // Only clear what we put there ourselves.
            if (prefs.getBoolean(SENT, false) && connection.send(CalendarSync.disable(), "calendar off")) {
                prefs.edit().putBoolean(SENT, false).apply()
                lastSent = emptyList()
            }
            return
        }
        if (!canRead()) return
        val events = runCatching { upcoming() }.getOrElse {
            LogBook.w("Calendar read failed", it)
            return
        }
        if (events == lastSent) return
        if (connection.send(CalendarSync.set(events), "calendar (${events.size} events)")) {
            lastSent = events
            lastCount = events.size
            prefs.edit().putBoolean(SENT, true).apply()
            sends++
        }
    }

    /** Visible calendars' event instances from now to [DAYS_AHEAD] days on, recurring ones expanded. */
    private fun upcoming(): List<CalendarEntry> {
        val now = System.currentTimeMillis()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            android.content.ContentUris.appendId(it, now - 6 * 3600_000L)
            android.content.ContentUris.appendId(it, now + DAYS_AHEAD * 86_400_000L)
        }.build()
        val cols = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.EVENT_LOCATION,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.VISIBLE,
            CalendarContract.Instances.STATUS,
        )
        val out = ArrayList<Pair<Long, CalendarEntry>>()
        context.contentResolver.query(uri, cols, null, null, "${CalendarContract.Instances.BEGIN} ASC")?.use { c ->
            // Rows come in time order, so once the list is full the rest can't be on it.
            while (out.size < CalendarSync.MAX_EVENTS && c.moveToNext()) {
                if (c.getInt(6) == 0) continue
                if (c.getInt(7) == CalendarContract.Instances.STATUS_CANCELED) continue
                val allDay = c.getInt(5) == 1
                val begin = c.getLong(3)
                val end = c.getLong(4)
                // All-day events are stored at UTC midnight; move them to local midnight.
                val (start, stop) = if (allDay) localMidnight(begin) to localMidnight(end) else begin / 1000 to end / 1000
                if (stop * 1000 < now) continue
                out += c.getLong(0) to CalendarEntry(
                    title = c.getString(1).orEmpty().ifBlank { context.getString(R.string.alerts_calendar_no_title) },
                    start = start,
                    end = stop,
                    allDay = allDay,
                    notifyMinutesBefore = 0,
                    location = c.getString(2).orEmpty(),
                )
            }
        }
        val reminders = reminderMinutes(out.map { it.first }.distinct())
        return out.map { (id, e) -> e.copy(notifyMinutesBefore = reminders[id] ?: 0) }
    }

    /** The earliest alert reminder per event, in minutes before the start. */
    private fun reminderMinutes(ids: List<Long>): Map<Long, Int> {
        if (ids.isEmpty()) return emptyMap()
        val out = HashMap<Long, Int>()
        ids.chunked(200).forEach { chunk ->
            context.contentResolver.query(
                CalendarContract.Reminders.CONTENT_URI,
                arrayOf(CalendarContract.Reminders.EVENT_ID, CalendarContract.Reminders.MINUTES, CalendarContract.Reminders.METHOD),
                "${CalendarContract.Reminders.EVENT_ID} IN (${chunk.joinToString(",")})",
                null,
                null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val method = c.getInt(2)
                    if (method != CalendarContract.Reminders.METHOD_ALERT && method != CalendarContract.Reminders.METHOD_DEFAULT) continue
                    val minutes = c.getInt(1).takeIf { it >= 0 } ?: continue
                    out.merge(c.getLong(0), minutes, ::maxOf)
                }
            }
        }
        return out
    }

    fun report(): List<String> = listOf(
        "Calendar on: ${state().calendarOn}; permission: ${canRead()}; sends since start: $sends, last count: $lastCount",
    )

    private companion object {
        const val SENT = "sent"
        const val DAYS_AHEAD = 14L
        const val SETTLE_MS = 5_000L
        const val HOURLY_MS = 60 * 60_000L
    }
}

/** An all-day event's start or end, stored as a UTC midnight, as that day's midnight in [zone], in Unix seconds. */
internal fun localMidnight(utcMillis: Long, zone: ZoneId = ZoneId.systemDefault()): Long =
    Instant.ofEpochMilli(utcMillis).atZone(ZoneOffset.UTC).toLocalDate().atStartOfDay(zone).toEpochSecond()
