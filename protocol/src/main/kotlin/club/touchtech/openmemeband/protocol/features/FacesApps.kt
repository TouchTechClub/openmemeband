package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.mifitness.Json
import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

/** A watch face on the band (4/0 reply). */
public data class WatchFace(val id: String, val name: String, val current: Boolean, val canRemove: Boolean)

/** A quick app on the band (20/0 reply). The fingerprint is needed to uninstall it. */
public class BandApp(
    public val packageName: String,
    public val name: String,
    public val versionCode: Int?,
    public val canRemove: Boolean,
    public val fingerprint: ByteArray?,
) {
    override fun equals(other: Any?): Boolean =
        other is BandApp && other.packageName == packageName && other.name == name && other.versionCode == versionCode &&
            other.canRemove == canRemove && other.fingerprint.contentEquals(fingerprint)

    override fun hashCode(): Int = packageName.hashCode() * 31 + name.hashCode()
    override fun toString(): String = "BandApp($packageName, v$versionCode, removable $canRemove)"
}

/** Watch faces, type 4, Command field 6 (docs/protocol/spec-watchfaces-apps.md §1). */
public object Watchfaces {
    /** 4/4 status codes (spec §1.6). */
    public const val OK: Int = 0
    public const val BUSY: Int = 1
    public const val ALREADY_INSTALLED: Int = 2
    public const val NO_SPACE: Int = 3
    public const val LOW_BATTERY: Int = 4
    public const val TOO_MANY: Int = 7

    /** 4/0 */
    public fun listRequest(): ByteArray = command(SUB_LIST) {}

    /** 4/1 */
    public fun setCurrent(id: String): ByteArray = command(SUB_SET) { string(F_ID, id) }

    /** 4/2 */
    public fun delete(id: String): ByteArray = command(SUB_DELETE) { string(F_ID, id) }

    /** 4/4: announce a face of [size] bytes before uploading it. */
    public fun prepare(id: String, size: Int): ByteArray = command(SUB_PREPARE) { message(F_INSTALL_START, ProtoWriter().string(1, id).uint(2, size)) }

    internal fun parseList(face: ProtoMessage?): List<WatchFace> =
        face?.message(F_LIST)?.messages(1).orEmpty().mapNotNull { f ->
            val id = f.string(1) ?: return@mapNotNull null
            WatchFace(id, f.string(2).orEmpty(), f.bool(3) ?: false, f.bool(4) ?: false)
        }

    private inline fun command(subtype: Int, body: ProtoWriter.() -> Unit): ByteArray =
        ProtoWriter().uint(1, TYPE).uint(2, subtype).message(F_COMMAND, ProtoWriter().apply(body)).toByteArray()

    internal const val TYPE = 4
    internal const val F_COMMAND = 6
    internal const val SUB_LIST = 0
    public const val SUB_SET: Int = 1
    public const val SUB_DELETE: Int = 2
    internal const val SUB_PREPARE = 4
    internal const val SUB_RESULT = 5
    internal const val F_LIST = 1
    internal const val F_ID = 2
    internal const val F_OK = 4
    internal const val F_STATUS = 5
    internal const val F_INSTALL_START = 6
    internal const val F_RESULT = 7
    internal const val F_PREPARE_REPLY = 9
}

/** Quick apps (RPK), type 20, Command field 22 (spec-watchfaces-apps.md §2). */
public object QuickApps {
    /** 20/0 */
    public fun listRequest(): ByteArray = command(SUB_LIST) {}

    /** 20/1: announce an app before uploading it. */
    public fun prepare(packageName: String, versionCode: Int, size: Int): ByteArray =
        command(SUB_PREPARE) { message(2, ProtoWriter().string(1, packageName).uint(2, versionCode).uint(3, size)) }

    /** 20/3 */
    public fun uninstall(app: BandApp): ByteArray = command(SUB_UNINSTALL) { message(5, ref(app.packageName, app.fingerprint)) }

    /**
     * 20/4: open [app] on the band. Once it runs it asks for our status (20/6), which we answer
     * with [phoneAppStatus]. The target is the app's own package.
     */
    public fun launch(app: BandApp): ByteArray = command(SUB_LAUNCH) {
        message(6, ProtoWriter().message(1, ref(app.packageName, app.fingerprint)).string(2, app.packageName))
    }

    /** 20/8: [payload] for [app]. The band app gets it through `system.interconnect`. */
    public fun message(app: BandApp, payload: ByteArray): ByteArray = command(SUB_MESSAGE_TO_BAND) {
        message(9, ProtoWriter().message(1, ref(app.packageName, app.fingerprint)).bytes(2, payload))
    }

    /**
     * 20/7: tell the band whether the phone side of [packageName] is there. The band app's
     * interconnect only connects after [STATUS_CONNECTED]. Echo the fingerprint the band sent in 20/6.
     */
    public fun phoneAppStatus(packageName: String, fingerprint: ByteArray?, status: Int): ByteArray = command(SUB_PHONE_STATUS) {
        message(8, ProtoWriter().message(1, ref(packageName, fingerprint)).uint(2, status))
    }

