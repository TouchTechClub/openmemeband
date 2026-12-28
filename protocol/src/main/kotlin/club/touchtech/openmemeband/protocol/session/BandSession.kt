package club.touchtech.openmemeband.protocol.session

import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.activity.ActivityFileAssembler
import club.touchtech.openmemeband.protocol.auth.AuthKey
import club.touchtech.openmemeband.protocol.auth.SessionKeys
import club.touchtech.openmemeband.protocol.messages.BatteryStatus
import club.touchtech.openmemeband.protocol.messages.Cmd
import club.touchtech.openmemeband.protocol.messages.Command
import club.touchtech.openmemeband.protocol.messages.DeviceInfo
import club.touchtech.openmemeband.protocol.messages.Messages
import club.touchtech.openmemeband.protocol.messages.PhoneInfo
import club.touchtech.openmemeband.protocol.messages.Wire
import club.touchtech.openmemeband.protocol.transport.DataPayload
import club.touchtech.openmemeband.protocol.transport.FrameException
import club.touchtech.openmemeband.protocol.transport.FrameType
import club.touchtech.openmemeband.protocol.transport.SppV1
import club.touchtech.openmemeband.protocol.transport.SppV2Frame
import club.touchtech.openmemeband.protocol.transport.SppV2Reader
import java.security.SecureRandom
import java.time.ZonedDateTime

public enum class Stage {
    IDLE,

    /** Sent the v1 version query, waiting for the band's transport version. */
    VERSION,

    /** Sent the v2 session config, waiting for the band to accept it. */
    SESSION,

    /** Sent our nonce, waiting for the band's nonce and proof. */
    AUTH_NONCE,

    /** Sent our proof, waiting for the band to accept it. */
    AUTH_CONFIRM,

    /** Logged in; commands are encrypted. */
    READY,
    FAILED,
}

public sealed interface Failure {
    /** The band answered the version query with a transport we don't speak (v1 bands). */
    public data class UnsupportedTransport(val version: Int?) : Failure

    /** The band says it isn't bound to any account; it needs pairing with Mi Fitness first. */
    public data object NotBound : Failure

    /** The band's proof didn't match: the auth key is wrong for this band. */
    public data object WrongKey : Failure

    /** The band refused the login for another reason. */
    public data class Rejected(val status: Int?) : Failure

    /** The band sent something we couldn't make sense of. */
    public data class Protocol(val message: String) : Failure
}

public sealed interface BandEvent {
    public data class StageChanged(val stage: Stage) : BandEvent
    public data class Failed(val failure: Failure) : BandEvent
    public data class Battery(val status: BatteryStatus) : BandEvent
    public data class Info(val info: DeviceInfo) : BandEvent

    /** The band said, without being asked, that it went on or off the charger. */
    public data class Charging(val charging: Boolean) : BandEvent

    /**
     * The capability words from the band's login confirmation (account field 33): [device] is
     * field 2, [v2] field 3 and [v3] field 4 (a uint64, so it can come out negative as a Long).
     * Sent just before [Stage.READY]. Each is null when the band left it out. See [BandCapabilities].
     */
    public data class Capabilities(val device: Long?, val v2: Long?, val v3: Long?) : BandEvent

    /** A whole activity file arrived on channel 5 and its CRC checks out. */
    public class ActivityFileReceived(public val file: ActivityFile) : BandEvent {
        override fun toString(): String = "ActivityFile(${file.id}, ${file.raw.size} bytes)"
    }

    /** A chunk of an activity file arrived (for transfer timeouts and progress). */
    public data class ActivityChunk(val index: Int, val total: Int) : BandEvent

    /** An activity file was dropped: bad CRC, broken chunk order or too short. */
    public data class ActivityFileError(val reason: String) : BandEvent

    /** A command we don't handle yet. [command] is the whole decrypted `Command` protobuf. */
    public class Unhandled(public val type: Int, public val subtype: Int, public val command: ByteArray) : BandEvent {
        override fun toString(): String = "Unhandled($type/$subtype, ${command.size} bytes)"
    }
}

/**
 * One connection to a band: drives the transport handshake and per-connection login, then
 * sends requests and decodes replies. Transport-agnostic: the caller moves bytes between this
 * and the Bluetooth socket via [send] and [onBytes], and receives [BandEvent]s.
 *
 * Calls are serialised internally, so the socket reader and the UI can both call in.
 */
