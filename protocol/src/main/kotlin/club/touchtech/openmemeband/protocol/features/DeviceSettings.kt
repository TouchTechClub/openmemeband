package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoPatch
import club.touchtech.openmemeband.protocol.wire.ProtoWriter

/**
 * Band settings that are read with one subtype and written with another. The app keeps the raw
 * bytes the band sent and changes only the fields the user touched, so settings we don't model
 * survive. See docs/protocol/spec-weather-music-schedule.md §3.4 and §4.2.
 *
 * Most settings are a message at [bodyField]. A [scalar] setting is a bare number or bool there
 * instead; its raw bytes are kept as the one-field message `{1: value}` so the typed views read
 * and patch it like the others.
 */
public enum class SettingKind(
    internal val type: Int,
    internal val getSubtype: Int,
    internal val setSubtype: Int,
    internal val commandField: Int,
    internal val bodyField: Int,
    internal val scalar: Boolean = false,
) {
    HEART_RATE(8, 10, 11, 10, 8),
    SPO2(8, 8, 9, 10, 7),
    STRESS(8, 14, 15, 10, 10),
    STANDING(8, 12, 13, 10, 9),
    RAISE_TO_WAKE(2, 24, 25, 4, 7),
    SLEEP_MODE(17, 8, 9, 19, 9),
    GOAL_ALERT(8, 21, 22, 10, 13),
    OFF_WRIST_LOCK(2, 9, 21, 4, 19),

    // Display and layout: docs/protocol/spec-display-layout.md.
    ALWAYS_ON_DISPLAY(2, 65, 66, 4, 11),
    APP_MENU(2, 29, 30, 4, 10),
    WORKOUT_LIST(2, 39, 40, 4, 14),

    // Night mode (screen dimming): docs/protocol/spec-band-settings-extra.md §2.
    NIGHT_MODE(2, 10, 11, 4, 23),

    // Where the band is worn (wrist, shoe clip, necklace): spec-band-settings-extra.md §6.
    // The read carries System.34 asking for the wearing mode; the reply and the write are System.35.
    WEAR_MODE(2, 14, 15, 4, 35),

    // Vitality reminders (Health.14): spec-band-settings-extra.md §7.
    VITALITY_REMINDER(8, 35, 36, 10, 14),

    // Screen on for notifications (Notification.7, a bool): spec-notifications-calls-find.md §1.8.
    SCREEN_ON_NOTIFICATIONS(7, 6, 7, 9, 7, scalar = true),
    ;

    public companion object {
        /** The setting a read reply (or its "unsupported" answer) belongs to. */
        public fun forGet(type: Int, subtype: Int): SettingKind? = entries.firstOrNull { it.type == type && it.getSubtype == subtype }

        /** The setting a write acknowledgement belongs to. */
        public fun forSet(type: Int, subtype: Int): SettingKind? = entries.firstOrNull { it.type == type && it.setSubtype == subtype }
    }
}

public object DeviceSettings {
    /**
     * Asks the band for the current value; it answers with the same type/subtype. Only the wear
     * mode read has a body: System.34 {1: 4} names the setting wanted (spec-band-settings-extra.md §6).
     */
    public fun request(kind: SettingKind): ByteArray {
        val w = ProtoWriter().uint(1, kind.type).uint(2, kind.getSubtype)
        if (kind == SettingKind.WEAR_MODE) w.message(kind.commandField, ProtoWriter().message(F_MISC_GET, ProtoWriter().uint(1, MISC_WEARING_MODE)))
        return w.toByteArray()
    }

    /** Writes the whole setting back (as read, with the user's changes patched in). */
    public fun write(kind: SettingKind, raw: ByteArray): ByteArray {
        val body = if (kind.scalar) {
            ProtoWriter().uint(kind.bodyField, ProtoMessage.parse(raw).uint(1) ?: 0L)
        } else {
            ProtoWriter().bytes(kind.bodyField, raw)
        }
        return ProtoWriter().uint(1, kind.type).uint(2, kind.setSubtype).message(kind.commandField, body).toByteArray()
    }

    /** 2/6: the band's display language, as a lowercase locale such as `en_us`. */
    public fun language(code: String): ByteArray = ProtoWriter()
        .uint(1, 2)
        .uint(2, 6)
        .message(4, ProtoWriter().message(20, ProtoWriter().string(1, code)))
        .toByteArray()