    private fun ref(packageName: String, fingerprint: ByteArray?): ProtoWriter =
        ProtoWriter().string(1, packageName).apply { fingerprint?.let { bytes(2, it) } }

    internal fun parseList(rpk: ProtoMessage?): List<BandApp> =
        rpk?.message(1)?.messages(1).orEmpty().mapNotNull { a ->
            val pkg = a.string(1) ?: return@mapNotNull null
            BandApp(pkg, a.string(5).orEmpty().ifBlank { pkg }, a.int(3), a.bool(4) ?: true, a.bytes(2))
        }

    private inline fun command(subtype: Int, body: ProtoWriter.() -> Unit): ByteArray =
        ProtoWriter().uint(1, TYPE).uint(2, subtype).message(F_COMMAND, ProtoWriter().apply(body)).toByteArray()

    internal const val TYPE = 20
    internal const val F_COMMAND = 22
    internal const val SUB_LIST = 0
    internal const val SUB_PREPARE = 1
    internal const val SUB_INSTALLED = 2
    public const val SUB_UNINSTALL: Int = 3
    internal const val SUB_LAUNCH = 4
    internal const val SUB_STATUS_REQUEST = 6
    internal const val SUB_PHONE_STATUS = 7
    internal const val SUB_MESSAGE_TO_BAND = 8
    internal const val SUB_MESSAGE_FROM_BAND = 9
    internal const val SUB_UNKNOWN_10 = 10

    /** 20/7 status values. */
    public const val STATUS_CONNECTED: Int = 1
    public const val STATUS_DISCONNECTED: Int = 2
    public const val STATUS_NOT_INSTALLED: Int = 3
}

/** What a watch face file says about itself (spec §1.7, not yet confirmed on a Band 10). */
public data class FaceFile(val format: String, val id: String?, val name: String?)

/** A quick app's manifest (spec §2.4). */
public data class AppFile(val packageName: String, val name: String, val versionName: String, val versionCode: Int)

public object BandFilesFormat {
    /** Our own sanity cap on what we upload. */
    public const val MAX_BYTES: Int = 32 * 1024 * 1024

