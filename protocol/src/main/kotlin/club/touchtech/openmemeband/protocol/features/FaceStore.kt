package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.mifitness.Json
import java.net.URI
import java.net.URLDecoder

/** A face the store page asks the app to install through `OmbApp.install`. */
public data class StoreInstall(
    val slug: String,
    val versionId: String,
    /** The 9-digit face ID this version has on the band. */
    val bandId: String,
    /** Face IDs of this face's older versions, removed from the band once this one is current. */
    val previousBandIds: List<String>,
    val file: String,
    /** SHA-256 of [file], lowercase hex. Always given: the download is checked against it. */
    val sha256: String,
    val name: String,
    /**
     * The face build [file] is, e.g. `band-212x520`. Null from a store page older than face
     * builds, whose files are all `band-212x520`.
     */
    val target: String? = null,
) {
    /** The face build [file] is, taking a missing one as the only build there used to be. */
    val build: String get() = target ?: FaceStore.DEFAULT_TARGET
}

/** The store's install requests and matching them against the band. Pure; no network. */
public object FaceStore {
    private val faceId = Regex("^[0-9]{9}$")
    private val hex64 = Regex("^[0-9a-fA-F]{64}$")
    private val targetId = Regex("^[a-z0-9][a-z0-9-]{0,39}$")

    /** The build every face had before faces were built per device: Band 10 and 11. */
    public const val DEFAULT_TARGET: String = "band-212x520"

    /**
     * Parses an install request from the store page. Null when a field is missing or unsafe
     * (including a missing or malformed SHA-256), or when the file isn't served by https://[host]/.
     */
    public fun parseInstall(text: String, host: String): StoreInstall? {
        val o = Json.obj(text) ?: return null
        val slug = (o["slug"] as? String)?.takeIf { it.isNotBlank() } ?: return null
        val versionId = (o["versionId"] as? String)?.takeIf { it.isNotBlank() } ?: return null
        val bandId = (o["bandId"] as? String)?.takeIf { faceId.matches(it) } ?: return null
        val file = (o["file"] as? String)?.takeIf { it.startsWith("https://$host/") } ?: return null
        val sha = (o["sha256"] as? String)?.takeIf { hex64.matches(it) } ?: return null
        return StoreInstall(
            slug = slug,
            versionId = versionId,
            bandId = bandId,
            previousBandIds = (o["previousBandIds"] as? List<*>).orEmpty().filterIsInstance<String>().filter { faceId.matches(it) && it != bandId },
            file = file,
            sha256 = sha.lowercase(),
            name = (o["name"] as? String)?.takeIf { it.isNotBlank() } ?: slug,
            target = when (val t = o["target"]) {
                null -> null
                is String -> t.takeIf { targetId.matches(it) } ?: return null
                else -> return null
            },
        )
    }

    /**
     * The store page [link] opens, as a path with its query (`/faces/glacier?tab=new`), or null when
     * it isn't one. [link] is `https://[host]<path>` on the default port, or the fallback deep link
     * `openmemeband://store<path>`. Only `/`, `/faces/…` and `/u/…` are store pages. The path is
     * checked as the WebView will read it, after percent-decoding: a `.` or `..` segment, an empty
     * one, an encoded slash or backslash, or a control character makes it no page at all.
     */
    public fun storePage(link: String, host: String): String? {
        val uri = runCatching { URI(link.trim()) }.getOrNull() ?: return null
        val ours = when (uri.scheme?.lowercase()) {
            "https" -> uri.host.equals(host, ignoreCase = true) && (uri.port == -1 || uri.port == 443)
            DEEP_LINK_SCHEME -> uri.host.equals(DEEP_LINK_HOST, ignoreCase = true) && uri.port == -1
            else -> false
        }
        if (!ours || uri.rawUserInfo != null) return null
        val raw = uri.rawPath.orEmpty().ifEmpty { "/" }
        if (!isStorePath(raw)) return null
        return raw + uri.rawQuery?.let { "?$it" }.orEmpty()
    }

    /** Whether the raw (still percent-encoded) [path] is a store page; see [storePage]. */
    private fun isStorePath(path: String): Boolean {
        if (!path.startsWith("/") || ENCODED_SEPARATOR.containsMatchIn(path)) return false
        val decoded = runCatching { URLDecoder.decode(path.replace("+", "%2B"), "UTF-8") }.getOrNull() ?: return false
        if (decoded.any { it < ' ' || it == '\u007F' || it == '\\' }) return false
        if (decoded == "/") return true
        val segments = decoded.removePrefix("/").split('/')
        // A trailing slash is fine; an empty segment anywhere else isn't.
        val inner = if (segments.last().isEmpty()) segments.dropLast(1) else segments
        if (inner.any { it.isEmpty() || it == "." || it == ".." }) return false
        return decoded.startsWith("/faces/") || decoded.startsWith("/u/")
    }

    private const val DEEP_LINK_SCHEME = "openmemeband"
    private const val DEEP_LINK_HOST = "store"
    private val ENCODED_SEPARATOR = Regex("%(2[fF]|5[cC])")

    /** Of [olderIds] (a face's older versions), those on [band] that can go once the new version is current. */
    public fun oldVersionsToRemove(olderIds: Collection<String>, band: List<WatchFace>): List<String> =
        band.filter { it.id in olderIds && it.canRemove && !it.current }.map { it.id }
}
