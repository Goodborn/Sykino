// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Pull down at the very top to load the page again: Continue watching, films just added, pictures
 * that never arrived while the connection was down. A finger dragging past the top does it (only a
 * finger: a mouse wheel reaching the top must never reload by accident); on a PC, F5 or Ctrl+R.
 * The logo slides down with the finger and pulses while it loads.
 */
@Composable
fun PullToRefresh(
    onRefresh: suspend () -> Unit,
    modifier: Modifier = Modifier,
    indicatorTop: Dp = 0.dp,
    content: @Composable BoxScope.() -> Unit,
) {
    val scope = rememberCoroutineScope()
    val refresh by rememberUpdatedState(onRefresh)
    val threshold = with(LocalDensity.current) { 84.dp.toPx() }
    var pull by remember { mutableFloatStateOf(0f) }
    var refreshing by remember { mutableStateOf(false) }
    // a finger is on the screen (touch only: wheels and mice never pull)
    var touching by remember { mutableStateOf(false) }

    fun start() {
        if (refreshing) return
        refreshing = true
        scope.launch {
            animate(pull, threshold, animationSpec = tween(180)) { v, _ -> pull = v }
            try { refresh() } finally {
                refreshing = false
                animate(pull, 0f, animationSpec = tween(320)) { v, _ -> pull = v }
            }
        }
    }
    fun release() {
        if (refreshing) return
        if (pull >= threshold) start()
        else if (pull > 0f) scope.launch { animate(pull, 0f, animationSpec = tween(220)) { v, _ -> pull = v } }
    }

    val connection = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                // pushing back up while the logo is out: take the logo back in before the list moves
                if (!refreshing && touching && available.y < 0f && pull > 0f) {
                    val used = maxOf(available.y, -pull)
                    pull += used
                    return Offset(0f, used)
                }
                return Offset.Zero
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                // the list is at its top and the finger keeps going down: half the distance, up to a limit
                if (!refreshing && touching && available.y > 0f) {
                    pull = (pull + available.y * 0.5f).coerceAtMost(threshold * 1.6f)
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }
        }
    }

    Box(
        modifier
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent(PointerEventPass.Initial)
                        val down = e.changes.any { it.type == PointerType.Touch && it.pressed }
                        if (touching && !down) { touching = false; release() }
                        else if (down) touching = true
                    }
                }
            }
            .nestedScroll(connection)
            .onPreviewKeyEvent { k ->
                if (k.type == KeyEventType.KeyDown && (k.key == Key.F5 || (k.isCtrlPressed && k.key == Key.R))) { start(); true } else false
            },
    ) {
        content()
        if (pull > 0f || refreshing) {
            val progress = (pull / threshold).coerceIn(0f, 1f)
            Box(
                Modifier.align(Alignment.TopCenter).padding(top = indicatorTop)
                    .offset { IntOffset(0, (pull - threshold * 0.6f).roundToInt()) }
                    .graphicsLayer { alpha = progress; scaleX = 0.6f + 0.4f * progress; scaleY = scaleX; rotationZ = if (refreshing) 0f else 360f * progress }
                    .size(48.dp),
                contentAlignment = Alignment.Center,
            ) {
                // just the logo, no disc behind it: still while pulling (it turns with the finger), pulsing once it loads
                if (refreshing) LogoLoader(40.dp) else LogoMark(40.dp)
            }
        }
    }
}
