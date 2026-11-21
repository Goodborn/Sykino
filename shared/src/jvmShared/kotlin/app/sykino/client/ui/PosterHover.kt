// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.draw.shadow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import dev.chrisbanes.haze.blur.hazeBlur
import androidx.compose.ui.node.invalidateLayer
import androidx.compose.ui.node.invalidateDraw

/**
 * The poster hover, shared by everything you pick from a row: with a mouse it grows a little
 * and rises on a soft shadow; on a TV the remote's focus grows it with a white outline instead.
 * [strength] below 1 tones it down for bigger things, so they don't jump at you.
 * Beautify off: the focus look comes at once, without the rise and shadow.
 *
 * All of it lives in one drawing node that follows the remote and the mouse by itself: building a poster sets up
 * nothing else (four animations and two watchers each, before). A screenful of posters or a film's cast was built
 * that much slower, and on a weak TV opening a film's page waited a tenth of a second on its cast alone.
 */
@Composable
fun Modifier.posterHover(source: InteractionSource, shape: Shape, strength: Float = 1f, lit: androidx.compose.runtime.MutableState<Boolean>? = null,
                         reveal: HoverReveal? = null): Modifier =
    this then PosterHover(source, shape, strength, LocalIsTv.current, LocalPerformance.current, lit, LocalPageTop.current, reveal)

/**
 * A poster's look under the mouse (or the remote): it dims, and a play circle with its name, year and rating slides
 * up over it ([HoverInfo] draws it). Its parts are only built while it shows.
 */
class HoverReveal {
    val amount = androidx.compose.animation.core.Animatable(0f)
    var showing by androidx.compose.runtime.mutableStateOf(false)
}

private data class PosterHover(val source: InteractionSource, val shape: Shape, val strength: Float, val tv: Boolean, val still: Boolean,
                               val lit: androidx.compose.runtime.MutableState<Boolean>?, val top: androidx.compose.runtime.State<Boolean>,
                               val reveal: HoverReveal?) :
    androidx.compose.ui.node.ModifierNodeElement<PosterHoverNode>() {
    override fun create() = PosterHoverNode(source, shape, strength, tv, still, lit).also { it.top = top; it.reveal = reveal }
    override fun update(node: PosterHoverNode) { node.lit = lit; node.top = top; node.reveal = reveal; node.update(source, shape, strength, tv, still) }
}

