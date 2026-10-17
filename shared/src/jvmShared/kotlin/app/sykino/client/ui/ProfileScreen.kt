// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.data.Item
import app.sykino.client.data.Jellyfin
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin

private val calm = CubicBezierEasing(0.2f, 0.8f, 0.25f, 1f)

/** The page's two lights: Sykino's champagne and its paler glow, the same for everyone, like the night sky behind them. */
private val champagne = Jb.accent
private val champagnePale = Color(0xFFF5DFB2)
private val champagneDeep = Color(0xFFB8914F)

/** A four-pointed star with pinched sides, like the logo's sparkles. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.star(c: Offset, s: Float, color: Color, alpha: Float) {
    val q = 0.18f * s
    drawPath(androidx.compose.ui.graphics.Path().apply {
        moveTo(c.x, c.y - s)
        quadraticTo(c.x + q, c.y - q, c.x + s, c.y)
        quadraticTo(c.x + q, c.y + q, c.x, c.y + s)
        quadraticTo(c.x - q, c.y + q, c.x - s, c.y)
        quadraticTo(c.x - q, c.y - q, c.x, c.y - s)
        close()
    }, color, alpha = alpha.coerceIn(0f, 1f))
}

/** "Night-owl sci-fi fan": when they watch, and what. */
private fun persona(i: Jellyfin.ProfileInfo): String {
    val genre = i.genres.firstOrNull()?.first ?: return if (i.episodes > 0) "Series binger" else "Just getting started"
    val what = when (genre) {
        "Science Fiction", "Sci-Fi" -> "sci-fi fan"; "Horror" -> "horror fan"; "Comedy" -> "comedy lover"; "Drama" -> "drama buff"
        "Action" -> "action hero"; "Animation" -> "animation fan"; "Thriller" -> "thrill seeker"; "Romance" -> "romantic"
        "Documentary" -> "documentary nerd"; "Family" -> "family-film fan"; "Fantasy" -> "fantasy dreamer"; "Adventure" -> "adventurer"
        "Crime" -> "crime-story sleuth"; "Mystery" -> "mystery solver"; else -> genre.lowercase() + " fan"
    }
    val peak = i.byHour.withIndex().maxByOrNull { it.value }?.takeIf { it.value > 0 }?.index
    val `when` = when {
        i.plays >= 6 && i.weekendPlays * 10 >= i.plays * 6 -> "Weekend"
        peak == null -> null
        peak >= 22 || peak < 5 -> "Night-owl"
        peak < 12 -> "Early-bird"
        peak < 18 -> "Afternoon"
        else -> "Evening"
    }
    return listOfNotNull(`when`, what).joinToString(" ").replaceFirstChar { it.uppercase() }
}

/** A milestone: its name, what it takes, and how far along this person is (0..1). */
private class Badge(val name: String, val line: String, val icon: androidx.compose.ui.graphics.vector.ImageVector, val progress: Float)

private fun badges(i: Jellyfin.ProfileInfo): List<Badge> {
    fun of(have: Int, need: Int) = (have.toFloat() / need).coerceIn(0f, 1f)
    return listOf(
        Badge("First film", "Watch one film", JbIcons.playLine, of(i.films, 1)),
        Badge("Film fan", "10 films", JbIcons.film, of(i.films, 10)),
        Badge("Cinephile", "50 films", JbIcons.film, of(i.films, 50)),
        Badge("Movie marathon", "100 hours of films", JbIcons.moon, of(i.hours, 100)),
        Badge("Binge mode", "50 episodes", JbIcons.tv, of(i.episodes, 50)),
        Badge("Explorer", "Films in 8 genres", JbIcons.search, of(i.genres.size, 8)),
        Badge("Collector", "10 favourites", JbIcons.heart, of(i.favorites, 10)),
    )
}

