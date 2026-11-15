// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import app.sykino.client.ui.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.data.Discovery
import app.sykino.client.data.ServerInfo
import kotlinx.coroutines.delay

private val found = Color(0xFF3DDC84)

/** How a server is reached or run: Docker and Tailscale are named; anything else has no label (a LAN address can't say what it runs on). */
internal class ServerKind(val label: String, val hint: String, val color: Color, val icon: ImageVector)

internal fun serverKind(address: String, id: String = ""): ServerKind {
    val host = runCatching { java.net.URI(address).host }.getOrNull().orEmpty()
    if (host == "localhost" || host.startsWith("127.")) return ServerKind("", "", Jb.gold, JbIcons.devices)
    return when (Discovery.whereIs(address)) {
        "Docker" -> ServerKind("Docker", "Runs in a Docker container", Color(0xFF4DA3FF), JbIcons.box)
        "Virtual machine" -> ServerKind("", "", Color(0xFFB48CFF), JbIcons.devices)
        "Tailscale" -> ServerKind("Tailscale", "Reached through Tailscale, from anywhere", Color(0xFF9FA8FF), JbIcons.shield)
        "Internet" -> ServerKind("", "", Color(0xFF5ED6E8), JbIcons.server)
        // a home address can't say what runs behind it: the server's admin Sykino saved that in the server
        else -> if (app.sykino.client.data.ServerBrands.get(id) == "docker") ServerKind("Docker", "Runs in a Docker container", Color(0xFF4DA3FF), JbIcons.box)
            else ServerKind("", "", Jb.gold, JbIcons.server)
    }
}

/** What to call a server: its own Jellyfin name, or how it's reached when it has none ("Docker Home Server 2"). */
internal fun serverName(s: ServerInfo, all: List<ServerInfo>): String = jellyfinName(s) ?: serverTitle(s, all)

/** A small coloured tag: "Docker" or "Tailscale"; nothing for a server that is neither. */
@Composable
internal fun KindPill(kind: ServerKind, modifier: Modifier = Modifier) {
    if (kind.label.isEmpty()) return
    Text(
        kind.label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = kind.color, maxLines = 1,
        modifier = modifier.clip(RoundedCornerShape(50)).background(kind.color.copy(alpha = 0.14f)).padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

/** What each kind in view means, for people who've never heard of Docker. */
@Composable
internal fun KindLegend(addresses: List<String>, modifier: Modifier = Modifier) {
    val kinds = addresses.map(::serverKind).filter { it.label.isNotEmpty() }.distinctBy { it.label }
    if (kinds.isEmpty()) return
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        kinds.forEach { k ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                KindPill(k)
                Text(k.hint, fontSize = 12.sp, color = Jb.textFaint, modifier = Modifier.padding(start = 8.dp))
            }
        }
    }
}

/** Rises and fades in, a little later for each [index]; at once with Beautify off. */
@Composable
internal fun Entrance(index: Int, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val perf = LocalPerformance.current
    var shown by remember { mutableStateOf(perf) }
    LaunchedEffect(Unit) { if (!shown) { delay(index.coerceAtMost(9) * 70L); shown = true } }
    val t by animateFloatAsState(if (shown) 1f else 0f, motion(tween(480, easing = FastOutSlowInEasing)), label = "entrance")
    Box(modifier.fillMaxWidth().graphicsLayer { alpha = t; translationY = (1f - t) * 26.dp.toPx() }) { content() }
}

/** A quiet heading above a group of servers, with something small on its right. */
@Composable
internal fun SectionLabel(text: String, modifier: Modifier = Modifier, trailing: String? = null) {
    Row(modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(Words.tr(text).uppercase(), fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp, color = Jb.textDim, modifier = Modifier.weight(1f))
        trailing?.let { Text(it, fontSize = 12.sp, color = Jb.textFaint) }
    }
}

/**
 * A radar: a sweep turns round and rings spread out from the middle while it [searching]; once it stops the
 * middle turns green and the rest settles away.
 */
