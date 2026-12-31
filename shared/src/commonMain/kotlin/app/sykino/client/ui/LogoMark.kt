// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import app.sykino.sys.JavaRandom
import app.sykino.sys.nowMs
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import app.sykino.client.ui.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.withStyle
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch

// The Gaze mark on a 100-unit square (same shapes as docs/brand/sykino-icon.svg): a projector lens,
// the eye, pouring a cone of warm light across a navy tile.
private val navyLow = Color(0xFF070B22)
private val navyHigh = Color(0xFF22306E)
private val ring = Color(0xFFFFF1C7)
private val beamHot = Color(0xFFFFF4D6)
private val beamGold = Color(0xFFFFD27A)
private val beamAmber = Color(0xFFFFB547)
/** The lens's glass, light to deep. Only a var so previews can try other colours (LensPreviewTest). */
internal var lensGlass = Triple(Color(0xFFB5CCFF), Color(0xFF3D5BD9), Color(0xFF16236B))
private val lensLight get() = lensGlass.first
private val lensMid get() = lensGlass.second
private val lensDeep get() = lensGlass.third
private val lensAt = Offset(32f, 66f)
// the beam's middle line, in degrees above the horizontal, and half its spread
private const val BEAM_AIM = 40f
private const val BEAM_HALF = 22f

// the night sky: small stars, plus three four-pointed sparkles (the "Twinkle" sky)
private class SkyStar(val x: Float, val y: Float, val r: Float, val alpha: Float)
private val stars = listOf(
    SkyStar(3f, 44.7f, 0.36f, 0.91f),
    SkyStar(28.2f, 21.9f, 0.4f, 0.6f),
    SkyStar(58.8f, 82.7f, 0.36f, 0.49f),
    SkyStar(23.5f, 30.8f, 0.35f, 0.48f),
    SkyStar(3f, 38.4f, 0.56f, 0.41f),
    SkyStar(61.1f, 95.9f, 0.48f, 0.36f),
    SkyStar(71.7f, 80.8f, 0.47f, 0.46f),
    SkyStar(80.0f, 94.8f, 0.68f, 0.87f),
    SkyStar(43.1f, 25.5f, 0.36f, 0.97f),
    SkyStar(87.4f, 3f, 0.64f, 0.71f),
    SkyStar(92.8f, 97f, 0.51f, 0.68f),
    SkyStar(22.6f, 4.8f, 0.37f, 0.42f),
)
private class SkySparkle(val at: Offset, val size: Float, val color: Color, val alpha: Float)
private val sparkles = listOf(
    SkySparkle(Offset(14f, 14f), 4.2f, Color(0xFFFFF6DD), 1f),
    SkySparkle(Offset(44f, 9f), 2.4f, Color.White, 0.9f),
    SkySparkle(Offset(80f, 82f), 2.8f, Color(0xFFFFE7A8), 0.85f),
)

/** A four-pointed star with pinched sides. */
private fun DrawScope.sparkle(c: Offset, s: Float, color: Color, alpha: Float) {
    if (s <= 0f || alpha <= 0f) return
    // one outline made once, moved and sized to each star: a new path on every frame was worked out afresh by the
    // graphics chip each time (dozens of them a frame in the start screen's sky)
    translate(c.x, c.y) { scale(s, s, pivot = Offset.Zero) { drawPath(sparkleShape, color, alpha = alpha) } }
}

private val sparkleShape by lazy {
    val q = 0.18f
    Path().apply {
        moveTo(0f, -1f)
        quadraticTo(q, -q, 1f, 0f)
        quadraticTo(q, q, 0f, 1f)
        quadraticTo(-q, q, -1f, 0f)
        quadraticTo(-q, -q, 0f, -1f)
        close()
    }
}

/**
 * The warm glow behind the logo, centred on the beam: brightest where the light leaves the tile
 * near its top-right corner (the beam's middle runs from the lens towards that corner). Drawn around a mark
 * of [size] at the origin; it spills past the mark's edges.
 */
private fun DrawScope.halo(size: Float, strength: Float) {
    if (strength <= 0f) return
    // along the beam's middle line, where it leaves the tile near the top-right corner
    val exit = Offset(size * 0.98f, size * 0.12f)
    val r = size * 1.05f
    drawCircle(Brush.radialGradient(listOf(beamGold.copy(alpha = 0.60f * strength), beamAmber.copy(alpha = 0.24f * strength),
        lensMid.copy(alpha = 0.08f * strength), Color.Transparent), center = exit, radius = r), r, exit)
    // a softer second glow further back along the beam, so the light reads as one direction
    val back = Offset(size * 0.70f, size * 0.36f)
    drawCircle(Brush.radialGradient(listOf(beamGold.copy(alpha = 0.18f * strength), Color.Transparent), center = back, radius = size * 0.8f), size * 0.8f, back)
    // a soft lift all round, so the tile floats
    val m = Offset(size / 2, size / 2)
    drawCircle(Brush.radialGradient(listOf(lensMid.copy(alpha = 0.18f * strength), Color.Transparent), center = m, radius = size * 0.85f), size * 0.85f, m)
}

/**
 * Draws the mark. [tile] fades the navy square in, [beam] opens the cone of light (0 = shut, 1 = full),
 * [lens] grows the lens, [rim] draws its cream ring round from the top, [shine] dims or brightens the
 * light (a projector's flicker), [sky] fades the stars in, [twinkle] (0..1, looping) makes the sparkles
 * breathe one after another, [spark] is a point of light blooming where the lens sits, and [aim] swings
 * the beam up (or down, below 0) by that many degrees, about the lens. [ting] (0..1) is one glint flashing
 * on the glass, the opening's last touch, and [glass] fades the whole lens in where it stands. [power] is the lamp behind
 * the lens: at 0 its ring and glass are dark, as on a projector that's switched off.
 */