/**
 * "View profile": a page that's this person's own, under Sykino's champagne night sky: stars twinkle, champagne
 * sparkles drift down, a shooting star crosses now and then, and their recent films show faintly behind it. Their
 * face sits at the top in a champagne ring, and a title says what kind of watcher they are; then their numbers,
 * recent films, a graph of films over time, genres and badges, and things shine as they land.
 * The same on a TV, a phone and a PC; everything is drawn here, nothing extra to load.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun ProfileScreen(api: Jellyfin, onLogout: () -> Unit, onOpen: (Item) -> Unit, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    var info by remember { mutableStateOf<Jellyfin.ProfileInfo?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { info = api.profileInfo(); failed = info == null }
    val i = info
    val a = champagne
    val b = champagnePale
    val tv = LocalIsTv.current
    // the remote starts on Back
    val back = rememberStartFocus(tv)

    BoxWithConstraints(Modifier.fillMaxSize().background(Jb.bgDeep)) {
        val wide = maxWidth >= 900.dp
        // the face area fits the screen's height (a TV is short), never smaller than a phone's
        val ring = (maxHeight * 0.36f).coerceIn(150.dp, 230.dp)
        // a champagne night sky, their recent films faint behind it
        Backdrops(api, i?.recent.orEmpty(), a, b)
        // the remote's stop always comes fully into view, with room above and below it
        val density = androidx.compose.ui.platform.LocalDensity.current
        val keep = remember(density) { with(density) { KeepVisible(48.dp.toPx(), 64.dp.toPx()) } }
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides keep) {
        Box(Modifier.fillMaxSize().safeDrawingPadding()) {
            // the margins are inside the scrolling, so the page runs to the screen's edges instead of stopping short of them
            if (wide) Row(Modifier.fillMaxSize().padding(horizontal = 48.dp), horizontalArrangement = Arrangement.spacedBy(48.dp)) {
                Column(Modifier.width(320.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(vertical = 30.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(Modifier.fillMaxWidth()) { RoundButton(JbIcons.back, "Back", modifier = Modifier.startFocus(back), onClick = onBack) }
                    Spacer(Modifier.height(10.dp))
                    Identity(api, i, a, b, ring)
                    Spacer(Modifier.height(26.dp))
                    JbButton("Log out", onLogout, icon = JbIcons.logout)
                }
                Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(top = 30.dp, bottom = 64.dp)) {
                    Details(api, i, failed, a, b, onOpen)
                }
            } else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.fillMaxWidth()) { RoundButton(JbIcons.back, "Back", modifier = Modifier.startFocus(back), onClick = onBack) }
                Identity(api, i, a, b, 190.dp)
                Spacer(Modifier.height(22.dp))
                Details(api, i, failed, a, b, onOpen, twoByTwo = true)
                Spacer(Modifier.height(22.dp))
                JbButton("Log out", onLogout, icon = JbIcons.logout)
                Spacer(Modifier.height(30.dp))
            }
        }
        }
    }
}

/** Fades and floats in, a beat after the one before it ([order]). */
@Composable
private fun Modifier.arrive(order: Int): Modifier {
    val perf = LocalPerformance.current
    val k = remember { Animatable(if (perf) 1f else 0f) }
    LaunchedEffect(Unit) { k.animateTo(1f, tween(700, delayMillis = 120 + order * 110, easing = calm)) }
    return graphicsLayer { alpha = k.value; translationY = (1f - k.value) * 26.dp.toPx() }
}

