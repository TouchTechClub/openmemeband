package club.touchtech.openmemeband.protocol.features

/**
 * Distinct wrist vibration cues for turn-by-turn navigation, following Google Maps' haptic
 * convention (long/short pulse rhythms) with an added symmetric cue for U-turns:
 * - Right turn: long – short – short (`— • •`)
 * - Left turn:  short – short – long (`• • —`)
 * - U-turn:     long – short – long  (`— • —`)
 * - Straight / other maneuver: single long (`—`)
 * - Arrival:    three longs (`— — —`)
 *
 * [durationsMs] alternates motor-on / motor-off durations for Band 10's `2/59` [Vibration.play].
 * [code] is the single-letter wire code sent to the Navigate band app as a fallback for bands
 * without confirmed `BandCapabilities.VIBRATE_MODE`.
 */
public enum class NavCue(
    public val code: String,
    public val durationsMs: List<Int>,
) {
    /** Left turn (`• • —`): two short buzzes followed by one long buzz. */
    LEFT("l", listOf(120, 120, 120, 150, 420)),

    /** Right turn (`— • •`): one long buzz followed by two short buzzes. */
    RIGHT("r", listOf(420, 150, 120, 120, 120)),

    /** U-turn (`— • —`): long, short, long. */
    UTURN("u", listOf(380, 140, 120, 140, 380)),

    /** Continue straight, merge, or unclassified step (`—`): one long buzz. */
    STRAIGHT("s", listOf(380)),

    /** Destination reached (`— — —`): three long buzzes. */
    ARRIVAL("a", listOf(420, 180, 420, 180, 420)),
}

/**
 * Classifies a Google Maps navigation step into a [NavCue] and detects when the user is close to
 * the next turn (matching Navigate's green-plate threshold: ≤ 50 m / ≤ 150 ft / ≤ 50 yd).
 *
 * Maps' 32×32 turn arrow bitmap is authoritative for turn direction (`LEFT`, `RIGHT`, `UTURN`,
 * `STRAIGHT`) because instruction text can be localised or just a road name (older Maps layout).
 * Instruction text is only consulted for arrival phrasing (in the live-update layout, where the
 * notification title is an instruction rather than a bare street name) and as a fallback when no
 * usable arrow bitmap is available.
 */
public object NavigationVibration {
    /** Width and height of Navigate's 1-bit turn arrow grid. */
    public const val GRID_SIZE: Int = 32

    /** Hex characters in a complete [GRID_SIZE]×[GRID_SIZE] grid (`32 × 8 = 256`). */
    public const val GRID_HEX_LENGTH: Int = GRID_SIZE * (GRID_SIZE / 4)

    /**
     * Classifies a navigation step:
     * 1. When [isInstruction] is true (live-update layout) and [instruction] explicitly announces
     *    arrival, returns [NavCue.ARRIVAL] (even if Maps shows an asymmetric destination flag).
     * 2. Otherwise uses the language-independent 32×32 [iconGrid] bitmap geometry.
     * 3. Only if [iconGrid] is absent/unusable and [isInstruction] is true, falls back to explicit
     *    leading maneuver wording in [instruction].
     * 4. Otherwise defaults to [NavCue.STRAIGHT].
     */
    public fun classify(
        instruction: String,
        iconGrid: String? = null,
        isInstruction: Boolean = true,
    ): NavCue {
        if (isInstruction && isArrivalText(instruction)) return NavCue.ARRIVAL
        iconGrid?.let(::classifyIconGrid)?.let { return it }
        if (isInstruction) classifyText(instruction)?.let { return it }
        return NavCue.STRAIGHT
    }

    /**
     * True when [instruction] contains explicit Google Maps arrival phrasing (not a street or
     * venue name containing a bare word like "Arrive St" or "La Destinazione Cafe").
     */
    public fun isArrivalText(instruction: String): Boolean {
        val clause = firstClause(instruction)
        return clause.isNotEmpty() && ARRIVAL_REGEX.containsMatchIn(clause)
    }