private fun DrawScope.gaze(tile: Float = 1f, beam: Float = 1f, lens: Float = 1f, shine: Float = 1f, sky: Float = 1f, twinkle: Float = 0f,
                           rim: Float = 1f, spark: Float = 0f, aim: Float = 0f, ting: Float = 0f, glass: Float = 1f, power: Float = 1f, side: Float = size.minDimension) {
    val k = side / 100f
    scale(k, k, pivot = Offset.Zero) {
        val square = Path().apply {
            addRoundRect(androidx.compose.ui.geometry.RoundRect(0f, 0f, 100f, 100f, androidx.compose.ui.geometry.CornerRadius(23f)))
        }
        drawPath(square, Brush.linearGradient(listOf(navyLow, navyHigh), start = Offset(0f, 100f), end = Offset(100f, 0f)), alpha = tile)
        clipPath(square) {
            if (sky > 0f) {
                // each star comes in at its own moment while sky goes 0 -> 1
                stars.forEachIndexed { i, st ->
                    val a = ((sky * (stars.size + 4) - i) / 4f).coerceIn(0f, 1f)
                    drawCircle(Color.White, st.r, Offset(st.x, st.y), alpha = st.alpha * a * tile)
                }
                sparkles.forEachIndexed { i, sp ->
                    val a = ((sky * 3f - i)).coerceIn(0f, 1f) * tile
                    val breathe = 1f + 0.25f * kotlin.math.sin((twinkle + i / 3f) * 2f * kotlin.math.PI.toFloat())
                    if (i == 0) drawCircle(Color(0xFFFFE7A8), 3f * breathe, sp.at, alpha = 0.35f * a)
                    sparkle(sp.at, sp.size * breathe, sp.color, sp.alpha * a)
                }
            }
            if (beam > 0f) rotate(-aim, lensAt) {
                // the beam heads for the top-right corner (40° up) and opens out from its middle line
                val far = 150f
                fun edge(deg: Float) = Offset(lensAt.x + far * kotlin.math.cos(app.sykino.sys.toRadians(deg.toDouble())).toFloat(),
                    lensAt.y - far * kotlin.math.sin(app.sykino.sys.toRadians(deg.toDouble())).toFloat())
                fun cone(half: Float) = Path().apply {
                    val lo = edge(BEAM_AIM - half); val hi = edge(BEAM_AIM + half)
                    moveTo(lensAt.x, lensAt.y); lineTo(hi.x, hi.y); lineTo(lo.x, lo.y); close()
                }
                val light = Brush.linearGradient(listOf(beamHot, beamGold.copy(alpha = 0.55f), beamAmber.copy(alpha = 0.08f)),
                    start = Offset(22f, 74.4f), end = Offset(104.8f, 4.9f))
                // the glow around the beam: a few wider, fainter cones, so its edges fade out softly
                for ((spread, a) in listOf(5f to 0.07f, 3f to 0.10f, 1.5f to 0.14f)) drawPath(cone((BEAM_HALF + spread) * beam), light, alpha = a * shine)
                drawPath(cone(BEAM_HALF * beam), light, alpha = shine)
            }
            // dust in the light: it stays where it is while the beam sweeps (only the light moves)
            if (beam > 0f) {
                val dust = beam.coerceIn(0f, 1f) * (if (power < 1f) shine.coerceIn(0f, 1f) else 1f)
                drawCircle(Color.White, 0.9f, Offset(56.1f, 41.8f), alpha = 0.8f * dust)
                drawCircle(Color.White, 0.7f, Offset(76.6f, 35.1f), alpha = 0.6f * dust)
                drawCircle(Color.White, 0.6f, Offset(62.1f, 30.3f), alpha = 0.6f * dust)
            }
            if (lens > 0f) {
                // a cream ring round a blue glass lens with one highlight
                drawCircle(navyLow, 21f * lens, lensAt, alpha = glass)
                if (rim >= 1f) drawCircle(ring, 21f * lens, lensAt, alpha = glass * (0.45f + 0.55f * power), style = Stroke(4.5f * lens))
                drawCircle(Brush.radialGradient(listOf(lensLight, lensMid, lensDeep), center = lensAt + Offset(-3f, -3.5f), radius = 16f * lens),
                    12.5f * lens, lensAt, alpha = glass * (0.35f + 0.65f * power))
                drawCircle(Color.White, 3.4f * lens, lensAt + Offset(-4.5f, -4.5f) * lens, alpha = 0.9f * glass * (0.28f + 0.72f * power))
            }
            if (ting > 0f && ting < 1f) {
                // a glint on the glass: a small star flaring up and gone, turning a little as it does
                val flare = kotlin.math.sin(ting * kotlin.math.PI.toFloat())
                val at = lensAt + Offset(-4.5f, -4.5f)
                drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.7f), Color.Transparent), center = at, radius = 9f * flare + 0.1f),
                    9f * flare + 0.1f, at, alpha = flare)
                rotate(40f * ting, at) { sparkle(at, 11f * flare, Color.White, flare) }
            }
            if (rim > 0f && rim < 1f) drawArc(ring, -90f, 360f * rim, false, topLeft = lensAt - Offset(21f, 21f),
                size = androidx.compose.ui.geometry.Size(42f, 42f), style = Stroke(4.5f, cap = androidx.compose.ui.graphics.StrokeCap.Round))
        }
        if (spark > 0f) {
            // the first light: a white point with a warm bloom, before the lens is there
            drawCircle(Brush.radialGradient(listOf(Color.White, beamHot.copy(alpha = 0.6f), beamGold.copy(alpha = 0f)), center = lensAt, radius = 26f * spark),
                26f * spark, lensAt, alpha = spark.coerceAtMost(1f))
            sparkle(lensAt, 9f * spark, Color.White, spark.coerceAtMost(1f))
        }
    }
}

/** "sykino" with "sy" (eye) in the beam's gold: the name as it sits beside the mark. */
fun sykinoName() = androidx.compose.ui.text.buildAnnotatedString {
    withStyle(androidx.compose.ui.text.SpanStyle(brush = Jb.logoGradient)) { append("sy") }
    append("kino")
}

