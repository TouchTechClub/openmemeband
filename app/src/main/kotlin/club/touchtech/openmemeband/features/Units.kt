package club.touchtech.openmemeband.features

import java.util.Locale
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Display unit system across the app; storage, wire protocol and Health Connect stay metric. */
enum class UnitSystem {
    METRIC,
    IMPERIAL,
    ;

    companion object {
        fun parse(raw: String?): UnitSystem = raw?.let { runCatching { valueOf(it) }.getOrNull() } ?: METRIC
    }
}

/** Active display units: distance/height/weight follow [system]; temperature follows [fahrenheit]. */
data class UnitPrefs(
    val system: UnitSystem = UnitSystem.METRIC,
    val fahrenheit: Boolean = false,
) {
    val imperial: Boolean get() = system == UnitSystem.IMPERIAL
}

/**
 * Conversions and numeric formatting between canonical metric storage and [UnitSystem] display.
 * Pure Kotlin so it can be tested directly on the JVM without Android dependencies.
 */
object Units {
    const val METRES_PER_MILE: Double = 1609.344
    const val METRES_PER_FOOT: Double = 0.3048
    const val CM_PER_INCH: Double = 2.54
    const val INCHES_PER_FOOT: Int = 12
    const val LB_PER_KG: Double = 2.20462262185
    const val KG_PER_LB: Double = 0.45359237

    const val MIN_HEIGHT_CM: Int = 100
    const val MAX_HEIGHT_CM: Int = 250
    const val MIN_WEIGHT_KG: Float = 20f
    const val MAX_WEIGHT_KG: Float = 300f

    /** Converts metres to kilometres (metric) or miles (imperial). */
    fun metresToDistance(metres: Double, system: UnitSystem): Double =
        if (system == UnitSystem.IMPERIAL) metres / METRES_PER_MILE else metres / 1000.0

    /** Formats metres as kilometres or miles with [decimals] fractional digits in [locale]. */
    fun formatDistance(metres: Int, system: UnitSystem, decimals: Int = 1, locale: Locale = Locale.getDefault()): String =
        String.format(locale, "%.${decimals}f", metresToDistance(metres.toDouble(), system))

    /** Exact goal distance in metres for a whole-unit daily distance goal authored in [goalUnit]. */
    fun distanceGoalExactMetres(target: Int, goalUnit: UnitSystem): Double =
        if (goalUnit == UnitSystem.IMPERIAL) target * METRES_PER_MILE else target * 1000.0

    /**
     * Whole-metre threshold that a day's integer metre total must reach to meet a distance goal.
     * Uses [ceil] so `distanceM >= distanceGoalMetres(t, u)` matches `distanceM >= distanceGoalExactMetres(t, u)`
     * for every whole-metre count.
     */
    fun distanceGoalMetres(target: Int, goalUnit: UnitSystem): Int =
        if (goalUnit == UnitSystem.IMPERIAL) ceil(target * METRES_PER_MILE).toInt() else target * 1000

    /** Target value of a distance goal expressed in [displaySystem] (e.g. a 4 km goal shown in miles -> ~2.49). */
    fun distanceGoalTarget(target: Int, goalUnit: UnitSystem, displaySystem: UnitSystem): Double =
        if (goalUnit == displaySystem) {
            target.toDouble()
        } else {
            metresToDistance(distanceGoalExactMetres(target, goalUnit), displaySystem)
        }

    /** Formats a distance goal's target in [displaySystem], dropping a trailing ".0". */
    fun formatDistanceGoal(
        target: Int,
        goalUnit: UnitSystem,
        displaySystem: UnitSystem,
        locale: Locale = Locale.getDefault(),
    ): String {
        if (goalUnit == displaySystem) return String.format(locale, "%d", target)
        val tenths = (distanceGoalTarget(target, goalUnit, displaySystem) * 10.0).roundToInt()
        return if (tenths % 10 == 0) String.format(locale, "%d", tenths / 10) else String.format(locale, "%.1f", tenths / 10.0)
    }

    /** Converts a whole-unit daily distance goal to the nearest integer in [to] (used to seed the stepper). */
    fun convertDistanceGoal(target: Int, from: UnitSystem, to: UnitSystem, min: Int, max: Int): Int {
        if (from == to) return target.coerceIn(min, max)
        return distanceGoalTarget(target, from, to).roundToInt().coerceIn(min, max)
    }

    /** Distance of one workout split in metres (1 km or 1 mi). */
    fun splitLengthMetres(system: UnitSystem): Double =
        if (system == UnitSystem.IMPERIAL) METRES_PER_MILE else 1000.0

    /** Converts metres to feet. */
    fun metresToFeet(metres: Double): Double = metres / METRES_PER_FOOT

    /** Converts elevation in metres to rounded metres or feet. */
    fun elevation(metres: Int, system: UnitSystem): Int =
        if (system == UnitSystem.IMPERIAL) metresToFeet(metres.toDouble()).roundToInt() else metres

    /** Converts stride length in metres to metres or feet. */
    fun stride(metres: Double, system: UnitSystem): Double =
        if (system == UnitSystem.IMPERIAL) metresToFeet(metres) else metres

