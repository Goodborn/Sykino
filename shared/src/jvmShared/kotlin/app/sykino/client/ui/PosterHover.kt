// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

/**
 * The poster hover, shared by everything you pick from a row: with a mouse it grows a little
 * and rises on a soft shadow; on a TV the remote's focus grows it with a white outline instead.
 * [strength] below 1 tones it down for bigger things, so they don't jump at you.
 */
@Composable
fun Modifier.posterHover(source: InteractionSource, shape: Shape, strength: Float = 1f): Modifier {
    val isTv = LocalIsTv.current
    val hovered by source.collectIsHoveredAsState()
    val focusedAny by source.collectIsFocusedAsState()
    // a mouse click focuses too, so the focus look is for the TV remote only
    val focused = focusedAny && isTv
    // toned-down hovers also ease in a little slower
    // Beautify off: the focus look comes at once, without the rise and shadow
    val perf = LocalPerformance.current
    val smooth = motion(tween<Float>(if (strength < 1f) 420 else 320, easing = CubicBezierEasing(0.2f, 0.8f, 0.3f, 1f)))
    val scale by animateFloatAsState(if (focused) 1f + 0.06f * strength else if (hovered) 1f + 0.045f * strength else 1f,
        if (isTv) motion(tween(340, easing = CubicBezierEasing(0.2f, 0.8f, 0.3f, 1f))) else smooth, label = "scale")
    // the outline fades across as the remote moves, instead of jumping from poster to poster; read only while
    // drawing, so the two tiles it fades between are just repainted, not built again on every frame of it
    val outline = animateFloatAsState(if (focused) 1f else 0f, motion(tween(if (focused) 220 else 280, easing = CubicBezierEasing(0.2f, 0.8f, 0.3f, 1f))), label = "outline")
    val lift by animateFloatAsState(if (hovered && !focused && !perf) -8f * strength else 0f, smooth, label = "lift")
    val depth by animateFloatAsState(if (hovered && !focused && !perf) strength else 0f, smooth, label = "depth")
    // depth, not light: it rises on a soft dark shadow, no colour and no wash over the picture
    return graphicsLayer {
        scaleX = scale; scaleY = scale; translationY = lift.dp.toPx()
        shadowElevation = 16.dp.toPx() * depth; this.shape = shape; clip = false
        ambientShadowColor = Color.Black; spotShadowColor = Color.Black
    }
        .clip(shape)
        .then(if (isTv) Modifier.drawWithCache {
            // a 3 dp line inside the edge, as a border draws it: twice as wide along the edge, half of it
            // cut off by the clip above
            val edge = shape.createOutline(size, layoutDirection, this)
            val line = Stroke(3.dp.toPx() * 2)
            onDrawWithContent {
                drawContent()
                val a = outline.value
                if (a > 0f) drawOutline(edge, Jb.focus.copy(alpha = a), style = line)
            }
        } else Modifier)
}

/** A soft shadow into the edges of a poster (a touch at the top, more at the foot and the sides) and a hairline just inside, so it sits in the page rather than on it. */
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
