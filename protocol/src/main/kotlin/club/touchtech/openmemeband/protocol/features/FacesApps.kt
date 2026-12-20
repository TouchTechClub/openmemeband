package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.devices.DeviceRegistry
import club.touchtech.openmemeband.protocol.devices.ScreenSize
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
    /**
     * 4/4 status codes (spec §1.6). The band uses the same codes when it refuses a quick-app
     * install (20/1) or a file upload (22/0).
     */
    public const val OK: Int = 0
    public const val BUSY: Int = 1
    public const val ALREADY_INSTALLED: Int = 2
    public const val NO_SPACE: Int = 3
    public const val LOW_BATTERY: Int = 4

    /** The band has a newer version of this face (or app). */
    public const val DOWNGRADE: Int = 5
    public const val NOT_SUPPORTED: Int = 6
    public const val TOO_MANY: Int = 7
    public const val NETWORK_ERROR: Int = 8
    public const val TOO_HOT: Int = 9
    public const val TOO_COLD: Int = 10
    public const val FAILED: Int = 255

    /**
     * 4/5 result codes after an upload: installed, or installed and already current. Any other
     * code is a failure whose meaning isn't known; it is not a 4/4 status.
     */
    public const val RESULT_INSTALLED: Int = 2
    public const val RESULT_INSTALLED_CURRENT: Int = 3

    /**
     * 4/0. With [startIndex] 0 the body is empty, as for every band so far. A band that pages its
     * list (spec §1.3) gives the next start index in its reply; ask again with that.
     */
    public fun listRequest(startIndex: Int = 0): ByteArray = command(SUB_LIST) {
        if (startIndex > 0) message(F_LIST_REQUEST, ProtoWriter().uint(1, startIndex))
    }

    /** 4/1 */
    public fun setCurrent(id: String): ByteArray = command(SUB_SET) { string(F_ID, id) }

    /** 4/2 */
    public fun delete(id: String): ByteArray = command(SUB_DELETE) { string(F_ID, id) }

    /**
     * 4/4: announce a face of [size] bytes before uploading it. Field 3 (version code), 4 (compression
     * mode) and 5 (store licence) are left out.
     */
    public fun prepare(id: String, size: Int): ByteArray = command(SUB_PREPARE) { message(F_INSTALL_START, ProtoWriter().string(1, id).uint(2, size)) }

    /**
     * 4/7: ask which face is current. Only type and subtype, no body. The band answers 4/7 with
     * that face in `Watchface.10` (spec §1.8). Not yet confirmed on hardware.
     */
    public fun currentRequest(): ByteArray = ProtoWriter().uint(1, TYPE).uint(2, SUB_GET_CURRENT).toByteArray()

    /** 4/14: ask for one face by [id]; the band answers 4/14 with it in `Watchface.10`. Not yet confirmed on hardware. */
    public fun faceRequest(id: String): ByteArray = command(SUB_GET_ONE) { string(F_ID, id) }

    internal fun parseList(face: ProtoMessage?): List<WatchFace> =
        face?.message(F_LIST)?.messages(1).orEmpty().mapNotNull(::parseFace)

    /** One `FaceInfo`; null without an ID. */
    internal fun parseFace(f: ProtoMessage): WatchFace? {
        val id = f.string(1)?.takeIf { it.isNotEmpty() } ?: return null
        return WatchFace(id, f.string(2).orEmpty(), f.bool(3) ?: false, f.bool(4) ?: false)
    }

    /** `Watchface.17` of a 4/15; null when it carries none. A type left out is 0, [FaceEvent.SWITCHED]. */
    internal fun parseEvent(face: ProtoMessage?): FaceEvent? = face?.message(F_FACE_EVENT)?.let { e ->
        FaceEvent(e.int(1) ?: FaceEvent.SWITCHED, e.string(2).orEmpty(), e.string(3)?.takeIf { it.isNotEmpty() })
    }

    /** `WatchfaceList.2`: where the next page starts; 0 or absent when this was the last page. */
    internal fun parseNextIndex(face: ProtoMessage?): Int = face?.message(F_LIST)?.int(F_LIST_NEXT_INDEX)?.takeIf { it > 0 } ?: 0

    private inline fun command(subtype: Int, body: ProtoWriter.() -> Unit): ByteArray =
        ProtoWriter().uint(1, TYPE).uint(2, subtype).message(F_COMMAND, ProtoWriter().apply(body)).toByteArray()

    internal const val TYPE = 4
    internal const val F_COMMAND = 6
    internal const val SUB_LIST = 0
    public const val SUB_SET: Int = 1
    public const val SUB_DELETE: Int = 2

    /** Remove a photo from a photo face. Not used. */
    internal const val SUB_REMOVE_PHOTO = 3
    internal const val SUB_PREPARE = 4
    internal const val SUB_RESULT = 5
    internal const val SUB_DELETE_MANY = 6

    /** Ask for the current face; the reply carries it in [F_FACE]. */
    public const val SUB_GET_CURRENT: Int = 7
    internal const val SUB_DATA_LIST = 10
    internal const val SUB_EDIT = 11

    /** B→P after a background-image upload (type 48). Not used. */
    internal const val SUB_IMAGE_RESULT = 12

    /** B→P after a font upload (type 53). Not used. */
    internal const val SUB_FONT_RESULT = 13

    /** Ask for one face by ID; the reply carries it in [F_FACE]. */
    public const val SUB_GET_ONE: Int = 14

    /** B→P: a face was switched, deleted or changed on the band ([F_FACE_EVENT]). */
    internal const val SUB_FACE_EVENT = 15

    internal const val F_LIST = 1
    internal const val F_ID = 2

    /** A file path (string). Not used. */
    internal const val F_PATH = 3
    internal const val F_OK = 4
    internal const val F_STATUS = 5
    internal const val F_INSTALL_START = 6
    internal const val F_RESULT = 7
    internal const val F_PREPARE_REPLY = 9

    /** One `FaceInfo`, the reply to [SUB_GET_CURRENT] and [SUB_GET_ONE]. */
    internal const val F_FACE = 10

    /** `{1: start index}` in a 4/0 request, for a band that pages its list. */
    internal const val F_LIST_REQUEST = 16

    /** `{1: type, 2: id, 3: next current id}` in a [SUB_FACE_EVENT]. */
    internal const val F_FACE_EVENT = 17

    /** `WatchfaceList.2`, the next page's start index. */
    internal const val F_LIST_NEXT_INDEX = 2
}

