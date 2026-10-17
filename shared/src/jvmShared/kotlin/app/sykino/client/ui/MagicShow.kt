// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin

/** How long the show runs, in seconds; after it the sky keeps twinkling and OK plays it again. */
private const val END = 66f

/**
 * "Magic!", a little hidden cartoon (profile menu, under View profile). Rroni, Bora and Noar play in a garden as the sun
 * sets: catch, a skipping rope. A stage drops in, a magician pops out of a puff of smoke and does three tricks for
 * them: a bunny from his hat, an endless chain of scarves that turns into butterflies, and a balloon for each of
 * them. Then fireworks, confetti, a bow together and "The End". Everything is drawn here, nothing to load.
 * Made for a TV: big and bold, OK pauses (and plays it again at the end), Back leaves.
 */
@Composable
fun MagicShow(onBack: () -> Unit, from: Float = 0f) {
    BackHandler(onBack = onBack)
    val tv = LocalIsTv.current
    val slow = LocalPerformance.current
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val painter = remember(density, tv, slow) { MagicPainter(measurer, density, tv, slow) }
    var paused by remember { mutableStateOf(false) }
    var run by remember { mutableIntStateOf(0) }
    val time by produceState(from, run) {
        value = if (run == 0) from else 0f
        var last = -1L
        while (true) withFrameMillis { now ->
            if (last >= 0 && !paused) value += (now - last).coerceAtMost(100) / 1000f
            last = now
        }
    }
    fun press() { if (time >= END) { run++; paused = false } else paused = !paused }
    val start = rememberStartFocus()
    Box(
        Modifier.fillMaxSize().background(Color(0xFF12163A))
            .onKeyEvent { e ->
                val ok = e.key == Key.Enter || e.key == Key.DirectionCenter || e.key == Key.NumPadEnter || e.key == Key.Spacebar
                if (ok && e.type == KeyEventType.KeyUp) press()
                ok
            }
            .startFocus(start).focusable()
            .pointerInput(Unit) { detectTapGestures { press() } },
    ) {
        Canvas(Modifier.fillMaxSize()) { with(painter) { paint(time, paused) } }
        if (!tv) Box(Modifier.safeDrawingPadding().padding(16.dp).align(Alignment.TopStart)) {
            RoundButton(JbIcons.back, "Back", onClick = onBack)
        }
    }
}

// ---------------------------------------------------------------- little helpers

private const val W = 1600f
private const val H = 900f
private const val GROUND = 772f
private const val STAGE = 712f
private val PIf = PI.toFloat()

private fun seg(t: Float, a: Float, b: Float) = ((t - a) / (b - a)).coerceIn(0f, 1f)
private fun smooth(x: Float) = x * x * (3 - 2 * x)
private fun mix(a: Float, b: Float, k: Float) = a + (b - a) * k
private fun mix(a: Offset, b: Offset, k: Float) = Offset(mix(a.x, b.x, k), mix(a.y, b.y, k))
private fun backOut(x: Float): Float { val c = 1.9f; val y = x - 1; return 1 + y * y * ((c + 1) * y + c) }
private fun elastic(x: Float): Float =
    if (x <= 0f) 0f else if (x >= 1f) 1f else 2f.pow(-10 * x) * sin((x * 10 - 0.75f) * (2 * PIf / 3)) + 1
/** 0 → 1 → 0 over [a, b]. */
private fun bump(t: Float, a: Float, b: Float) = if (t <= a || t >= b) 0f else sin(PIf * (t - a) / (b - a))
private fun inside(t: Float, a: Float, b: Float) = t >= a && t < b
private fun hash(n: Int): Float { var x = n * 374761393 + 668265263; x = (x xor (x ushr 13)) * 1274126177; return ((x xor (x ushr 16)) and 0xFFFFFF) / 16777215f }
private fun quad(a: Offset, c: Offset, b: Offset, u: Float): Offset {
    val v = 1 - u
    return Offset(a.x * v * v + c.x * 2 * u * v + b.x * u * u, a.y * v * v + c.y * 2 * u * v + b.y * u * u)
}

private val ink = Color(0xFF2B2040)
private val outline = Color(0xFF3B1F6B)
private val blush = Color(0xFFFF8FA3)
private val rainbow = listOf(Color(0xFFFF5D73), Color(0xFFFF9F43), Color(0xFFFFD43B), Color(0xFF51CF66),
    Color(0xFF4DABF7), Color(0xFF9775FA), Color(0xFFF783AC))

private enum class MagicHair { Spiky, Ponytail, Swoop, Magician }

/** How someone looks: skin, hair, clothes. [top] is the shirt (or dress, or jacket), [extra] its second colour. */
private class Outfit(val skin: Color, val hair: Color, val style: MagicHair, val top: Color, val extra: Color, val legs: Color,
                   val shoes: Color, val adult: Boolean = false)

private val rroniLook = Outfit(Color(0xFFF6C7A0), Color(0xFF8A4B22), MagicHair.Spiky, Color(0xFFFF6B5B), Color(0xFFFFD166), Color(0xFF3D6FB6), Color(0xFF2B2D42))
private val boraLook = Outfit(Color(0xFFFFE2CC), Color(0xFFF4E4BC), MagicHair.Ponytail, Color(0xFFA78BFA), Color(0xFFFF7EB9), Color(0xFFFFE2CC), Color(0xFFFF4F9A))
private val noarLook = Outfit(Color(0xFFFCD9BF), Color(0xFFF1E9D6), MagicHair.Swoop, Color(0xFF3FC380), Color(0xFFFFFFFF), Color(0xFFF4A259), Color(0xFFE63946))
private val wizLook = Outfit(Color(0xFFF1C27D), Color(0xFF6B4F3A), MagicHair.Magician, Color(0xFF3A2D7A), Color(0xFF7B2CBF), Color(0xFF1C1B29), Color(0xFF111111), adult = true)

/** Where someone is and what they're doing this frame. Hands are offsets from their shoulders, in heights. */
private class Pose(var x: Float, var y: Float, var h: Float) {
    var look = 0f; var lift = 0f; var sit = 0f; var bow = 0f
    var hl = Offset(-0.06f, 0.25f); var hr = Offset(0.06f, 0.25f)
    var step = 0f; var walking = 0f
    var mouth = 0; var blink = 0f; var brows = 0f; var hat = true
    var sway = 0f; var wand = 100f
}

/** The body's key points, worked out from a pose. */
private class Rig(p: Pose, adult: Boolean) {
    val h = p.h
    val r = h * (if (adult) 0.115f else 0.2f)
    val ground = p.y - p.lift
    val hip = Offset(p.x, ground - mix(h * (if (adult) 0.42f else 0.30f), 0.08f * h, p.sit))
    val shoulderY = hip.y - h * (if (adult) 0.33f else 0.28f) * (1f - 0.25f * p.bow)
    private val sw = h * (if (adult) 0.12f else 0.14f)
    val shL = Offset(p.x - sw, shoulderY + 0.035f * h)
    val shR = Offset(p.x + sw, shoulderY + 0.035f * h)
    val handL = shL + p.hl * h
    val handR = shR + p.hr * h
    val head = Offset(p.x, shoulderY - r * (if (adult) 1.0f else 0.86f) + p.bow * r * 0.6f)
    val top = head.y - r * (if (adult) 2.7f else 1.25f)
    val footL: Offset
    val footR: Offset
    init {
        val stand = 0.075f * h; val cross = 0.13f * h
        val lw = max(0f, sin(p.step)) * 0.07f * h * p.walking
        val rw = max(0f, -sin(p.step)) * 0.07f * h * p.walking
        footL = Offset(p.x + mix(-stand, cross, p.sit), ground - mix(0f, 0.025f * h, p.sit) - lw)
        footR = Offset(p.x + mix(stand, -cross, p.sit), ground - mix(0f, 0.045f * h, p.sit) - rw)
    }
}

/** A walk along [legs] (start time to x), [speed] units a second. */
private class Move(val x: Float, val moving: Boolean, val step: Float, val dir: Float)
private fun walkPath(t: Float, x0: Float, legs: List<Pair<Float, Float>>, speed: Float = 300f): Move {
    var x = x0; var moving = false; var dist = 0f; var dir = 1f
    for ((t0, x1) in legs) {
        if (t < t0) break
        val d = x1 - x
        val u = if (d == 0f) 1f else ((t - t0) / (abs(d) / speed)).coerceIn(0f, 1f)
        dist += abs(d) * u; moving = u < 1f; dir = if (d != 0f) sign(d) else dir
        x += d * u
    }
    return Move(x, moving, dist / 38f, dir)
}

/** Each child's day: when they walk in and where to, where they sit for the show, and where they stand at the end. */
private class Kid(val look: Outfit, val h: Float, val enter: Float, val spot: Float, val seatWalk: Float, val seat: Float,
                  val sitAt: Float, val balloon: Float, val finaleWalk: Float, val front: Float)

private val kids = listOf(
    Kid(rroniLook, 300f, 5.4f, 330f, 23.8f, 290f, 26.0f, 47.3f, 54.6f, 380f),
    Kid(boraLook, 283f, 5.0f, 690f, 23.9f, 470f, 26.4f, 47.9f, 54.8f, 550f),
    Kid(noarLook, 264f, 4.6f, 1050f, 24.0f, 650f, 26.8f, 48.5f, 55.0f, 715f),
)

/** Who says what, when: 0 Rroni, 1 Bora, 2 Noar, 3 the magician. */
private class Say(val from: Float, val to: Float, val who: Int, val text: String)
private val lines = listOf(
    Say(7.4f, 9.4f, 0, "Hi!"), Say(8.2f, 10.0f, 1, "Hello!"), Say(8.9f, 10.5f, 2, "Hey!"),
    Say(10.7f, 12.0f, 2, "Catch!"), Say(13.5f, 14.9f, 0, "Got it!"), Say(15.6f, 17.4f, 1, "Look at me!"),
    Say(18.6f, 20.0f, 2, "Whee!"), Say(22.7f, 24.0f, 0, "What's that?"),
    Say(24.6f, 26.3f, 3, "Hello, friends!"), Say(26.6f, 28.0f, 2, "A magician!"),
    Say(28.1f, 30.3f, 3, "Abra-ca-dabra!"), Say(30.9f, 32.5f, 1, "A bunny!!"), Say(33.6f, 35.2f, 2, "So fluffy!"),
    Say(37.2f, 38.9f, 3, "Watch my hand..."), Say(40.3f, 41.9f, 0, "It never ends!"), Say(42.8f, 44.4f, 1, "Butterflies!"),
    Say(46.0f, 47.6f, 3, "One for each of you!"), Say(49.2f, 50.8f, 2, "Mine is green!"), Say(51.2f, 52.8f, 0, "Best day ever!"),
    Say(54.5f, 56.4f, 3, "You were a great audience!"), Say(62.6f, 64.4f, 1, "Again! Again!"),
)

private val booms = listOf(
    55.0f to Offset(420f, 200f), 55.8f to Offset(1200f, 160f), 56.6f to Offset(800f, 120f), 57.6f to Offset(300f, 260f),
    58.6f to Offset(1350f, 240f), 59.6f to Offset(650f, 170f), 60.2f to Offset(1000f, 210f), 60.9f to Offset(200f, 160f),
    61.6f to Offset(1450f, 130f), 62.4f to Offset(560f, 110f), 63.2f to Offset(1100f, 120f), 64.0f to Offset(800f, 180f),
    65.0f to Offset(350f, 150f),
)

