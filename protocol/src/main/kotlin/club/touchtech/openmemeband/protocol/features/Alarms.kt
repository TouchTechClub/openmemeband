package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter

/**
 * How an alarm repeats. We only create the first four; [OTHER] is a mode set by another app (e.g.
 * "workdays" from the holiday calendar), kept as [BandAlarm.rawRepeat] and sent back unchanged.
 */
public enum class AlarmRepeat(internal val wire: Int) {
    ONCE(0),
    DAILY(1),
    MON_TO_FRI(4),
    CUSTOM(5),
    OTHER(-1),
    ;

    internal companion object {
        fun of(wire: Int?): AlarmRepeat = entries.firstOrNull { it.wire == wire && it != OTHER } ?: if (wire == null) ONCE else OTHER
    }
}

/**
 * An alarm on the band. [id] is assigned by the band (null before creation). [days] is a bitmask
 * for [AlarmRepeat.CUSTOM]: bit 0 Monday … bit 6 Sunday.
 */
public data class BandAlarm(
    val id: Int?,
    val hour: Int,
    val minute: Int,
    val repeat: AlarmRepeat,
    val days: Int,
    val enabled: Boolean,
    val smart: Boolean,
    /** The band's repeat value as read; what we send back for [AlarmRepeat.OTHER]. */
    val rawRepeat: Int = repeat.wire,
)

/** Schedule service alarms, type 17, Command field 19. See the spec §3.3. */
public object Alarms {
    public const val MONDAY: Int = 1
    public const val SUNDAY: Int = 1 shl 6

    /** 17/0 */
    public fun listRequest(): ByteArray = command(SUB_LIST) {}

    /** 17/1: the band answers with the new id; re-read the list afterwards. */
    public fun create(alarm: BandAlarm): ByteArray = command(SUB_CREATE) { message(F_DETAILS, details(alarm)) }

    /** 17/2 */
    public fun edit(alarm: BandAlarm): ByteArray =
        command(SUB_EDIT) { message(F_INFO, info(requireNotNull(alarm.id) { "Editing needs the band's id" }, alarm)) }

    /** 17/5: switches an alarm on or off; carries the whole alarm. */
    public fun setEnabled(alarm: BandAlarm, enabled: Boolean): ByteArray =
        command(SUB_TOGGLE) { message(F_INFO, info(requireNotNull(alarm.id), alarm.copy(enabled = enabled))) }

    /** 17/4 */
    public fun delete(ids: List<Int>): ByteArray =
        command(SUB_DELETE) { message(F_DELETE, ProtoWriter().apply { ids.forEach { uint(1, it) } }) }

    internal fun parseList(schedule: ProtoMessage): Pair<List<BandAlarm>, Int> {
        val list = schedule.message(F_LIST) ?: return emptyList<BandAlarm>() to 0
        val alarms = list.messages(1).mapNotNull { info ->
            val d = info.message(2) ?: return@mapNotNull null
            val time = d.message(2)
            BandAlarm(
                id = info.int(1),
                hour = (time?.int(1) ?: 0).coerceIn(0, 23),
                minute = (time?.int(2) ?: 0).coerceIn(0, 59),
                repeat = AlarmRepeat.of(d.int(3)),
                rawRepeat = d.int(3) ?: 0,
                days = d.int(4) ?: 0,
                enabled = d.bool(5) ?: false,
                smart = d.int(7) == 1,
            )
        }
        return alarms to (list.int(2) ?: 0)
    }

    private fun info(id: Int, alarm: BandAlarm) = ProtoWriter().uint(1, id).message(2, details(alarm))

    private fun details(a: BandAlarm): ProtoWriter {
        val w = ProtoWriter()
            .message(2, ProtoWriter().uint(1, a.hour).uint(2, a.minute))
            .uint(3, if (a.repeat == AlarmRepeat.OTHER) a.rawRepeat else a.repeat.wire)
        if (a.repeat == AlarmRepeat.CUSTOM || (a.repeat == AlarmRepeat.OTHER && a.days != 0)) w.uint(4, a.days)
        return w.bool(5, a.enabled).uint(7, if (a.smart) 1 else 2)
    }

    private inline fun command(subtype: Int, body: ProtoWriter.() -> Unit): ByteArray =
        ProtoWriter().uint(1, TYPE).uint(2, subtype).message(F_COMMAND, ProtoWriter().apply(body)).toByteArray()

    internal const val TYPE = 17
    internal const val F_COMMAND = 19
    internal const val SUB_LIST = 0
    internal const val SUB_CREATE = 1
    internal const val SUB_EDIT = 2
    internal const val SUB_DELETE = 4
    internal const val SUB_TOGGLE = 5
    private const val F_LIST = 1
    private const val F_DETAILS = 2
    private const val F_INFO = 3
    private const val F_DELETE = 5
}
