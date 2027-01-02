package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.NightlyHrv
import club.touchtech.openmemeband.protocol.activity.SleepDays
import club.touchtech.openmemeband.protocol.mifitness.MiFitnessExport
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

/** Where a night's HRV, the usual range and the night's low to high sit on one scale, each 0..1. */
data class HrvScale(val marker: Float?, val baseline: Span?, val range: Span?) {
    data class Span(val start: Float, val end: Float)
}

/** Validated sleep timing/efficiency details and band HRV for one stored sleep session. */
data class ResolvedSleepDetails(
    val efficiencyPct: Int? = null,
    val fallAsleepSec: Int? = null,
    val inBedSec: Int? = null,
    val bedTime: Long? = null,
    val outOfBedTime: Long? = null,
    val bandHrv: BandHrvSummary? = null,
    val breathingRate: Double? = null,
    val breathingQuality: Int? = null,
) {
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
            s.bandHrvBaselineMax != null ||
            s.breathingRate != null ||
            s.breathingQuality != null

    /** Re-imports must preserve the session, stages and any details already measured. */
    internal fun mergeImport(old: HealthStore.Sleep, incoming: HealthStore.Sleep): HealthStore.Sleep {
        if (old.source != MiFitnessExport.SLEEP_SOURCE || old.start != incoming.start) return old
        val avg = old.bandHrvAvg ?: incoming.bandHrvAvg?.takeIf { it in (old.bandHrvMin ?: 5)..(old.bandHrvMax ?: 300) }
        return mergeDetails(old, incoming).copy(
            score = old.score ?: incoming.score,
            bandHrvAvg = avg,
            bandHrvMin = old.bandHrvMin ?: incoming.bandHrvMin?.takeIf { it <= (avg ?: old.bandHrvMax ?: 300) },
            bandHrvMax = old.bandHrvMax ?: incoming.bandHrvMax?.takeIf { it >= (avg ?: old.bandHrvMin ?: 5) },
            outOfBedTime = old.outOfBedTime ?: incoming.outOfBedTime?.takeIf { it in old.end..(old.end + BED_MARGIN_S) },
        )
    }

    /** Fills only the null sleep detail columns on [primary] from [fallback]. */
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
        breathingRate = primary.breathingRate ?: fallback.breathingRate,
        breathingQuality = primary.breathingQuality ?: fallback.breathingQuality,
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
        val bandHrv = if (SleepDays.isNap(sleep.nap, asleepMin)) null else resolveBandHrv(sleep)
        return ResolvedSleepDetails(
            efficiencyPct = efficiencyPct,
            fallAsleepSec = fallAsleepSec,
            inBedSec = inBedSec,
            bedTime = bedTime,
            outOfBedTime = outOfBedTime,
            bandHrv = bandHrv,
            breathingRate = sleep.breathingRate,
            breathingQuality = sleep.breathingQuality,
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

    /** Minutes in bed but not asleep; null when the time in bed is unknown or no longer than the sleep. */
    fun notAsleepMinutes(inBedSec: Int?, asleepMin: Int): Int? =
        inBedSec?.let { inBedMinutes(it) - asleepMin }?.takeIf { it > 0 && asleepMin > 0 }

    /**
     * What part of the sleep each of [deep], [light] and [rem] (minutes) makes up, in that order
     * and adding up to 1. Null when the band didn't stage the night.
     */
    fun stageShares(deep: Int?, light: Int?, rem: Int?): List<Float>? {
        val minutes = listOf(deep, light, rem).map { (it ?: 0).coerceAtLeast(0) }
        val total = minutes.sum()
        return if (total > 0) minutes.map { it / total.toFloat() } else null
    }

    /**
     * Places [value], the usual range [baseline] and the night's low to high [range] on one scale.
     *
     * With a [range] the scale runs exactly as far as the figures do. Without one it gets room at
     * both ends, so the usual range and a value outside it still read as part of something larger.
     * Null when there is nothing to compare the value with.
     */
    fun hrvScale(value: Int?, baseline: IntRange?, range: IntRange?): HrvScale? {
        val base = baseline?.takeIf { it.first > 0 && !it.isEmpty() }
        val night = range?.takeIf { it.first > 0 && !it.isEmpty() }
        val shown = value?.takeIf { it > 0 }
        if (base == null && night == null) return null
        val all = listOfNotNull(shown, base?.first, base?.last, night?.first, night?.last)
        val span = all.max() - all.min()
        val pad = if (night != null && span > 0) 0f else maxOf(span * 0.6f, 8f)
        val lo = all.min() - pad
        val width = span + 2 * pad
        fun at(v: Int) = ((v - lo) / width).coerceIn(0f, 1f)
        return HrvScale(
            marker = shown?.let(::at),
            baseline = base?.let { HrvScale.Span(at(it.first), at(it.last)) },
            range = night?.let { HrvScale.Span(at(it.first), at(it.last)) },
        )
    }
}
