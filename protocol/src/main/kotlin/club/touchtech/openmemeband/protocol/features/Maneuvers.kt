package club.touchtech.openmemeband.protocol.features

/**
 * Picks the Navigate band app's bundled maneuver icon (bandapp/nav/design/maneuvers.md) from a
 * Google Maps instruction, in English. Null when nothing matches: the band then draws the arrow
 * from Maps' own picture instead.
 */
public object Maneuvers {
    /** Highest exit number with its own numbered roundabout icon. */
    public const val MAX_EXIT: Int = 8

    /**
     * [leftHandTraffic]: roundabouts go clockwise, U-turns bear right and exits leave on the left
     * (India, the UK, Japan, …).
     */
    public fun match(instruction: String, leftHandTraffic: Boolean): String? {
        // Only the step at hand: "Turn left, then turn right" is a left turn.
        val s = instruction.lowercase().replace(Regex("\\s+"), " ").trim().split(THEN, limit = 2)[0]
        if (s.isEmpty()) return null
        val far = if (leftHandTraffic) "right" else "left"

        if (ROUNDABOUT.containsMatchIn(s)) return roundabout(s, if (leftHandTraffic) "cw" else "ccw")
        if (Regex("\\bdestination (is|will be)\\b|\\barrive (at|on)\\b|\\byou have (arrived|reached)\\b").containsMatchIn(s)) return "destination"
        if (Regex("^head\\b").containsMatchIn(s)) return "depart"
        if (Regex("\\bu-? ?turn\\b").containsMatchIn(s)) return "uturn-${sideWord(s) ?: far}"
        if (Regex("\\bmerge\\b").containsMatchIn(s)) return "merge"

        side(s, "\\bfork\\b")?.let { return "fork-$it" }
        if (Regex("\\bfork\\b").containsMatchIn(s)) return null
        if (Regex("\\b(take|use) (the )?(exit|ramp|slip road)\\b|\\bexit \\d+|\\btake exit\\b").containsMatchIn(s)) {
            // No side given: Maps' own arrow shows it better than a guess.
            return sideWord(s)?.let { "ramp-$it" }
        }
        Regex("\\bkeep (left|right)\\b").find(s)?.let { return "keep-${it.groupValues[1]}" }
        Regex("\\b(sharp|slight)(?:ly)? (left|right)\\b").find(s)?.let { return "${it.groupValues[1]}-${it.groupValues[2]}" }
        Regex("\\bturn (left|right)\\b").find(s)?.let { return "turn-${it.groupValues[1]}" }
        Regex("^(left|right)\\b").find(s)?.let { return "turn-${it.groupValues[1]}" }
        if (Regex("\\b(continue|go) straight\\b|^straight\\b|^continue (on|onto)\\b").containsMatchIn(s)) return "straight"
        return null
    }

    private fun roundabout(s: String, way: String): String? {
        Regex("\\b(\\d+)(?:st|nd|rd|th) exit\\b").find(s)?.let { m ->
            val n = m.groupValues[1].toInt()
            return if (n in 1..MAX_EXIT) "roundabout-$way-exit-$n" else null
        }
        Regex("\\b(first|second|third|fourth|fifth|sixth|seventh|eighth) exit\\b").find(s)?.let { m ->
            return "roundabout-$way-exit-${ORDINALS.indexOf(m.groupValues[1]) + 1}"
        }
        return when {
            Regex("\\bu-? ?turn\\b").containsMatchIn(s) -> "roundabout-$way-uturn"
            Regex("\\b(continue|go) straight\\b|\\bstraight (ahead|on)\\b").containsMatchIn(s) -> "roundabout-$way-straight"
            Regex("\\bturn left\\b").containsMatchIn(s) -> "roundabout-$way-left"
            Regex("\\bturn right\\b").containsMatchIn(s) -> "roundabout-$way-right"
            else -> null
        }
    }

    /** "keep left at the fork", "take the right fork", "at the fork, keep right". */
    private fun side(s: String, word: String): String? {
        if (!Regex(word).containsMatchIn(s)) return null
        return sideWord(s)
    }

    private fun sideWord(s: String): String? =
        Regex("\\b(left|right)\\b").find(s)?.groupValues?.get(1)

    private val THEN = Regex(",? (and )?then\\b")
    private val ROUNDABOUT = Regex("\\b(roundabout|traffic circle|rotary)\\b")
    private val ORDINALS = listOf("first", "second", "third", "fourth", "fifth", "sixth", "seventh", "eighth")

    /** Countries that drive on the left (ISO 3166 alpha-2). */
    public val LEFT_HAND_TRAFFIC: Set<String> = setOf(
        "AG", "AI", "AU", "BB", "BD", "BM", "BN", "BS", "BT", "BW", "CY", "DM", "FJ", "FK", "GB", "GD", "GG", "GY",
        "HK", "ID", "IE", "IM", "IN", "JE", "JM", "JP", "KE", "KI", "KN", "KY", "LC", "LK", "LS", "MO", "MS", "MT",
        "MU", "MV", "MW", "MY", "MZ", "NA", "NP", "NR", "NZ", "PG", "PK", "SB", "SC", "SG", "SR", "SZ", "TC", "TH",
        "TL", "TO", "TT", "TV", "TZ", "UG", "VC", "VG", "VI", "WS", "ZA", "ZM", "ZW",
    )
}
