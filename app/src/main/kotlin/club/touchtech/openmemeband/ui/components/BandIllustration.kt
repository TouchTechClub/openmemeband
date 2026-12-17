package club.touchtech.openmemeband.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.RoundedPolygon
import club.touchtech.openmemeband.ui.theme.Bricolage
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.theme.OmbColors
import club.touchtech.openmemeband.ui.theme.OpenMemeBandTheme
import kotlin.math.floor
import kotlinx.coroutines.delay

/** The colour family of a [BandBadge]: the badge in the container colour, the band in its on-colour. */
enum class BadgeTone { PRIMARY, NEUTRAL, MINT, SUN, ROSE }

/** What the band's screen shows in a [BandBadge]. */
sealed interface BandFace {
    /** A stacked clock ("09" over "41"), in sun and mint. */
    data class Clock(val hours: String, val minutes: String) : BandFace

    /** A dot, the battery level and a level bar; a tick when the level isn't known. */
    data class Battery(val percent: Int?) : BandFace

    /** Three dots, looking for the band; they pulse when the badge is animated. */
    data object Searching : BandFace

    /** The protocol version the band answered with ("v1"), struck through; "?" when it didn't say. */
    data class Version(val version: Int?) : BandFace

    /** A cross: a device the app can't work with. */
    data object Blocked : BandFace
}

/**
 * The design's band, a tall capsule on a scalloped badge, drawn in the theme's colours so it
 * works in light and dark. [accents]: two small floating dots (the welcome); [animate]: the
 * searching dots pulse; [morph]: the badge is that loading shape instead of the scalloped one.
 */
@Composable
fun BandBadge(
    tone: BadgeTone,
    face: BandFace,
    modifier: Modifier = Modifier,
    accents: Boolean = false,
    animate: Boolean = false,
    morph: BadgeMorph? = null,
) {
    val c = Omb.colors
    val p = remember(tone, c) { badgePalette(tone, c) }
    val measurer = rememberTextMeasurer()
    val phase = if (animate && face == BandFace.Searching) pulsePhase() else remember { mutableFloatStateOf(1f) }
    val sun = if (c.isDark) c.onSunContainer else c.sunContainer
    val mint = if (c.isDark) c.onMintContainer else c.mintContainer

    Canvas(modifier) {
        val k = size.minDimension / 200f
        if (morph != null) {
            rotate(morph.rotation, pivot = center) { drawPath(morph.outline(center, 196 * k), p.badge) }
        } else {
            val path = Path()
            BADGE_POINTS.forEachIndexed { i, (x, y) -> if (i == 0) path.moveTo(x * k, y * k) else path.lineTo(x * k, y * k) }
            path.close()
            drawPath(path, p.badge)
        }
        if (accents) {
            drawCircle(c.mintContainer, 7 * k, Offset(38 * k, 46 * k))
            drawCircle(c.sunContainer, 6 * k, Offset(164 * k, 148 * k))
        }
        drawRoundRect(p.strap, Offset(85 * k, 18 * k), Size(30 * k, 164 * k), CornerRadius(15 * k))
        drawRoundRect(p.body, Offset(74 * k, 38 * k), Size(52 * k, 124 * k), CornerRadius(26 * k))
        drawRoundRect(p.screen, Offset(80 * k, 45 * k), Size(40 * k, 110 * k), CornerRadius(20 * k))

        fun label(text: String, color: Color, y: Float, sizeUnits: Float) {
            val style = TextStyle(fontFamily = Bricolage, fontWeight = FontWeight.ExtraBold, fontSize = (sizeUnits * k).toSp(), color = color, letterSpacing = 0.sp)
            val laid = measurer.measure(text, style)
            drawText(laid, topLeft = Offset(100 * k - laid.size.width / 2f, y * k - laid.size.height / 2f))
        }

        when (face) {
            is BandFace.Clock -> {
                label(face.hours, sun, 88f, 27f)
                label(face.minutes, mint, 112f, 27f)
            }
            is BandFace.Battery -> {
                drawCircle(p.accent, 3.5f * k, Offset(100 * k, 64 * k))
                if (face.percent != null) {
                    label("${face.percent}%", if (c.isDark) c.text else c.surface, 96f, 16f)
                    val track = Size(24 * k, 5 * k)
                    drawRoundRect(p.accent.copy(alpha = 0.28f), Offset(88 * k, 114 * k), track, CornerRadius(2.5f * k))
                    val fill = track.copy(width = track.width * face.percent.coerceIn(0, 100) / 100f)
                    drawRoundRect(p.accent, Offset(88 * k, 114 * k), fill, CornerRadius(2.5f * k))
                } else {
                    tick(p.accent, k)
                }
            }
            BandFace.Searching -> {
                val t = phase.value
                listOf(91f, 100f, 109f).forEachIndexed { i, x ->
                    val alpha = if (animate) 0.35f + 0.65f * dotWave(t, i) else 0.45f + 0.275f * i
                    drawCircle(p.accent.copy(alpha = alpha), 3.2f * k, Offset(x * k, 100 * k))
                }
            }
            is BandFace.Version -> {
                label(face.version?.let { "v$it" } ?: "?", p.accent, 90f, 18f)
                drawLine(p.accent, Offset(90 * k, 116 * k), Offset(110 * k, 104 * k), strokeWidth = 2.6f * k, cap = StrokeCap.Round)
            }
            BandFace.Blocked -> {
                drawLine(p.accent, Offset(91 * k, 91 * k), Offset(109 * k, 109 * k), strokeWidth = 3.2f * k, cap = StrokeCap.Round)
                drawLine(p.accent, Offset(109 * k, 91 * k), Offset(91 * k, 109 * k), strokeWidth = 3.2f * k, cap = StrokeCap.Round)
            }
        }
    }
}

