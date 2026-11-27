package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoPatch
import club.touchtech.openmemeband.protocol.wire.ProtoWriter

/**
 * The band's emergency SOS setup as it last reported it (docs/protocol/spec-sos-todo-cycle.md §1).
 * [fallDetection] and [textWithLocation] are 0 when the band doesn't offer them, 1 on, 2 off; we
 * show them but never change them. [raw] is the band's message, kept so a write changes only the
 * switch and the contacts.
 */
public class EmergencySetup internal constructor(
    public val sosOn: Boolean,
    public val contacts: List<BandContact>,
    public val fallDetection: Int,
    public val textWithLocation: Int,
    public val callEmergencyServices: Boolean,
    internal val raw: ByteArray,
) {
    override fun equals(other: Any?): Boolean = other is EmergencySetup && other.raw.contentEquals(raw)
    override fun hashCode(): Int = raw.contentHashCode()

    // Counts only: the contacts are private.
    override fun toString(): String = "EmergencySetup(on=$sosOn, contacts=${contacts.size}, fall=$fallDetection, sms=$textWithLocation)"
}

/**
 * Emergency SOS, Phonebook type 21 (spec-sos-todo-cycle.md §1). 21/0 reads the setup, 21/1 writes
 * it. The band calls the contacts itself when the button is pressed three times; it may also ask the
 * phone (21/10) to text them its location, which we don't do.
 */
public object EmergencySos {
    /** Up to 3 emergency contacts. */
    public const val MAX_CONTACTS: Int = 3

    /** 21/0 */
    public fun request(): ByteArray = ProtoWriter().uint(1, Phonebook.TYPE).uint(2, SUB_GET).toByteArray()

    /**
     * 21/1: the setup the band reported with only the switch and contacts replaced. Everything else
     * (fall detection, texting, calling emergency services, fields we don't know) goes back as it came.
     */
    public fun write(current: EmergencySetup, sosOn: Boolean, contacts: List<BandContact>): ByteArray {
        val body = ProtoPatch(current.raw).bool(F_ON, sosOn).remove(F_FIRST).remove(F_MORE)
        val list = contacts.take(MAX_CONTACTS)
        list.firstOrNull()?.let { body.bytes(F_FIRST, contact(it)) }
        list.drop(1).forEach { body.add(F_MORE, contact(it)) }
        return ProtoWriter().uint(1, Phonebook.TYPE).uint(2, SUB_SET)
            .message(Phonebook.F_COMMAND, ProtoWriter().bytes(F_SETUP, body.toByteArray())).toByteArray()
    }

    /** Keeps what a phone dials: digits, a leading +, * and #. */
    public fun cleanNumber(number: String): String {
        val trimmed = number.trim()
        val digits = trimmed.filter { it.isDigit() || it == '*' || it == '#' }
        return if (trimmed.startsWith("+")) "+$digits" else digits
    }

    private fun contact(c: BandContact) = ProtoWriter().string(1, c.name).string(2, c.number).toByteArray()

    internal fun parse(phonebook: ProtoMessage?): EmergencySetup? {
        val raw = phonebook?.bytes(F_SETUP) ?: return null
        val m = ProtoMessage.parse(raw)
        val contacts = (listOfNotNull(m.message(F_FIRST)) + m.messages(F_MORE)).mapNotNull { c ->
            val number = c.string(2).orEmpty()
            if (number.isBlank()) null else BandContact(c.string(1).orEmpty(), number)
        }
        return EmergencySetup(
            sosOn = m.bool(F_ON) ?: false,
            contacts = contacts,
            fallDetection = m.int(F_FALL) ?: 0,
            textWithLocation = m.int(F_SMS) ?: 0,
            callEmergencyServices = m.bool(F_CALL_SERVICES) ?: false,
            raw = raw,
        )
    }

    internal const val SUB_GET = 0
    internal const val SUB_SET = 1
    internal const val SUB_MIUI_SOS = 8
    internal const val SUB_HELP = 10
    internal const val SUB_HELP_ENDED = 11
    private const val F_SETUP = 1
    internal const val F_HELP = 7
    private const val F_ON = 1
    private const val F_FIRST = 2
    private const val F_MORE = 4
    private const val F_FALL = 5
    private const val F_CALL_SERVICES = 6
    private const val F_SMS = 7
}
