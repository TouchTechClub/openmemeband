package club.touchtech.openmemeband.protocol.messages

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import java.time.ZonedDateTime

/**
 * The band's protobuf `Command` envelope and the few messages inside it we use so far.
 * Field numbers are the wire format; names are ours. See docs/protocol/transport.md.
 */
internal object Wire {
    // Command
    const val TYPE = 1
    const val SUBTYPE = 2
    const val ACCOUNT = 3
    const val SYSTEM = 4
    const val STATUS = 100

    // Account (Command.ACCOUNT)
    const val ACCOUNT_STATUS = 8
    const val APP_VERIFY = 30
    const val DEVICE_VERIFY = 31
    const val APP_CONFIRM = 32
    const val DEVICE_CONFIRM = 33

    // System (Command.SYSTEM)
    const val SYSTEM_POWER = 2
    const val SYSTEM_DEVICE_INFO = 3
    const val SYSTEM_CLOCK = 4
    const val SYSTEM_DEVICE_STATE = 49
}

/** Command type/subtype pairs. */
internal object Cmd {
    const val TYPE_AUTH = 1
    const val AUTH_NONCE = 26
    const val AUTH_CONFIRM = 27

    const val TYPE_SYSTEM = 2
    const val SYSTEM_BATTERY = 1
    const val SYSTEM_DEVICE_INFO = 2
    const val SYSTEM_CLOCK = 3

    /** Sent by the band on its own, e.g. when it goes on or off the charger. */
    const val SYSTEM_DEVICE_STATE = 79
}

/** Identifies the phone to the band during auth (the band shows it in its "connected phone" info). */
public data class PhoneInfo(val apiLevel: Int, val model: String, val region: String)

public data class DeviceInfo(val model: String, val firmware: String, val serialNumber: String)

/**
 * The band's answer to a battery request. [lastChargeAt] is when it says it was last charged, in
 * seconds since 1970; null when it doesn't say or hasn't been charged since it was paired.
 */
public data class BatteryStatus(val levelPercent: Int, val charging: Boolean?, val lastChargeAt: Long? = null)

internal object Messages {

    fun appVerify(phoneNonce: ByteArray): ByteArray = command(Cmd.TYPE_AUTH, Cmd.AUTH_NONCE) {
        message(Wire.ACCOUNT, ProtoWriter().message(Wire.APP_VERIFY, ProtoWriter().bytes(1, phoneNonce)))
    }

    fun appConfirm(confirmation: ByteArray, encryptedPhoneInfo: ByteArray): ByteArray =
        command(Cmd.TYPE_AUTH, Cmd.AUTH_CONFIRM) {
            message(
                Wire.ACCOUNT,
                ProtoWriter().message(
                    Wire.APP_CONFIRM,
                    ProtoWriter().bytes(1, confirmation).bytes(2, encryptedPhoneInfo),
                ),
            )
        }

    /** `CompanionDevice`: device type, API level (float), model, app capability bits, region. */
    fun phoneInfo(phone: PhoneInfo): ByteArray = ProtoWriter()
        .uint(1, 0) // device type: phone. Must be present even though it is zero.
        .float(2, phone.apiLevel.toFloat())
        .string(3, phone.model)
        .uint(4, APP_CAPABILITY)
        .string(5, phone.region)
        .toByteArray()

    /**
     * `System.clock`: local date, local time, and the zone as offsets in 15-minute blocks plus its
     * IANA name. The band shows local time from this; it does not apply the offset itself.
     */
    fun setClock(now: ZonedDateTime, is24Hour: Boolean): ByteArray {
        val zone = now.zone
        val instant = now.toInstant()
        val total = zone.rules.getOffset(instant).totalSeconds
        val dst = zone.rules.getDaylightSavings(instant).seconds.toInt()
        val clock = ProtoWriter()
            .message(1, ProtoWriter().uint(1, now.year).uint(2, now.monthValue).uint(3, now.dayOfMonth))
            .message(
                2,
                ProtoWriter().uint(1, now.hour).uint(2, now.minute).uint(3, now.second).uint(4, now.nano / 1_000_000),
            )
            .message(3, ProtoWriter().sint(1, (total - dst) / QUARTER_HOUR).sint(2, dst / QUARTER_HOUR).string(3, zone.id))
            .bool(4, !is24Hour)
        return command(Cmd.TYPE_SYSTEM, Cmd.SYSTEM_CLOCK) { message(Wire.SYSTEM, ProtoWriter().message(Wire.SYSTEM_CLOCK, clock)) }
    }

    fun request(type: Int, subtype: Int): ByteArray = command(type, subtype) {}

    private inline fun command(type: Int, subtype: Int, body: ProtoWriter.() -> Unit): ByteArray =
        ProtoWriter().uint(Wire.TYPE, type).uint(Wire.SUBTYPE, subtype).apply(body).toByteArray()

    /** Capability bits the phone app reports; the band may gate features on them. */
    private const val APP_CAPABILITY = 224
    private const val QUARTER_HOUR = 15 * 60
}

/** A decoded `Command` from the band. */
internal class Command(private val msg: ProtoMessage) {
    val type: Int = msg.int(Wire.TYPE) ?: -1
    val subtype: Int = msg.int(Wire.SUBTYPE) ?: -1
    val status: Int? = msg.int(Wire.STATUS)
    val account: ProtoMessage? = msg.message(Wire.ACCOUNT)
    val system: ProtoMessage? = msg.message(Wire.SYSTEM)

    fun deviceInfo(): DeviceInfo? = system?.message(Wire.SYSTEM_DEVICE_INFO)?.let {
        DeviceInfo(
            model = it.string(4).orEmpty(),
            firmware = it.string(2).orEmpty(),
            serialNumber = it.string(1).orEmpty(),
        )
    }

    fun battery(): BatteryStatus? = system?.message(Wire.SYSTEM_POWER)?.message(1)?.let {
        BatteryStatus(
            levelPercent = it.int(1) ?: return null,
            charging = isCharging(it.int(2)),
            // Field 3 is {1: which charge (1 none since pairing, 2 the last, 3 the last full one), 2: when}.
            lastChargeAt = it.message(3)?.takeIf { last -> last.int(1) == 2 || last.int(1) == 3 }?.uint(2)?.takeIf { at -> at > 0 },
        )
    }

    /** Whether the band says it's on the charger, from the state it sends on its own; null when this one doesn't say. */
    fun charging(): Boolean? = isCharging(system?.message(Wire.SYSTEM_DEVICE_STATE)?.int(1))

    private fun isCharging(state: Int?): Boolean? = when (state) {
        1 -> true
        2, 3 -> false
        else -> null
    }

    companion object {
        fun parse(bytes: ByteArray): Command = Command(ProtoMessage.parse(bytes))
    }
}
