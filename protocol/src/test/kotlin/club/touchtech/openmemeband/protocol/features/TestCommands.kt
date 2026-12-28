package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoWriter

/** A command as the band sends it: [body] in [field] when there is one, and [status] when it reports one. */
internal fun fromBand(type: Int, subtype: Int, field: Int, body: ProtoWriter?, status: Int? = null): ByteArray =
    ProtoWriter().uint(1, type).uint(2, subtype).apply {
        if (body != null) message(field, body)
        if (status != null) uint(100, status)
    }.toByteArray()