@Composable
internal fun Radar(searching: Boolean, size: Dp = 48.dp, modifier: Modifier = Modifier) {
    val wave by endless(0f, 1f, infiniteRepeatable(tween(2200, easing = LinearEasing)), still = 0.5f, label = "radar-rings")
    val turn by endless(0f, 360f, infiniteRepeatable(tween(2600, easing = LinearEasing)), still = 0f, label = "radar-sweep")
    val on by animateFloatAsState(if (searching) 1f else 0f, motion(tween(600)), label = "radar-on")
    Canvas(modifier.size(size)) {
        val max = this.size.minDimension / 2
        drawCircle(Jb.accent.copy(alpha = 0.08f), max)
        drawCircle(Jb.accent.copy(alpha = 0.28f), max - 0.5.dp.toPx(), style = Stroke(1.dp.toPx()))
        drawCircle(Jb.accent.copy(alpha = 0.14f), max * 0.55f, style = Stroke(1.dp.toPx()))
        if (on > 0.01f) {
            rotate(turn, center) {
                drawCircle(Brush.sweepGradient(0f to Color.Transparent, 0.7f to Color.Transparent, 1f to Jb.accent.copy(alpha = 0.55f * on), center = center), max)
            }
            for (i in 0 until 2) {
                val k = (wave + i / 2f) % 1f
                drawCircle(Jb.accent.copy(alpha = 0.55f * (1f - k) * on), max * (0.2f + 0.8f * k), style = Stroke(1.4.dp.toPx()))
            }
        }
        drawCircle(lerp(found, Jb.gold, on), (4f + 2f * (1f - on)).dp.toPx(), Offset(center.x, center.y))
    }
}

private data class SearchLook(val kind: Int, val count: Int)

/**
 * The line above the servers: the radar and, in plain words, what's going on (looking, found some, found none)
 * and what to do next. Search again sits on its right once the search is over.
 */
@Composable
internal fun SearchStatus(searching: Boolean, count: Int, onAgain: () -> Unit, modifier: Modifier = Modifier) {
    val look = SearchLook(if (searching) 0 else if (count > 0) 1 else 2, count)
    val perf = LocalPerformance.current
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier.fillMaxWidth().clip(shape).background(Jb.accent.copy(alpha = 0.06f)).border(1.dp, Jb.line, shape).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Radar(searching)
        Spacer(Modifier.width(14.dp))
        AnimatedContent(look, Modifier.weight(1f), label = "search-words",
            contentAlignment = Alignment.CenterStart,
            transitionSpec = {
                val k = if (perf) 0 else 1
                (fadeIn(tween(320 * k, 120 * k)) + slideInVertically(tween(320 * k, 120 * k)) { it / 3 }) togetherWith
                    (fadeOut(tween(160 * k)) + slideOutVertically(tween(160 * k)) { -it / 3 })
            }) { l ->
            Column {
                Text(
                    when (l.kind) {
                        0 -> if (l.count > 0) "Looking again…" else "Looking for servers…"
                        1 -> if (l.count == 1) "Found 1 server" else "Found ${l.count} servers"
                        else -> "No server found yet"
                    },
                    fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                )
                Text(
                    when (l.kind) {
                        0 -> "Checking your Wi-Fi or network. A few seconds."
                        1 -> if (noTouch()) "Pick one to connect." else "Tap one to connect."
                        else -> "Is Jellyfin switched on, and are you on the same Wi-Fi?"
                    },
                    fontSize = 13.sp, color = Jb.textDim, lineHeight = 17.sp, modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        AnimatedVisibility(!searching, enter = fadeIn(motion(tween(300))), exit = fadeOut(motion(tween(150)))) {
            Row(
                Modifier.padding(start = 10.dp).clip(RoundedCornerShape(50)).border(1.dp, Jb.accent.copy(alpha = 0.45f), RoundedCornerShape(50))
                    .clickable(onClick = onAgain).padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Image(JbIcons.refresh, null, Modifier.size(14.dp), colorFilter = ColorFilter.tint(Jb.accent))
                Text("Search again", fontSize = 13.sp, color = Jb.accent, fontWeight = FontWeight.SemiBold, maxLines = 1,
                    overflow = TextOverflow.Clip, modifier = Modifier.padding(start = 6.dp))
            }
        }
    }
}

/** A round pin button: outline to pin, filled (and lit) when it's pinned. [onClick] null = just shows it's pinned. */
@Composable
internal fun PinButton(pinned: Boolean, onClick: (() -> Unit)?, modifier: Modifier = Modifier) {
    val round = androidx.compose.foundation.shape.CircleShape
    Box(
        modifier.size(38.dp).clip(round).background(if (pinned) Jb.accent.copy(alpha = 0.16f) else Color.Transparent)
            .border(1.dp, Jb.accent.copy(alpha = if (pinned) 0.2f else 0.45f), round)
            .let { if (onClick != null) it.clickable(onClick = onClick) else it },
        contentAlignment = Alignment.Center,
    ) {
        Image(if (pinned) JbIcons.pinFilled else JbIcons.pin, if (pinned) "Unpin" else "Pin", Modifier.size(18.dp), colorFilter = ColorFilter.tint(Jb.accent))
    }
}
