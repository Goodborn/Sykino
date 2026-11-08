// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import app.sykino.client.ui.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.data.Item
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.LibraryScan
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.sin

private val calm = CubicBezierEasing(0.25f, 0.8f, 0.25f, 1f)

// --- the bar ------------------------------------------------------------------------------------

/** A slim gradient bar that glides to [progress], a soft light drifting along what's filled. */
@Composable
internal fun ScanBar(progress: Float, modifier: Modifier = Modifier, height: Dp = 6.dp) {
    val shown by animateFloatAsState(progress.coerceIn(0f, 1f), motion(tween(900, easing = calm)), label = "bar")
    val shine by endless(0f, 1f, infiniteRepeatable(tween(2200, easing = LinearEasing)), label = "shine")
    val perf = LocalPerformance.current
    Box(modifier.height(height).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.08f)).drawBehind {
        val w = size.width * shown.coerceAtLeast(0.02f)
        val r = CornerRadius(size.height / 2)
        drawRoundRect(Brush.horizontalGradient(listOf(Color(0xFFF6E4BD), lavender, rose), endX = size.width), size = Size(w, size.height), cornerRadius = r)
        if (!perf) {
            val band = size.width * 0.18f
            val x = -band + (w + band) * shine
            drawRoundRect(Brush.horizontalGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.45f), Color.Transparent), startX = x, endX = x + band),
                topLeft = Offset(x.coerceAtLeast(0f), 0f), size = Size((band).coerceAtMost((w - x).coerceAtLeast(0f)), size.height), cornerRadius = r)
        }
    })
}

// --- Home: a small pill top right ------------------------------------------------------------------

/**
 * While the server takes films in or lets them go (admins only, they're the ones who changed them): a small
 * glass pill with a slim bar. Only when the library really changes: a scan that finds nothing new shows nothing.
 * When it's done it says so for a moment and [onFinished] brings the new films in.
 */