/**
 * The start screen's tile as if cut out of the night sky: a soft shadow grows under it as it lifts
 * ([lift] 0..1), drawn before the tile.
 */
private fun DrawScope.cutOut(cut: Float, lift: Float) {
    if (lift <= 0f) return
    val k = size.minDimension / 100f
    // a few widening, fainter outlines below the tile: a shadow without a blur
    for (i in 1..4) {
        val grow = i * 2.2f * k
        drawRoundRect(Color.Black.copy(alpha = 0.10f * lift), topLeft = Offset(-grow, -grow + 4f * k * lift * i / 4f),
            size = androidx.compose.ui.geometry.Size(size.width + 2 * grow, size.height + 2 * grow),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(23f * k + grow))
    }
}

/**
 * The cut itself, over the tile: a line of light running round its edge from the top ([cut] 0..1), its
 * bright head leading, and fading to the faint rim the icon keeps once the tile has filled in.
 */
private fun DrawScope.cutEdge(cut: Float, tile: Float, fade: Float = 1f) {
    if (cut <= 0f || fade <= 0f) return
    val k = size.minDimension / 100f
    // bright while it's being cut, settling to a faint line as the tile fills in
    val bright = (1f - tile).coerceIn(0f, 1f)
    val stroke = Stroke(width = 1.4f * k, cap = androidx.compose.ui.graphics.StrokeCap.Round)
    // the whole edge (the start screen, every frame): one outline on the 100-unit square, kept and sized here
    if (cut >= 1f) {
        scale(k, k, pivot = Offset.Zero) { drawPath(tileEdge, beamHot, alpha = (0.10f + 0.6f * bright) * fade, style = Stroke(width = 1.4f)) }
        return
    }
    val edge = Path().apply {
        addRoundRect(androidx.compose.ui.geometry.RoundRect(0.5f * k, 0.5f * k, 99.5f * k, 99.5f * k,
            androidx.compose.ui.geometry.CornerRadius(22.5f * k)))
    }
    val measure = androidx.compose.ui.graphics.PathMeasure().apply { setPath(edge, false) }
    val length = measure.length
    val traced = Path()
    measure.getSegment(0f, length * cut, traced, true)
    drawPath(traced, beamHot, alpha = (0.10f + 0.6f * bright) * fade, style = stroke)
    run {
        val head = measure.getPosition(length * cut)
        drawCircle(Brush.radialGradient(listOf(Color.White, beamHot.copy(alpha = 0f)), center = head, radius = 6f * k), 6f * k, head)
    }
}

private val tileEdge by lazy {
    Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(0.5f, 0.5f, 99.5f, 99.5f, androidx.compose.ui.geometry.CornerRadius(22.5f))) }
}

/**
 * The start screen's far-off clouds and the wash of light round the logo, each a soft blend painted once into a
 * small picture and stretched where it goes: drawn as blends on every frame, these big, see-through circles were
 * most of what a TV's or phone's graphics chip had to do for the whole screen.
 */
private val cloudPuff = Baked(96) {
    drawCircle(Brush.radialGradient(listOf(Color.White, Color.White.copy(alpha = 0.35f), Color.Transparent)), size.minDimension / 2)
}
private val roomWash = Baked(96) {
    drawCircle(Brush.radialGradient(listOf(beamGold.copy(alpha = 0.10f), lensMid.copy(alpha = 0.16f), Color.Transparent)), size.minDimension / 2)
}

// when the flare on the lens opens into the beam, on the opening's clock
private const val HIT_MS = 1140

/**
 * The whole mark as one line, on the 100-unit square: in along the beam's lower edge, round the lens,
 * out along its upper edge to the tile's top, and once round the tile.
 */
private val threadLine by lazy {
    Path().apply {
        moveTo(100f, 43.9f)
        arcTo(androidx.compose.ui.geometry.Rect(lensAt.x - 21f, lensAt.y - 21f, lensAt.x + 21f, lensAt.y + 21f),
            -(BEAM_AIM - BEAM_HALF), 360f - 2 * BEAM_HALF, false)
        lineTo(67.1f, 0f)
        lineTo(77f, 0f)
        arcTo(androidx.compose.ui.geometry.Rect(54f, 0f, 100f, 46f), -90f, 90f, false)
        arcTo(androidx.compose.ui.geometry.Rect(54f, 54f, 100f, 100f), 0f, 90f, false)
        arcTo(androidx.compose.ui.geometry.Rect(0f, 54f, 46f, 100f), 90f, 90f, false)
        arcTo(androidx.compose.ui.geometry.Rect(0f, 0f, 46f, 46f), 180f, 90f, false)
        lineTo(67.1f, 0f)
    }
}
private val threadMeasure by lazy { androidx.compose.ui.graphics.PathMeasure().apply { setPath(threadLine, false) } }

/**
 * A thread of light drawing the mark in one go, never lifting ([p] 0..1 of the way), a bright point
 * leading it; [fade] dims it once the mark has filled in under it.
 */
private fun DrawScope.thread(p: Float, fade: Float) {
    if (p <= 0f || fade <= 0f) return
    val k = size.minDimension / 100f
    scale(k, k, pivot = Offset.Zero) {
        val length = threadMeasure.length
        val drawn = Path()
        threadMeasure.getSegment(0f, length * p.coerceAtMost(1f), drawn, true)
        val cap = androidx.compose.ui.graphics.StrokeCap.Round
        val join = androidx.compose.ui.graphics.StrokeJoin.Round
        // a soft glow as two wider, fainter strokes (no blur), then the bright thread itself
        drawPath(drawn, beamAmber, alpha = 0.14f * fade, style = Stroke(6.5f, cap = cap, join = join))
        drawPath(drawn, beamGold, alpha = 0.40f * fade, style = Stroke(3.2f, cap = cap, join = join))
        drawPath(drawn, beamHot, alpha = fade, style = Stroke(1.4f, cap = cap, join = join))
        if (p < 1f) {
            val head = threadMeasure.getPosition(length * p)
            drawCircle(Brush.radialGradient(listOf(beamHot.copy(alpha = 0.9f), beamGold.copy(alpha = 0.35f), Color.Transparent), center = head, radius = 15f),
                15f, head, alpha = fade)
            drawCircle(Color.White, 1.7f, head, alpha = fade)
        }
    }
}

