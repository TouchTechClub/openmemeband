package club.touchtech.openmemeband.protocol.cycle

import club.touchtech.openmemeband.protocol.features.BandPeriod
import club.touchtech.openmemeband.protocol.features.CycleMerge
import club.touchtech.openmemeband.protocol.features.CycleReminders
import club.touchtech.openmemeband.protocol.features.CycleSync
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CycleForecastTest {
    private val today = LocalDate.of(2026, 11, 27)
    private fun d(m: Int, day: Int) = LocalDate.of(2026, m, day)

    @Test
    fun `three values pick the pair or the floor of the average`() {
        assertEquals(28, CycleForecast.fromThree(28, 28, 30))
        assertEquals(30, CycleForecast.fromThree(28, 30, 30))
        assertEquals(27, CycleForecast.fromThree(27, 30, 27))
        assertEquals(29, CycleForecast.fromThree(27, 29, 31))
        assertEquals(28, CycleForecast.fromThree(27, 28, 30)) // 85 / 3
    }

    @Test
    fun `settings are used until there is enough history`() {
        val f = CycleForecast(listOf(Period(d(11, 1), d(11, 4))), CycleSettings(periodDays = 6, cycleDays = 30), today)
        assertEquals(6, f.periodDays)
        assertEquals(30, f.cycleDays)
        assertEquals(17, f.ovulationIndex)
        assertEquals(12..21, f.fertileIndices)
        assertEquals(d(12, 1), f.nextPeriod())
    }

    @Test
    fun `history replaces the settings`() {
        val periods = listOf(
            Period(d(8, 10), d(8, 13)),
            Period(d(9, 7), d(9, 10)),
            Period(d(10, 5), d(10, 8)),
            Period(d(11, 2), d(11, 6)),
        )
        val f = CycleForecast(periods, CycleSettings(), today)
        assertEquals(4, f.periodDays) // 5, 4, 4
        assertEquals(28, f.cycleDays) // 28, 28, 28
        assertEquals(d(11, 30), f.nextPeriod())
        assertEquals(d(11, 16), f.ovulationIn(today)) // day 15
        assertEquals(d(11, 11)..d(11, 20), f.fertileIn(today))
    }

    @Test
    fun `days are logged, then forecast`() {
        val f = CycleForecast(listOf(Period(d(11, 2), d(11, 6))), CycleSettings(), today)
        assertEquals(DayKind.NONE, f.kind(d(11, 1)))
        assertEquals(DayKind.PERIOD, f.kind(d(11, 2)))
        assertEquals(DayKind.PERIOD, f.kind(d(11, 6)))
        assertEquals(DayKind.NONE, f.kind(d(11, 7)))
        assertEquals(DayKind.FERTILE, f.kind(d(11, 11)))
        assertEquals(DayKind.OVULATION, f.kind(d(11, 16)))
        assertEquals(DayKind.FERTILE, f.kind(d(11, 20)))
        assertEquals(DayKind.NONE, f.kind(d(11, 21)))
        assertEquals(DayKind.PERIOD, f.kind(d(11, 30)))
        assertEquals(DayKind.PERIOD, f.kind(d(12, 4)))
        assertEquals(DayKind.NONE, f.kind(d(12, 5)))
        val off = CycleForecast(listOf(Period(d(11, 2), d(11, 6))), CycleSettings(predictions = false), today)
        assertEquals(DayKind.PERIOD, off.kind(d(11, 3)))
        assertEquals(DayKind.NONE, off.kind(d(11, 16)))
        assertEquals(DayKind.NONE, off.kind(d(11, 30)))
    }

    @Test
    fun `an ongoing period runs to its estimated end`() {
        val f = CycleForecast(listOf(Period(d(11, 25), null)), CycleSettings(), today)
        assertEquals(d(11, 29), f.latestEnd)
        assertEquals(DayKind.PERIOD, f.kind(d(11, 29)))
        assertEquals(DayKind.NONE, f.kind(d(11, 30)))
        val off = CycleForecast(listOf(Period(d(11, 25), null)), CycleSettings(predictions = false), today)
        assertEquals(today, off.latestEnd)
    }

    @Test
    fun `short and long cycles move or drop ovulation`() {
        assertEquals(6, CycleForecast(listOf(Period(d(11, 1), d(11, 3))), CycleSettings(cycleDays = 18), today).ovulationIndex)
        assertNull(CycleForecast(listOf(Period(d(11, 1), d(11, 3))), CycleSettings(cycleDays = 60), today).ovulationIndex)
    }

    @Test
    fun `next event is the fertile window while it is ahead`() {
        val f = CycleForecast(listOf(Period(d(11, 2), d(11, 6))), CycleSettings(), today)
        assertEquals(d(11, 11) to 3, f.nextEventAfter(d(11, 8)))
        assertEquals(d(11, 30) to 1, f.nextEventAfter(d(11, 12)))
    }

    @Test
    fun `history config sends settings and recent periods as UTC days`() {
        val periods = listOf(Period(d(6, 1), d(6, 5)), Period(d(11, 2), d(11, 6), updated = 42))
        val msg = ProtoMessage.parse(CycleSync.configWithHistory(periods, CycleSettings(), CycleReminders(), today))
        assertEquals(8, msg.int(1))
        assertEquals(38, msg.int(2))
        val c = msg.message(10)!!.message(34)!!
        assertEquals(true, c.bool(1))
        assertEquals(true, c.bool(2))
        assertEquals(listOf(1 to 3, 2 to 1, 3 to 1), c.message(3)!!.messages(1).map { it.int(1) to it.int(2) })
        assertEquals(5, c.int(5))
        assertEquals(28, c.int(6))
        val start = d(11, 2).atStartOfDay(ZoneOffset.UTC).toEpochSecond()
        assertEquals(start, c.uint(7))
        val sections = c.message(8)!!.messages(1)
        assertEquals(1, sections.size) // June is outside the 120 days
        assertEquals(start, sections[0].uint(1))
        assertEquals(d(11, 6).atStartOfDay(ZoneOffset.UTC).toEpochSecond(), sections[0].uint(2))
        assertEquals(42L, sections[0].uint(3))
    }

    @Test
    fun `table config covers last month to next month`() {
        val zone = ZoneId.of("UTC")
        val msg = ProtoMessage.parse(CycleSync.configWithTable(listOf(Period(d(11, 2), d(11, 6))), CycleSettings(), null, today, zone))
        val c = msg.message(10)!!.message(34)!!
        assertEquals(0, c.message(3)!!.messages(1).size)
        val t = c.message(4)!!
        assertEquals(d(10, 1).atStartOfDay(ZoneOffset.UTC).toEpochSecond(), t.uint(1))
        assertEquals(0, t.message(2)!!.int(1))
        val days = t.messages(3)
        assertEquals(31 + 30 + 31, days.size)
        val nov2 = days[31 + 1]
        assertEquals(1, nov2.int(1))
        assertEquals(false, nov2.bool(2))
        val nov16 = days[31 + 15]
        assertEquals(2, nov16.int(1))
        assertEquals(true, nov16.bool(2))
        assertEquals(5, t.int(5))
        // "Next" counts from the table's last day: the cycle starting 28 Dec is fertile from 6 Jan.
        assertEquals(LocalDate.of(2027, 1, 6) to 3, LocalDate.ofEpochDay(t.uint(6)!! / 86_400) to t.int(7))
    }

    @Test
    fun `predictions and reminders have their own commands`() {
        val p = ProtoMessage.parse(CycleSync.setPredictions(false))
        assertEquals(39, p.int(2))
        assertEquals(false, p.message(10)!!.bool(35))
        val r = ProtoMessage.parse(CycleSync.setReminders(null))
        assertEquals(40, r.int(2))
        assertTrue(r.message(10)!!.has(36))
        assertEquals(0, r.message(10)!!.message(36)!!.messages(1).size)
    }

    private fun recordsReply(vararg s: ProtoWriter): ByteArray {
        val list = ProtoWriter()
        s.forEach { list.message(1, it) }
        return ProtoWriter().uint(1, 8).uint(2, 20).message(10, ProtoWriter().message(12, list)).toByteArray()
    }

    private fun section(start: LocalDate, end: LocalDate, updated: Long, deleted: Boolean = false) = ProtoWriter()
        .uint(1, start.atStartOfDay(ZoneOffset.UTC).toEpochSecond())
        .uint(2, end.atStartOfDay(ZoneOffset.UTC).toEpochSecond())
        .uint(3, updated)
        .bool(4, deleted)

    @Test
    fun `band records are read and merged`() {
        val reply = recordsReply(section(d(11, 2), d(11, 6), 500), section(d(10, 5), d(10, 8), 300, deleted = true))
        val records = assertIs<Incoming.CycleRecords>(Incoming.parse(8, 20, reply)).periods!!
        assertEquals(listOf(BandPeriod(d(11, 2), d(11, 6), 500, false), BandPeriod(d(10, 5), d(10, 8), 300, true)), records)
        assertEquals(CycleMerge.SendPhone, CycleMerge.decide(records, phoneModified = 600, today = today, nowSeconds = 1_000))
        val take = assertIs<CycleMerge.TakeBand>(CycleMerge.decide(records, phoneModified = 400, today = today, nowSeconds = 1_000))
        assertEquals(today.minusDays(62), take.since)
        assertEquals(listOf(Period(d(11, 2), d(11, 6), 500)), take.periods)
        // A stamp from the future doesn't count as newer.
        assertEquals(CycleMerge.SendPhone, CycleMerge.decide(records, phoneModified = 400, today = today, nowSeconds = 450))
    }

    @Test
    fun `a records reply without a list is not mistaken for an empty history`() {
        val bare = ProtoWriter().uint(1, 8).uint(2, 20).uint(100, 3).toByteArray()
        assertEquals(Incoming.CycleRecords(null, 3), Incoming.parse(8, 20, bare))
        assertEquals(Incoming.CycleRecords(emptyList(), null), Incoming.parse(8, 20, recordsReply()))
    }
}
