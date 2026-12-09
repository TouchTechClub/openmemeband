package club.touchtech.openmemeband.protocol.session

import club.touchtech.openmemeband.protocol.auth.AuthKey
import club.touchtech.openmemeband.protocol.auth.LocalBindKeys
import club.touchtech.openmemeband.protocol.messages.Cmd
import club.touchtech.openmemeband.protocol.messages.Command
import club.touchtech.openmemeband.protocol.messages.Messages
import club.touchtech.openmemeband.protocol.messages.PhoneInfo
import club.touchtech.openmemeband.protocol.messages.Wire
import club.touchtech.openmemeband.protocol.transport.DataPayload
import club.touchtech.openmemeband.protocol.transport.FrameException
import club.touchtech.openmemeband.protocol.transport.FrameType
import club.touchtech.openmemeband.protocol.transport.SppV1
import club.touchtech.openmemeband.protocol.transport.SppV2Frame
import club.touchtech.openmemeband.protocol.transport.SppV2Reader
import club.touchtech.openmemeband.protocol.wire.ProtoDump
import java.security.SecureRandom

public enum class BindStage {
    IDLE,

    /** Sent the v1 version query. */
    VERSION,

    /** Sent the v2 session config. */
    SESSION,

    /** Asked the band how it wants to bind (`1/17`). */
    BIND_INFO,

    /** Sent our public key (`1/18`); with button mode the band is waiting for a tap. */
    VERIFY,

    /** The band's signature didn't verify without a code: waiting for the user to type the band's code. */
    NEED_CODE,

    /** Sent our proof (`1/19`). */
    CONFIRM,

    /** Sent the sealed bind result (`1/25`). */
    RESULT,

    /** Bound; the auth key is in [BindEvent.Bound]. */
    DONE,
    FAILED,
}

/** What the band said it wants in its `1/17` reply. Logged in full: this is what we're here to learn. */
public data class BindInfo(
    val verifyMode: Int?,
    val oobMode: Int?,
    val serial: String?,
    val mac: String?,
    val model: String?,
    val did: String?,
    val extra: ByteArray?,
) {
    /** The band offered the offline bind: verify mode 2 with a button (3) or code (2) check. */
    val isLocal: Boolean get() = verifyMode == 2 && (oobMode == OOB_CODE || oobMode == OOB_BUTTON)

    override fun equals(other: Any?): Boolean = other is BindInfo && toString() == other.toString()
    override fun hashCode(): Int = toString().hashCode()
    override fun toString(): String =
        "BindInfo(verifyMode=$verifyMode, oobMode=$oobMode, model=$model, mac=$mac, serial=$serial, did=$did, extra=${extra?.size} bytes)"

    public companion object {
        public const val OOB_CODE: Int = 2
        public const val OOB_BUTTON: Int = 3
    }
}

public sealed interface BindFailure {
    public data class UnsupportedTransport(val version: Int?) : BindFailure

    /** The band is already bound to someone. It needs a factory reset first. */
    public data object AlreadyBound : BindFailure

    /** The band wants a bind we can't do offline (e.g. verify mode 1, which needs Xiaomi's servers). */
    public data class UnsupportedMode(val info: BindInfo) : BindFailure

    /** The band's signature didn't verify: wrong code, or a different algorithm than we expect. */
    public data object BadSignature : BindFailure

    /** Someone said no on the band. */
    public data object CancelledOnBand : BindFailure

    /** A step came back with an error code. */
    public data class StepError(val step: BindStage, val code: Int?) : BindFailure

    public data class Protocol(val message: String) : BindFailure
}

public sealed interface BindEvent {
    public data class StageChanged(val stage: BindStage) : BindEvent
    public data class Info(val info: BindInfo) : BindEvent

    /** Button mode: the band should now be asking the user to confirm. */
    public data object ConfirmOnBand : BindEvent

    /** The code typed in [BindSession.submitCode] didn't match; ask again. */
    public data object WrongCode : BindEvent