    /** Formats stride length with two decimals in metres or feet. */
    fun formatStride(metres: Double, system: UnitSystem, locale: Locale = Locale.getDefault()): String =
        String.format(locale, "%.2f", stride(metres, system))

    /** Converts pace in seconds per km to seconds per km or seconds per mile. */
    fun paceSeconds(secondsPerKm: Int, system: UnitSystem): Int =
        if (system == UnitSystem.IMPERIAL) (secondsPerKm * (METRES_PER_MILE / 1000.0)).roundToInt() else secondsPerKm

    /** Formats a pace already in seconds per display unit ("5:31"). */
    fun formatPace(secondsPerUnit: Int, locale: Locale = Locale.getDefault()): String =
        String.format(locale, "%d:%02d", secondsPerUnit / 60, secondsPerUnit % 60)

    /** Converts canonical seconds-per-km pace and formats it for [system]. */
    fun formatPaceFromKm(secondsPerKm: Int, system: UnitSystem, locale: Locale = Locale.getDefault()): String =
        formatPace(paceSeconds(secondsPerKm, system), locale)

    /** Converts Celsius to Fahrenheit. */
    fun celsiusToFahrenheit(celsius: Double): Double = celsius * 9.0 / 5.0 + 32.0

    /** Converts an integer Celsius temperature to rounded °C or °F. */
    fun temperatureInt(celsius: Int, fahrenheit: Boolean): Int =
        if (fahrenheit) celsiusToFahrenheit(celsius.toDouble()).roundToInt() else celsius

    /** Formats a Celsius temperature with one decimal in °C or °F (avoiding "-0.0"). */
    fun formatTemperature(celsius: Double, fahrenheit: Boolean, locale: Locale = Locale.getDefault()): String {
        val value = if (fahrenheit) celsiusToFahrenheit(celsius) else celsius
        val tenths = (value * 10.0).roundToInt()
        return String.format(locale, "%.1f", if (tenths == 0) 0.0 else tenths / 10.0)
    }

    /** Converts height in centimetres to whole feet and inches (0..11). */
    fun cmToFeetInches(cm: Int): Pair<Int, Int> {
        val totalInches = (cm / CM_PER_INCH).roundToInt()
        return (totalInches / INCHES_PER_FOOT) to (totalInches % INCHES_PER_FOOT)
    }

    /** Converts feet and inches to rounded centimetres. */
    fun feetInchesToCm(feet: Int, inches: Int): Int =
        ((feet * INCHES_PER_FOOT + inches) * CM_PER_INCH).roundToInt()

    /** Converts weight in kilograms to pounds. */
    fun kgToLb(kg: Float): Double = kg.toDouble() * LB_PER_KG

    /** Converts weight in pounds to kilograms. */
    fun lbToKg(lb: Double): Float = (lb * KG_PER_LB).toFloat()

    /** Formats a canonical kg weight as kg or lb, dropping a trailing ".0". */
    fun formatWeightValue(kg: Float, system: UnitSystem, locale: Locale = Locale.getDefault()): String {
        val value = if (system == UnitSystem.IMPERIAL) kgToLb(kg) else kg.toDouble()
        val tenths = (value * 10.0).roundToInt()
        return if (tenths % 10 == 0) String.format(locale, "%d", tenths / 10) else String.format(locale, "%.1f", tenths / 10.0)
    }

    /**
     * Parses profile height input back to canonical cm, preserving [originalCm] verbatim when
     * [unchanged] is true so editing unrelated profile fields never causes imperial rounding drift
     * or rejects valid boundary heights (e.g. 100 cm -> 3′ 3″).
     */
    fun parseProfileHeightCm(
        imperial: Boolean,
        cmText: String,
        feetText: String,
        inchesText: String,
        unchanged: Boolean,
        originalCm: Int?,
    ): Int? {
        if (unchanged && originalCm != null && originalCm in MIN_HEIGHT_CM..MAX_HEIGHT_CM) return originalCm
        return if (imperial) {
            val ft = feetText.trim().toIntOrNull()
            val inch = if (inchesText.isBlank()) 0 else inchesText.trim().toIntOrNull()
            if (ft != null && inch != null && inch in 0..11) {
                feetInchesToCm(ft, inch).takeIf { it in MIN_HEIGHT_CM..MAX_HEIGHT_CM }
            } else {
                null
            }
        } else {
            cmText.trim().toIntOrNull()?.takeIf { it in MIN_HEIGHT_CM..MAX_HEIGHT_CM }
        }
    }

    /**
     * Parses profile weight input back to canonical kg, preserving [originalKg] verbatim when
     * [unchanged] is true so editing unrelated fields never causes lb/kg rounding drift or rejects
     * valid boundary weights (e.g. 300 kg -> 661.4 lb).
     */
    fun parseProfileWeightKg(
        imperial: Boolean,
        text: String,
        unchanged: Boolean,
        originalKg: Float?,
    ): Float? {
        if (unchanged && originalKg != null && originalKg in MIN_WEIGHT_KG..MAX_WEIGHT_KG) return originalKg
        return text.trim().replace(',', '.').toFloatOrNull()?.let { raw ->
            val kg = if (imperial) lbToKg(raw.toDouble()) else raw
            kg.takeIf { it in MIN_WEIGHT_KG..MAX_WEIGHT_KG }
        }
    }
}
