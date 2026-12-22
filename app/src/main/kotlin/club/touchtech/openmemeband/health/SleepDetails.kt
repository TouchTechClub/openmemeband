package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.NightlyHrv
import kotlin.math.roundToInt

/**
 * The band's own nightly HRV summary (from all-day sleep v6) ready for display, with invalid or
 * contradictory bounds dropped so partial band data never breaks the card.
 */
data class BandHrvSummary(
    /** The night's figure in ms: the band's average, falling back to median when average is absent. */
    val value: Int?,
    val min: Int?,
    val max: Int?,
    val baselineMin: Int?,
    val baselineMax: Int?,
    val position: NightlyHrv.Position?,
) {
    val hasBaseline: Boolean get() = baselineMin != null && baselineMax != null
    val hasRange: Boolean get() = min != null && max != null
    val isEmpty: Boolean get() = value == null && !hasBaseline
}

/** Normalized 0..1 positions for drawing a value against a personal baseline range bar. */
data class BaselineBar(val bandStart: Float, val bandEnd: Float, val marker: Float)

/** Validated sleep timing/efficiency details and band HRV for one stored sleep session. */
data class ResolvedSleepDetails(
    val efficiencyPct: Int? = null,
    val fallAsleepSec: Int? = null,
    val inBedSec: Int? = null,
    val bedTime: Long? = null,
    val outOfBedTime: Long? = null,
    val bandHrv: BandHrvSummary? = null,
) {
    val hasTimingOrEfficiency: Boolean
        get() = efficiencyPct != null || fallAsleepSec != null || inBedSec != null || bedTime != null || outOfBedTime != null

    /** True when the band provided separate time-in-bed or in/out-of-bed times distinct from sleep start/end. */
    val hasDedicatedBedWindow: Boolean
        get() = inBedSec != null || bedTime != null || outOfBedTime != null
}

/**
 * Validates, derives and merges the extra sleep fields from all-day sleep v5/v6 files so missing
 * or partial band data is handled consistently across storage, backfill and the Sleep view.
 */
object SleepDetails {
    /** How far outside the sleep session [start, end] a band's bed or out-of-bed time may still sit. */
    private const val BED_MARGIN_S = 12 * 3600L
    private const val MAX_DURATION_S = 86_400

    fun hasAnyDetails(s: HealthStore.Sleep): Boolean =
        s.efficiencyPct != null ||
            s.fallAsleepSec != null ||
            s.inBedSec != null ||
            s.bedTime != null ||
            s.outOfBedTime != null ||
            s.bandHrvAvg != null ||
            s.bandHrvMedian != null ||
            s.bandHrvMin != null ||
            s.bandHrvMax != null ||
            s.bandHrvBaselineMin != null ||
            s.bandHrvBaselineMax != null

    /** Fills only the null v5/v6 detail columns on [primary] from [fallback]. */
    fun mergeDetails(primary: HealthStore.Sleep, fallback: HealthStore.Sleep): HealthStore.Sleep = primary.copy(
        efficiencyPct = primary.efficiencyPct ?: fallback.efficiencyPct,
        fallAsleepSec = primary.fallAsleepSec ?: fallback.fallAsleepSec,
        inBedSec = primary.inBedSec ?: fallback.inBedSec,
        bedTime = primary.bedTime ?: fallback.bedTime,
        outOfBedTime = primary.outOfBedTime ?: fallback.outOfBedTime,
        bandHrvAvg = primary.bandHrvAvg ?: fallback.bandHrvAvg,
        bandHrvMedian = primary.bandHrvMedian ?: fallback.bandHrvMedian,
        bandHrvMin = primary.bandHrvMin ?: fallback.bandHrvMin,
        bandHrvMax = primary.bandHrvMax ?: fallback.bandHrvMax,
        bandHrvBaselineMin = primary.bandHrvBaselineMin ?: fallback.bandHrvBaselineMin,
        bandHrvBaselineMax = primary.bandHrvBaselineMax ?: fallback.bandHrvBaselineMax,
    )

