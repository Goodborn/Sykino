// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.foundation.background
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.TextLayoutResult
import kotlin.math.ceil
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.data.SyncPlay
import kotlinx.coroutines.delay

// settles softly at the end (in), and drifts off without a jolt (out)
private val settle = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)
private val drift = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)

/** How long a message stays up: what the sender asked for, within reason. */
private fun SyncPlay.Message.showMs() = timeoutMs.takeIf { it > 0 }?.coerceIn(4000, 60_000) ?: 8000

/**
 * A message from an admin, over everything (the player too): a small strip that glides down at
 * the top of the screen in the dialogs' look, so the film stays in view; a thin line counts down
 * the time it stays, then it drifts up and fades away. It is only as wide as the message.
 */
@Composable
fun MessagePopup(message: SyncPlay.Message?, onDone: () -> Unit) {
    // the last one stays readable while it fades out
    var shown by remember { mutableStateOf<SyncPlay.Message?>(null) }
    if (message != null && message != shown) shown = message
    val left = remember { Animatable(1f) }
    LaunchedEffect(message) {
        val m = message ?: return@LaunchedEffect
        left.snapTo(1f)
        // the countdown starts once the card has arrived
        delay(350)
        left.animateTo(0f, tween((m.showMs() - 350).toInt(), easing = LinearEasing))
        onDone()
    }
    Box(Modifier.fillMaxSize().safeDrawingPadding().padding(top = 22.dp, start = 24.dp, end = 24.dp), contentAlignment = Alignment.TopCenter) {
        AnimatedVisibility(message != null,
            enter = fadeIn(tween(500, easing = drift)) +
                slideInVertically(tween(750, easing = settle)) { -it / 2 } +
                scaleIn(tween(750, easing = settle), initialScale = 0.94f, transformOrigin = TransformOrigin(0.5f, 0f)),
            exit = fadeOut(tween(900, easing = drift)) +
                slideOutVertically(tween(900, easing = drift)) { -it / 3 } +
                scaleOut(tween(900, easing = drift), targetScale = 0.97f, transformOrigin = TransformOrigin(0.5f, 0f)),
        ) {
            val m = shown ?: return@AnimatedVisibility
            val shape = RoundedCornerShape(16.dp)
            val laid = remember { arrayOfNulls<TextLayoutResult>(1) }
            Row(
                Modifier.widthIn(max = 420.dp)
                    .shadow(18.dp, shape).clip(shape).background(sheetFill.copy(alpha = 0.94f)).border(1.dp, hairline2, shape)
                    // the countdown: a line along the bottom edge, shrinking towards the middle
                    // (drawn, not laid out, so it never makes the card wider)
                    .drawWithContent {
                        drawContent()
                        val h = 1.5.dp.toPx()
                        val w = size.width * left.value
                        drawRect(railGradient, Offset((size.width - w) / 2, size.height - h), Size(w, h))
                    }
                    .padding(start = 8.dp, end = 14.dp, top = 8.dp, bottom = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(26.dp).clip(RoundedCornerShape(8.dp)).background(railGradient), contentAlignment = Alignment.Center) {
                    Image(JbIcons.message, null, Modifier.size(14.dp), colorFilter = ColorFilter.tint(railBg))
                }
                // just the icon and the words (the sender's header, "Sykino", isn't shown)
                Text(m.text, color = Jb.text, fontSize = 14.5.sp, lineHeight = 19.sp, fontWeight = FontWeight.Medium, maxLines = 3,
                    overflow = TextOverflow.Ellipsis, onTextLayout = { laid[0] = it },
                    modifier = Modifier.padding(start = 11.dp).hugLines(laid))
            }
        }
    }
}

/**
 * Wrapped text keeps the whole width it was offered, which leaves a gap after the lines;
 * this makes it only as wide as its longest line, so the strip hugs the words.
 */
private fun Modifier.hugLines(laid: Array<TextLayoutResult?>) = layout { measurable, constraints ->
    val p = measurable.measure(constraints)
    val text = laid[0]
    val w = if (text != null && text.lineCount > 1) ceil((0 until text.lineCount).maxOf { text.getLineRight(it) }).toInt().coerceAtMost(p.width) else p.width
    layout(w, p.height) { p.place(0, 0) }
}