@Composable
internal fun ScanPill(api: Jellyfin, modifier: Modifier = Modifier, onFinished: () -> Unit) {
    if (!api.session.isAdmin) return
    val scan = remember { LibraryScan(api) }
    var done by remember { mutableStateOf(false) }
    var watched by remember { mutableStateOf(false) }
    // the library's size when last seen settled; the pill shows once it differs
    var changed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        var before = scan.size()
        while (true) {
            app.sykino.client.AppVisibility.awaitVisible()
            // the pill only shows the bar: no need to ask for the newest films too, every few seconds
            scan.check(withFilms = false)
            if (scan.running || watched) scan.size()?.let { now -> if (before == null) before = now else if (now != before) changed = true }
            if (scan.running) watched = true
            else if (watched) {
                watched = false
                if (changed) {
                    done = true; onFinished()
                    delay(2800); done = false
                }
                changed = false; before = scan.size()
            }
            delay(if (scan.running) 2000 else 6000)
        }
    }
    AnimatedVisibility((scan.running && changed) || done, modifier,
        enter = fadeIn(tween(500)) + slideInVertically(tween(600, easing = calm)) { -it / 2 },
        exit = fadeOut(tween(500)) + slideOutVertically(tween(600, easing = calm)) { -it / 2 }) {
        val glow by endless(0.35f, 1f, infiniteRepeatable(tween(1400, easing = FastOutSlowInEasing), RepeatMode.Reverse), still = 0.8f, label = "dot")
        Row(Modifier.clip(RoundedCornerShape(50)).background(Color(0xCC0E0E11)).border(1.dp, hairline2, RoundedCornerShape(50))
            .padding(start = 14.dp, end = 16.dp, top = 9.dp, bottom = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            if (done) Box(Modifier.size(16.dp).clip(CircleShape).background(railGradient), contentAlignment = Alignment.Center) {
                Image(JbIcons.check, null, Modifier.size(10.dp), colorFilter = ColorFilter.tint(railBg))
            } else Box(Modifier.size(9.dp).graphicsLayer { alpha = glow; scaleX = 0.8f + 0.3f * glow; scaleY = scaleX }.clip(CircleShape).background(railGradient))
            Spacer(Modifier.width(10.dp))
            AnimatedContent(done, label = "pill", transitionSpec = { fadeIn(tween(400)) togetherWith fadeOut(tween(200)) }) { d ->
                if (d) Text("Your library is updated", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                else Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Updating library", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.width(12.dp))
                    ScanBar(scan.progress, Modifier.width(90.dp), height = 4.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("${(scan.progress * 100).toInt()}%", fontSize = 12.sp, color = Jb.textFaint)
                }
            }
        }
    }
}

// --- setup: the films going in, poster by poster -------------------------------------------------

/**
 * Right after setup: the films going in, newest poster in front of a slow fan of the ones before it,
 * its name below, and the bar. [onFinished] once the server has them all; [onSkip] to carry on meanwhile.
 */
@Composable
internal fun FilmsGoingIn(api: Jellyfin, compact: Boolean, onSkip: () -> Unit, onFinished: () -> Unit) {
    val scan = remember { LibraryScan(api) }
    LaunchedEffect(Unit) {
        scan.follow(everyMs = 1200, startGraceMs = 12_000)
        delay(900)
        onFinished()
    }
    val bob by endless(0f, 1f, infiniteRepeatable(tween(7000, easing = LinearEasing)), label = "float")
    BoxWithConstraints(Modifier.fillMaxSize()) {
        CalmGlow()
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight).padding(horizontal = 24.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            val pw = if (compact) 150.dp else 190.dp
            Box(Modifier.width(pw * 3.2f).height(pw * 1.62f).graphicsLayer { translationY = sin(bob * 2 * PI).toFloat() * 6.dp.toPx() },
                contentAlignment = Alignment.Center) {
                val shown = scan.latest.take(5)
                if (shown.isEmpty()) for (i in 4 downTo 0) FanSlot(i, pw) { MadeUpPoster(i * 7 + 3, Modifier.fillMaxSize()) }
                else for (i in shown.indices.reversed()) key(shown[i].id) {
                    FanSlot(i, pw) { Poster(api, shown[i], i) }
                }
            }
            Spacer(Modifier.height(40.dp))
            Text(if (scan.count == 0) "Getting your films ready" else "Your films are going in", fontSize = if (compact) 24.sp else 30.sp,
                fontWeight = FontWeight.Bold, letterSpacing = (-0.6).sp, textAlign = TextAlign.Center)
            val newest = scan.latest.firstOrNull()
            AnimatedContent(newest?.id, label = "newest", transitionSpec = {
                (fadeIn(tween(600, 150)) + slideInVertically(tween(700, easing = calm)) { it / 2 }) togetherWith fadeOut(tween(250))
            }) { id ->
                val it = scan.latest.firstOrNull { x -> x.id == id }
                Text(it?.let { f -> f.title + (f.year?.let { y -> " · $y" } ?: "") } ?: "Looking through your folders…",
                    fontSize = 16.sp, color = Jb.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 10.dp).widthIn(max = 460.dp))
            }
            ScanBar(scan.progress, Modifier.padding(top = 28.dp).widthIn(max = 380.dp).fillMaxWidth())
            Text(when (scan.count) { 0 -> "This takes a few minutes for a big collection"; 1 -> "1 film in so far"; else -> "${scan.count} films and shows in so far" },
                fontSize = 13.sp, color = Jb.textFaint, modifier = Modifier.padding(top = 12.dp))
            Text("Carry on, it finishes by itself", fontSize = 14.sp, color = lavender,
                modifier = Modifier.padding(top = 30.dp).clip(RoundedCornerShape(50)).clickable(onClick = onSkip).padding(horizontal = 14.dp, vertical = 8.dp))
        }
    }
}

/** One place in the fan (0 in front, then left, right, further left, further right); a poster glides between places as newer ones arrive. */
@Composable
private fun FanSlot(place: Int, width: Dp, content: @Composable () -> Unit) {
    val side = when (place) { 0 -> 0f; 1 -> -1f; 2 -> 1f; 3 -> -2f; else -> 2f }
    val depth = (place + 1) / 2
    val perf = LocalPerformance.current
    val springy = motion(spring<Float>(dampingRatio = 0.8f, stiffness = Spring.StiffnessVeryLow))
    val enter = motion(tween<Float>(1100, easing = calm))
    val x by animateFloatAsState(side * 0.62f, springy, label = "x")
    val turn by animateFloatAsState(side * 7f, springy, label = "turn")
    val scale by animateFloatAsState(1f - depth * 0.13f, springy, label = "scale")
    val dim by animateFloatAsState(1f - depth * 0.3f, springy, label = "dim")
    val arrive = remember { Animatable(0f) }
    LaunchedEffect(Unit) { arrive.animateTo(1f, enter) }
    Box(Modifier.size(width, width * 1.5f).graphicsLayer {
        translationX = x * width.toPx()
        translationY = depth * 14.dp.toPx() - (1 - arrive.value) * 40.dp.toPx()
        rotationZ = turn
        val s = scale * (0.85f + 0.15f * arrive.value)
        scaleX = s; scaleY = s
        alpha = dim * arrive.value
        shadowElevation = if (perf) 0f else (24 - depth * 8).dp.toPx()
        shape = RoundedCornerShape(14.dp); clip = true
    }) { content() }
}