/** A star in the start screen's sky, placed as fractions of the screen. */
private class NightStar(val x: Float, val y: Float, val r: Float, val alpha: Float, val color: Color, val sparkle: Boolean, val phase: Float, val speed: Int)

private fun nightSky(count: Int): List<NightStar> {
    val rnd = JavaRandom(7)
    val tints = listOf(Color.White, Color.White, Color.White, Color(0xFFFFF1C7), Color(0xFFDCE6FF), Color(0xFFFFE3A6))
    return List(count) { i ->
        val sparkle = i % 14 == 0
        NightStar(rnd.nextFloat(), rnd.nextFloat(),
            r = if (sparkle) 2.2f + rnd.nextFloat() * 2.4f else 0.5f + rnd.nextFloat() * rnd.nextFloat() * 1.6f,
            alpha = 0.25f + rnd.nextFloat() * 0.7f, color = tints[rnd.nextInt(tints.size)], sparkle = sparkle,
            phase = rnd.nextFloat(), speed = 1 + rnd.nextInt(2))
    }
}

/**
 * The name closing in ([n] 0..1): its letters start set wide apart and faint, and draw together into the
 * word as they light up, one after another; then a gold glint ([g] 0..1) runs across it. [letters] are
 * the letters' boxes once the words are laid out, [pad] room kept either side for the letters to start
 * in. Read only while drawing, so the words are laid out once and just redrawn, and kept in their own
 * layer the whole time: switching it off as the glint ended nudged the letters for a frame.
 */
private fun Modifier.nameClose(letters: () -> List<androidx.compose.ui.geometry.Rect>, n: () -> Float, g: () -> Float, pad: Dp = 34.dp) = graphicsLayer {
    compositingStrategy = CompositingStrategy.Offscreen
}.drawWithContent {
    val p = n()
    val glint = g()
    if (p >= 1f) drawContent() else if (p > 0f) {
        val boxes = letters()
        val count = if (boxes.isEmpty()) 6 else boxes.size
        val edge = pad.toPx()
        val wide = size.width - 2 * edge
        // each letter's column: from halfway to the letter before it to halfway to the next
        fun leftOf(i: Int) = when {
            i <= 0 -> -size.width
            i >= count -> size.width * 2
            boxes.isEmpty() -> edge + wide * i / count
            else -> edge + (boxes[i - 1].right + boxes[i].left) / 2
        }
        val u = 1f - p
        val e = 1f - u * u * u * u * u
        for (i in 0 until count) {
            val a = (p * 2.2f - i * 0.12f).coerceIn(0f, 1f)
            if (a <= 0f) continue
            val mid = if (boxes.isEmpty()) edge + wide * (i + 0.5f) / count else edge + boxes[i].center.x
            translate((mid - size.width / 2) * 0.5f * (1f - e), 0f) {
                clipRect(leftOf(i), 0f, leftOf(i + 1), size.height) {
                    this@drawWithContent.drawContent()
                    // dimmed in place: only this letter's column is touched
                    if (a < 1f) drawRect(Color.Black, Offset(-size.width, 0f), androidx.compose.ui.geometry.Size(size.width * 3, size.height),
                        alpha = a, blendMode = androidx.compose.ui.graphics.BlendMode.DstIn)
                }
            }
        }
    }
    if (glint > 0f && glint < 1f) {
        val band = size.width * 0.28f
        val x = -band + (size.width + 2 * band) * glint
        drawRect(Brush.horizontalGradient(listOf(Color.Transparent, beamHot.copy(alpha = 0.9f), Color.Transparent), startX = x - band / 2, endX = x + band / 2),
            blendMode = androidx.compose.ui.graphics.BlendMode.SrcAtop)
    }
}.padding(horizontal = pad)

/**
 * The projector's light thrown right across the screen: the logo's own beam carried on past the tile,
 * from the lens at [from] towards the top-right, [grow] wide (0..1) and [strength] bright, with dust
 * drifting in it ([drift], seconds).
 */
private fun DrawScope.throwLight(from: Offset, grow: Float, strength: Float, drift: Float, motes: Int = 16) {
    if (strength <= 0.005f || grow <= 0f) return
    val far = kotlin.math.hypot(size.width, size.height)
    fun dir(deg: Float): Offset {
        val r = app.sykino.sys.toRadians(deg.toDouble())
        return Offset(kotlin.math.cos(r).toFloat(), -kotlin.math.sin(r).toFloat())
    }
    val light = Brush.linearGradient(listOf(beamHot.copy(alpha = 0.50f), beamGold.copy(alpha = 0.20f), beamAmber.copy(alpha = 0f)),
        start = from, end = from + dir(BEAM_AIM) * (far * 0.8f))
    // a wider, fainter cone first, so its edges are soft
    for ((spread, a) in listOf(4f to 0.35f, 0f to 1f)) {
        val half = (BEAM_HALF + spread) * grow
        val lo = from + dir(BEAM_AIM - half) * far
        val hi = from + dir(BEAM_AIM + half) * far
        drawPath(Path().apply { moveTo(from.x, from.y); lineTo(hi.x, hi.y); lineTo(lo.x, lo.y); close() }, light, alpha = a * strength)
    }
    val unit = 1.dp.toPx()
    for (i in 0 until motes) {
        val seed = i * 0.618034f
        val along = (seed * 7.3f + drift * (0.03f + 0.02f * (i % 3))) % 1f
        val off = ((seed * 3.7f) % 1f * 2f - 1f) * BEAM_HALF * 0.85f * grow
        val p = from + dir(BEAM_AIM + off) * (far * (0.12f + 0.6f * along))
        drawCircle(Color.White, (0.7f + (i % 4) * 0.35f) * unit, p, alpha = strength * 0.7f * kotlin.math.sin(along * kotlin.math.PI.toFloat()))
    }
}