/** Their recent films' backdrops, one at a time, slowly drifting and crossfading, under a wash of their colours. */
@Composable
private fun Backdrops(api: Jellyfin, recent: List<Item>, a: Color, b: Color) {
    val perf = LocalPerformance.current
    val urls = remember(recent) { recent.mapNotNull { api.backdrop(it, 1280) }.take(8) }
    var at by remember { mutableIntStateOf(0) }
    LaunchedEffect(urls) { if (urls.size > 1 && !perf) while (true) { delay(9000); at = (at + 1) % urls.size } }
    val t by endless(0f, 1f, infiniteRepeatable(tween(18_000, easing = LinearEasing), RepeatMode.Reverse), label = "drift")
    Box(Modifier.fillMaxSize()) {
        // Smooth animations off: no films behind, just the night
        if (!perf) androidx.compose.animation.Crossfade(urls.getOrNull(at), animationSpec = tween(2200), label = "backdrop") { url ->
            if (url != null) AsyncImage(url, null, Modifier.fillMaxSize().graphicsLayer {
                val s = 1.08f + 0.06f * t; scaleX = s; scaleY = s
                translationX = (t - 0.5f) * 40.dp.toPx(); alpha = 0.22f
            }, contentScale = ContentScale.Crop)
        }
        // night falls over the films: dark, with a warm champagne glow along the top, the way the logo's beam lights the sky
        Box(Modifier.fillMaxSize().drawBehind {
            drawRect(Brush.verticalGradient(listOf(Jb.bgDeep.copy(alpha = 0.55f), Jb.bgDeep.copy(alpha = 0.85f), Jb.bgDeep)))
            val glow = Offset(size.width * 0.72f, 0f)
            drawCircle(Brush.radialGradient(listOf(a.copy(alpha = 0.16f), Color.Transparent), glow, size.maxDimension * 0.6f), size.maxDimension * 0.6f, glow)
        })
        NightSky(a, b, still = perf)
    }
}

/** A star in the sky: where (0..1), how big, how bright, its twinkle beat and phase, and whether it's a champagne sparkle. */
private class ProfileStar(val x: Float, val y: Float, val r: Float, val alpha: Float, val speed: Float, val phase: Float, val glint: Boolean, val warm: Boolean)

/**
 * The champagne night sky: fixed stars twinkling, champagne sparkles drifting slowly down, and a shooting star
 * falling across every few seconds. [still]: older devices get the stars without any movement.
 */
@Composable
internal fun NightSky(a: Color = champagne, b: Color = champagnePale, still: Boolean) {
    val stars = remember {
        val r = java.util.Random(4242L)
        List(150) { n ->
            val sparkle = n % 12 == 0
            ProfileStar(r.nextFloat(), r.nextFloat(), if (sparkle) 2.6f + r.nextFloat() * 2.4f else 0.5f + r.nextFloat() * 1.2f,
                0.35f + r.nextFloat() * 0.65f, 0.15f + r.nextFloat() * 0.5f, r.nextFloat(), sparkle, sparkle || n % 4 == 0)
        }
    }
    // falling sparkles: x, start height, speed, size, sway phase
    val falling = remember { List(26) { n -> val r = java.util.Random(n * 7919L + 3); FloatArray(5) { r.nextFloat() } } }
    // holds still (where it is) while the page leaves
    val leaving by androidx.compose.runtime.rememberUpdatedState(LocalPageLeaving.current)
    val time by androidx.compose.runtime.produceState(0f, still) {
        if (still) return@produceState
        val start = androidx.compose.runtime.withFrameMillis { it }
        while (true) androidx.compose.runtime.withFrameMillis { if (!leaving) value = (it - start) / 1000f }
    }
    Canvas(Modifier.fillMaxSize()) {
        val unit = 1.dp.toPx()
        val tau = 2f * PI.toFloat()
        for (st in stars) {
            val tw = if (still) 0.8f else 0.55f + 0.45f * sin((time * st.speed + st.phase) * tau)
            val p = Offset(st.x * size.width, st.y * size.height)
            val c = if (st.warm) champagnePale else Color.White
            if (st.glint) {
                drawCircle(Brush.radialGradient(listOf(a.copy(alpha = 0.22f * tw), Color.Transparent), p, st.r * 4f * unit), st.r * 4f * unit, p)
                star(p, st.r * 1.8f * unit, c, st.alpha * tw)
            } else drawCircle(c, st.r * unit, p, alpha = st.alpha * tw)
        }
        if (still) return@Canvas
        // champagne sparkles drifting down, swaying a little, fading in at the top and out at the bottom
        for ((n, m) in falling.withIndex()) {
            val fall = (m[1] + time / (40f + m[2] * 50f)) % 1f
            val y = size.height * fall
            val x = size.width * m[0] + sin((time * (0.15f + m[2] * 0.2f) + m[4]) * tau) * 22.dp.toPx()
            val edge = (minOf(fall, 1f - fall) * 6f).coerceIn(0f, 1f)
            val tw = 0.6f + 0.4f * sin((time * (0.5f + m[2]) + m[4]) * tau)
            val sz = (1.6f + m[3] * 2.6f) * unit
            val c = if (n % 3 == 0) b else a
            drawCircle(Brush.radialGradient(listOf(c.copy(alpha = 0.3f * edge * tw), Color.Transparent), Offset(x, y), sz * 3.5f), sz * 3.5f, Offset(x, y))
            star(Offset(x, y), sz, c, 0.9f * edge * tw)
        }
        // shooting stars: one every few seconds, each from its own spot, falling down and to the left
        val every = 5.5f
        val k = (time / every).toInt()
        val m = (time % every) / 1.1f
        if (m < 1f) {
            val r = java.util.Random(k * 31L + 7)
            val from = Offset(size.width * (0.35f + r.nextFloat() * 0.65f), size.height * r.nextFloat() * 0.35f)
            val length = size.minDimension * (0.3f + r.nextFloat() * 0.25f)
            val to = from + Offset(-length, length * (0.45f + r.nextFloat() * 0.25f))
            val head = from + (to - from) * m
            val tail = from + (to - from) * (m - 0.35f).coerceAtLeast(0f)
            val fade = sin(m * PI.toFloat())
            drawLine(Brush.linearGradient(listOf(Color.Transparent, champagnePale.copy(alpha = 0.9f * fade)), start = tail, end = head),
                tail, head, strokeWidth = 1.8f * unit, cap = StrokeCap.Round)
            drawCircle(Brush.radialGradient(listOf(champagnePale.copy(alpha = 0.5f * fade), Color.Transparent), head, 7f * unit), 7f * unit, head)
            drawCircle(Color.White, 1.6f * unit, head, alpha = fade)
        }
    }
}

