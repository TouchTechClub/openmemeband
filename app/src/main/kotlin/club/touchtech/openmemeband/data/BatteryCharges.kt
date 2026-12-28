package club.touchtech.openmemeband.data

/** One battery reading: [at] in seconds since 1970, and whether the band said it was charging (null when it didn't say). */
data class BatterySample(val at: Long, val level: Int, val charging: Boolean?)

/**
 * One time on the charger. It ended somewhere from [earliestEnd] to [latestEnd]: the last reading
 * that was still part of it, and the first one after it.
 */
data class Charge(
    val start: Long,
    /** The level before and after; null when only the band's word for the charge is known. */
    val from: Int?,
    val to: Int?,
    val earliestEnd: Long,
    val latestEnd: Long,
    /** Still on the charger at the last reading. */
    val ongoing: Boolean = false,
    /** Only roughly known when it ended: the phone wasn't getting readings at the time. */
    val about: Boolean = latestEnd - earliestEnd > BatteryCharges.WATCHED_S,
) {
    val end: Long get() = if (about) (earliestEnd + latestEnd) / 2 else latestEnd
}

/** The part of the history a graph covers, [from] to [to]. */
data class BatterySpan(
    val from: Long,
    val to: Long,
    /** Readings to draw as solid lines; between two runs the band wasn't connected. */
    val runs: List<List<BatterySample>>,
    val charging: List<LongRange>,
)

/** Works out charges and graphs from battery readings. Readings are always in time order. */
object BatteryCharges {
    /** Readings come every 15 minutes while connected; up to this far apart nothing was missed. */
    const val WATCHED_S = 20 * 60L

    /** Readings further apart than this are drawn as a gap. */
    const val GAP_S = 2 * 3600L

    const val DAY_S = 86_400L

    /** The level can wobble by a point or two on its own; a smaller rise than this isn't a charge. */
    private const val MIN_RISE = 3

    /** Two charges closer together than this are one: the band was moved, or a reading didn't rise. */
    private const val JOIN_S = 30 * 60L

    /** 2020: a band that has lost its clock says 1970. */
    private const val EARLIEST = 1_577_836_800L

    /** How far the band's clock may be ahead of the phone's. */
    private const val CLOCK_SLACK_S = 300L

    /** Every charge in [samples], oldest first: reported by the band, or a clear rise it said nothing about. */
    fun charges(samples: List<BatterySample>): List<Charge> {
        val found = ArrayList<Charge>()
        var i = 0
        while (i < samples.size) {
            val first = samples[i]
            var j = i
            if (first.charging == true) {
                while (j + 1 < samples.size && samples[j + 1].charging == true) j++
                val before = samples.getOrNull(i - 1)?.level
                val after = samples.getOrNull(j + 1)
                val from = minOf(first.level, before ?: first.level)
                val to = maxOf(samples[j].level, after?.level ?: 0)
                // A touch of the charger that added nothing isn't a charge, unless the band was full anyway.
                if (after == null || to > from || to >= 100) {
                    found += Charge(first.at, from, to, samples[j].at, after?.at ?: samples[j].at, ongoing = after == null)
                }
                i = j + 1
            } else {
                while (j + 1 < samples.size && samples[j + 1].charging != true && samples[j + 1].level > samples[j].level) j++
                if (samples[j].level - first.level >= MIN_RISE) {
                    found += Charge(first.at, first.level, samples[j].level, samples[j - 1].at, samples[j].at)
                }
                i = maxOf(j, i + 1)
            }
        }
        return found.fold(ArrayList<Charge>()) { joined, next ->
            val last = joined.lastOrNull()
            if (last != null && next.start - last.latestEnd <= JOIN_S && next.from != null && last.from != null) {
                joined[joined.lastIndex] = next.copy(start = last.start, from = minOf(last.from, next.from))
            } else {
                joined += next
            }
            joined
        }
    }