/**
 * "Your films, beautifully." coming in word by word: each rises, sharpens and lights up in turn (the last
 * one in warm gold), then a thin gold line draws out from the middle under them. [p] runs 0..1.
 */
@Composable
private fun Tagline(p: () -> Float, modifier: Modifier = Modifier) {
    val words = listOf("Your", "films,", "beautifully.")
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            words.forEachIndexed { i, w ->
                val last = i == words.lastIndex
                Text(w, fontSize = 16.sp, letterSpacing = 0.6.sp, fontWeight = if (last) FontWeight.SemiBold else FontWeight.Normal,
                    style = if (last) androidx.compose.ui.text.TextStyle(brush = Brush.horizontalGradient(listOf(beamHot, beamGold))) else androidx.compose.ui.text.TextStyle.Default,
                    color = if (last) Color.Unspecified else Jb.textDim,
                    modifier = Modifier.graphicsLayer {
                        // each word has its own slice of the time, overlapping the next
                        val t = ((p() * 1.6f - i * 0.25f) / 0.75f).coerceIn(0f, 1f)
                        val e = 1f - (1f - t) * (1f - t) * (1f - t)
                        alpha = e
                        translationY = (1f - e) * 12.dp.toPx()
                        val sc = 0.92f + 0.08f * e
                        scaleX = sc; scaleY = sc
                    })
            }
        }
        // the gold line under it, drawn out from the middle once the words are in
        Box(Modifier.padding(top = 10.dp).size(width = 120.dp, height = 1.5.dp).drawBehind {
            val t = ((p() - 0.55f) / 0.45f).coerceIn(0f, 1f)
            val e = 1f - (1f - t) * (1f - t)
            if (e <= 0f) return@drawBehind
            val w = size.width * e
            drawRect(Brush.horizontalGradient(listOf(Color.Transparent, beamGold.copy(alpha = 0.85f), Color.Transparent),
                startX = (size.width - w) / 2, endX = (size.width + w) / 2),
                topLeft = Offset((size.width - w) / 2, 0f), size = androidx.compose.ui.geometry.Size(w, size.height))
        })
    }
}

/**
 * Everything the start animation will draw, drawn once very faintly while the screen is still dark: the
 * graphics card prepares each new kind of drawing the first time it meets it, which took a long frame in
 * the middle of the animation (the thread of light, the flare, the glint over the name).
 */
@Composable
private fun WarmUp(modifier: Modifier) = Box(modifier.graphicsLayer { alpha = 0.02f }) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(Modifier.size(140.dp)) {
            halo(size.minDimension, 1f)
            cutOut(1f, 1f)
            gaze(tile = 1f, beam = 1f, lens = 1f, shine = 1f, sky = 1f, twinkle = 0.5f, rim = 1f, spark = 1f, ting = 0.5f, glass = 0.5f)
            cutEdge(1f, 1f, 1f)
            thread(0.5f, 1f)
            throwLight(Offset(size.width * 0.32f, size.height * 0.66f), 1f, 1f, 1f)
            sparkle(center, size.minDimension * 0.1f, Color.White, 1f)
            drawCircle(Brush.radialGradient(listOf(beamGold.copy(alpha = 0.10f), lensMid.copy(alpha = 0.16f), Color.Transparent)), size.minDimension / 2)
        }
        Text(remember { sykinoName() }, fontSize = 46.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-1).sp,
            modifier = Modifier.nameClose({ emptyList() }, { 0.5f }, { 0.5f }))
        Text("Your films, beautifully.", color = Jb.textDim, fontSize = 16.sp, letterSpacing = 0.4.sp)
    }
}

/**
 * What the start animation is doing, for the app underneath it. [playing]: its animation is running, so
 * the page below holds back from building what it loaded (that took long frames, a stutter in the
 * middle of it); [covering]: it hides the whole app, which then isn't drawn at all.
 */
object Intro {
    var playing by mutableStateOf(false)
    var covering by mutableStateOf(true)
}

/**
 * Start screen, the logo drawn in one line: in the dark a thread of light comes in along the beam's
 * edge, runs round the lens, out again and once round the tile, never lifting. As it closes, a flare
 * goes off on the lens and opens into the beam, across the tile and on over the whole screen for a
 * moment; the tile fills with colour under the line, the night sky lights up outwards from it, the name's
 * letters draw together with a gold glint passing over them, the tagline rises and a glint flashes on
 * the lens. It ends with a short fade.
 * The same opening on every device (PC, phone, TV, Beautify on or off): what's costly to draw is painted once and
 * stretched, so a phone's or TV's graphics chip keeps up with it. [light] (a device learnt to draw slowly): fewer
 * stars and specks of dust, nothing else left out.
 */
