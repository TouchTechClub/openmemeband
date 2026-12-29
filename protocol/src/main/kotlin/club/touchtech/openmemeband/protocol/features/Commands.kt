package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoWriter

/** `Command{1: type, 2: subtype, field: body}`. The body is always present, even when empty. */
internal inline fun command(type: Int, subtype: Int, field: Int, body: ProtoWriter.() -> Unit): ByteArray =
    ProtoWriter().uint(1, type).uint(2, subtype).message(field, ProtoWriter().apply(body)).toByteArray()

/** A Schedule command: alarms, world clocks and tasks. */
internal inline fun schedule(subtype: Int, body: ProtoWriter.() -> Unit): ByteArray = command(Alarms.TYPE, subtype, Alarms.F_COMMAND, body)