/** [lit]: set while the remote is on it (a TV) or the mouse over it, for its name under it to brighten while drawing. */
private class PosterHoverNode(var source: InteractionSource, var shape: Shape, var strength: Float, var tv: Boolean, var still: Boolean,
                              var lit: androidx.compose.runtime.MutableState<Boolean>?) :
    Modifier.Node(), androidx.compose.ui.node.LayoutModifierNode, androidx.compose.ui.node.DrawModifierNode {
    private val scale = androidx.compose.animation.core.Animatable(1f)
    private val outline = androidx.compose.animation.core.Animatable(0f)
    /** the mouse's rise: 0 to 1 */
    private val rise = androidx.compose.animation.core.Animatable(0f)
    private var focused = false
    private var hovered = false
    private var watching: kotlinx.coroutines.Job? = null
    /** whether its page is on top: one that just went under another (a film opening over Home) settles at once, as its
     * easing back would paint the page underneath afresh on every frame of the new page's fade */
    var top: androidx.compose.runtime.State<Boolean>? = null
    var reveal: HoverReveal? = null
    /** the slow settle of a poster growing under the mouse */
    private val grow = CubicBezierEasing(0f, 0f, 0.2f, 1f)
    private val ease = CubicBezierEasing(0.2f, 0.8f, 0.3f, 1f)
    private val layer: androidx.compose.ui.graphics.GraphicsLayerScope.() -> Unit = {
        val sc = scale.value
        scaleX = sc; scaleY = sc
        val r = if (reveal != null) 0f else rise.value
        translationY = -8.dp.toPx() * strength * r
        // its shadow is drawn by [draw] (see [liftShadow]), not the layer's: a row is painted once into a picture of its
        // own, which cut the layer's shadow off below the poster, and the next poster covered its right side
        shape = this@PosterHoverNode.shape; clip = true
    }

    /** How much of its shadow a poster casts now: a revealing one as it grows (the remote's too), a rising one as it rises. */
    private fun shadowAmount(): Float {
        if (strength == 0f) return 0f
        val rv = reveal
        return if (rv != null) rv.amount.value * strength else rise.value * strength
    }

    fun update(source: InteractionSource, shape: Shape, strength: Float, tv: Boolean, still: Boolean) {
        val again = source != this.source
        this.source = source; this.shape = shape; this.strength = strength; this.tv = tv; this.still = still
        if (again && isAttached) { focused = false; hovered = false; watch() }
        invalidateLayer(); invalidateDraw()
    }

    override fun onAttach() = watch()

    private fun watch() {
        watching?.cancel()
        watching = coroutineScope.launch {
            var focuses = 0; var hovers = 0
            source.interactions.collect { i ->
                when (i) {
                    is androidx.compose.foundation.interaction.FocusInteraction.Focus -> focuses++
                    is androidx.compose.foundation.interaction.FocusInteraction.Unfocus -> focuses--
                    is androidx.compose.foundation.interaction.HoverInteraction.Enter -> hovers++
                    is androidx.compose.foundation.interaction.HoverInteraction.Exit -> hovers--
                    else -> return@collect
                }
                // a mouse click focuses too, so the focus look is for the TV remote only
                val f = focuses > 0 && tv
                val h = hovers > 0
                if (f == focused && h == hovered) return@collect
                focused = f; hovered = h
                lit?.value = f || h
                move()
            }
        }
    }

    private fun move() {
        val still = still || top?.value == false
        val rv = reveal
        val target = if (rv != null) (if (focused || hovered) 1f + 0.05f * strength else 1f)
            else if (focused) 1f + 0.06f * strength else if (hovered) 1f + 0.045f * strength else 1f
        coroutineScope.launch {
            if (still) scale.snapTo(target)
            else if (rv != null) scale.animateTo(target, tween(if (tv) 380 else 500, easing = grow))
            else scale.animateTo(target, tween(if (tv) 340 else if (strength < 1f) 420 else 320, easing = ease))
        }
        if (rv != null) coroutineScope.launch {
            val on = focused || hovered
            if (on) rv.showing = true
            // a device that can't keep up (DrawSpeed) shows it at once: a fade over the poster is a frame of extra drawing each step
            if (still || DrawSpeed.slow) rv.amount.snapTo(if (on) 1f else 0f) else rv.amount.animateTo(if (on) 1f else 0f, tween(300, easing = ease))
            if (!on) rv.showing = false
        }
        // the outline fades across as the remote moves, instead of jumping from poster to poster
        if (tv) coroutineScope.launch {
            val to = if (focused) 1f else 0f
            if (still) outline.snapTo(to) else outline.animateTo(to, tween(if (focused) 220 else 280, easing = ease))
        }
        // depth, not light: it rises on a soft dark shadow, no colour and no wash over the picture
        coroutineScope.launch {
            val to = if (hovered && !focused && !still) 1f else 0f
            rise.animateTo(to, tween(if (strength < 1f) 420 else 320, easing = ease))
        }
    }

    override fun androidx.compose.ui.layout.MeasureScope.measure(measurable: androidx.compose.ui.layout.Measurable,
                                                                  constraints: androidx.compose.ui.unit.Constraints): androidx.compose.ui.layout.MeasureResult {
        val p = measurable.measure(constraints)
        return layout(p.width, p.height) { p.placeWithLayer(0, 0, layerBlock = layer) }
    }

    override fun androidx.compose.ui.graphics.drawscope.ContentDrawScope.draw() {
        // the shadow falls down and a little to the left, as from a light above and to the right, so the lit poster
        // stands up off the page; it grows and rises with the poster. One small picture stretched: cheap on any chip
        val sh = shadowAmount()
        if (sh > 0f) {
            val sc = scale.value
            val w = size.width * sc; val h = size.height * sc
            val lift = if (reveal != null) 0f else -8.dp.toPx() * strength * rise.value
            val left = (size.width - w) / 2f; val top = (size.height - h) / 2f + lift
            val mx = w * 0.16f; val my = h * 0.12f
            drawBaked(liftShadow, androidx.compose.ui.geometry.Offset(left - mx - w * 0.05f, top - my + h * 0.07f),
                androidx.compose.ui.geometry.Size(w + mx * 2f, h + my * 2f), alpha = 0.85f * sh)
        }
        drawContent()
        val a = outline.value
        // a 3 dp line inside the edge, as a border draws it: twice as wide along the edge, half of it cut off by the clip
        if (tv && a > 0f) drawOutline(shape.createOutline(size, layoutDirection, this), Jb.focus.copy(alpha = a), style = Stroke(3.dp.toPx() * 2))
    }
}

