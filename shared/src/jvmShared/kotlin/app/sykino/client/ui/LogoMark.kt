// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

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
    val q = 0.18f * s
    drawPath(Path().apply {
        moveTo(c.x, c.y - s)
        quadraticTo(c.x + q, c.y - q, c.x + s, c.y)
        quadraticTo(c.x + q, c.y + q, c.x, c.y + s)
        quadraticTo(c.x - q, c.y + q, c.x - s, c.y)
        quadraticTo(c.x - q, c.y - q, c.x, c.y - s)
        close()
    }, color, alpha = alpha)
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
 * on the glass, the opening's last touch.
 */
private fun DrawScope.gaze(tile: Float = 1f, beam: Float = 1f, lens: Float = 1f, shine: Float = 1f, sky: Float = 1f, twinkle: Float = 0f,
                           rim: Float = 1f, spark: Float = 0f, aim: Float = 0f, ting: Float = 0f) {
    val k = size.minDimension / 100f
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
                fun edge(deg: Float) = Offset(lensAt.x + far * kotlin.math.cos(Math.toRadians(deg.toDouble())).toFloat(),
                    lensAt.y - far * kotlin.math.sin(Math.toRadians(deg.toDouble())).toFloat())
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
                val dust = beam.coerceIn(0f, 1f)
                drawCircle(Color.White, 0.9f, Offset(56.1f, 41.8f), alpha = 0.8f * dust)
                drawCircle(Color.White, 0.7f, Offset(76.6f, 35.1f), alpha = 0.6f * dust)
                drawCircle(Color.White, 0.6f, Offset(62.1f, 30.3f), alpha = 0.6f * dust)
            }
            if (lens > 0f) {
                // a cream ring round a blue glass lens with one highlight
                drawCircle(navyLow, 21f * lens, lensAt)
                if (rim >= 1f) drawCircle(ring, 21f * lens, lensAt, style = Stroke(4.5f * lens))
                drawCircle(Brush.radialGradient(listOf(lensLight, lensMid, lensDeep), center = lensAt + Offset(-3f, -3.5f), radius = 16f * lens),
                    12.5f * lens, lensAt)
                drawCircle(Color.White, 3.4f * lens, lensAt + Offset(-4.5f, -4.5f) * lens, alpha = 0.9f)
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
    val edge = Path().apply {
        addRoundRect(androidx.compose.ui.geometry.RoundRect(0.5f * k, 0.5f * k, 99.5f * k, 99.5f * k,
            androidx.compose.ui.geometry.CornerRadius(22.5f * k)))
    }
    val measure = androidx.compose.ui.graphics.PathMeasure().apply { setPath(edge, false) }
    val length = measure.length
    val traced = Path()
    measure.getSegment(0f, length * cut, traced, true)
    // bright while it's being cut, settling to a faint line as the tile fills in
    val bright = (1f - tile).coerceIn(0f, 1f)
    val stroke = Stroke(width = 1.4f * k, cap = androidx.compose.ui.graphics.StrokeCap.Round)
    drawPath(traced, beamHot, alpha = (0.10f + 0.6f * bright) * fade, style = stroke)
    if (cut < 1f) {
        val head = measure.getPosition(length * cut)
        drawCircle(Brush.radialGradient(listOf(Color.White, beamHot.copy(alpha = 0f)), center = head, radius = 6f * k), 6f * k, head)
    }
}

// when the beam bursts out, on the opening's clock
private const val HIT_MS = 840
/** How fast the opening flies through the stars at [t] seconds: quick as it begins, a leap as the light hits, then a calm drift. */
private fun flightSpeed(t: Float): Float {
    val since = t - HIT_MS / 1000f
    return 0.04f + 0.9f * kotlin.math.exp(-t / 0.7f) + if (since > 0f) 0.7f * kotlin.math.exp(-since / 0.3f) else 0f
}
/** How far it has flown by then (the sum of [flightSpeed]). */
private fun flownAhead(t: Float): Float {
    val since = t - HIT_MS / 1000f
    return 0.04f * t + 0.63f * (1f - kotlin.math.exp(-t / 0.7f)) + if (since > 0f) 0.21f * (1f - kotlin.math.exp(-since / 0.3f)) else 0f
}