    /**
     * Extracts a [NavCue] from explicit leading maneuver wording in [instruction], or null when
     * the text looks like a street name, roundabout exit number, or unrecognised language.
     *
     * Trailing road-name suffixes (e.g. `" onto Wenden Straße"`, `" toward Right Way"`) are
     * stripped before matching directional/U-turn phrases so street names cannot override the
     * maneuver verb.
     */
    public fun classifyText(instruction: String): NavCue? {
        val clause = firstClause(instruction)
        if (clause.isEmpty()) return null

        // Arrival beats directional wording ("Your destination is on the left").
        if (ARRIVAL_REGEX.containsMatchIn(clause)) return NavCue.ARRIVAL

        // Strip trailing road-name suffix ("Turn right onto Wenden Straße" -> "Turn right").
        val action = stripDestinationRoad(clause)
        if (action.isEmpty()) return null

        if (UTURN_REGEX.containsMatchIn(action)) return NavCue.UTURN

        val leftMatch = LEFT_REGEX.find(action)
        val rightMatch = RIGHT_REGEX.find(action)
        if (leftMatch != null || rightMatch != null) {
            return when {
                leftMatch != null && rightMatch == null -> NavCue.LEFT
                rightMatch != null && leftMatch == null -> NavCue.RIGHT
                leftMatch!!.range.first <= rightMatch!!.range.first -> NavCue.LEFT
                else -> NavCue.RIGHT
            }
        }

        if (STRAIGHT_REGEX.containsMatchIn(action)) return NavCue.STRAIGHT
        return null
    }

