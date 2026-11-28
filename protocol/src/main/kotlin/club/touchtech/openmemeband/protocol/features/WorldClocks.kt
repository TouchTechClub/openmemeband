package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter

/**
 * World clocks, Schedule type 17 (docs/protocol/spec-worldclock-reminders.md §2). Only Xiaomi city
 * codes ("C173") go on the wire; the band knows their zones. 17/11 *adds* codes, 17/13 removes them.
 */
public object WorldClocks {
    /** Our limit; the band answers status [STATUS_FULL] when it's full. */
    public const val MAX: Int = 20
    public const val STATUS_OK: Int = 0
    public const val STATUS_FULL: Int = 2

    /** 17/10 */
    public fun listRequest(): ByteArray = schedule(SUB_LIST) {}

    /** 17/11 with only the codes being added. */
    public fun add(codes: List<String>): ByteArray = schedule(SUB_ADD) { message(F_CLOCKS, codes(codes)) }

    /** 17/13 */
    public fun remove(codes: List<String>): ByteArray = schedule(SUB_REMOVE) { message(F_CLOCKS, codes(codes)) }

    private fun codes(codes: List<String>) = ProtoWriter().apply { codes.forEach { string(1, it) } }

    internal fun parseList(schedule: ProtoMessage?): List<String> = schedule?.message(F_CLOCKS)?.strings(1).orEmpty()

    internal const val SUB_LIST = 10
    internal const val SUB_ADD = 11
    internal const val SUB_REMOVE = 13
    internal const val F_CLOCKS = 11
    internal const val F_STATUS = 13
}

private inline fun schedule(subtype: Int, body: ProtoWriter.() -> Unit): ByteArray =
    ProtoWriter().uint(1, Alarms.TYPE).uint(2, subtype).message(Alarms.F_COMMAND, ProtoWriter().apply(body)).toByteArray()