    /** Bind finished. Save [key] and log in with it as usual. */
    public class Bound(public val key: AuthKey, public val info: BindInfo) : BindEvent {
        override fun toString(): String = "Bound($key, $info)"
    }

    public data class Failed(val failure: BindFailure) : BindEvent

    /** A human-readable trace line (no secrets) for the shared log. */
    public data class Trace(val line: String) : BindEvent
}

/**
 * Binds a factory-reset band with no account and no server: the local ECDH bind of
 * docs/protocol/pairing-and-auth.md §2b. Same transport handshake as [BandSession], then the bind
 * steps `1/17 → 1/18 → 1/19 → 1/25` in plaintext. Transport-agnostic like [BandSession].
 *
 * [userId] is stored on the band as its owner id; any stable string works since no server checks it.
 */
public class BindSession(
    private val userId: String,
    private val phone: PhoneInfo,
    private val send: (ByteArray) -> Unit,
    private val onEvent: (BindEvent) -> Unit,
    private val randomBytes: (Int) -> ByteArray = { ByteArray(it).also(SecureRandom()::nextBytes) },
    private val newKeys: () -> LocalBindKeys = LocalBindKeys::generate,
    private val checkDynamicCode: Boolean = false,
) {
    public var stage: BindStage = BindStage.IDLE
        private set

    private var v1Buffer = ByteArray(0)
    private val v2Reader = SppV2Reader()
    private var nextSequence = 0
    private val unacked = ArrayDeque<Pair<Int, ByteArray>>()
    private var lastReceivedSequence = -1

    private var info: BindInfo? = null
    private var keys: LocalBindKeys? = null
    private var deviceRandom = ByteArray(0)
    private var deviceSign = ByteArray(0)
    private var authKey: AuthKey? = null

    @Synchronized
    public fun start() {
        check(stage == BindStage.IDLE) { "Bind already started" }
        moveTo(BindStage.VERSION)
        send(SppV1.versionRequest())
    }

    @Synchronized
    public fun onBytes(bytes: ByteArray) {
        if (stage == BindStage.FAILED || stage == BindStage.IDLE) return
        try {
            if (stage == BindStage.VERSION) onVersionBytes(bytes) else v2Reader.feed(bytes).forEach(::onFrame)
        } catch (e: Exception) {
            fail(BindFailure.Protocol(e.message ?: e.javaClass.simpleName))
        }
    }

    /** The code the band shows, when it uses code mode. Checked locally before anything is sent. */
    @Synchronized
    public fun submitCode(code: String) {
        if (stage != BindStage.NEED_CODE) return
        val trimmed = code.trim()
        if (!keys!!.verifyBand(deviceRandom, deviceSign, trimmed)) {
            trace("Code didn't match the band's signature")
            onEvent(BindEvent.WrongCode)
            return
        }
        trace("Code matches the band's signature")
        confirm(trimmed)
    }

    /** Gives up, telling the band why. */
    @Synchronized
    public fun cancel() {
        if (stage == BindStage.NEED_CODE) runCatching { sendPlain(Messages.bindError(Cmd.BIND_CONFIRM, ERROR_SIGNATURE)) }
        fail(BindFailure.BadSignature)
    }

    @Synchronized
    public fun resendUnacked() {
        unacked.forEach { send(it.second) }
    }

    // --- transport (same as BandSession) ---

    private fun onVersionBytes(bytes: ByteArray) {
        v1Buffer += bytes
        val read = SppV1.read(v1Buffer) ?: return
        val rest = v1Buffer.copyOfRange(read.consumed, v1Buffer.size)
        v1Buffer = ByteArray(0)
        if (read.channel != SppV1.CHANNEL_VERSION) throw FrameException("Expected version reply, got channel ${read.channel}")
        val version = read.payload.firstOrNull()?.toInt()?.and(0xFF)
        trace("Transport version $version")
        if (version == null || version < 2) return fail(BindFailure.UnsupportedTransport(version))
        moveTo(BindStage.SESSION)
        send(SppV2Frame.startSession().encode())
        if (rest.isNotEmpty()) v2Reader.feed(rest).forEach(::onFrame)
    }

    private fun onFrame(frame: SppV2Frame) {
        when (frame.type) {
            FrameType.SESSION_CONFIG -> onSessionConfig(frame)
            FrameType.ACK -> release(frame.sequence)
            FrameType.NACK -> {
                release((frame.sequence - 1) and 0xFF)
                resendUnacked()
            }
            FrameType.DATA -> {
                val duplicate = frame.sequence == lastReceivedSequence
                lastReceivedSequence = frame.sequence
                send(SppV2Frame.ack(frame.sequence).encode())
                if (!duplicate) onData(DataPayload.decode(frame.payload))
            }
        }
    }

    private fun onSessionConfig(frame: SppV2Frame) {
        if (stage != BindStage.SESSION) return
        val opcode = frame.payload.firstOrNull()?.toInt()
        if (opcode != SppV2Frame.SESSION_START_RESPONSE) return fail(BindFailure.Protocol("Unexpected session config opcode $opcode"))
        moveTo(BindStage.BIND_INFO)
        trace("Asking for bind info, checkDynamicCode=$checkDynamicCode")
        sendPlain(Messages.bindInfoRequest(userId, checkDynamicCode))
    }

    private fun onData(data: DataPayload) {
        if (data.channel != DataPayload.CHANNEL_COMMAND) return trace("Ignored ${data.body.size} bytes on channel ${data.channel}")
        if (data.encrypted) return trace("Ignored an encrypted command before binding")
        val cmd = Command.parse(data.body)
        trace("Band ${cmd.type}/${cmd.subtype}: ${ProtoDump.describe(data.body, redact = true).replace('\n', ' ')}")
        if (cmd.type != Cmd.TYPE_AUTH) return
        when (cmd.subtype) {
            Cmd.BIND_INFO -> if (stage == BindStage.BIND_INFO) onBindInfo(cmd)
            Cmd.BIND_VERIFY -> if (stage == BindStage.VERIFY) onVerify(cmd)
            Cmd.BIND_CONFIRM -> if (stage == BindStage.CONFIRM) onConfirm(cmd)
            Cmd.BIND_RESULT -> if (stage == BindStage.RESULT) onResult(cmd)
        }
    }

    private fun release(sequence: Int) {
        if (unacked.none { it.first == sequence }) return
        while (unacked.isNotEmpty()) {
            if (unacked.removeFirst().first == sequence) break
        }
    }

    private fun sendPlain(command: ByteArray) {
        val payload = DataPayload(DataPayload.CHANNEL_COMMAND, false, command).encode()
        val sequence = nextSequence
        nextSequence = (nextSequence + 1) and 0xFF
        val frame = SppV2Frame(FrameType.DATA, sequence, payload).encode()
        unacked.addLast(sequence to frame)
        while (unacked.size > MAX_UNACKED) unacked.removeFirst()
        send(frame)
    }

    // --- bind steps ---

    private fun errorOf(cmd: Command): Int? = cmd.account?.int(Wire.ACCOUNT_ERROR)

    private fun onBindInfo(cmd: Command) {
        val error = errorOf(cmd)
        val msg = cmd.account?.message(Wire.BIND_INFO)
        if (msg == null) {
            return fail(if (error == ERROR_ALREADY_BOUND) BindFailure.AlreadyBound else BindFailure.StepError(stage, error ?: cmd.status))
        }
        val bindInfo = BindInfo(
            verifyMode = msg.int(1),
            serial = msg.string(2),
            mac = msg.string(3),
            model = msg.string(4),
            oobMode = msg.int(5),
            extra = msg.bytes(6),
            did = msg.string(7),
        )
        info = bindInfo
        onEvent(BindEvent.Info(bindInfo))
        if (!bindInfo.isLocal) return fail(BindFailure.UnsupportedMode(bindInfo))
        val mac = bindInfo.mac
        if (mac.isNullOrBlank()) return fail(BindFailure.Protocol("Band sent no MAC address"))

        val k = newKeys()
        keys = k
        moveTo(BindStage.VERIFY)
        sendPlain(Messages.bindVerify(LocalBindKeys.appDeviceId(mac, userId), k.publicKey))
        if (bindInfo.oobMode == BindInfo.OOB_BUTTON) onEvent(BindEvent.ConfirmOnBand)
    }

    private fun onVerify(cmd: Command) {
        val msg = cmd.account?.message(Wire.BIND_VERIFY)
        if (msg == null) {
            val error = errorOf(cmd)
            return fail(if (error == ERROR_SIGNATURE) BindFailure.BadSignature else BindFailure.StepError(stage, error ?: cmd.status))
        }
        val bandKey = msg.bytes(1)
        val random = msg.bytes(2)
        val sign = msg.bytes(3)
        if (bandKey == null || random == null || sign == null) return fail(BindFailure.Protocol("Verify reply is missing fields"))
        trace("Band key ${bandKey.size} bytes, random ${random.size} bytes, signature ${sign.size} bytes")
        if (random.size != RANDOM_SIZE) return fail(BindFailure.Protocol("Band random is ${random.size} bytes"))
        val k = keys!!
        try {
            k.agree(bandKey)
        } catch (e: Exception) {
            return fail(BindFailure.Protocol("ECDH failed: ${e.message}"))
        }
        deviceRandom = random
        deviceSign = sign
        if (k.verifyBand(random, sign, oob = "")) {
            trace("Band signature verified")
            confirm(oob = "")
        } else {
            // Code mode: the HMAC includes a code the band shows. Ask for it and check it locally.
            trace("Band signature needs a code")
            moveTo(BindStage.NEED_CODE)
        }
    }

    private fun confirm(oob: String) {
        val k = keys!!
        val appRandom = randomBytes(RANDOM_SIZE)
        val derived = k.derive(appRandom, deviceRandom)
        authKey = derived.authKey
        sealedResult = derived.sealBindData(Messages.bindData(userId, phone))
        moveTo(BindStage.CONFIRM)
        sendPlain(Messages.bindConfirm(appRandom, k.appSign(appRandom, oob)))
    }

    private var sealedResult = ByteArray(0)

    private fun onConfirm(cmd: Command) {
        val error = errorOf(cmd)
        if (error == ERROR_CANCELLED) return fail(BindFailure.CancelledOnBand)
        val ok = cmd.account?.message(Wire.BIND_CONFIRM)?.bool(1)
        if (ok != true) return fail(BindFailure.StepError(stage, error ?: cmd.status))
        moveTo(BindStage.RESULT)
        sendPlain(Messages.bindResult(sealedResult))
    }

    private fun onResult(cmd: Command) {
        // Success unless the band sends a non-zero error; some bands reply with no body.
        val error = errorOf(cmd)
        if (error != null && error != 0) return fail(BindFailure.StepError(stage, error))
        moveTo(BindStage.DONE)
        onEvent(BindEvent.Bound(authKey!!, info!!))
    }

    private fun trace(line: String) = onEvent(BindEvent.Trace(line))

    private fun moveTo(next: BindStage) {
        stage = next
        onEvent(BindEvent.StageChanged(next))
    }

    private fun fail(failure: BindFailure) {
        if (stage == BindStage.FAILED || stage == BindStage.DONE) return
        stage = BindStage.FAILED
        onEvent(BindEvent.Failed(failure))
        onEvent(BindEvent.StageChanged(BindStage.FAILED))
    }

    private companion object {
        const val MAX_UNACKED = 32
        const val RANDOM_SIZE = 16
        const val ERROR_ALREADY_BOUND = 1
        const val ERROR_CANCELLED = 6
        const val ERROR_SIGNATURE = 7
    }
}
