package club.touchtech.openmemeband.features

import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.ui.today.GoalInputs
import club.touchtech.openmemeband.ui.trends.TrendDay
import club.touchtech.openmemeband.ui.trends.TrendPage
import club.touchtech.openmemeband.ui.trends.TrendRange
import club.touchtech.openmemeband.ui.trends.Trends
import club.touchtech.openmemeband.ui.trends.goalDays
import club.touchtech.openmemeband.ui.workouts.WorkoutsViewModel
import java.time.LocalDate
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class UnitsTest {

    @Test
    fun unitSystemParseFallsBackToMetric() {
        assertEquals(UnitSystem.METRIC, UnitSystem.parse(null))
        assertEquals(UnitSystem.METRIC, UnitSystem.parse(""))
        assertEquals(UnitSystem.METRIC, UnitSystem.parse("UNKNOWN"))
        assertEquals(UnitSystem.METRIC, UnitSystem.parse("METRIC"))
        assertEquals(UnitSystem.IMPERIAL, UnitSystem.parse("IMPERIAL"))
    }

    @Test
    fun distanceFormattingMetricAndImperial() {
        assertEquals("5.0", Units.formatDistance(5_000, UnitSystem.METRIC, 1, Locale.US))
        assertEquals("3.1", Units.formatDistance(5_000, UnitSystem.IMPERIAL, 1, Locale.US))
        assertEquals("1.00", Units.formatDistance(1_609, UnitSystem.IMPERIAL, 2, Locale.US))
        assertEquals("26.2", Units.formatDistance(42_195, UnitSystem.IMPERIAL, 1, Locale.US))
        // Respects locale decimal separator.
        assertEquals("5,0", Units.formatDistance(5_000, UnitSystem.METRIC, 1, Locale.GERMANY))
        assertEquals("3,1", Units.formatDistance(5_000, UnitSystem.IMPERIAL, 1, Locale.GERMANY))
    }

    @Test
    fun elevationAndStrideConversions() {
        assertEquals(150, Units.elevation(150, UnitSystem.METRIC))
        assertEquals(492, Units.elevation(150, UnitSystem.IMPERIAL))
        assertEquals("0.82", Units.formatStride(0.82, UnitSystem.METRIC, Locale.US))
        assertEquals("2.69", Units.formatStride(0.82, UnitSystem.IMPERIAL, Locale.US))
        assertEquals("2,69", Units.formatStride(0.82, UnitSystem.IMPERIAL, Locale.GERMANY))
    }

    @Test
    fun paceConversions() {
        assertEquals(300, Units.paceSeconds(300, UnitSystem.METRIC))
        assertEquals("5:00", Units.formatPaceFromKm(300, UnitSystem.METRIC, Locale.US))
        // 5:00 /km = 300 * 1.609344 = 482.80 s/mi -> 483 s/mi = 8:03 /mi.
        assertEquals(483, Units.paceSeconds(300, UnitSystem.IMPERIAL))
        assertEquals("8:03", Units.formatPaceFromKm(300, UnitSystem.IMPERIAL, Locale.US))
        // 4:00 /km = 240 * 1.609344 = 386.24 s/mi -> 386 s/mi = 6:26 /mi.
        assertEquals("6:26", Units.formatPaceFromKm(240, UnitSystem.IMPERIAL, Locale.US))
    }

    @Test
    fun temperatureConversions() {
        assertEquals(0, Units.temperatureInt(0, fahrenheit = false))
        assertEquals(32, Units.temperatureInt(0, fahrenheit = true))
        assertEquals(212, Units.temperatureInt(100, fahrenheit = true))
        assertEquals(-40, Units.temperatureInt(-40, fahrenheit = true))
        assertEquals(14, Units.temperatureInt(-10, fahrenheit = true))
        assertEquals(0, Units.temperatureInt(-18, fahrenheit = true))
        assertEquals(72, Units.temperatureInt(22, fahrenheit = true))

        assertEquals("36.5", Units.formatTemperature(36.5, fahrenheit = false, Locale.US))
        assertEquals("97.7", Units.formatTemperature(36.5, fahrenheit = true, Locale.US))
        assertEquals("97,7", Units.formatTemperature(36.5, fahrenheit = true, Locale.GERMANY))
        assertEquals("0.0", Units.formatTemperature(-17.8, fahrenheit = true, Locale.US))
    }

    @Test
    fun heightConversionsAndUnchangedPreservation() {
        assertEquals(5 to 10, Units.cmToFeetInches(178))
        assertEquals(6 to 0, Units.cmToFeetInches(183))
        assertEquals(5 to 0, Units.cmToFeetInches(152))
        assertEquals(178, Units.feetInchesToCm(5, 10))
        assertEquals(183, Units.feetInchesToCm(6, 0))
        // Inches must always normalize into 0..11 across the full valid range.
        for (cm in 100..250) {
            val (ft, inch) = Units.cmToFeetInches(cm)
            assertTrue(ft in 3..8, "Unexpected feet $ft for $cm cm")
            assertTrue(inch in 0..11, "Unexpected inches $inch for $cm cm")
            // Unchanged imperial editor fields must preserve exact cm (including 100 cm -> 3'3" and 179 cm -> 5'10").
            assertEquals(cm, Units.parseProfileHeightCm(imperial = true, cmText = "", feetText = ft.toString(), inchesText = inch.toString(), unchanged = true, originalCm = cm))
        }
        // Edited imperial inputs convert and validate boundaries.
        assertEquals(183, Units.parseProfileHeightCm(imperial = true, cmText = "", feetText = "6", inchesText = "", unchanged = false, originalCm = 178))
        assertNull(Units.parseProfileHeightCm(imperial = true, cmText = "", feetText = "5", inchesText = "12", unchanged = false, originalCm = 178))
        assertNull(Units.parseProfileHeightCm(imperial = true, cmText = "", feetText = "3", inchesText = "3", unchanged = false, originalCm = null))
    }

    @Test
    fun weightConversionsAndUnchangedPreservation() {
        assertEquals("74", Units.formatWeightValue(74f, UnitSystem.METRIC, Locale.US))
        assertEquals("74.5", Units.formatWeightValue(74.5f, UnitSystem.METRIC, Locale.US))
        assertEquals("74,5", Units.formatWeightValue(74.5f, UnitSystem.METRIC, Locale.GERMANY))
        assertEquals("163.1", Units.formatWeightValue(74f, UnitSystem.IMPERIAL, Locale.US))

        // Consistent locale numerals for both whole and fractional weights in non-Latin-digit locales.
        val ar = Locale.forLanguageTag("ar-EG")
        val arWhole = Units.formatWeightValue(74f, UnitSystem.METRIC, ar)
        val arFrac = Units.formatWeightValue(74.5f, UnitSystem.METRIC, ar)
        assertEquals(arWhole.first(), arFrac.first())

        // Exact lb -> kg -> lb round-trip drops trailing ".0".
        val kg = Units.lbToKg(160.0)
        assertEquals("160", Units.formatWeightValue(kg, UnitSystem.IMPERIAL, Locale.US))
        val kgHalf = Units.lbToKg(160.5)
        assertEquals("160.5", Units.formatWeightValue(kgHalf, UnitSystem.IMPERIAL, Locale.US))

        // Unchanged imperial weight preserves exact canonical kg (including 74 kg and 300 kg -> 661.4 lb).
        assertEquals(74f, Units.parseProfileWeightKg(imperial = true, text = "163.1", unchanged = true, originalKg = 74f))
        assertEquals(300f, Units.parseProfileWeightKg(imperial = true, text = "661.4", unchanged = true, originalKg = 300f))
        assertNull(Units.parseProfileWeightKg(imperial = true, text = "700", unchanged = false, originalKg = 74f))
    }

    @Test
    fun switchingUnitSystemIsNonDestructiveAndPreservesSameUnitTemperatureOverride() {
        // Switching units aligns fahrenheit without rewriting saved distance goals.
        val metricGoal1 = FeatureState(
            unitSystem = UnitSystem.METRIC,
            fahrenheit = false,
            dailyGoals = listOf(DailyGoal(GoalKind.STEPS, 10_000), DailyGoal(GoalKind.DISTANCE, 1)),
            distanceGoalUnit = UnitSystem.METRIC,
        )
        val imperial = metricGoal1.withUnitSystem(UnitSystem.IMPERIAL)
        assertEquals(UnitSystem.IMPERIAL, imperial.unitSystem)
        assertTrue(imperial.fahrenheit)
        assertEquals(metricGoal1.dailyGoals, imperial.dailyGoals)
        assertEquals(UnitSystem.METRIC, imperial.distanceGoalUnit)

        val backToMetric = imperial.withUnitSystem(UnitSystem.METRIC)
        assertEquals(UnitSystem.METRIC, backToMetric.unitSystem)
        assertFalse(backToMetric.fahrenheit)
        assertEquals(metricGoal1.dailyGoals, backToMetric.dailyGoals)

        // Reselecting the current unit system is a no-op so independent °F/°C overrides survive.
        val metricWithF = FeatureState(unitSystem = UnitSystem.METRIC, fahrenheit = true)
        assertEquals(metricWithF, metricWithF.withUnitSystem(UnitSystem.METRIC))
        val imperialWithC = FeatureState(unitSystem = UnitSystem.IMPERIAL, fahrenheit = false)
        assertEquals(imperialWithC, imperialWithC.withUnitSystem(UnitSystem.IMPERIAL))

        // Stepper seeding clamps cleanly at both bounds (1..50).
        assertEquals(1, Units.convertDistanceGoal(1, UnitSystem.METRIC, UnitSystem.IMPERIAL, GoalKind.DISTANCE.min, GoalKind.DISTANCE.max))
        assertEquals(50, Units.convertDistanceGoal(50, UnitSystem.IMPERIAL, UnitSystem.METRIC, GoalKind.DISTANCE.min, GoalKind.DISTANCE.max))

        // Cross-unit distance goal formatting converts cleanly without modifying stored target.
        assertEquals("2.5", Units.formatDistanceGoal(4, UnitSystem.METRIC, UnitSystem.IMPERIAL, Locale.US))
        assertEquals("80.5", Units.formatDistanceGoal(50, UnitSystem.IMPERIAL, UnitSystem.METRIC, Locale.US))
        assertEquals("3", Units.formatDistanceGoal(3, UnitSystem.IMPERIAL, UnitSystem.IMPERIAL, Locale.US))
    }

    @Test
    fun todayAndTrendsAgreeOnExactImperialGoalBoundaries() {
        val day = LocalDate.of(2026, 11, 20)
        fun trendPage(vararg metres: Int) = TrendPage(
            trends = Trends(
                TrendRange.WEEK,
                day,
                metres.mapIndexed { i, m ->
                    TrendDay(day.minusDays((metres.size - 1 - i).toLong()), steps = null, activeKcal = null, distanceM = m, restingHr = null, avgStress = null, avgSpo2 = null, sleepMin = null, deepMin = null, remMin = null)
                },
            ),
            workouts = List(metres.size) { 0 },
            standingHours = List(metres.size) { null },
            sleepScores = List(metres.size) { null },
            previousRestingHr = null,
        )

        // 1 mi = 1,609.344 m -> 1,609 m is not met; 1,610 m is met in BOTH Today and Trends.
        val goal1Mi = listOf(DailyGoal(GoalKind.DISTANCE, 1))
        val today1609 = GoalInputs(null, null, 0, null, null, distanceM = 1_609).progress(goal1Mi, UnitSystem.IMPERIAL, UnitSystem.IMPERIAL).single()
        val today1610 = GoalInputs(null, null, 0, null, null, distanceM = 1_610).progress(goal1Mi, UnitSystem.IMPERIAL, UnitSystem.IMPERIAL).single()
        assertFalse(today1609.met)
        assertTrue(today1610.met)
        assertEquals(listOf(false, true), goalDays(goal1Mi, trendPage(1_609, 1_610), UnitSystem.IMPERIAL).single().met)

        // 3 mi = 4,828.032 m -> 4,828 m is not met; 4,829 m is met in BOTH Today and Trends.
        val goal3Mi = listOf(DailyGoal(GoalKind.DISTANCE, 3))
        val today4828 = GoalInputs(null, null, 0, null, null, distanceM = 4_828).progress(goal3Mi, UnitSystem.IMPERIAL, UnitSystem.IMPERIAL).single()
        val today4829 = GoalInputs(null, null, 0, null, null, distanceM = 4_829).progress(goal3Mi, UnitSystem.IMPERIAL, UnitSystem.IMPERIAL).single()
        assertFalse(today4828.met)
        assertTrue(today4829.met)
        assertEquals(listOf(false, true), goalDays(goal3Mi, trendPage(4_828, 4_829), UnitSystem.IMPERIAL).single().met)
    }

    @Test
    fun workoutSplitsHandleUnitsBoundariesAndRemainderThresholds() {
        val degPerMetre = 180.0 / (Math.PI * 6_371_000.0)
        fun straightRoute(totalMetres: Double, speedMs: Double, stepSeconds: Int = 10): List<HealthStore.Point> {
            val totalSeconds = (totalMetres / speedMs).toInt()
            val times = (0 until totalSeconds step stepSeconds).toMutableList()
            times += totalSeconds
            return times.distinct().map { t ->
                val d = minOf(t * speedMs, totalMetres)
                HealthStore.Point(time = t.toLong(), lat = d * degPerMetre, lon = 0.0, alt = null, accuracy = null)
            }
        }

        // Shorter than one unit returns empty.
        assertTrue(WorkoutsViewModel.splits(straightRoute(950.0, 3.0), UnitSystem.METRIC).isEmpty())
        assertTrue(WorkoutsViewModel.splits(straightRoute(1_500.0, 3.0), UnitSystem.IMPERIAL).isEmpty())

        // Exact 1 km produces a single full split and no trailing remainder.
        val exactKm = WorkoutsViewModel.splits(straightRoute(1_000.0, 2.5), UnitSystem.METRIC)
        assertEquals(1, exactKm.size)
        assertTrue(exactKm.single().full)
        assertEquals(400, exactKm.single().paceS)

        // Metric remainder threshold is 50 m (5% of 1,000 m): 1,040 m drops remainder, 1,060 m keeps it.
        assertEquals(1, WorkoutsViewModel.splits(straightRoute(1_040.0, 2.5, stepSeconds = 4), UnitSystem.METRIC).size)
        val withMetricRem = WorkoutsViewModel.splits(straightRoute(1_060.0, 2.5, stepSeconds = 4), UnitSystem.METRIC)
        assertEquals(2, withMetricRem.size)
        assertFalse(withMetricRem.last().full)
        assertEquals(400, withMetricRem.last().paceS)

        // Imperial remainder threshold is ~80.47 m (5% of 1,609.344 m): 1,680 m drops remainder, 1,700 m keeps it.
        assertEquals(1, WorkoutsViewModel.splits(straightRoute(1_680.0, 2.5, stepSeconds = 4), UnitSystem.IMPERIAL).size)
        val withImperialRem = WorkoutsViewModel.splits(straightRoute(1_700.0, 2.5, stepSeconds = 4), UnitSystem.IMPERIAL)
        assertEquals(2, withImperialRem.size)
        assertFalse(withImperialRem.last().full)
        // Fractional elapsed seconds retained before pace calculation -> 1609.344 / 2.5 = 643.7 s/mi -> 644 s/mi.
        assertEquals(644, withImperialRem.first().paceS)
        assertEquals(644, withImperialRem.last().paceS)
    }
}
