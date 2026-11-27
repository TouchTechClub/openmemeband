package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.activity.ActivitySync
import club.touchtech.openmemeband.protocol.cycle.CycleForecast
import club.touchtech.openmemeband.protocol.cycle.CycleSettings
import club.touchtech.openmemeband.protocol.cycle.DayKind
import club.touchtech.openmemeband.protocol.cycle.Period
import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

/** A period as the band keeps it: dates, when it last changed (Unix seconds), and whether it was deleted on the band. */
public data class BandPeriod(val start: LocalDate, val end: LocalDate, val updated: Long, val deleted: Boolean) {
    override fun toString(): String = "BandPeriod(deleted=$deleted)"
}

/** Lead times, in days, for the band's own cycle reminders, with their defaults. */
public data class CycleReminders(val beforePeriod: Int = 3, val beforeOvulation: Int = 1, val beforeFertile: Int = 1)

/**
 * Cycle tracking ("women's health"), Fitness type 8 (docs/protocol/spec-sos-todo-cycle.md §3).
 *
 * There are two ways to fill the band's Cycles app, picked by a capability bit we don't
 * read: bands that predict on their own get the history and settings (and send their history back
 * with 8/20); older ones get a day-by-day table. We ask with 8/20 first and use the first way when
 * the band answers it (UNCONFIRMED that the answer means that).
 */
public object CycleSync {
    public const val SUB_RECORDS: Int = 20
    public const val SUB_CONFIG: Int = 38
    public const val SUB_PREDICT: Int = 39
    public const val SUB_REMINDERS: Int = 40

    /** 8/20: the band's own period history (bands that predict on their own). */
    public fun recordsRequest(): ByteArray = ProtoWriter().uint(1, ActivitySync.TYPE).uint(2, SUB_RECORDS).toByteArray()

    /**
     * 8/38 for bands that predict on their own: settings, the newest period's start and the periods
     * of the last 120 days. Dates go out as UTC midnight of the local day, in seconds.
     */
    public fun configWithHistory(
        periods: List<Period>,
        settings: CycleSettings,
        reminders: CycleReminders?,
        today: LocalDate,
    ): ByteArray {
        val forecast = CycleForecast(periods, settings, today)
        val since = today.minusDays(CycleForecast.WINDOW_DAYS)
        val w = common(settings, reminders)
            .uint(5, settings.periodDays)
            .uint(6, settings.cycleDays)
        forecast.latestStart?.let { w.uint(7, utcDay(it)) }
        val sections = ProtoWriter()
        periods.sortedBy { it.start }.forEach { p ->
            val end = p.end ?: forecast.latestEnd?.takeIf { p.start == forecast.latestStart } ?: today
            if (end.isBefore(since)) return@forEach
            sections.message(1, ProtoWriter().uint(1, utcDay(p.start)).uint(2, utcDay(end)).uint(3, p.updated))
        }
        w.message(8, sections)
        return fitness(SUB_CONFIG) { message(F_CONFIG, w) }
    }

    /**
     * 8/38 for bands that need the phone's forecast: a table of days from the first of last month
     * to the end of next month (to today when predictions are off), each a kind and a "predicted"
     * flag, plus the newest period and what comes next. Times here are local midnights in seconds,
     * with the zone's offset in quarter hours.
     */
    public fun configWithTable(
        periods: List<Period>,
        settings: CycleSettings,
        reminders: CycleReminders?,
        today: LocalDate,
        zone: ZoneId,
    ): ByteArray {
        val forecast = CycleForecast(periods, settings, today)
        val first = today.minusMonths(1).withDayOfMonth(1)
        val last = if (settings.predictions) today.plusMonths(1).let { it.withDayOfMonth(it.lengthOfMonth()) } else today
        val table = ProtoWriter().uint(1, localMidnight(first, zone))
        val offsetQuarters = zone.rules.getOffset(Instant.now()).totalSeconds / (15 * 60)
        table.message(2, ProtoWriter().uint(1, offsetQuarters))
        var day = first
        while (!day.isAfter(last)) {
            val kind = forecast.kind(day)
            // Every forecast day is flagged, and logged days after today (an ongoing period's estimated end).
            val forecastDay = forecast.firstForecastDay?.let { !day.isBefore(it) } == true
            val predicted = settings.predictions && (forecastDay || day.isAfter(today))
            table.message(3, ProtoWriter().uint(1, kind.wire()).bool(2, predicted))
            day = day.plusDays(1)
        }
        val latest = periods.maxByOrNull { it.start }
        if (latest != null) {
            table.uint(4, localMidnight(latest.start, zone))
            val end = forecast.latestEnd ?: latest.start
            table.uint(5, (ChronoUnit.DAYS.between(latest.start, end) + 1).toInt())
        }
        if (settings.predictions) {
            forecast.nextEventAfter(last)?.let { (date, type) ->
                table.uint(6, localMidnight(date, zone))
                table.uint(7, type)
            }
        }
        val w = common(settings, reminders).message(4, table)
        return fitness(SUB_CONFIG) { message(F_CONFIG, w) }
    }