    /** Reads a face file's header; null when it's neither known format. */
    public fun face(data: ByteArray): FaceFile? {
        if (data.size >= 0x80 && data[0] == 0x5A.toByte() && data[1] == 0xA5.toByte()) {
            val id = cString(data, ID_AT, 0x40)?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }
            val name = if (data.copyOfRange(0x68, 0x6C).all { it == 0xFF.toByte() }) localisedName(data) else cString(data, 0x68, 0x40)
            return FaceFile("5AA5", id, name)
        }
        if (data.size >= 100 && data.copyOfRange(0, 8).contentEquals(V3_MAGIC)) {
            val len = data[20].toInt() and 0xFF
            val name = if (21 + len <= data.size) String(data, 21, len, Charsets.UTF_8) else null
            return FaceFile("v3", null, name)
        }
        return null
    }

    /**
     * Whether a 5AA5 face carries a script: any packed file (the table every face header points
     * to at +0x30), since files are only packed alongside a script. Null when the tables can't be
     * followed, so the caller can't tell.
     */
    public fun faceHasScript(data: ByteArray): Boolean? {
        if (data.size < MAIN_HEADER + FACE_HEADER || !data.copyOfRange(0, 4).contentEquals(FACE_MAGIC)) return null
        val faces = maxOf(1, u16(data, 0x1C))
        if (faces > 64) return null
        // Newer files put a 0x48-byte name block after each face header; the first table says which.
        val firstTable = u32(data, MAIN_HEADER + 0x0C)
        val namedEnd = MAIN_HEADER.toLong() + faces * (FACE_HEADER + NAMED_BLOCK)
        val named = namedEnd <= data.size && firstTable >= namedEnd && firstTable > MAIN_HEADER.toLong() + faces * FACE_HEADER
        for (i in 0 until faces) {
            val at = MAIN_HEADER + i * (FACE_HEADER + if (named) NAMED_BLOCK else 0)
            if (at + FACE_HEADER > data.size) return null
            val count = u32(data, at + 0x30)
            if (count == 0L) continue
            val table = u32(data, at + 0x34)
            if (count > 4096 || table + count * 16 > data.size) return null
            // A real entry says it's a packed file (type 5) and points inside the file.
            val entry = table.toInt()
            if (data[entry + 3].toInt() != 5 || u32(data, entry + 8) + 20 > data.size) return null
            return true
        }
        return false
    }

    /** True for a placeholder ID like "000000000000", which would clash with any other face that has one. */
    public fun isPlaceholderId(id: String): Boolean = id.all { it == '0' }

    /**
     * A copy of a 5AA5 face with its ID at 0x28 replaced by [newId] (digits, same length as the old one,
     * so the name and everything after stay where they are). Whether the band accepts a rewritten ID is
     * unconfirmed (spec-face-rpk-formats.md).
     */
    public fun withId(data: ByteArray, newId: String): ByteArray {
        val old = face(data)?.id ?: throw IllegalArgumentException("Not a face with an ID")
        require(newId.length == old.length && newId.all(Char::isDigit)) { "The new ID must be ${old.length} digits" }
        return data.copyOf().also { newId.toByteArray(Charsets.US_ASCII).copyInto(it, ID_AT) }
    }

    /** A random [length]-digit ID that doesn't start with 0. */
    public fun randomId(length: Int, random: java.util.Random = java.security.SecureRandom()): String =
        (1 + random.nextInt(9)).toString() + (1 until length).joinToString("") { random.nextInt(10).toString() }

    /** Reads manifest.json from an .rpk (a zip); null when it isn't one or lacks the required keys. */
    public fun app(data: ByteArray): AppFile? = runCatching {
        ZipInputStream(ByteArrayInputStream(data)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null && entry.name.trimStart('/') != "manifest.json") entry = zip.nextEntry
            if (entry == null) return@use null
            val json = Json.obj(zip.readBytes().toString(Charsets.UTF_8).trimStart('\uFEFF')) ?: return@use null
            val pkg = json["package"] as? String ?: return@use null
            AppFile(
                packageName = pkg,
                name = json["name"] as? String ?: pkg,
                versionName = json["versionName"]?.toString().orEmpty(),
                versionCode = (json["versionCode"] as? Number)?.toInt() ?: 1,
            )
        }
    }.getOrNull()

    /**
     * The icon PNG named by an .rpk's manifest (`"icon": "/common/logo.png"`), or null when there is
     * none, it isn't a PNG, or it's bigger than [MAX_ICON_BYTES].
     */
    public fun appIcon(data: ByteArray): ByteArray? = runCatching {
        val manifest = zipEntry(data, "manifest.json") ?: return null
        val json = Json.obj(manifest.toString(Charsets.UTF_8).trimStart('﻿')) ?: return null
        val path = (json["icon"] as? String)?.trim()?.trimStart('/')?.takeIf { it.isNotEmpty() && ".." !in it } ?: return null
        zipEntry(data, path)?.takeIf { it.size >= 8 && it.copyOfRange(0, 8).contentEquals(PNG_MAGIC) }
    }.getOrNull()

    /** Cap on an app icon (and on the manifest read to find it). */
    public const val MAX_ICON_BYTES: Int = 512 * 1024

    /** Bytes of the zip entry [name] (leading slashes ignored); null when missing or over [MAX_ICON_BYTES]. */
    private fun zipEntry(data: ByteArray, name: String): ByteArray? = ZipInputStream(ByteArrayInputStream(data)).use { zip ->
        var e = zip.nextEntry
        while (e != null && e.name.trimStart('/') != name) e = zip.nextEntry
        if (e == null || e.isDirectory) return null
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) {
            val n = zip.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > MAX_ICON_BYTES) return null
        }
        out.toByteArray()
    }

    /** The first 0x80 bytes as hex, for the log: face headers hold no personal data. */
    public fun header(data: ByteArray): String = data.copyOfRange(0, minOf(0x80, data.size)).joinToString("") { "%02x".format(it) }

    private fun cString(data: ByteArray, at: Int, max: Int): String? {
        if (at >= data.size) return null
        var end = at
        while (end < minOf(data.size, at + max) && data[end] != 0.toByte()) end++
        return String(data, at, end - at, Charsets.UTF_8)
    }

    /** The en_US name (bit 0) from the localised-name table, else the first one. */
    private fun localisedName(data: ByteArray): String? = runCatching {
        val at = le32(data, 0x74)
        val size = le32(data, 0x78)
        if (size <= 8 || at + size > data.size) return null
        val bitmap = (0 until 8).fold(0L) { acc, i -> acc or ((data[at + i].toLong() and 0xFF) shl (8 * i)) }
        val count = java.lang.Long.bitCount(bitmap)
        if (count == 0) return null
        val lengths = (0 until count).map { le32(data, at + 8 + 4 * it) }
        val start = at + 8 + 4 * count
        String(data, start, lengths[0], Charsets.UTF_8)
    }.getOrNull()

    private fun le32(d: ByteArray, at: Int): Int =
        (d[at].toInt() and 0xFF) or ((d[at + 1].toInt() and 0xFF) shl 8) or ((d[at + 2].toInt() and 0xFF) shl 16) or ((d[at + 3].toInt() and 0xFF) shl 24)

    private val V3_MAGIC = byteArrayOf(0, 0, 6, 7, 0, 2, 0, 1)
    private val PNG_MAGIC = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private const val ID_AT = 0x28
    private val FACE_MAGIC = byteArrayOf(0x5A, 0xA5.toByte(), 0x34, 0x12)
    private const val MAIN_HEADER = 0xA8
    private const val FACE_HEADER = 0x58
    private const val NAMED_BLOCK = 0x48

    private fun u16(b: ByteArray, at: Int): Int = (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8)

    private fun u32(b: ByteArray, at: Int): Long = (u16(b, at) or (u16(b, at + 2) shl 16)).toLong() and 0xFFFFFFFFL
}