/**
 * 4/15 from the band: something happened to a face on the band itself (spec §1.8). Sent only by a
 * band with [BandCapabilities.faceEvents]. Not yet confirmed on hardware.
 *
 * [id] is the face it is about (empty if the band left it out). For [REMOVED], [nextCurrentId] is
 * the face the band switched to, when it says.
 */
public data class FaceEvent(val type: Int, val id: String, val nextCurrentId: String? = null) {
    public companion object {
        /** The user picked [id] as the current face on the band. */
        public const val SWITCHED: Int = 0

        /** [id] was deleted on the band; [nextCurrentId] is current now. */
        public const val REMOVED: Int = 1

        /** [id] was added or changed on the band (for example its style); ask for it again. */
        public const val CHANGED: Int = 2
    }
}

/**
 * Joins the pages of a 4/0 reply (spec §1.3) and keeps to one list read at a time. Call [begin]
 * before asking for the list: it says whether to send the request or wait for the read already
 * under way. Feed every [Incoming.FaceList] to [onPage]: it says whether to ask for another page or
 * gives the whole list. A band that doesn't page gives the whole list at once, so its first reply
 * comes back unchanged. At most [maxPages] pages are read, and a next index that doesn't move
 * forward ends the list, so a confused band can't loop. Call [expire] on a timer after each request:
 * a read the band stopped answering ends on its own, without waiting for the next [begin].
 *
 * Times are any clock in milliseconds that only goes forward (elapsed realtime on the phone).
 */
public class FaceListPages(private val maxPages: Int = MAX_PAGES) {
    public sealed interface Step {
        /** Ask for the page starting at [startIndex] (`Watchfaces.listRequest(startIndex)`). */
        public data class More(val startIndex: Int) : Step

        /**
         * The whole list. [cut] is true when it ended early at the page cap or a bad next index.
         * [stale] is true when a face changed on the band while it was being read ([changed]), so
         * it may be out of date: read it again.
         */
        public data class Done(val faces: List<WatchFace>, val cut: Boolean = false, val stale: Boolean = false) : Step