    /** 8/39: predictions on or off. */
    public fun setPredictions(on: Boolean): ByteArray = fitness(SUB_PREDICT) { bool(F_PREDICT, on) }

    /** 8/40: the band's cycle reminders; null turns them off. */
    public fun setReminders(reminders: CycleReminders?): ByteArray = fitness(SUB_REMINDERS) { message(F_REMINDERS, reminderList(reminders)) }

    private fun common(settings: CycleSettings, reminders: CycleReminders?) = ProtoWriter()
        .bool(1, true)
        .bool(2, settings.predictions)
        .message(3, reminderList(reminders))

    private fun reminderList(r: CycleReminders?) = ProtoWriter().apply {
        if (r != null) {
            message(1, ProtoWriter().uint(1, 1).uint(2, r.beforePeriod))
            message(1, ProtoWriter().uint(1, 2).uint(2, r.beforeOvulation))
            message(1, ProtoWriter().uint(1, 3).uint(2, r.beforeFertile))
        }
    }

    private fun DayKind.wire() = when (this) {
        DayKind.NONE -> 0
        DayKind.PERIOD -> 1
        DayKind.OVULATION -> 2
        DayKind.FERTILE -> 3
    }

    /** UTC midnight of the local date, in seconds. */
    internal fun utcDay(date: LocalDate): Long = date.atStartOfDay(ZoneOffset.UTC).toEpochSecond()

    private fun localMidnight(date: LocalDate, zone: ZoneId): Long = date.atStartOfDay(zone).toEpochSecond()

    internal fun parseRecords(fitness: ProtoMessage?): List<BandPeriod>? {
        val list = fitness?.message(F_RECORDS) ?: return null
        return list.messages(1).mapNotNull { s ->
            val start = s.uint(1)?.takeIf { it > 0 } ?: return@mapNotNull null
            val end = s.uint(2)?.takeIf { it >= start } ?: start
            BandPeriod(
                start = LocalDate.ofEpochDay(Math.floorDiv(start, 86_400L)),
                end = LocalDate.ofEpochDay(Math.floorDiv(end, 86_400L)),
                updated = s.uint(3) ?: 0L,
                deleted = s.bool(4) ?: false,
            )
        }
    }

    private inline fun fitness(subtype: Int, body: ProtoWriter.() -> Unit): ByteArray =
        ProtoWriter().uint(1, ActivitySync.TYPE).uint(2, subtype).message(ActivitySync.F_HEALTH, ProtoWriter().apply(body)).toByteArray()

    private const val F_RECORDS = 12
    private const val F_CONFIG = 34
    private const val F_PREDICT = 35
    private const val F_REMINDERS = 36
}

/** What to do after reading the band's history (spec §3.3). */
public sealed interface CycleMerge {
    /** The phone's history is as new as the band's or newer: send ours. */
    public data object SendPhone : CycleMerge

    /** The band changed more recently: these periods replace the phone's from [since] on. */
    public data class TakeBand(val since: LocalDate, val periods: List<Period>) : CycleMerge

    public companion object {
        /** How many recent days are compared. */
        public const val MERGE_DAYS: Long = 62

        /**
         * Compares the newest change the band reports in the last 62 days (ignoring stamps in the
         * future) with [phoneModified], the phone's last change in Unix seconds.
         */
        public fun decide(band: List<BandPeriod>, phoneModified: Long, today: LocalDate, nowSeconds: Long): CycleMerge {
            val since = today.minusDays(MERGE_DAYS)
            val recent = band.filter { !it.end.isBefore(since) && (!it.end.isAfter(today) || !it.start.isAfter(today)) }
            val bandModified = recent.filter { it.updated <= nowSeconds }.maxOfOrNull { it.updated } ?: -1L
            if (bandModified <= phoneModified) return SendPhone
            val periods = recent.filter { !it.deleted }.sortedBy { it.start }.map { Period(it.start, it.end, it.updated) }
            return TakeBand(since, periods)
        }
    }
}
