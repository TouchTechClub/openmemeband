package club.touchtech.openmemeband.protocol.features

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NavigationVibrationTest {

    // ------------------------------------------------------------------ Patterns & wire encoding

    @Test
    fun `every cue has a distinct pattern, unique wire code, and valid 2 slash 59 encoding`() {
        val codes = NavCue.entries.map { it.code }
        assertEquals(codes.size, codes.toSet().size, "Wire codes must be unique")

        val patterns = NavCue.entries.map { it.durationsMs }
        assertEquals(patterns.size, patterns.toSet().size, "Vibration patterns must be distinct")

        for (cue in NavCue.entries) {
            assertTrue(cue.durationsMs.size % 2 == 1, "${cue.name} should start and end with motor ON")
            assertTrue(Vibration.play(cue.durationsMs).isNotEmpty())
        }
    }

    @Test
    fun `left and right follow Google Maps mirrored long-short convention`() {
        val leftOn = NavCue.LEFT.durationsMs.filterIndexed { i, _ -> i % 2 == 0 }
        assertEquals(3, leftOn.size)
        assertTrue(leftOn[0] < leftOn[2] && leftOn[1] < leftOn[2])

        val rightOn = NavCue.RIGHT.durationsMs.filterIndexed { i, _ -> i % 2 == 0 }
        assertEquals(3, rightOn.size)
        assertTrue(rightOn[0] > rightOn[1] && rightOn[0] > rightOn[2])

        val uturnOn = NavCue.UTURN.durationsMs.filterIndexed { i, _ -> i % 2 == 0 }
        assertEquals(3, uturnOn.size)
        assertTrue(uturnOn[0] > uturnOn[1] && uturnOn[2] > uturnOn[1])

        val arrivalOn = NavCue.ARRIVAL.durationsMs.filterIndexed { i, _ -> i % 2 == 0 }
        assertEquals(3, arrivalOn.size)
        assertTrue(arrivalOn.all { it >= 350 })

        assertEquals(1, NavCue.STRAIGHT.durationsMs.size)
    }

    // ------------------------------------------------------------------ Text classification

    @Test
    fun `classifies English turn instructions`() {
        assertEquals(NavCue.LEFT, NavigationVibration.classifyText("Turn left onto Main St"))
        assertEquals(NavCue.RIGHT, NavigationVibration.classifyText("Turn right onto Oak Ave"))
        assertEquals(NavCue.LEFT, NavigationVibration.classifyText("Slight left toward Hwy 1"))
        assertEquals(NavCue.RIGHT, NavigationVibration.classifyText("Sharp right onto Elm St"))
        assertEquals(NavCue.LEFT, NavigationVibration.classifyText("Keep left at the fork"))
        assertEquals(NavCue.RIGHT, NavigationVibration.classifyText("Take exit 4 on the right"))
        assertEquals(NavCue.LEFT, NavigationVibration.classifyText("Merge left onto I-90"))
        assertEquals(NavCue.RIGHT, NavigationVibration.classifyText("Bear right"))
        assertEquals(NavCue.UTURN, NavigationVibration.classifyText("Make a U-turn"))
        assertEquals(NavCue.UTURN, NavigationVibration.classifyText("U-turn at 5th Ave"))
        assertEquals(NavCue.STRAIGHT, NavigationVibration.classifyText("Continue straight on Broadway"))
        assertEquals(NavCue.STRAIGHT, NavigationVibration.classifyText("Go straight ahead"))
    }

    @Test
    fun `compound instructions and destination street names do not override leading maneuver`() {
        assertEquals(NavCue.LEFT, NavigationVibration.classifyText("Turn left, then turn right"))
        assertEquals(NavCue.RIGHT, NavigationVibration.classifyText("Keep right and then take a sharp left"))
        assertEquals(NavCue.LEFT, NavigationVibration.classifyText("Turn left onto Right Way"))
        assertEquals(NavCue.RIGHT, NavigationVibration.classifyText("Keep right onto Left Bank Rd"))
        assertEquals(NavCue.RIGHT, NavigationVibration.classifyText("Turn right onto Wenden Straße"))
    }

    @Test
    fun `arrival phrasing takes precedence over side of street across languages`() {
        assertEquals(NavCue.ARRIVAL, NavigationVibration.classifyText("Your destination is on the left"))
        assertEquals(NavCue.ARRIVAL, NavigationVibration.classifyText("Your destination will be on the right"))
        assertEquals(NavCue.ARRIVAL, NavigationVibration.classifyText("Arrive at Central Station"))
        assertEquals(NavCue.ARRIVAL, NavigationVibration.classifyText("You have arrived"))
        assertEquals(NavCue.ARRIVAL, NavigationVibration.classifyText("Votre destination se trouve à droite"))
        assertEquals(NavCue.ARRIVAL, NavigationVibration.classifyText("El destino está a la derecha"))
        assertEquals(NavCue.ARRIVAL, NavigationVibration.classifyText("Ziel erreicht"))
        assertEquals(NavCue.ARRIVAL, NavigationVibration.classifyText("Je bestemming is bereikt"))
    }

    @Test
    fun `street names and roundabout exit numbers do not false-positive in text classifier`() {
        val safeAsNull = listOf(
            "Main St",
            "Wright Ave",
            "Leftwich Rd",
            "Left Bank Rd",
            "Right Way",
            "Keep Left Ave",
            "Bear Left Rd",
            "On the Left Bank Rd",
            "Turn Right Rd",
            "Head north on Exit Right Rd",
            "Rue à Droite",
            "Retorno 5",
            "Av. Retorno",
            "Richtung Wenden",
            "Arrive St",
            "La Destinazione Cafe",
            "At the roundabout, take the 1st exit",
            "Continue onto Highway 101",
            "",
        )
        for (sample in safeAsNull) {
            assertNull(NavigationVibration.classifyText(sample), "Expected null for '$sample'")
        }
    }

    @Test
    fun `classifies common European localized instructions`() {
        assertEquals(NavCue.LEFT, NavigationVibration.classifyText("Links abbiegen auf Hauptstraße"))
        assertEquals(NavCue.RIGHT, NavigationVibration.classifyText("Rechts halten"))
        assertEquals(NavCue.UTURN, NavigationVibration.classifyText("Bitte wenden"))
        assertEquals(NavCue.LEFT, NavigationVibration.classifyText("Tournez à gauche sur Rue de Rivoli"))
        assertEquals(NavCue.RIGHT, NavigationVibration.classifyText("Tournez à droite"))
        assertEquals(NavCue.UTURN, NavigationVibration.classifyText("Faites demi-tour"))
        assertEquals(NavCue.LEFT, NavigationVibration.classifyText("Gira a la izquierda"))
        assertEquals(NavCue.RIGHT, NavigationVibration.classifyText("Gira a la derecha"))
        assertEquals(NavCue.LEFT, NavigationVibration.classifyText("Svolta a sinistra"))
        assertEquals(NavCue.RIGHT, NavigationVibration.classifyText("Svolta a destra"))
        assertEquals(NavCue.LEFT, NavigationVibration.classifyText("Linksaf naar Kerkstraat"))
        assertEquals(NavCue.RIGHT, NavigationVibration.classifyText("Rechtsaf"))
        assertEquals(NavCue.LEFT, NavigationVibration.classifyText("Vire à esquerda"))
        assertEquals(NavCue.RIGHT, NavigationVibration.classifyText("Vire à direita"))
    }

    // ------------------------------------------------------------------ 32x32 Icon bitmap classification

    @Test
    fun `classifies 32x32 arrow bitmaps language-independently`() {
        val turnRight = buildTurnRight()
        assertEquals(NavCue.RIGHT, NavigationVibration.classifyIconGrid(turnRight))
        assertEquals(NavCue.LEFT, NavigationVibration.classifyIconGrid(mirrorHorizontal(turnRight)))

        val slightRight = buildSlightRight()
        assertEquals(NavCue.RIGHT, NavigationVibration.classifyIconGrid(slightRight))
        assertEquals(NavCue.LEFT, NavigationVibration.classifyIconGrid(mirrorHorizontal(slightRight)))

        val sharpRight = buildSharpRight()
        assertEquals(NavCue.RIGHT, NavigationVibration.classifyIconGrid(sharpRight))
        assertEquals(NavCue.LEFT, NavigationVibration.classifyIconGrid(mirrorHorizontal(sharpRight)))

        val keepRight = buildKeepRight()
        assertEquals(NavCue.RIGHT, NavigationVibration.classifyIconGrid(keepRight))
        assertEquals(NavCue.LEFT, NavigationVibration.classifyIconGrid(mirrorHorizontal(keepRight)))

        val forkRight = buildForkRight()
        assertEquals(NavCue.RIGHT, NavigationVibration.classifyIconGrid(forkRight))
        assertEquals(NavCue.LEFT, NavigationVibration.classifyIconGrid(mirrorHorizontal(forkRight)))

        val uturnRight = buildUTurnRight()
        assertEquals(NavCue.UTURN, NavigationVibration.classifyIconGrid(uturnRight))
        assertEquals(NavCue.UTURN, NavigationVibration.classifyIconGrid(mirrorHorizontal(uturnRight)))

        assertEquals(NavCue.STRAIGHT, NavigationVibration.classifyIconGrid(buildStraight()))
        assertEquals(NavCue.STRAIGHT, NavigationVibration.classifyIconGrid(buildMerge()))
    }

    @Test
    fun `classifies roundabout bitmaps for both CCW and CW traffic`() {
        val ccwRight = buildRoundaboutRight()
        assertEquals(NavCue.RIGHT, NavigationVibration.classifyIconGrid(ccwRight))
        assertEquals(NavCue.LEFT, NavigationVibration.classifyIconGrid(mirrorHorizontal(ccwRight)))

        val ccwLeft = buildRoundaboutLeft()
        assertEquals(NavCue.LEFT, NavigationVibration.classifyIconGrid(ccwLeft))
        assertEquals(NavCue.RIGHT, NavigationVibration.classifyIconGrid(mirrorHorizontal(ccwLeft)))

        val ccwStraight = buildRoundaboutStraight()
        assertEquals(NavCue.STRAIGHT, NavigationVibration.classifyIconGrid(ccwStraight))
        assertEquals(NavCue.STRAIGHT, NavigationVibration.classifyIconGrid(mirrorHorizontal(ccwStraight)))

        val ccwUturn = buildRoundaboutUTurn()
        assertEquals(NavCue.UTURN, NavigationVibration.classifyIconGrid(ccwUturn))
        assertEquals(NavCue.UTURN, NavigationVibration.classifyIconGrid(mirrorHorizontal(ccwUturn)))
    }

    @Test
    fun `icon bitmap is authoritative for turns while arrival text applies only to live-update instructions`() {
        val turnLeft = mirrorHorizontal(buildTurnRight())
        val turnRight = buildTurnRight()

        // Icon wins over conflicting street/instruction wording.
        assertEquals(NavCue.RIGHT, NavigationVibration.classify("Keep Left Ave", turnRight, isInstruction = true))
        assertEquals(NavCue.RIGHT, NavigationVibration.classify("Keep Left Ave", turnRight, isInstruction = false))
        assertEquals(NavCue.LEFT, NavigationVibration.classify("Main St", turnLeft, isInstruction = false))
        assertEquals(NavCue.RIGHT, NavigationVibration.classify("右折して国道1号へ", turnRight, isInstruction = true))

        // Live-update arrival phrasing overrides an asymmetric flag icon.
        assertEquals(NavCue.ARRIVAL, NavigationVibration.classify("Arrive at Museum", turnRight, isInstruction = true))
        // Older layout carries road names only: never treat road text as arrival or turn text.
        assertEquals(NavCue.RIGHT, NavigationVibration.classify("Arrive at Museum", turnRight, isInstruction = false))
        assertEquals(NavCue.STRAIGHT, NavigationVibration.classify("Turn left onto Main St", null, isInstruction = false))

        // Text fallback works when live-update has no bitmap; blank/malformed grids return null.
        assertEquals(NavCue.LEFT, NavigationVibration.classify("Turn left onto Main St", null, isInstruction = true))
        assertNull(NavigationVibration.classifyIconGrid(""))
        assertNull(NavigationVibration.classifyIconGrid("0".repeat(256)))
        assertNull(NavigationVibration.classifyIconGrid("z".repeat(256)))
        assertEquals(NavCue.STRAIGHT, NavigationVibration.classify("Main St", null, isInstruction = true))
    }

    // ------------------------------------------------------------------ Close distance threshold

    @Test
    fun `close distance matches Navigate thresholds`() {
        assertTrue(NavigationVibration.isCloseDistance("50 m"))
        assertTrue(NavigationVibration.isCloseDistance("20 m"))
        assertTrue(NavigationVibration.isCloseDistance("0 m"))
        assertTrue(NavigationVibration.isCloseDistance("45,5 m"))
        assertTrue(NavigationVibration.isCloseDistance("50\u00a0m"))
        assertFalse(NavigationVibration.isCloseDistance("51 m"))
        assertFalse(NavigationVibration.isCloseDistance("200 m"))

        assertTrue(NavigationVibration.isCloseDistance("150 ft"))
        assertTrue(NavigationVibration.isCloseDistance("100 ft"))
        assertFalse(NavigationVibration.isCloseDistance("151 ft"))

        assertTrue(NavigationVibration.isCloseDistance("50 yd"))
        assertTrue(NavigationVibration.isCloseDistance("30 yds"))
        assertFalse(NavigationVibration.isCloseDistance("60 yd"))

        assertTrue(NavigationVibration.isCloseDistance("0.05 km"))
        assertFalse(NavigationVibration.isCloseDistance("0.1 km"))
        assertFalse(NavigationVibration.isCloseDistance("1.4 km"))
        assertTrue(NavigationVibration.isCloseDistance("0,05 km"))
        assertTrue(NavigationVibration.isCloseDistance("0.050 km"))
        assertFalse(NavigationVibration.isCloseDistance("1,5 km"))
        assertFalse(NavigationVibration.isCloseDistance(""))

        // Three digits after the separator are grouped thousands in the small units.
        assertFalse(NavigationVibration.isCloseDistance("1,000 ft"))
        assertFalse(NavigationVibration.isCloseDistance("1.200 m"))
        assertFalse(NavigationVibration.isCloseDistance("1,000 yd"))
    }

    // ------------------------------------------------------------------ Deduplication tracker

    @Test
    fun `tracker skips initial step, buzzes on close approach once, and ignores GPS jitter`() {
        val tracker = NavigationVibrationTracker()
        val rightGrid = buildTurnRight()

        assertNull(tracker.onStep("400 m", "Turn right onto Oak St", "k-right", rightGrid, 1_000L))
        assertNull(tracker.onStep("300 m", "Turn right onto Oak St", "k-right", rightGrid, 10_000L))
        assertNull(tracker.onStep("60 m", "Turn right onto Oak St", "k-right", rightGrid, 25_000L))
        assertEquals(NavCue.RIGHT, tracker.onStep("50 m", "Turn right onto Oak St", "k-right", rightGrid, 30_000L))
        assertNull(tracker.onStep("40 m", "Turn right onto Oak St", "k-right", rightGrid, 32_000L))
        assertNull(tracker.onStep("55 m", "Turn right onto Oak St", "k-right", rightGrid, 34_000L))
        assertNull(tracker.onStep("48 m", "Turn right onto Oak St", "k-right", rightGrid, 36_000L))
        assertNull(tracker.onStep("10 m", "Turn right onto Oak St", "k-right", rightGrid, 40_000L))
    }

    @Test
    fun `tracker buzzes on consecutive same-arrow turns onto different streets`() {
        val tracker = NavigationVibrationTracker()
        val leftGrid = mirrorHorizontal(buildTurnRight())

        assertNull(tracker.onStep("200 m", "Turn left onto 1st St", "k-left", leftGrid, 1_000L))
        assertEquals(NavCue.LEFT, tracker.onStep("150 m", "Turn left onto 2nd St", "k-left", leftGrid, 10_000L))
        assertNull(tracker.onStep("150 m", "Turn left onto 2nd St", "k-left", leftGrid, 12_000L))
    }

    @Test
    fun `step starting already close buzzes only once`() {
        val tracker = NavigationVibrationTracker()
        val rightGrid = buildTurnRight()
        val leftGrid = mirrorHorizontal(buildTurnRight())

        assertNull(tracker.onStep("200 m", "Head north", "k-straight", buildStraight(), 1_000L))
        assertEquals(NavCue.LEFT, tracker.onStep("30 m", "Turn left onto Alley", "k-left", leftGrid, 5_000L))
        assertNull(tracker.onStep("20 m", "Turn left onto Alley", "k-left", leftGrid, 7_000L))
        assertNull(tracker.onStep("10 m", "Turn left onto Alley", "k-left", leftGrid, 9_000L))
        assertEquals(NavCue.UTURN, tracker.onStep("200 m", "Make a U-turn", "k-uturn", buildUTurnRight(), 15_000L))
        assertEquals(NavCue.RIGHT, tracker.onStep("40 m", "Turn right", "k-right", rightGrid, 20_000L))
    }

    @Test
    fun `sustained arrow hash flicker on identical instruction never re-buzzes`() {
        val tracker = NavigationVibrationTracker()
        val leftGrid = mirrorHorizontal(buildTurnRight())

        assertNull(tracker.onStep("300 m", "Head north", "k-start", buildStraight(), 1_000L))
        assertEquals(NavCue.LEFT, tracker.onStep("200 m", "Turn left onto Main St", "k-left-1", leftGrid, 5_000L))
        // Even 4s, 8s, 12s later, alternating hashes with identical instruction & cue must stay silent.
        assertNull(tracker.onStep("190 m", "Turn left onto Main St", "k-left-2", leftGrid, 9_000L))
        assertNull(tracker.onStep("180 m", "Turn left onto Main St", "k-left-1", leftGrid, 13_000L))
        assertNull(tracker.onStep("170 m", "Turn left onto Main St", "k-left-3", leftGrid, 17_000L))
    }

    @Test
    fun `uncommitted evaluation preserves pending cue after failed send or resend`() {
        val tracker = NavigationVibrationTracker()
        val leftGrid = mirrorHorizontal(buildTurnRight())

        // Baseline step delivered.
        assertNull(tracker.onStep("300 m", "Head north", "k-start", buildStraight(), 1_000L))

        // New step evaluated, but BLE send fails -> do NOT commit.
        val failed = tracker.evaluateStep("200 m", "Turn left onto Pine St", "k-left", leftGrid, 5_000L)
        assertEquals(NavCue.LEFT, failed.cue)
        assertFalse(failed.deferred)

        // Next delivery attempt still gets LEFT and commits on success.
        val retry = tracker.evaluateStep("190 m", "Turn left onto Pine St", "k-left", leftGrid, 6_500L)
        assertEquals(NavCue.LEFT, retry.cue)
        tracker.commitStep(retry, vibrated = true)

        // Subsequent update on same step stays silent.
        assertNull(tracker.onStep("180 m", "Turn left onto Pine St", "k-left", leftGrid, 8_000L))
    }

    @Test
    fun `step change inside cooldown is deferred and fires once cooldown elapses`() {
        val tracker = NavigationVibrationTracker(minGapMs = 1_500L)
        val leftGrid = mirrorHorizontal(buildTurnRight())
        val rightGrid = buildTurnRight()

        assertNull(tracker.onStep("200 m", "Head north", "k-start", buildStraight(), 1_000L))
        assertEquals(NavCue.LEFT, tracker.onStep("30 m", "Turn left onto 1st St", "k-left", leftGrid, 5_000L))

        // Immediate next turn 500 ms later: deferred (not dropped permanently!).
        val suppressed = tracker.evaluateStep("30 m", "Turn right onto 2nd St", "k-right", rightGrid, 5_500L)
        assertNull(suppressed.cue)
        assertTrue(suppressed.deferred)
        tracker.commitStep(suppressed, vibrated = false)

        // Once 1.5 s has elapsed, the turn cue fires cleanly.
        assertEquals(NavCue.RIGHT, tracker.onStep("20 m", "Turn right onto 2nd St", "k-right", rightGrid, 6_600L))
    }

    @Test
    fun `onEnded only plays arrival when near destination, not on mid-trip cancel`() {
        val tracker = NavigationVibrationTracker()
        val rightGrid = buildTurnRight()

        // Mid-trip cancel far from destination (unknown progress) -> silent!
        assertNull(tracker.onStep("300 m", "Turn right onto Oak St", "k-right", rightGrid, 1_000L, progress = -1))
        assertNull(tracker.onEnded())

        // Mid-trip cancel while stopped 30 m from a turn, but only 35% through trip -> silent!
        assertNull(tracker.onStep("30 m", "Turn right onto Oak St", "k-right", rightGrid, 10_000L, progress = 35))
        assertNull(tracker.onEnded())

        // Live-update trip reaches 97% progress then notification dismisses -> ARRIVAL!
        assertNull(tracker.onStep("120 m", "Continue on Oak St", "k-straight", buildStraight(), 20_000L, progress = 97))
        assertEquals(NavCue.ARRIVAL, tracker.onEnded())
        assertNull(tracker.onEnded())

        // Older layout (progress = -1) ending right after final close step -> ARRIVAL!
        assertNull(tracker.onStep("200 m", "Oak St", "k-straight", buildStraight(), 30_000L, isInstruction = false, progress = -1))
        assertEquals(NavCue.STRAIGHT, tracker.onStep("20 m", "Oak St", "k-straight", buildStraight(), 40_000L, isInstruction = false, progress = -1))
        assertEquals(NavCue.ARRIVAL, tracker.onEnded())

        // Explicit arrival step buzzed at 40 m -> onEnded does NOT double-buzz.
        assertNull(tracker.onStep("300 m", "Turn right onto Oak St", "k-right", rightGrid, 50_000L, progress = 80))
        assertEquals(NavCue.STRAIGHT, tracker.onStep("250 m", "Your destination is on the right", "k-dest", rightGrid, 60_000L, progress = 92))
        assertEquals(NavCue.ARRIVAL, tracker.onStep("40 m", "Your destination is on the right", "k-dest", rightGrid, 75_000L, progress = 98))
        assertNull(tracker.onStep("10 m", "Your destination is on the right", "k-dest", rightGrid, 78_000L, progress = 99))
        assertNull(tracker.onEnded())

        // reset() starts a fresh trip whose first step does not buzz.
        assertNull(tracker.onStep("200 m", "Turn right", "k-right", rightGrid, 90_000L))
        tracker.reset()
        assertNull(tracker.onStep("200 m", "Turn left", "k-left", mirrorHorizontal(rightGrid), 95_000L))
    }

    // ------------------------------------------------------------------ Synthetic 32x32 arrow builders

    private class GridCanvas {
        val pixels = BooleanArray(32 * 32)

        fun dot(x: Int, y: Int, radius: Double = 1.5) {
            val r2 = radius * radius
            for (py in 0 until 32) {
                for (px in 0 until 32) {
                    val dx = px - x
                    val dy = py - y
                    if (dx * dx + dy * dy <= r2) pixels[py * 32 + px] = true
                }
            }
        }

        fun line(x0: Int, y0: Int, x1: Int, y1: Int, radius: Double = 1.6) {
            val steps = max(abs(x1 - x0), abs(y1 - y0)) * 2
            if (steps == 0) {
                dot(x0, y0, radius)
                return
            }
            for (i in 0..steps) {
                val t = i.toDouble() / steps
                val cx = x0 + (x1 - x0) * t
                val cy = y0 + (y1 - y0) * t
                val r2 = radius * radius
                for (py in 0 until 32) {
                    for (px in 0 until 32) {
                        val dx = px - cx
                        val dy = py - cy
                        if (dx * dx + dy * dy <= r2) pixels[py * 32 + px] = true
                    }
                }
            }
        }

        fun circle(cx: Double, cy: Double, r: Double, halfStroke: Double) {
            for (y in 0 until 32) {
                for (x in 0 until 32) {
                    val d = hypot(x - cx, y - cy)
                    if (abs(d - r) <= halfStroke) pixels[y * 32 + x] = true
                }
            }
        }

        fun triangle(x0: Double, y0: Double, x1: Double, y1: Double, x2: Double, y2: Double) {
            fun sign(px: Double, py: Double, ax: Double, ay: Double, bx: Double, by: Double) =
                (px - bx) * (ay - by) - (ax - bx) * (py - by)
            for (y in 0 until 32) {
                for (x in 0 until 32) {
                    val d1 = sign(x.toDouble(), y.toDouble(), x0, y0, x1, y1)
                    val d2 = sign(x.toDouble(), y.toDouble(), x1, y1, x2, y2)
                    val d3 = sign(x.toDouble(), y.toDouble(), x2, y2, x0, y0)
                    val hasNeg = d1 < 0 || d2 < 0 || d3 < 0
                    val hasPos = d1 > 0 || d2 > 0 || d3 > 0
                    if (!(hasNeg && hasPos)) pixels[y * 32 + x] = true
                }
            }
        }

        fun toHex(): String {
            val sb = StringBuilder(256)
            for (y in 0 until 32) {
                var row = 0L
                for (x in 0 until 32) {
                    row = (row shl 1) or (if (pixels[y * 32 + x]) 1L else 0L)
                }
                sb.append(row.toString(16).padStart(8, '0'))
            }
            return sb.toString()
        }
    }

    private fun mirrorHorizontal(grid: String): String {
        val sb = StringBuilder(256)
        for (y in 0 until 32) {
            val row = grid.substring(y * 8, y * 8 + 8).toLong(16)
            var rev = 0L
            for (x in 0 until 32) {
                rev = (rev shl 1) or ((row ushr x) and 1L)
            }
            sb.append(rev.toString(16).padStart(8, '0'))
        }
        return sb.toString()
    }

    private fun buildTurnRight(): String = GridCanvas().apply {
        line(9, 27, 9, 11)
        line(9, 11, 24, 11)
        triangle(29.0, 11.0, 22.0, 5.0, 22.0, 17.0)
    }.toHex()

    private fun buildSlightRight(): String = GridCanvas().apply {
        line(11, 27, 11, 18)
        line(11, 18, 22, 7)
        triangle(25.0, 4.0, 17.0, 5.0, 24.0, 12.0)
    }.toHex()

    private fun buildSharpRight(): String = GridCanvas().apply {
        line(9, 27, 9, 7)
        line(9, 7, 23, 21)
        triangle(27.0, 22.0, 24.0, 14.0, 18.0, 20.0)
    }.toHex()

    private fun buildKeepRight(): String = GridCanvas().apply {
        line(10, 27, 10, 19)
        line(10, 19, 19, 10)
        line(19, 10, 19, 7)
        triangle(19.0, 2.0, 13.0, 9.0, 25.0, 9.0)
    }.toHex()

    private fun buildForkRight(): String = GridCanvas().apply {
        line(16, 27, 16, 20)
        line(16, 20, 7, 11, radius = 0.9)
        line(16, 20, 24, 11, radius = 1.8)
        triangle(28.0, 7.0, 20.0, 8.0, 27.0, 15.0)
    }.toHex()

    private fun buildUTurnRight(): String = GridCanvas().apply {
        line(9, 27, 9, 12)
        for (deg in 180..360 step 5) {
            val rad = Math.toRadians(deg.toDouble())
            val ax = (16 + 7 * kotlin.math.cos(rad)).toInt()
            val ay = (12 + 7 * kotlin.math.sin(rad)).toInt()
            dot(ax, ay, radius = 1.8)
        }
        line(23, 12, 23, 21)
        triangle(23.0, 26.0, 17.0, 19.0, 29.0, 19.0)
    }.toHex()

    private fun buildStraight(): String = GridCanvas().apply {
        line(16, 27, 16, 9)
        triangle(16.0, 3.0, 10.0, 10.0, 22.0, 10.0)
    }.toHex()

    private fun buildMerge(): String = GridCanvas().apply {
        line(18, 27, 18, 9)
        line(6, 26, 18, 14, radius = 1.3)
        triangle(18.0, 3.0, 12.0, 10.0, 24.0, 10.0)
    }.toHex()

    private fun buildRoundaboutRight(): String = GridCanvas().apply {
        circle(16.0, 15.0, 6.5, 1.3)
        line(19, 28, 19, 21)
        line(22, 15, 27, 15)
        triangle(30.0, 15.0, 25.0, 10.0, 25.0, 20.0)
    }.toHex()

    private fun buildRoundaboutLeft(): String = GridCanvas().apply {
        circle(16.0, 15.0, 6.5, 1.3)
        line(19, 28, 19, 21)
        line(10, 15, 5, 15)
        triangle(2.0, 15.0, 7.0, 10.0, 7.0, 20.0)
    }.toHex()

    private fun buildRoundaboutStraight(): String = GridCanvas().apply {
        circle(16.0, 15.0, 6.5, 1.3)
        line(19, 28, 19, 21)
        line(16, 9, 16, 5)
        triangle(16.0, 2.0, 12.0, 7.0, 20.0, 7.0)
    }.toHex()

    private fun buildRoundaboutUTurn(): String = GridCanvas().apply {
        circle(16.0, 14.0, 6.5, 1.3)
        line(19, 28, 19, 20)
        line(12, 20, 12, 26)
        triangle(12.0, 29.0, 8.0, 24.0, 16.0, 24.0)
    }.toHex()
}