// ---------------------------------------------------------------- the painter

private class MagicPainter(measurer: TextMeasurer, density: Density, val tv: Boolean, val slow: Boolean) {
    private val texts: Map<String, TextLayoutResult>
    private val title = "Magic!"
    private val endTitle = "The End"
    private val prompt = if (tv) "Press OK to watch again" else "Tap to watch again"

    init {
        fun style(px: Float, weight: FontWeight = FontWeight.Black) = with(density) { TextStyle(fontSize = px.toSp(), fontWeight = weight) }
        val m = HashMap<String, TextLayoutResult>()
        for (c in title) m["T$c"] = measurer.measure(c.toString(), style(190f))
        for (c in endTitle) m["E$c"] = measurer.measure(c.toString(), style(150f))
        m["sub"] = measurer.measure("starring Rroni, Bora & Noar", style(48f, FontWeight.Bold))
        m["thanks"] = measurer.measure("Thanks for watching!", style(54f, FontWeight.Bold))
        m["prompt"] = measurer.measure(prompt, style(38f, FontWeight.Bold))
        m["paused"] = measurer.measure("Paused", style(44f, FontWeight.Bold))
        for (l in lines) m[l.text] = measurer.measure(l.text, style(38f, FontWeight.Bold))
        texts = m
    }

    private val stars = List(if (slow) 50 else 90) { n -> floatArrayOf(hash(n) * W, hash(n + 500) * 520f, 1f + hash(n + 900) * 2.2f, hash(n + 1300)) }
    private val flowers = List(16) { n -> floatArrayOf(-60f + n * 112f + hash(n + 40) * 50f, 830f + hash(n + 70) * 60f, hash(n + 99), hash(n + 130)) }
    private val confetti = List(if (slow) 36 else 90) { n -> FloatArray(6) { hash(n * 7 + it + 3000) } }

    fun DrawScope.paint(t: Float, paused: Boolean) {
        val s = min(size.width / W, size.height / H)
        translate((size.width - W * s) / 2f, (size.height - H * s) / 2f) {
            scale(s, s, Offset.Zero) { scene(t) }
        }
        if (paused) {
            drawRect(Color.Black.copy(alpha = 0.35f))
            val c = Offset(size.width / 2, size.height / 2)
            val u = size.minDimension / 900f
            drawCircle(Color.White.copy(alpha = 0.9f), 70f * u, c)
            drawRoundRect(ink, Offset(c.x - 24f * u, c.y - 30f * u), Size(16f * u, 60f * u), CornerRadius(6f * u))
            drawRoundRect(ink, Offset(c.x + 8f * u, c.y - 30f * u), Size(16f * u, 60f * u), CornerRadius(6f * u))
        }
    }

    /** How far into the night: 0 a sunny afternoon, 1 a starry night. */
    private fun night(t: Float) = smooth(seg(t, 14f, 57f))

    private fun DrawScope.scene(t: Float) {
        val n = night(t)
        sky(t, n)
        hills(t, n)
        fireworks(t)
        lights(t, n)
        tree(t, n)
        stage(t, n)

        // everyone's pose this frame
        val kidPoses = kids.indices.map { kidPose(it, t) }
        val kidRigs = kidPoses.mapIndexed { i, p -> Rig(p, false) }
        val wizPose = wizardPose(t)
        var wizRig = wizPose?.let { Rig(it, true) }
        if (wizPose != null && wizRig != null && inside(t, 38.5f, 42.3f)) {
            // the free hand pulls the scarves along their arc
            val head = scarfPoint(wizRig, smooth(seg(t, 38.6f, 42.2f)))
            wizPose.hr = (head - wizRig.shR) / wizPose.h
            wizRig = Rig(wizPose, true)
        }

        if (wizPose != null && wizRig != null) {
            spotlight(t, wizRig)
            person(wizPose, wizLook, wizRig, t)
            wizardProps(t, wizPose, wizRig)
        }
        // the skipping rope goes behind Bora, then in front of her
        val ropeOn = seg(t, 10.3f, 10.6f) * (1f - seg(t, 21.2f, 21.5f))
        val phi = max(0f, t - 10.6f) * 2 * PIf / 0.8f
        if (ropeOn > 0f && sin(phi) <= 0f) rope(kidRigs[1], phi, ropeOn)
        for (i in kids.indices) person(kidPoses[i], kids[i].look, kidRigs[i], t)
        if (ropeOn > 0f && sin(phi) > 0f) rope(kidRigs[1], phi, ropeOn)

        balloons(t, kidRigs)
        ball(t, kidRigs)
        bunny(t, wizRig)
        playButterflies(t)
        if (wizRig != null) {
            scarfButterflies(t, wizRig)
            comets(t, wizPose!!, wizRig, kidRigs)
        }
        swoosh(t)
        puff(t)
        foreground(t, n)
        confettiRain(t)
        words(t)
        bubbles(t, kidRigs, wizRig)
    }

    // ------------------------------------------------------------ the world

    private fun DrawScope.sky(t: Float, n: Float) {
        val tops = listOf(Color(0xFF69B8F0), Color(0xFF6C6FD0), Color(0xFF3A3F8F), Color(0xFF12163A))
        val bottoms = listOf(Color(0xFFFFE9B0), Color(0xFFFFB08A), Color(0xFFE98AA0), Color(0xFF3E3170))
        fun pick(l: List<Color>): Color {
            val x = n * 3f; val i = min(2, x.toInt())
            return lerp(l[i], l[i + 1], x - i)
        }
        drawRect(Brush.verticalGradient(listOf(pick(tops), pick(bottoms)), startY = 0f, endY = 700f), Offset(-3000f, -3000f), Size(7600f, 3800f))

        // stars come out as night falls
        val sa = smooth(seg(n, 0.45f, 0.9f))
        if (sa > 0f) for ((k, st) in stars.withIndex()) {
            val tw = 0.55f + 0.45f * sin(t * (0.8f + st[3] * 1.6f) + k)
            if (k % 9 == 0) sparkle(Offset(st[0], st[1]), st[2] * 3f, Color(0xFFFFF4CF), sa * tw)
            else drawCircle(Color.White, st[2], Offset(st[0], st[1]), alpha = sa * tw * 0.9f)
        }
        // the moon
        val ma = smooth(seg(n, 0.55f, 0.9f))
        if (ma > 0f) {
            val m = Offset(1380f, 150f + (1 - ma) * 60f)
            drawCircle(Brush.radialGradient(listOf(Color(0x55FFF4CF), Color.Transparent), m, 140f), 140f, m, alpha = ma)
            drawCircle(Color(0xFFFFF4CF), 52f, m, alpha = ma)
            drawCircle(Color(0xFFEADFB8), 10f, m + Offset(-14f, -10f), alpha = ma)
            drawCircle(Color(0xFFEADFB8), 7f, m + Offset(16f, 14f), alpha = ma)
            drawCircle(Color(0xFFEADFB8), 5f, m + Offset(4f, -24f), alpha = ma)
        }
        // the sun sinks behind the hills
        val sy = mix(230f, 820f, smooth(seg(t, 0f, 44f)))
        val sun = Offset(1180f, sy)
        val sc = lerp(Color(0xFFFFE066), Color(0xFFFF7B3A), seg(t, 6f, 40f))
        drawCircle(Brush.radialGradient(listOf(sc.copy(alpha = 0.55f), Color.Transparent), sun, 230f), 230f, sun)
        val rays = 1f - seg(t, 12f, 30f)
        if (rays > 0f) for (k in 0 until 12) {
            val a = k * PIf / 6 + t * 0.15f
            val d = Offset(cos(a), sin(a))
            drawLine(sc.copy(alpha = 0.55f * rays), sun + d * 92f, sun + d * (122f + 10f * sin(t * 2 + k)), 12f, StrokeCap.Round)
        }
        drawCircle(sc, 72f, sun)
        drawCircle(Color.White.copy(alpha = 0.35f), 52f, sun + Offset(-10f, -10f))
        // clouds drift past
        for (k in 0 until 4) {
            val x = ((hash(k + 7) * 2000f + t * (10f + k * 5f)) % 2200f) - 300f
            val y = 90f + hash(k + 11) * 220f
            cloud(Offset(x, y), 0.8f + hash(k + 3) * 0.6f, lerp(Color.White, Color(0xFFFFC2CF), seg(n, 0.2f, 0.5f)), 0.92f - n * 0.6f)
        }
    }

    private fun DrawScope.cloud(c: Offset, s: Float, color: Color, alpha: Float) {
        if (alpha <= 0f) return
        drawCircle(color, 50f * s, c, alpha = alpha)
        drawCircle(color, 38f * s, c + Offset(-55f * s, 14f * s), alpha = alpha)
        drawCircle(color, 42f * s, c + Offset(55f * s, 10f * s), alpha = alpha)
        drawRoundRect(color, c + Offset(-90f * s, 10f * s), Size(180f * s, 42f * s), CornerRadius(21f * s), alpha = alpha)
    }

    private fun DrawScope.hills(t: Float, n: Float) {
        fun band(base: Float, amp: Float, len: Float, ph: Float, day: Color, dark: Color) {
            val p = Path().apply {
                moveTo(-1500f, 3000f)
                var x = -1500f
                while (x <= 3100f) { lineTo(x, base + amp * sin(x / len + ph)); x += 40f }
                lineTo(3100f, 3000f); close()
            }
            drawPath(p, lerp(day, dark, n))
        }
        band(610f, 40f, 260f, 0.5f, Color(0xFFA8DB86), Color(0xFF2C4560))
        band(660f, 28f, 170f, 2.1f, Color(0xFF86CC6E), Color(0xFF26404A))
        // the meadow, with light stripes of mown grass
        val g = Path().apply {
            moveTo(-1500f, 3000f)
            var x = -1500f
            while (x <= 3100f) { lineTo(x, 700f + 8f * sin(x / 300f)); x += 40f }
            lineTo(3100f, 3000f); close()
        }
        drawPath(g, Brush.verticalGradient(listOf(lerp(Color(0xFF8BD36B), Color(0xFF2D5A3D), n), lerp(Color(0xFF5FB050), Color(0xFF1C3A2A), n)), 700f, 900f))
        for (k in 0 until 7) drawOval(Color.White.copy(alpha = 0.06f), Offset(-200f + k * 300f, 730f + (k % 2) * 60f), Size(240f, 26f))
    }

    /** Fairy lights strung across the top; they come on, one by one, when the stage arrives. */
    private fun DrawScope.lights(t: Float, n: Float) {
        val p0 = Offset(-60f, 60f); val p1 = Offset(1660f, 80f); val c = Offset(800f, 210f)
        val wire = Path().apply { moveTo(p0.x, p0.y); quadraticTo(c.x, c.y, p1.x, p1.y) }
        drawPath(wire, Color(0xFF3A3050).copy(alpha = 0.7f), style = Stroke(3f))
        for (k in 0 until 24) {
            val u = (k + 0.5f) / 24f
            val b = quad(p0, c, p1, u) + Offset(0f, 12f)
            val on = smooth(seg(t, 22.3f + u * 1.2f, 22.5f + u * 1.2f))
            val col = rainbow[k % rainbow.size]
            val tw = 0.75f + 0.25f * sin(t * 3f + k * 1.7f)
            if (on > 0f) drawCircle(Brush.radialGradient(listOf(col.copy(alpha = 0.55f * on * tw * (0.4f + n)), Color.Transparent), b, 34f), 34f, b)
            drawLine(Color(0xFF3A3050), b + Offset(0f, -12f), b + Offset(0f, -4f), 4f)
            drawOval(lerp(lerp(col, Color(0xFF8A8A9A), 0.6f), col, on), b + Offset(-7f, -6f), Size(14f, 18f))
            if (on > 0f) drawCircle(Color.White, 3f, b + Offset(-2f, -1f), alpha = on * tw)
        }
    }

