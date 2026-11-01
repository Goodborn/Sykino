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
import kotlinx.coroutines.launch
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
fun Modifier.posterHover(source: InteractionSource, shape: Shape, strength: Float = 1f, lit: androidx.compose.runtime.MutableState<Boolean>? = null): Modifier =
    this then PosterHover(source, shape, strength, LocalIsTv.current, LocalPerformance.current, lit, LocalPageTop.current)

private data class PosterHover(val source: InteractionSource, val shape: Shape, val strength: Float, val tv: Boolean, val still: Boolean,
                               val lit: androidx.compose.runtime.MutableState<Boolean>?, val top: androidx.compose.runtime.State<Boolean>) :
    androidx.compose.ui.node.ModifierNodeElement<PosterHoverNode>() {
    override fun create() = PosterHoverNode(source, shape, strength, tv, still, lit).also { it.top = top }
    override fun update(node: PosterHoverNode) { node.lit = lit; node.top = top; node.update(source, shape, strength, tv, still) }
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
    private val ease = CubicBezierEasing(0.2f, 0.8f, 0.3f, 1f)
    private val layer: androidx.compose.ui.graphics.GraphicsLayerScope.() -> Unit = {
        val sc = scale.value
        scaleX = sc; scaleY = sc
        val r = rise.value
        translationY = -8.dp.toPx() * strength * r
        shadowElevation = 16.dp.toPx() * strength * r
        shape = this@PosterHoverNode.shape; clip = true
        ambientShadowColor = Color.Black; spotShadowColor = Color.Black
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
        val target = if (focused) 1f + 0.06f * strength else if (hovered) 1f + 0.045f * strength else 1f
        coroutineScope.launch {
            if (still) scale.snapTo(target)
            else scale.animateTo(target, tween(if (tv) 340 else if (strength < 1f) 420 else 320, easing = ease))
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
class Baked(private val paint: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit) {
    val image: androidx.compose.ui.graphics.ImageBitmap by lazy {
        val n = 64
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