        /**
         * The first page since a read was dropped can't be told from the dropped read's late page
         * (its tail, or a page past it). Ask for the list from the start once more
         * (`Watchfaces.listRequest()`): the band answers in order, so the next page is a fresh first page.
         */
        public data object Verify : Step

        /** A page that belongs to no read under way (late, or a repeat), which would only give part of the list. */
        public data object Ignored : Step

        /**
         * The band answered the read with an error [status]: the read is over, with no list (not an
         * empty one). [stale] is true when a face changed on the band during it: read the list again.
         */
        public data class Failed(val status: Int, val stale: Boolean = false) : Step
    }

    /** What [expire] dropped. [stale] is true when a face changed on the band during it: read the list again. */
    public data class Expired(val stale: Boolean)

    /** What [begin] decided. */
    public enum class Begin {
        /** No read was under way: send the first request. */
        STARTED,

        /** A read is under way and still moving: its list answers this one too. Send nothing. */
        JOINED,

        /** A read was under way but its next page never came: it was dropped. Send the first request. */
        RESTARTED,
    }

    private val faces = mutableListOf<WatchFace>()
    private var pages = 0
    private var lastStart = 0

    /** When the read under way last moved (request sent or page in); null when none is. */
    private var activeAt: Long? = null

    private var changedDuring = false

    /**
     * The start index of a page asked for by a read that was dropped before its answer came (it
     * went quiet and was started over, or was cut short); 0 when nothing is owed. The band answers
     * in order, so that page, if it still comes, comes before anything a new read asks for. Its
     * answer is recognised by its next index: 0 (the old list's last page) or past this index. A
     * new read's first page usually points no further, but one that does (the list got shorter, or
     * the page size changed) looks the same, so such a page is checked with [Step.Verify].
     */
    private var owedFrom = 0

    /** The page [Step.Verify] put aside, to compare with the page that answers the fresh request. */
    private var held: Incoming.FaceList? = null

    /** This read's first page. */
    private var firstPage: Incoming.FaceList? = null

    /**
     * After a [Step.Verify] whose put-aside page turned out to be the dropped read's, two requests
     * from the start were on their way, so one more first page may still come. While a read pages,
     * a page equal to its first page is that answer, not a repeat, and is skipped once. Kept across
     * reads until it comes or the connection ends.
     */
    private var extraFirst = false

    /** True while a list read is under way. */
    public val inProgress: Boolean
        @Synchronized get() = activeAt != null || pages > 0

    /** Before asking for the list from the start at [now]. A read that hasn't moved for [staleMs] is dropped. */
    @Synchronized
    public fun begin(now: Long, staleMs: Long): Begin {
        val at = activeAt
        val result = when {
            at == null && pages == 0 -> Begin.STARTED
            at != null && now - at < staleMs -> return Begin.JOINED
            else -> Begin.RESTARTED
        }
        drop()
        activeAt = now
        return result
    }

    /**
     * Drops the read under way if it hasn't moved for [staleMs] at [now]; null when there is none or
     * it is still moving. Its deferred face changes ([changed]) come back in [Expired.stale].
     */
    @Synchronized
    public fun expire(now: Long, staleMs: Long): Expired? {
        val at = activeAt ?: return null
        if (now - at < staleMs) return null
        val stale = changedDuring
        drop()
        return Expired(stale)
    }

    @Synchronized
    public fun onPage(page: Incoming.FaceList, now: Long = 0L): Step {
        val next = page.nextIndex
        if (page.failed) {
            // Nothing waits for a list.
            if (activeAt == null) return Step.Ignored
            // The first answer since a read was dropped may be that read's: this read keeps waiting (or expires).
            if (pages == 0 && owedFrom > 0) {
                owedFrom = 0
                activeAt = now
                return Step.Ignored
            }
            val stale = changedDuring
            clearRead()
            return Step.Failed(page.status ?: 0, stale)
        }
        if (pages == 0 && owedFrom > 0) {
            // The first page since a read was dropped: the page that read still waited for (its
            // tail, or a page past it) would give only part of the list.
            val fresh = next in 1..owedFrom
            owedFrom = 0
            if (!fresh) {
                // Nothing waits for a list: it can only be the late page.
                if (activeAt == null) return Step.Ignored
                // It may also be this read's own answer: put it aside and ask once more.
                held = page
                activeAt = now
                return Step.Verify
            }
        }
        held?.let {
            // The answer to the fresh request. If it differs from the page put aside, that page was the
            // dropped read's, and the first request's answer may still be on its way.
            if (pages == 0) extraFirst = extraFirst || page != it
            held = null
        }
        if (activeAt == null && pages == 0) {
            // No read under way: most likely the extra first page, if one was still to come.
            extraFirst = false
            // A whole list still counts (the band may answer a request sent some other way), but part of a paged one doesn't.
            if (next > 0) return Step.Ignored
        }
        if (pages > 0 && extraFirst && page == firstPage) {
            extraFirst = false
            activeAt = now
            return Step.Ignored
        }
        faces += page.faces
        if (pages == 0) firstPage = page
        pages++
        return when {
            next <= 0 -> done(cut = false)
            // A repeat: the page asked for last (at lastStart) is still on its way.
            next <= lastStart -> lastStart.let { owed -> done(cut = true).also { owedFrom = owed } }
            pages >= maxPages -> done(cut = true)
            else -> {
                lastStart = next
                activeAt = now
                Step.More(next)
            }
        }
    }