/**
 * The badge behind the band as a loading indicator: it turns and changes from one shape to the
 * next while it runs, and keeps the shape it has reached when it stops. Shared by the connecting
 * and connected screens, so "connected" shows the shape the wait ended on.
 */
@Stable
class BadgeMorph internal constructor(shapes: List<RoundedPolygon>) {
    private val morphs = shapes.indices.map { Morph(shapes[it], shapes[(it + 1) % shapes.size]) }
    private val bounds = FloatArray(4)
    private val path = Path()

    /** Whole numbers are whole shapes; in between, the change from one to the next. */
    internal val progress = Animatable(0f)

    internal val steps: Int get() = morphs.size

    /** A quarter turn per shape. */
    internal val rotation: Float get() = progress.value * 90f

    /** The current outline, [size] across and centred on [center]. Read while drawing only. */
    internal fun outline(center: Offset, size: Float): Path {
        val at = progress.value
        val index = at.toInt().coerceAtLeast(0) % morphs.size
        val morph = morphs[index]
        val t = (at - at.toInt()).coerceIn(0f, 1f)
        morph.calculateBounds(bounds, approximate = false)
        // The shapes are a unit across; centre on what the outline covers right now.
        val cx = (bounds[0] + bounds[2]) / 2f
        val cy = (bounds[1] + bounds[3]) / 2f
        fun x(v: Float) = center.x + (v - cx) * size
        fun y(v: Float) = center.y + (v - cy) * size
        path.rewind()
        morph.asCubics(t).forEachIndexed { i, c ->
            if (i == 0) path.moveTo(x(c.anchor0X), y(c.anchor0Y))
            path.cubicTo(x(c.control0X), y(c.control0Y), x(c.control1X), y(c.control1Y), x(c.anchor1X), y(c.anchor1Y))
        }
        path.close()
        return path
    }
}

/**
 * A [BadgeMorph] that changes shape while [running]. When [running] turns false it finishes the
 * change it is in and then holds that shape.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun rememberBadgeMorph(running: Boolean): BadgeMorph {
    val morph = remember {
        // The order Material's loading indicator goes through.
        BadgeMorph(
            listOf(
                MaterialShapes.SoftBurst,
                MaterialShapes.Cookie9Sided,
                MaterialShapes.Pentagon,
                MaterialShapes.Pill,
                MaterialShapes.Sunny,
                MaterialShapes.Cookie4Sided,
                MaterialShapes.Oval,
            ),
        )
    }
    LaunchedEffect(morph, running) {
        val step = tween<Float>(durationMillis = MORPH_MS, easing = FastOutSlowInEasing)
        suspend fun finishStep() {
            val at = morph.progress.value
            val next = floor(at) + 1f
            if (at != floor(at) || running) morph.progress.animateTo(next, step)
            if (morph.progress.value >= morph.steps) morph.progress.snapTo(morph.progress.value - morph.steps)
        }
        if (!running) return@LaunchedEffect finishStep()
        while (true) {
            finishStep()
            delay(MORPH_HOLD_MS)
        }
    }
    return morph
}

private const val MORPH_MS = 650
private const val MORPH_HOLD_MS = 120L

/**
 * The small device mark at the start of a device row: a tall capsule with a striped screen for a
 * band, a squarer one for a watch.
 */
@Composable
fun DeviceGlyph(watch: Boolean, modifier: Modifier = Modifier) {
    val c = Omb.colors
    val stripes = listOf(c.primary, if (c.isDark) c.onMintContainer else c.mintContainer, c.onPrimaryContainer)
    Canvas(modifier.size(32.dp, 47.dp)) {
        val w = (if (watch) 24 else 13).dp.toPx()
        val h = (if (watch) 27 else 36).dp.toPx()
        val r = (if (watch) 9 else 20).dp.toPx().coerceAtMost(w / 2)
        val border = 3.dp.toPx()
        val topLeft = Offset((size.width - w) / 2, (size.height - h) / 2)
        val outline = RoundRect(Rect(topLeft, Size(w, h)), CornerRadius(r))
        clipPath(Path().apply { addRoundRect(outline) }) {
            // The screen's diagonal bands, as in the design: primary, mint, then deep blue.
            val d = w + h
            drawRect(stripes[2], topLeft, Size(w, h))
            rotate(-30f, pivot = topLeft + Offset(w / 2, h / 2)) {
                drawRect(stripes[0], Offset(topLeft.x - d, topLeft.y - d), Size(3 * d, d + h * 0.48f))
                drawRect(stripes[1], Offset(topLeft.x - d, topLeft.y + h * 0.48f), Size(3 * d, h * 0.2f))
            }
        }
        drawRoundRect(c.text, topLeft + Offset(border / 2, border / 2), Size(w - border, h - border), CornerRadius(r - border / 2), style = Stroke(border))
    }
}