public class BandSession(
    private val authKey: AuthKey,
    private val phone: PhoneInfo,
    private val send: (ByteArray) -> Unit,
    private val onEvent: (BandEvent) -> Unit,
    private val randomBytes: (Int) -> ByteArray = { ByteArray(it).also(SecureRandom()::nextBytes) },
) {
    public var stage: Stage = Stage.IDLE
        private set

    private var v1Buffer = ByteArray(0)
    private val v2Reader = SppV2Reader()
    private var keys: SessionKeys? = null
    private var phoneNonce = ByteArray(0)

    private var nextSequence = 0
    private val unacked = ArrayDeque<Pair<Int, ByteArray>>()
    private var lastReceivedSequence = -1
    private val activityFiles = ActivityFileAssembler()

    @Synchronized
    public fun start() {
        check(stage == Stage.IDLE) { "Session already started" }
        moveTo(Stage.VERSION)
        send(SppV1.versionRequest())
    }

    @Synchronized
    public fun onBytes(bytes: ByteArray) {
        if (stage == Stage.FAILED || stage == Stage.IDLE) return
        try {
            if (stage == Stage.VERSION) {
                onVersionBytes(bytes)
            } else {
                v2Reader.feed(bytes).forEach(::onFrame)
            }
        } catch (e: Exception) {
            fail(Failure.Protocol(e.message ?: e.javaClass.simpleName))
        }
    }

    @Synchronized
    public fun requestBattery(): Unit = sendCommand(Messages.request(Cmd.TYPE_SYSTEM, Cmd.SYSTEM_BATTERY))

    /** Sends a bare `Command{type, subtype}`. For exploring commands we don't model yet. */
    @Synchronized
    public fun request(type: Int, subtype: Int): Unit = sendCommand(Messages.request(type, subtype))

    @Synchronized
    public fun requestDeviceInfo(): Unit = sendCommand(Messages.request(Cmd.TYPE_SYSTEM, Cmd.SYSTEM_DEVICE_INFO))

    /**
     * Sends an already encoded `Command` protobuf (built by the feature message builders), encrypted.
     * Throws [IllegalStateException] before login.
     */
    @Synchronized
    public fun sendEncoded(command: ByteArray): Unit = sendCommand(command)

    /**
     * Sends one part of a file upload on the bulk-data channel, unencrypted, after the band has
     * accepted the upload over the command channel. See the features' `DataUpload`.
     */
    @Synchronized
    public fun sendBulk(part: ByteArray) {
        check(stage == Stage.READY) { "Not logged in (stage $stage)" }
        sendData(part, encrypt = false, channel = DataPayload.CHANNEL_DATA)
    }

    /** DATA frames sent and not yet acknowledged, for pacing long uploads. */
    @Synchronized
    public fun inFlight(): Int = unacked.size

    /** Sets the band's clock, date and time zone. */
    @Synchronized
    public fun setClock(now: ZonedDateTime, is24Hour: Boolean): Unit = sendCommand(Messages.setClock(now, is24Hour))

    /** Resends anything the band hasn't acknowledged. Call when the link has gone quiet. */
    @Synchronized
    public fun resendUnacked() {
        unacked.forEach { send(it.second) }
    }

    // --- transport ---

    private fun onVersionBytes(bytes: ByteArray) {
        v1Buffer += bytes
        val read = SppV1.read(v1Buffer) ?: return
        val rest = v1Buffer.copyOfRange(read.consumed, v1Buffer.size)
        v1Buffer = ByteArray(0)
        if (read.channel != SppV1.CHANNEL_VERSION) throw FrameException("Expected version reply, got channel ${read.channel}")
        val version = read.payload.firstOrNull()?.toInt()?.and(0xFF)
        if (version == null || version < 2) return fail(Failure.UnsupportedTransport(version))
        moveTo(Stage.SESSION)
        send(SppV2Frame.startSession().encode())
        if (rest.isNotEmpty()) v2Reader.feed(rest).forEach(::onFrame)
    }

    private fun onFrame(frame: SppV2Frame) {
        when (frame.type) {
            FrameType.SESSION_CONFIG -> onSessionConfig(frame)
            FrameType.ACK -> release(frame.sequence)
            FrameType.NACK -> {
                // The band wants everything from `sequence` again.
                release((frame.sequence - 1) and 0xFF)
                resendUnacked()
            }
            FrameType.DATA -> {
                val duplicate = frame.sequence == lastReceivedSequence
                lastReceivedSequence = frame.sequence
                if (!duplicate) onData(DataPayload.decode(frame.payload))
                if (stage != Stage.FAILED) send(SppV2Frame.ack(frame.sequence).encode())
            }
        }
    }

    private fun onSessionConfig(frame: SppV2Frame) {
        if (stage != Stage.SESSION) return
        val opcode = frame.payload.firstOrNull()?.toInt()
        if (opcode != SppV2Frame.SESSION_START_RESPONSE) {
            return fail(Failure.Protocol("Unexpected session config opcode $opcode"))
        }
        phoneNonce = randomBytes(SessionKeys.NONCE_SIZE)
        moveTo(Stage.AUTH_NONCE)
        sendData(Messages.appVerify(phoneNonce), encrypt = false)
    }

    private fun onData(data: DataPayload) {
        if (data.channel != DataPayload.CHANNEL_COMMAND && data.channel != DataPayload.CHANNEL_ACTIVITY) return
        val body = if (data.encrypted) {
            (keys ?: throw FrameException("Encrypted data before login")).decryptStream(data.body)
        } else {
            data.body
        }
        if (data.channel == DataPayload.CHANNEL_ACTIVITY) return onActivityChunk(body)
        onCommand(Command.parse(body), body)
    }

    private fun onActivityChunk(body: ByteArray) {
        when (val result = activityFiles.feed(body)) {
            is ActivityFileAssembler.Result.Progress -> onEvent(BandEvent.ActivityChunk(result.index, result.total))
            is ActivityFileAssembler.Result.Complete -> onEvent(BandEvent.ActivityFileReceived(result.file))
            is ActivityFileAssembler.Result.Error -> onEvent(BandEvent.ActivityFileError(result.reason))
        }
    }

    private fun release(sequence: Int) {
        if (unacked.none { it.first == sequence }) return
        while (unacked.isNotEmpty()) {
            if (unacked.removeFirst().first == sequence) break
        }
    }

    private fun sendData(command: ByteArray, encrypt: Boolean, channel: Int = DataPayload.CHANNEL_COMMAND) {
        val body = if (encrypt) keys!!.encryptStream(command) else command
        val payload = DataPayload(channel, encrypt, body).encode()
        val sequence = nextSequence
        nextSequence = (nextSequence + 1) and 0xFF
        val frame = SppV2Frame(FrameType.DATA, sequence, payload).encode()
        unacked.addLast(sequence to frame)
        while (unacked.size > MAX_UNACKED) unacked.removeFirst()
        send(frame)
    }

    private fun sendCommand(command: ByteArray) {
        check(stage == Stage.READY) { "Not logged in (stage $stage)" }
        sendData(command, encrypt = true)
    }

    // --- commands ---

    private fun onCommand(cmd: Command, raw: ByteArray) {
        when {
            cmd.type == Cmd.TYPE_AUTH && cmd.subtype == Cmd.AUTH_NONCE -> onBandNonce(cmd)
            cmd.type == Cmd.TYPE_AUTH && cmd.subtype == Cmd.AUTH_CONFIRM -> onBandConfirm(cmd)
            cmd.type == Cmd.TYPE_SYSTEM && cmd.subtype == Cmd.SYSTEM_BATTERY ->
                cmd.battery()?.let { onEvent(BandEvent.Battery(it)) } ?: onEvent(BandEvent.Unhandled(cmd.type, cmd.subtype, raw))
            cmd.type == Cmd.TYPE_SYSTEM && cmd.subtype == Cmd.SYSTEM_DEVICE_INFO ->
                cmd.deviceInfo()?.let { onEvent(BandEvent.Info(it)) } ?: onEvent(BandEvent.Unhandled(cmd.type, cmd.subtype, raw))
            cmd.type == Cmd.TYPE_SYSTEM && cmd.subtype == Cmd.SYSTEM_DEVICE_STATE ->
                cmd.charging()?.let { onEvent(BandEvent.Charging(it)) } ?: onEvent(BandEvent.Unhandled(cmd.type, cmd.subtype, raw))
            else -> onEvent(BandEvent.Unhandled(cmd.type, cmd.subtype, raw))
        }
    }

    private fun onBandNonce(cmd: Command) {
        if (stage != Stage.AUTH_NONCE) return
        val verify = cmd.account?.message(Wire.DEVICE_VERIFY)
        val bandNonce = verify?.bytes(1)
        val bandHmac = verify?.bytes(2)
        if (bandNonce == null || bandHmac == null) {
            val status = cmd.account?.int(Wire.ACCOUNT_STATUS) ?: cmd.status
            return fail(if (status == STATUS_NOT_BOUND) Failure.NotBound else Failure.Rejected(status))
        }
        if (bandNonce.size != SessionKeys.NONCE_SIZE) return fail(Failure.Protocol("Band nonce is ${bandNonce.size} bytes"))
        val derived = SessionKeys.derive(authKey, phoneNonce, bandNonce)
        if (!derived.verifyBand(bandHmac)) return fail(Failure.WrongKey)
        keys = derived
        moveTo(Stage.AUTH_CONFIRM)
        val encryptedPhone = derived.encrypt(Messages.phoneInfo(phone), counter = 0)
        sendData(Messages.appConfirm(derived.appConfirmation(), encryptedPhone), encrypt = false)
    }

    private fun onBandConfirm(cmd: Command) {
        if (stage != Stage.AUTH_CONFIRM) return
        val account = cmd.account
        val confirm = account?.message(Wire.DEVICE_CONFIRM)
        if (confirm?.bool(1) == false) return fail(Failure.Rejected(account.int(Wire.ACCOUNT_STATUS) ?: cmd.status))
        onEvent(BandEvent.Capabilities(confirm?.uint(2), confirm?.uint(3), confirm?.uint(4)))
        moveTo(Stage.READY)
    }

    private fun moveTo(next: Stage) {
        stage = next
        onEvent(BandEvent.StageChanged(next))
    }

    private fun fail(failure: Failure) {
        if (stage == Stage.FAILED) return
        stage = Stage.FAILED
        onEvent(BandEvent.Failed(failure))
        onEvent(BandEvent.StageChanged(Stage.FAILED))
    }

    private companion object {
        const val MAX_UNACKED = 128
        const val STATUS_NOT_BOUND = 4
    }
}