    private fun DrawScope.tree(t: Float, n: Float) {
        val base = Offset(110f, 712f)
        val sway = sin(t * 0.8f) * 1.6f
        val trunk = lerp(Color(0xFF8B5A3C), Color(0xFF3A2A2A), n * 0.7f)
        drawPath(Path().apply {
            moveTo(base.x - 34f, base.y); quadraticTo(base.x - 18f, base.y - 160f, base.x - 22f, base.y - 300f)
            lineTo(base.x + 22f, base.y - 300f); quadraticTo(base.x + 18f, base.y - 160f, base.x + 34f, base.y); close()
        }, trunk)
        rotate(sway, Offset(base.x, base.y - 300f)) {
            val greens = listOf(Color(0xFF3F9E4D), Color(0xFF4CB35A), Color(0xFF5CC46A))
            val blobs = listOf(Offset(0f, -330f) to 120f, Offset(-95f, -290f) to 85f, Offset(95f, -295f) to 90f,
                Offset(-50f, -420f) to 90f, Offset(60f, -410f) to 95f, Offset(0f, -480f) to 70f)
            for ((k, b) in blobs.withIndex()) drawCircle(lerp(greens[k % 3], Color(0xFF1F3B33), n * 0.75f), b.second, base + b.first)
            for (k in 0 until 7) {
                val a = base + Offset(-110f + hash(k + 20) * 220f, -470f + hash(k + 30) * 200f)
                drawCircle(lerp(Color(0xFFFF5D5D), Color(0xFF7A3040), n * 0.6f), 13f, a)
                drawCircle(Color.White.copy(alpha = 0.5f), 4f, a + Offset(-4f, -4f))
            }
        }
    }

    /** The little stage: a starry backdrop, wooden floor, and red curtains that drop in from above. */
    private fun DrawScope.stage(t: Float, n: Float) {
        val drop = seg(t, 21.8f, 23.2f)
        if (drop <= 0f) return
        val dy = (1f - backOut(drop)) * -900f
        val a = smooth(seg(t, 21.8f, 22.6f))
        // backdrop
        drawRoundRect(Brush.verticalGradient(listOf(Color(0xFF2A1B5E), Color(0xFF4B2A7B)), 140f, 712f), Offset(880f, 140f + dy), Size(560f, 572f), CornerRadius(12f), alpha = a)
        for (k in 0 until 14) {
            val p = Offset(900f + hash(k + 200) * 520f, 170f + hash(k + 230) * 480f + dy)
            sparkle(p, 6f + hash(k + 260) * 8f, Color(0xFFFFD86B), a * (0.5f + 0.5f * sin(t * 2 + k)))
        }
        // floor
        val fy = STAGE
        drawRoundRect(Color(0xFF8A5A34), Offset(830f, fy - 10f), Size(660f, 50f), CornerRadius(10f), alpha = a)
        drawRoundRect(Color(0xFFB07A48), Offset(830f, fy - 14f), Size(660f, 18f), CornerRadius(8f), alpha = a)
        for (k in 1 until 8) drawLine(Color(0xFF6E4426).copy(alpha = 0.6f * a), Offset(830f + k * 82f, fy + 6f), Offset(830f + k * 82f, fy + 38f), 3f)
        // side curtains, swaying a little
        for (side in listOf(-1f, 1f)) {
            val x0 = if (side < 0) 800f else 1420f
            val w = 100f
            val sw = sin(t * 1.2f + side) * 5f
            val p = Path().apply {
                moveTo(x0, 60f + dy); lineTo(x0 + w, 60f + dy)
                quadraticTo(x0 + w * 0.5f - side * 20f + sw, 400f + dy, x0 + w + side * 10f + sw, 740f + dy)
                lineTo(x0 - side * 10f + sw, 740f + dy); close()
            }
            drawPath(p, Brush.horizontalGradient(listOf(Color(0xFFB0182E), Color(0xFFE63946), Color(0xFFB0182E), Color(0xFFE63946), Color(0xFF9B1428)), x0, x0 + w))
            drawCircle(Color(0xFFFFC94D), 12f, Offset(x0 + w / 2 + side * 16f, 420f + dy))
        }
        // the top, with a scalloped edge and gold fringe
        val top = Path().apply {
            moveTo(790f, 40f + dy); lineTo(1530f, 40f + dy); lineTo(1530f, 120f + dy)
            var x = 1530f
            while (x > 790f) { quadraticTo(x - 37f, 175f + dy, x - 74f, 120f + dy); x -= 74f }
            close()
        }
        drawPath(top, Brush.verticalGradient(listOf(Color(0xFFE63946), Color(0xFFB0182E)), 40f + dy, 170f + dy))
        var x = 1530f
        while (x > 790f) { drawCircle(Color(0xFFFFC94D), 9f, Offset(x - 37f, 150f + dy)); x -= 74f }
        drawRoundRect(Color(0xFFFFC94D), Offset(790f, 40f + dy), Size(740f, 14f), CornerRadius(7f))
    }

    private fun DrawScope.spotlight(t: Float, rig: Rig) {
        val a = smooth(seg(t, 24.0f, 25.0f)) * 0.9f
        if (a <= 0f) return
        val x = rig.hip.x + sin(t * 0.6f) * 20f
        val cone = Path().apply {
            moveTo(x - 40f, 30f); lineTo(x + 40f, 30f); lineTo(x + 200f, STAGE); lineTo(x - 200f, STAGE); close()
        }
        drawPath(cone, Brush.verticalGradient(listOf(Color(0x00FFF4CF), Color(0x40FFF4CF)), 30f, STAGE), alpha = a)
        drawOval(Color(0x50FFF4CF), Offset(x - 200f, STAGE - 22f), Size(400f, 44f), alpha = a)
    }

    private fun DrawScope.foreground(t: Float, n: Float) {
        for ((k, f) in flowers.withIndex()) {
            val base = Offset(f[0], f[1])
            val sway = sin(t * 1.4f + f[2] * 6f) * 8f
            val head = base + Offset(sway, -40f - f[3] * 30f)
            drawLine(lerp(Color(0xFF3E8E3E), Color(0xFF1E3B28), n), base, head, 5f, StrokeCap.Round)
            drawOval(lerp(Color(0xFF4CAF50), Color(0xFF1E3B28), n), base + Offset(-2f, -26f), Size(22f, 10f))
            val col = lerp(rainbow[(k * 3) % rainbow.size], Color(0xFF3A3560), n * 0.5f)
            for (j in 0 until 5) {
                val a = j * 2 * PIf / 5 + t * 0.3f
                drawCircle(col, 10f, head + Offset(cos(a), sin(a)) * 11f)
            }
            drawCircle(Color(0xFFFFE066), 7f, head)
        }
        // fireflies at dusk
        val fa = smooth(seg(n, 0.5f, 0.85f))
        if (fa > 0f) for (k in 0 until (if (slow) 10 else 20)) {
            val p = Offset(hash(k + 600) * W + sin(t * (0.3f + hash(k + 650) * 0.4f) + k) * 70f,
                460f + hash(k + 700) * 300f + cos(t * (0.4f + hash(k + 750) * 0.3f) + k) * 40f)
            val g = fa * (0.5f + 0.5f * sin(t * 3f + k * 2.3f)).coerceAtLeast(0f)
            drawCircle(Brush.radialGradient(listOf(Color(0x99FFF176), Color.Transparent), p, 16f), 16f, p, alpha = g)
            drawCircle(Color(0xFFFFF59D), 3f, p, alpha = g)
        }
    }

    // ------------------------------------------------------------ the children

    private fun talking(who: Int, t: Float) = lines.any { it.who == who && inside(t, it.from, it.to - 0.3f) }
    private fun blinkAt(t: Float, seed: Float) = if (((t * 0.31f + seed) % 1f) < 0.035f) 1f else 0f

    private fun kidPose(i: Int, t: Float): Pose {
        val k = kids[i]
        val h = k.h
        val mv = walkPath(t, -170f, listOf(k.enter to k.spot, k.seatWalk to k.seat, k.finaleWalk to k.front))
        val p = Pose(mv.x, GROUND, h)
        p.blink = blinkAt(t, i * 0.37f)
        p.sway = sin(t * 2.2f + i) * 0.3f
        val standAt = k.balloon + 0.2f
        p.sit = smooth(seg(t, k.sitAt, k.sitAt + 0.4f)) * (1f - smooth(seg(t, standAt, standAt + 0.35f)))
        val rest = { p.hl = Offset(-0.06f, 0.25f); p.hr = Offset(0.06f, 0.25f) }
        val cheer = { e: Float ->
            p.hl = Offset(-0.12f - 0.03f * sin(t * 14f + i), -0.27f); p.hr = Offset(0.12f + 0.03f * sin(t * 14f + i + 1), -0.27f)
            p.lift = abs(sin(t * 7f + i * 0.9f)) * 0.05f * h * e; p.mouth = 2; p.brows = 1f
        }
        val clap = {
            val c = abs(sin(t * 9f + i))
            p.hl = Offset(0.04f + 0.08f * (1 - c), 0.08f); p.hr = Offset(-0.04f - 0.08f * (1 - c), 0.08f)
            p.mouth = 2
        }
        rest()
        if (mv.moving) {
            p.walking = 1f; p.step = mv.step; p.lift = abs(sin(mv.step)) * 0.035f * h; p.look = mv.dir * 0.8f
            p.hl = Offset(-0.07f + 0.07f * sin(mv.step), 0.22f); p.hr = Offset(0.07f + 0.07f * sin(mv.step), 0.22f)
        } else when {
            t < 10.3f -> {
                // hello! (Noar holds the ball in his right hand, so he waves with his left)
                val wave = Offset(0.17f + 0.05f * sin(t * 11f + i), -0.2f)
                if (i == 2) p.hl = Offset(-wave.x, wave.y) else p.hr = wave
                if (i == 2) p.hr = Offset(0.04f, 0.18f)
            }
            t < 21.4f -> when (i) {
                1 -> {
                    val phi = max(0f, t - 10.6f) * 2 * PIf / 0.8f
                    p.hl = Offset(-0.07f - 0.03f * cos(phi), 0.13f + 0.03f * sin(phi))
                    p.hr = Offset(0.07f + 0.03f * cos(phi), 0.13f + 0.03f * sin(phi))
                    p.lift = if (t > 10.6f) 0.075f * h * max(0f, -cos(phi)).pow(0.6f) else 0f
                    p.mouth = 2; p.sway = p.lift / h * 6f
                }
                else -> catchPose(i, t, p)
            }
            t < k.seatWalk -> {
                // what's that? everyone turns to the stage
                p.look = 1f; p.brows = 1f; p.mouth = 1
                if (i == 2) {
                    if (t < 22.2f) { p.hl = Offset(0.08f, 0.1f); p.hr = Offset(-0.08f, 0.1f) }
                    else { val o = smooth(seg(t, 22.2f, 22.5f)); p.hl = Offset(-0.18f * o, -0.1f * o + 0.25f * (1 - o)); p.hr = Offset(0.18f * o, -0.1f * o + 0.25f * (1 - o)) }
                }
            }
            t < k.finaleWalk -> {
                p.look = 0.9f
                when {
                    inside(t, 26.8f, 27.8f) || inside(t, 35.0f, 36.8f) || inside(t, 44.8f, 46.0f) -> clap()
                    inside(t, 30.6f, 33.0f) -> cheer(1f)
                    inside(t, 42.4f, 44.8f) -> { cheer(0.6f); p.look = 0.4f }
                    inside(t, 28.0f, 30.6f) || inside(t, 38.5f, 42.4f) || inside(t, 46.0f, k.balloon) -> { p.mouth = 1; p.brows = 1f }
                    t >= k.balloon -> {
                        val e = 1f - seg(t, standAt + 1.2f, standAt + 2.2f)
                        p.lift = abs(sin(t * 6.5f + i)) * 0.06f * h * e + abs(sin(t * 2f + i)) * 0.01f * h
                        p.mouth = 2; p.look = if (sin(t * 0.7f + i) > 0) 0.9f else 0f
                        p.hl = Offset(-0.15f - 0.04f * sin(t * 10f), -0.18f)
                    }
                    else -> p.mouth = 0
                }
            }
            t < 58.2f -> { p.look = 0f; p.mouth = 2; p.hl = Offset(-0.17f - 0.05f * sin(t * 11f + i), -0.2f) }
            t < 59.3f -> { p.bow = bump(t, 58.2f, 59.3f); p.blink = if (p.bow > 0.5f) 1f else 0f; p.mouth = 0 }
            t < 62.4f -> {
                p.lift = abs(sin(t * 5.5f + i * 0.8f)) * 0.06f * h; p.mouth = 2; p.look = 0f
                p.hl = Offset(-0.12f, -0.27f + 0.03f * sin(t * 12f))
            }
            else -> {
                p.look = 0f; p.mouth = if (t > 64.5f) 0 else 2
                p.hl = Offset(-0.06f, 0.25f)
                p.hr = Offset(0.17f + 0.05f * sin(t * 9f + i), -0.22f)
                p.lift = max(0f, sin(t * 2.6f + i * 1.3f)).pow(6f) * 0.05f * h
            }
        }
        if (talking(i, t)) p.mouth = if (sin(t * 20f) > -0.2f) 2 else 0
        // holding a balloon
        if (t >= k.balloon && t < 62.4f) p.hr = Offset(0.1f, -0.2f + 0.01f * sin(t * 2f + i))
        return p
    }

