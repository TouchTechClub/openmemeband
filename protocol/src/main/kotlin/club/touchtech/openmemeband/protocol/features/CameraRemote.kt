package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter

/**
 * The band's "Camera" app as a remote shutter. On Xiaomi protobuf bands this is not a data
 * channel: the phone only switches the band's Bluetooth HID mode on or off (System.15), and the
 * band then presses the shutter of whatever camera app is open on the phone, like a Bluetooth
 * selfie button. Nothing about the photo comes back over this link.
 * See docs/protocol/spec-camera-remote.md.
 */
public object CameraRemote {
    /** 2/7: asks whether the shutter (HID) mode is on. The band answers 2/7 with System.15. */
    public fun request(): ByteArray = ProtoWriter().uint(1, Alerts.TYPE_SYSTEM).uint(2, SUB_GET).toByteArray()

    /** 2/8: turns the shutter (HID) mode on or off. The band answers 2/8 with a status. */
    public fun set(enabled: Boolean): ByteArray = ProtoWriter()
        .uint(1, Alerts.TYPE_SYSTEM)
        .uint(2, SUB_SET)
        // The bool is always written, false included.
        .message(Alerts.F_COMMAND_SYSTEM, ProtoWriter().message(F_CAMERA, ProtoWriter().bool(F_ENABLED, enabled)))
        .toByteArray()

    /** The state in a System message, or null when it carries no camera block. A block without the bool means off (proto2). */
    internal fun enabled(system: ProtoMessage?): Boolean? = system?.message(F_CAMERA)?.let { it.bool(F_ENABLED) ?: false }

    internal const val SUB_GET = 7
    internal const val SUB_SET = 8
    internal const val F_CAMERA = 15
    internal const val F_ENABLED = 1
}