    /**
     * Resolves displayable sleep details from [sleep] and its [asleepMin].
     *
     * Never fabricates metrics when the band sent no v5/v6 fields. When partial v5 fields arrive,
     * derives time in bed from valid in/out-of-bed times and efficiency from asleep ÷ time in bed.
     */
    fun resolve(sleep: HealthStore.Sleep, asleepMin: Int): ResolvedSleepDetails {
        val windowStart = sleep.start - BED_MARGIN_S
        val windowEnd = sleep.end + BED_MARGIN_S
        val rawBed = sleep.bedTime?.takeIf { it in windowStart..windowEnd }
        val rawOut = sleep.outOfBedTime?.takeIf { it in windowStart..windowEnd }
        val (bedTime, outOfBedTime) = if (rawBed != null && rawOut != null && rawOut < rawBed) {
            null to null
        } else {
            rawBed to rawOut
        }
        val derivedInBed = if (bedTime != null && outOfBedTime != null) {
            (outOfBedTime - bedTime).takeIf { it in 1 until MAX_DURATION_S }?.toInt()
        } else {
            null
        }
        val inBedSec = sleep.inBedSec?.takeIf { it in 1 until MAX_DURATION_S } ?: derivedInBed
        val fallAsleepSec = sleep.fallAsleepSec?.takeIf { it in 0 until MAX_DURATION_S }
        val efficiencyPct = sleep.efficiencyPct?.takeIf { it in 1..100 }
            ?: if (inBedSec != null && asleepMin > 0) {
                (asleepMin * 6000.0 / inBedSec).roundToInt().coerceIn(1, 100)
            } else {
                null
            }
        val bandHrv = if (sleep.nap) null else resolveBandHrv(sleep)
        return ResolvedSleepDetails(
            efficiencyPct = efficiencyPct,
            fallAsleepSec = fallAsleepSec,
            inBedSec = inBedSec,
            bedTime = bedTime,
            outOfBedTime = outOfBedTime,
            bandHrv = bandHrv,
        )
    }

    private fun resolveBandHrv(s: HealthStore.Sleep): BandHrvSummary? {
        val value = (s.bandHrvAvg?.takeIf { it > 0 } ?: s.bandHrvMedian?.takeIf { it > 0 })
        val rawMin = s.bandHrvMin?.takeIf { it > 0 }
        val rawMax = s.bandHrvMax?.takeIf { it > 0 }
        val (min, max) = if (rawMin != null && rawMax != null && rawMin <= rawMax) rawMin to rawMax else null to null
        val rawBaseMin = s.bandHrvBaselineMin?.takeIf { it > 0 }
        val rawBaseMax = s.bandHrvBaselineMax?.takeIf { it > 0 }
        val (baseMin, baseMax) = if (rawBaseMin != null && rawBaseMax != null && rawBaseMin <= rawBaseMax) {
            rawBaseMin to rawBaseMax
        } else {
            null to null
        }
        val position = if (value != null && baseMin != null && baseMax != null) {
            when {
                value < baseMin -> NightlyHrv.Position.BELOW
                value > baseMax -> NightlyHrv.Position.ABOVE
                else -> NightlyHrv.Position.WITHIN
            }
        } else {
            null
        }
        return BandHrvSummary(value, min, max, baseMin, baseMax, position).takeIf { !it.isEmpty }
    }

    /** Rounds a positive time-in-bed duration in seconds to whole minutes (at least 1 minute). */
    fun inBedMinutes(seconds: Int): Int = (seconds / 60.0).roundToInt().coerceAtLeast(1)

    /**
     * Normalized 0..1 positions for a personal baseline bar, with padding so both the baseline band
     * and out-of-range markers sit clearly inside the track. Null when bounds are invalid.
     */
    fun baselineBarPositions(value: Int, baselineMin: Int, baselineMax: Int): BaselineBar? {
        if (baselineMin <= 0 || baselineMax < baselineMin || value <= 0) return null
        val span = (baselineMax - baselineMin).coerceAtLeast(10)
        val pad = maxOf(span * 0.6f, 8f)
        val lo = minOf(baselineMin.toFloat(), value.toFloat()) - pad
        val hi = maxOf(baselineMax.toFloat(), value.toFloat()) + pad
        val range = (hi - lo).coerceAtLeast(1f)
        val start = ((baselineMin - lo) / range).coerceIn(0f, 1f)
        val end = ((baselineMax - lo) / range).coerceIn(start, 1f)
        val marker = ((value - lo) / range).coerceIn(0f, 1f)
        return BaselineBar(start, end, marker)
    }
}