@Composable
private fun Poster(api: Jellyfin, item: Item, seed: Int) {
    val url = api.poster(item, 400)
    Box(Modifier.fillMaxSize()) {
        // until the server has found its picture: a made-up one
        MadeUpPoster(item.id.hashCode() + seed, Modifier.fillMaxSize())
        if (url != null) AsyncImage(url, item.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

/** Two slow, soft blooms drifting behind a calm page. */
@Composable
internal fun CalmGlow(modifier: Modifier = Modifier) {
    if (LocalPerformance.current || !LocalPageOnTop.current) return
    val t = rememberInfiniteTransition(label = "glow")
    val a by t.animateFloat(0f, 1f, infiniteRepeatable(tween(26_000, easing = LinearEasing)), label = "a")
    Canvas(modifier.fillMaxSize()) {
        fun bloom(cx: Float, cy: Float, r: Float, c: Color) =
            drawCircle(Brush.radialGradient(listOf(c, Color.Transparent), Offset(cx, cy), r), r, Offset(cx, cy))
        val p = a * 2 * PI
        bloom(size.width * (0.3f + 0.08f * sin(p).toFloat()), size.height * (0.35f + 0.06f * sin(p * 2 + 1).toFloat()),
            size.minDimension * 0.7f, lavender.copy(alpha = 0.12f))
        bloom(size.width * (0.72f + 0.07f * sin(p + 2).toFloat()), size.height * (0.62f + 0.07f * sin(p + 4).toFloat()),
            size.minDimension * 0.6f, rose.copy(alpha = 0.12f))
    }
}

// --- made-up posters -------------------------------------------------------------------------------

private val skies = listOf(
    listOf(Color(0xFF2B2B6E), Color(0xFFB36A8E), Color(0xFFF2B07A)),   // dusk
    listOf(Color(0xFF141417), Color(0xFF243B6B), Color(0xFF4F6BA8)),   // night
    listOf(Color(0xFF14444F), Color(0xFF2E8A8A), Color(0xFFA8D8C8)),   // sea
    listOf(Color(0xFF3A1F4F), Color(0xFF7B4B94), Color(0xFFD99AC4)),   // violet
    listOf(Color(0xFF2E3B1F), Color(0xFF5F7A3A), Color(0xFFD9C27A)),   // meadow
    listOf(Color(0xFF451C2A), Color(0xFFA34A5A), Color(0xFFF0A98A)),   // ember
)

/**
 * A poster drawn here, not a real film's: a sky and one simple scene (hills and a sun, a moon and
 * stars, waves, a ringed planet, a city at night) with title bars. For the sign-in wall before
 * there are any films, and while a film's own picture is on its way. [seed] picks the look.
 */
@Composable
internal fun MadeUpPoster(seed: Int, modifier: Modifier = Modifier) {
    val n = (seed.toLong() and 0x7fffffff).toInt()
    val sky = skies[n % skies.size]
    val scene = (n / 7) % 5
    Canvas(modifier) {
        drawRect(Brush.verticalGradient(sky))
        when (scene) {
            0 -> hills(sky)
            1 -> moon(n)
            2 -> waves(sky)
            3 -> planet(sky)
            else -> city(n)
        }
        // the title and a line under it, as on a poster
        val w = size.width
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f)), startY = size.height * 0.62f), topLeft = Offset(0f, size.height * 0.62f))
        drawRoundRect(Color.White.copy(alpha = 0.85f), Offset(w * 0.14f, size.height * 0.8f), Size(w * (0.48f + (n % 3) * 0.1f), size.height * 0.045f), CornerRadius(w))
        drawRoundRect(Color.White.copy(alpha = 0.4f), Offset(w * 0.14f, size.height * 0.875f), Size(w * 0.34f, size.height * 0.025f), CornerRadius(w))
    }
}

