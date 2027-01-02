package club.touchtech.openmemeband.ui.workouts

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.theme.Omb

/** How the band set its heart-rate zones (summary field 91). */
enum class ZoneMethod {
    /** % of max heart rate; the default. */
    MAX_HR,

    /** % of heart-rate reserve. */
    RESERVE,
    CUSTOM,
    LACTATE_THRESHOLD,
    ;

    companion object {
        fun of(code: Int?): ZoneMethod = when (code) {
            1 -> RESERVE
            2 -> CUSTOM
            3 -> LACTATE_THRESHOLD
            else -> MAX_HR
        }
    }
}

/** One zone; [index] 0 is the lowest (warm-up), 4 the highest. [high] null means open-ended. */
data class HeartZone(val index: Int, val seconds: Int, val low: Int?, val high: Int?)

/** Time in the five zones, lowest first, with where each zone starts. */
data class HeartZones(
    val method: ZoneMethod,
    val zones: List<HeartZone>,
    /** The band counted the times (and set the limits); else we counted them from the samples. */
    val fromBand: Boolean,
    /** Bpm where each zone above the lowest starts, for colouring the chart. */
    val thresholds: List<Int>?,
    val maxHr: Int?,
) {
    val totalSeconds: Int get() = zones.sumOf { it.seconds }
}

/**
 * Heart-rate zones. Zones are by % of max heart rate, max HR being the user's own
 * or 220 − age: warm-up ≥ 50 %, fat burning > 60 %, aerobic > 70 %, anaerobic > 80 %, extreme
 * > 90 %. When the band's summary carries its own zone times and limits (it may use heart-rate
 * reserve, custom or lactate-threshold zones), those win.
 * See docs/protocol/sport-types-and-hr-zones.md.
 */
object HeartZoneMath {
    const val COUNT = 5
    const val MAX_GAP_S = 30L

    /** All-day readings come about once a minute; a longer gap still counts only this much. */
    const val MINUTE_GAP_S = 90L

    /** The zone for [bpm] by % of [maxHr]: 0..4, or -1 below 50 %. */
    fun zoneOf(bpm: Int, maxHr: Int): Int {
        if (maxHr <= 0) return -1
        val percent = bpm * 100f / maxHr
        return when {
            percent > 90f -> 4
            percent > 80f -> 3
            percent > 70f -> 2
            percent > 60f -> 1
            percent >= 50f -> 0
            else -> -1
        }
    }

    /** The zone for [bpm] by the band's lower limits (lowest zone first): 0..4, or -1 below the first. */
    fun zoneOf(bpm: Int, lowerLimits: List<Int>): Int = lowerLimits.indexOfLast { bpm >= it }

    /** The bpm range of each zone for [maxHr], lowest first, both ends included. */
    fun ranges(maxHr: Int): List<IntRange> {
        fun at(f: Double) = (maxHr * f).toInt()
        return listOf(
            at(0.5)..at(0.6),
            at(0.6) + 1..at(0.7),
            at(0.7) + 1..at(0.8),
            at(0.8) + 1..at(0.9),
            at(0.9) + 1..maxHr,
        )
    }

    /** Seconds in each zone from (unix s, bpm) samples; a gap counts at most [maxGapS]. */
    fun seconds(hr: List<Pair<Long, Int>>, maxGapS: Long = MAX_GAP_S, zoneOf: (Int) -> Int): List<Int> {
        val out = IntArray(COUNT)
        hr.forEachIndexed { i, (t, bpm) ->
            val next = hr.getOrNull(i + 1)?.first ?: return@forEachIndexed
            val zone = zoneOf(bpm)
            if (zone in 0 until COUNT) out[zone] += (next - t).coerceIn(0, maxGapS).toInt()
        }
        return out.toList()
    }

    /**
     * The zones to show. [bandSeconds] and [bandLimits] come from the band's summary in its own
     * order (extreme first); [maxHr] is the profile's. Null when there is nothing to show.
     */
    fun build(
        bandSeconds: List<Int?>?,
        bandLimits: List<Int>?,
        methodCode: Int?,
        hr: List<Pair<Long, Int>>,
        maxHr: Int?,
        maxGapS: Long = MAX_GAP_S,
    ): HeartZones? {
        val method = ZoneMethod.of(methodCode)
        val limits = bandLimits?.takeIf { it.size == COUNT }?.reversed()?.takeIf { l -> l.zipWithNext().all { (a, b) -> a < b } }
        val band = bandSeconds?.filterNotNull()?.takeIf { it.size == COUNT }?.reversed()
        val seconds = band ?: when {
            hr.size < 2 -> null
            limits != null -> seconds(hr, maxGapS) { zoneOf(it, limits) }
            maxHr != null && maxHr > 0 -> seconds(hr, maxGapS) { zoneOf(it, maxHr) }
            else -> null
        }?.takeIf { it.sum() > 0 } ?: return null
        val bounds: List<Pair<Int?, Int?>> = when {
            limits != null -> limits.mapIndexed { i, low -> low to limits.getOrNull(i + 1)?.minus(1) }
            maxHr != null && maxHr > 0 && method == ZoneMethod.MAX_HR -> ranges(maxHr).map { it.first to it.last }
            else -> List(COUNT) { null to null }
        }
        val thresholds = when {
            limits != null -> limits.drop(1)
            maxHr != null && maxHr > 0 -> listOf(0.6, 0.7, 0.8, 0.9).map { (maxHr * it).toInt() }
            else -> null
        }
        return HeartZones(
            method = method,
            zones = seconds.mapIndexed { i, s -> HeartZone(i, s, bounds[i].first, bounds[i].second) },
            fromBand = band != null,
            thresholds = thresholds,
            maxHr = maxHr,
        )
    }
}

/** Zone colours, lowest zone first: blue, green, yellow, orange, red. */
private val ZONE_LIGHT = listOf(Color(0xFF45B4FF), Color(0xFF36D16F), Color(0xFFFFBB00), Color(0xFFFF8A05), Color(0xFFFF5959))
private val ZONE_DARK = listOf(Color(0xFF2598E5), Color(0xFF1AB854), Color(0xFFF0AB00), Color(0xFFF58200), Color(0xFFF03E3E))

@Composable
internal fun zoneColors(): List<Color> = if (Omb.colors.isDark) ZONE_DARK else ZONE_LIGHT

private val NAMES = mapOf(
    ZoneMethod.MAX_HR to listOf(
        R.string.workouts_zone_light, R.string.workouts_zone_intensive, R.string.workouts_zone_aerobic,
        R.string.workouts_zone_anaerobic, R.string.workouts_zone_vo2max,
    ),
    ZoneMethod.RESERVE to listOf(
        R.string.workouts_zone_easy, R.string.workouts_zone_marathon, R.string.workouts_zone_threshold,
        R.string.workouts_zone_anaerobic, R.string.workouts_zone_interval,
    ),
    ZoneMethod.CUSTOM to listOf(
        R.string.workouts_zone_1, R.string.workouts_zone_2, R.string.workouts_zone_3, R.string.workouts_zone_4, R.string.workouts_zone_5,
    ),
    ZoneMethod.LACTATE_THRESHOLD to listOf(
        R.string.workouts_zone_warm_up, R.string.workouts_zone_aerobic_basic, R.string.workouts_zone_aerobic_advanced,
        R.string.workouts_zone_lactate, R.string.workouts_zone_anaerobic,
    ),
)

/** The name of zone [index] (0 lowest) under [method]. */
@Composable
internal fun zoneName(method: ZoneMethod, index: Int): String = stringResource(NAMES.getValue(method)[index])
