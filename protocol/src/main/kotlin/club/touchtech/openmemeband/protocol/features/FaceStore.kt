package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.mifitness.Json

/** One face in the community store's catalogue (docs/community-store.md §4, `GET /v1/index`). */
public data class StoreFace(
    val slug: String,
    val name: String,
    val description: String,
    val authorId: String,
    val authorName: String,
    val tags: List<String>,
    val license: String,
    val featured: Boolean,
    val version: String,
    val versionId: String,
    /** The 9-digit face ID this version has on the band. */
    val bandId: String,
    /** Face IDs of this face's older versions; one of them on the band means an update is waiting. */
    val previousBandIds: List<String>,
    val styles: List<String>,
    val hasAod: Boolean,
    val size: Long,
    val sha256: String,
    val file: String,
    val previews: List<String>,
    val aodPreview: String?,
    val publishedAt: String,
    val updatedAt: String,
)

public data class StoreCatalog(val generatedAt: String, val faces: List<StoreFace>)

/** How a store face relates to the faces on the band. */
public enum class StoreInstallState { NOT_INSTALLED, INSTALLED, UPDATE }

/** Why someone reports a face; the wire names are the API's. */
public enum class StoreReportReason(public val wire: String) {
    NSFW("nsfw"),
    HATE("hate"),
    VIOLENCE("violence"),
    IP_BRAND("ip_brand"),
    SPAM("spam"),
    BROKEN("broken"),
    OTHER("other"),
}

/** Reading the store's catalogue and matching it against the band. Pure; no network. */
public object FaceStore {
    public const val FORMAT_VERSION: Int = 1

    /** The longest report note we send. */
    public const val NOTE_MAX: Int = 500

    private val faceId = Regex("^[0-9]{9}$")
    private val hex64 = Regex("^[0-9a-fA-F]{64}$")

    /**
     * Parses `GET /v1/index`. Null when it isn't a catalogue this app understands (bad JSON or a
     * newer format). Faces with missing or unsafe fields are left out rather than failing the lot.
     */
    public fun parseIndex(text: String): StoreCatalog? {
        val root = Json.obj(text.trimStart('﻿')) ?: return null
        val format = (root["formatVersion"] as? Number)?.toInt() ?: return null
        if (format != FORMAT_VERSION) return null
        val faces = (root["faces"] as? List<*>).orEmpty().mapNotNull { face(it) }.distinctBy { it.slug }
        return StoreCatalog(root["generatedAt"] as? String ?: "", faces)
    }

    @Suppress("UNCHECKED_CAST")
    private fun face(any: Any?): StoreFace? {
        val o = any as? Map<String, Any?> ?: return null
        val slug = (o["slug"] as? String)?.takeIf { it.isNotBlank() } ?: return null
        val name = (o["name"] as? String)?.takeIf { it.isNotBlank() } ?: return null
        val bandId = (o["bandId"] as? String)?.takeIf { faceId.matches(it) } ?: return null
        val sha = (o["sha256"] as? String)?.takeIf { hex64.matches(it) }?.lowercase() ?: return null
        val file = (o["file"] as? String)?.takeIf(::isHttps) ?: return null
        val size = (o["size"] as? Number)?.toLong()?.takeIf { it in 1..BandFilesFormat.MAX_BYTES.toLong() } ?: return null
        val versionId = (o["versionId"] as? String)?.takeIf { it.isNotBlank() } ?: return null
        val author = o["author"] as? Map<String, Any?>
        return StoreFace(
            slug = slug,
            name = name,
            description = o["description"] as? String ?: "",
            authorId = author?.get("id") as? String ?: "",
            authorName = author?.get("name") as? String ?: "",
            tags = strings(o["tags"]),
            license = o["license"] as? String ?: "",
            featured = o["featured"] as? Boolean ?: false,
            version = o["version"] as? String ?: "",
            versionId = versionId,
            bandId = bandId,
            previousBandIds = strings(o["previousBandIds"]).filter { faceId.matches(it) && it != bandId },
            styles = strings(o["styles"]),
            hasAod = o["hasAod"] as? Boolean ?: false,
            size = size,
            sha256 = sha,
            file = file,
            previews = strings(o["previews"]).filter(::isHttps),
            aodPreview = (o["aodPreview"] as? String)?.takeIf(::isHttps),
            publishedAt = o["publishedAt"] as? String ?: "",
            updatedAt = o["updatedAt"] as? String ?: "",
        )
    }

    private fun strings(any: Any?): List<String> = (any as? List<*>).orEmpty().filterIsInstance<String>().filter { it.isNotBlank() }

    private fun isHttps(url: String): Boolean = url.startsWith("https://") && url.length > "https://".length

    /** Featured faces first, then the most recently updated. */
    public fun sorted(faces: List<StoreFace>): List<StoreFace> =
        faces.sortedWith(compareByDescending<StoreFace> { it.featured }.thenByDescending { it.updatedAt.ifEmpty { it.publishedAt } }.thenBy { it.name.lowercase() })

    /** Installed when this version is on the band; Update when only an older version is. */
    public fun state(face: StoreFace, onBand: Collection<String>): StoreInstallState = when {
        face.bandId in onBand -> StoreInstallState.INSTALLED
        face.previousBandIds.any { it in onBand } -> StoreInstallState.UPDATE
        else -> StoreInstallState.NOT_INSTALLED
    }

    /** Of [olderIds] (a face's older versions), those on [band] that can go once the new version is current. */
    public fun oldVersionsToRemove(olderIds: Collection<String>, band: List<WatchFace>): List<String> =
        band.filter { it.id in olderIds && it.canRemove && !it.current }.map { it.id }

    /** True when [query] (any case) is in the name, author, description or a tag, and [tag] (if any) is one of its tags. */
    public fun matches(face: StoreFace, query: String, tag: String?): Boolean {
        if (tag != null && face.tags.none { it.equals(tag, ignoreCase = true) }) return false
        val q = query.trim()
        if (q.isEmpty()) return true
        return face.name.contains(q, true) || face.authorName.contains(q, true) ||
            face.description.contains(q, true) || face.tags.any { it.contains(q, true) }
    }

    /** Tags across [faces], most used first; at most [limit]. */
    public fun topTags(faces: List<StoreFace>, limit: Int = 12): List<String> =
        faces.flatMap { f -> f.tags.map { it.lowercase() }.distinct() }
            .groupingBy { it }.eachCount()
            .entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .take(limit).map { it.key }

    /** The body of `POST /v1/reports`. */
    public fun reportBody(versionId: String, reason: StoreReportReason, note: String?): String {
        val n = note?.trim()?.take(NOTE_MAX)?.takeIf { it.isNotEmpty() }
        return buildString {
            append("{\"versionId\":").append(quote(versionId))
            append(",\"reason\":").append(quote(reason.wire))
            if (n != null) append(",\"note\":").append(quote(n))
            append('}')
        }
    }

    internal fun quote(s: String): String = buildString {
        append('"')
        for (c in s) {
            when {
                c == '"' -> append("\\\"")
                c == '\\' -> append("\\\\")
                c == '\n' -> append("\\n")
                c == '\r' -> append("\\r")
                c == '\t' -> append("\\t")
                c < ' ' -> append("\\u%04x".format(c.code))
                else -> append(c)
            }
        }
        append('"')
    }
}
