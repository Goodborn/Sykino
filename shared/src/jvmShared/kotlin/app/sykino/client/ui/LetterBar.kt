// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The A–Z strip's marks, top to bottom: '#' for names starting with a number or a sign. */
val LETTERS: List<Char> = listOf('#') + ('A'..'Z')

/**
 * The letter a name is filed under in the A–Z list, as the server sorts it: without a leading "The", "A" or "An", and
 * a letter with marks (É, Ö) under its plain one; '#' for numbers, signs and other alphabets.
 */
fun fileLetter(name: String): Char {
    var s = name.trim().lowercase()
    for (w in listOf("the ", "a ", "an ")) if (s.startsWith(w)) { s = s.removePrefix(w); break }
    val c = s.firstOrNull { it.isLetterOrDigit() } ?: return '#'
    val plain = java.text.Normalizer.normalize(c.toString(), java.text.Normalizer.Form.NFD).first().uppercaseChar()
    return if (plain in 'A'..'Z') plain else '#'
}

/**
 * A thin A–Z strip down the side of a long list. Tap a letter, or slide along it (a finger, or the mouse held down),
 * and the list jumps there; while sliding, the letter shows big beside the finger. [current]: the letter at the top
 * of the list now, picked out in the brand colour.
 */
@Composable
fun LetterBar(current: Char?, onPick: (Char) -> Unit, modifier: Modifier = Modifier, width: androidx.compose.ui.unit.Dp = 24.dp) {
    val pick by rememberUpdatedState(onPick)
    // the letter under the finger (or the held mouse button) and where it is; the one the mouse is only over
    var held by remember { mutableStateOf<Char?>(null) }
    var heldY by remember { mutableFloatStateOf(0f) }
    var over by remember { mutableStateOf<Char?>(null) }
    BoxWithConstraints(modifier.fillMaxHeight().width(width)) {
        // every letter gets the same share of the height, never taller than a comfortable line
        val cell = (maxHeight / LETTERS.size).coerceIn(9.dp, 22.dp)
        val font = (cell.value * 0.62f).coerceIn(8f, 12f).sp
        val density = LocalDensity.current
        val cellPx = with(density) { cell.toPx() }
        val columnPx = cellPx * LETTERS.size
        val topPx = (with(density) { maxHeight.toPx() } - columnPx) / 2
        fun at(y: Float) = LETTERS[((y - topPx) / cellPx).toInt().coerceIn(0, LETTERS.size - 1)]
        Column(
            Modifier.align(Alignment.Center).width(width).height(cell * LETTERS.size)
                .background(Color.Black.copy(alpha = if (held != null) 0.42f else 0.22f), RoundedCornerShape(50))
                .semantics { contentDescription = "Jump to a letter" },
        ) {
            for (l in LETTERS) {
                val lit = l == held || (held == null && l == over)
                Text(l.toString(), fontSize = font, textAlign = TextAlign.Center, maxLines = 1,
                    fontWeight = if (l == current || lit) FontWeight.Bold else FontWeight.Medium,
                    color = when { lit -> Jb.text; l == current -> Jb.accent; else -> Jb.textDim },
                    modifier = Modifier.fillMaxWidth().height(cell).wrapContentHeight(Alignment.CenterVertically))
            }
        }
        // the touch area: the whole strip's height, so a slide past either end still lands on # or Z
        Box(Modifier.fillMaxHeight().fillMaxWidth().pointerInput(cellPx, topPx) {
            awaitPointerEventScope {
                while (true) {
                    val e = awaitPointerEvent()
                    val ch = e.changes.firstOrNull() ?: continue
                    when (e.type) {
                        PointerEventType.Press, PointerEventType.Move -> {
                            val l = at(ch.position.y)
                            if (ch.pressed) {
                                heldY = ch.position.y.coerceIn(topPx, topPx + columnPx)
                                if (held != l) { held = l; pick(l) }
                                ch.consume()
                            } else over = l
                        }
                        PointerEventType.Release -> { held = null; ch.consume() }
                        PointerEventType.Exit -> { over = null; if (!ch.pressed) held = null }
                        else -> {}
                    }
                }
            }
        })
        // the letter big beside the finger while sliding
        held?.let { l ->
            val bubble = 54.dp
            val bubblePx = with(density) { bubble.toPx() }
            val gapPx = with(density) { 14.dp.toPx() }
            Box(Modifier.size(bubble).offset { IntOffset((-bubblePx - gapPx).toInt(), (heldY - bubblePx / 2).toInt()) }
                .graphicsLayer { shadowElevation = 12f; shape = CircleShape; clip = true }
                .background(Jb.surfaceHi).border(1.5.dp, Jb.accent, CircleShape),
                contentAlignment = Alignment.Center) {
                Text(l.toString(), fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Jb.accent)
            }
        }
    }
}
