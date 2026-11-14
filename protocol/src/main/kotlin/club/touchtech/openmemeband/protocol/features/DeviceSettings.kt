package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoPatch
import club.touchtech.openmemeband.protocol.wire.ProtoWriter

/**
 * Band settings that are read with one subtype and written with another. The app keeps the raw
 * bytes the band sent and changes only the fields the user touched, so settings we don't model
 * survive. See docs/protocol/spec-weather-music-schedule.md §3.4 and §4.2.
 */
public enum class SettingKind(
    internal val type: Int,
    internal val getSubtype: Int,
    internal val setSubtype: Int,
    internal val commandField: Int,
    internal val bodyField: Int,
) {
    HEART_RATE(8, 10, 11, 10, 8),
    SPO2(8, 8, 9, 10, 7),
    STRESS(8, 14, 15, 10, 10),
    STANDING(8, 12, 13, 10, 9),
    RAISE_TO_WAKE(2, 24, 25, 4, 7),
    SLEEP_MODE(17, 8, 9, 19, 9),
    ;

    public companion object {
        /** The setting a read reply (or its "unsupported" answer) belongs to. */
        public fun forGet(type: Int, subtype: Int): SettingKind? = entries.firstOrNull { it.type == type && it.getSubtype == subtype }

        /** The setting a write acknowledgement belongs to. */
        public fun forSet(type: Int, subtype: Int): SettingKind? = entries.firstOrNull { it.type == type && it.setSubtype == subtype }
    }
}

public object DeviceSettings {
    /** Asks the band for the current value; it answers with the same type/subtype. */
    public fun request(kind: SettingKind): ByteArray = ProtoWriter().uint(1, kind.type).uint(2, kind.getSubtype).toByteArray()

    /** Writes the whole setting back (as read, with the user's changes patched in). */
    public fun write(kind: SettingKind, raw: ByteArray): ByteArray = ProtoWriter()
        .uint(1, kind.type)
        .uint(2, kind.setSubtype)
        .message(kind.commandField, ProtoWriter().bytes(kind.bodyField, raw))
        .toByteArray()

    /** 2/6: the band's display language, as a lowercase locale such as `en_us`. */
    public fun language(code: String): ByteArray = ProtoWriter()
        .uint(1, 2)
        .uint(2, 6)
        .message(4, ProtoWriter().message(20, ProtoWriter().string(1, code)))
        .toByteArray()

    internal fun parse(kind: SettingKind, cmd: ProtoMessage): ByteArray? = cmd.message(kind.commandField)?.bytes(kind.bodyField)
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