    /** 8/0: the user's profile and goals (Health.1 UserInfo). Write-only; the band has no read for it. */
    public fun userInfo(profile: UserProfile): ByteArray {
        val info = ProtoWriter()
            .uint(1, profile.heightCm)
            .float(2, profile.weightKg)
            .uint(3, profile.birthday.year * 10_000 + profile.birthday.monthValue * 100 + profile.birthday.dayOfMonth)
            .uint(4, profile.sex)
            .uint(5, profile.maxHeartRate)
            .uint(6, profile.goalCalories)
            .uint(7, profile.goalSteps)
            .uint(9, profile.goalStandingHours)
            .uint(11, profile.goalMovingMinutes)
        return ProtoWriter().uint(1, 8).uint(2, 0).message(10, ProtoWriter().message(1, info)).toByteArray()
    }

    /**
     * 2/0 with System.1 = 1: erase and unpair a connected band. The band erases everything,
     * including its pairing.
     * See docs/protocol/spec-band-settings-extra.md §4.
     */
    public fun eraseAndUnpair(): ByteArray = ProtoWriter()
        .uint(1, 2)
        .uint(2, 0)
        .message(4, ProtoWriter().uint(1, RESET_ERASE_ALL))
        .toByteArray()

    private const val RESET_ERASE_ALL = 1

    /** Command.100: the status a reply carries; nonzero is an error. */
    private const val F_STATUS = 100

    /** System.34, MiscSettingGet: which misc setting a 2/14 read asks for. */
    private const val F_MISC_GET = 34

    /** MiscSettingGet.1 value for the wearing mode. */
    private const val MISC_WEARING_MODE = 4

    internal fun parse(kind: SettingKind, cmd: ProtoMessage): ByteArray? {
        // An error status means the band refused the read: no value, whatever the envelope holds.
        // The reply then reads as a refusal (Incoming.Ack) for every kind, not as a default setting.
        if (cmd.int(F_STATUS).let { it != null && it != 0 }) return null
        if (kind.scalar) {
            // proto2 may leave out a false bool: a reply with the service message but no field means 0.
            val value = cmd.message(kind.commandField)?.let { it.uint(kind.bodyField) ?: 0L } ?: return null
            return ProtoWriter().uint(1, value).toByteArray()
        }
        val body = cmd.message(kind.commandField)?.bytes(kind.bodyField) ?: return null
        // The lock reply can carry the PIN (field 2). Keep only the state so it never reaches memory dumps or logs.
        if (kind == SettingKind.OFF_WRIST_LOCK) return ProtoWriter().uint(1, ProtoMessage.parse(body).int(1) ?: 0).toByteArray()
        // A misc-setting reply without the wearing mode doesn't answer the wear mode read.
        if (kind == SettingKind.WEAR_MODE && WearMode.read(body) == null) return null
        return body
    }
}

/**
 * Profile and goals sent with 8/0. [sex] 1 male, 2 female. [maxHeartRate] defaults to 220 − age.
 */
public data class UserProfile(
    val heightCm: Int,
    val weightKg: Float,
    val birthday: java.time.LocalDate,
    val sex: Int,
    val goalSteps: Int = 8_000,
    val goalCalories: Int = 350,
    val goalStandingHours: Int = 12,
    val goalMovingMinutes: Int = 30,
    val maxHeartRateOverride: Int? = null,
) {
    val maxHeartRate: Int
        get() = maxHeartRateOverride ?: (220 - java.time.Period.between(birthday, java.time.LocalDate.now()).years).coerceIn(100, 220)
}

/** Health.13: vibrate when a daily goal is reached. */
public data class GoalAlertSettings(val enabled: Boolean) {
    public fun applyTo(raw: ByteArray): ByteArray = ProtoPatch(raw).bool(1, enabled).toByteArray()

    public companion object {
        public fun read(raw: ByteArray): GoalAlertSettings = GoalAlertSettings(ProtoMessage.parse(raw).bool(1) ?: false)
    }
}

/**
 * Where the band is worn: System.35 (MiscSettingSet) field 3 {1 mode}. [mode] is [WRIST], [SHOE_CLIP]
 * or [NECKLACE]; the band may also send a value with no known meaning (3 is valid on the wire), which
 * is shown as it is and never written back unless the user picks a mode. Read with 2/14, written with
 * 2/15, and pushed by the band with 2/42 when it's changed there. See spec-band-settings-extra.md §6.
 */
