// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import app.sykino.client.ui.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Whether the mouse has rested on something long enough to name it. */
@Stable
class HintState {
    var shown by mutableStateOf(false)
}

@Composable
fun rememberHint() = remember { HintState() }

/** Shows the hint once the mouse rests here for [afterMs] (a second); moving off, clicking or scrolling hides it. Mouse only. */
fun Modifier.hint(h: HintState, afterMs: Long = 1000): Modifier = pointerInput(h, afterMs) {
    coroutineScope {
        var wait: Job? = null
        awaitPointerEventScope {
            while (true) {
                val e = awaitPointerEvent(PointerEventPass.Initial)
                if (e.changes.firstOrNull()?.type != PointerType.Mouse) continue
                when (e.type) {
                    PointerEventType.Enter, PointerEventType.Move -> if (!h.shown) {
                        wait?.cancel()
                        wait = launch { delay(afterMs); h.shown = true }
                    }
                    PointerEventType.Exit, PointerEventType.Press, PointerEventType.Scroll -> {
                        wait?.cancel(); h.shown = false
                    }
                }
            }
        }
    }
}

/** The little label itself; put it inside the element that carries [hint]. */
@Composable
fun HintBubble(h: HintState, text: String?) {
    if (!h.shown || text.isNullOrEmpty()) return
    val gap = with(LocalDensity.current) { 8.dp.roundToPx() }
    Popup(popupPositionProvider = remember(gap) { BelowOrAbove(gap) }, properties = PopupProperties(focusable = false)) {
        val appear = remember { Animatable(0f) }
        LaunchedEffect(Unit) { appear.animateTo(1f, tween(160)) }
        Text(
            text, fontSize = 13.sp, color = Jb.text, maxLines = 6,
            // (a whole sentence wraps instead of running across the window)
            modifier = Modifier.widthIn(max = 320.dp).graphicsLayer { alpha = appear.value; translationY = (1 - appear.value) * -4.dp.toPx() }
                .shadow(10.dp, RoundedCornerShape(8.dp))
                .background(Color(0xF21C1C21), RoundedCornerShape(8.dp))
                .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(8.dp))
                .padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

/** Centred under the element, or over it when there's no room below; never off the window's edge. */
private class BelowOrAbove(private val gap: Int) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val x = (anchorBounds.center.x - popupContentSize.width / 2)
            .coerceIn(gap, (windowSize.width - popupContentSize.width - gap).coerceAtLeast(gap))
        val below = anchorBounds.bottom + gap
        val y = if (below + popupContentSize.height <= windowSize.height) below else anchorBounds.top - gap - popupContentSize.height
        return IntOffset(x, y)
    }
}
