package club.touchtech.openmemeband.protocol.activity

import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * A morning readiness score, 0–100: how recovered you look today compared with your own usual.
 * Written for this app from published ideas, not from any other app's formula:
 *
 * - **HRV against a personal baseline.** Last night's RMSSD on the log scale, as a z-score against
 *   the 30 nights before it; a drop below the usual range is the signal HRV-guided training acts on
 *   (Kiviniemi et al. 2007, Eur J Appl Physiol 101:743; Plews et al. 2013, Sports Med 43:773).
 *   It carries the most weight and is required: no baseline, no score.
 * - **Resting heart rate up** on your usual is a long-used, if noisier, marker of fatigue,
 *   illness or overreaching (Buchheit 2014, "Monitoring training status with HR measures",
 *   Front Physiol 5:73), so it weighs less.
 * - **Sleep**: the night's sleep score (duration, stages, wake-ups), as it is.
 * - **Recent training**: form (fitness − fatigue, Banister's model, see [FitnessFatigue]) as a share
 *   of fitness, the same acute-versus-chronic load idea as the acute:chronic workload ratio
 *   (Gabbett 2016, Br J Sports Med 50:273). Without settled form, the band's own recovery time
 *   left stands in for it.
 *
 * Each input becomes a 0–100 part; the score is their weighted average ([WEIGHT_HRV] etc.) over the
 * inputs there are, the weights re-normalised. The part that cost the most points gives the reason,
 * when it is low enough ([LOW_PART]) to be worth naming.
 */
public object Readiness {
    public const val WEIGHT_HRV: Int = 40
    public const val WEIGHT_SLEEP: Int = 25
    public const val WEIGHT_RESTING_HR: Int = 15
    public const val WEIGHT_LOAD: Int = 20

    /** Score at or above this is [Level.READY]; at or above [STEADY_FROM] is [Level.STEADY]. */
    public const val READY_FROM: Int = 70
    public const val STEADY_FROM: Int = 50

    /** A part below this can be named as the reason. */
    public const val LOW_PART: Int = 60

    /** Days of resting heart rate needed for its baseline (the 30 days before the morning). */
    public const val MIN_RESTING_DAYS: Int = 14

    /** Floors for the baselines' spread, so a run of near-identical days can't blow up a z-score. */
    public const val MIN_LOG_SD: Double = 0.03
    public const val MIN_RESTING_SD: Double = 1.0

    public enum class Factor { HRV, SLEEP, RESTING_HR, LOAD }

    public enum class Level { READY, STEADY, TAKE_IT_EASY }

    /** Resting heart rate's usual: mean and sample SD (bpm) over [days] days. */
    public data class RestingBaseline(val mean: Double, val sd: Double, val days: Int)

    /**
     * One morning's inputs. [hrvMs] is last night's RMSSD and [hrvBaseline] the usual from the
     * nights before ([NightlyHrv.baseline]); both are needed. [formShare] is form ÷ fitness at the
     * end of yesterday, only once [FitnessFatigue.zone] gives a zone; [recoveryHours] is the band's
     * recovery time still left, used only without [formShare].
     */
    public data class Inputs(
        val hrvMs: Double?,
        val hrvBaseline: NightlyHrv.Baseline?,
        val sleepScore: Int? = null,
        val restingHr: Int? = null,
        val restingBaseline: RestingBaseline? = null,
        val formShare: Double? = null,
        val recoveryHours: Double? = null,
    )

    /** One input's 0–100 part and its weight. */
    public data class Part(val factor: Factor, val score: Int, val weight: Int)

    /** [reason] is the part that cost the most points, or null when none is below [LOW_PART]. */
    public data class Score(val value: Int, val level: Level, val parts: List<Part>, val reason: Factor?)

    /** Null without last night's HRV and its baseline. */
    public fun score(inputs: Inputs): Score? {
        val hrv = inputs.hrvMs?.takeIf { it > 0 } ?: return null
        val baseline = inputs.hrvBaseline ?: return null
        val parts = buildList {
            add(Part(Factor.HRV, hrvPart(hrv, baseline), WEIGHT_HRV))
            inputs.sleepScore?.let { add(Part(Factor.SLEEP, sleepPart(it), WEIGHT_SLEEP)) }
            val rhr = inputs.restingHr
            val rb = inputs.restingBaseline
            if (rhr != null && rb != null) add(Part(Factor.RESTING_HR, restingPart(rhr, rb), WEIGHT_RESTING_HR))
            val load = inputs.formShare?.let(::formPart) ?: inputs.recoveryHours?.let(::recoveryPart)
            load?.let { add(Part(Factor.LOAD, it, WEIGHT_LOAD)) }
        }
        val value = (parts.sumOf { it.score * it.weight }.toDouble() / parts.sumOf { it.weight }).roundToInt()
        val reason = parts.filter { it.score < LOW_PART }.maxByOrNull { (100 - it.score) * it.weight }?.factor
        return Score(value, level(value), parts, reason)
    }

    public fun level(score: Int): Level = when {
        score >= READY_FROM -> Level.READY
        score >= STEADY_FROM -> Level.STEADY
        else -> Level.TAKE_IT_EASY
    }

    /**
     * How far [value] sits from the baseline's mean on the log scale, in SDs. [NightlyHrv.Baseline]
     * keeps exp(mean) and exp(mean + SD), so both come straight back.
     */
    public fun hrvZ(value: Double, baseline: NightlyHrv.Baseline): Double {
        val sd = (ln(baseline.high) - ln(baseline.typical)).coerceAtLeast(MIN_LOG_SD)
        return (ln(value) - ln(baseline.typical)) / sd
    }

    /** 75 at your usual, 25 points per SD: 50 at the bottom of the usual range, 0 three SDs under. */
    public fun hrvPart(value: Double, baseline: NightlyHrv.Baseline): Int = zPart(hrvZ(value, baseline))

    /** The same as [hrvPart] with the sign turned round: a higher resting heart rate is worse. */
    public fun restingPart(restingHr: Int, baseline: RestingBaseline): Int =
        zPart(-(restingHr - baseline.mean) / baseline.sd.coerceAtLeast(MIN_RESTING_SD))

    private fun zPart(z: Double): Int = (75 + 25 * z).roundToInt().coerceIn(0, 100)

    public fun sleepPart(sleepScore: Int): Int = sleepScore.coerceIn(0, 100)

    /**
     * 100 down to −10 % (fresh or training as usual), falling to 70 at −30 % (the edge of
     * [FitnessFatigue.Zone.OVERREACHING]) and to 0 at −60 %.
     */
    public fun formPart(share: Double): Int = when {
        share >= -0.10 -> 100.0
        share >= -0.30 -> 100 - (-0.10 - share) / 0.20 * 30
        else -> 70 - (-0.30 - share) / 0.30 * 70
    }.roundToInt().coerceIn(0, 100)

    /** 100 with nothing left, 0 with three days or more to go. */
    public fun recoveryPart(hoursLeft: Double): Int = (100 - hoursLeft.coerceAtLeast(0.0) / 72 * 100).roundToInt().coerceIn(0, 100)

    /** Mean and SD of resting heart rates, or null with fewer than [MIN_RESTING_DAYS]. */
    public fun restingBaseline(days: List<Int>): RestingBaseline? {
        val values = days.filter { it > 0 }
        if (values.size < MIN_RESTING_DAYS) return null
        val mean = values.average()
        val sd = sqrt(values.sumOf { (it - mean) * (it - mean) } / (values.size - 1))
        return RestingBaseline(mean, sd, values.size)
    }
}