    /**
     * A face changed on the band. True when a read is under way: its list may miss the change, so
     * it comes back [Step.Done.stale] (or [Expired.stale]); false when there's no read to wait for.
     */
    @Synchronized
    public fun changed(): Boolean {
        if (!inProgress) return false
        changedDuring = true
        return true
    }

    /** Drop a part-read list, any read under way and anything still owed (after a disconnect, or when the request couldn't be sent). */
    @Synchronized
    public fun reset() {
        clearRead()
        extraFirst = false
    }

    /** Ends the read under way; a read that had gone past its first page still owes the page it last asked for. */
    private fun drop() {
        val owed = if (pages > 0) lastStart else owedFrom
        clearRead()
        owedFrom = owed
    }

    private fun clearRead() {
        faces.clear()
        pages = 0
        lastStart = 0
        activeAt = null
        changedDuring = false
        owedFrom = 0
        held = null
        firstPage = null
    }

    private fun done(cut: Boolean): Step.Done = Step.Done(faces.distinctBy { it.id }, cut, changedDuring).also { clearRead() }

    public companion object {
        public const val MAX_PAGES: Int = 20
    }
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

    /** `Rpk.4.1`, the result code in 20/2 after an install. */
    public const val INSTALL_OK: Int = 0
    public const val INSTALL_FAILED: Int = 1

    /** The band couldn't verify the app's signature. */
    public const val INSTALL_SIGNATURE_FAILED: Int = 2

    internal const val TYPE = 20
    internal const val F_COMMAND = 22
    internal const val F_INSTALL_RESULT = 4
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
     * Whether a 5AA5 face carries a script: any packed file (type 5), since files are only packed
     * alongside a script. Face records follow the main header and an optional colour table (count
     * at 0x18), are 0x58 or 0x68 bytes, and may each carry a 0x48-byte name block and their own
     * copy of the colour table. Every layout whose tables all check out is read, and any of them
     * holding a packed file counts. Null when no layout checks out, so the caller can't tell and
     * should treat the face as one that may run a script.
     */
    public fun faceHasScript(data: ByteArray): Boolean? {
        val layouts = recordLayouts(data)
        if (layouts.isEmpty()) return null
        return layouts.any { records -> records.any { 5 in it } }
    }

    /** A definition table: [count] 16-byte entries at [at]. */
    private class Table(val count: Int, val at: Int)

    /**
     * Every record layout of a 5AA5 face whose tables all check out (see [faceHasScript]); for each,
     * every record's non-empty tables by type. Empty when none checks out.
     */
    private fun recordLayouts(data: ByteArray): List<List<Map<Int, Table>>> {
        if (data.size < MAIN_HEADER + FACE_HEADER || !data.copyOfRange(0, 4).contentEquals(FACE_MAGIC)) return emptyList()
        val faces = maxOf(1, u16(data, 0x1C))
        val colours = u32(data, 0x18) * 4
        if (faces > MAX_FACES || colours > MAX_COLOUR_BYTES) return emptyList()
        val table = colours.toInt()
        val out = mutableListOf<List<Map<Int, Table>>>()
        for (start in setOf(MAIN_HEADER, MAIN_HEADER + table)) {
            for (header in intArrayOf(FACE_HEADER, FACE_HEADER_V3)) {
                for (extra in setOf(0, NAMED_BLOCK, NAMED_BLOCK + table)) {
                    records(data, start, header, header + extra, faces)?.let(out::add)
                }
            }
        }
        return out
    }

