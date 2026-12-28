package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import java.time.OffsetDateTime
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WeatherMusicTest {
    private val place = WeatherLocation("omb:1", "Testville")
    private val meta = WeatherMeta(OffsetDateTime.of(2026, 11, 13, 14, 0, 0, 0, ZoneOffset.ofHoursMinutes(5, 30)), place, isCurrentLocation = false)

    @Test
    fun `current weather carries the location key and signed temperatures`() {
        val cmd = ProtoMessage.parse(
            Weather.current(meta, CurrentWeather(7, -3, 81, 4, 225, 2, 57, "Moderate", 101_300f)),
        )
        assertEquals(10, cmd.int(1))
        assertEquals(0, cmd.int(2))
        val cur = cmd.message(12)!!.message(1)!!
        val m = cur.message(1)!!
        assertEquals("2026-11-13T14:00:00+05:30", m.string(1))
        assertEquals("omb:1", m.string(4))
        assertEquals(false, m.bool(5))
        assertEquals(7, cur.int(2))
        assertEquals("℃", cur.message(3)!!.string(1))
        assertEquals(-3, cur.message(3)!!.sint(2))
        assertEquals("225", cur.message(5)!!.string(1))
        assertEquals(4, cur.message(5)!!.sint(2))
        assertEquals("Moderate", cur.message(7)!!.string(1))
    }

    @Test
    fun `utc offset is written as +00 00, not Z`() {
        val utc = meta.copy(publishedAt = OffsetDateTime.of(2026, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC))
        val m = ProtoMessage.parse(Weather.hourly(utc, emptyList())).message(12)!!.message(2)!!.message(1)!!
        assertEquals("2026-01-01T00:00:00+00:00", m.string(1))
    }

    @Test
    fun `daily puts max first and hourly puts the value in to`() {
        val daily = ProtoMessage.parse(
            Weather.daily(meta, listOf(DailyWeather(0, 1, 31, 18, null, null, null, "Unknown"))),
        ).message(12)!!.message(2)!!.message(2)!!.messages(1).single()
        assertEquals(31, daily.message(3)!!.sint(1))
        assertEquals(18, daily.message(3)!!.sint(2))
        assertEquals("", daily.message(5)!!.string(1))

        val hourly = ProtoMessage.parse(Weather.hourly(meta, List(30) { HourlyWeather(2, it) }))
        assertEquals(2, hourly.int(2))
        val entries = hourly.message(12)!!.message(2)!!.message(2)!!.messages(1)
        assertEquals(23, entries.size)
        assertEquals(5, entries[5].message(3)!!.sint(2))
        assertEquals(2, entries[5].message(2)!!.sint(2))
    }

    @Test
    fun `condition codes map onto the band icons and never exceed 33`() {
        val cur = ProtoMessage.parse(Weather.current(meta, CurrentWeather(99, 0, 0, 0, 0, 0, null, "Unknown", null))).message(12)!!.message(1)!!
        assertEquals(33, cur.int(2))
        val bandCodes = mapOf(
            0 to 0, 2 to 1, 3 to 2, 48 to 18, 61 to 7, 63 to 8, 65 to 9, 67 to 19, 71 to 14, 73 to 15,
            75 to 16, 81 to 3, 82 to 10, 86 to 13, 95 to 4, 99 to 5, 42 to 1,
        )
        bandCodes.forEach { (wmo, code) -> assertEquals(code, Weather.conditionFromWmo(wmo), "WMO $wmo") }
        assertEquals(0, Weather.beaufort(0.2))
        assertEquals(3, Weather.beaufort(4.0))
        assertEquals(12, Weather.beaufort(40.0))
    }

    @Test
    fun `location list commands`() {
        val list = listOf(place, WeatherLocation("x", "Y"))
        val set = ProtoMessage.parse(Weather.setLocations(list))
        assertEquals(6, set.int(2))
        assertEquals(listOf("omb:1", "x"), set.message(12)!!.message(4)!!.messages(1).map { it.string(1) })
        assertEquals(1, ProtoMessage.parse(Weather.setPrefs(fahrenheit = false)).message(12)!!.message(6)!!.int(1))
    }

    @Test
    fun `parses what the band sent after login`() {
        // Frames seen on a real Band 10 right after login.
        val weatherAsk = ProtoWriter().uint(1, 10).uint(2, 3)
            .message(12, ProtoWriter().message(5, ProtoWriter().string(1, "omb:0000").string(2, "Weather"))).toByteArray()
        assertEquals(Incoming.WeatherRequest(WeatherLocation("omb:0000", "Weather")), Incoming.parse(10, 3, weatherAsk))

        val holiday = ProtoWriter().uint(1, 17).uint(2, 7).message(19, ProtoWriter().message(7, ProtoWriter().uint(1, 2027))).toByteArray()
        assertEquals(Incoming.HolidayCalendarRequest(2027), Incoming.parse(17, 7, holiday))

        val wearing = ProtoWriter().uint(1, 2).uint(2, 42)
            .message(4, ProtoWriter().message(35, ProtoWriter().message(3, ProtoWriter().uint(1, 0)))).toByteArray()
        assertEquals(Incoming.WearingMode(0), Incoming.parse(2, 42, wearing))

        assertEquals(Incoming.MusicRequest, Incoming.parse(18, 0, ProtoWriter().uint(1, 18).uint(2, 0).toByteArray()))
    }

    @Test
    fun `parses the location list reply with its status`() {
        val reply = ProtoWriter().uint(1, 10).uint(2, 5)
            .message(12, ProtoWriter().message(4, ProtoWriter().message(1, ProtoWriter().string(1, "a").string(2, "A"))))
            .uint(100, 0).toByteArray()
        assertEquals(Incoming.WeatherLocations(listOf(WeatherLocation("a", "A")), 0), Incoming.parse(10, 5, reply))
        val single = ProtoWriter().uint(1, 10).uint(2, 5).uint(100, 1).toByteArray()
        assertEquals(Incoming.WeatherLocations(emptyList(), 1), Incoming.parse(10, 5, single))
    }

    @Test
    fun `music info and buttons`() {
        val nothing = ProtoMessage.parse(Music.nowPlaying(NowPlaying(PlayState.NOTHING, 40))).message(20)!!.message(1)!!
        assertEquals(0, nothing.int(1))
        assertEquals(40, nothing.int(2))
        assertNull(nothing.string(4))

        val playing = ProtoMessage.parse(Music.nowPlaying(NowPlaying(PlayState.PLAYING, 55, "Song", "Band", 61, 200)))
        assertEquals(18, playing.int(1))
        assertEquals(1, playing.int(2))
        val info = playing.message(20)!!.message(1)!!
        assertEquals("Song", info.string(4))
        assertEquals(61, info.int(6))
        assertEquals(200, info.int(7))

        val button = ProtoWriter().uint(1, 18).uint(2, 2).message(20, ProtoWriter().message(2, ProtoWriter().uint(1, 5).uint(2, 70))).toByteArray()
        assertEquals(Incoming.MediaButton(5, 70), Incoming.parse(18, 2, button))
    }
}
