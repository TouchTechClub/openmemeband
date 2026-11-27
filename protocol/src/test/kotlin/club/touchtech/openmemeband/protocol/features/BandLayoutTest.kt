package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class BandLayoutTest {
    private fun hm(h: Int, m: Int, extra: Int? = null) =
        ProtoWriter().uint(1, h).uint(2, m).apply { if (extra != null) uint(3, extra) }

    // ------------------------------------------------------------------ always-on display

    private val aodRaw = ProtoWriter()
        .uint(1, AodSettings.SMART)
        .message(2, hm(7, 30, extra = 5))
        .message(3, hm(23, 0))
        .uint(4, 9)
        .string(99, "keep")
        .toByteArray()

    @Test
    fun `aod reads mode and window`() {
        assertEquals(AodSettings(AodSettings.SMART, DayTime(7, 30), DayTime(23, 0)), AodSettings.read(aodRaw))
        assertEquals(AodSettings(0, DayTime(8, 0), DayTime(22, 0)), AodSettings.read(ByteArray(0)))
    }

    @Test
    fun `aod unchanged writes back the same bytes`() {
        assertContentEquals(aodRaw, AodSettings.read(aodRaw).applyTo(aodRaw))
    }

    @Test
    fun `aod mode change keeps the times and unknown fields`() {
        val out = ProtoMessage.parse(AodSettings.read(aodRaw).copy(mode = AodSettings.OFF).applyTo(aodRaw))
        assertEquals(AodSettings.OFF, out.int(1))
        assertEquals(5, out.message(2)!!.int(3), "unknown field inside the start time survives")
        assertEquals(9, out.int(4))
        assertEquals("keep", out.string(99))
    }

    @Test
    fun `aod time change patches only that time`() {
        val next = AodSettings.read(aodRaw).copy(mode = AodSettings.SCHEDULED).withStart(DayTime(6, 15))
        val out = ProtoMessage.parse(next.applyTo(aodRaw))
        assertEquals(6, out.message(2)!!.int(1))
        assertEquals(15, out.message(2)!!.int(2))
        assertEquals(5, out.message(2)!!.int(3))
        assertEquals(23, out.message(3)!!.int(1))
    }

    @Test
    fun `aod window is at least an hour`() {
        val a = AodSettings(AodSettings.SCHEDULED, DayTime(8, 0), DayTime(22, 0))
        assertEquals(DayTime(22, 30), a.withStart(DayTime(21, 30)).end)
        assertEquals(DayTime(7, 10), a.withEnd(DayTime(8, 10)).start)
        assertEquals(DayTime(0, 40), a.copy(end = DayTime(0, 10)).withStart(DayTime(23, 40)).end, "wraps past midnight")
        assertEquals(DayTime(22, 0), a.withStart(DayTime(9, 0)).end, "a long window is left alone")
    }

    // ------------------------------------------------------------------ app layout

    @Test
    fun `app layout reads style and what's offered`() {
        assertEquals(AppLayoutSettings(AppLayoutSettings.ICONS, false), AppLayoutSettings.read(ProtoWriter().uint(1, 2).toByteArray()))
        assertEquals(AppLayoutSettings(AppLayoutSettings.LIST, true), AppLayoutSettings.read(ProtoWriter().uint(1, 1).uint(2, 3).toByteArray()))
    }

    @Test
    fun `app layout write changes only the style`() {
        val raw = ProtoWriter().uint(1, 2).uint(2, 1).uint(7, 42).toByteArray()
        val s = AppLayoutSettings.read(raw)
        assertContentEquals(raw, s.applyTo(raw))
        val out = ProtoMessage.parse(s.withStyle(AppLayoutSettings.LIST).applyTo(raw))
        assertEquals(1, out.int(1))
        assertEquals(1, out.int(2))
        assertEquals(42, out.int(7))
    }

    // ------------------------------------------------------------------ app menu

    private fun app(code: String, name: String, hidden: Boolean = false, locked: Boolean = false, canMore: Boolean = false, inMore: Boolean = false, extra: Int? = null) =
        ProtoWriter().string(1, code).string(2, name).apply {
            if (hidden) bool(3, true)
            if (locked) bool(4, true)
            if (canMore) bool(5, true)
            if (inMore) bool(6, true)
            if (extra != null) uint(9, extra)
        }

    private val menuRaw = ProtoWriter()
        .message(1, app("hr", "Heart rate", canMore = true, extra = 11))
        .message(1, app("settings", "Settings", locked = true))
        .uint(5, 77)
        .message(1, app("timer", "Timer", canMore = true, inMore = true))
        .message(1, app("pay", "Wallet", hidden = true))
        .toByteArray()

    private fun codes(raw: ByteArray) = ProtoMessage.parse(raw).messages(1).map { it.string(1) }

    @Test
    fun `menu reads items and places`() {
        val menu = BandMenu.read(menuRaw)
        assertEquals(listOf("hr", "settings", "timer", "pay"), menu.items.map { it.code })
        assertEquals(true, menu.hasRarelyUsed)
        assertEquals(
            listOf(BandMenu.Place.MAIN, BandMenu.Place.MAIN, BandMenu.Place.RARELY_USED, BandMenu.Place.HIDDEN),
            menu.items.map(menu::placeOf),
        )
    }

    @Test
    fun `menu unchanged writes back the same bytes`() {
        val menu = BandMenu.read(menuRaw)
        assertContentEquals(menuRaw, menu.applyTo(menuRaw, menu.items.map { it.index to menu.placeOf(it) }))
    }

    @Test
    fun `menu reorder keeps every item, its unknown fields and other fields in place`() {
        val menu = BandMenu.read(menuRaw)
        val out = menu.applyTo(
            menuRaw,
            listOf(1 to BandMenu.Place.MAIN, 0 to BandMenu.Place.MAIN, 2 to BandMenu.Place.RARELY_USED, 3 to BandMenu.Place.HIDDEN),
        )
        assertEquals(listOf("settings", "hr", "timer", "pay"), codes(out))
        val m = ProtoMessage.parse(out)
        assertEquals(77, m.int(5))
        assertEquals(11, m.messages(1)[1].int(9))
        // The non-item field is still after the second item slot.
        assertEquals(BandMenu.read(out).items.size, 4)
    }

    @Test
    fun `menu hide and unhide touch only flags 3 and 6`() {
        val menu = BandMenu.read(menuRaw)
        val out = menu.applyTo(
            menuRaw,
            listOf(1 to BandMenu.Place.MAIN, 3 to BandMenu.Place.MAIN, 0 to BandMenu.Place.RARELY_USED, 2 to BandMenu.Place.HIDDEN),
        )
        val back = BandMenu.read(out)
        assertEquals(listOf("settings", "pay", "hr", "timer"), back.items.map { it.code })
        assertEquals(listOf(false, false, false, true), back.items.map { it.hidden })
        assertEquals(listOf(false, false, true, false), back.items.map { it.rarelyUsed })
        assertEquals(11, ProtoMessage.parse(out).messages(1)[2].int(9))
        assertEquals(true, back.items[2].canBeRarelyUsed)
    }

    @Test
    fun `menu groups items main, rarely used, hidden`() {
        val menu = BandMenu.read(menuRaw)
        val out = menu.applyTo(
            menuRaw,
            listOf(3 to BandMenu.Place.HIDDEN, 2 to BandMenu.Place.RARELY_USED, 0 to BandMenu.Place.MAIN, 1 to BandMenu.Place.MAIN),
        )
        assertEquals(listOf("hr", "settings", "timer", "pay"), codes(out))
    }

    @Test
    fun `menu refuses a dropped, added or forbidden item`() {
        val menu = BandMenu.read(menuRaw)
        assertFailsWith<IllegalArgumentException> { menu.applyTo(menuRaw, listOf(0 to BandMenu.Place.MAIN, 1 to BandMenu.Place.MAIN, 2 to BandMenu.Place.MAIN)) }
        assertFailsWith<IllegalArgumentException> {
            menu.applyTo(menuRaw, listOf(0 to BandMenu.Place.MAIN, 0 to BandMenu.Place.MAIN, 1 to BandMenu.Place.MAIN, 2 to BandMenu.Place.MAIN))
        }
        // Settings is locked.
        assertFailsWith<IllegalArgumentException> {
            menu.applyTo(menuRaw, listOf(0 to BandMenu.Place.MAIN, 1 to BandMenu.Place.HIDDEN, 2 to BandMenu.Place.MAIN, 3 to BandMenu.Place.HIDDEN))
        }
        // Wallet can't go in the rarely-used folder.
        assertFailsWith<IllegalArgumentException> {
            menu.applyTo(menuRaw, listOf(0 to BandMenu.Place.MAIN, 1 to BandMenu.Place.MAIN, 2 to BandMenu.Place.MAIN, 3 to BandMenu.Place.RARELY_USED))
        }
    }

    @Test
    fun `menu without a folder leaves field 6 alone`() {
        val raw = ProtoWriter().message(1, app("a", "A", inMore = true)).message(1, app("b", "B")).toByteArray()
        val menu = BandMenu.read(raw)
        assertEquals(false, menu.hasRarelyUsed)
        val out = BandMenu.read(menu.applyTo(raw, listOf(0 to BandMenu.Place.HIDDEN, 1 to BandMenu.Place.MAIN)))
        assertEquals(listOf("b", "a"), out.items.map { it.code })
        assertEquals(true, out.items[1].hidden)
        assertEquals(true, out.items[1].rarelyUsed, "field 6 untouched")
    }

    // ------------------------------------------------------------------ workout list

    private fun sport(code: Int, shown: Boolean, extra: Int? = null) =
        ProtoWriter().uint(1, code).bool(2, shown).apply { if (extra != null) uint(3, extra) }

    private val workoutsRaw = ProtoWriter()
        .message(1, sport(1, true))
        .message(1, sport(6, true, extra = 4))
        .message(1, sport(301, false))
        .message(1, sport(12, false))
        .uint(2, 1)
        .toByteArray()

    @Test
    fun `workouts read and unchanged write`() {
        val list = WorkoutList.read(workoutsRaw)
        assertEquals(listOf(1, 6, 301, 12), list.items.map { it.code })
        assertEquals(2, list.shownCount)
        // Hidden sports go out by code, so an untouched list sorted that way is byte-identical.
        val sorted = ProtoWriter().message(1, sport(1, true)).message(1, sport(6, true, extra = 4))
            .message(1, sport(12, false)).message(1, sport(301, false)).uint(2, 1).toByteArray()
        assertContentEquals(sorted, WorkoutList.read(sorted).applyTo(sorted, listOf(0, 1)))
    }

    @Test
    fun `workouts reorder, show and hide keep everything`() {
        val list = WorkoutList.read(workoutsRaw)
        val out = list.applyTo(workoutsRaw, listOf(3, 1))
        val back = WorkoutList.read(out)
        assertEquals(listOf(12, 6, 1, 301), back.items.map { it.code })
        assertEquals(listOf(true, true, false, false), back.items.map { it.shown })
        val m = ProtoMessage.parse(out)
        assertEquals(1, m.int(2), "list field 2 kept")
        assertEquals(4, m.messages(1)[1].int(3), "unknown item field kept")
    }

    @Test
    fun `workouts refuse an empty list or a bad index`() {
        val list = WorkoutList.read(workoutsRaw)
        assertFailsWith<IllegalArgumentException> { list.applyTo(workoutsRaw, emptyList()) }
        assertFailsWith<IllegalArgumentException> { list.applyTo(workoutsRaw, listOf(0, 0)) }
        assertFailsWith<IllegalArgumentException> { list.applyTo(workoutsRaw, listOf(9)) }
    }

    @Test
    fun `workout code 0 can't be hidden`() {
        val raw = ProtoWriter().message(1, sport(0, true)).message(1, sport(1, true)).toByteArray()
        val list = WorkoutList.read(raw)
        assertFailsWith<IllegalArgumentException> { list.applyTo(raw, listOf(1)) }
        assertEquals(listOf(1, 0), WorkoutList.read(list.applyTo(raw, listOf(1, 0))).items.map { it.code })
    }

    // ------------------------------------------------------------------ commands

    @Test
    fun `display settings use their own subtypes and fields`() {
        val read = ProtoMessage.parse(DeviceSettings.request(SettingKind.ALWAYS_ON_DISPLAY))
        assertEquals(2, read.int(1))
        assertEquals(65, read.int(2))
        val write = ProtoMessage.parse(DeviceSettings.write(SettingKind.WORKOUT_LIST, workoutsRaw))
        assertEquals(40, write.int(2))
        assertContentEquals(workoutsRaw, write.message(4)!!.bytes(14))
        val reply = ProtoWriter().uint(1, 2).uint(2, 29).message(4, ProtoWriter().bytes(10, menuRaw)).toByteArray()
        val event = Incoming.parse(2, 29, reply) as Incoming.Setting
        assertEquals(SettingKind.APP_MENU, event.kind)
        assertContentEquals(menuRaw, event.raw)
        val ack = Incoming.parse(2, 41, ProtoWriter().uint(1, 2).uint(2, 41).toByteArray())
        assertEquals(Incoming.Ack(2, 41, 0), ack)
        assertNull(SettingKind.forGet(2, 66))
    }
}