/** The face, the name, the watcher title and the role. */
@Composable
private fun Identity(api: Jellyfin, i: Jellyfin.ProfileInfo?, a: Color, b: Color, ring: Dp) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.arrive(0), contentAlignment = Alignment.Center) { FaceRing(ring * 0.62f, a, b) }
        Spacer(Modifier.height(16.dp))
        ShimmerName(api.session.userName, a, Modifier.arrive(1))
        if (i != null) {
            Text(persona(i), fontSize = 18.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                style = TextStyle(brush = Brush.linearGradient(listOf(a, b))), modifier = Modifier.arrive(2).padding(top = 4.dp))
            Row(Modifier.arrive(3).padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip(when { i.admin -> "Administrator"; i.maxRating != null -> "Family films"; else -> "Profile" }, a)
                i.decade?.let { Chip("Loves $it", b) }
            }
            i.lastLogin?.let { Text("Last signed in $it", color = Jb.textFaint, fontSize = 12.sp, modifier = Modifier.arrive(4).padding(top = 12.dp)) }
        }
    }
}

/** Their face in a thin champagne ring with a soft glow, a small sparkle slowly circling it. */
@Composable
private fun FaceRing(face: Dp, a: Color, b: Color) {
    val turn by endless(0f, 1f, infiniteRepeatable(tween(14_000, easing = LinearEasing)), still = 0.125f, label = "turn")
    val tw by endless(0.55f, 1f, infiniteRepeatable(tween(1600), RepeatMode.Reverse), still = 1f, label = "tw")
    val outer = face + 28.dp
    Box(Modifier.size(outer), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val c = center
            val r = (face.toPx() / 2f) + 7.dp.toPx()
            drawCircle(Brush.radialGradient(listOf(a.copy(alpha = 0.22f), Color.Transparent), c, size.minDimension / 2f), size.minDimension / 2f, c)
            drawCircle(Brush.sweepGradient(listOf(champagneDeep, b, a, champagneDeep), c), r, c, style = Stroke(1.6.dp.toPx()))
            val ang = turn * 2f * PI.toFloat() - PI.toFloat() / 2f
            val p = Offset(c.x + r * kotlin.math.cos(ang), c.y + r * sin(ang))
            drawCircle(Brush.radialGradient(listOf(b.copy(alpha = 0.5f * tw), Color.Transparent), p, 12.dp.toPx()), 12.dp.toPx(), p)
            star(p, 6.dp.toPx(), b, tw)
        }
        ProfileFace(face)
    }
}

