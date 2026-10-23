// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.data.Filter
import app.sykino.client.data.Item
import app.sykino.client.data.Jellyfin
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.crossfade
import kotlin.math.abs
import kotlin.math.roundToInt

/** Picks something to watch from what the current filters show: posters whirl past on a reel and slow down onto the winner. */
@Composable
fun RandomPick(
    api: Jellyfin, types: String, filter: Filter, splitOff: Boolean, section: Section,
    onPick: (Item) -> Unit, onDismiss: () -> Unit,
) {
    BackHandler(onBack = onDismiss)
    val appear by rememberAppear()
    var pool by remember { mutableStateOf<List<Item>?>(null) }
    // the spin waits until Spin is pressed; the box below it is for this spin only (a Watched filter on the page still holds when it is unticked)
    var skipSeen by remember { mutableStateOf(true) }
    var started by remember { mutableStateOf(false) }
    LaunchedEffect(started) {
        if (!started) return@LaunchedEffect
        pool = null
        val f = when { skipSeen -> filter.copy(watched = Filter.Watched.Unwatched); filter.watched == Filter.Watched.Unwatched -> filter.copy(watched = Filter.Watched.Any); else -> filter }
        val got = api.library(types, 0, f, limit = if (splitOff) 2000 else 400, random = true).first
        pool = (if (splitOff) got.filter { it.isAnime == (section == Section.Anime) } else got).shuffled()
    }
    val gap = 14.dp
    BoxWithConstraints(Modifier.fillMaxSize()) {
    val cellW = minOf(150.dp, (maxWidth - 48.dp - gap * 2) / 2.7f)
    val spin = remember { Animatable(0f) }
    var landed by remember { mutableStateOf(false) }
    // the winner is not the last poster: a few more films follow it, so the reel looks like it slowed down on one of many
    val after = 5
    val reel = remember(pool) { pool?.let { p -> if (p.isEmpty()) p else List(36) { p[it % p.size] }.let { r -> r.take(r.size - after - 1) + p.first() + r.takeLast(after) } } }
    val winnerIndex = (reel?.size ?: 1) - 1 - after
    val pop by animateFloatAsState(if (landed) 1f else 0f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow), label = "pop")
    val reveal by animateFloatAsState(if (landed) 1f else 0f, tween(420), label = "reveal")
    LaunchedEffect(reel) {
        landed = false
        spin.snapTo(0f)
        if (reel == null || reel.size < 2) return@LaunchedEffect
        spin.animateTo(winnerIndex.toFloat(), tween(4200, easing = CubicBezierEasing(0.1f, 0.7f, 0.1f, 1f)))
        landed = true
    }
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = appear }.background(Color.Black.copy(alpha = 0.78f)).clickableQuiet(onDismiss),
        contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(20.dp).clickableQuiet {}) {
            Row(Modifier.width(cellW * 3 + gap * 2), verticalAlignment = Alignment.CenterVertically) {
                Text(if (!started) "🎲 Feeling lucky?" else if (landed) "🎉 Tonight's pick" else "Picking something…", fontSize = 19.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                JbButton(null, onDismiss, icon = JbIcons.close, round = true, iconSize = 18.dp, description = "Close", modifier = Modifier.size(40.dp))
            }
            if (!started) {
                val champagne = Color(0xFFE8C27E)
                // what to pick from: two quiet choices side by side, then Spin
                Column(Modifier.width(cellW * 3 + gap * 2).clip(RoundedCornerShape(18.dp)).background(Color.White.copy(alpha = 0.05f))
                    .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(18.dp)).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    PickChoice("Watched", listOf("Anything", "Not yet seen"), if (skipSeen) 1 else 0) { skipSeen = it == 1 }
                }
                Text("Spin", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Color(0xFF2A1F0C),
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(champagne)
                        .clickableQuiet { started = true }.padding(horizontal = 56.dp, vertical = 13.dp))
            } else when {
                pool == null -> LogoLoader(40.dp)
                pool!!.isEmpty() -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Nothing to pick from with these filters.", color = Jb.textDim)
                    JbButton("Back", { started = false })
                }
                else -> {
                    val density = LocalDensity.current
                    val step = with(density) { (cellW + gap).toPx() }
                    Box(Modifier.width(cellW * 3 + gap * 2).height(cellW * 1.5f + 28.dp).clip(RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) {
                        // the reel moves left; the poster nearest the middle is big, the rest shrink and dim
                        reel!!.forEachIndexed { i, item ->
                            val d = i - spin.value
                            if (abs(d) < 2.6f) {
                                val near = (1f - abs(d).coerceAtMost(1f))
                                val winner = landed && i == winnerIndex
                                Box(Modifier.width(cellW).height(cellW * 1.5f)
                                    .graphicsLayer {
                                        translationX = d * step
                                        val sc = 0.78f + 0.3f * near + (if (i == winnerIndex) 0.1f * pop else 0f)
                                        scaleX = sc; scaleY = sc
                                        alpha = 0.45f + 0.55f * near
                                    }
                                    .clip(RoundedCornerShape(10.dp)).background(Jb.surface)
                                    .then(if (winner) Modifier.border(2.dp, Jb.accent, RoundedCornerShape(10.dp)) else Modifier)) {
                                    item.imageTags["Primary"]?.let { tag ->
                                        api.image(item.id, "Primary", with(density) { (cellW * 1.2f).roundToPx() }, tag)?.let {
                                            AsyncImage(ImageRequest.Builder(LocalPlatformContext.current).data(it).build(), null,
                                                Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                        }
                                    } ?: Text(item.name, color = Jb.textFaint, fontSize = 12.sp, modifier = Modifier.align(Alignment.Center).padding(8.dp))
                                }
                            }
                        }
                        // a fixed frame in the middle while the reel runs; it gives way to the winner's own glow
                        Box(Modifier.width(cellW).height(cellW * 1.5f).graphicsLayer { alpha = 0.5f * (1f - pop); scaleX = 1.1f; scaleY = 1.1f }
                            .border(1.5.dp, Color.White, RoundedCornerShape(12.dp)))
                    }
                    val win = reel!![winnerIndex]
                    Column(Modifier.graphicsLayer { alpha = reveal; translationY = (1f - reveal) * 14.dp.toPx() }, horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(win.name, fontSize = 20.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 1)
                        Text(win.subtitle, color = Jb.textDim, fontSize = 13.sp)
                        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            JbButton("Open", { onPick(win) }, primary = true, enabled = landed)
                            JbButton("Spin again", { started = false }, enabled = landed)
                        }
                    }
                }
            }
        }
    }
    }
}

/** A small caption and a pill of options with the chosen one lit. */
@Composable
private fun PickChoice(label: String, options: List<String>, at: Int, onPick: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label.uppercase(), fontSize = 11.sp, letterSpacing = 1.4.sp, fontWeight = FontWeight.SemiBold, color = Jb.textFaint)
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.28f)).padding(3.dp)) {
            options.forEachIndexed { i, o ->
                val on = i == at
                val bg by androidx.compose.animation.animateColorAsState(if (on) Color(0xFFE8C27E) else Color.Transparent, tween(220), label = "pick")
                val ink by androidx.compose.animation.animateColorAsState(if (on) Color(0xFF2A1F0C) else Jb.textDim, tween(220), label = "pickInk")
                Text(o, fontSize = 14.sp, color = ink, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f).clip(RoundedCornerShape(50)).background(bg).clickableQuiet { onPick(i) }.padding(vertical = 9.dp))
            }
        }
    }
}