@Composable
fun Splash(light: Boolean = false, holdMs: Long = 0, caption: String? = null, onDone: () -> Unit) {
    // the thread of light drawing the mark, and its fading once the mark has filled in
    val line = remember { Animatable(0f) }
    val lineOut = remember { Animatable(0f) }
    val spark = remember { Animatable(0f) }
    val tile = remember { Animatable(0f) }
    val glass = remember { Animatable(0f) }
    val beam = remember { Animatable(0f) }
    val shine = remember { Animatable(0.35f) }
    val sky = remember { Animatable(0f) }
    val night = remember { Animatable(0f) }
    val glow = remember { Animatable(0f) }
    val name = remember { Animatable(0f) }
    val glint = remember { Animatable(0f) }
    val tagline = remember { Animatable(0f) }
    val leave = remember { Animatable(0f) }
    // the beam thrown across the screen, the push the logo gets as the light hits, the shadow it keeps,
    // and the glint on the lens at the end
    val flash = remember { Animatable(0f) }
    val kick = remember { Animatable(0f) }
    val lift = remember { Animatable(0f) }
    val ting = remember { Animatable(0f) }
    var letters by remember { mutableStateOf(emptyList<androidx.compose.ui.geometry.Rect>()) }
    var stage by remember { mutableStateOf<androidx.compose.ui.layout.LayoutCoordinates?>(null) }
    var piece by remember { mutableStateOf<androidx.compose.ui.layout.LayoutCoordinates?>(null) }
    val calm = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
    val steady = CubicBezierEasing(0.5f, 0f, 0.25f, 1f)
    val stars = remember { nightSky(900) }
    // until the animation starts: everything it draws, drawn faintly once (see WarmUp)
    var warming by remember { mutableStateOf(true) }
    // from the still moment before the fade: drawn as it will be while fading (a layer of its own), so the
    // fade's first frame doesn't have to set that up
    var readyToLeave by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
      // whatever goes wrong in the opening, it ends: the app is never left behind it
      try {
        val began = nowMs()
        // let the app's first, heavy frames pass (the window settling, the first page being built behind),
        // so the whole opening plays smoothly: it starts once a quarter second has passed without a slow
        // frame (1.5 s at most). Slow is a real hitch (45 ms): a TV that steadily shows every other frame
        // (33 ms) is calm, and waited the whole 1.5 s before
        kotlinx.coroutines.withTimeoutOrNull(1500) {
            var last = androidx.compose.runtime.withFrameNanos { it }
            var calmSince = last
            while (last - calmSince < 250_000_000L) {
                val now = androidx.compose.runtime.withFrameNanos { it }
                if (now - last > 45_000_000L) calmSince = now
                last = now
            }
        }
        warming = false
        Intro.playing = true
        app.sykino.client.TourProbe.mark("intro steps")
        // every step is placed on the animation clock (start, length), so the timing holds on any device
        listOf(
            // about two and a half seconds: the thread draws the whole mark, slow to start and to end…
            launch { line.animateTo(1f, tween(1020, 80, steady)) },
            // …and as it closes a flare goes off on the lens, the mark filling in under the line
            launch { spark.animateTo(1.25f, tween(200, HIT_MS - 160, calm)); spark.animateTo(0f, tween(420)) },
            launch { tile.animateTo(1f, tween(520, 1000, FastOutSlowInEasing)) },
            launch { glass.animateTo(1f, tween(420, 1020, FastOutSlowInEasing)) },
            launch { lift.animateTo(1f, tween(650, 1050, calm)) },
            launch { lineOut.animateTo(1f, tween(550, 1150, LinearEasing)) },
            // the flare opens into the beam, warming up with a couple of soft flickers; it carries on over
            // the whole screen for a moment, and the logo takes a small push as it hits (HIT_MS)
            launch { beam.animateTo(1f, tween(700, HIT_MS - 20, calm)) },
            launch {
                shine.animateTo(1f, androidx.compose.animation.core.keyframes {
                    durationMillis = 700; delayMillis = HIT_MS - 20
                    0.35f at 0 using calm; 1f at 240 using FastOutSlowInEasing; 0.8f at 360 using FastOutSlowInEasing; 1f at 500 using FastOutSlowInEasing; 0.94f at 600; 1f at 700
                })
            },
            launch { flash.animateTo(1f, tween(260, HIT_MS, calm)); flash.animateTo(0.22f, tween(900, easing = FastOutSlowInEasing)) },
            launch { kick.animateTo(1f, tween(140, HIT_MS, calm)); kick.animateTo(0f, tween(420, easing = calm)) },
            launch { glow.animateTo(1f, tween(900, HIT_MS, calm)) },
            // the night lights up outwards from the logo, the stars on the tile with it
            launch { night.animateTo(1f, tween(850, 1050, LinearEasing)) },
            launch { sky.animateTo(1f, tween(700, 1150, calm)) },
            // the name draws together; the tagline right behind it; the glints last
            launch { name.animateTo(1f, tween(700, 1300, LinearEasing)) },
            launch { tagline.animateTo(1f, tween(700, 1700, LinearEasing)) },
            launch { ting.animateTo(1f, tween(600, 1850, LinearEasing)) },
            launch { glint.animateTo(1f, tween(650, 1900, FastOutSlowInEasing)) },
        ).joinAll()
        // all still now but the stars: the page below can build what it loaded, before the fade
        Intro.playing = false
        readyToLeave = true
        app.sykino.client.TourProbe.mark("intro still")
        // first start: stay while the server search runs in the background
        delay((holdMs - (nowMs() - began)).coerceAtLeast(0))
        // the app is drawn underneath from now (its pictures' first drawing took a long frame), while all
        // that moves here is the stars, then the fade
        Intro.covering = false
        delay(200L)
        app.sykino.client.TourProbe.mark("intro fade")
        // a soft, unhurried fade into the app
        leave.animateTo(1f, tween(380, easing = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)))
        onDone()
      } catch (e: kotlinx.coroutines.CancellationException) { throw e
      } catch (e: Throwable) { Intro.playing = false; Intro.covering = false; onDone() }
    }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { Intro.playing = false; Intro.covering = false } }
    // seconds since the opening began, for the dust drifting in the light
    val drift = remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    LaunchedEffect(warming) {
        if (warming) return@LaunchedEffect
        val t0 = androidx.compose.runtime.withFrameNanos { it }
        while (true) androidx.compose.runtime.withFrameNanos { drift.floatValue = (it - t0) / 1e9f }
    }
    // the stars twinkle (with Beautify off too: the opening is the same everywhere)
    val time = rememberInfiniteTransition(label = "night")
    val twinkle by time.animateFloat(0f, 1f, infiniteRepeatable(tween(2600, easing = LinearEasing)), label = "twinkle")
    val shimmer by time.animateFloat(0f, 1f, infiniteRepeatable(tween(6000, easing = LinearEasing)), label = "shimmer")
    // a phone or TV fades out by dimming each thing it draws: painting the whole screen off-screen on every frame of
    // the fade is too much for its graphics chip. A PC keeps the layer (there the dimming doesn't reach the parts
    // drawn in layers of their own)
    val lightFade = !app.sykino.client.LocalPlatform.current.isPc
    Box(
        Modifier.fillMaxSize().graphicsLayer {
            alpha = (if (readyToLeave) 0.999f else 1f) * (1f - leave.value)
            if (lightFade) compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha
        }.background(Jb.bgDeep)
            .onGloballyPositioned { stage = it }.drawBehind {
            // where the tile sits on this screen
            val tileAt = stage?.let { st -> piece?.takeIf { it.isAttached }?.let { st.localBoundingBoxOf(it) } }
            val c = tileAt?.center ?: Offset(size.width / 2, size.height * 0.42f)
            // soft coloured clouds far off in the night, drifting slowly (one soft puff, tinted and stretched)
            if (night.value > 0f) {
                val turn = (shimmer * 2f * kotlin.math.PI).toFloat()
                listOf(
                    Triple(Offset(0.18f, 0.22f), Color(0xFF3B2F7A), 0.55f),
                    Triple(Offset(0.85f, 0.70f), Color(0xFF1F5C73), 0.50f),
                    Triple(Offset(0.70f, 0.15f), Color(0xFF6B4A1F), 0.40f),
                    Triple(Offset(0.12f, 0.85f), Color(0xFF2A3F80), 0.45f),
                ).forEachIndexed { i, (at, tint, big) ->
                    val sway = Offset(kotlin.math.sin(turn + i * 1.7f) * 0.025f, kotlin.math.cos(turn + i) * 0.02f)
                    val cc = Offset((at.x + sway.x) * size.width, (at.y + sway.y) * size.height)
                    val rr = size.minDimension * big
                    drawImage(cloudPuff.image, dstOffset = androidx.compose.ui.unit.IntOffset((cc.x - rr).toInt(), (cc.y - rr).toInt()),
                        dstSize = androidx.compose.ui.unit.IntSize((2 * rr).toInt(), (2 * rr).toInt()), alpha = 0.20f * night.value,
                        colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(tint, androidx.compose.ui.graphics.BlendMode.Modulate),
                        filterQuality = androidx.compose.ui.graphics.FilterQuality.Low)
                }
            }
            // a faint wash of light across the room once the logo is lit
            val r = size.minDimension * 0.6f
            drawBaked(roomWash, c - Offset(r, r), androidx.compose.ui.geometry.Size(2 * r, 2 * r), alpha = glow.value)
            // the sky: each star lights up as the wave of light spreading from the logo reaches it, then twinkles
            if (night.value > 0f) {
                val reach = kotlin.math.hypot(size.width, size.height) * 0.75f
                val front = night.value * 1.25f
                val unit = 1.dp.toPx()
                // the same density of stars on every screen; fewer when the device is slow
                val area = (size.width / density) * (size.height / density)
                val count = (area / (if (light) 4000f else 3000f)).toInt().coerceIn(70, if (light) 240 else 420)
                val keepOut = tileAt?.inflate(6.dp.toPx())
                for (k in 0 until count) {
                    val s = stars[k]
                    val p = Offset(s.x * size.width, s.y * size.height)
                    // none where the tile is
                    if (keepOut != null && keepOut.contains(p)) continue
                    val far = (p - c).getDistance()
                    val on = ((front - far / reach) / 0.18f).coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }
                    if (on <= 0f) continue
                    val tw = 0.6f + 0.4f * kotlin.math.sin(((shimmer * s.speed + s.phase) * 2f * kotlin.math.PI).toFloat())
                    // stars right behind the logo and the name stay dim, so they keep the stage
                    val near = (far / (size.minDimension * 0.22f)).coerceIn(0.25f, 1f)
                    val a = s.alpha * on * tw * near
                    if (s.sparkle) {
                        drawCircle(s.color, s.r * 1.6f * unit, p, alpha = 0.12f * a)
                        sparkle(p, s.r * 2.2f * unit, s.color, a)
                    } else drawCircle(s.color, s.r * unit, p, alpha = a)
                }
            }
            // the projector's light, carried on from the tile's beam right across the screen
            if (tileAt != null) throwLight(tileAt.topLeft + Offset(tileAt.width * lensAt.x / 100f, tileAt.height * lensAt.y / 100f),
                beam.value, flash.value, drift.floatValue, motes = if (light) 10 else 16)
        },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Canvas(Modifier.size(140.dp).onGloballyPositioned { piece = it }.graphicsLayer {
                // a small push towards you as the light hits
                val z = 1f + 0.05f * kick.value; scaleX = z; scaleY = z
            }) {
                // the halo glows up behind the tile once it's lit
                halo(size.minDimension, glow.value)
                cutOut(1f, lift.value)
                gaze(tile = tile.value, beam = beam.value, lens = if (glass.value > 0f) 1f else 0f, shine = shine.value, sky = sky.value, twinkle = twinkle,
                    spark = spark.value, ting = ting.value, glass = glass.value)
                // the edge keeps a faint line of the light that drew it
                cutEdge(1f, 1f, lift.value)
                thread(line.value, 1f - lineOut.value)
            }
            // the name's letters draw together, then a gold glint runs across it. The animation is only read
            // while drawing (never here), so the words are laid out once and just redrawn, and they stay in
            // their own layer the whole time: switching it off as the glint ended nudged the letters for a frame
            val words = remember { sykinoName() }
            Text(words, fontSize = 46.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-1).sp,
                onTextLayout = { laid -> letters = List(words.length) { laid.getBoundingBox(it) } },
                modifier = Modifier.padding(top = 18.dp).nameClose({ letters }, { name.value }, { glint.value }))
            Tagline({ tagline.value }, Modifier.padding(top = 8.dp))
        }
        if (warming) WarmUp(Modifier.align(Alignment.TopStart))
        if (caption != null) Column(
            Modifier.align(Alignment.BottomCenter).padding(bottom = 80.dp).graphicsLayer { alpha = tagline.value },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // an endless sweep while the search runs
            val sweep by time.animateFloat(0f, 1f, infiniteRepeatable(tween(1300, easing = FastOutSlowInEasing)), label = "sweep")
            Box(Modifier.size(width = 160.dp, height = 3.dp).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.08f)).drawBehind {
                val w = size.width * 0.35f
                val x = (size.width + w) * sweep - w
                drawRoundRect(Brush.horizontalGradient(listOf(beamGold, lensMid), startX = x, endX = x + w),
                    topLeft = Offset(x, 0f), size = androidx.compose.ui.geometry.Size(w, size.height),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height))
            })
            Text(caption, color = Jb.textDim, fontSize = 14.sp, modifier = Modifier.padding(top = 14.dp))
        }
    }
}