/** A star in the start screen's sky, placed as fractions of the screen. */
private class NightStar(val x: Float, val y: Float, val r: Float, val alpha: Float, val color: Color, val sparkle: Boolean, val phase: Float, val speed: Int)

private fun nightSky(count: Int): List<NightStar> {
    val rnd = java.util.Random(7)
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
 * The name coming up letter by letter ([n] 0..1): each rises from under the line it stands on, a touch
 * past its place and back, one after another; then a gold glint ([g] 0..1) runs across it. [letters] are
 * the letters' boxes once the words are laid out. Read only while drawing, so the words are laid out once
 * and just redrawn, and kept in their own layer the whole time: switching it off as the glint ended
 * nudged the letters for a frame.
 */
private fun Modifier.nameRise(letters: () -> List<androidx.compose.ui.geometry.Rect>, n: () -> Float, g: () -> Float) = graphicsLayer {
    compositingStrategy = CompositingStrategy.Offscreen
}.drawWithContent {
    val p = n()
    val glint = g()
    if (p >= 1f) drawContent() else if (p > 0f) {
        val boxes = letters()
        val count = if (boxes.isEmpty()) 6 else boxes.size
        // each letter's column: from halfway to the letter before it to halfway to the next
        fun leftOf(i: Int) = when {
            i <= 0 -> -size.width
            i >= count -> size.width * 2
            boxes.isEmpty() -> size.width * i / count
            else -> (boxes[i - 1].right + boxes[i].left) / 2
        }
        val each = 0.5f
        for (i in 0 until count) {
            val t = ((p - i * (1f - each) / (count - 1).coerceAtLeast(1)) / each).coerceIn(0f, 1f)
            if (t <= 0f) continue
            // out a little past its place, then back
            val u = t - 1f
            val e = 1f + 2.4f * u * u * u + 1.4f * u * u
            clipRect(leftOf(i), 0f, leftOf(i + 1), size.height) {
                translate(0f, (1f - e) * size.height) { this@drawWithContent.drawContent() }
            }
        }
    }
    if (glint > 0f && glint < 1f) {
        val band = size.width * 0.28f
        val x = -band + (size.width + 2 * band) * glint
        drawRect(Brush.horizontalGradient(listOf(Color.Transparent, beamHot.copy(alpha = 0.9f), Color.Transparent), startX = x - band / 2, endX = x + band / 2),
            blendMode = androidx.compose.ui.graphics.BlendMode.SrcAtop)
    }
}

/**
 * The projector's light thrown right across the screen: the logo's own beam carried on past the tile,
 * from the lens at [from] towards the top-right, [grow] wide (0..1) and [strength] bright, with dust
 * drifting in it ([drift], seconds).
 */
private fun DrawScope.throwLight(from: Offset, grow: Float, strength: Float, drift: Float) {
    if (strength <= 0.005f || grow <= 0f) return
    val far = kotlin.math.hypot(size.width, size.height)
    fun dir(deg: Float): Offset {
        val r = Math.toRadians(deg.toDouble())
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
    for (i in 0 until 16) {
        val seed = i * 0.618034f
        val along = (seed * 7.3f + drift * (0.03f + 0.02f * (i % 3))) % 1f
        val off = ((seed * 3.7f) % 1f * 2f - 1f) * BEAM_HALF * 0.85f * grow
        val p = from + dir(BEAM_AIM + off) * (far * (0.12f + 0.6f * along))
        drawCircle(Color.White, (0.7f + (i % 4) * 0.35f) * unit, p, alpha = strength * 0.7f * kotlin.math.sin(along * kotlin.math.PI.toFloat()))
    }
}

/**
 * The screen shut like a cinema's curtain, or an eye: dark above and below the line at [c], a streak of
 * warm light along it ([slit] 0..1, drawn out from the middle), parting as [open] goes 0..1, the light
 * staying on both edges as they go.
 */
private fun DrawScope.shutter(c: Offset, slit: Float, open: Float) {
    if (open >= 1f) return
    val gap = maxOf(c.y, size.height - c.y) * open
    drawRect(Jb.bgDeep, Offset.Zero, androidx.compose.ui.geometry.Size(size.width, (c.y - gap).coerceAtLeast(0f)))
    drawRect(Jb.bgDeep, Offset(0f, c.y + gap), androidx.compose.ui.geometry.Size(size.width, (size.height - c.y - gap).coerceAtLeast(0f)))
    val fade = (1f - open) * (1f - open)
    if (slit <= 0f || fade < 0.01f) return
    val unit = 1.dp.toPx()
    val half = size.width * 0.5f * slit
    val soft = minOf(half, 380f * unit)
    for (y in if (gap < 0.5f) listOf(c.y) else listOf(c.y - gap, c.y + gap)) {
        val at = Offset(c.x, y)
        scale(1f, 0.05f, pivot = at) {
            drawCircle(Brush.radialGradient(listOf(beamHot.copy(alpha = 0.8f), beamGold.copy(alpha = 0.25f), Color.Transparent), center = at, radius = soft + 0.1f),
                soft + 0.1f, at, alpha = fade)
        }
        drawLine(Brush.horizontalGradient(listOf(Color.Transparent, Color.White, Color.Transparent), startX = c.x - half, endX = c.x + half + 0.1f),
            Offset(c.x - half, y), Offset(c.x + half, y), strokeWidth = 1.6f * unit, alpha = fade)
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

/** The shooting star at [m] (0..1) along from [from] to [to]. */
private fun DrawScope.meteor(m: Float, from: Offset, to: Offset) {
    val unit = 1.dp.toPx()
    val head = from + (to - from) * m
    val tail = from + (to - from) * (m - 0.22f).coerceAtLeast(0f)
    val fade = kotlin.math.sin((m * kotlin.math.PI).toFloat())
    drawLine(Brush.linearGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.85f * fade)), start = tail, end = head),
        tail, head, strokeWidth = 1.6f * unit, cap = androidx.compose.ui.graphics.StrokeCap.Round)
    drawCircle(Color.White, 1.6f * unit, head, alpha = fade)
}

/**
 * Everything the start animation will draw, drawn once very faintly while the screen is still dark: the
 * graphics card prepares each new kind of drawing the first time it meets it, which took a long frame in
 * the middle of the animation (the light's spark, the glint over the name, the shooting star).
 */
@Composable
private fun WarmUp(modifier: Modifier) = Box(modifier.graphicsLayer { alpha = 0.02f }) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(Modifier.size(140.dp)) {
            halo(size.minDimension, 1f)
            cutOut(1f, 1f)
            gaze(tile = 1f, beam = 1f, lens = 1f, shine = 1f, sky = 1f, twinkle = 0.5f, rim = 1f, spark = 1f, ting = 0.5f)
            cutEdge(1f, 1f, 1f)
            throwLight(Offset(size.width * 0.32f, size.height * 0.66f), 1f, 1f, 1f)
            shutter(center, 1f, 0.5f)
            sparkle(center, size.minDimension * 0.1f, Color.White, 1f)
            meteor(0.5f, Offset.Zero, Offset(size.width, size.height))
            drawCircle(Brush.radialGradient(listOf(beamGold.copy(alpha = 0.10f), lensMid.copy(alpha = 0.16f), Color.Transparent)), size.minDimension / 2)
        }
        Text(remember { sykinoName() }, fontSize = 46.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-1).sp,
            modifier = Modifier.nameRise({ emptyList() }, { 0.5f }, { 0.5f }))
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
 * Start screen, a film starting: in the dark a streak of light is drawn across the screen, and the screen
 * opens from it like a cinema's curtain (or an eye) onto a night sky rushing past. The tile is already
 * coming up out of it, its lens's cream ring drawing round and the glass filling; then the light sparks
 * and the beam bursts out, across the tile and on over the whole screen, dust in it, the stars leaping
 * forward as it hits. The name comes up letter by letter with a gold glint passing over it, the tagline
 * rises, one shooting star goes by and a glint flashes on the lens. It ends with a short fade.
 * [quick] (Beautify off): a softer, shorter version of it, lighter to draw.
 */
