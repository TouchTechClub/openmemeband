package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoPatch
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DeviceSettingsTest {
    // Heart-rate settings as a band might send them, with fields we don't model (5, 7, 9, 99).
    private val hrRaw = ProtoWriter()
        .bool(1, false)
        .uint(2, 10)
        .bool(3, true)
        .uint(4, 130)
        .message(5, ProtoWriter().bool(1, true))
        .uint(7, 1)
        .message(8, ProtoWriter().bool(1, false).uint(2, 45).uint(3, 77))
        .uint(9, 1)
        .string(99, "keep me")
        .toByteArray()

    @Test
    fun `patching leaves untouched fields byte for byte`() {
        assertContentEquals(hrRaw, ProtoPatch(hrRaw).toByteArray())
        val patched = ProtoMessage.parse(ProtoPatch(hrRaw).uint(2, 30).toByteArray())
        assertEquals(30, patched.int(2))
        assertEquals("keep me", patched.string(99))
        assertEquals(1, patched.int(9))
        assertEquals(1, patched.int(7))
        assertEquals(true, patched.message(5)!!.bool(1))
    }

    @Test
    fun `heart rate read and write keep unknown nested fields`() {
        val hr = HeartRateSettings.read(hrRaw)
        assertEquals(HeartRateSettings(enabled = true, intervalMinutes = 10, highAlert = true, highThreshold = 130, lowAlert = false, lowThreshold = 45), hr)
        val out = ProtoMessage.parse(hr.copy(enabled = false, lowAlert = true).applyTo(hrRaw))
        assertEquals(true, out.bool(1), "field 1 means disabled")
        assertEquals(true, out.message(8)!!.bool(1))
        assertEquals(77, out.message(8)!!.int(3), "unknown field inside the low-alert message survives")
        assertEquals("keep me", out.string(99))
    }

    @Test
    fun `sleep tracking lives in the heart rate settings`() {
        // hrRaw has 5 {1: true} and 9 = 1, no 11.
        val sleep = SleepTrackingSettings.read(hrRaw)
        assertEquals(SleepTrackingSettings(advanced = true, breathingQuality = true, respiratoryRate = null), sleep)
        val out = ProtoMessage.parse(sleep.copy(advanced = false, breathingQuality = false).applyTo(hrRaw))
        assertEquals(false, out.message(5)!!.bool(1))
        assertEquals(2, out.int(9))
        assertNull(out.int(11), "a switch the band doesn't offer isn't created")
        assertEquals(10, out.int(2), "heart-rate fields untouched")
        assertEquals("keep me", out.string(99))
        assertEquals(SleepTrackingSettings(null, null, null), SleepTrackingSettings.read(ByteArray(0)))
    }

    @Test
    fun `missing fields get sensible defaults and are created on write`() {
        val sleep = SleepModeSettings.read(ByteArray(0))
        assertEquals(SleepModeSettings(false, DayTime(23, 0), DayTime(7, 0)), sleep)
        val out = ProtoMessage.parse(sleep.copy(enabled = true, start = DayTime(22, 30)).applyTo(ByteArray(0)))
        assertEquals(true, out.bool(1))
        assertEquals(22, out.message(2)!!.message(1)!!.int(1))
        assertEquals(30, out.message(2)!!.message(1)!!.int(2))
        assertEquals(7, out.message(2)!!.message(2)!!.int(1))
    }

    @Test
    fun `requests, writes and replies`() {
        val get = ProtoMessage.parse(DeviceSettings.request(SettingKind.SPO2))
        assertEquals(8, get.int(1))
        assertEquals(8, get.int(2))

        val raw = SpO2Settings(2, true, 85).applyTo(ByteArray(0))
        val set = ProtoMessage.parse(DeviceSettings.write(SettingKind.SPO2, raw))
        assertEquals(9, set.int(2))
        assertContentEquals(raw, set.message(10)!!.bytes(7))

        val reply = ProtoWriter().uint(1, 8).uint(2, 8).message(10, ProtoWriter().bytes(7, raw)).toByteArray()
        val parsed = Incoming.parse(8, 8, reply) as Incoming.Setting
        assertEquals(SettingKind.SPO2, parsed.kind)
        assertEquals(SpO2Settings(2, true, 85), SpO2Settings.read(parsed.raw))

        // A get the band doesn't support comes back as a status-only ack.
        assertEquals(Incoming.Ack(8, 14, 1), Incoming.parse(8, 14, ProtoWriter().uint(1, 8).uint(2, 14).uint(100, 1).toByteArray()))
        assertNull(Incoming.parse(8, 14, ProtoWriter().uint(1, 8).uint(2, 14).toByteArray()))
    }

    @Test
    fun `write answers seen from a Band 10 are acks`() {
        // 8/9 with an empty field 10, and 8/9 with 10 { 3: "" }, as logged after SpO2 writes.
        val empty = ProtoWriter().uint(1, 8).uint(2, 9).bytes(10, ByteArray(0)).toByteArray()
        assertEquals(Incoming.Ack(8, 9, 0), Incoming.parse(8, 9, empty))
        val echo = ProtoWriter().uint(1, 8).uint(2, 9).message(10, ProtoWriter().bytes(3, ByteArray(0))).toByteArray()
        assertEquals(Incoming.Ack(8, 9, 0), Incoming.parse(8, 9, echo))
        // 7/12 { 9 { 11: 0 } } after writing quick replies.
        val canned = ProtoWriter().uint(1, 7).uint(2, 12).message(9, ProtoWriter().uint(11, 0)).toByteArray()
        assertEquals(Incoming.Ack(7, 12, 0), Incoming.parse(7, 12, canned))
    }

    @Test
    fun `raise to wake and language`() {
        val raw = RaiseToWakeSettings(1, DayTime(7, 0), DayTime(23, 30)).applyTo(ByteArray(0))
        val set = ProtoMessage.parse(DeviceSettings.write(SettingKind.RAISE_TO_WAKE, raw))
        assertEquals(2, set.int(1))
        assertEquals(25, set.int(2))
        assertEquals(1, set.message(4)!!.message(7)!!.int(1))
        val lang = ProtoMessage.parse(DeviceSettings.language("en_gb"))
        assertEquals(6, lang.int(2))
        assertEquals("en_gb", lang.message(4)!!.message(20)!!.string(1))
    }

    @Test
    fun `user info carries profile and goals`() {
        val profile = UserProfile(175, 70.5f, java.time.LocalDate.of(2000, 3, 9), 1, goalSteps = 10_000, maxHeartRateOverride = 190)
        val cmd = ProtoMessage.parse(DeviceSettings.userInfo(profile))
        assertEquals(8, cmd.int(1))
        assertEquals(0, cmd.int(2))
        val info = cmd.message(10)!!.message(1)!!
        assertEquals(175, info.int(1))
        assertEquals(20000309, info.int(3))
        assertEquals(1, info.int(4))
        assertEquals(190, info.int(5))
        assertEquals(10_000, info.int(7))
        assertEquals(12, info.int(9))
        assertEquals(30, info.int(11))
    }

    @Test
    fun `off-wrist lock drops the pin and writes only the state`() {
        val reply = ProtoWriter().uint(1, 2).uint(2, 9)
            .message(4, ProtoWriter().message(19, ProtoWriter().uint(1, 2).string(2, "123456").uint(3, 0)))
            .toByteArray()
        val setting = Incoming.parse(2, 9, reply) as Incoming.Setting
        assertEquals(SettingKind.OFF_WRIST_LOCK, setting.kind)
        val stored = ProtoMessage.parse(setting.raw)
        assertNull(stored.bytes(2), "the PIN is never kept")
        val lock = OffWristLock.read(setting.raw)
        assertEquals(true, lock.enabled)
        assertContentEquals(ProtoWriter().uint(1, 1).toByteArray(), lock.withEnabled(false))
        assertContentEquals(ProtoWriter().uint(1, 3).toByteArray(), OffWristLock(3).withEnabled(true))
        // Writes are acked with a status-only or empty echo.
        assertEquals(Incoming.Ack(2, 21, 0), Incoming.parse(2, 21, ProtoWriter().uint(1, 2).uint(2, 21).toByteArray()))
    }

    @Test
    fun `goal alert`() {
        val raw = ProtoWriter().bool(1, false).uint(2, 1).toByteArray()
        assertEquals(GoalAlertSettings(false), GoalAlertSettings.read(raw))
        val out = ProtoMessage.parse(GoalAlertSettings(true).applyTo(raw))
        assertEquals(true, out.bool(1))
        assertEquals(1, out.int(2))
    }
}
