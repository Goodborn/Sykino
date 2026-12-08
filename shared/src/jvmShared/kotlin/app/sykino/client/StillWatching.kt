// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.sys.fmt
import app.sykino.sys.nowMs
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import app.sykino.client.ui.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.ui.Jb
import kotlinx.coroutines.delay

/**
 * "Still watching?": once [ASK_AFTER] episodes in a row have played on by themselves with nobody pressing
 * anything, the next one asks. No answer in a minute and it pauses with the picture dimmed; any button carries
 * on. Films never ask, and there's no switch to turn it off.
 */
class StillWatching {
    private var inARow by mutableIntStateOf(0)
    var asking by mutableStateOf(false); private set
    var dimmed by mutableStateOf(false); private set
    /** Asking or dimmed: the next press only answers it. */
    val active get() = asking || dimmed

    /** An episode ended and the next one starts by itself. */
    fun playedOn() { if (++inARow >= ASK_AFTER) asking = true }

    /** Someone pressed something: the count starts again. True when it answered the question (the press does nothing else). */
    fun pressed(): Boolean {
        val was = active
        inARow = 0
        asking = false
        dimmed = false
        return was
    }

    internal fun timedOut() { asking = false; dimmed = true }

    companion object {
        const val ASK_AFTER = 3
        const val WAIT_MS = 60_000L
    }
}

/**
 * The question over the film while [still] asks (a card with its minute counting down), the picture dimmed once
 * it paused. A click or tap anywhere carries on ([onCarryOn]); [onPause] runs when the minute is up.
 */
@Composable
fun StillWatchingCard(still: StillWatching, onPause: () -> Unit, onCarryOn: () -> Unit, modifier: Modifier = Modifier) {
    var left by remember { mutableIntStateOf(0) }
    LaunchedEffect(still.asking) {
        if (!still.asking) return@LaunchedEffect
        val until = nowMs() + StillWatching.WAIT_MS
        while (still.asking) {
            left = ((until - nowMs() + 999) / 1000).toInt().coerceAtLeast(0)
            if (left == 0) { still.timedOut(); onPause(); break }
            delay(250)
        }
    }
    val veil by androidx.compose.animation.core.animateFloatAsState(if (still.dimmed) 0.72f else if (still.asking) 0.25f else 0f, tween(700), label = "veil")
    Box(modifier.fillMaxSize()) {
        if (still.active) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = veil))
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onCarryOn))
        AnimatedVisibility(still.active, Modifier.align(Alignment.Center), enter = fadeIn(tween(500)), exit = fadeOut(tween(300))) {
            Column(
                Modifier.clip(RoundedCornerShape(22.dp)).background(playerGlass).border(1.dp, playerEdge, RoundedCornerShape(22.dp))
                    .padding(horizontal = 26.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text("Still watching?", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Text(if (still.dimmed) "Paused. Press any button to carry on."
                    else "Press any button to carry on. Pausing in ${left / 60}:${"%02d".fmt(left % 60)}",
                    fontSize = 14.sp, color = Jb.textDim, textAlign = TextAlign.Center)
            }
        }
    }
}
