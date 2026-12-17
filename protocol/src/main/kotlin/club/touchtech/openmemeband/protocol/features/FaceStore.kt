package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.mifitness.Json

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

    /** Of [olderIds] (a face's older versions), those on [band] that can go once the new version is current. */
    public fun oldVersionsToRemove(olderIds: Collection<String>, band: List<WatchFace>): List<String> =
        band.filter { it.id in olderIds && it.canRemove && !it.current }.map { it.id }
}