/**
 * Loading: the beam sweeps slowly up and down inside the tile like a searchlight, flickering softly.
 * [dim]: the connection is gone, so the light is lower, as if searching for it.
 *
 * Kept light: one clock, stepped about 30 times a second (the sweep is slow, so it looks the same as
 * 60), read only while drawing (no recomposition), and the mark in its own layer so nothing around it
 * is redrawn. It waits between steps rather than asking for every frame and skipping most: each frame
 * asked for is a whole frame drawn, 240 a second on a fast PC screen.
 */
@Composable
fun LogoLoader(size: Dp = 64.dp, modifier: Modifier = Modifier, dim: Boolean = false) {
    val sweep = remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    // held still on a page under another one (a loading part of a film page under the player): it isn't seen there
    val onTop = LocalPageOnTop.current
    LaunchedEffect(onTop) {
        if (!onTop) return@LaunchedEffect
        while (true) {
            androidx.compose.runtime.withFrameMillis { now -> sweep.floatValue = (now % 2600) / 2600f }
            kotlinx.coroutines.delay(28)
        }
    }
    val low by androidx.compose.animation.core.animateFloatAsState(if (dim) 1f else 0f, tween(800), label = "low")
    Canvas(modifier.size(size).graphicsLayer()) {
        val p = sweep.floatValue * 2f * kotlin.math.PI.toFloat()
        // the flicker rides on the same clock, three times as fast as the sweep
        gaze(aim = 17f * kotlin.math.sin(p), beam = 0.9f - 0.2f * low, shine = (0.9f + 0.1f * kotlin.math.sin(3f * p)) * (1f - 0.45f * low),
            twinkle = sweep.floatValue)
    }
}