/** Their name, with a champagne light sweeping across it now and then. */
@Composable
private fun ShimmerName(name: String, a: Color, modifier: Modifier) {
    val perf = LocalPerformance.current
    val x by endless(-1f, 2f, infiniteRepeatable(keyframes { durationMillis = 6500; -1f at 0; -1f at 1200; 2f at 3200 using calm; 2f at 6500 }), label = "x")
    val glow = lerp(a, Color.White, 0.35f)
    Text(name, fontSize = 34.sp, fontWeight = FontWeight.Bold, letterSpacing = (-1).sp, textAlign = TextAlign.Center, modifier = modifier,
        style = if (perf) TextStyle(color = Jb.text) else TextStyle(brush = object : androidx.compose.ui.graphics.ShaderBrush() {
            override fun createShader(size: Size) = androidx.compose.ui.graphics.LinearGradientShader(
                Offset(size.width * x - size.width * 0.35f, 0f), Offset(size.width * x + size.width * 0.35f, size.height * 0.4f),
                listOf(Jb.text, glow, Jb.text), listOf(0.2f, 0.5f, 0.8f))
        }))
}

@Composable
private fun Chip(label: String, c: Color) = Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Jb.text, maxLines = 1,
    modifier = Modifier.clip(RoundedCornerShape(50)).background(c.copy(alpha = 0.16f)).border(1.dp, c.copy(alpha = 0.5f), RoundedCornerShape(50))
        .padding(horizontal = 12.dp, vertical = 5.dp))

/** Their numbers, recent films, films over time, genres and badges. */
@Composable
private fun Details(api: Jellyfin, i: Jellyfin.ProfileInfo?, failed: Boolean, a: Color, b: Color, onOpen: (Item) -> Unit, twoByTwo: Boolean = false) {
    if (i == null) {
        Box(Modifier.fillMaxWidth().padding(top = 80.dp), contentAlignment = Alignment.Center) {
            if (failed) Text("Can't reach the server right now.", color = Jb.textDim, fontSize = 15.sp) else LogoLoader(48.dp)
        }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(26.dp)) {
        // the numbers, counting up
        val stats: List<@Composable (Modifier) -> Unit> = listOf(
            { m -> Stat(i.films, "films", a, m) }, { m -> Stat(i.hours, "hours of films", b, m) },
            { m -> Stat(i.episodes, "episodes", a, m) }, { m -> Stat(i.favorites, "favourites", b, m) })
        Column(Modifier.arrive(1).tvStop("Your numbers"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            for (row in if (twoByTwo) stats.chunked(2) else listOf(stats)) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { it(Modifier.weight(1f)) }
            }
        }
        if (i.recent.isNotEmpty()) Section("Lately", Modifier.arrive(2), a, b) { Recent(api, i.recent, onOpen) }
        Section("Films over time", Modifier.arrive(3), a, b) { WatchGraph(i.filmDays, a, b) }
        // the remote lands on these too, so on a TV the page scrolls all the way down to them
        if (i.genres.isNotEmpty()) Section("What you watch", Modifier.arrive(4).tvStop("What you watch"), a, b) { GenreBars(i.genres.take(5)) }
        Section("Badges", Modifier.arrive(5).tvStop("Badges"), a, b) { Badges(badges(i), a, b) }
    }
}

/**
 * On a TV: a part of the page with nothing to press can still be landed on with the remote, so moving down
 * scrolls it into view (a soft champagne ring shows where the remote is). Elsewhere it does nothing.
 */
@Composable
private fun Modifier.tvStop(name: String): Modifier {
    if (!LocalIsTv.current) return this
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val shape = RoundedCornerShape(22.dp)
    return this.focusRing(focused, shape, 1.5.dp, champagne.copy(alpha = 0.75f))
        .background(if (focused) champagne.copy(alpha = 0.05f) else Color.Transparent, shape)
        .padding(12.dp)
        .semantics { contentDescription = name }
        .focusable(interactionSource = source)
}

