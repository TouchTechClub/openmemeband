package club.touchtech.openmemeband.protocol.features

/**
 * Whether a face or app install worked, from the band's result and the list read after it. A result
 * about this very file decides. A list can only take a positive result back when it is a whole,
 * current list read after the install: pass it as `after`, and null for anything else (no answer, an
 * error, a list cut short or made stale, or a read begun before the install). Without a result about
 * this file, only a list that shows a change from a known earlier list (`before`) counts.
 */
public object InstallCheck {
    public enum class Verdict {
        INSTALLED,

        /** The band's result says it failed; its code says why. */
        REFUSED,

        /** The list read after the install doesn't have it. */
        NOT_KEPT,

        /** The list read after the install has another version of it. */
        OTHER_VERSION,

        /** Nothing says either way. */
        UNCONFIRMED,
    }

    /**
     * The face [id]. [result] is the 4/5 that came, null when none did. One that names this face
     * decides; one that names no face may belong to another install, so it only counts when the list
     * agrees (a failure the list confirms, or an install the list shows as new).
     */
    public fun face(id: String, result: Incoming.FaceInstalled?, before: List<WatchFace>?, after: List<WatchFace>?): Verdict {
        val named = result?.takeIf { it.id == id }
        val anonymous = result?.takeIf { it.id.isEmpty() }
        val listed = after?.any { it.id == id }
        return when {
            named != null && !installed(named.code) -> Verdict.REFUSED
            listed == false -> if (anonymous != null && !installed(anonymous.code)) Verdict.REFUSED else Verdict.NOT_KEPT
            named != null -> Verdict.INSTALLED
            // No result about this face: only a face that wasn't in a known earlier list and is now.
            listed == true && before != null && before.none { it.id == id } -> Verdict.INSTALLED
            else -> Verdict.UNCONFIRMED
        }
    }

    /**
     * Whether the face [id] is the band's current one after a switch to it. The list read after the
     * switch decides (`after`, as above); without one, only the band's own yes ([confirmed]) counts.
     */
    public fun isCurrent(id: String, confirmed: Boolean, after: List<WatchFace>?): Boolean =
        after?.any { it.id == id && it.current } ?: confirmed

    /**
     * The quick app [packageName] at [versionCode]. [code] is the 20/2 result, null when none came; a
     * failure code always stands, whatever the list shows. Without a result, the list has to show a
     * change to the version sent from a known earlier list: the same version as before (a reinstall),
     * a list without versions, or no list before can't show one.
     */
    public fun app(packageName: String, versionCode: Int, code: Int?, before: List<BandApp>?, after: List<BandApp>?): Verdict {
        val now = after?.firstOrNull { it.packageName == packageName }
        val was = before?.firstOrNull { it.packageName == packageName }
        return when {
            code != null && code != QuickApps.INSTALL_OK -> Verdict.REFUSED
            after != null && now == null -> Verdict.NOT_KEPT
            now?.versionCode != null && now.versionCode != versionCode -> Verdict.OTHER_VERSION
            code == QuickApps.INSTALL_OK -> Verdict.INSTALLED
            now == null || before == null || now.versionCode != versionCode -> Verdict.UNCONFIRMED
            was == null || (was.versionCode != null && was.versionCode != versionCode) -> Verdict.INSTALLED
            else -> Verdict.UNCONFIRMED
        }
    }

    private fun installed(code: Int) = code == Watchfaces.RESULT_INSTALLED || code == Watchfaces.RESULT_INSTALLED_CURRENT
}