public data class WearMode(val mode: Int) {
    /**
     * A fresh MiscSettingSet with only the wearing mode. The other fields of that message are
     * other settings, so they're never echoed back.
     */
    public fun toRaw(): ByteArray = ProtoWriter().message(F_WEARING_MODE, ProtoWriter().uint(1, mode)).toByteArray()

    public companion object {
        public const val WRIST: Int = 0
        public const val SHOE_CLIP: Int = 1
        public const val NECKLACE: Int = 2

        /** The modes in the order to offer them. */
        public val MODES: List<Int> = listOf(WRIST, SHOE_CLIP, NECKLACE)

        /**
         * The modes to offer: [MODES], without the shoe clip on a band with the necklace capability bit
         * ([BandCapabilities.necklaceMode]). The [current] mode is added at the end when it isn't one
         * of them (an unknown value, or a shoe clip the band reports anyway), so it shows as selected.
         */
        public fun options(current: Int?, necklaceMode: Boolean): List<Int> {
            val offered = if (necklaceMode) MODES - SHOE_CLIP else MODES
            return if (current == null || current in offered) offered else offered + current
        }

        private const val F_WEARING_MODE = 3

        /** Null when [raw] carries no wearing mode. */
        public fun read(raw: ByteArray): WearMode? = ProtoMessage.parse(raw).message(F_WEARING_MODE)?.let { WearMode(it.int(1) ?: WRIST) }
    }
}

/**
 * Health.14: the band's Vitality reminders. [sevenDay] tells when the 7-day Vitality score reaches
 * a new stage; [dailyLimit] tells when today's points have reached the most a day can add.
 * Read with 8/35, written with 8/36. See spec-band-settings-extra.md §7.
 */
public data class VitalityReminders(val sevenDay: Boolean, val dailyLimit: Boolean) {
    val anyOn: Boolean get() = sevenDay || dailyLimit

    public fun applyTo(raw: ByteArray): ByteArray = ProtoPatch(raw).bool(1, sevenDay).bool(2, dailyLimit).toByteArray()

    public companion object {
        public fun read(raw: ByteArray): VitalityReminders {
            val m = ProtoMessage.parse(raw)
            return VitalityReminders(sevenDay = m.bool(1) ?: false, dailyLimit = m.bool(2) ?: false)
        }
    }
}

/**
 * Notification.7: the band lights its screen when a notification arrives. Read with 7/6, written
 * with 7/7. A scalar setting, so the raw bytes are `{1: value}` ([SettingKind]). See
 * spec-notifications-calls-find.md §1.8.
 */
public data class ScreenOnForNotifications(val on: Boolean) {
    public fun applyTo(raw: ByteArray): ByteArray = ProtoPatch(raw).bool(1, on).toByteArray()

    public companion object {
        public fun read(raw: ByteArray): ScreenOnForNotifications = ScreenOnForNotifications(ProtoMessage.parse(raw).bool(1) ?: false)
    }
}

/**
 * System.19: lock the band with its PIN when it's taken off. [state] 1 off, 2 on, 3 on and
 * required (for payments). The PIN itself is set on the band; the phone only switches the state.
 */
public data class OffWristLock(val state: Int) {
    val enabled: Boolean get() = state >= 2
    val required: Boolean get() = state == 3

    /** A fresh message with only the state (never echo a PIN back). */
    public fun withEnabled(on: Boolean): ByteArray =
        ProtoWriter().uint(1, if (!on) 1 else if (required) 3 else 2).toByteArray()

    public companion object {
        public fun read(raw: ByteArray): OffWristLock = OffWristLock(ProtoMessage.parse(raw).int(1) ?: 1)
    }
}

/** Hour and minute of a daily schedule. */
public data class DayTime(val hour: Int, val minute: Int) {
    override fun toString(): String = "%02d:%02d".format(hour, minute)

    internal companion object {
        fun of(m: ProtoMessage?, default: DayTime): DayTime =
            if (m == null) default else DayTime((m.int(1) ?: 0).coerceIn(0, 23), (m.int(2) ?: 0).coerceIn(0, 59))
    }
}

private fun ProtoPatch.time(field: Int, t: DayTime) = message(field) { uint(1, t.hour).uint(2, t.minute) }