private fun DrawScope.hills(sky: List<Color>) {
    drawCircle(Color(0xFFFFE2B0).copy(alpha = 0.9f), size.width * 0.2f, Offset(size.width * 0.62f, size.height * 0.42f))
    for ((i, dark) in listOf(0.45f, 0.7f).withIndex()) {
        val p = Path().apply {
            moveTo(0f, size.height)
            lineTo(0f, size.height * (0.6f + i * 0.08f))
            quadraticTo(size.width * (0.3f + i * 0.2f), size.height * (0.42f + i * 0.1f), size.width, size.height * (0.58f + i * 0.06f))
            lineTo(size.width, size.height); close()
        }
        drawPath(p, sky[0].copy(alpha = 1f).let { Color(it.red * (1 - dark), it.green * (1 - dark), it.blue * (1 - dark)) })
    }
}

private fun DrawScope.moon(n: Int) {
    for (i in 0 until 22) {
        val x = ((n * 31 + i * 97) % 1000) / 1000f * size.width
        val y = ((n * 17 + i * 53) % 1000) / 1000f * size.height * 0.6f
        drawCircle(Color.White.copy(alpha = 0.35f + (i % 3) * 0.2f), size.width * (0.006f + (i % 2) * 0.004f), Offset(x, y))
    }
    val c = Offset(size.width * 0.66f, size.height * 0.3f)
    drawCircle(Color(0xFFF4F1E0), size.width * 0.17f, c)
    drawCircle(Color(0xFF141417).copy(alpha = 0.9f), size.width * 0.15f, c + Offset(size.width * 0.07f, -size.width * 0.04f))
    drawRect(Color(0xFF070D1E), Offset(0f, size.height * 0.68f), Size(size.width, size.height * 0.32f))
}

private fun DrawScope.waves(sky: List<Color>) {
    drawCircle(Color.White.copy(alpha = 0.75f), size.width * 0.13f, Offset(size.width * 0.3f, size.height * 0.3f))
    for (i in 0 until 4) {
        val top = size.height * (0.5f + i * 0.09f)
        val p = Path().apply {
            moveTo(0f, top)
            var x = 0f
            val step = size.width / 4
            while (x < size.width) { quadraticTo(x + step / 2, top - size.height * 0.04f, x + step, top); x += step }
            lineTo(size.width, size.height); lineTo(0f, size.height); close()
        }
        drawPath(p, Color(sky[0].red, sky[0].green, sky[0].blue, 0.35f + i * 0.18f))
    }
}

private fun DrawScope.planet(sky: List<Color>) {
    val c = Offset(size.width * 0.5f, size.height * 0.4f)
    val r = size.width * 0.24f
    drawCircle(Brush.linearGradient(listOf(sky[2], sky[1]), c - Offset(r, r), c + Offset(r, r)), r, c)
    drawOval(Color.White.copy(alpha = 0.55f), c - Offset(r * 1.8f, r * 0.32f), Size(r * 3.6f, r * 0.64f),
        style = androidx.compose.ui.graphics.drawscope.Stroke(size.width * 0.018f))
    for (i in 0 until 12) drawCircle(Color.White.copy(alpha = 0.5f), size.width * 0.007f,
        Offset(((i * 137) % 100) / 100f * size.width, ((i * 71) % 100) / 100f * size.height * 0.7f))
}

private fun DrawScope.city(n: Int) {
    drawCircle(Color(0xFFFFD8A8).copy(alpha = 0.8f), size.width * 0.12f, Offset(size.width * 0.75f, size.height * 0.25f))
    var x = 0f
    var i = 0
    while (x < size.width) {
        val bw = size.width * (0.1f + ((n + i * 13) % 5) * 0.03f)
        val bh = size.height * (0.22f + ((n * 3 + i * 7) % 6) * 0.06f)
        val top = size.height * 0.78f - bh
        drawRect(Color(0xFF0B0E1C), Offset(x, top), Size(bw - 2f, size.height - top))
        for (wy in 0 until (bh / (size.height * 0.05f)).toInt()) for (wx in 0..1)
            if ((n + i + wy + wx) % 3 == 0) drawRect(Color(0xFFFFD58A).copy(alpha = 0.7f),
                Offset(x + bw * (0.22f + wx * 0.36f), top + size.height * (0.025f + wy * 0.05f)), Size(bw * 0.18f, size.height * 0.018f))
        x += bw; i++
    }
}
