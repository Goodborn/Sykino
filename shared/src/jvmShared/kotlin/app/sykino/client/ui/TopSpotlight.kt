// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.TopEntry
import app.sykino.client.data.Wanted

/** The shade behind a spotlight card's words: dark along the foot and the left, the picture clear at the top right. */
private val spotShade = Baked {
    drawRect(Brush.verticalGradient(0f to Color.Transparent, 0.45f to Color.Black.copy(alpha = 0.15f), 1f to Color.Black.copy(alpha = 0.88f)))
    drawRect(Brush.horizontalGradient(0f to Color.Black.copy(alpha = 0.45f), 0.6f to Color.Transparent))
}

/**
 * One of Top new releases, as a wide spotlight card instead of a plain tile: the film's backdrop, its place in the
 * list as a tall champagne numeral, its name and year beside it, and where it stands (on your server, asked for,
 * or ready to ask for) as a small glass pill in the corner. As tall as the row's other posters, so the rows line up.
 */
@Composable
internal fun SpotlightCard(api: Jellyfin, e: TopEntry, rank: Int, height: Dp, modifier: Modifier, onClick: () -> Unit) {
    val f = e.find
    val item = e.item
    val width = height * (16f / 9f)
    val source = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(14.dp)
    val px = with(LocalDensity.current) { (width * 1.1f).roundToPx() }
    val picture = item?.let { api.wideImage(it, px) } ?: f.backdrop ?: f.poster
    Box(modifier.size(width, height).hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick)
        .posterHover(source, shape, strength = 0.6f).background(Jb.surface)) {
        if (picture != null) RowImage(picture, Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().drawBehind { drawBaked(spotShade) })
        // a thin light edge, as glass
        Box(Modifier.fillMaxSize().border(1.dp, Color.White.copy(alpha = 0.10f), shape))

        // where it stands, top right
        val here = item != null || f.wanted == Wanted.Here
        val (label, color) = when {
            here -> "On your server" to Color(0xFF8FD2B0)
            else -> wantedLabel(f.tmdbId, f.tv, f.wanted) ?: ("Request" to Jb.accent)
        }
        Row(Modifier.align(Alignment.TopEnd).padding(10.dp).clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.55f))
            .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(50)).padding(horizontal = 9.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(color))
            Spacer(Modifier.width(6.dp))
            Text(label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Color.White.copy(alpha = 0.92f), maxLines = 1)
        }

        // its place, then its name and year
        val big = height >= 120.dp
        Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = if (big) 10.dp else 8.dp),
            verticalAlignment = Alignment.Bottom) {
            Text(rank.toString(), maxLines = 1, softWrap = false,
                style = TextStyle(
                    brush = Brush.verticalGradient(listOf(Color(0xFFF6E2B8), Jb.accent, Jb.accent.copy(alpha = 0.35f))),
                    fontSize = if (big) 58.sp else 44.sp, fontWeight = FontWeight.Black, letterSpacing = (-3).sp,
                    lineHeight = if (big) 58.sp else 44.sp,
                ))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f).padding(bottom = if (big) 8.dp else 5.dp)) {
                Text(f.title, fontSize = if (big) 16.sp else 14.sp, fontWeight = FontWeight.Bold, color = Color.White,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, lineHeight = 19.sp)
                val meta = listOfNotNull(f.year, if (f.tv) "Series" else "Film",
                    item?.communityRating?.takeIf { it > 0 }?.let { "★ %.1f".format(java.util.Locale.ROOT, it) }).joinToString("  ·  ")
                Text(meta, fontSize = 12.sp, color = Color.White.copy(alpha = 0.7f), maxLines = 1, fontWeight = FontWeight.Medium)
            }
        }
    }
}