    /** Rroni and Noar throwing the ball to each other: 6 throws, 1.6 s each, Noar first. */
    private fun catchPose(i: Int, t: Float, p: Pose) {
        val other = if (i == 0) 1f else -1f   // which way the other one is
        p.look = other * 0.8f
        if (t < 10.6f) { p.hl = Offset(0.08f, 0.12f); p.hr = Offset(-0.08f, 0.12f); return }
        val k = floor((t - 10.6f) / 1.6f).toInt()
        val u = ((t - 10.6f) / 1.6f) - k
        if (k >= 6) {
            if (i == 2) { p.hl = Offset(0.08f, 0.1f); p.hr = Offset(-0.08f, 0.1f); p.mouth = 2 }
            return
        }
        val thrower = if (k % 2 == 0) 2 else 0
        if (i == thrower) {
            p.hl = Offset(-0.06f, 0.25f)
            p.hr = when {
                u < 0.15f -> mix(Offset(-0.06f * other, -0.18f), Offset(-0.04f, 0.15f), smooth(u / 0.15f))
                u < 0.3f -> mix(Offset(-0.04f, 0.15f), Offset(0.06f * other, -0.32f), smooth((u - 0.15f) / 0.15f))
                else -> mix(Offset(0.06f * other, -0.32f), Offset(0.06f, 0.25f), smooth(seg(u, 0.3f, 0.6f)))
            }
            p.mouth = if (u < 0.45f) 2 else 0
        } else {
            val up = smooth(seg(u, 0.55f, 0.85f))
            p.hl = mix(Offset(0.08f, 0.08f), Offset(0.06f, -0.18f), up)
            p.hr = mix(Offset(-0.08f, 0.08f), Offset(-0.06f, -0.18f), up)
            p.mouth = 1; p.brows = up
        }
    }

    // ------------------------------------------------------------ the magician

    private fun wizardPose(t: Float): Pose? {
        if (t < 23.9f) return null
        val p = Pose(1150f, STAGE, 430f * backOut(seg(t, 23.9f, 24.5f)).coerceAtLeast(0.01f))
        p.look = -0.6f; p.blink = blinkAt(t, 0.81f); p.sway = sin(t * 1.3f)
        p.hl = Offset(-0.05f, 0.27f); p.hr = Offset(0.06f, 0.26f); p.wand = 100f
        val tada = { p.hl = Offset(-0.25f, -0.18f); p.hr = Offset(0.25f, -0.18f); p.wand = -45f; p.mouth = 2; p.look = 0f }
        when {
            t < 24.5f -> {}
            t < 25.5f -> tada()
            t < 26.6f -> { p.bow = bump(t, 25.5f, 26.6f); p.blink = if (p.bow > 0.5f) 1f else 0f }
            t < 34.0f -> {
                // the hat comes off, three taps of the wand, and up pops a bunny; then the hat goes back on
                val head = Offset(0.12f, -0.22f); val hold = Offset(-0.24f, 0.06f); val rest = Offset(-0.05f, 0.27f)
                p.hl = when {
                    t < 27.2f -> rest
                    t < 27.6f -> mix(rest, head, smooth(seg(t, 27.2f, 27.6f)))
                    t < 28.0f -> mix(head, hold, smooth(seg(t, 27.6f, 28.0f)))
                    t < 33.0f -> hold
                    t < 33.4f -> mix(hold, head, smooth(seg(t, 33.0f, 33.4f)))
                    else -> mix(head, rest, smooth(seg(t, 33.4f, 33.8f)))
                }
                p.hat = !inside(t, 27.6f, 33.4f)
                if (inside(t, 28.0f, 30.6f)) {
                    var tap = 0f
                    for (at in listOf(28.4f, 29.2f, 30.0f)) tap = max(tap, bump(t, at - 0.3f, at + 0.1f))
                    val over = Offset(-0.36f, -0.12f + 0.06f * tap)
                    p.hr = mix(Offset(0.06f, 0.26f), over, smooth(seg(t, 28.0f, 28.3f)))
                    p.wand = mix(100f, 122f, smooth(seg(t, 28.0f, 28.3f))); p.look = -0.8f
                } else if (inside(t, 30.6f, 32.0f)) {
                    p.hr = Offset(0.2f, -0.3f); p.wand = -60f; p.mouth = 2
                } else if (t >= 32f) { p.mouth = 2; p.look = -0.9f }
            }
            t < 37.2f -> { p.hl = Offset(-0.1f, 0.16f); p.hr = Offset(0.1f, 0.16f); p.wand = 60f; p.look = -0.8f; p.mouth = 2 }
            t < 38.5f -> { p.hl = Offset(-0.2f, -0.02f); p.hr = Offset(0.08f, 0.2f); p.look = -0.3f }
            t < 42.3f -> { p.hl = Offset(-0.2f, -0.02f); p.wand = -30f; p.look = -0.4f; p.brows = 1f }
            t < 43.6f -> tada()
            t < 46.0f -> { p.look = -0.5f; p.mouth = 2 }
            t < 48.8f -> { p.hr = Offset(-0.38f, -0.08f); p.wand = 185f; p.look = -0.9f; p.hl = Offset(-0.12f, 0.2f) }
            t < 50.0f -> tada()
            t < 54.5f -> { p.look = -0.7f; p.mouth = if (sin(t * 1.3f) > 0) 2 else 0 }
            t < 56.4f -> { p.hl = Offset(-0.18f, -0.05f); p.hr = Offset(0.18f, -0.05f); p.wand = -20f; p.look = -0.3f }
            t < 58.2f -> { p.hl = Offset(-0.2f - 0.05f * sin(t * 10f), -0.22f); p.look = 0f; p.mouth = 2 }
            t < 59.3f -> { p.bow = bump(t, 58.2f, 59.3f); p.blink = if (p.bow > 0.5f) 1f else 0f }
            t < 62.4f -> {
                p.hr = Offset(0.14f + 0.08f * sin(t * 4f), -0.28f + 0.04f * cos(t * 4f)); p.wand = -70f + 25f * sin(t * 4f)
                p.hl = Offset(-0.2f, -0.12f); p.mouth = 2; p.look = 0f
            }
            else -> { p.hl = Offset(-0.2f - 0.05f * sin(t * 8f), -0.22f); p.look = 0f; p.mouth = if (t > 64.5f) 0 else 2 }
        }
        if (talking(3, t)) p.mouth = if (sin(t * 18f) > -0.2f) 2 else 0
        return p
    }

    private fun wandTip(p: Pose, rig: Rig): Offset {
        val a = p.wand * PIf / 180f
        return rig.handR + Offset(cos(a), sin(a)) * (0.22f * p.h)
    }

    /** Where the hat is: on his head, or in his left hand (upside down) during the bunny trick. */
    private fun hatAt(t: Float, rig: Rig): Pair<Offset, Float> =
        if (inside(t, 27.6f, 33.4f)) rig.handL to 180f * smooth(seg(t, 27.6f, 28.0f)) * (1f - smooth(seg(t, 33.0f, 33.4f)))
        else Offset(rig.head.x, rig.head.y - 0.62f * rig.r) to -6f

    private fun DrawScope.wizardProps(t: Float, p: Pose, rig: Rig) {
        // the wand, its white tip twinkling
        val tip = wandTip(p, rig)
        drawLine(Color(0xFF15121F), rig.handR, tip, 9f, StrokeCap.Round)
        val a = p.wand * PIf / 180f
        drawLine(Color.White, tip - Offset(cos(a), sin(a)) * 22f, tip, 9f, StrokeCap.Round)
        sparkle(tip, 10f + 4f * sin(t * 8f), Color(0xFFFFF1A8), 0.8f)
        // fizzing sparks while he swirls it at the end
        if (inside(t, 59.3f, 62.4f)) for (k in 0 until 8) {
            val e = ((t * 3f + k / 8f) % 1f)
            sparkle(tip + Offset(sin(k * 2.1f) * 50f * e, e * 70f + cos(k * 1.3f) * 20f * e), 9f * (1 - e), rainbow[k % 7], 1 - e)
        }
        // the hat, unless it's on his head (drawn with him)
        if (!p.hat) {
            val (at, rot) = hatAt(t, rig)
            topHat(at, rig.r, rot)
            // the bunny peeks out of it
            if (inside(t, 30.5f, 31.5f)) {
                val rise = elastic(seg(t, 30.6f, 31.3f))
                clipRect(-5000f, -5000f, 5000f, at.y) {
                    bunnyAt(at + Offset(0f, 70f * (1 - rise) + 8f), 64f, t, 1f)
                }
                drawRoundRect(Color(0xFF1E1B2E), Offset(at.x - 1.15f * rig.r, at.y - 0.02f * rig.r), Size(2.3f * rig.r, 0.12f * rig.r), CornerRadius(0.06f * rig.r))
            }
        }
        // sparkles at each tap, and a big burst when the bunny pops
        val (hat, _) = hatAt(t, rig)
        for (at in listOf(28.4f, 29.2f, 30.0f)) burst(t, at, hat + Offset(0f, -10f), 1f)
        burst(t, 30.6f, hat + Offset(0f, -30f), 2f)
        // the scarves
        if (inside(t, 38.5f, 42.3f)) {
            val pr = smooth(seg(t, 38.6f, 42.2f))
            val count = 22
            for (k in 0 until count) {
                val s = k / count.toFloat()
                if (s > pr) break
                val c = scarfPoint(rig, s)
                val flutter = sin(t * 9f + k * 1.1f)
                val size = 30f
                rotate(45f + flutter * 18f + k * 9f, c) {
                    drawRect(rainbow[k % 7], c - Offset(size / 2, size / 2), Size(size, size * (0.8f + 0.2f * flutter)))
                    drawRect(Color.White.copy(alpha = 0.25f), c - Offset(size / 2, size / 2), Size(size, size * 0.25f))
                }
            }
        }
        burst(t, 42.3f, rig.head + Offset(0f, -60f), 2.4f)
    }