/** Health.8. [intervalMinutes] 0 is "smart". */
public data class HeartRateSettings(
    val enabled: Boolean,
    val intervalMinutes: Int,
    val highAlert: Boolean,
    val highThreshold: Int,
    val lowAlert: Boolean,
    val lowThreshold: Int,
) {
    public fun applyTo(raw: ByteArray): ByteArray = ProtoPatch(raw)
        .bool(1, !enabled)
        .uint(2, intervalMinutes)
        .bool(3, highAlert)
        .uint(4, highThreshold)
        .message(8) { bool(1, lowAlert).uint(2, lowThreshold) }
        .toByteArray()

    public companion object {
        public val INTERVALS: List<Int> = listOf(0, 1, 10, 30)
        public val HIGH_THRESHOLDS: List<Int> = (100..150 step 5).toList()
        public val LOW_THRESHOLDS: List<Int> = listOf(40, 45, 50)

        public fun read(raw: ByteArray): HeartRateSettings {
            val m = ProtoMessage.parse(raw)
            val low = m.message(8)
            return HeartRateSettings(
                enabled = m.bool(1) != true,
                intervalMinutes = m.int(2) ?: 0,
                highAlert = m.bool(3) ?: false,
                highThreshold = m.int(4) ?: 120,
                lowAlert = low?.bool(1) ?: false,
                lowThreshold = low?.int(2) ?: 40,
            )
        }
    }
}

/**
 * The workout high-heart-rate alert, Health.8 field 6 {1 on, 2 bpm}. It's separate from the
 * resting alert (fields 3 and 4). A band that has it always sends field 6; [read] returns null
 * when it's missing, and the switch is hidden then (spec-band-settings-extra.md §1).
 */
public data class WorkoutHeartRateAlert(val enabled: Boolean, val threshold: Int) {
    public fun applyTo(raw: ByteArray): ByteArray = ProtoPatch(raw).message(FIELD) { bool(1, enabled).uint(2, threshold) }.toByteArray()

    public companion object {
        private const val FIELD = 6

        /** 160 to 200 bpm. */
        public val THRESHOLDS: List<Int> = (160..200 step 5).toList()

        public fun read(raw: ByteArray): WorkoutHeartRateAlert? {
            val m = ProtoMessage.parse(raw).message(FIELD) ?: return null
            return WorkoutHeartRateAlert(enabled = m.bool(1) ?: false, threshold = m.int(2)?.takeIf { it > 0 } ?: THRESHOLDS.first())
        }
    }
}

/**
 * Sleep tracking, which lives inside the heart-rate settings (Health.8): 5 {1 advanced sleep
 * monitoring}, 9 sleep breathing quality and 11 sleep respiratory rate (0 = not offered, 1 on,
 * 2 off). A null value means this band doesn't offer that switch; [applyTo] leaves it alone.
 */
public data class SleepTrackingSettings(val advanced: Boolean?, val breathingQuality: Boolean?, val respiratoryRate: Boolean?) {
    val anyOffered: Boolean get() = advanced != null || breathingQuality != null || respiratoryRate != null

    public fun applyTo(raw: ByteArray): ByteArray {
        val patch = ProtoPatch(raw)
        advanced?.let { on -> patch.message(5) { bool(1, on) } }
        breathingQuality?.let { patch.uint(9, if (it) 1 else 2) }
        respiratoryRate?.let { patch.uint(11, if (it) 1 else 2) }
        return patch.toByteArray()
    }

    public companion object {
        public fun read(raw: ByteArray): SleepTrackingSettings {
            val m = ProtoMessage.parse(raw)
            fun triState(field: Int) = when (m.int(field) ?: 0) {
                0 -> null
                1 -> true
                else -> false
            }
            return SleepTrackingSettings(
                advanced = m.message(5)?.let { it.bool(1) ?: false },
                breathingQuality = triState(9),
                respiratoryRate = triState(11),
            )
        }
    }
}

/** Health.7. [mode] 0 off, 1 during sleep, 2 all day. */
public data class SpO2Settings(val mode: Int, val lowAlert: Boolean, val lowThreshold: Int) {
    public fun applyTo(raw: ByteArray): ByteArray = ProtoPatch(raw)
        .uint(2, mode)
        .message(4) { bool(1, lowAlert).uint(2, lowThreshold) }
        .toByteArray()

