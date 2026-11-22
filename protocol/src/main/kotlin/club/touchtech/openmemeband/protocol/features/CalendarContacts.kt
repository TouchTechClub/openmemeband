package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoWriter

/** One upcoming calendar event as the band shows it. Times are Unix seconds. */
public data class CalendarEntry(
    val title: String,
    val start: Long,
    val end: Long,
    val allDay: Boolean,
    /** Minutes before [start] that the band reminds; 0 for no reminder. */
    val notifyMinutesBefore: Int,
    val location: String = "",
    val description: String = "",
)

/**
 * Calendar sync, type 12, Command field 14 (docs/protocol/spec-calendar-contacts.md §1). The phone sends
 * the whole list of upcoming events each time; the band keeps no ids and replaces what it had.
 */
public object CalendarSync {
    /** The most events we send at once; the band's real limit is unknown. */
    public const val MAX_EVENTS: Int = 50

    /** 12/1 with the events, oldest first. */
    public fun set(events: List<CalendarEntry>): ByteArray = command {
        events.sortedBy { it.start }.take(MAX_EVENTS).forEach { e ->
            message(
                1,
                ProtoWriter()
                    .string(1, e.title.take(TEXT_MAX))
                    .string(2, e.description.take(TEXT_MAX))
                    .string(3, e.location.take(TEXT_MAX))
                    .uint(4, e.start)
                    .uint(5, e.end)
                    .bool(6, e.allDay)
                    .uint(7, e.notifyMinutesBefore.coerceAtLeast(0)),
            )
        }
    }

    /** 12/1 marking calendar sync as off, so the band clears its list. */
    public fun disable(): ByteArray = command { bool(2, true) }

    private inline fun command(list: ProtoWriter.() -> Unit): ByteArray =
        ProtoWriter().uint(1, TYPE).uint(2, SUB_SET).message(F_COMMAND, ProtoWriter().message(F_SYNC, ProtoWriter().apply(list))).toByteArray()

    private const val TEXT_MAX = 128
    internal const val TYPE = 12
    internal const val SUB_SET = 1
    private const val F_COMMAND = 14
    private const val F_SYNC = 2
}

public data class BandContact(val name: String, val number: String)

/**
 * Phonebook, type 21, Command field 23 (spec-calendar-contacts.md §2): the favourite contacts list, and
 * the band asking for the name behind a number.
 */
public object Phonebook {
    /** Up to 10 favourite contacts. */
    public const val MAX_FAVOURITES: Int = 10

    /** 21/7: replaces the favourites on the band. */
    public fun setFavourites(contacts: List<BandContact>): ByteArray = command(SUB_SET_LIST) {
        message(F_LIST, ProtoWriter().apply { contacts.take(MAX_FAVOURITES).forEach { message(1, contact(it)) } })
    }

    /** 21/3: the answer to the band's 21/2 lookup. An empty name means "not in contacts". */
    public fun lookupReply(contact: BandContact): ByteArray = command(SUB_LOOKUP_REPLY) { message(F_CONTACT, contact(contact)) }

    private fun contact(c: BandContact) = ProtoWriter().string(1, c.name).string(2, c.number)

    private inline fun command(subtype: Int, body: ProtoWriter.() -> Unit): ByteArray =
        ProtoWriter().uint(1, TYPE).uint(2, subtype).message(F_COMMAND, ProtoWriter().apply(body)).toByteArray()

    internal const val TYPE = 21
    internal const val SUB_LOOKUP = 2
    internal const val SUB_LOOKUP_REPLY = 3
    internal const val SUB_SET_LIST = 7
    internal const val F_COMMAND = 23
    internal const val F_NUMBER = 2
    private const val F_CONTACT = 3
    private const val F_LIST = 4
}
