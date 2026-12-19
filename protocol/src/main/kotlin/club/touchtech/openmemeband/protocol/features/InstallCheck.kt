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

    private fun installed(code: Int) = code == Watchfaces.RESULT_INSTALLED || code == Watchfaces.RESULT_INSTALLED_CURRENT
}