    /**
     * Language-independent turn classifier operating on Navigate's 32×32 1-bit arrow grid
     * (256 hex characters, MSB-first per 4-pixel nibble, row-major). Returns null for blank,
     * malformed, or too-small bitmaps.
     */
    public fun classifyIconGrid(grid: String): NavCue? {
        if (grid.length != GRID_HEX_LENGTH) return null
        val pixels = parseGrid(grid) ?: return null

        var minX = GRID_SIZE
        var maxX = -1
        var minY = GRID_SIZE
        var maxY = -1
        var totalOn = 0
        for (y in 0 until GRID_SIZE) {
            val rowOff = y * GRID_SIZE
            for (x in 0 until GRID_SIZE) {
                if (pixels[rowOff + x]) {
                    totalOn++
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        val width = maxX - minX + 1
        val height = maxY - minY + 1
        if (totalOn < MIN_PIXELS || width < 4 || height < 8) return null

        val runsByRow = Array(GRID_SIZE) { y -> rowRuns(pixels, y, minX, maxX) }
        val hole = findEnclosedHole(pixels)

        // 1. Roundabout / ring icons have a substantial enclosed hole inside the circle.
        if (hole.count >= MIN_HOLE_PIXELS) {
            val holeCx = hole.sumX.toDouble() / hole.count
            val belowStart = (hole.maxY + 3).coerceAtMost(maxY)
            var belowSplitRows = 0
            for (y in belowStart..maxY) {
                if (hasInteriorSplit(runsByRow[y], minX, maxX)) belowSplitRows++
            }
            if (belowSplitRows >= 3) return NavCue.UTURN

            val leftReach = holeCx - minX
            val rightReach = maxX - holeCx
            val reachDiff = rightReach - leftReach
            return when {
                reachDiff >= ROUNDABOUT_REACH_THRESHOLD -> NavCue.RIGHT
                reachDiff <= -ROUNDABOUT_REACH_THRESHOLD -> NavCue.LEFT
                else -> NavCue.STRAIGHT
            }
        }

        // 2. U-turn: arch bridging across the top, two separated vertical legs below, open bottom.
        if (isOpenArchUTurn(pixels, runsByRow, minX, maxX, minY, maxY)) {
            return NavCue.UTURN
        }

        // 3. Directional arrow: compare the upper body centroid to the bottom entry stem.
        val bottomStart = (maxY - maxOf(2, (height * 0.20).toInt())).coerceAtLeast(minY)
        val bodyEnd = (minY + (height * 0.75).toInt()).coerceAtMost(maxY)
        val topEnd = (minY + (height * 0.45).toInt()).coerceAtMost(maxY)

        // Merge icons have two incoming lanes at the bottom and a single straight shaft at the top.
        var bottomSplitRows = 0
        val bottomRowCount = maxY - bottomStart + 1
        for (y in bottomStart..maxY) {
            if (hasInteriorSplit(runsByRow[y], minX, maxX)) bottomSplitRows++
        }
        if (bottomSplitRows * 2 > bottomRowCount) {
            val topBounds = xBounds(pixels, minY, topEnd)
            val topWidth = topBounds.second - topBounds.first + 1
            if (topWidth <= width * 0.65) return NavCue.STRAIGHT
        }

        val bottomCx = centroidX(pixels, bottomStart, maxY) ?: return null
        val bodyCx = centroidX(pixels, minY, bodyEnd) ?: return null
        val topCx = centroidX(pixels, minY, topEnd) ?: bodyCx

        val bodyShift = bodyCx - bottomCx
        val topShift = topCx - bottomCx

        return when {
            bodyShift >= BODY_SHIFT_THRESHOLD || (bodyShift >= BODY_SHIFT_SOFT && topShift >= TOP_SHIFT_THRESHOLD) -> NavCue.RIGHT
            bodyShift <= -BODY_SHIFT_THRESHOLD || (bodyShift <= -BODY_SHIFT_SOFT && topShift <= -TOP_SHIFT_THRESHOLD) -> NavCue.LEFT
            else -> NavCue.STRAIGHT
        }
    }

    /**
     * True when [distance] is within Navigate's close-to-turn threshold:
     * ≤ 50 m, ≤ 150 ft, ≤ 50 yd, or ≤ 0.05 km.
     *
     * Matches `bandapp/nav`'s `isClose` unit set (`m`, `ft`, `yd`), plus `km`. Localised unit
     * spellings outside those symbols return false.
     */
    public fun isCloseDistance(distance: String): Boolean {
        val m = DISTANCE_REGEX.find(distance.replace('\u00a0', ' ').trim()) ?: return false
        val value = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return false
        if (value < 0.0) return false
        return when (m.groupValues[2].lowercase().trimEnd('.')) {
            "m" -> value <= 50.0
            "ft" -> value <= 150.0
            "yd", "yds" -> value <= 50.0
            "km" -> value <= 0.05
            else -> false
        }
    }

    internal fun normalizeInstruction(instruction: String): String =
        instruction.lowercase().replace('\u00a0', ' ').replace(WHITESPACE, " ").trim()

    private fun firstClause(instruction: String): String =
        normalizeInstruction(instruction).split(THEN_SPLIT, limit = 2)[0].trim()

    private fun stripDestinationRoad(clause: String): String {
        val stripped = ROAD_SUFFIX_SPLIT.split(clause, limit = 2)[0].trim()
        return if (stripped.isEmpty()) clause else stripped
    }

    private fun parseGrid(grid: String): BooleanArray? {
        val pixels = BooleanArray(GRID_SIZE * GRID_SIZE)
        val hexPerRow = GRID_SIZE / 4
        for (y in 0 until GRID_SIZE) {
            val rowStrOffset = y * hexPerRow
            val rowPixOffset = y * GRID_SIZE
            for (h in 0 until hexPerRow) {
                val nibble = hexDigit(grid[rowStrOffset + h])
                if (nibble < 0) return null
                val baseX = h * 4
                pixels[rowPixOffset + baseX] = (nibble and 8) != 0
                pixels[rowPixOffset + baseX + 1] = (nibble and 4) != 0
                pixels[rowPixOffset + baseX + 2] = (nibble and 2) != 0
                pixels[rowPixOffset + baseX + 3] = (nibble and 1) != 0
            }
        }
        return pixels
    }

    private fun hexDigit(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> -1
    }

    private fun rowRuns(pixels: BooleanArray, y: Int, minX: Int, maxX: Int): List<IntRange> {
        val runs = ArrayList<IntRange>(3)
        val rowOff = y * GRID_SIZE
        var start = -1
        for (x in minX..maxX) {
            if (pixels[rowOff + x]) {
                if (start < 0) start = x
            } else if (start >= 0) {
                runs.add(start until x)
                start = -1
            }
        }
        if (start >= 0) runs.add(start..maxX)
        return runs
    }

    private fun hasInteriorSplit(runs: List<IntRange>, minX: Int, maxX: Int): Boolean {
        if (runs.size < 2) return false
        val width = maxX - minX + 1
        val lo = minX + width * 0.18
        val hi = maxX - width * 0.18
        for (i in 0 until runs.size - 1) {
            val gapStart = runs[i].last + 1
            val gapEnd = runs[i + 1].first - 1
            val gapWidth = gapEnd - gapStart + 1
            val gapMid = (gapStart + gapEnd) / 2.0
            if (gapWidth >= 2 && gapMid in lo..hi) return true
        }
        return false
    }

    private data class HoleInfo(val count: Int, val sumX: Int, val sumY: Int, val maxY: Int)

    /** 4-connected BFS from a 1-pixel outside padding border to find background pixels trapped inside a ring. */
    private fun findEnclosedHole(pixels: BooleanArray): HoleInfo {
        val pad = GRID_SIZE + 2
        val visited = BooleanArray(pad * pad)
        val queue = IntArray(pad * pad)
        var head = 0
        var tail = 0
        visited[0] = true
        queue[tail++] = 0

        while (head < tail) {
            val cur = queue[head++]
            val py = cur / pad
            val px = cur % pad
            fun visit(nx: Int, ny: Int) {
                if (nx < 0 || nx >= pad || ny < 0 || ny >= pad) return
                val idx = ny * pad + nx
                if (visited[idx]) return
                val gx = nx - 1
                val gy = ny - 1
                if (gx in 0 until GRID_SIZE && gy in 0 until GRID_SIZE && pixels[gy * GRID_SIZE + gx]) return
                visited[idx] = true
                queue[tail++] = idx
            }
            visit(px + 1, py)
            visit(px - 1, py)
            visit(px, py + 1)
            visit(px, py - 1)
        }

        var count = 0
        var sumX = 0
        var sumY = 0
        var maxY = -1
        for (y in 0 until GRID_SIZE) {
            for (x in 0 until GRID_SIZE) {
                if (!pixels[y * GRID_SIZE + x] && !visited[(y + 1) * pad + (x + 1)]) {
                    count++
                    sumX += x
                    sumY += y
                    if (y > maxY) maxY = y
                }
            }
        }
        return HoleInfo(count, sumX, sumY, maxY)
    }

    private fun isOpenArchUTurn(
        pixels: BooleanArray,
        runsByRow: Array<List<IntRange>>,
        minX: Int,
        maxX: Int,
        minY: Int,
        maxY: Int,
    ): Boolean {
        val width = maxX - minX + 1
        val height = maxY - minY + 1

        val legStart = minY + (height * 0.25).toInt()
        val legEnd = maxY - (height * 0.10).toInt()
        var splitCount = 0
        var firstSplitY = -1
        var lastSplitY = -1
        var gapStartSum = 0
        var gapEndSum = 0
        for (y in legStart..legEnd) {
            val runs = runsByRow[y]
            if (runs.size < 2) continue
            var bestGapWidth = 0
            var bestStart = -1
            var bestEnd = -1
            for (i in 0 until runs.size - 1) {
                val gs = runs[i].last + 1
                val ge = runs[i + 1].first - 1
                val gw = ge - gs + 1
                val mid = (gs + ge) / 2.0
                if (gw > bestGapWidth && mid in (minX + width * 0.18)..(maxX - width * 0.18)) {
                    bestGapWidth = gw
                    bestStart = gs
                    bestEnd = ge
                }
            }
            if (bestGapWidth >= 2) {
                if (firstSplitY < 0) firstSplitY = y
                splitCount++
                lastSplitY = y
                gapStartSum += bestStart
                gapEndSum += bestEnd
            }
        }
        val minSplitRows = maxOf(4, (height * 0.22).toInt())
        if (splitCount < minSplitRows || lastSplitY < minY + (height * 0.62).toInt()) return false

        val avgGapStart = gapStartSum / splitCount
        val avgGapEnd = gapEndSum / splitCount
        val gapMid = (avgGapStart + avgGapEnd) / 2.0

        val archEnd = (firstSplitY - 1).coerceAtLeast(minY)
        var hasBridge = false
        for (y in minY..archEnd) {
            val runs = runsByRow[y]
            if (runs.size == 1) {
                val r = runs[0]
                if (r.first < gapMid && r.last > gapMid && (r.last - r.first + 1) >= width * 0.35) {
                    hasBridge = true
                    break
                }
            }
        }
        if (!hasBridge) return false

        val crestEnd = (minY + maxOf(2, (height * 0.20).toInt())).coerceAtMost(maxY)
        val crestBounds = xBounds(pixels, minY, crestEnd)
        val crestCx = centroidX(pixels, minY, crestEnd) ?: return false
        if (crestBounds.first >= gapMid || crestBounds.second <= gapMid) return false
        if (kotlin.math.abs(crestCx - gapMid) > width * 0.16) return false

        val checkStartY = (firstSplitY + lastSplitY) / 2
        for (x in avgGapStart..avgGapEnd) {
            var openToBottom = true
            for (y in checkStartY..maxY) {
                if (pixels[y * GRID_SIZE + x]) {
                    openToBottom = false
                    break
                }
            }
            if (openToBottom) return true
        }
        return false
    }

    private fun centroidX(pixels: BooleanArray, yStart: Int, yEnd: Int): Double? {
        var sumX = 0L
        var count = 0
        for (y in yStart..yEnd) {
            val rowOff = y * GRID_SIZE
            for (x in 0 until GRID_SIZE) {
                if (pixels[rowOff + x]) {
                    sumX += x
                    count++
                }
            }
        }
        return if (count == 0) null else sumX.toDouble() / count
    }

    private fun xBounds(pixels: BooleanArray, yStart: Int, yEnd: Int): Pair<Int, Int> {
        var lo = GRID_SIZE
        var hi = -1
        for (y in yStart..yEnd) {
            val rowOff = y * GRID_SIZE
            for (x in 0 until GRID_SIZE) {
                if (pixels[rowOff + x]) {
                    if (x < lo) lo = x
                    if (x > hi) hi = x
                }
            }
        }
        return lo to hi
    }

    private const val MIN_PIXELS = 16
    private const val MIN_HOLE_PIXELS = 12
    private const val ROUNDABOUT_REACH_THRESHOLD = 2.5
    private const val BODY_SHIFT_THRESHOLD = 1.8
    private const val BODY_SHIFT_SOFT = 1.2
    private const val TOP_SHIFT_THRESHOLD = 2.2

    private val WHITESPACE = Regex("""\s+""")
    private val THEN_SPLIT = Regex("""(?:,?\s+(?:and\s+)?then\b|;\s*|,\s*(?:danach|puis|luego|poi|daarna|depois)\b)""")

    /** Strips destination road names after prepositions so street names don't confuse maneuver matching. */
    private val ROAD_SUFFIX_SPLIT = Regex(
        """\s+(?:onto|into|toward|towards|auf|sur|vers|hacia|naar|para|verso)\s+""",
    )

    /** Matches explicit Google Maps arrival phrases; avoids bare street/place nouns like "Arrive St". */
    private val ARRIVAL_REGEX = Regex(
        """(?:^(?:your\s+destination\b|you\s+have\s+(?:arrived|reached)\b|arriv(?:e|ed|ing)\s+(?:at|on)\b|ihr\s+ziel\b|votre\s+destination\b|vous\s+êtes\s+arrivé|(?:tu|el)\s+destino\b|has\s+llegado\b|la\s+(?:tua\s+)?destinazione\s+(?:è|si\s+trova)\b|sei\s+arrivato\b|(?:je|uw)\s+bestemming\b|(?:seu|o)\s+destino\b|você\s+chegou\b)|\b(?:destination\s+(?:is|will\s+be|se\s+trouve|est)|ziel\s+(?:erreicht|befindet\s+sich|liegt)|destino\s+(?:está|se\s+encuentra|fica)|bestemming\s+(?:is|bevindt\s+zich|ligt|bereikt)|reach(?:ed)?\s+(?:your\s+)?destination)\b)""",
    )

    /** Matches explicit U-turn maneuver phrases; avoids bare street words like "Av. Retorno" or "Richtung Wenden". */
    private val UTURN_REGEX = Regex(
        """(?:^(?:make\s+a\s+)?u-?\s?turn\b|\bmake\s+a\s+u-?\s?turn\b|\bu-?\s?turn\b|^(?:bitte\s+)?wenden\b|\bkehrtwende\b|\bfaites\s+demi-tour\b|^demi-tour\b|\bcambio\s+de\s+sentido\b|\b(?:gira|gire|vuelta)\s+en\s+u\b|\binversione\s+a\s+u\b|\bkeer\s+om\b|\bu-bocht\b|\bfazer\s+retorno\b|\bfaça\s+(?:um\s+)?retorno\b)""",
    )

    /** Rejects road-type suffixes (Ave, Rd, St, Lane, etc.) immediately following a bare directional phrase. */
    private const val NOT_ROAD_SUFFIX = """(?!\s+(?:st|street|rd|road|ave|avenue|blvd|boulevard|ln|lane|dr|drive|way|ct|court|pl|place|pkwy|parkway|cir|circle|ter|terrace|bank)\b)"""

    private val LEFT_REGEX = Regex(
        """(?:^(?:at\s+the\s+\w+(?:\s+\w+)?,\s*)?(?:turn|keep|stay|bear|fork|ramp|exit|merge|slight(?:ly)?|sharp(?:ly)?|hard|soft|continue)\s+(?:to\s+the\s+)?left\b$NOT_ROAD_SUFFIX|\b(?:take|use)\s+(?:the\s+)?(?:exit|ramp|slip\s+road)(?:\s+\S+)?\s+(?:on|to)\s+the\s+left\b$NOT_ROAD_SUFFIX|\b(?:turn|keep|stay|bear|slight(?:ly)?|sharp(?:ly)?)\s+left\b$NOT_ROAD_SUFFIX|^(?:links\s+(?:abbiegen|halten|fahren|nehmen|einordnen)|(?:scharf|leicht|halb)\s+links\b)|^(?:tournez|serrez|restez|prenez|continuez|légèrement|fortement)\s+à\s+gauche\b|^(?:gira|gire|mantente|manténgase|sigue|siga|toma|tome|ligeramente|bruscamente)\s+a\s+la\s+izquierda\b|^(?:svolta|gira|tieni|rimani|prosegui|leggermente)\s+a\s+sinistra\b|^(?:linksaf|links\s+aanhouden)\b|^(?:vire|mantenha-se|siga|pegue)\s+à\s+esquerda\b)""",
    )

    private val RIGHT_REGEX = Regex(
        """(?:^(?:at\s+the\s+\w+(?:\s+\w+)?,\s*)?(?:turn|keep|stay|bear|fork|ramp|exit|merge|slight(?:ly)?|sharp(?:ly)?|hard|soft|continue)\s+(?:to\s+the\s+)?right\b$NOT_ROAD_SUFFIX|\b(?:take|use)\s+(?:the\s+)?(?:exit|ramp|slip\s+road)(?:\s+\S+)?\s+(?:on|to)\s+the\s+right\b$NOT_ROAD_SUFFIX|\b(?:turn|keep|stay|bear|slight(?:ly)?|sharp(?:ly)?)\s+right\b$NOT_ROAD_SUFFIX|^(?:rechts\s+(?:abbiegen|halten|fahren|nehmen|einordnen)|(?:scharf|leicht|halb)\s+rechts\b)|^(?:tournez|serrez|restez|prenez|continuez|légèrement|fortement)\s+à\s+droite\b|^(?:gira|gire|mantente|manténgase|sigue|siga|toma|tome|ligeramente|bruscamente)\s+a\s+la\s+derecha\b|^(?:svolta|gira|tieni|rimani|prosegui|leggermente)\s+a\s+destra\b|^(?:rechtsaf|rechts\s+aanhouden)\b|^(?:vire|mantenha-se|siga|pegue)\s+à\s+direita\b)""",
    )

    private val STRAIGHT_REGEX = Regex(
        """(?:^(?:continue|go|head|keep|stay)\s+straight\b|\bstraight\s+(?:ahead|on)\b|^straight$|\bgeradeaus\b|\btout\s+droit\b|\btodo\s+recto\b|\bsempre\s+dritto\b|\brechtdoor\b|\bem\s+frente\b)""",
    )

    private val DISTANCE_REGEX = Regex("""^(\d+(?:[.,]\d+)?)\s*([a-zA-Z]+\.?)$""")
}

/**
 * Pure two-phase evaluation result from [NavigationVibrationTracker.evaluateStep]:
 * [cue] is the pattern to play (or null when no vibration should happen), and [commit] records
 * the transition only after delivery succeeds (or when vibration is disabled).
 */
public data class StepVibrationDecision(
    public val cue: NavCue?,
    /** True when a genuine turn/close cue was deferred by cooldown and should retry next tick. */
    public val deferred: Boolean,
    internal val stepKey: String,
    internal val classifiedCue: NavCue,
    internal val close: Boolean,
    internal val progress: Int,
    internal val nowMs: Long,
    internal val marksCloseBuzzed: Boolean,
    internal val marksArrivalBuzzed: Boolean,
)

/**
 * Stateful per-trip tracker that decides when to trigger a [NavCue] vibration and prevents
 * spam on Google Maps' ~1 s notification ticks, GPS distance jitter around the close threshold,
 * sustained arrow-hash flicker, or band reconnects.
 *
 * Uses a two-phase [evaluateStep] / [commitStep] protocol so resends (`hello`/`need`/`onConnected`)
 * and failed BLE transmissions never silently consume a pending vibration, and cooldown-throttled
 * transitions can fire on the next update once the gap has elapsed.
 */
public class NavigationVibrationTracker(
    private val minGapMs: Long = DEFAULT_MIN_GAP_MS,
) {
    private var started = false
    private var lastStepKey: String? = null
    private var lastCue: NavCue? = null
    private var lastClose = false
    private var lastProgress = -1
    private var closeBuzzed = false
    private var arrivalBuzzed = false
    private var lastVibratedAtMs = Long.MIN_VALUE

    /**
     * Read-only evaluation of a step at [nowMs]. Call [commitStep] only once the step (and its
     * vibration, if [StepVibrationDecision.cue] != null and enabled) has been delivered.
     */
    public fun evaluateStep(
        distance: String,
        instruction: String,
        iconKey: String?,
        iconGrid: String?,
        nowMs: Long,
        isInstruction: Boolean = true,
        progress: Int = -1,
    ): StepVibrationDecision {
        val normInstr = NavigationVibration.normalizeInstruction(instruction)
        val cue = NavigationVibration.classify(instruction, iconGrid, isInstruction)
        val close = NavigationVibration.isCloseDistance(distance)
        // Use normalized text + classified cue when text exists so 1-pixel arrow hash flicker on
        // the same street/direction never triggers repeated buzzes.
        val stepKey = if (normInstr.isNotEmpty()) "$normInstr|${cue.code}" else "${iconKey.orEmpty()}|${cue.code}"

        if (!started) {
            return StepVibrationDecision(
                cue = null,
                deferred = false,
                stepKey = stepKey,
                classifiedCue = cue,
                close = close,
                progress = progress,
                nowMs = nowMs,
                marksCloseBuzzed = close,
                marksArrivalBuzzed = false,
            )
        }

        val elapsed = if (lastVibratedAtMs == Long.MIN_VALUE) Long.MAX_VALUE else nowMs - lastVibratedAtMs

        if (stepKey != lastStepKey) {
            if (cue == NavCue.ARRIVAL) {
                return if (close || distance.isBlank()) {
                    if (arrivalBuzzed) {
                        StepVibrationDecision(null, false, stepKey, cue, close, progress, nowMs, marksCloseBuzzed = close, marksArrivalBuzzed = true)
                    } else {
                        StepVibrationDecision(NavCue.ARRIVAL, false, stepKey, cue, close, progress, nowMs, marksCloseBuzzed = close, marksArrivalBuzzed = true)
                    }
                } else {
                    if (elapsed < minGapMs) {
                        StepVibrationDecision(null, deferred = true, stepKey, cue, close, progress, nowMs, marksCloseBuzzed = false, marksArrivalBuzzed = false)
                    } else {
                        StepVibrationDecision(NavCue.STRAIGHT, false, stepKey, cue, close, progress, nowMs, marksCloseBuzzed = false, marksArrivalBuzzed = false)
                    }
                }
            }
            if (elapsed < minGapMs) {
                return StepVibrationDecision(null, deferred = true, stepKey, cue, close, progress, nowMs, marksCloseBuzzed = false, marksArrivalBuzzed = false)
            }
            return StepVibrationDecision(cue, false, stepKey, cue, close, progress, nowMs, marksCloseBuzzed = close, marksArrivalBuzzed = false)
        }

        // Same step: buzz once upon entering close range.
        if (close && !closeBuzzed) {
            val activeCue = lastCue ?: cue
            if (activeCue == NavCue.ARRIVAL) {
                return if (arrivalBuzzed) {
                    StepVibrationDecision(null, false, stepKey, activeCue, close, progress, nowMs, marksCloseBuzzed = true, marksArrivalBuzzed = true)
                } else {
                    StepVibrationDecision(NavCue.ARRIVAL, false, stepKey, activeCue, close, progress, nowMs, marksCloseBuzzed = true, marksArrivalBuzzed = true)
                }
            }
            if (elapsed < minGapMs) {
                return StepVibrationDecision(null, deferred = true, stepKey, activeCue, close, progress, nowMs, marksCloseBuzzed = false, marksArrivalBuzzed = false)
            }
            return StepVibrationDecision(activeCue, false, stepKey, activeCue, close, progress, nowMs, marksCloseBuzzed = true, marksArrivalBuzzed = false)
        }

        return StepVibrationDecision(null, false, stepKey, lastCue ?: cue, close, progress, nowMs, marksCloseBuzzed = closeBuzzed, marksArrivalBuzzed = arrivalBuzzed)
    }

    /**
     * Commits [decision] after delivery. Deferred decisions only update passive distance/progress
     * metadata and keep [lastStepKey]/[closeBuzzed] unadvanced so the cue fires once cooldown ends.
     * Pass [vibrated] = true when [StepVibrationDecision.cue] was actually played on the band.
     */
    public fun commitStep(decision: StepVibrationDecision, vibrated: Boolean = decision.cue != null) {
        if (decision.deferred) {
            lastClose = decision.close
            lastProgress = decision.progress
            return
        }
        started = true
        lastStepKey = decision.stepKey
        lastCue = decision.classifiedCue
        lastClose = decision.close
        lastProgress = decision.progress
        closeBuzzed = decision.marksCloseBuzzed
        if (decision.marksArrivalBuzzed && (vibrated || arrivalBuzzed)) {
            arrivalBuzzed = true
        }
        if (vibrated && decision.cue != null) {
            lastVibratedAtMs = decision.nowMs
        }
    }

    /**
     * Convenience single-step helper (evaluates and commits immediately) for tests and callers
     * without a separate delivery phase.
     */
    public fun onStep(
        distance: String,
        instruction: String,
        iconKey: String?,
        iconGrid: String?,
        nowMs: Long,
        isInstruction: Boolean = true,
        progress: Int = -1,
    ): NavCue? {
        val decision = evaluateStep(distance, instruction, iconKey, iconGrid, nowMs, isInstruction, progress)
        commitStep(decision, vibrated = decision.cue != null)
        return decision.cue
    }

    /**
     * Called when Google Maps dismisses the navigation notification. Emits [NavCue.ARRIVAL] only
     * when arrival hasn't already been buzzed AND the last known state looks like reaching the
     * destination (an arrival step, trip progress ≥ 95%, or close distance when progress is
     * unavailable) so cancelling navigation mid-trip stays silent.
     */
    public fun onEnded(): NavCue? {
        val shouldBuzz = started && !arrivalBuzzed && looksLikeArrival()
        reset()
        return if (shouldBuzz) NavCue.ARRIVAL else null
    }

    /** Clears all trip state. */
    public fun reset() {
        started = false
        lastStepKey = null
        lastCue = null
        lastClose = false
        lastProgress = -1
        closeBuzzed = false
        arrivalBuzzed = false
        lastVibratedAtMs = Long.MIN_VALUE
    }

    private fun looksLikeArrival(): Boolean = when {
        lastCue == NavCue.ARRIVAL -> true
        lastProgress >= ARRIVAL_PROGRESS_THRESHOLD -> true
        lastProgress < 0 && lastClose -> true
        else -> false
    }

    public companion object {
        /** Minimum spacing between back-to-back turn buzzes so patterns don't collide on the motor. */
        public const val DEFAULT_MIN_GAP_MS: Long = 1_500L

        /** Minimum trip progress (%) that treats notification dismissal as arrival. */
        public const val ARRIVAL_PROGRESS_THRESHOLD: Int = 95
    }
}