    /** The scarves' arc: out of his left fist, up over his head and down the other side. */
    private fun scarfPoint(rig: Rig, s: Float): Offset {
        val r = 0.44f * rig.h
        val a0 = 160f * PIf / 180f
        val c = rig.handL - Offset(cos(a0), sin(a0)) * r
        val a = a0 + s * 220f * PIf / 180f
        return c + Offset(cos(a), sin(a)) * r + Offset(0f, sin(s * 18f) * 10f)
    }

    // ------------------------------------------------------------ drawing people

    private fun DrawScope.limb(a: Offset, b: Offset, bend: Float, width: Float, color: Color, from: Float = 0f, to: Float = 1f) {
        val mid = (a + b) / 2f
        val c = mid + Offset(bend, abs(bend) * 0.4f)
        val p = Path()
        val steps = 8
        for (j in 0..steps) {
            val q = quad(a, c, b, mix(from, to, j / steps.toFloat()))
            if (j == 0) p.moveTo(q.x, q.y) else p.lineTo(q.x, q.y)
        }
        drawPath(p, color, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }

    private fun DrawScope.person(p: Pose, look: Outfit, rig: Rig, t: Float) {
        val h = p.h
        val r = rig.r
        val adult = look.adult
        // the magician's cape, behind everything
        if (adult) {
            val wave = sin(t * 2.2f) * 0.02f * h
            val y1 = rig.ground - 0.07f * h
            val cape = Path().apply {
                moveTo(rig.shL.x + 0.02f * h, rig.shoulderY)
                quadraticTo(p.x - 0.28f * h, rig.hip.y, p.x - 0.27f * h + wave, y1)
                quadraticTo(p.x - 0.13f * h, y1 + 0.04f * h, p.x, y1 - wave)
                quadraticTo(p.x + 0.13f * h, y1 + 0.04f * h, p.x + 0.27f * h - wave, y1)
                quadraticTo(p.x + 0.28f * h, rig.hip.y, rig.shR.x - 0.02f * h, rig.shoulderY)
                close()
            }
            drawPath(cape, Brush.verticalGradient(listOf(Color(0xFF5A1E9B), look.extra), rig.shoulderY, y1))
            for (k in 0 until 7) {
                val sx = p.x + (hash(k + 50) - 0.5f) * 0.42f * h
                val sy = mix(rig.hip.y - 0.1f * h, y1 - 0.04f * h, hash(k + 60))
                star5(Offset(sx, sy), 0.022f * h, Color(0xFFFFD43B), 0.9f)
            }
        }
        // the ponytail, behind the head, swinging as she moves
        if (look.style == MagicHair.Ponytail) {
            val pivot = Offset(rig.head.x + 0.5f * r, rig.head.y - 0.82f * r)
            rotate(-8f + p.sway * 30f, pivot) {
                val tail = Path().apply {
                    moveTo(pivot.x - 0.12f * r, pivot.y)
                    cubicTo(pivot.x + 0.9f * r, pivot.y - 0.1f * r, pivot.x + 1.0f * r, pivot.y + 0.9f * r, pivot.x + 0.55f * r, pivot.y + 1.55f * r)
                    cubicTo(pivot.x + 0.6f * r, pivot.y + 0.9f * r, pivot.x + 0.35f * r, pivot.y + 0.35f * r, pivot.x - 0.12f * r, pivot.y + 0.2f * r)
                    close()
                }
                hair(tail, look.hair, r)
                drawPath(Path().apply { moveTo(pivot.x + 0.2f * r, pivot.y + 0.2f * r); quadraticTo(pivot.x + 0.6f * r, pivot.y + 0.6f * r, pivot.x + 0.55f * r, pivot.y + 1.2f * r) },
                    lerp(look.hair, Color(0xFF8A6A3A), 0.35f), style = Stroke(0.035f * r, cap = StrokeCap.Round))
            }
        }
        // legs and shoes
        val legW = if (adult) 0.07f * h else 0.085f * h
        for ((s, foot) in listOf(-1f to rig.footL, 1f to rig.footR)) {
            val hip = Offset(rig.hip.x + s * 0.065f * h, rig.hip.y)
            when (look.style) {
                MagicHair.Swoop -> { limb(hip, foot, 0f, legW, look.skin); limb(hip, foot, 0f, legW * 1.25f, look.legs, 0f, 0.45f) }
                else -> limb(hip, foot, 0f, legW, look.legs)
            }
            val dir = if (p.sit > 0.5f) -s else s
            drawOval(look.shoes, Offset(foot.x - 0.07f * h + dir * 0.02f * h, foot.y - 0.035f * h), Size(0.14f * h * (if (adult) 0.85f else 1f), 0.065f * h))
            if (!adult) drawRoundRect(Color.White, Offset(foot.x - 0.065f * h + dir * 0.02f * h, foot.y + 0.012f * h), Size(0.13f * h, 0.016f * h), CornerRadius(0.008f * h))
        }
        // body
        val top = rig.shoulderY - 0.015f * h
        val len = rig.hip.y - top
        when {
            adult -> {
                drawRoundRect(look.top, Offset(p.x - 0.14f * h, top), Size(0.28f * h, len + 0.05f * h), CornerRadius(0.05f * h))
                drawPath(Path().apply { moveTo(p.x - 0.055f * h, top); lineTo(p.x + 0.055f * h, top); lineTo(p.x, top + 0.15f * h); close() }, Color.White)
                val bt = Offset(p.x, top + 0.025f * h)
                drawPath(Path().apply { moveTo(bt.x, bt.y); lineTo(bt.x - 0.05f * h, bt.y - 0.025f * h); lineTo(bt.x - 0.05f * h, bt.y + 0.025f * h); close() }, Color(0xFFE63946))
                drawPath(Path().apply { moveTo(bt.x, bt.y); lineTo(bt.x + 0.05f * h, bt.y - 0.025f * h); lineTo(bt.x + 0.05f * h, bt.y + 0.025f * h); close() }, Color(0xFFE63946))
                drawCircle(Color(0xFFB0182E), 0.012f * h, bt)
                for (k in 0 until 3) drawCircle(Color(0xFFFFD43B), 0.011f * h, Offset(p.x, top + (0.19f + k * 0.055f) * h))
            }
            look.style == MagicHair.Ponytail -> {
                val y1 = rig.hip.y + mix(0.09f, 0.05f, p.sit) * h
                val wdt = mix(0.23f, 0.29f, p.sit) * h
                val sw = p.sway * 0.03f * h
                val dress = Path().apply {
                    moveTo(p.x - 0.12f * h, top); lineTo(p.x + 0.12f * h, top)
                    quadraticTo(p.x + 0.13f * h, top + len * 0.6f, p.x + wdt + sw, y1)
                    quadraticTo(p.x + wdt * 0.5f, y1 + 0.03f * h, p.x + sw, y1)
                    quadraticTo(p.x - wdt * 0.5f, y1 + 0.03f * h, p.x - wdt + sw, y1)
                    quadraticTo(p.x - 0.13f * h, top + len * 0.6f, p.x - 0.12f * h, top)
                    close()
                }
                drawPath(dress, look.top)
                drawRect(look.extra, Offset(p.x - 0.13f * h, top + len * 0.38f), Size(0.26f * h, 0.035f * h))
                for (k in 0 until 4) drawCircle(Color.White.copy(alpha = 0.7f), 0.012f * h, Offset(p.x - wdt * 0.6f + k * wdt * 0.4f + sw, y1 - 0.04f * h))
            }
            else -> {
                drawRoundRect(look.legs, Offset(p.x - 0.135f * h, rig.hip.y - 0.04f * h), Size(0.27f * h, 0.08f * h), CornerRadius(0.03f * h))
                drawRoundRect(look.top, Offset(p.x - 0.15f * h, top), Size(0.30f * h, len + 0.02f * h), CornerRadius(0.07f * h))
                if (look.style == MagicHair.Spiky) drawRect(look.extra, Offset(p.x - 0.15f * h, top + len * 0.45f), Size(0.30f * h, 0.04f * h))
                else star5(Offset(p.x, top + len * 0.42f), 0.055f * h, look.extra, 1f)
            }
        }
        // arms
        val armW = if (adult) 0.06f * h else 0.075f * h
        for ((s, sh, hand) in listOf(Triple(-1f, rig.shL, rig.handL), Triple(1f, rig.shR, rig.handR))) {
            val bend = s * 0.05f * h
            if (adult) {
                limb(sh, hand, bend, armW, look.top)
                drawCircle(Color.White, 0.036f * h, hand)
            } else {
                limb(sh, hand, bend, armW, look.skin)
                if (look.style == MagicHair.Ponytail) drawCircle(look.top, 0.055f * h, sh)
                else limb(sh, hand, bend, armW * 1.3f, look.top, 0f, 0.32f)
                drawCircle(look.skin, 0.042f * h, hand)
            }
        }
        head(p, look, rig, t)
        if (adult && p.hat) { val (at, rot) = hatAt(t, rig); topHat(at, r, rot) }
    }

    private fun DrawScope.head(p: Pose, look: Outfit, rig: Rig, t: Float) {
        val c = rig.head
        val r = rig.r
        val adult = look.adult
        val skinDark = lerp(look.skin, Color(0xFF5A2E1E), 0.25f)
        for (s in listOf(-1f, 1f)) {
            drawCircle(look.skin, 0.2f * r, c + Offset(s * 0.96f * r, 0.08f * r))
            drawCircle(skinDark, 0.1f * r, c + Offset(s * 0.98f * r, 0.08f * r))
        }
        if (adult) for (s in listOf(-1f, 1f)) drawOval(look.hair, c + Offset(s * 0.88f * r - 0.18f * r, -0.45f * r), Size(0.36f * r, 0.62f * r))
        drawCircle(look.skin, r, c)
        drawCircle(Color.White.copy(alpha = 0.14f), 0.5f * r, c + Offset(-0.35f * r, -0.4f * r))
        val dx = p.look * 0.16f * r
        // hair
        when (look.style) {
            MagicHair.Spiky -> hair(Path().apply {
                for (j in 0..10) {
                    val a = PIf + PIf * j / 10f
                    val rr = if (j % 2 == 1) 1.24f * r else 0.98f * r
                    val q = c + Offset(cos(a) * rr + dx * 0.3f, sin(a) * rr)
                    if (j == 0) moveTo(q.x, q.y) else lineTo(q.x, q.y)
                }
                for (j in 0..6) {
                    val x = c.x + r * (0.95f - j * 0.32f) + dx * 0.5f
                    lineTo(x, c.y - r * (if (j % 2 == 0) 0.3f else 0.5f))
                }
                close()
            }, look.hair, r)
            MagicHair.Swoop -> {
                // white-blond, a soft fringe swept to one side and a tuft sticking up
                hair(Path().apply {
                    for (j in 0..12) {
                        val a = PIf - 0.12f + (PIf + 0.24f) * j / 12f
                        val q = c + Offset(cos(a) * 1.07f * r + dx * 0.3f, sin(a) * 1.07f * r)
                        if (j == 0) moveTo(q.x, q.y) else lineTo(q.x, q.y)
                    }
                    lineTo(c.x + 0.92f * r, c.y - 0.2f * r)
                    quadraticTo(c.x + 0.3f * r + dx * 0.5f, c.y - 0.12f * r, c.x - 0.45f * r + dx * 0.5f, c.y - 0.42f * r)
                    quadraticTo(c.x - 0.7f * r, c.y - 0.3f * r, c.x - 1.0f * r, c.y - 0.05f * r)
                    close()
                }, look.hair, r)
                hair(Path().apply {
                    moveTo(c.x - 0.1f * r + dx * 0.3f, c.y - 1.0f * r)
                    quadraticTo(c.x - 0.05f * r, c.y - 1.45f * r, c.x + 0.28f * r, c.y - 1.38f * r)
                    quadraticTo(c.x + 0.08f * r, c.y - 1.22f * r, c.x + 0.18f * r + dx * 0.3f, c.y - 1.0f * r)
                    close()
                }, look.hair, r)
            }
            MagicHair.Ponytail -> {
                hair(Path().apply {
                    for (j in 0..12) {
                        val a = PIf - 0.15f + (PIf + 0.3f) * j / 12f
                        val q = c + Offset(cos(a) * 1.05f * r, sin(a) * 1.05f * r)
                        if (j == 0) moveTo(q.x, q.y) else lineTo(q.x, q.y)
                    }
                    var x = c.x + 0.98f * r
                    val y = c.y - 0.32f * r
                    lineTo(x, y)
                    for (j in 0 until 3) { quadraticTo(x - 0.33f * r, y + 0.2f * r, x - 0.65f * r, y); x -= 0.65f * r }
                    close()
                }, look.hair, r)
                // a pink bow where the ponytail is tied
                val b = Offset(c.x + 0.5f * r, c.y - 0.86f * r)
                drawPath(Path().apply { moveTo(b.x, b.y); lineTo(b.x - 0.3f * r, b.y - 0.2f * r); lineTo(b.x - 0.3f * r, b.y + 0.2f * r); close() }, look.extra)
                drawPath(Path().apply { moveTo(b.x, b.y); lineTo(b.x + 0.3f * r, b.y - 0.2f * r); lineTo(b.x + 0.3f * r, b.y + 0.2f * r); close() }, look.extra)
                drawCircle(lerp(look.extra, Color.White, 0.3f), 0.09f * r, b)
            }
            MagicHair.Magician -> if (!p.hat) {
                // bald and shiny under the hat, with one little curl
                drawCircle(Color.White.copy(alpha = 0.35f), 0.18f * r, c + Offset(-0.3f * r, -0.62f * r))
                drawArc(look.hair, 180f, 270f, false, c + Offset(-0.12f * r, -1.25f * r), Size(0.3f * r, 0.3f * r), style = Stroke(0.08f * r, cap = StrokeCap.Round))
            }
        }
        // eyes
        val ex = if (adult) 0.34f * r else 0.37f * r
        val ew = if (adult) 0.15f * r else 0.22f * r
        val eyeH = (if (adult) 0.2f * r else 0.3f * r)
        val ey = c.y + (if (adult) -0.05f * r else 0.04f * r)
        for (s in listOf(-1f, 1f)) {
            val e = Offset(c.x + s * ex + dx, ey)
            if (p.blink > 0.5f) {
                drawArc(ink, 0f, 180f, false, Offset(e.x - ew / 2, e.y - eyeH * 0.25f), Size(ew, eyeH * 0.4f), style = Stroke(0.05f * r, cap = StrokeCap.Round))
            } else {
                drawOval(ink, Offset(e.x - ew / 2, e.y - eyeH / 2), Size(ew, eyeH))
                drawCircle(Color.White, ew * 0.24f, e + Offset(ew * 0.12f + p.look * ew * 0.12f, -eyeH * 0.2f))
                drawCircle(Color.White, ew * 0.1f, e + Offset(-ew * 0.15f, eyeH * 0.2f))
            }
            val by = ey - (if (adult) 0.24f * r else 0.3f * r) - p.brows * 0.1f * r
            drawLine(lerp(look.hair, ink, 0.3f), Offset(e.x - ew * 0.6f, by + (if (s < 0) 0.02f else -0.02f) * r * (1 - p.brows)),
                Offset(e.x + ew * 0.6f, by + (if (s < 0) -0.02f else 0.02f) * r * (1 - p.brows)), (if (adult) 0.08f else 0.06f) * r, StrokeCap.Round)
            drawCircle(blush, 0.15f * r, Offset(c.x + s * 0.6f * r + dx, c.y + 0.3f * r), alpha = 0.45f)
        }
        // nose
        if (adult) drawCircle(lerp(look.skin, Color(0xFFE0806A), 0.45f), 0.15f * r, Offset(c.x + dx * 1.2f, c.y + 0.16f * r))
        else drawCircle(skinDark, 0.055f * r, Offset(c.x + dx * 1.2f, c.y + 0.2f * r))
        // mouth
        val m = Offset(c.x + dx, c.y + (if (adult) 0.55f else 0.44f) * r)
        when (p.mouth) {
            0 -> drawPath(Path().apply { moveTo(m.x - 0.2f * r, m.y - 0.03f * r); quadraticTo(m.x, m.y + 0.2f * r, m.x + 0.2f * r, m.y - 0.03f * r) },
                Color(0xFF6B2A2A), style = Stroke(0.06f * r, cap = StrokeCap.Round))
            1 -> {
                drawOval(Color(0xFF7A2E2E), Offset(m.x - 0.09f * r, m.y - 0.1f * r), Size(0.18f * r, 0.22f * r))
                drawOval(Color(0xFFFF8FA3), Offset(m.x - 0.06f * r, m.y + 0.02f * r), Size(0.12f * r, 0.08f * r))
            }
            else -> {
                val d = Path().apply {
                    moveTo(m.x - 0.26f * r, m.y - 0.05f * r); lineTo(m.x + 0.26f * r, m.y - 0.05f * r)
                    quadraticTo(m.x, m.y + 0.5f * r, m.x - 0.26f * r, m.y - 0.05f * r); close()
                }
                drawPath(d, Color(0xFF7A2E2E))
                drawRect(Color.White, Offset(m.x - 0.17f * r, m.y - 0.05f * r), Size(0.34f * r, 0.07f * r))
                drawOval(Color(0xFFFF8FA3), Offset(m.x - 0.11f * r, m.y + 0.08f * r), Size(0.22f * r, 0.1f * r))
            }
        }
        // the magician's curly moustache
        if (adult) for (s in listOf(-1f, 1f)) {
            val st = Offset(c.x + dx, c.y + 0.32f * r)
            drawPath(Path().apply {
                moveTo(st.x, st.y)
                quadraticTo(st.x + s * 0.3f * r, st.y + 0.18f * r, st.x + s * 0.5f * r, st.y + 0.02f * r)
                quadraticTo(st.x + s * 0.58f * r, st.y - 0.08f * r, st.x + s * 0.48f * r, st.y - 0.1f * r)
            }, look.hair, style = Stroke(0.12f * r, cap = StrokeCap.Round))
        }
    }

    /** Hair: filled, with a soft darker edge so light hair still stands out from the face. */
    private fun DrawScope.hair(path: Path, color: Color, r: Float) {
        drawPath(path, color)
        drawPath(path, lerp(color, Color(0xFF6B4A2A), 0.4f), style = Stroke(0.04f * r, join = StrokeJoin.Round))
        drawPath(path, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.18f), Color.Transparent), path.getBounds().top, path.getBounds().bottom))
    }

    private fun DrawScope.topHat(at: Offset, r: Float, rot: Float) {
        rotate(rot, at) {
            val crown = Color(0xFF1E1B2E)
            if (rot > 90f) drawOval(Color(0xFF07060C), Offset(at.x - 0.72f * r, at.y - 0.12f * r), Size(1.44f * r, 0.24f * r))
            drawPath(Path().apply {
                moveTo(at.x - 0.72f * r, at.y); lineTo(at.x - 0.8f * r, at.y - 1.45f * r)
                lineTo(at.x + 0.8f * r, at.y - 1.45f * r); lineTo(at.x + 0.72f * r, at.y); close()
            }, crown)
            drawOval(Color(0xFF2E2A44), Offset(at.x - 0.8f * r, at.y - 1.57f * r), Size(1.6f * r, 0.24f * r))
            drawPath(Path().apply {
                moveTo(at.x - 0.73f * r, at.y - 0.1f * r); lineTo(at.x - 0.76f * r, at.y - 0.4f * r)
                lineTo(at.x + 0.76f * r, at.y - 0.4f * r); lineTo(at.x + 0.73f * r, at.y - 0.1f * r); close()
            }, Color(0xFFE63946))
            drawLine(Color.White.copy(alpha = 0.16f), Offset(at.x - 0.48f * r, at.y - 0.5f * r), Offset(at.x - 0.52f * r, at.y - 1.35f * r), 0.12f * r, StrokeCap.Round)
            drawRoundRect(crown, Offset(at.x - 1.15f * r, at.y - 0.12f * r), Size(2.3f * r, 0.24f * r), CornerRadius(0.12f * r))
        }
    }

    // ------------------------------------------------------------ toys and tricks

    private fun DrawScope.rope(rig: Rig, phi: Float, alpha: Float) {
        val a = rig.handL; val b = rig.handR
        val hy = (a.y + b.y) / 2f
        val c = cos(phi)
        val mid = Offset(rig.hip.x, hy - c * (if (c > 0) 0.68f else 0.46f) * rig.h)
        val ctrl = mid * 2f - (a + b) / 2f
        drawPath(Path().apply { moveTo(a.x, a.y); quadraticTo(ctrl.x, ctrl.y, b.x, b.y) }, Color(0xFFFF7EB9).copy(alpha = alpha), style = Stroke(6f, cap = StrokeCap.Round))
        for (h in listOf(a, b)) drawRoundRect(Color(0xFFFFD43B).copy(alpha = alpha), h - Offset(6f, 16f), Size(12f, 30f), CornerRadius(6f))
    }

    private fun DrawScope.ball(t: Float, rigs: List<Rig>) {
        val r = 22f
        var pos: Offset
        var spin = t * 4f
        if (t < 10.6f) pos = rigs[2].handR + Offset(0f, -r * 0.6f)
        else if (t < 10.6f + 9.6f) {
            val k = floor((t - 10.6f) / 1.6f).toInt()
            val u = ((t - 10.6f) / 1.6f) - k
            val from = if (k % 2 == 0) rigs[2] else rigs[0]
            val to = if (k % 2 == 0) rigs[0] else rigs[2]
            pos = if (u < 0.3f) from.handR + Offset(0f, -r * 0.6f)
            else {
                val f = (u - 0.3f) / 0.7f
                val catchAt = (to.handL + to.handR) / 2f + Offset(0f, -r * 0.4f)
                mix(from.handR, catchAt, f) + Offset(0f, -sin(PIf * f) * 380f)
            }
            spin = t * 9f
        } else if (t < 22.2f) pos = (rigs[2].handL + rigs[2].handR) / 2f + Offset(0f, -r * 0.4f)
        else {
            // dropped when the stage arrives: it bounces, then rolls away to the tree
            val start = Offset(1050f, GROUND - 0.5f * 264f)
            val e = t - 22.2f
            val fall = seg(e, 0f, 0.35f)
            val y = if (e < 0.35f) mix(start.y, GROUND - r, fall * fall)
            else GROUND - r - abs(sin((e - 0.35f) * 5f)) * 60f * max(0f, 1f - (e - 0.35f) / 1.2f)
            val roll = 1f - (1f - seg(e, 0.2f, 3.3f)).pow(2.5f)
            val x = mix(start.x, 150f, roll)
            pos = Offset(x, y)
            spin = -(start.x - x) / r
        }
        drawOval(Color.Black.copy(alpha = 0.18f), Offset(pos.x - r, GROUND - 6f), Size(2 * r, 12f))
        val cols = listOf(Color(0xFFFF5D73), Color.White, Color(0xFF4DABF7), Color.White, Color(0xFFFFD43B), Color.White)
        for (k in 0 until 6) drawArc(cols[k], spin * 57.3f + k * 60f, 60f, true, pos - Offset(r, r), Size(2 * r, 2 * r))
        drawCircle(Color.White, r * 0.22f, pos)
        drawCircle(Color.White.copy(alpha = 0.35f), r * 0.35f, pos + Offset(-r * 0.4f, -r * 0.4f))
    }

    private fun DrawScope.balloons(t: Float, rigs: List<Rig>) {
        for ((i, k) in kids.withIndex()) {
            if (t < k.balloon) continue
            val grow = elastic(seg(t, k.balloon, k.balloon + 0.7f))
            val hand = rigs[i].handR
            val free = max(0f, t - 62.4f)
            val held = hand + Offset(sin(t * 1.1f + i) * 14f, -112f + sin(t * 1.7f + i) * 6f)
            val c = if (free > 0f) Offset(held.x + sin(free * 1.5f + i) * 30f * min(1f, free), held.y - 90f * free - 30f * free * free) else held
            val end = if (free > 0f) c + Offset(sin(t * 3f + i) * 12f, 110f) else hand
            val knot = c + Offset(0f, 46f * grow)
            drawPath(Path().apply { moveTo(knot.x, knot.y); quadraticTo((knot.x + end.x) / 2 + 14f * sin(t * 2f + i), (knot.y + end.y) / 2, end.x, end.y) },
                Color.White.copy(alpha = 0.85f), style = Stroke(2.5f))
            val col = k.look.top
            drawOval(col, Offset(c.x - 38f * grow, c.y - 46f * grow), Size(76f * grow, 92f * grow))
            drawOval(Color.White.copy(alpha = 0.45f), Offset(c.x - 24f * grow, c.y - 34f * grow), Size(18f * grow, 30f * grow))
            drawPath(Path().apply { moveTo(knot.x, knot.y - 3f); lineTo(knot.x - 8f * grow, knot.y + 8f * grow); lineTo(knot.x + 8f * grow, knot.y + 8f * grow); close() }, col)
            burst(t, k.balloon, c, 1.3f)
        }
    }

    /** The comets of light that fly from the wand to make each child's balloon. */
    private fun DrawScope.comets(t: Float, wiz: Pose, rig: Rig, rigs: List<Rig>) {
        val tip = wandTip(wiz, rig)
        for ((i, k) in kids.withIndex()) {
            val launch = k.balloon - 0.7f
            if (!inside(t, launch, k.balloon)) continue
            val target = rigs[i].handR + Offset(0f, -112f)
            for (j in 0 until 10) {
                val u = seg(t - j * 0.03f, launch, k.balloon)
                if (u <= 0f) continue
                val q = mix(tip, target, smooth(u)) + Offset(0f, -sin(PIf * u) * 160f)
                sparkle(q, (16f - j * 1.3f), if (j == 0) Color.White else k.look.top, 1f - j / 10f)
            }
        }
    }

    private fun DrawScope.bunnyAt(base: Offset, s: Float, t: Float, facing: Float) {
        val ear = sin(t * 7f) * 8f
        val head = base + Offset(0f, -0.92f * s)
        for (side in listOf(-1f, 1f)) {
            val pivot = head + Offset(side * 0.14f * s, -0.22f * s)
            rotate(side * 12f + (if (side > 0) ear else -ear * 0.4f), pivot) {
                drawOval(Color.White, Offset(pivot.x - 0.1f * s, pivot.y - 0.62f * s), Size(0.2f * s, 0.66f * s))
                drawOval(Color(0xFFFFB3C6), Offset(pivot.x - 0.05f * s, pivot.y - 0.52f * s), Size(0.1f * s, 0.48f * s))
            }
        }
        drawCircle(Color.White, 0.16f * s, base + Offset(-facing * 0.38f * s, -0.28f * s))
        drawOval(Color.White, Offset(base.x - 0.4f * s, base.y - 0.7f * s), Size(0.8f * s, 0.7f * s))
        drawOval(Color(0xFFF1ECF7), Offset(base.x - 0.22f * s, base.y - 0.5f * s), Size(0.44f * s, 0.42f * s))
        for (side in listOf(-1f, 1f)) drawOval(Color.White, Offset(base.x + side * 0.24f * s - 0.14f * s, base.y - 0.1f * s), Size(0.28f * s, 0.13f * s))
        drawCircle(Color.White, 0.34f * s, head)
        val f = facing * 0.06f * s
        for (side in listOf(-1f, 1f)) {
            drawCircle(ink, 0.06f * s, head + Offset(side * 0.14f * s + f, -0.02f * s))
            drawCircle(Color.White, 0.022f * s, head + Offset(side * 0.14f * s + f + 0.015f * s, -0.04f * s))
            drawCircle(blush, 0.07f * s, head + Offset(side * 0.22f * s + f, 0.12f * s), alpha = 0.5f)
            drawLine(Color(0xFFB8A9C9), head + Offset(side * 0.08f * s + f, 0.1f * s), head + Offset(side * 0.36f * s + f, 0.06f * s + sin(t * 9f) * 0.01f * s), 1.5f)
        }
        drawCircle(Color(0xFFFF8FA3), 0.05f * s + sin(t * 12f) * 0.006f * s, head + Offset(f, 0.08f * s))
    }

    private fun DrawScope.bunny(t: Float, wiz: Rig?) {
        if (t < 31.5f) return
        val s = 64f
        val seat = Offset(780f, GROUND + 4f)
        val front = Offset(830f, GROUND + 4f)
        var pos: Offset
        var facing = -1f
        if (t < 34.5f) {
            val start = (wiz?.handL ?: Offset(1030f, 420f)) + Offset(0f, 8f)
            val u = seg(t, 31.5f, 34.5f) * 4f
            val k = min(3, u.toInt()); val f = u - k
            val p0 = mix(start, seat, k / 4f); val p1 = mix(start, seat, (k + 1) / 4f)
            pos = mix(p0, p1, f) + Offset(0f, -sin(PIf * f) * (if (k == 0) 90f else 55f))
        } else if (t < 54.8f) {
            pos = seat + Offset(0f, -abs(sin(PIf * seg((t - 34.5f) % 3f, 2.4f, 2.9f))) * 25f)
            facing = if (t > 47f && t < 51f) 0f else -1f
        } else if (t < 57.8f) {
            val u = seg(t, 54.8f, 57.8f) * 5f
            val k = min(4, u.toInt()); val f = u - k
            pos = mix(mix(seat, front, k / 5f), mix(seat, front, (k + 1) / 5f), f) + Offset(0f, -sin(PIf * f) * 45f)
            facing = 1f
        } else {
            val jump = if (inside(t, 59.3f, 62.4f)) abs(sin(t * 6f)) * 40f else abs(sin(PIf * seg((t - 57.8f) % 2.5f, 2.0f, 2.4f))) * 25f
            pos = front + Offset(0f, -jump)
            facing = 0f
        }
        drawOval(Color.Black.copy(alpha = 0.15f), Offset(pos.x - 0.45f * s, GROUND - 4f), Size(0.9f * s, 14f))
        bunnyAt(pos, s, t, facing)
    }

    private fun DrawScope.butterfly(p: Offset, s: Float, color: Color, flap: Float, alpha: Float) {
        val w = (0.25f + 0.75f * abs(flap))
        for (side in listOf(-1f, 1f)) {
            drawOval(color.copy(alpha = alpha), Offset(p.x + (if (side < 0) -s * w else 0f), p.y - s * 0.75f), Size(s * w, s * 0.8f))
            drawOval(lerp(color, Color.White, 0.3f).copy(alpha = alpha), Offset(p.x + (if (side < 0) -s * 0.75f * w else 0f), p.y - 0.05f * s), Size(s * 0.75f * w, s * 0.6f))
        }
        drawOval(ink.copy(alpha = alpha), Offset(p.x - 0.07f * s, p.y - 0.6f * s), Size(0.14f * s, 1.1f * s))
        drawLine(ink.copy(alpha = alpha), p + Offset(0f, -0.55f * s), p + Offset(-0.25f * s, -0.95f * s), 2f)
        drawLine(ink.copy(alpha = alpha), p + Offset(0f, -0.55f * s), p + Offset(0.25f * s, -0.95f * s), 2f)
    }

    private fun DrawScope.playButterflies(t: Float) {
        val a = seg(t, 9f, 10.5f) * (1f - seg(t, 22f, 23.5f))
        if (a <= 0f) return
        for (k in 0 until 3) {
            val c = Offset(500f + k * 280f + sin(t * 0.5f + k * 2f) * 160f, 380f + k * 40f + sin(t * 1.3f + k) * 70f)
            butterfly(c, 40f, rainbow[(k * 2 + 1) % 7], sin(t * 16f + k), a)
        }
    }

    /** At the end of the scarf trick every scarf turns into a butterfly and flutters away. */
    private fun DrawScope.scarfButterflies(t: Float, rig: Rig) {
        val e = t - 42.3f
        if (e < 0f || e > 4.5f) return
        val a = 1f - seg(e, 3.2f, 4.5f)
        for (k in 0 until 22) {
            val start = scarfPoint(rig, k / 22f)
            val dir = (hash(k + 800) - 0.5f) * 2f
            val p = start + Offset(dir * 260f * e + sin(e * 3f + k) * 30f, -150f * e - 20f * e * e + cos(e * 4f + k) * 20f)
            butterfly(p, 32f + hash(k + 900) * 14f, rainbow[k % 7], sin(t * 18f + k), a)
        }
    }

    private fun DrawScope.swoosh(t: Float) {
        if (!inside(t, 20.9f, 22.6f)) return
        val p0 = Offset(-100f, 150f); val p1 = Offset(400f, -120f); val p2 = Offset(900f, 700f); val p3 = Offset(1150f, 380f)
        fun at(u: Float): Offset {
            val v = 1 - u
            return p0 * (v * v * v) + p1 * (3 * v * v * u) + p2 * (3 * v * u * u) + p3 * (u * u * u)
        }
        for (j in 0 until 18) {
            val u = seg(t - j * 0.025f, 20.9f, 22.0f)
            if (u <= 0f || u >= 1f) continue
            sparkle(at(u), 22f - j, rainbow[j % 7], 1f - j / 18f)
        }
        burst(t, 22.0f, p3, 2.4f)
    }

    private fun DrawScope.puff(t: Float) {
        val e = seg(t, 23.6f, 24.8f)
        if (e <= 0f || e >= 1f) return
        val c = Offset(1150f, 560f)
        for (k in 0 until 10) {
            val a = k * 2 * PIf / 10 + hash(k + 300)
            val d = 40f + 120f * smooth(e)
            val p = c + Offset(cos(a) * d, sin(a) * d * 0.8f)
            drawCircle(lerp(Color.White, Color(0xFFD0BFFF), hash(k + 310)), (50f + hash(k + 320) * 30f) * (0.6f + e * 0.6f), p, alpha = (1f - e) * 0.9f)
        }
        drawCircle(Color.White, 120f * (1f - e), c, alpha = (1f - e))
        burst(t, 23.7f, c, 2.6f)
    }

    // ------------------------------------------------------------ fireworks, confetti, sparkles

    private fun DrawScope.fireworks(t: Float) {
        val all = ArrayList(booms)
        if (t > 66f) { val k = floor((t - 66f) / 1.7f).toInt(); for (j in max(0, k - 1)..k) all += (66f + j * 1.7f) to Offset(200f + hash(j + 40) * 1200f, 110f + hash(j + 80) * 160f) }
        for ((i, b) in all.withIndex()) {
            val (t0, c) = b
            val e = t - t0
            if (e < 0f || e > 2.3f) continue
            val col = rainbow[(i * 3) % 7]
            if (e < 0.5f) {
                val u = e / 0.5f
                val p = Offset(c.x, mix(860f, c.y, 1f - (1f - u) * (1f - u)))
                drawLine(col.copy(alpha = 0.5f), p, p + Offset(0f, 40f), 4f, StrokeCap.Round)
                drawCircle(Color.White, 5f, p)
                continue
            }
            val f = e - 0.5f
            val fade = 1f - seg(f, 0.6f, 1.8f)
            if (f < 0.25f) drawCircle(Brush.radialGradient(listOf(col.copy(alpha = 0.6f), Color.Transparent), c, 160f), 160f, c, alpha = 1f - f / 0.25f)
            val n = if (slow) 16 else 30
            for (k in 0 until n) {
                val a = k * 2 * PIf / n + i
                val d = 190f * (1f - (-4f * f).let { kotlin.math.exp(it) })
                val p = c + Offset(cos(a) * d, sin(a) * d + 40f * f * f)
                val tail = c + Offset(cos(a) * d * 0.8f, sin(a) * d * 0.8f + 40f * f * f * 0.8f)
                drawLine(col.copy(alpha = fade * 0.6f), tail, p, 3f, StrokeCap.Round)
                if (k % 3 == 0) sparkle(p, 8f, lerp(col, Color.White, 0.5f), fade * (0.6f + 0.4f * sin(t * 20f + k)))
                else drawCircle(lerp(col, Color.White, 0.3f), 4f, p, alpha = fade)
            }
        }
    }

    private fun DrawScope.confettiRain(t: Float) {
        val e = t - 58.3f
        if (e < 0f) return
        val a = seg(e, 0f, 0.5f)
        for ((k, c) in confetti.withIndex()) {
            val speed = 110f + c[0] * 120f
            val y = ((-60f - c[1] * 900f + e * speed) % 1000f + 1000f) % 1000f - 60f
            val x = c[2] * W + sin(e * (1f + c[3]) + k) * 40f
            val rot = e * (90f + c[4] * 200f) + k * 30f
            val col = rainbow[k % 7]
            val wdt = 10f + c[5] * 8f
            val flip = abs(cos(e * (3f + c[3] * 4f) + k))
            rotate(rot, Offset(x, y)) { drawRect(col, Offset(x - wdt / 2, y - 4f * flip), Size(wdt, 8f * flip + 1f), alpha = a) }
        }
    }

    private fun DrawScope.sparkle(c: Offset, s: Float, color: Color, alpha: Float) {
        if (alpha <= 0f || s <= 0f) return
        val q = 0.2f * s
        drawCircle(Brush.radialGradient(listOf(color.copy(alpha = 0.45f * alpha.coerceIn(0f, 1f)), Color.Transparent), c, s * 1.6f), s * 1.6f, c)
        drawPath(Path().apply {
            moveTo(c.x, c.y - s)
            quadraticTo(c.x + q, c.y - q, c.x + s, c.y)
            quadraticTo(c.x + q, c.y + q, c.x, c.y + s)
            quadraticTo(c.x - q, c.y + q, c.x - s, c.y)
            quadraticTo(c.x - q, c.y - q, c.x, c.y - s)
            close()
        }, color, alpha = alpha.coerceIn(0f, 1f))
    }

    private fun DrawScope.star5(c: Offset, r: Float, color: Color, alpha: Float) {
        drawPath(Path().apply {
            for (j in 0 until 10) {
                val a = -PIf / 2 + j * PIf / 5
                val rr = if (j % 2 == 0) r else r * 0.45f
                val q = c + Offset(cos(a) * rr, sin(a) * rr)
                if (j == 0) moveTo(q.x, q.y) else lineTo(q.x, q.y)
            }
            close()
        }, color, alpha = alpha)
    }

    /** A ring of little stars flying out from [c], starting at [t0]. */
    private fun DrawScope.burst(t: Float, t0: Float, c: Offset, size: Float) {
        val e = t - t0
        if (e < 0f || e > 0.9f) return
        val u = e / 0.9f
        val d = (1f - (1f - u) * (1f - u)) * 70f * size
        for (k in 0 until 10) {
            val a = k * 2 * PIf / 10 + t0
            sparkle(c + Offset(cos(a), sin(a)) * d, (9f + 5f * size) * (1f - u), rainbow[k % 7], 1f - u)
        }
        if (u < 0.3f) drawCircle(Color.White, 30f * size * (1f - u / 0.3f), c, alpha = 0.8f * (1f - u / 0.3f))
    }

    // ------------------------------------------------------------ words

    private fun DrawScope.letters(prefix: String, word: String, cx: Float, cy: Float, t: Float, t0: Float, gap: Float, pop: Boolean, alpha: Float, rise: Float) {
        val ls = word.map { texts["$prefix$it"]!! }
        val total = ls.sumOf { it.size.width.toDouble() }.toFloat() + gap * (ls.size - 1)
        var x = cx - total / 2
        for ((i, l) in ls.withIndex()) {
            val w = l.size.width.toFloat(); val h = l.size.height.toFloat()
            val e = seg(t, t0 + i * 0.13f, t0 + i * 0.13f + 0.7f)
            if (e > 0f && word[i] != ' ') {
                val k = if (pop) elastic(e) else backOut(e)
                val y = if (pop) cy - h / 2 else mix(-260f, cy - h / 2, k)
                val wobble = sin(t * 2.4f + i * 0.9f) * 5f
                val bob = sin(t * 3f + i * 0.7f) * 6f
                val col = rainbow[(i * 2 + if (pop) 1 else 0) % 7]
                val o = Offset(x, y + bob - rise)
                val pivot = o + Offset(w / 2, h / 2)
                rotate(wobble, pivot) {
                    scale(if (pop) k else 1f, if (pop) k else 1f, pivot) {
                        drawText(l, color = outline, topLeft = o + Offset(0f, 8f), alpha = alpha, drawStyle = Stroke(22f, join = StrokeJoin.Round))
                        drawText(l, color = outline, topLeft = o, alpha = alpha, drawStyle = Stroke(18f, join = StrokeJoin.Round))
                        drawText(l, color = col, topLeft = o, alpha = alpha)
                        drawText(l, color = Color.White.copy(alpha = 0.35f), topLeft = o + Offset(-3f, -4f), alpha = alpha * 0.6f)
                        drawText(l, color = col, topLeft = o, alpha = alpha)
                    }
                }
            }
            x += w + gap
        }
    }

    private fun DrawScope.centered(key: String, cx: Float, cy: Float, alpha: Float, color: Color = Color.White) {
        val l = texts[key]!!
        val o = Offset(cx - l.size.width / 2f, cy - l.size.height / 2f)
        drawText(l, color = outline, topLeft = o, alpha = alpha, drawStyle = Stroke(10f, join = StrokeJoin.Round))
        drawText(l, color = color, topLeft = o, alpha = alpha)
    }

    private fun DrawScope.words(t: Float) {
        // "Magic!" drops in letter by letter, then floats away
        if (t < 5.2f) {
            val out = seg(t, 4.3f, 5.1f)
            letters("T", title, W / 2, 300f, t, 0.3f, 6f, false, 1f - out, out * 200f)
            centered("sub", W / 2, 450f - out * 200f, seg(t, 1.6f, 2.2f) * (1f - out))
            for (k in 0 until 8) {
                val a = t * 0.8f + k * PIf / 4
                sparkle(Offset(W / 2 + cos(a) * 380f, 300f + sin(a) * 150f - out * 200f), 14f + 5f * sin(t * 5f + k), rainbow[k % 7], seg(t, 1.2f, 1.8f) * (1f - out))
            }
        }
        if (t > 60.4f) {
            letters("E", endTitle, 520f, 165f, t, 60.4f, 4f, true, 1f, 0f)
            centered("thanks", 520f, 285f, seg(t, 61.4f, 62.0f), Color(0xFFFFF4CF))
        }
        if (t > 64.6f) {
            val l = texts["prompt"]!!
            val a = seg(t, 64.6f, 65.2f) * (0.75f + 0.25f * sin(t * 3f))
            val o = Offset(W / 2 - l.size.width / 2f, 836f - l.size.height / 2f)
            drawRoundRect(Color.Black.copy(alpha = 0.4f * a), o - Offset(30f, 12f), Size(l.size.width + 60f, l.size.height + 24f), CornerRadius(40f))
            drawText(l, color = Color.White, topLeft = o, alpha = a)
        }
    }

    private fun DrawScope.bubbles(t: Float, rigs: List<Rig>, wiz: Rig?) {
        for (l in lines) {
            if (!inside(t, l.from, l.to)) continue
            val rig = if (l.who == 3) wiz ?: continue else rigs[l.who]
            val text = texts[l.text]!!
            val pop = backOut(seg(t, l.from, l.from + 0.3f))
            val a = 1f - seg(t, l.to - 0.25f, l.to)
            val anchor = Offset(rig.head.x + (if (l.who == 3) -40f else 0f), rig.top - 6f)
            val bw = text.size.width + 44f; val bh = text.size.height + 24f
            val x = (anchor.x - bw / 2).coerceIn(16f, W - bw - 16f)
            val y = anchor.y - 22f - bh
            scale(pop, pop, anchor) {
                val tail = Path().apply { moveTo(anchor.x - 14f, y + bh - 2f); lineTo(anchor.x, anchor.y); lineTo(anchor.x + 14f, y + bh - 2f); close() }
                drawRoundRect(outline, Offset(x - 4f, y - 4f), Size(bw + 8f, bh + 8f), CornerRadius(bh / 2 + 4f), alpha = a)
                drawPath(tail, outline, alpha = a, style = Stroke(8f, join = StrokeJoin.Round))
                drawRoundRect(Color.White, Offset(x, y), Size(bw, bh), CornerRadius(bh / 2), alpha = a)
                drawPath(tail, Color.White, alpha = a)
                drawText(text, color = ink, topLeft = Offset(x + 22f, y + 12f), alpha = a)
            }
        }
    }
}