@Composable
private fun Section(title: String, modifier: Modifier, a: Color, b: Color, content: @Composable () -> Unit) {
    Column(modifier) {
        Row(Modifier.padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Canvas(Modifier.size(12.dp)) {
                drawCircle(Brush.radialGradient(listOf(a.copy(alpha = 0.4f), Color.Transparent), center, size.minDimension), size.minDimension, center)
                star(center, size.minDimension / 2f, a, 1f)
            }
            Spacer(Modifier.width(8.dp))
            Text(title.uppercase(), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 2.sp, color = a.copy(alpha = 0.8f))
        }
        content()
    }
}

/** A big number that counts up when the page opens, in one of their colours. */
@Composable
private fun Stat(value: Int, label: String, c: Color, modifier: Modifier) {
    val perf = LocalPerformance.current
    val shown = remember { Animatable(if (perf) value.toFloat() else 0f) }
    // when the count lands: a little pop, and a shine across the card
    val pop = remember { Animatable(0f) }
    val shine = remember { Animatable(if (perf) 1f else 0f) }
    LaunchedEffect(value) {
        shown.animateTo(value.toFloat(), tween(1400, easing = calm))
        if (perf) return@LaunchedEffect
        kotlinx.coroutines.coroutineScope {
            launch { pop.animateTo(1f, tween(160)); pop.animateTo(0f, androidx.compose.animation.core.spring(dampingRatio = 0.4f, stiffness = 300f)) }
            launch { shine.snapTo(0f); shine.animateTo(1f, tween(900, easing = calm)) }
        }
    }
    Column(modifier.graphicsLayer { val k = 1f + 0.05f * pop.value; scaleX = k; scaleY = k }
        .clip(RoundedCornerShape(18.dp)).background(Color(0xB30D0B09))
        .background(Brush.radialGradient(listOf(c.copy(alpha = 0.12f), Color.Transparent), Offset(0f, 0f), 260f))
        .drawBehind { star(Offset(size.width - 14.dp.toPx(), 14.dp.toPx()), 4.dp.toPx(), c, 0.45f + 0.55f * shine.value) }
        .drawWithContent {
            drawContent()
            if (shine.value in 0.001f..0.999f) {
                val x = size.width * (shine.value * 1.6f - 0.3f)
                drawRect(Brush.linearGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.16f), Color.Transparent),
                    Offset(x - 60f, 0f), Offset(x + 60f, size.height)))
            }
        }
        .border(1.dp, Brush.linearGradient(listOf(c.copy(alpha = 0.5f), c.copy(alpha = 0.08f))), RoundedCornerShape(18.dp))
        .padding(vertical = 18.dp, horizontal = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("${shown.value.toInt()}", fontSize = 30.sp, fontWeight = FontWeight.Bold, maxLines = 1,
            style = TextStyle(brush = Brush.linearGradient(listOf(champagnePale, c))))
        Text(label, fontSize = 12.sp, color = Jb.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Their top genres as bars that fill in, each in its genre's colour. */
@Composable
private fun GenreBars(genres: List<Pair<String, Int>>) {
    val most = genres.maxOf { it.second }.coerceAtLeast(1)
    val perf = LocalPerformance.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        genres.forEachIndexed { n, (g, count) ->
            val fill = remember { Animatable(if (perf) 1f else 0f) }
            LaunchedEffect(Unit) { fill.animateTo(1f, tween(1100, delayMillis = 300 + n * 120, easing = calm)) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(g, fontSize = 14.sp, color = Jb.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(130.dp))
                Box(Modifier.weight(1f).height(10.dp).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.06f))) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(count.toFloat() / most * fill.value).clip(RoundedCornerShape(50))
                        .background(Brush.horizontalGradient(listOf(champagneDeep, champagne, champagnePale))))
                }
                Text("$count", fontSize = 13.sp, color = Jb.textDim, textAlign = TextAlign.End, modifier = Modifier.width(44.dp))
            }
        }
    }
}