/**
 * The logo standing still (what [LogoLoader] flickers from). With [halo], a warm glow spills out
 * behind it (for big, calm places like sign-in; it reaches past the mark's own edges).
 */
@Composable
fun LogoMark(size: Dp = 64.dp, modifier: Modifier = Modifier, halo: Boolean = false) {
    Canvas(modifier.size(size)) { if (halo) halo(this.size.minDimension, 1f); gaze() }
}

/** How well the server can be reached, as the logo's beam shows it. */
enum class Signal(internal val beam: Float, internal val lamp: Float) {
    Good(1f, 1f),
    /** Very slow: the beam is low, and stutters now and then. */
    Slow(0.42f, 0.6f),
    /** Out of reach: the beam is out. */
    Lost(0f, 0f);

    companion object {
        /** As it is right now (see [app.sykino.client.data.Offline]). */
        val now get() = with(app.sykino.client.data.Offline) { if (on) Lost else if (slow) Slow else Good }
    }
}

/**
 * The light in the main pages' logos ([SignalLogo]). One for the whole app: every page has its own bar, and each would
 * otherwise break its beam again as it opened.
 */
internal object BeamLight {
    val beam = Animatable(1f)
    val lamp = Animatable(1f)
}

/**
 * Keeps [BeamLight] in step with [signal]. Lost: the beam flickers like a dying bulb and goes out. Slow: it sinks low, with
 * one short stutter every ten seconds. Good again: it catches and stays. Only ever a moment's flicker, then still, so it
 * neither tires the eyes nor keeps the app drawing; in performance mode there's no flicker at all.
 */
@Composable
fun KeepBeamLight(signal: Signal) {
    val still = LocalPerformance.current
    LaunchedEffect(signal, still) {
        val beam = BeamLight.beam; val lamp = BeamLight.lamp
        if (still) { beam.snapTo(signal.beam); lamp.snapTo(signal.lamp); return@LaunchedEffect }
        /** Through [steps], each a moment (ms) and how bright the beam is then; from however bright it is now. */
        suspend fun flicker(vararg steps: Pair<Int, Float>) = beam.animateTo(steps.last().second, androidx.compose.animation.core.keyframes {
            durationMillis = steps.last().first
            steps.forEach { (ms, light) -> light at ms using LinearEasing }
        })
        if (beam.value != signal.beam || lamp.value != signal.lamp) {
            launch { lamp.animateTo(signal.lamp, tween(300)) }
            when (signal) {
                Signal.Lost -> flicker(70 to 0.12f, 190 to 0.12f, 250 to 0.95f, 480 to 0.8f, 540 to 0.08f, 700 to 0.08f, 760 to 0.6f, 900 to 0.5f,
                    960 to 0.05f, 1150 to 0.05f, 1200 to 0.28f, 1600 to 0f)
                Signal.Slow -> flicker(500 to signal.beam)
                Signal.Good -> flicker(80 to 0.7f, 170 to 0.15f, 300 to 0.15f, 380 to 1f)
            }
        }
        while (signal == Signal.Slow) {
            delay(10_000)
            app.sykino.client.AppVisibility.awaitQuiet()
            flicker(60 to 0.08f, 150 to 0.08f, 210 to 0.6f, 300 to 0.6f, 360 to 0.12f, 430 to 0.12f, 600 to signal.beam)
        }
    }
}

/** The logo on the main pages: [LogoMark], its beam as good as the connection (see [KeepBeamLight]). */
@Composable
fun SignalLogo(size: Dp, modifier: Modifier = Modifier) {
    // the light is read only while drawing, in a layer of its own: a flicker repaints the mark and nothing around it
    Canvas(modifier.size(size).graphicsLayer()) {
        val light = BeamLight.beam.value
        gaze(shine = light, power = maxOf(light, BeamLight.lamp.value))
    }
}