    public companion object {
        public val LOW_THRESHOLDS: List<Int> = listOf(80, 85, 90)

        public fun read(raw: ByteArray): SpO2Settings {
            val m = ProtoMessage.parse(raw)
            val low = m.message(4)
            return SpO2Settings(mode = m.int(2) ?: 0, lowAlert = low?.bool(1) ?: false, lowThreshold = low?.int(2) ?: 90)
        }
    }
}

/** Health.10. */
public data class StressSettings(val allDay: Boolean, val relaxReminder: Boolean) {
    public fun applyTo(raw: ByteArray): ByteArray = ProtoPatch(raw)
        .bool(1, allDay)
        .message(2) { bool(1, relaxReminder) }
        .toByteArray()

    public companion object {
        public fun read(raw: ByteArray): StressSettings {
            val m = ProtoMessage.parse(raw)
            return StressSettings(allDay = m.bool(1) ?: false, relaxReminder = m.message(2)?.bool(1) ?: false)
        }
    }
}

/** Health.9: "time to stand up" reminders between [start] and [end]. */
public data class StandingSettings(val enabled: Boolean, val start: DayTime, val end: DayTime) {
    public fun applyTo(raw: ByteArray): ByteArray = ProtoPatch(raw).bool(1, enabled).time(2, start).time(3, end).toByteArray()

    public companion object {
        public fun read(raw: ByteArray): StandingSettings {
            val m = ProtoMessage.parse(raw)
            return StandingSettings(
                enabled = m.bool(1) ?: false,
                start = DayTime.of(m.message(2), DayTime(8, 0)),
                end = DayTime.of(m.message(3), DayTime(22, 0)),
            )
        }
    }
}

/** System.7. [mode] 0 all day, 1 scheduled, 2 off. */
public data class RaiseToWakeSettings(val mode: Int, val start: DayTime, val end: DayTime) {
    public fun applyTo(raw: ByteArray): ByteArray = ProtoPatch(raw).uint(1, mode).time(2, start).time(3, end).toByteArray()

    public companion object {
        public fun read(raw: ByteArray): RaiseToWakeSettings {
            val m = ProtoMessage.parse(raw)
            return RaiseToWakeSettings(
                mode = m.int(1) ?: 0,
                start = DayTime.of(m.message(2), DayTime(7, 0)),
                end = DayTime.of(m.message(3), DayTime(23, 0)),
            )
        }
    }
}

/**
 * System.23: night mode, which dims the screen. [mode] 1 off, 2 from sunset to sunrise, 3 on a
 * schedule between [start] and [end]. Read with 2/10, written with 2/11.
 */
public data class NightModeSettings(val mode: Int, val start: DayTime, val end: DayTime) {
    public fun applyTo(raw: ByteArray): ByteArray = ProtoPatch(raw).uint(1, mode).time(2, start).time(3, end).toByteArray()

    public companion object {
        public const val OFF: Int = 1
        public const val SUNSET: Int = 2
        public const val SCHEDULED: Int = 3

        public fun read(raw: ByteArray): NightModeSettings {
            val m = ProtoMessage.parse(raw)
            val mode = m.int(1) ?: OFF
            // Defaults when the band sends no times: 19:30–06:30 for sunset, 22:00–07:00 otherwise.
            val sunset = mode == SUNSET
            return NightModeSettings(
                mode = mode,
                start = DayTime.of(m.message(2), if (sunset) DayTime(19, 30) else DayTime(22, 0)),
                end = DayTime.of(m.message(3), if (sunset) DayTime(6, 30) else DayTime(7, 0)),
            )
        }
    }
}

/** Schedule.9: the band goes quiet (no raise to wake, no buzz) between [start] and [end]. */
public data class SleepModeSettings(val enabled: Boolean, val start: DayTime, val end: DayTime) {
    public fun applyTo(raw: ByteArray): ByteArray = ProtoPatch(raw)
        .bool(1, enabled)
        .message(2) {
            time(1, start)
            time(2, end)
        }
        .toByteArray()

    public companion object {
        public fun read(raw: ByteArray): SleepModeSettings {
            val m = ProtoMessage.parse(raw)
            val schedule = m.message(2)
            return SleepModeSettings(
                enabled = m.bool(1) ?: false,
                start = DayTime.of(schedule?.message(1), DayTime(23, 0)),
                end = DayTime.of(schedule?.message(2), DayTime(7, 0)),
            )
        }
    }
}