    /**
     * The charge under way when [chargingNow], else the last one that ended. [bandSays] is the
     * band's own last charge time: it fills in a charge the phone wasn't there to see, but never
     * replaces one it did, nor claims one at a time the readings show there was none.
     */
    fun last(history: List<BatterySample>, bandSays: Long?, chargingNow: Boolean, now: Long): Charge? {
        // Readings from the future were taken while the phone's clock was wrong.
        val samples = history.filter { it.at <= now + CLOCK_SLACK_S }
        val seen = charges(samples).lastOrNull()
        if (chargingNow) return seen?.takeIf { it.ongoing }
        // The readings stop while it was charging: it ended some time after the last one.
        val own = if (seen?.ongoing == true) seen.copy(ongoing = false, about = true) else seen
        val said = bandSays?.takeIf { it in EARLIEST..(now + CLOCK_SLACK_S) }?.coerceAtMost(now) ?: return own
        return when {
            own != null && !own.about -> if (said > own.latestEnd && !watched(samples, said)) ofBand(said) else own
            own != null && said in own.start..own.latestEnd -> own.copy(earliestEnd = said, latestEnd = said, about = false)
            own != null && said < own.start -> own
            watched(samples, said) -> own
            else -> ofBand(said)
        }
    }

    private fun ofBand(at: Long) = Charge(at, from = null, to = null, earliestEnd = at, latestEnd = at)

    /** Whether readings were coming in around [at], so a charge then would have shown. */
    private fun watched(samples: List<BatterySample>, at: Long): Boolean {
        val next = samples.indexOfFirst { it.at > at }
        if (next == 0 || samples.isEmpty()) return false
        val before = samples[if (next < 0) samples.lastIndex else next - 1].at
        return if (next < 0) at - before <= WATCHED_S else samples[next].at - before <= 2 * WATCHED_S
    }

    /** How many points have gone since [charge]; null when the level it reached isn't known. */
    fun usedSince(charge: Charge, samples: List<BatterySample>): Int? {
        val now = samples.lastOrNull()?.level ?: return null
        val top = charge.to ?: samples.firstOrNull { it.at >= charge.end && it.at - charge.end <= WATCHED_S }?.level ?: return null
        return (top - now).coerceAtLeast(0)
    }

    /** What the graph shows from [from] to [to]. */
    fun span(samples: List<BatterySample>, from: Long, to: Long): BatterySpan {
        val first = samples.indexOfFirst { it.at >= from }
        if (first < 0) return BatterySpan(from, to, emptyList(), emptyList())
        // One reading from before the start, so the line comes in from the edge.
        val lead = if (first > 0 && samples[first].at - samples[first - 1].at <= GAP_S) first - 1 else first
        val shown = samples.subList(lead, samples.size).filter { it.at <= to }
        val runs = ArrayList<MutableList<BatterySample>>()
        val charging = ArrayList<LongRange>()
        var since: Long? = null
        shown.forEachIndexed { i, s ->
            val previous = shown.getOrNull(i - 1)
            if (previous == null || s.at - previous.at > GAP_S) runs += mutableListOf(s) else runs.last() += s
            if (s.charging == true) {
                if (since == null) since = s.at
                val next = shown.getOrNull(i + 1)
                if (next?.charging != true) {
                    val end = if (next != null && next.at - s.at <= WATCHED_S) next.at else s.at
                    charging += (since ?: s.at)..end
                    since = null
                }
            }
        }
        return BatterySpan(from, to, runs.map(::thinned), charging)
    }

    /** Drops readings that repeat both neighbours: they add nothing to a line, or to stepping through it. */
    private fun thinned(run: List<BatterySample>): List<BatterySample> = run.filterIndexed { i, s ->
        val a = run.getOrNull(i - 1)
        val b = run.getOrNull(i + 1)
        a == null || b == null || a.level != s.level || b.level != s.level || a.charging != s.charging || b.charging != s.charging
    }
}