    /**
     * Reads [faces] records of [header] bytes every [stride] bytes from [start]: each one's tables,
     * or null when any (count, offset) pair doesn't point at a table of its own type.
     */
    private fun records(data: ByteArray, start: Int, header: Int, stride: Int, faces: Int): List<Map<Int, Table>>? {
        val end = start.toLong() + (faces - 1).toLong() * stride + header
        if (end > data.size) return null
        return (0 until faces).map { i ->
            val at = start + i * stride
            val tables = mutableMapOf<Int, Table>()
            for (type in 0 until header / 8 - 1) {
                val count = u32(data, at + 8 + 8 * type)
                if (count == 0L) continue
                val table = u32(data, at + 12 + 8 * type)
                if (count > MAX_ENTRIES || table < end || table + count * 16 > data.size) return null
                // Each entry says its type and points at its record inside the file.
                val entry = table.toInt()
                if (data[entry + 3].toInt() != type || u32(data, entry + 8) + u32(data, entry + 12) > data.size) return null
                tables[type] = Table(count.toInt(), entry)
            }
            tables
        }
    }

    /**
     * Why a 5AA5 face looks made for a screen other than [screen] (for the log), or null when
     * nothing clearly says so. Faces don't name their screen, so this goes by what they carry:
     * - a preview bigger than the screen, or of another shape (previews keep the screen's shape,
     *   though not always its size);
     * - pictures drawn well past the screen's edges;
     * - a full-screen background the size of another screen faces are built for ([otherScreens]).
     *
     * A file it can't read gives null: only clear signs count, so a face for a screen of almost the
     * same shape may pass.
     */
    public fun faceScreenMismatch(data: ByteArray, screen: ScreenSize, otherScreens: Collection<ScreenSize> = FACE_SCREENS): String? {
        if (data.size < 0x24 || !data.copyOfRange(0, 4).contentEquals(FACE_MAGIC) || screen.widthPx <= 0 || screen.heightPx <= 0) return null
        val sw = screen.widthPx
        val sh = screen.heightPx
        val size = "${sw}x$sh"
        imageSize(data, le32(data, 0x20))?.let { (w, h) ->
            if (w > sw + SLACK_PX || h > sh + SLACK_PX) return "its preview (${w}x$h) is bigger than the $size screen"
            val shape = (w.toFloat() / h) / screen.aspect
            if (shape > SHAPE_TOLERANCE || shape < 1 / SHAPE_TOLERANCE) return "its preview (${w}x$h) has another shape from the $size screen"
        }
        // Each layout that checks out is read; only what all of them show counts.
        val drawn = recordLayouts(data).map { drawn(data, it) }
        if (drawn.isEmpty()) return null
        val right = drawn.minOf { it.right }
        val bottom = drawn.minOf { it.bottom }
        if (right > sw * PAST_EDGE || bottom > sh * PAST_EDGE) return "it draws up to ${right}x$bottom, well past the $size screen"
        val backgrounds = drawn.map { d ->
            d.atOrigin.filter { it != screen && it in otherScreens && it.widthPx >= sw * BACKGROUND_SHARE && it.heightPx >= sh * BACKGROUND_SHARE }.toSet()
        }.reduce { a, b -> a intersect b }
        backgrounds.firstOrNull()?.let { return "its background is ${it.widthPx}x${it.heightPx}, another face build's screen, not $size" }
        return null
    }

    /** How far a face's pictures reach, and the sizes of those drawn at the top left corner. */
    private class Drawn(val right: Int, val bottom: Int, val atOrigin: Set<ScreenSize>)

    /** What the base elements (type 0) that draw single images (type 2) cover, over every record. */
    private fun drawn(data: ByteArray, records: List<Map<Int, Table>>): Drawn {
        var right = 0
        var bottom = 0
        val atOrigin = mutableSetOf<ScreenSize>()
        for (tables in records) {
            val elements = tables[0] ?: continue
            val images = tables[2] ?: continue
            val sizes = HashMap<Int, Pair<Int, Int>>()
            for (k in 0 until images.count) {
                val entry = images.at + 16 * k
                imageSize(data, u32(data, entry + 8).toInt())?.let { sizes[u16(data, entry)] = it }
            }
            for (k in 0 until elements.count) {
                val at = u32(data, elements.at + 16 * k + 8).toInt()
                if (at < 0 || at > data.size - BASE_ELEMENT) continue
                if (data[at + 3].toInt() != 2) continue
                val (w, h) = sizes[u16(data, at) or ((data[at + 2].toInt() and 0xFF) shl 16)] ?: continue
                val x = u16(data, at + 4)
                val y = u16(data, at + 6)
                right = maxOf(right, x + w)
                bottom = maxOf(bottom, y + h)
                if (x == 0 && y == 0) atOrigin += ScreenSize(w, h)
            }
        }
        return Drawn(right, bottom, atOrigin)
    }