/** What they watched lately: posters in a row, each one opens its page (the remote moves along them). */
@Composable
private fun Recent(api: Jellyfin, recent: List<Item>, onOpen: (Item) -> Unit) {
    val tv = LocalIsTv.current
    LazyRow(Modifier.tvRow(), horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(vertical = 8.dp, horizontal = 4.dp)) {
        itemsIndexed(recent, key = { _, it -> it.id }) { n, item ->
            val source = remember { MutableInteractionSource() }
            val open = if (item.isEpisode && item.seriesId != null) item.copy(id = item.seriesId, type = "Series") else item
            val perf = LocalPerformance.current
            val k = remember { Animatable(if (perf) 1f else 0f) }
            LaunchedEffect(Unit) { k.animateTo(1f, tween(650, delayMillis = 350 + n.coerceAtMost(8) * 70, easing = calm)) }
            Column(Modifier.width(if (tv) 130.dp else 112.dp)
                .graphicsLayer { alpha = k.value; val sc = 0.86f + 0.14f * k.value; scaleX = sc; scaleY = sc; translationX = (1f - k.value) * 30.dp.toPx() }
                .clickable(interactionSource = source, indication = null) { onOpen(open) }) {
                Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).posterHover(source, RoundedCornerShape(12.dp)).background(Jb.surface)) {
                    api.poster(item, 300)?.let { AsyncImage(it, item.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                }
                Text(item.title, fontSize = 12.sp, color = Jb.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
            }
        }
    }
}

/** Milestones: done ones lit in their colours, the rest faint with how far along they are. */
@Composable
private fun Badges(list: List<Badge>, a: Color, b: Color) {
    val perf = LocalPerformance.current
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        list.forEachIndexed { n, x ->
            val done = x.progress >= 1f
            val c = if (n % 2 == 0) a else b
            // read only while drawing its edge: the badges aren't built again on every frame of the pulse
            val pulse = endless(0.5f, 1f, infiniteRepeatable(tween(2200 + n * 180), RepeatMode.Reverse), still = 1f, label = "pulse")
            val glint by endless(0f, 1f, infiniteRepeatable(keyframes { durationMillis = 5200 + n * 400; 0f at 0; 0f at 1800 + n * 300; 1f at 2900 + n * 300 using calm }), label = "glint")
            Row(Modifier.clip(RoundedCornerShape(16.dp)).background(if (done) c.copy(alpha = 0.14f) else Color(0x990D0B09))
                .drawWithContent {
                    drawContent()
                    if (done && !perf && glint in 0.001f..0.999f) {
                        val x = size.width * (glint * 1.6f - 0.3f)
                        drawRect(Brush.linearGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.14f), Color.Transparent), Offset(x - 40f, 0f), Offset(x + 40f, size.height)))
                    }
                    // the edge, over it all (as a border is)
                    val w = 1.dp.toPx()
                    drawRoundRect(if (done) c.copy(alpha = 0.35f + 0.3f * pulse.value) else Color.White.copy(alpha = 0.08f),
                        Offset(w / 2, w / 2), Size(size.width - w, size.height - w),
                        androidx.compose.ui.geometry.CornerRadius(16.dp.toPx() - w / 2), style = Stroke(w))
                }
                .padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(30.dp), contentAlignment = Alignment.Center) {
                    // a small ring of how far along it is
                    Canvas(Modifier.fillMaxSize()) {
                        drawArc(Color.White.copy(alpha = 0.1f), 0f, 360f, false, style = Stroke(2.5.dp.toPx()))
                        drawArc(if (done) c else c.copy(alpha = 0.7f), -90f, 360f * x.progress, false, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round))
                    }
                    Image(x.icon, null, Modifier.size(14.dp), colorFilter = ColorFilter.tint(if (done) c else Jb.textFaint))
                }
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(x.name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (done) Jb.text else Jb.textDim)
                    Text(if (done) "Unlocked" else x.line, fontSize = 11.sp, color = Jb.textFaint)
                }
            }
        }
    }
}
