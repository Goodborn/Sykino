// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.data.ServerInfo
import kotlinx.coroutines.delay

/** Where the first start's search has got to. */
private enum class Find { Looking, Found, Connecting }

/**
 * The very first start, over the server list: the logo looks for the Jellyfin server (soft rings spread out from
 * its lens), the server it finds rises in as a card, and it connects to it. With several servers, none, or a press
 * of any key it steps aside for the plain list ([onDone]), which is also what every later start shows.
 * [onConnect] connects to the one server found; [connecting] is true while that runs.
 */
@Composable
internal fun FirstFind(servers: List<ServerInfo>, connecting: Boolean, onConnect: (ServerInfo) -> Unit, onDone: () -> Unit) {
    var step by remember { mutableStateOf(Find.Looking) }
    val found = servers.singleOrNull()
    BackHandler(onBack = onDone)
    LaunchedEffect(servers.size) {
        // the search is calm to watch for a moment, even when the server answers at once
        delay(2400)
        when {
            servers.size > 1 -> { delay(900); onDone() }   // several: the list lets them pick
            servers.size == 1 && step == Find.Looking -> { step = Find.Found; delay(1700); step = Find.Connecting; onConnect(servers[0]) }
        }
    }
    // nothing turned up after a while: the list, with typing an address and the help
    LaunchedEffect(Unit) { delay(20_000); if (step == Find.Looking) onDone() }
    // connected: the app moves on by itself; a server that couldn't be reached or isn't set up yet: the list says why
    var asked by remember { mutableStateOf(false) }
    LaunchedEffect(connecting) { if (connecting) asked = true else if (asked) onDone() }

    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Box(
        Modifier.fillMaxSize().jbPage().focusRequester(focus).focusable()
            .onKeyEvent { if (it.type == KeyEventType.KeyUp) { onDone(); true } else false }
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onDone),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(260.dp), contentAlignment = Alignment.Center) {
                Rings(searching = step == Find.Looking)
                // the found server's glow behind the lens once it's there
                val glow by animateFloatAsState(if (step == Find.Looking) 0f else 1f, tween(900), label = "glow")
                Box(Modifier.size(150.dp).clip(CircleShape).background(Brush.radialGradient(listOf(Jb.gold.copy(alpha = 0.22f * glow), Color.Transparent))))
                LogoLoader(104.dp)
            }
            AnimatedContent(step, label = "words",
                transitionSpec = { fadeIn(tween(500, delayMillis = 150)) togetherWith fadeOut(tween(250)) }) { s ->
                Text(
                    when (s) {
                        Find.Looking -> "Looking for your Jellyfin server…"
                        Find.Found -> "Found it"
                        Find.Connecting -> "Connecting…"
                    },
                    fontSize = 22.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            Text(if (step == Find.Looking) "On this Wi-Fi or network, for a moment" else " ", fontSize = 14.sp, color = Jb.textDim,
                modifier = Modifier.padding(top = 6.dp))
            Box(Modifier.height(120.dp).padding(top = 22.dp), contentAlignment = Alignment.TopCenter) {
                RiseIn(step != Find.Looking && found != null) { found?.let { FoundCard(it, connecting = step == Find.Connecting) } }
            }
        }
    }
}

/** Rises softly into place as it appears. */
@Composable
private fun RiseIn(visible: Boolean, content: @Composable () -> Unit) = AnimatedVisibility(visible,
    enter = fadeIn(tween(600)) + slideInVertically(tween(700, easing = CubicBezierEasing(0.2f, 0.8f, 0.3f, 1f))) { it / 2 } +
        scaleIn(tween(700), initialScale = 0.94f)) { content() }

/** The server found: its name and where it is, a green light that it's answering. */
@Composable
private fun FoundCard(s: ServerInfo, connecting: Boolean) {
    val shape = RoundedCornerShape(18.dp)
    Row(
        Modifier.widthIn(min = 300.dp, max = 420.dp).clip(shape).background(Jb.surface.copy(alpha = 0.9f))
            .border(1.dp, Jb.accent.copy(alpha = 0.55f), shape).padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(Color(0xFF3DDC84)))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(serverName(s, listOf(s)), fontSize = 19.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 3.dp)) {
                Text(shortAddress(s.address), fontSize = 14.sp, color = Jb.textDim, maxLines = 1)
                KindPill(serverKind(s.address, s.id), Modifier.padding(start = 8.dp))
            }
        }
        if (connecting) { Spacer(Modifier.width(12.dp)); Spinner(18.dp) }
    }
}

/** Three soft champagne rings spreading out from the lens while it searches; they settle and fade once it's found. */
@Composable
private fun Rings(searching: Boolean) {
    val wave by endless(0f, 1f, infiniteRepeatable(tween(2600, easing = LinearEasing), RepeatMode.Restart), label = "rings")
    val on by animateFloatAsState(if (searching) 1f else 0f, tween(900), label = "on")
    Canvas(Modifier.fillMaxSize()) {
        if (on <= 0.01f) return@Canvas
        val max = size.minDimension / 2
        for (i in 0 until 3) {
            val k = (wave + i / 3f) % 1f
            val r = max * (0.28f + 0.72f * k)
            drawCircle(Jb.accent.copy(alpha = 0.6f * (1f - k) * on), r, style = Stroke(1.6f.dp.toPx()))
        }
    }
}
