// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.wrapContentWidth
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.data.Filter
import app.sykino.client.keepsFocus
import app.sykino.client.swallowsTaps
import app.sykino.client.data.Item
import app.sykino.client.data.Jellyfin
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.crossfade
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * What kind of evening it is, picked above Spin (quietly: Anything is lit, the rest are small pills): the reel then
 * spins only through films that fit.
 */
private enum class Mood(val label: String) {
    Anything("Anything"), Short("Under 100 min"), Top("Top rated"), MyList("My list"), Animation("Animation");

    /** Whether [i] fits; the server's filters do the rest (My list). */
    fun fits(i: Item): Boolean = when (this) {
        // a film that ends in time; a show is left out (its length is an episode's)
        Short -> i.type == "Movie" && i.runTimeTicks in 1..100L * 60 * 10_000_000
        Top -> (i.communityRating ?: 0.0) >= 7.5 || (i.criticRating ?: 0) >= 85
        // the genre's name follows the server's language ("Animation", "Animación", "Zeichentrick", "Анимация"…)
        Animation -> i.genres.any { g -> g.lowercase().let { it.startsWith("anima") || it.startsWith("анима") || it == "anime" || it == "zeichentrick" || it == "animatie" } }
        else -> true
    }
}

/** Picks something to watch from what the current filters show: posters whirl past on a reel and slow down onto the winner. */
@Composable
fun RandomPick(
    api: Jellyfin, types: String, filter: Filter, splitOff: Boolean, section: Section,
    onPick: (Item) -> Unit, onDismiss: () -> Unit,
) {
    BackHandler(onBack = onDismiss)
    val appear by rememberAppear()
    var pool by remember { mutableStateOf<List<Item>?>(null) }
    // the box is for this spin only (a Watched filter on the page still holds when it is unticked)
    var skipSeen by remember { mutableStateOf(true) }
    var mood by remember { mutableStateOf(Mood.Anything) }
    var started by remember { mutableStateOf(false) }
    // the films are fetched as soon as the window opens, so posters already stand on the reel before Spin is pressed
    LaunchedEffect(skipSeen, mood) {
        pool = null
        val seen = when { skipSeen -> filter.copy(watched = Filter.Watched.Unwatched); filter.watched == Filter.Watched.Unwatched -> filter.copy(watched = Filter.Watched.Any); else -> filter }
        val f = if (mood == Mood.MyList) seen.copy(favorites = true) else seen
        val got = api.library(types, 0, f, limit = if (mood == Mood.Anything || mood == Mood.MyList) 400 else 1000, random = true).first
        pool = got.filter(mood::fits).shuffled()
    }
    val gap = 14.dp
    BoxWithConstraints(Modifier.fillMaxSize()) {
    val cellW = minOf(150.dp, (maxWidth - 48.dp - gap * 2) / 2.7f)
    val roomW = maxWidth
    val spin = remember { Animatable(0f) }
    var landed by remember { mutableStateOf(false) }
    // the winner is not the last poster: a few more films follow it, so the reel looks like it slowed down on one of many
    val after = 5
    // the five posters standing on the reel when Spin is pressed, so it starts from them instead of jumping
    var lead by remember { mutableStateOf<List<Item>>(emptyList()) }
    val reel = remember(pool, started) { if (!started) null else pool?.let { p -> if (p.isEmpty()) p else List(36) { p[it % p.size] }.let { r -> lead + r.take(r.size - after - 1) + p.first() + r.takeLast(after) } } }
    val winnerIndex = (reel?.size ?: 1) - 1 - after
    val pop by animateFloatAsState(if (landed) 1f else 0f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow), label = "pop")
    val reveal by animateFloatAsState(if (landed) 1f else 0f, tween(420), label = "reveal")
    LaunchedEffect(reel) {
        landed = false
        spin.snapTo(if (reel != null) (lead.size / 2).toFloat() else 0f)
        if (reel == null || reel.size < 2) return@LaunchedEffect
        spin.animateTo(winnerIndex.toFloat(), tween(4200, easing = CubicBezierEasing(0.1f, 0.7f, 0.1f, 1f)))
        landed = true
    }
    val density = LocalDensity.current
    val windowW = cellW * 3 + gap * 2
    // tall enough for the winner at its biggest (zoom 1.18 and the bounce past it), or its frame is cut off top and bottom
    val reelH = cellW * 1.5f * 1.28f + 8.dp
    // the remote stays inside the popup and sits on what to press next: Spin, then Open once it lands (Close while it loads or spins)
    val list = pool
    val target = when { list == null -> "close"; list.isEmpty() -> if (mood != Mood.Anything) "anything" else if (skipSeen) "include" else "close"; !started -> "spin"; landed -> "open"; else -> "close" }
    val start = rememberStartFocus(LocalIsTv.current, target)
    fun Modifier.startHere(name: String) = if (target == name) startFocus(start) else this
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = appear }.background(Color.Black.copy(alpha = 0.78f)).clickableQuiet(onDismiss),
        contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp),
            modifier = Modifier.padding(20.dp).swallowsTaps().keepsFocus()) {
            Row(Modifier.width(windowW), horizontalArrangement = Arrangement.End) {
                JbButton(null, onDismiss, icon = JbIcons.close, round = true, iconSize = 18.dp, description = "Close", modifier = Modifier.startHere("close").size(40.dp))
            }
            // the moods, before the spin only; a show has no "under 100 min"
            if (!started) androidx.compose.foundation.layout.FlowRow(Modifier.widthIn(max = roomW - 40.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Mood.entries.filter { it != Mood.Short || "Movie" in types }.forEach { m -> MoodChip(m.label, m == mood) { mood = m } }
            }
            when {
                list == null -> Box(Modifier.width(windowW).height(reelH), contentAlignment = Alignment.Center) { LogoLoader(40.dp) }
                list.isEmpty() -> Column(Modifier.width(windowW).height(reelH), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)) {
                    Text("Nothing to pick from with these filters.", color = Jb.textDim, textAlign = TextAlign.Center)
                    if (mood != Mood.Anything) JbButton("Anything", { mood = Mood.Anything }, Modifier.startHere("anything"))
                    if (skipSeen) JbButton("Include seen ones", { skipSeen = false }, Modifier.startHere("include"))
                }
                else -> {
                    // still until Spin is pressed; then the reel runs and slows onto the winner
                    val r = reel
                    Box(Modifier.width(windowW).height(reelH).clip(RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) {
                        ReelView(api, cellW, gap, if (r == null) 0f else spin.value, if (r == null) { i -> list[app.sykino.sys.floorMod(i, list.size)] } else { i -> r[i.coerceIn(0, r.size - 1)] },
                            winnerIndex = if (r == null) -1 else winnerIndex, landed = landed, pop = pop, bound = r?.size)
                        // a fixed champagne frame in the middle, exactly on the edge of the poster that stands there
                        // (same size and corners, growing with the winner's pop), brightening a little when it lands
                        Box(Modifier.width(cellW).height(cellW * 1.5f).graphicsLayer { alpha = 0.85f + 0.15f * pop; scaleX = 1.08f + 0.1f * pop; scaleY = scaleX }
                            .border(2.dp, Jb.accent, RoundedCornerShape(10.dp)))
                    }
                    if (!started) Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
                        // eye: only films not seen yet; crossed eye: anything
                        JbButton(null, { skipSeen = !skipSeen }, icon = if (skipSeen) JbIcons.eyeOff else JbIcons.eye, round = true, iconSize = 22.dp,
                            tint = if (skipSeen) Color(0xFFE8C27E) else null, description = if (skipSeen) "Only films not seen yet" else "Anything, seen or not",
                            modifier = Modifier.size(48.dp))
                        SpinButton(Modifier.startHere("spin")) {
                            lead = (-2..2).map { list[app.sykino.sys.floorMod(it, list.size)] }
                            pool = list.shuffled(); started = true
                        }
                        Spacer(Modifier.size(48.dp))
                    } else {
                        val win = r?.getOrNull(winnerIndex)
                        Column(Modifier.graphicsLayer { alpha = reveal; translationY = (1f - reveal) * 14.dp.toPx() }.height(96.dp), horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (win != null) {
                                Text(win.name, fontSize = 20.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 1)
                                Text(win.subtitle, color = Jb.textDim, fontSize = 13.sp)
                                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    JbButton("Open", { onPick(win) }, Modifier.startHere("open"), primary = true, enabled = landed)
                                    JbButton("Spin again", { started = false }, enabled = landed)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    }
}

/** A small quiet pill for a mood: the chosen one in soft champagne, the rest just their words on a hairline. */
@Composable
private fun MoodChip(label: String, on: Boolean, onClick: () -> Unit) {
    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val lit by source.collectIsHighlightedAsState()
    val shape = RoundedCornerShape(50)
    val bg by androidx.compose.animation.animateColorAsState(if (on) Jb.accent.copy(alpha = 0.16f) else if (lit) glassLit else Color.Transparent, tween(200), label = "mood")
    Box(Modifier.height(30.dp).clip(shape).background(bg).border(1.dp, if (on) Jb.accent.copy(alpha = 0.55f) else hairline2, shape).tvRing(lit, shape)
        .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick).padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center) {
        Text(label, fontSize = 12.5.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
            color = if (on) Jb.accent else if (lit) Jb.text else Jb.textDim, maxLines = 1, softWrap = false)
    }
}

/** A big round champagne button with a ring that breathes out of it. */
@Composable
private fun SpinButton(modifier: Modifier = Modifier, onClick: () -> Unit) {
    val champagne = Jb.accent
    // both hold still on a page under another one (unseen, they'd keep the app drawing every frame)
    val t by endlessWhile(true, 0f, 1f,
        androidx.compose.animation.core.infiniteRepeatable(tween(1900, easing = androidx.compose.animation.core.LinearOutSlowInEasing)), label = "ring")
    val tilt by endlessWhile(true, -12f, 12f,
        androidx.compose.animation.core.infiniteRepeatable(tween(1100, easing = androidx.compose.animation.core.FastOutSlowInEasing),
            androidx.compose.animation.core.RepeatMode.Reverse), label = "tilt")
    Box(Modifier.size(88.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.size(72.dp).graphicsLayer { scaleX = 1f + 0.45f * t; scaleY = scaleX; alpha = 0.55f * (1f - t) }
            .border(2.dp, champagne, RoundedCornerShape(50)))
        Box(modifier.size(72.dp).clip(RoundedCornerShape(50)).background(champagne).clickableQuiet(onClick), contentAlignment = Alignment.Center) {
            Image(JbIcons.refresh, "Spin", Modifier.size(34.dp).graphicsLayer { rotationZ = tilt },
                colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Color(0xFF2A1F0C)))
        }
    }
}

/**
 * Posters along a line, [pos] being the one in the middle: those near it are big and bright, the rest shrink and dim.
 * [itemAt] gives the film at an index; the [winnerIndex] one gets its glow once [landed].
 */
@Composable
private fun ReelView(api: Jellyfin, cellW: androidx.compose.ui.unit.Dp, gap: androidx.compose.ui.unit.Dp, pos: Float, itemAt: (Int) -> Item,
                     winnerIndex: Int, landed: Boolean, pop: Float, bound: Int?) {
    val density = LocalDensity.current
    val step = with(density) { (cellW + gap).toPx() }
    val mid = pos.roundToInt()
    for (i in mid - 3..mid + 3) {
        if (bound != null && i !in 0 until bound) continue
        val d = i - pos
        if (abs(d) >= 2.6f) continue
        val item = itemAt(i)
        val near = (1f - abs(d).coerceAtMost(1f))
        androidx.compose.runtime.key(i) {
            Box(Modifier.width(cellW).height(cellW * 1.5f)
                .graphicsLayer {
                    translationX = d * step
                    val sc = 0.78f + 0.3f * near + (if (i == winnerIndex) 0.1f * pop else 0f)
                    scaleX = sc; scaleY = sc
                    alpha = 0.45f + 0.55f * near
                }
                .clip(RoundedCornerShape(10.dp)).background(Jb.surface)
                ) {
                item.imageTags["Primary"]?.let { tag ->
                    api.image(item.id, "Primary", with(density) { (cellW * 1.2f).roundToPx() }, tag)?.let {
                        AsyncImage(ImageRequest.Builder(LocalPlatformContext.current).data(it).build(), null,
                            Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    }
                } ?: Text(item.name, color = Jb.textFaint, fontSize = 12.sp, modifier = Modifier.align(Alignment.Center).padding(8.dp))
            }
        }
    }
}

/** A small caption and a pill of options with the chosen one lit. */
@Composable
private fun PickChoice(label: String, options: List<String>, at: Int, onPick: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(Words.tr(label).uppercase(), fontSize = 11.sp, letterSpacing = 1.4.sp, fontWeight = FontWeight.SemiBold, color = Jb.textFaint)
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
