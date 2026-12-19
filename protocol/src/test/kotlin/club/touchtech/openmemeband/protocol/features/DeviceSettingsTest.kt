package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.toHex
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
    fun `workout heart-rate alert is Health 8 field 6`() {
        assertNull(WorkoutHeartRateAlert.read(hrRaw), "no field 6: the band doesn't offer it")

        val withWorkout = ProtoPatch(hrRaw).message(6) { bool(1, false).uint(2, 170).uint(3, 9) }.toByteArray()
        val alert = WorkoutHeartRateAlert.read(withWorkout)
        assertEquals(WorkoutHeartRateAlert(enabled = false, threshold = 170), alert)

        val out = ProtoMessage.parse(alert!!.copy(enabled = true, threshold = 185).applyTo(withWorkout))
        assertEquals(true, out.message(6)!!.bool(1))
        assertEquals(185, out.message(6)!!.int(2))
        assertEquals(9, out.message(6)!!.int(3), "unknown field inside the workout alert survives")
        assertEquals(true, out.bool(3), "resting high alert untouched")
        assertEquals(130, out.int(4))
        assertEquals(45, out.message(8)!!.int(2), "low alert untouched")
        assertEquals("keep me", out.string(99))

        // An empty field 6 still means "offered"; the threshold falls back to the lowest choice.
        val empty = ProtoPatch(hrRaw).bytes(6, ByteArray(0)).toByteArray()
        assertEquals(WorkoutHeartRateAlert(false, 160), WorkoutHeartRateAlert.read(empty))
    }

    @Test
    fun `night mode is System 23 read with 2-10 and written with 2-11`() {
        val get = ProtoMessage.parse(DeviceSettings.request(SettingKind.NIGHT_MODE))
        assertEquals(2, get.int(1))
        assertEquals(10, get.int(2))

        // A reply as the documented layout describes it: 1 mode, 2 start, 3 end, plus a field we don't know.
        val body = ProtoWriter()
            .uint(1, 3)
            .message(2, ProtoWriter().uint(1, 21).uint(2, 15))
            .message(3, ProtoWriter().uint(1, 6).uint(2, 45))
            .uint(7, 5)
            .toByteArray()
        val reply = ProtoWriter().uint(1, 2).uint(2, 10).message(4, ProtoWriter().bytes(23, body)).toByteArray()
        val setting = Incoming.parse(2, 10, reply) as Incoming.Setting
        assertEquals(SettingKind.NIGHT_MODE, setting.kind)
        val night = NightModeSettings.read(setting.raw)
        assertEquals(NightModeSettings(NightModeSettings.SCHEDULED, DayTime(21, 15), DayTime(6, 45)), night)

        val raw = night.copy(mode = NightModeSettings.OFF).applyTo(setting.raw)
        val set = ProtoMessage.parse(DeviceSettings.write(SettingKind.NIGHT_MODE, raw))
        assertEquals(2, set.int(1))
        assertEquals(11, set.int(2))
        val written = set.message(4)!!.message(23)!!
        assertEquals(1, written.int(1))
        assertEquals(21, written.message(2)!!.int(1))
        assertEquals(5, written.int(7), "unknown field survives")
        assertEquals(Incoming.Ack(2, 11, 0), Incoming.parse(2, 11, ProtoWriter().uint(1, 2).uint(2, 11).toByteArray()))
        // A band without night mode refuses the read.
        assertEquals(Incoming.Ack(2, 10, 1), Incoming.parse(2, 10, ProtoWriter().uint(1, 2).uint(2, 10).uint(100, 1).toByteArray()))
    }

    @Test
    fun `night mode defaults when the band sends no times`() {
        assertEquals(NightModeSettings(NightModeSettings.OFF, DayTime(22, 0), DayTime(7, 0)), NightModeSettings.read(ByteArray(0)))
        val sunset = ProtoWriter().uint(1, 2).toByteArray()
        assertEquals(NightModeSettings(NightModeSettings.SUNSET, DayTime(19, 30), DayTime(6, 30)), NightModeSettings.read(sunset))
    }

    @Test
    fun `erase and unpair is 2-0 with System 1 = 1`() {
        val cmd = ProtoMessage.parse(DeviceSettings.eraseAndUnpair())
        assertEquals(2, cmd.int(1))
        assertEquals(0, cmd.int(2))
        assertEquals(1, cmd.message(4)!!.int(1))
        assertEquals(setOf(1), cmd.message(4)!!.fieldNumbers, "nothing else in the System message")
    }

    @Test
    fun `goal alert`() {
        val raw = ProtoWriter().bool(1, false).uint(2, 1).toByteArray()
        assertEquals(GoalAlertSettings(false), GoalAlertSettings.read(raw))
        val out = ProtoMessage.parse(GoalAlertSettings(true).applyTo(raw))
        assertEquals(true, out.bool(1))
        assertEquals(1, out.int(2))
    }

    @Test
    fun `wear mode is read with 2-14 asking for setting 4 and written with 2-15`() {
        val get = ProtoMessage.parse(DeviceSettings.request(SettingKind.WEAR_MODE))
        assertEquals(2, get.int(1))
        assertEquals(14, get.int(2))
        assertEquals(4, get.message(4)!!.message(34)!!.int(1), "MiscSettingGet asks for the wearing mode")

        // The reply is a MiscSettingSet (System.35) with the mode at field 3.
        val reply = ProtoWriter().uint(1, 2).uint(2, 14)
            .message(4, ProtoWriter().message(35, ProtoWriter().message(3, ProtoWriter().uint(1, WearMode.SHOE_CLIP))))
            .toByteArray()
        val setting = Incoming.parse(2, 14, reply) as Incoming.Setting
        assertEquals(SettingKind.WEAR_MODE, setting.kind)
        assertEquals(WearMode(WearMode.SHOE_CLIP), WearMode.read(setting.raw))

        // The write is a fresh MiscSettingSet with only the wearing mode, never an echo of other misc settings.
        val set = ProtoMessage.parse(DeviceSettings.write(SettingKind.WEAR_MODE, WearMode(WearMode.NECKLACE).toRaw()))
        assertEquals(2, set.int(1))
        assertEquals(15, set.int(2))
        val misc = set.message(4)!!.message(35)!!
        assertEquals(setOf(3), misc.fieldNumbers)
        assertEquals(2, misc.message(3)!!.int(1))
        assertEquals(Incoming.Ack(2, 15, 0), Incoming.parse(2, 15, ProtoWriter().uint(1, 2).uint(2, 15).toByteArray()))
    }

    @Test
    fun `a misc-setting reply without the wearing mode is not a wear mode answer`() {
        val dndOnly = ProtoWriter().uint(1, 2).uint(2, 14)
            .message(4, ProtoWriter().message(35, ProtoWriter().message(2, ProtoWriter().uint(1, 1))))
            .toByteArray()
        assertNull(Incoming.parse(2, 14, dndOnly))
        assertNull(WearMode.read(ByteArray(0)))
        // A refusal is a status-only ack, as for the other reads.
        assertEquals(Incoming.Ack(2, 14, 1), Incoming.parse(2, 14, ProtoWriter().uint(1, 2).uint(2, 14).uint(100, 1).toByteArray()))
    }

    @Test
    fun `the band's 2-42 push still reports the wearing mode`() {
        val push = ProtoWriter().uint(1, 2).uint(2, 42)
            .message(4, ProtoWriter().message(35, ProtoWriter().message(3, ProtoWriter().uint(1, 2))))
            .toByteArray()
        assertEquals(Incoming.WearingMode(2), Incoming.parse(2, 42, push))
    }

    @Test
    fun `a necklace band is offered wrist and necklace, other bands all three`() {
        assertEquals(listOf(WearMode.WRIST, WearMode.SHOE_CLIP, WearMode.NECKLACE), WearMode.options(WearMode.WRIST, necklaceMode = false))
        assertEquals(listOf(WearMode.WRIST, WearMode.NECKLACE), WearMode.options(WearMode.NECKLACE, necklaceMode = true))
        // A shoe clip the band reports anyway stays visible as the current choice.
        assertEquals(listOf(WearMode.WRIST, WearMode.NECKLACE, WearMode.SHOE_CLIP), WearMode.options(WearMode.SHOE_CLIP, necklaceMode = true))
        assertEquals(listOf(WearMode.WRIST, WearMode.NECKLACE), WearMode.options(null, necklaceMode = true))
    }

    @Test
    fun `an unknown wearing mode 3 is read and shown as it is, not mapped to a known mode`() {
        val reply = ProtoWriter().uint(1, 2).uint(2, 14)
            .message(4, ProtoWriter().message(35, ProtoWriter().message(3, ProtoWriter().uint(1, 3))))
            .toByteArray()
        val setting = Incoming.parse(2, 14, reply) as Incoming.Setting
        assertEquals(WearMode(3), WearMode.read(setting.raw))
        assertEquals(listOf(WearMode.WRIST, WearMode.SHOE_CLIP, WearMode.NECKLACE, 3), WearMode.options(3, necklaceMode = false))
        assertEquals(listOf(WearMode.WRIST, WearMode.NECKLACE, 3), WearMode.options(3, necklaceMode = true))

        val push = ProtoWriter().uint(1, 2).uint(2, 42)
            .message(4, ProtoWriter().message(35, ProtoWriter().message(3, ProtoWriter().uint(1, 3))))
            .toByteArray()
        assertEquals(Incoming.WearingMode(3), Incoming.parse(2, 42, push))
    }

    @Test
    fun `a wearing mode with the hybrid sub-message still reads, and the write never echoes it`() {
        val misc = ProtoWriter().message(3, ProtoWriter().uint(1, WearMode.WRIST).message(2, ProtoWriter().uint(1, 1).uint(2, 0xFFL)))
        val reply = ProtoWriter().uint(1, 2).uint(2, 14).message(4, ProtoWriter().message(35, misc)).toByteArray()
        val setting = Incoming.parse(2, 14, reply) as Incoming.Setting
        val mode = WearMode.read(setting.raw)!!
        assertEquals(WearMode(WearMode.WRIST), mode)
        val written = ProtoMessage.parse(mode.toRaw()).message(3)!!
        assertEquals(setOf(1), written.fieldNumbers)
    }

    @Test
    fun `vitality reminders are Health 14 read with 8-35 and written with 8-36`() {
        val get = ProtoMessage.parse(DeviceSettings.request(SettingKind.VITALITY_REMINDER))
        assertEquals(8, get.int(1))
        assertEquals(35, get.int(2))
        assertEquals(setOf(1, 2), get.fieldNumbers, "the read has no body")

        val body = ProtoWriter().bool(1, true).bool(2, false).uint(9, 4).toByteArray()
        val reply = ProtoWriter().uint(1, 8).uint(2, 35).message(10, ProtoWriter().bytes(14, body)).toByteArray()
        val setting = Incoming.parse(8, 35, reply) as Incoming.Setting
        assertEquals(SettingKind.VITALITY_REMINDER, setting.kind)
        val vitality = VitalityReminders.read(setting.raw)
        assertEquals(VitalityReminders(sevenDay = true, dailyLimit = false), vitality)

        val raw = vitality.copy(sevenDay = false, dailyLimit = true).applyTo(setting.raw)
        val set = ProtoMessage.parse(DeviceSettings.write(SettingKind.VITALITY_REMINDER, raw))
        assertEquals(8, set.int(1))
        assertEquals(36, set.int(2))
        val written = set.message(10)!!.message(14)!!
        assertEquals(false, written.bool(1))
        assertEquals(true, written.bool(2))
        assertEquals(4, written.int(9), "unknown field survives")
        assertEquals(VitalityReminders(false, false), VitalityReminders.read(ByteArray(0)))
    }

    @Test
    fun `screen on for notifications is a bare bool at Notification 7`() {
        val get = ProtoMessage.parse(DeviceSettings.request(SettingKind.SCREEN_ON_NOTIFICATIONS))
        assertEquals(7, get.int(1))
        assertEquals(6, get.int(2))
        assertEquals(setOf(1, 2), get.fieldNumbers, "the read has no body")

        val on = ProtoWriter().uint(1, 7).uint(2, 6).message(9, ProtoWriter().bool(7, true)).toByteArray()
        val setting = Incoming.parse(7, 6, on) as Incoming.Setting
        assertEquals(SettingKind.SCREEN_ON_NOTIFICATIONS, setting.kind)
        assertEquals(ScreenOnForNotifications(true), ScreenOnForNotifications.read(setting.raw))

        // A false bool may be left out: an empty Notification still answers the read.
        val off = ProtoWriter().uint(1, 7).uint(2, 6).bytes(9, ByteArray(0)).toByteArray()
        assertEquals(ScreenOnForNotifications(false), ScreenOnForNotifications.read((Incoming.parse(7, 6, off) as Incoming.Setting).raw))
        // No Notification at all is no answer.
        assertNull(Incoming.parse(7, 6, ProtoWriter().uint(1, 7).uint(2, 6).toByteArray()))
        // An empty Notification with an error status is a refusal, not "off".
        val refused = ProtoWriter().uint(1, 7).uint(2, 6).bytes(9, ByteArray(0)).uint(100, 1).toByteArray()
        assertEquals("080710064a00a00601", refused.toHex())
        assertEquals(Incoming.Ack(7, 6, 1), Incoming.parse(7, 6, refused))
        // So is a value next to an error status.
        val refusedOn = ProtoWriter().uint(1, 7).uint(2, 6).message(9, ProtoWriter().bool(7, true)).uint(100, 1).toByteArray()
        assertEquals(Incoming.Ack(7, 6, 1), Incoming.parse(7, 6, refusedOn))
        // Status 0 is success, so the empty Notification still means off.
        val okOff = ProtoWriter().uint(1, 7).uint(2, 6).bytes(9, ByteArray(0)).uint(100, 0).toByteArray()
        assertEquals(ScreenOnForNotifications(false), ScreenOnForNotifications.read((Incoming.parse(7, 6, okOff) as Incoming.Setting).raw))

        val set = ProtoMessage.parse(DeviceSettings.write(SettingKind.SCREEN_ON_NOTIFICATIONS, ScreenOnForNotifications(false).applyTo(setting.raw)))
        assertEquals(7, set.int(1))
        assertEquals(7, set.int(2))
        assertEquals(false, set.message(9)!!.bool(7), "the bool sits directly at field 7, not wrapped")
        assertNull(set.message(9)!!.bytes(7))
        assertEquals(Incoming.Ack(7, 7, 0), Incoming.parse(7, 7, ProtoWriter().uint(1, 7).uint(2, 7).toByteArray()))
    }

    @Test
    fun `an error status refuses every setting read, with or without a body`() {
        for (kind in SettingKind.entries) {
            val head = ProtoWriter().uint(1, kind.type).uint(2, kind.getSubtype)
            // An empty envelope next to the error: a refusal, not a setting full of defaults.
            val empty = ProtoWriter().uint(1, kind.type).uint(2, kind.getSubtype).bytes(kind.commandField, ByteArray(0)).uint(100, 1).toByteArray()
            assertEquals(Incoming.Ack(kind.type, kind.getSubtype, 1), Incoming.parse(kind.type, kind.getSubtype, empty), "$kind, empty envelope")
            // An empty body inside the envelope, likewise.
            val emptyBody = head.message(kind.commandField, ProtoWriter().bytes(kind.bodyField, ByteArray(0))).uint(100, 2).toByteArray()
            assertEquals(Incoming.Ack(kind.type, kind.getSubtype, 2), Incoming.parse(kind.type, kind.getSubtype, emptyBody), "$kind, empty body")
        }
    }

    @Test
    fun `status 0 on a setting read with more than one value is still the setting`() {
        val vitality = ProtoWriter().uint(1, 8).uint(2, 35)
            .message(10, ProtoWriter().message(14, ProtoWriter().bool(1, true)))
            .uint(100, 0)
            .toByteArray()
        val setting = Incoming.parse(8, 35, vitality) as Incoming.Setting
        assertEquals(SettingKind.VITALITY_REMINDER, setting.kind)
        assertEquals(true, ProtoMessage.parse(setting.raw).bool(1))
        // Without any status, as Band 10 answers.
        val plain = ProtoWriter().uint(1, 2).uint(2, 10).message(4, ProtoWriter().message(23, ProtoWriter().bool(1, true))).toByteArray()
        assertEquals(SettingKind.NIGHT_MODE, (Incoming.parse(2, 10, plain) as Incoming.Setting).kind)
    }
}
