package app.sykino.client

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.ui.Jb

private val volumeGold = Color(0xFFE8C27E)
private val volumeHot = Color(0xFFF0A35E)

/**
 * The volume card the PC player shows for a moment after the volume changes: it drops in from the top,
 * the champagne bar glides to the new level, the number counts there, and the speaker's waves light up
 * one by one as it gets louder (a little nudge each press). Above 100% (Volume above 100% on) the extra
 * part turns warmer, past a small mark. [bump] changes on every press, even one that hits the end.
 */
@Composable
fun VolumeOsd(visible: Boolean, volume: Int, max: Int, muted: Boolean, bump: Long, modifier: Modifier = Modifier) {
    AnimatedVisibility(visible, modifier,
        enter = fadeIn(tween(160)) + slideInVertically(spring(0.7f, Spring.StiffnessMediumLow)) { -it } +
            scaleIn(spring(0.7f, Spring.StiffnessMediumLow), initialScale = 0.85f),
        exit = fadeOut(tween(260)) + slideOutVertically(tween(260)) { -it / 2 } + scaleOut(tween(260), targetScale = 0.92f)) {
        val level by animateFloatAsState(if (muted) 0f else volume / 100f, spring(0.8f, Spring.StiffnessMediumLow))
        val shown by animateIntAsState(volume, tween(220))
        val maxLevel = max / 100f
        // each press: the speaker gives a small kick and the whole card breathes out a touch
        val kick = remember { Animatable(0f) }
        LaunchedEffect(bump) { if (bump > 0) { kick.snapTo(1f); kick.animateTo(0f, spring(0.45f, Spring.StiffnessMedium)) } }
        Row(Modifier.graphicsLayer { scaleX = 1f + kick.value * 0.03f; scaleY = scaleX }
            .clip(RoundedCornerShape(50)).background(playerGlass).border(1.dp, playerEdge, RoundedCornerShape(50))
            .padding(start = 14.dp, end = 18.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Speaker(level, muted, kick.value, Modifier.size(26.dp))
            Canvas(Modifier.width(170.dp).height(14.dp)) {
                val h = 6.dp.toPx(); val top = (size.height - h) / 2; val r = CornerRadius(h / 2)
                drawRoundRect(Color.White.copy(alpha = 0.16f), Offset(0f, top), Size(size.width, h), r)
                val full = size.width / maxLevel
                val x = (level.coerceIn(0f, maxLevel) * full).coerceAtMost(size.width)
                if (x > 0f) {
                    drawRoundRect(Brush.horizontalGradient(listOf(volumeGold.copy(alpha = 0.75f), volumeGold), 0f, full.coerceAtMost(x)),
                        Offset(0f, top), Size(x.coerceAtMost(full), h), r)
                    if (x > full) drawRoundRect(Brush.horizontalGradient(listOf(volumeGold, volumeHot), full, size.width),
                        Offset(full - h, top), Size(x - full + h, h), r)
                    // a soft light riding the end of the bar, brighter on each press
                    drawCircle(Brush.radialGradient(listOf((if (x > full) volumeHot else Jb.focus).copy(alpha = 0.55f + 0.35f * kick.value), Color.Transparent),
                        Offset(x, size.height / 2), size.height), size.height, Offset(x, size.height / 2))
                    drawCircle(Color.White, h * 0.75f, Offset(x.coerceAtLeast(h * 0.75f), size.height / 2))
                }
                if (maxLevel > 1f) drawLine(Color.White.copy(alpha = 0.5f), Offset(full, top - 3.dp.toPx()), Offset(full, top + h + 3.dp.toPx()), 1.5f)
            }
            Text(if (muted) "Muted" else "$shown%", Modifier.width(52.dp), fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                color = if (muted) Jb.text.copy(alpha = 0.7f) else if (volume > 100) volumeHot else Jb.text, textAlign = TextAlign.End, maxLines = 1)
        }
    }
}

/** A speaker with three waves, each lighting up as [level] passes it; [muted] fades them and draws a cross. */
@Composable
private fun Speaker(level: Float, muted: Boolean, kick: Float, modifier: Modifier) {
    val waves = (1..3).map { i ->
        animateFloatAsState(if (!muted && level > (i - 1) / 3f + 0.01f) 1f else 0f, tween(180)).value
    }
    val cross by animateFloatAsState(if (muted) 1f else 0f, spring(0.6f, Spring.StiffnessMedium))
    Box(modifier) {
        Canvas(Modifier.matchParentSize().graphicsLayer { scaleX = 1f + kick * 0.12f; scaleY = scaleX }) {
            val s = size.minDimension; val cy = size.height / 2
            val body = Path().apply {
                moveTo(s * 0.08f, cy - s * 0.14f); lineTo(s * 0.26f, cy - s * 0.14f); lineTo(s * 0.46f, cy - s * 0.32f)
                lineTo(s * 0.46f, cy + s * 0.32f); lineTo(s * 0.26f, cy + s * 0.14f); lineTo(s * 0.08f, cy + s * 0.14f); close()
            }
            drawPath(body, Jb.text)
            val stroke = Stroke(s * 0.075f, cap = StrokeCap.Round)
            waves.forEachIndexed { i, on ->
                val rad = s * (0.13f + 0.13f * i) + kick * s * 0.04f * on
                drawArc(Jb.text.copy(alpha = 0.18f + 0.82f * on * (1f - cross)), -45f, 90f, false,
                    Offset(s * 0.44f - rad, cy - rad), Size(rad * 2, rad * 2), style = stroke)
            }
            if (cross > 0f) {
                val c = Offset(s * 0.76f, cy); val d = s * 0.14f * cross
                drawLine(volumeHot, c + Offset(-d, -d), c + Offset(d, d), s * 0.085f, StrokeCap.Round)
                drawLine(volumeHot, c + Offset(-d, d), c + Offset(d, -d), s * 0.085f, StrokeCap.Round)
            }
        }
    }
}
