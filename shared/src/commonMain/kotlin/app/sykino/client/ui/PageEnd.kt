// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The foot of a long page (Home, Movies, Series): Sykino's mark and name, and right under it a round button back to the
 * top, only when the page has been scrolled down (on a page that fits the screen, a series list or Franchises on a PC,
 * there's no top to go back to).
 */
@Composable
fun PageEnd(scrolled: Boolean = true, onTop: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 56.dp, bottom = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SignalLogo(34.dp)
            Spacer(Modifier.width(10.dp))
            Wordmark(24.sp)
        }
        Spacer(Modifier.height(6.dp))
        Text("Your films, beautifully.", fontSize = 13.sp, color = Jb.textFaint)
        if (!scrolled) return@Column
        Spacer(Modifier.height(18.dp))
        val source = remember { MutableInteractionSource() }
        val lit = source.collectIsHighlightedAsState().value || source.collectIsHoveredAsState().value
        Box(Modifier.size(44.dp).graphicsLayer { val k = if (lit) 1.08f else 1f; scaleX = k; scaleY = k }.clip(CircleShape)
            .background(if (lit) Jb.accent else Color.White.copy(alpha = 0.08f))
            .border(1.dp, if (lit) Jb.accent else Color.White.copy(alpha = 0.2f), CircleShape)
            .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onTop)
            .semantics { contentDescription = "Back to the top" }, contentAlignment = Alignment.Center) {
            Image(JbIcons.chevron, null, Modifier.size(20.dp).graphicsLayer { rotationZ = -90f },
                colorFilter = ColorFilter.tint(if (lit) Color.Black else Jb.text))
        }
    }
}

/**
 * [PageEnd] at the foot of a list: on a short page (a few series) it sits at the bottom of the screen rather than just
 * under the last posters. [top] is where this item starts in the list (null while it's not shown), [bottom] where the
 * list's visible part ends, both in px.
 */
@Composable
fun PageEndFill(top: () -> Int?, bottom: () -> Int, scrolled: Boolean = true, onTop: () -> Unit) {
    // read while measuring, never while building: scrolling moves [top] every frame, and read here it rebuilt the foot
    // on each of those frames; now a move only measures it again (and its height only changes on a short page)
    Box(Modifier.fillMaxWidth().layout { m, c ->
        val room = top()?.let { t -> (bottom() - t).coerceAtLeast(0) } ?: 0
        val min = maxOf(c.minHeight, if (c.hasBoundedHeight) minOf(room, c.maxHeight) else room)
        val p = m.measure(c.copy(minHeight = min))
        layout(p.width, p.height) { p.place(0, 0) }
    }, contentAlignment = Alignment.BottomCenter) {
        PageEnd(scrolled, onTop)
    }
}
