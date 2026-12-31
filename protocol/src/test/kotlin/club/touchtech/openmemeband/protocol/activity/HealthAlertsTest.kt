package club.touchtech.openmemeband.protocol.activity

import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HealthAlertsTest {
    private val t = 1_795_161_600L

    private class Body {
        private val out = ByteArrayOutputStream()
        fun u8(v: Int) = apply { out.write(v) }
        fun u16(v: Int) = u8(v and 0xFF).u8(v shr 8)
        fun u32(v: Long) = u16((v and 0xFFFF).toInt()).u16((v shr 16).toInt())
        fun event(start: Long, end: Long, kind: Int, limit: Int, vararg readings: Pair<Long, Int>, count: Int = readings.size) = apply {
            u32(start).u32(end).u8(kind).u8(limit).u16(count)
            readings.forEach { (time, value) -> u32(time).u8(value) }
        }
        fun bytes(): ByteArray = out.toByteArray()
    }

    private fun parse(body: Body, version: Int = 2): Parsed<List<HealthAlert>>? {
        val id = ActivityFileId(t, 4, version, 0, 9, 0)
        return HealthAlertParser.parse(ActivityFile(id, id.toBytes() + byteArrayOf(0) + body.bytes() + ByteArray(4)))
    }

    @Test
    fun `reads every kind with its limit and readings`() {
        val body = Body()
            .event(t, t + 600, 1, 120, t to 124, t + 300 to 141, t + 600 to 128)
            .event(t + 1000, t + 1060, 2, 45, t + 1000 to 43, t + 1060 to 41)
            .event(t + 2000, t + 2000, 3, 90, t + 2000 to 87)
            .event(t + 3000, t + 3000, 4, 80, t + 3000 to 92)
            .event(t + 4000, t + 4000, 5, 0, t + 4000 to 77)
        val (alerts, notes) = parse(body)!!
        assertEquals(emptyList(), notes)
        assertEquals(AlertKind.entries.toList(), alerts.map { it.kind })
        assertEquals(listOf(120, 45, 90, 80, null), alerts.map { it.threshold })
        assertEquals(listOf(141, 41, 87, 92, 77), alerts.map { it.peak })
        assertEquals(t to t + 600, alerts[0].start to alerts[0].end)
        assertEquals(AlertReading(t + 300, 141), alerts[0].readings[1])
    }

    @Test
    fun `an empty file is no alerts, not an error`() {
        val (alerts, notes) = parse(Body())!!
        assertTrue(alerts.isEmpty() && notes.isEmpty())
    }

    @Test
    fun `an alert without readings or an end still counts`() {
        val alerts = parse(Body().event(t, 0, 1, 130).event(t + 100, 0, 3, 90, t + 160 to 88))!!.value
        assertEquals(t, alerts[0].end)
        assertNull(alerts[0].peak)
        assertEquals(t + 160, alerts[1].end)
    }

    @Test
    fun `unknown kinds and impossible values are left out`() {
        val body = Body()
            .event(t, t, 9, 1, t to 5)
            .event(0, 0, 1, 120)
            .event(t, t, 3, 255, t to 0, t + 60 to 88, t + 120 to 180)
        val (alerts, notes) = parse(body)!!
        assertEquals(1, notes.size)
        assertEquals(listOf(HealthAlert(t, t + 60, AlertKind.LOW_SPO2, null, listOf(AlertReading(t + 60, 88)))), alerts)
    }

    @Test
    fun `a cut file keeps the readings that fit`() {
        val (alerts, notes) = parse(Body().event(t, t + 60, 1, 120, t to 125, count = 40).u8(1))!!
        assertEquals(listOf(AlertReading(t, 125)), alerts.single().readings)
        assertEquals(1, notes.size)
    }

    @Test
    fun `other versions stay raw`() {
        assertNull(parse(Body(), version = 1))
        assertNull(parse(Body(), version = 3))
    }

    @Test
    fun `flagged minutes become alerts, split by gap and direction`() {
        val alerts = HealthAlerts.fromFlaggedMinutes(
            listOf(t to 121, t + 60 to 130, t + 660 to 122, t + 1320 to 118, t + 1380 to 44, t + 1440 to 75),
        )
        val high = alerts.filter { it.kind == AlertKind.HIGH_HEART_RATE }
        assertEquals(listOf(t to t + 660, t + 1320 to t + 1320), high.map { it.start to it.end })
        assertEquals(130, high[0].peak)
        assertNull(high[0].threshold)
        assertEquals(listOf(44), alerts.filter { it.kind == AlertKind.LOW_HEART_RATE }.map { it.peak })
        assertTrue(HealthAlerts.fromFlaggedMinutes(emptyList()).isEmpty())
    }

    @Test
    fun `merging prefers the band's own record, newest first`() {
        fun alert(at: Long, kind: AlertKind) = HealthAlert(at, at + 60, kind, null, emptyList())
        val recorded = listOf(alert(t, AlertKind.HIGH_HEART_RATE), alert(t + 9000, AlertKind.LOW_SPO2))
        val flagged = listOf(alert(t + 120, AlertKind.HIGH_HEART_RATE), alert(t + 120, AlertKind.LOW_HEART_RATE), alert(t + 5000, AlertKind.HIGH_HEART_RATE))
        assertEquals(
            listOf(t + 9000, t + 5000, t + 120, t),
            HealthAlerts.merge(recorded, flagged).map { it.start },
        )
    }
}