/**
 * A soft blend (a shade or fade) painted once into a small picture, which is then stretched over the place it covers.
 * Its steps are set in fractions of that place, so stretching keeps them where they are. Painting a blend with several
 * steps directly, on every frame, cost a TV's graphics chip more than the rest of the screen together (the poster
 * shade alone was half of each frame); stretching a small picture is the cheapest thing it does.
 */
class Baked(private val n: Int = 64, private val paint: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit) {
    val image: androidx.compose.ui.graphics.ImageBitmap by lazy {
        val bmp = androidx.compose.ui.graphics.ImageBitmap(n, n)
        androidx.compose.ui.graphics.drawscope.CanvasDrawScope().draw(androidx.compose.ui.unit.Density(1f),
            androidx.compose.ui.unit.LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(bmp), androidx.compose.ui.geometry.Size(n.toFloat(), n.toFloat()), paint)
        bmp
    }
}

/** Draws [b] stretched over [size] at [topLeft], see [Baked]. */
fun androidx.compose.ui.graphics.drawscope.DrawScope.drawBaked(b: Baked, topLeft: androidx.compose.ui.geometry.Offset = androidx.compose.ui.geometry.Offset.Zero,
                                                              size: androidx.compose.ui.geometry.Size = this.size, alpha: Float = 1f) {
    if (size.width < 1f || size.height < 1f || alpha <= 0f) return
    drawImage(b.image, dstOffset = androidx.compose.ui.unit.IntOffset(topLeft.x.toInt(), topLeft.y.toInt()),
        dstSize = androidx.compose.ui.unit.IntSize(kotlin.math.ceil(size.width).toInt(), kotlin.math.ceil(size.height).toInt()),
        alpha = alpha, filterQuality = androidx.compose.ui.graphics.FilterQuality.Low)
}

/**
 * A lit poster's shadow: dark in the middle, softening out to nothing at its edges (rings of faint dark, each a little
 * smaller, stacked), painted once. [PosterHoverNode] stretches it a little wider than the poster under it.
 */
private val liftShadow = Baked {
    val n = 14
    val step = size.minDimension * 0.24f / n
    for (i in 0 until n) {
        val inset = step * i
        drawRoundRect(Color.Black.copy(alpha = 0.075f), topLeft = androidx.compose.ui.geometry.Offset(inset, inset),
            size = androidx.compose.ui.geometry.Size(size.width - inset * 2f, size.height - inset * 2f),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius((size.minDimension * 0.22f - inset).coerceAtLeast(2f)))
    }
}

private val edgeShade = Baked {
    drawRect(androidx.compose.ui.graphics.Brush.verticalGradient(
        0f to Color.Black.copy(alpha = 0.16f), 0.22f to Color.Transparent, 0.68f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.42f)))
    drawRect(androidx.compose.ui.graphics.Brush.horizontalGradient(
        0f to Color.Black.copy(alpha = 0.22f), 0.14f to Color.Transparent, 0.86f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.22f)))
}

fun Modifier.posterEdge(): Modifier = drawWithCache {
    val line = Stroke(2.dp.toPx())
    onDrawWithContent {
        drawContent()
        drawBaked(edgeShade)
        drawRect(Color.White.copy(alpha = 0.09f), style = line)
    }
}

private val veil = Baked {
    drawRect(androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color.White.copy(alpha = 0.10f), Color.Transparent),
        start = androidx.compose.ui.geometry.Offset.Zero, end = androidx.compose.ui.geometry.Offset(size.width, size.height)))
}

/**
 * A lit poster's shade, as a film's page shades its picture behind the cast: light at the top, so the picture still
 * shows, fading to a middle dark at the foot. Painted once and stretched, like [veil].
 */
private val litShade = Baked {
    drawRect(androidx.compose.ui.graphics.Brush.verticalGradient(
        0f to Color.Black.copy(alpha = 0.18f), 0.35f to Color.Black.copy(alpha = 0.3f), 0.65f to Color.Black.copy(alpha = 0.55f), 1f to Color.Black.copy(alpha = 0.72f)))
}

/**
 * What a poster shows under the mouse or the remote (see [Reveal]): shaded ([litShade]), a soft light from its top corner,
 * and a white play circle with the name, year and rating sliding up into the middle. [small]: a wide, short tile
 * (one line of name, a smaller circle).
 */