    /** Width and height from the image block at [at], or null when there's no sane one there. */
    private fun imageSize(data: ByteArray, at: Int): Pair<Int, Int>? {
        if (at < 0 || at > data.size - IMAGE_HEADER) return null
        val w = u16(data, at + 4)
        val h = u16(data, at + 6)
        return if (w in 1..MAX_SIDE && h in 1..MAX_SIDE) w to h else null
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

    /**
     * Reads manifest.json from an .rpk (a zip); null when it isn't one, lacks the required keys, or
     * the manifest unpacks to more than [MAX_ICON_BYTES], so a small file can't fill memory.
     */
    public fun app(data: ByteArray): AppFile? = runCatching {
        val manifest = zipEntry(data, "manifest.json") ?: return null
        val json = Json.obj(manifest.toString(Charsets.UTF_8).trimStart('\uFEFF')) ?: return null
        val pkg = json["package"] as? String ?: return null
        AppFile(
            packageName = pkg,
            name = json["name"] as? String ?: pkg,
            versionName = json["versionName"]?.toString().orEmpty(),
            versionCode = (json["versionCode"] as? Number)?.toInt() ?: 1,
        )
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

    /**
     * Bytes of the zip entry [name] (leading slashes ignored); null when missing, over
     * [MAX_ICON_BYTES], or when the entries before it unpack to more than [MAX_UNPACKED] bytes.
     */
    private fun zipEntry(data: ByteArray, name: String): ByteArray? = ZipInputStream(ByteArrayInputStream(data)).use { zip ->
        val buf = ByteArray(8192)
        var skipped = 0L
        while (true) {
            val e = zip.nextEntry ?: return null
            if (e.name.trimStart('/') == name) {
                if (e.isDirectory) return null
                break
            }
            // Skipping an entry unpacks it; count that, so a zip bomb ends here.
            while (true) {
                val n = zip.read(buf)
                if (n < 0) break
                skipped += n
                if (skipped > MAX_UNPACKED) return null
            }
        }
        val out = java.io.ByteArrayOutputStream()
        while (true) {
            val n = zip.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > MAX_ICON_BYTES) return null
        }
        out.toByteArray()
    }

    /** Cap on what the entries before the one wanted may unpack to. */
    private const val MAX_UNPACKED = 64L * 1024 * 1024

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
    private const val FACE_HEADER_V3 = 0x68
    private const val NAMED_BLOCK = 0x48
    private const val MAX_FACES = 64
    private const val MAX_COLOUR_BYTES = 1024L
    private const val MAX_ENTRIES = 65536L
    private const val IMAGE_HEADER = 12
    private const val BASE_ELEMENT = 8
    private const val MAX_SIDE = 2048

    /** Pixels a preview may run over the screen before it counts as bigger. */
    private const val SLACK_PX = 2

    /** How far a preview's width over height may stray from the screen's; capsule bands, rectangles and round watches are further apart. */
    private const val SHAPE_TOLERANCE = 1.15f

    /** How far past an edge a picture may reach; faces made for the screen stay well within this. */
    private const val PAST_EDGE = 1.25f

    /** A picture at the top left this big, in both directions, is a background, not a corner detail. */
    private const val BACKGROUND_SHARE = 0.75f

    /** The screens faces are built for, one build each. */
    private val FACE_SCREENS: Set<ScreenSize> by lazy { DeviceRegistry.all.filter { it.faceTarget != null }.mapNotNullTo(mutableSetOf()) { it.screen } }

    private fun u16(b: ByteArray, at: Int): Int = (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8)

    private fun u32(b: ByteArray, at: Int): Long = (u16(b, at) or (u16(b, at + 2) shl 16)).toLong() and 0xFFFFFFFFL
}