/** A check mark in the middle of the band's screen. */
private fun DrawScope.tick(color: Color, k: Float) {
    val path = Path().apply {
        moveTo(91 * k, 101 * k)
        lineTo(97 * k, 107 * k)
        lineTo(110 * k, 93 * k)
    }
    drawPath(path, color, style = Stroke(width = 3.2f * k, cap = StrokeCap.Round))
}

/** 0..1, rising and falling once per cycle, a third of a cycle later for each next dot. */
private fun dotWave(t: Float, index: Int): Float {
    val x = ((t + 1f - index / 3f) % 1f)
    return if (x < 0.5f) x * 2f else (1f - x) * 2f
}

@Composable
private fun pulsePhase(): State<Float> = rememberInfiniteTransition(label = "searching").animateFloat(
    initialValue = 0f,
    targetValue = 1f,
    animationSpec = infiniteRepeatable(tween(durationMillis = 1_200, easing = LinearEasing), RepeatMode.Restart),
    label = "dots",
)

private data class BadgePalette(val badge: Color, val strap: Color, val body: Color, val screen: Color, val accent: Color)

private fun badgePalette(tone: BadgeTone, c: OmbColors): BadgePalette {
    val (container, on) = when (tone) {
        BadgeTone.PRIMARY -> c.primaryContainer to c.onPrimaryContainer
        BadgeTone.NEUTRAL -> c.surfaceContainer to c.text
        BadgeTone.MINT -> c.mintContainer to c.onMintContainer
        BadgeTone.SUN -> c.sunContainer to c.onSunContainer
        BadgeTone.ROSE -> c.roseContainer to c.onRoseContainer
    }
    // The band stays dark in both themes, like the real thing; its screen glows in the tone's bright colour.
    val body = if (c.isDark) c.surface else on
    val bright = when {
        tone == BadgeTone.NEUTRAL -> if (c.isDark) c.primary else c.primaryContainer
        c.isDark -> on
        else -> container
    }
    return BadgePalette(
        badge = container,
        strap = lerp(container, on, if (c.isDark) 0.35f else 0.3f),
        body = body,
        screen = lerp(body, bright, 0.12f),
        accent = bright,
    )
}

/** The scalloped badge outline, on a 200 × 200 grid. */
private val BADGE_POINTS: List<Pair<Float, Float>> = (
    "100,2 106,4 112,9 117,14 122,17 128,17 135,15 143,14 149,15 153,20 156,27 158,34 161,39 166,42 173,44 180,47 185,51 186,57 " +
        "185,65 183,72 183,78 186,83 191,88 196,94 198,100 196,106 191,112 186,117 183,122 183,128 185,135 186,143 185,149 180,153 " +
        "173,156 166,158 161,161 158,166 156,173 153,180 149,185 143,186 135,185 128,183 122,183 117,186 112,191 106,196 100,198 " +
        "94,196 88,191 83,186 78,183 72,183 65,185 57,186 51,185 47,180 44,173 42,166 39,161 34,158 27,156 20,153 15,149 14,143 " +
        "15,135 17,128 17,122 14,117 9,112 4,106 2,100 4,94 9,88 14,83 17,78 17,72 15,65 14,57 15,51 20,47 27,44 34,42 39,39 42,34 " +
        "44,27 47,20 51,15 57,14 65,15 72,17 78,17 83,14 88,9 94,4"
    ).split(' ').map { p -> p.split(',').let { it[0].toFloat() to it[1].toFloat() } }

@Composable
private fun BadgeSampler() {
    Row(Modifier.background(Omb.colors.surface).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        BandBadge(BadgeTone.PRIMARY, BandFace.Clock("09", "41"), Modifier.size(96.dp), accents = true)
        BandBadge(BadgeTone.NEUTRAL, BandFace.Searching, Modifier.size(96.dp))
        BandBadge(BadgeTone.MINT, BandFace.Battery(82), Modifier.size(96.dp), morph = rememberBadgeMorph(running = false))
        BandBadge(BadgeTone.SUN, BandFace.Searching, Modifier.size(96.dp))
        BandBadge(BadgeTone.ROSE, BandFace.Version(1), Modifier.size(96.dp))
        BandBadge(BadgeTone.ROSE, BandFace.Blocked, Modifier.size(96.dp))
        DeviceGlyph(watch = false)
        DeviceGlyph(watch = true)
    }
}

@Preview(name = "Setup badges, light")
@Composable
private fun BadgesLightPreview() = OpenMemeBandTheme(darkTheme = false) { BadgeSampler() }

@Preview(name = "Setup badges, dark")
@Composable
private fun BadgesDarkPreview() = OpenMemeBandTheme(darkTheme = true) { BadgeSampler() }