@Composable
fun androidx.compose.foundation.layout.BoxScope.HoverInfo(r: HoverReveal, title: String, year: Int?, rating: Double?, small: Boolean, line: String? = null) {
    if (!r.showing) return
    // the circle's soft shadow only where shadows are cheap (a TV's or a slow device's chip pays for it every frame)
    val shadowed = !LocalIsTv.current && !DrawSpeed.slow
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.matchParentSize().graphicsLayer { alpha = r.amount.value }
        .drawWithCache { onDrawBehind { drawBaked(litShade); drawBaked(veil) } }) {
        // the circle and words are sized for a poster 150 dp wide (a wide tile 120 dp high): on a smaller one (a TV's, a
        // phone's) they shrink with it, so they keep the same share of the picture instead of covering it
        val fit = minOf(maxWidth / 150.dp, maxHeight / (if (small) 120.dp else 225.dp)).coerceIn(0.5f, 1f)
        Scaled(fit) {
        androidx.compose.foundation.layout.Column(
            Modifier.align(androidx.compose.ui.Alignment.Center).padding(horizontal = 10.dp)
                .graphicsLayer { translationY = (1f - r.amount.value) * 16.dp.toPx() },
            horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
        ) {
            val circle = if (small) 38.dp else 48.dp
            androidx.compose.foundation.layout.Box(
                Modifier.graphicsLayer { val k = 1f + 0.1f * r.amount.value; scaleX = k; scaleY = k }
                    .size(circle).then(if (shadowed) Modifier.androidxShadow(circle) else Modifier).clip(androidx.compose.foundation.shape.CircleShape).background(Color.White),
                contentAlignment = androidx.compose.ui.Alignment.Center,
            ) {
                androidx.compose.foundation.Image(JbIcons.play, null, Modifier.size(circle * 0.46f).padding(start = 2.dp),
                    colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Color.Black))
            }
            androidx.compose.foundation.layout.Spacer(Modifier.height(if (small) 6.dp else 10.dp))
            Text(title, fontSize = if (small) 13.sp else 14.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, color = Color.White,
                lineHeight = 17.sp, maxLines = if (small) 1 else 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            val meta = line ?: year?.toString()
            if (meta != null || rating != null) androidx.compose.foundation.layout.Row(Modifier.padding(top = 3.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                meta?.let { Text(it, fontSize = 12.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium, color = Color.White.copy(alpha = 0.8f), maxLines = 1) }
                if (meta != null && rating != null) androidx.compose.foundation.layout.Spacer(Modifier.width(8.dp))
                rating?.takeIf { it > 0 }?.let {
                    Text("★", fontSize = 11.sp, color = Color(0xFFFACC15))
                    androidx.compose.foundation.layout.Spacer(Modifier.width(2.dp))
                    Text("%.1f".format(java.util.Locale.ROOT, it), fontSize = 12.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
                        color = Color.White.copy(alpha = 0.8f))
                }
            }
        }
        }
    }
}

private fun Modifier.androidxShadow(circle: androidx.compose.ui.unit.Dp) =
    this.shadow(10.dp, androidx.compose.foundation.shape.CircleShape, ambientColor = Color.White.copy(alpha = 0.2f), spotColor = Color.White.copy(alpha = 0.2f))

/** Frosted glass over what a page shares in [haze]: blurred 20 dp, under a dark see-through tint (the bar, the search field). */
fun Modifier.hazeBlurGlass(haze: dev.chrisbanes.haze.HazeState, tint: Color = Color(0xFF0E0E10).copy(alpha = 0.38f), radius: androidx.compose.ui.unit.Dp = 20.dp): Modifier =
    this.then(Modifier.hazeBlur(dev.chrisbanes.haze.HazeInput.Sources(haze), dev.chrisbanes.haze.blur.HazeBlurStyle {
        blurRadius(radius)
        noiseFactor(0f)
        colorEffects(listOf(dev.chrisbanes.haze.blur.HazeColorEffect.tint(tint)))
    }))

/**
 * A menu or drop list as see-through dark glass: the page shows through it, darkened, under a fine light edge and a
 * soft light along the top. (A menu opens in a layer of its own, which can't blur what's under it.)
 */
fun Modifier.glassMenu(shape: Shape): Modifier =
    this.shadow(30.dp, shape, ambientColor = Color.Black.copy(alpha = 0.35f), spotColor = Color.Black.copy(alpha = 0.35f))
        .clip(shape)
        .background(Color(0xFF0E0E10).copy(alpha = 0.78f))
        .background(androidx.compose.ui.graphics.Brush.verticalGradient(0f to Color.White.copy(alpha = 0.06f), 0.4f to Color.Transparent))
        .border(1.dp, Color.White.copy(alpha = 0.10f), shape)
