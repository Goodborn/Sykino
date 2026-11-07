// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.TopEntry
import app.sykino.client.data.Wanted

/** Top new releases shows at most this many. */
internal const val TOP_SHOWN = 15

/** The champagne light behind the poster the mouse (or remote) is on. */
private val glow = Baked {
    drawRect(Brush.radialGradient(0f to Color(0xFFE8C98A).copy(alpha = 0.62f), 0.35f to Color(0xFFE8C98A).copy(alpha = 0.38f),
        0.7f to Color(0xFFE8C98A).copy(alpha = 0.12f), 1f to Color.Transparent,
        center = Offset(size.width / 2, size.height / 2), radius = size.minDimension / 2))
}

/**
 * One of Top new releases: its place in the list as a tall champagne numeral drawn in outline, the upright poster
 * standing over the numeral's right side, and the score as a small ring in the poster's corner. Under the mouse or
 * the remote the numeral fills in, the poster grows a little and a soft champagne light rises behind it.
 */
@Composable
internal fun TopRankCard(api: Jellyfin, e: TopEntry, rank: Int, posterHeight: Dp, modifier: Modifier, onClick: () -> Unit) {
    val f = e.find
    val item = e.item
    val posterW = posterHeight * (2f / 3f)
    val source = remember { MutableInteractionSource() }
    val lit = source.collectIsHighlightedAsState().value || source.collectIsHoveredAsState().value
    val on by animateFloatAsState(if (lit) 1f else 0f, tween(if (lit) 380 else 300), label = "lit")
    val density = LocalDensity.current
    // the numeral: about three quarters of the poster's height, its right part under the poster
    val numH = posterHeight * 0.78f
    val numSize = with(density) { numH.toSp() }
    val digitW = numH * 0.56f
    val numW = digitW * rank.toString().length
    val under = digitW * 0.42f
    val accent = Jb.accent
    Box(modifier.width(numW + posterW - under).height(posterHeight + 40.dp)
        .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick)) {
        // the light behind the poster
        // a wide soft haze, spilling past the poster on every side
        if (on > 0f) Box(Modifier.align(Alignment.CenterEnd).offset(x = posterW * 0.7f).size(posterW * 2.4f, posterHeight + 40.dp)
            .graphicsLayer { alpha = on }.drawBehind { drawBaked(glow) })
        // the numeral: outline, filling in when lit
        Box(Modifier.align(Alignment.BottomStart).offset(y = numH * 0.1f - 12.dp)) {
            val style = TextStyle(fontSize = numSize, lineHeight = numSize, fontWeight = FontWeight.Black, letterSpacing = (-2).sp)
            Text(rank.toString(), maxLines = 1, softWrap = false,
                style = style.copy(color = accent.copy(alpha = 0.85f), drawStyle = Stroke(with(density) { 2.dp.toPx() })))
            Text(rank.toString(), maxLines = 1, softWrap = false, modifier = Modifier.graphicsLayer { alpha = on },
                style = style.copy(color = accent))
        }
        // the poster
        val shape = RoundedCornerShape(10.dp)
        val px = with(density) { (posterW * 1.2f).roundToPx() }
        val picture = item?.let { api.poster(it, px) } ?: f.poster ?: f.backdrop
        Box(Modifier.align(Alignment.CenterEnd).size(posterW, posterHeight)
            .graphicsLayer { val k = 1f + 0.05f * on; scaleX = k; scaleY = k; shadowElevation = 18.dp.toPx() * on; this.shape = shape; clip = true }
            .background(Jb.surface).border(1.dp, Color.White.copy(alpha = 0.08f + 0.12f * on), shape)) {
            Text(f.title, fontSize = 13.sp, color = Jb.textFaint, maxLines = 3, modifier = Modifier.align(Alignment.Center).padding(10.dp))
            if (picture != null) RowImage(picture, Modifier.fillMaxSize())
            (item?.communityRating ?: f.rating)?.takeIf { it > 0 }?.let { ScoreRing(it, Modifier.align(Alignment.TopStart).padding(8.dp)) }
            // only when it isn't here yet: where it stands
            if (item == null && f.wanted != Wanted.Here) {
                val (text, color) = wantedLabel(f.tmdbId, f.tv, f.wanted) ?: ("Request" to accent)
                PosterChip(text, color, Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp))
            }
        }
    }
}

/** A score out of 10 as a ring that fills that far: green from 7, amber from 5.5, red below. */
@Composable
private fun ScoreRing(score: Double, modifier: Modifier) {
    val color = when { score >= 7.0 -> Color(0xFF4ADE80); score >= 5.5 -> Color(0xFFFACC15); else -> Color(0xFFF87171) }
    Box(modifier.size(30.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.78f)), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(24.dp)) {
            val w = 2.2.dp.toPx()
            val inset = w / 2
            drawArc(color.copy(alpha = 0.25f), 0f, 360f, false, Offset(inset, inset), Size(size.width - w, size.height - w), style = Stroke(w))
            drawArc(color, -90f, (score / 10.0 * 360).toFloat(), false, Offset(inset, inset), Size(size.width - w, size.height - w),
                style = Stroke(w, cap = StrokeCap.Round))
        }
        Text("%.1f".format(java.util.Locale.ROOT, score), fontSize = 8.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
    }
}