@Composable
fun Splash(quick: Boolean, holdMs: Long = 0, caption: String? = null, onDone: () -> Unit) {
    val spark = remember { Animatable(0f) }
    val tile = remember { Animatable(0f) }
    val rim = remember { Animatable(0f) }
    val lens = remember { Animatable(0f) }
    val beam = remember { Animatable(0f) }
    val shine = remember { Animatable(0.35f) }
    val sky = remember { Animatable(0f) }
    val night = remember { Animatable(0f) }
    val glow = remember { Animatable(0f) }
    val name = remember { Animatable(0f) }
    val glint = remember { Animatable(0f) }
    val tagline = remember { Animatable(0f) }
    val meteor = remember { Animatable(0f) }
    val leave = remember { Animatable(0f) }
    // the screen opening: the streak of light, the dark parting from it, the beam thrown across the screen,
    // the push the logo gets as the light hits, and the glint on the lens at the end
    val slit = remember { Animatable(0f) }
    val open = remember { Animatable(0f) }
    val flash = remember { Animatable(0f) }
    val kick = remember { Animatable(0f) }
    val ting = remember { Animatable(0f) }
    var letters by remember { mutableStateOf(emptyList<androidx.compose.ui.geometry.Rect>()) }
    // the backdrop forms first, in the tile's own navy, so the tile is part of it and can't be told apart;
    // then it pops up out of it like a puzzle piece ([pop] the push forward, [lift] the shadow and edge it keeps)
    val ground = remember { Animatable(0f) }
    val pop = remember { Animatable(0f) }
    val lift = remember { Animatable(0f) }
    var stage by remember { mutableStateOf<androidx.compose.ui.layout.LayoutCoordinates?>(null) }
    var piece by remember { mutableStateOf<androidx.compose.ui.layout.LayoutCoordinates?>(null) }
    val calm = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
    val stars = remember { nightSky(900) }
    // until the animation starts: everything it draws, drawn faintly once (see WarmUp)
    var warming by remember { mutableStateOf(true) }
    // from the still moment before the fade: drawn as it will be while fading (a layer of its own), so the
    // fade's first frame doesn't have to set that up
    var readyToLeave by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
      // whatever goes wrong in the opening, it ends: the app is never left behind it
      try {
        val began = System.currentTimeMillis()
        // let the app's first, heavy frames pass (the window settling, the first page being built behind),
        // so the whole opening plays smoothly: it starts once a quarter second has passed without a slow
        // frame (1.5 s at most)
        kotlinx.coroutines.withTimeoutOrNull(1500) {
            var last = androidx.compose.runtime.withFrameNanos { it }
            var calmSince = last
            while (last - calmSince < 250_000_000L) {
                val now = androidx.compose.runtime.withFrameNanos { it }
                if (now - last > 30_000_000L) calmSince = now
                last = now
            }
        }
        warming = false
        Intro.playing = true
        app.sykino.client.TourProbe.mark("intro steps")
        // Beautify off (TVs, slower phones): a softer, shorter opening of the same scene, light to
        // draw. The backdrop is there at once, the tile rises gently out of it as its ring draws round, the
        // beam opens without flickering and the stars spread out once (fewer, not twinkling), then the name
        // and tagline fade up. No spark, glint or shooting star
        if (quick) {
            listOf(ground, tile, shine, slit).forEach { it.snapTo(1f) }
            listOf(
                launch { open.animateTo(1f, tween(600, 0, CubicBezierEasing(0.5f, 0f, 0.1f, 1f))) },
                launch { night.animateTo(1f, tween(700, 0, LinearEasing)) },
                launch { pop.animateTo(0.4f, tween(600, 150, calm)) },
                launch { lift.animateTo(1f, tween(600, 150, calm)) },
                launch { rim.animateTo(1f, tween(500, 200, CubicBezierEasing(0.45f, 0f, 0.2f, 1f))) },
                launch { lens.animateTo(1f, tween(500, 250, calm)) },
                launch { beam.animateTo(1f, tween(650, 500, calm)) },
                launch { sky.animateTo(1f, tween(650, 500)) },
                launch { glow.animateTo(1f, tween(700, 550, calm)) },
                launch { name.animateTo(1f, tween(600, 750, LinearEasing)) },
                launch { tagline.animateTo(1f, tween(700, 1000, LinearEasing)) },
            ).joinAll()
            delay(150)
        // every step is placed on the animation clock (start, length), so the timing holds on any device
        } else listOf(
            // a lot happens, side by side and close together, so it's lively without being long (about
            // two and a half seconds): the light is drawn across the dark and the screen opens from it…
            launch { slit.animateTo(1f, tween(320, 0, calm)) },
            launch { open.animateTo(1f, tween(750, 240, CubicBezierEasing(0.5f, 0f, 0.1f, 1f))) },
            launch { ground.animateTo(1f, tween(400, 150, calm)) },
            launch { night.animateTo(1f, tween(700, 250, LinearEasing)) },
            launch { sky.animateTo(1f, tween(800, 500, calm)) },
            // …onto the tile, which takes over its patch of the backdrop (the same colours) and pops up out
            // of it towards you, settling a little in front
            launch { tile.animateTo(1f, tween(16, 380, LinearEasing)) },
            launch {
                pop.animateTo(0.4f, androidx.compose.animation.core.keyframes {
                    durationMillis = 700; delayMillis = 420
                    0f at 0; 1f at 300 using FastOutSlowInEasing; 0.4f at 700 using calm
                })
            },
            launch { lift.animateTo(1f, tween(700, 420, calm)) },
            launch { rim.animateTo(1f, tween(520, 480, CubicBezierEasing(0.45f, 0f, 0.2f, 1f))) },
            launch { lens.animateTo(1f, tween(520, 520, calm)) },
            // the light sparks and the beam grows wide, warming up with a couple of soft flickers; it carries
            // on over the whole screen for a moment, and the logo takes a small push as it hits (HIT_MS)
            launch { spark.animateTo(1f, tween(180, 760, calm)); spark.animateTo(0f, tween(380)) },
            launch { beam.animateTo(1f, tween(800, 820, calm)) },
            launch {
                shine.animateTo(1f, androidx.compose.animation.core.keyframes {
                    durationMillis = 800; delayMillis = 820
                    0.35f at 0 using calm; 1f at 260 using FastOutSlowInEasing; 0.78f at 400 using FastOutSlowInEasing; 1f at 560 using FastOutSlowInEasing; 0.93f at 680; 1f at 800
                })
            },
            launch { flash.animateTo(1f, tween(260, HIT_MS, calm)); flash.animateTo(0.22f, tween(900, easing = FastOutSlowInEasing)) },
            launch { kick.animateTo(1f, tween(140, HIT_MS, calm)); kick.animateTo(0f, tween(420, easing = calm)) },
            launch { glow.animateTo(1f, tween(1000, HIT_MS, calm)) },
            // the name, letter by letter; the tagline right behind it; the shooting star and the glints last
            launch { name.animateTo(1f, tween(750, 1150, LinearEasing)) },
            launch { tagline.animateTo(1f, tween(800, 1500, LinearEasing)) },
            launch { meteor.animateTo(1f, tween(800, 1500, LinearEasing)) },
            launch { glint.animateTo(1f, tween(700, 1850, FastOutSlowInEasing)) },
            launch { ting.animateTo(1f, tween(650, 1950, LinearEasing)) },
        ).joinAll()
        // all still now but the stars: the page below can build what it loaded, before the fade
        Intro.playing = false
        readyToLeave = true
        app.sykino.client.TourProbe.mark("intro still")
        // first start: stay while the server search runs in the background
        delay((holdMs - (System.currentTimeMillis() - began)).coerceAtLeast(0))
        // the app is drawn underneath from now (its pictures' first drawing took a long frame), while all
        // that moves here is the stars, then the fade
        Intro.covering = false
        delay(if (quick) 120L else 200L)
        app.sykino.client.TourProbe.mark("intro fade")
        // a soft, unhurried fade into the app
        leave.animateTo(1f, tween(if (quick) 300 else 380, easing = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)))
        onDone()
      } catch (e: kotlinx.coroutines.CancellationException) { throw e
      } catch (e: Throwable) { Intro.playing = false; Intro.covering = false; onDone() }
    }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { Intro.playing = false; Intro.covering = false } }
    // the flight through the stars: seconds since the opening began (Beautify off: a still sky)
    val flight = remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    if (!quick) LaunchedEffect(warming) {
        if (warming) return@LaunchedEffect
        val t0 = androidx.compose.runtime.withFrameNanos { it }
        while (true) androidx.compose.runtime.withFrameNanos { flight.floatValue = (it - t0) / 1e9f }
    }
    // the stars twinkle (held still with Beautify off, so the sky is drawn once)
    val twinkle by endless(0f, 1f, infiniteRepeatable(tween(2600, easing = LinearEasing)), still = 0.25f, label = "twinkle")
    val shimmer by endless(0f, 1f, infiniteRepeatable(tween(6000, easing = LinearEasing)), still = 0.25f, label = "shimmer")
    val time = rememberInfiniteTransition(label = "night")
    // with Beautify off it fades out by dimming each thing it draws (painting the whole sky
    // off-screen on every frame of the fade is too much for a slow graphics chip); with them on, every
    // device, a TV too, plays the very same opening
    val lightFade = quick
    Box(
        Modifier.fillMaxSize().graphicsLayer {
            alpha = (if (readyToLeave) 0.999f else 1f) * (1f - leave.value)
            if (lightFade) compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha
        }.background(Jb.bgDeep)
            .onGloballyPositioned { stage = it }.drawWithContent {
            drawContent()
            // over everything: the dark the screen opens out of, parting from the line the logo sits on
            if (open.value < 1f) {
                val at = stage?.let { st -> piece?.takeIf { it.isAttached }?.let { st.localBoundingBoxOf(it) } }?.center
                    ?: Offset(size.width / 2, size.height * 0.42f)
                shutter(at, slit.value, open.value)
            }
        }.drawBehind {
            // where the tile sits on this screen, unscaled
            val tileAt = stage?.let { st -> piece?.takeIf { it.isAttached }?.let { st.localBoundingBoxOf(it) } }
            val c = tileAt?.center ?: Offset(size.width / 2, size.height * 0.42f)
            // the backdrop: the tile's own navy, running on past it and fading into the night
            if (tileAt != null && ground.value > 0f) {
                drawRect(Brush.linearGradient(listOf(navyLow, navyHigh), start = tileAt.bottomLeft, end = tileAt.topRight), alpha = ground.value)
                val reachOut = size.minDimension * 0.75f
                val inner = (tileAt.width * 0.8f / reachOut).coerceIn(0f, 0.9f)
                drawRect(Brush.radialGradient(0f to Color.Transparent, inner to Color.Transparent, 1f to Jb.bgDeep, center = c, radius = reachOut))
            }
            // soft coloured clouds far off in the night, drifting slowly (not with Beautify off: too much to draw)
            if (!quick && night.value > 0f) {
                val ahead = flownAhead(flight.floatValue)
                val turn = (shimmer * 2f * kotlin.math.PI).toFloat()
                listOf(
                    Triple(Offset(0.18f, 0.22f), Color(0xFF3B2F7A), 0.55f),
                    Triple(Offset(0.85f, 0.70f), Color(0xFF1F5C73), 0.50f),
                    Triple(Offset(0.70f, 0.15f), Color(0xFF6B4A1F), 0.40f),
                    Triple(Offset(0.12f, 0.85f), Color(0xFF2A3F80), 0.45f),
                ).forEachIndexed { i, (at, tint, big) ->
                    val drift = Offset(kotlin.math.sin(turn + i * 1.7f) * 0.025f, kotlin.math.cos(turn * 0.8f + i) * 0.02f)
                    val grow = 1f + ahead * 0.35f
                    val cc = c + (Offset((at.x + drift.x) * size.width, (at.y + drift.y) * size.height) - c) * grow
                    val rr = size.minDimension * big * grow
                    drawCircle(Brush.radialGradient(listOf(tint.copy(alpha = 0.22f * night.value), tint.copy(alpha = 0.08f * night.value), Color.Transparent),
                        center = cc, radius = rr), radius = rr, center = cc)
                }
            }
            // a faint wash of light across the room once the logo has landed
            val r = size.minDimension * 0.6f
            drawCircle(Brush.radialGradient(listOf(beamGold.copy(alpha = 0.10f * glow.value), lensMid.copy(alpha = 0.16f * glow.value), Color.Transparent),
                center = c, radius = r), radius = r, center = c)
            // the sky: each star lights up as the wave of light spreading from the logo reaches it, then twinkles
            val reach = kotlin.math.hypot(size.width, size.height) * 0.75f
            val front = night.value * 1.25f
            val unit = 1.dp.toPx()
            // the same density of stars on every screen (about one per 4500 square dp, as on a PC); fewer when the device is slow
            val area = (size.width / density) * (size.height / density)
            val count = (area / (if (quick) 4500f else 2600f)).toInt().coerceIn(70, if (quick) 160 else stars.size)
            if (!quick) {
                // flying through the stars: they come from far ahead (a small point near the logo) and stream past,
                // fast as it begins, as light trails, then slowing to a calm drift once the logo is in place
                val speed = flightSpeed(flight.floatValue)
                val ahead = flownAhead(flight.floatValue)
                val lens = size.minDimension * 0.16f
                val reveal = night.value
                for (k in 0 until minOf(count, 520)) {
                    val s = stars[k]
                    val sx = (s.x - 0.5f) * 9f
                    val sy = (s.y - 0.5f) * 9f * (size.height / size.width).coerceAtLeast(0.6f)
                    val z = 0.05f + 0.95f * (((s.phase + k * 0.0137f - ahead * (0.6f + 0.4f * s.speed)) % 1f + 1f) % 1f)
                    val p = Offset(c.x + sx / z * lens, c.y + sy / z * lens)
                    if (p.x < -20 || p.y < -20 || p.x > size.width + 20 || p.y > size.height + 20) continue
                    if (tileAt != null && tileAt.inflate(4.dp.toPx()).contains(p)) continue
                    // faint far away, brightest close by; gone just before passing
                    val near = ((1f - z) / 0.25f).coerceIn(0f, 1f) * (z / 0.08f).coerceIn(0f, 1f)
                    val tw = 0.75f + 0.25f * kotlin.math.sin(((shimmer * s.speed + s.phase) * 2f * kotlin.math.PI).toFloat())
                    val a = s.alpha * near * tw * reveal
                    if (a <= 0.01f) continue
                    val r = (s.r * 0.22f / z).coerceIn(0.4f, 3.2f) * unit
                    // a trail behind each star while the flight is quick
                    val zTail = (z + speed * 0.09f).coerceAtMost(1f)
                    val tail = Offset(c.x + sx / zTail * lens, c.y + sy / zTail * lens)
                    // two plain strokes, faint then brighter towards the star: a gradient per trail made up to 520 new
                    // shaders a frame (on a 240 Hz screen over a hundred thousand a second), more than a busy PC
                    // could tidy away
                    if ((p - tail).getDistance() > r * 1.5f) {
                        val mid = tail + (p - tail) * 0.5f
                        drawLine(s.color, tail, mid, strokeWidth = r * 1.2f, alpha = a * 0.22f, cap = androidx.compose.ui.graphics.StrokeCap.Round)
                        drawLine(s.color, mid, p, strokeWidth = r * 1.2f, alpha = a * 0.6f, cap = androidx.compose.ui.graphics.StrokeCap.Round)
                    }
                    if (s.sparkle && speed < 0.2f) {
                        drawCircle(s.color, r * 1.6f, p, alpha = 0.12f * a)
                        sparkle(p, r * 2.2f, s.color, a)
                    } else drawCircle(s.color, r, p, alpha = a)
                }
            } else for (k in 0 until count) {
                val s = stars[k]
                val p = Offset(s.x * size.width, s.y * size.height)
                // none where the tile is: it's cut from this very sky, so the two match exactly
                if (tileAt != null && tileAt.inflate(4.dp.toPx()).contains(p)) continue
                val dist = (p - c).getDistance() / reach
                val on = ((front - dist) / 0.18f).coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }
                if (on <= 0f) continue
                val tw = 0.6f + 0.4f * kotlin.math.sin(((shimmer * s.speed + s.phase) * 2f * kotlin.math.PI).toFloat())
                // stars right behind the logo stay dim, so it keeps the stage
                val near = ((p - c).getDistance() / (size.minDimension * 0.22f)).coerceIn(0.25f, 1f)
                val a = s.alpha * on * tw * near
                if (s.sparkle) {
                    drawCircle(s.color, s.r * 1.6f * unit, p, alpha = 0.12f * a)
                    sparkle(p, s.r * 2.2f * unit, s.color, a)
                } else drawCircle(s.color, s.r * unit, p, alpha = a)
            }
            // the projector's light, carried on from the tile's beam right across the screen
            if (tileAt != null) throwLight(tileAt.topLeft + Offset(tileAt.width * lensAt.x / 100f, tileAt.height * lensAt.y / 100f),
                beam.value, flash.value, flight.floatValue)
            // one shooting star, high on the right
            val m = meteor.value
            if (m > 0f && m < 1f) meteor(m, Offset(size.width * 0.92f, size.height * 0.08f), Offset(size.width * 0.55f, size.height * 0.30f))
        },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Canvas(Modifier.size(140.dp).onGloballyPositioned { piece = it }.graphicsLayer {
                // flush with the backdrop, then pushed out towards you, settling a little in front
                val z = 1f + 0.08f * pop.value + 0.06f * kick.value; scaleX = z; scaleY = z
            }) {
                // the halo glows up behind the tile once it's out
                halo(size.minDimension, glow.value)
                cutOut(1f, lift.value)
                gaze(tile = tile.value, beam = beam.value, lens = lens.value, shine = shine.value, sky = sky.value, twinkle = twinkle,
                    rim = rim.value, spark = spark.value, ting = ting.value)
                // its edge catches the light only once it stands out of the backdrop
                cutEdge(1f, 1f, lift.value)
            }
            // the name comes up letter by letter, then a gold glint runs across it. The animation is only read
            // while drawing (never here), so the words are laid out once and just redrawn, and they stay in
            // their own layer the whole time: switching it off as the glint ended nudged the letters for a frame
            val words = remember { sykinoName() }
            Text(words, fontSize = 46.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-1).sp,
                onTextLayout = { laid -> letters = List(words.length) { laid.getBoundingBox(it) } },
                modifier = Modifier.padding(top = 18.dp).nameRise({ letters }, { name.value }, { glint.value }))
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
    LaunchedEffect(Unit) {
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
