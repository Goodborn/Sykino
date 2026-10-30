// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.animation.core.animateFloat
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import app.sykino.client.res.Res
import app.sykino.client.res.preview_film
import app.sykino.client.res.preview_home

/** Which setting a picture shows. */
internal enum class Look { HomePosters, ReadyAlerts, FilmInfo, Names, Motion, Controls, Buttons, Skip, Volume, SubSize, SubBox, Surround, Spoilers }

/**
 * What the pictures are painted over: [picture] (an address), or with none Big Buck Bunny, which ships with the app.
 * A scene from the user's own library also brings the film's [meta] line and other films for the rows of
 * posters ([posters], upright) and wide tiles ([stills]), named [names].
 */
internal class Scene(
    val picture: String?, val film: String, val meta: String = "",
    val posters: List<String> = emptyList(), val stills: List<String> = emptyList(), val names: List<String> = emptyList(),
)

/** The film every setting is shown with: free to use (CC BY 3.0, Blender Foundation; credited in the licences). */
internal val defaultScene = Scene(null, "Big Buck Bunny")

/**
 * A poster-sized bit of the bundled film for rows of posters: each [i] a different part of one of the
 * two stills, so the rows look like different films. Nothing with a film of the user's own.
 */
@Composable
private fun FilmBit(scene: Scene, i: Int, modifier: Modifier, wide: Boolean = false) = Box(modifier) {
    val own = if (wide) scene.stills else scene.posters
    if (own.isNotEmpty()) AsyncImage(own[i % own.size], null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    else if (scene.picture == null) {
        val spots = listOf(-0.75f to 0.4f, 0.05f to -0.2f, 0.6f to 0.5f, -0.3f to 0.1f, 0.85f to -0.4f, -0.9f to -0.1f)
        val (x, y) = spots[i % spots.size]
        Image(org.jetbrains.compose.resources.painterResource(if (i % 2 == 0) Res.drawable.preview_home else Res.drawable.preview_film), null,
            Modifier.fillMaxSize().graphicsLayer { scaleX = 2.6f; scaleY = 2.6f; translationX = -x * size.width * 0.8f; translationY = -y * size.height * 0.8f },
            contentScale = ContentScale.Crop)
    }
}

/** The scene's picture filling [modifier]: its own, or the bundled still of the bunny. */
@Composable
private fun ScenePicture(scene: Scene, modifier: Modifier) =
    if (scene.picture != null) AsyncImage(scene.picture, null, modifier, contentScale = ContentScale.Crop)
    else Image(org.jetbrains.compose.resources.painterResource(Res.drawable.preview_film), null, modifier, contentScale = ContentScale.Crop)

/**
 * What every setting's picture is drawn on: the same picture at the same size and zoom under the same
 * shade, so moving between settings only changes what's drawn over it.
 */
@Composable
private fun PictureFrame(scene: Scene, modifier: Modifier, corner: Dp, content: @Composable Grid.() -> Unit) {
    BoxWithConstraints(modifier.clip(RoundedCornerShape(corner)).background(Jb.surfaceHi)) {
        val g = Grid(maxWidth.value / 300f, LocalDensity.current.fontScale)
        ScenePicture(scene, Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0x14000000), Color(0xB3050506)))))
        g.content()
    }
}

/**
 * A little picture of what a setting looks like with [option] chosen. Drawn on a 300 × 169 grid and
 * scaled to whatever size it's given, so the same picture works as a thumbnail and as the big preview.
 */
@Composable
internal fun SettingPicture(look: Look, option: Int, scene: Scene, modifier: Modifier = Modifier, corner: Dp = 12.dp) {
    PictureFrame(scene, modifier, corner) { draw(look, option, scene) }
}

/** Grid units → dp and sp (text ignores the phone's font size, the picture is a picture). */
private class Grid(val u: Float, val fontScale: Float) {
    fun d(v: Number): Dp = (v.toFloat() * u).dp
    fun s(v: Number): TextUnit = androidx.compose.ui.unit.TextUnit(v.toFloat() * u / fontScale, androidx.compose.ui.unit.TextUnitType.Sp)
}

@Composable
private fun Grid.Label(text: String, size: Number, modifier: Modifier = Modifier, weight: FontWeight = FontWeight.SemiBold, color: Color = Jb.text) =
    Text(text, modifier, color = color, fontSize = s(size), fontWeight = weight, maxLines = 1, overflow = TextOverflow.Ellipsis,
        lineHeight = s(size.toFloat() * 1.2f))

@Composable
private fun Grid.Icon(icon: ImageVector, size: Number, modifier: Modifier = Modifier, tint: Color = Jb.text) =
    Image(icon, null, modifier.size(d(size)), colorFilter = ColorFilter.tint(tint))

/** The film's name and year line, where the film page puts them. */
@Composable
private fun Grid.FilmTitle(scene: Scene, bottom: Number) = Column(Modifier.padding(start = d(14), end = d(60), bottom = d(bottom))) {
    Label(scene.film, 17, weight = FontWeight.Bold)
    Label(if (scene.picture == null) "2008 · 10 min · Animation" else scene.meta.ifEmpty { "2h 18m · 12" }, 7, color = Jb.textDim)
}

@Composable
private fun Grid.Tag(text: String) = Label(text, 6.5f, Modifier.clip(RoundedCornerShape(d(3))).background(Color(0x2E000000))
    .border(d(0.6f), Jb.text.copy(alpha = 0.45f), RoundedCornerShape(d(3))).padding(horizontal = d(4), vertical = d(1.5f)))

/** The play, skip back and skip ahead buttons as a group. */
@Composable
private fun Grid.PlayButtons(modifier: Modifier) = Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(d(9))) {
    Box(Modifier.size(d(20)).clip(CircleShape).border(d(1.2f), Jb.text.copy(alpha = 0.85f), CircleShape), contentAlignment = Alignment.Center) { Icon(JbIcons.replay, 11) }
    Box(Modifier.size(d(30)).clip(CircleShape).background(Jb.text), contentAlignment = Alignment.Center) { Icon(JbIcons.play, 15, tint = Jb.bg) }
    Box(Modifier.size(d(20)).clip(CircleShape).border(d(1.2f), Jb.text.copy(alpha = 0.85f), CircleShape), contentAlignment = Alignment.Center) { Icon(JbIcons.forward, 11) }
}

/** A few player tools dressed as Settings → Player buttons option [option] (0 Champagne, 1 Capsules, 2 Ticket, 3 Dock); [on] is switched on. */
@Composable
private fun Grid.Tools(option: Int, icons: List<ImageVector>, on: Int, modifier: Modifier) {
    val cream = Color(0xFFF6E7C8)
    val shape = when (option) { 1 -> CircleShape; 2 -> RoundedCornerShape(d(4)); 3 -> RoundedCornerShape(d(10)); else -> RoundedCornerShape(d(4)) }
    val group = when (option) {
        1 -> Modifier.clip(CircleShape).background(Color(0xD017140F)).border(d(0.7f), Jb.accent.copy(alpha = 0.3f), CircleShape).padding(d(2.5f))
        2 -> Modifier.clip(RoundedCornerShape(d(5))).background(Color(0xE01A160F)).border(d(0.7f), Jb.accent.copy(alpha = 0.45f), RoundedCornerShape(d(5)))
            .padding(horizontal = d(6), vertical = d(2.5f))
        3 -> Modifier.clip(RoundedCornerShape(d(9))).background(Color(0xC00E0C0A)).border(d(0.7f), Color(0x1FFFFFFF), RoundedCornerShape(d(9))).padding(horizontal = d(4), vertical = d(2.5f))
        else -> Modifier
    }
    Row(modifier.then(group), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(d(if (option == 2) 6 else 2))) {
        icons.forEachIndexed { i, ic ->
            if (option == 2 && i > 0) Box(Modifier.width(d(0.7f)).height(d(10)).background(Jb.accent.copy(alpha = 0.4f)))
            val lit = i == on
            val bg = when { !lit -> Color.Transparent; option == 1 -> Jb.accent.copy(alpha = 0.22f); else -> Jb.accent }
            val tint = when { !lit -> cream; option == 1 -> Jb.accent; option == 2 -> Jb.accent; else -> Jb.onAccent }
            Box(Modifier.size(d(18)).clip(if (option == 0) CircleShape else shape).background(if (option == 2) Color.Transparent else bg)
                .then(if (option == 2 && lit) Modifier.border(d(0.8f), Jb.accent, shape) else Modifier), contentAlignment = Alignment.Center) {
                Icon(ic, 9, tint = tint)
            }
        }
    }
}

@Composable
private fun Grid.ProgressBar(modifier: Modifier, done: Float = 0.38f) = Box(modifier.fillMaxWidth().height(d(2.5f)).clip(CircleShape).background(Color.White.copy(alpha = 0.25f))) {
    Box(Modifier.fillMaxHeight().fillMaxWidth(done).background(Jb.text))
}

@Composable
private fun Grid.Subtitle(scale: Float, box: Boolean, modifier: Modifier) = Text(
    "Where are we going?", modifier.then(if (box) Modifier.clip(RoundedCornerShape(d(3))).background(Color(0xD9000000)).padding(horizontal = d(6), vertical = d(2)) else Modifier),
    color = Color.White, fontSize = s(11 * scale), fontWeight = FontWeight.SemiBold, maxLines = 1,
    style = androidx.compose.ui.text.TextStyle(shadow = if (box) null else androidx.compose.ui.graphics.Shadow(Color.Black, blurRadius = 6f)),
)

@Composable
private fun Grid.draw(look: Look, option: Int, scene: Scene) = Box(Modifier.fillMaxSize()) {
    when (look) {
        Look.HomePosters -> HomePage(option, scene)
        Look.ReadyAlerts -> ReadyPicture(option == 1, scene)
        Look.FilmInfo -> {
            FilmPageBase(scene)
            FactsVariants(0f, false)
            androidx.compose.animation.Crossfade(option, Modifier.fillMaxSize(), animationSpec = androidx.compose.animation.core.tween(200), label = "quality") { QualityVariant(it, scene, true) }
            ChangesNote()
        }
        Look.Names -> HomePage(1, scene, names = option == 1)
        Look.Spoilers -> SpoilersPicture(option == 1, scene)
        Look.Motion -> MotionPicture(option == 1, scene)
        Look.Controls -> {
            Box(Modifier.fillMaxSize().background(Color(0x59070910)))
            val at = when (option) { 0 -> Alignment.Center; 1 -> Alignment.BottomStart; 2 -> Alignment.BottomCenter; else -> Alignment.BottomEnd }
            PlayButtons(Modifier.align(at).padding(start = d(14), end = d(14), bottom = if (option == 0) 0.dp else d(22)))
            ProgressBar(Modifier.align(Alignment.BottomCenter).padding(start = d(14), end = d(14), bottom = d(12)))
        }
        Look.Buttons -> {
            Box(Modifier.fillMaxSize().background(Color(0x59070910)))
            PlayButtons(Modifier.align(Alignment.Center))
            val top = listOf(JbIcons.sun, JbIcons.moon, JbIcons.info)
            val bottom = listOf(JbIcons.audio, JbIcons.subtitles, JbIcons.aspect, JbIcons.gear)
            if (option == 3) Tools(3, top + bottom, 1, Modifier.align(Alignment.BottomCenter).padding(bottom = d(6)))
            else {
                Tools(option, top, 1, Modifier.align(Alignment.TopEnd).padding(top = d(10), end = d(10)))
                Tools(option, bottom, -1, Modifier.align(Alignment.BottomEnd).padding(bottom = d(6), end = d(10)))
            }
            Box(Modifier.align(Alignment.BottomCenter).padding(start = d(14), end = d(14), bottom = d(32)).fillMaxWidth().height(d(2.5f)).clip(CircleShape).background(Color.White.copy(alpha = 0.25f))) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(0.38f).background(Jb.accent))
            }
        }
        Look.Skip -> {
            val secs = listOf(5, 10, 15, 20, 30).getOrElse(option) { 10 }
            Box(Modifier.fillMaxSize().background(Color(0x80050506)))
            Column(Modifier.align(Alignment.Center).padding(bottom = d(14)), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(JbIcons.forward, 22)
                    Label("$secs", 34, Modifier.padding(start = d(6)), weight = FontWeight.Bold)
                }
                Label("seconds each press", 8, color = Jb.textDim)
            }
            // how far one press jumps, out of a minute
            Box(Modifier.align(Alignment.BottomCenter).padding(start = d(14), end = d(14), bottom = d(12)).fillMaxWidth().height(d(3)).clip(CircleShape).background(Color.White.copy(alpha = 0.25f))) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(0.4f).background(Jb.text))
                Box(Modifier.fillMaxHeight().fillMaxWidth(0.4f + 0.6f * secs / 60f).background(Brush.horizontalGradient(listOf(Color.Transparent, Color(0xFF22C3E6)))))
            }
        }
        Look.Volume -> {
            Box(Modifier.fillMaxSize().background(Color(0x80050506)))
            Column(Modifier.align(Alignment.Center).width(d(200)), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(JbIcons.audio, 16)
                    Label(if (option == 1) "Up to 200%" else "Up to 100%", 12, Modifier.padding(start = d(6)), weight = FontWeight.Bold)
                }
                Box(Modifier.padding(top = d(10)).fillMaxWidth().height(d(6)).clip(CircleShape).background(Color.White.copy(alpha = 0.2f))) {
                    if (option == 1) Box(Modifier.fillMaxHeight().fillMaxWidth(0.8f).background(Brush.horizontalGradient(listOf(Jb.text, Jb.text, Color(0xFFFF8A3D)))))
                    else Box(Modifier.fillMaxHeight().fillMaxWidth(0.5f).background(Jb.text))
                    Box(Modifier.fillMaxHeight().width(d(1.5f)).offset(x = d(99)).background(Jb.bg))
                }
                Row(Modifier.fillMaxWidth().padding(top = d(3))) {
                    Label("0", 6.5f, color = Jb.textFaint); Box(Modifier.weight(1f)); Label("100%", 6.5f, color = Jb.textFaint); Box(Modifier.weight(1f))
                    Label(if (option == 1) "200%" else "", 6.5f, color = Jb.textFaint)
                }
            }
        }
        Look.SubSize -> Subtitle(listOf(0.8f, 1f, 1.4f).getOrElse(option) { 1f }, false, Modifier.align(Alignment.BottomCenter).padding(bottom = d(16)))
        Look.SubBox -> Subtitle(1f, option == 1, Modifier.align(Alignment.BottomCenter).padding(bottom = d(16)))
        Look.Surround -> {
            Box(Modifier.fillMaxSize().background(Color(0xB3050506)))
            val lit = Color(0xFFFFC24A)
            // the TV on top, the soundbar under it; whichever makes the surround sound gets the waves
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(d(120), d(68)).clip(RoundedCornerShape(d(4))).border(d(1.5f), Jb.text.copy(alpha = 0.8f), RoundedCornerShape(d(4))), contentAlignment = Alignment.Center) {
                    Label(if (option == 1) "Dolby · DTS  →" else "TV turns it into plain sound", 7, color = if (option == 1) lit else Jb.textDim)
                }
                Box(Modifier.padding(top = d(8)).size(d(140), d(12)).clip(CircleShape).background(if (option == 1) lit else Color.White.copy(alpha = 0.25f)))
            }
            Canvas(Modifier.fillMaxSize()) {
                // sound waves spreading out from both ends of the soundbar
                val cx = size.width / 2; val cy = size.height / 2 + 38 * u * density
                if (option == 1) for (i in 1..3) for (start in listOf(-30f, 150f)) {
                    val r = (66f + 10f * i) * u * density
                    drawArc(lit.copy(alpha = 0.9f - i * 0.25f), start, 60f, false, Offset(cx - r, cy - r), Size(2 * r, 2 * r), style = Stroke(1.4f * u * density))
                }
            }
            Label(if (option == 1) "Full surround from the soundbar" else "Plain sound, works everywhere", 8,
                Modifier.align(Alignment.BottomCenter).padding(bottom = d(8)), color = Jb.textDim)
        }
    }
}

/** Home's rows in [order], rising from the foot of the picture, the one at [lit] picked out in champagne. */
@Composable
internal fun HomeRowsPicture(order: List<app.sykino.client.data.Settings.HomeRowKind>, lit: Int, scene: Scene, modifier: Modifier = Modifier, corner: Dp = 0.dp) =
    PictureFrame(scene, modifier, corner) { Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Transparent, 0.22f to Color(0x99070910), 1f to Color(0xF0070910))))
        TopTabs()
        val champagne = Color(0xFFE8C27E)
        Column(Modifier.align(Alignment.BottomStart).padding(start = d(12), bottom = d(8)), verticalArrangement = Arrangement.spacedBy(d(3))) {
            order.forEachIndexed { i, kind ->
                val on = i == lit
                Column {
                    Label(kind.label, 6, color = if (on) champagne else Jb.textDim)
                    Row(Modifier.padding(top = d(1.5f)), horizontalArrangement = Arrangement.spacedBy(d(4))) {
                        repeat(7) { n ->
                            FilmBit(scene, n + i * 2, Modifier.size(d(34), d(14)).clip(RoundedCornerShape(d(2.5f))).background(Jb.surfaceHi)
                                .then(if (on && n == 0) Modifier.border(d(1), champagne, RoundedCornerShape(d(2.5f))) else Modifier), wide = true)
                        }
                    }
                }
            }
        }
    } }

/** Home's top bar, small: Home, Movies and Series at the top left, Home lit. */
@Composable
private fun Grid.TopTabs() = Row(Modifier.padding(start = d(12), top = d(8)), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(d(9))) {
    listOf("Home", "Movies", "Series").forEachIndexed { i, t -> Label(t, 6, color = if (i == 0) Jb.text else Jb.textFaint) }
}

/**
 * Beautify: On, a twinkling night sky with a warm glow, and the lit poster rising on its
 * shadow with a trail behind it (this one always moves, to show what On looks like); Off, the same
 * posters flat and still on a plain dark backdrop. The words say it's more than movement: skies, glows,
 * pictures behind pages and how often Home's banner changes.
 */
@Composable
private fun Grid.MotionPicture(on: Boolean, scene: Scene) = Box(Modifier.fillMaxSize()) {
    Box(Modifier.fillMaxSize().background(Color(if (on) 0x99050506 else 0xF20B0B0E)))
    if (on) {
        val clock = androidx.compose.animation.core.rememberInfiniteTransition(label = "motion")
        val t by clock.animateFloat(0f, 1f, androidx.compose.animation.core.infiniteRepeatable(
            androidx.compose.animation.core.tween(4000, easing = androidx.compose.animation.core.LinearEasing)), label = "t")
        val stars = androidx.compose.runtime.remember { val r = java.util.Random(11); List(34) { floatArrayOf(r.nextFloat(), r.nextFloat() * 0.62f, r.nextFloat(), 0.6f + r.nextFloat() * 1.2f) } }
        Canvas(Modifier.fillMaxSize()) {
            val glow = Offset(size.width * 0.8f, size.height * 0.1f)
            drawCircle(Brush.radialGradient(listOf(Jb.gold.copy(alpha = 0.45f), Jb.lens.copy(alpha = 0.12f), Color.Transparent), glow, size.width * 0.55f), size.width * 0.55f, glow)
            val tau = 2f * kotlin.math.PI.toFloat()
            for (st in stars) {
                val a = 0.25f + 0.75f * (0.5f + 0.5f * kotlin.math.sin((t * (1f + st[2]) + st[2]) * tau))
                drawCircle(Color.White, st[3] * size.width / 300f, Offset(st[0] * size.width, st[1] * size.height), alpha = a)
            }
            // a shooting star now and then
            if (t in 0.1f..0.35f) {
                val m = (t - 0.1f) / 0.25f
                val from = Offset(size.width * 0.62f, size.height * 0.06f)
                val to = Offset(size.width * 0.34f, size.height * 0.3f)
                val head = from + (to - from) * m
                val tail = from + (to - from) * (m - 0.3f).coerceAtLeast(0f)
                drawLine(Brush.linearGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.8f)), tail, head), tail, head, strokeWidth = size.width / 220f)
            }
        }
    }
    // three posters; the middle one is picked (its rise read only while drawing, not built again every frame)
    val rise = if (on) {
        val clock = androidx.compose.animation.core.rememberInfiniteTransition(label = "rise")
        clock.animateFloat(0.55f, 1f, androidx.compose.animation.core.infiniteRepeatable(
            androidx.compose.animation.core.tween(1600, easing = androidx.compose.animation.core.FastOutSlowInEasing),
            androidx.compose.animation.core.RepeatMode.Reverse), label = "rise")
    } else null
    Row(Modifier.align(Alignment.Center).padding(bottom = d(26)), horizontalArrangement = Arrangement.spacedBy(d(10)), verticalAlignment = Alignment.Bottom) {
        repeat(3) { i ->
            val lit = i == 1
            val shape = RoundedCornerShape(d(5))
            Box {
                // the trail it rises on, left behind underneath
                if (lit && on) listOf(5 to 0.14f, 2.5f to 0.3f).forEach { (y, a) ->
                    Box(Modifier.size(d(46), d(68)).offset(y = d(y)).alpha(a).clip(shape).background(Brush.verticalGradient(listOf(Jb.gold, Jb.lens))))
                }
                Box(Modifier.size(d(46), d(68))
                    .graphicsLayer {
                        if (lit && rise != null) {
                            val k = rise.value
                            translationY = -k * 7f * size.height / 68f; val z = 1f + 0.07f * k; scaleX = z; scaleY = z
                            shadowElevation = 16f * k * size.height / 68f; this.shape = shape; clip = false
                        }
                    }
                    .clip(shape)
                    .then(if (lit) Modifier.border(d(1.5f), Jb.focus, shape) else Modifier)) {
                    FilmBit(scene, i, Modifier.fillMaxSize())
                    if (scene.picture == null && scene.posters.isEmpty()) Box(Modifier.fillMaxSize().background(
                        Brush.linearGradient(listOf(listOf(Jb.lens, Jb.gold, Color(0xFF3D8BFF))[i].copy(alpha = 0.35f), Color.Transparent))))
                }
            }
        }
    }
    Column(Modifier.align(Alignment.BottomCenter).padding(bottom = d(9)), horizontalAlignment = Alignment.CenterHorizontally) {
        Label(if (on) "Sykino at its prettiest" else "Plain, calm and light", 9)
        Label(if (on) "Starry skies, glows, rising posters, a banner every 10 s" else "Plain backdrops, still posters, a banner every 30 s",
            6.5f, Modifier.padding(top = d(2)), weight = FontWeight.Medium, color = Jb.textDim)
    }
}


private val champagne = Color(0xFFE8C27E)

/** Puts [content] at ([x], [y]) on the grid. */
@Composable
private fun Grid.At(x: Number, y: Number, modifier: Modifier = Modifier, content: @Composable () -> Unit) =
    Box(modifier.offset(d(x), d(y))) { content() }

/** A softly pulsing champagne outline round the part of the picture that the setting changes. */
@Composable
private fun Grid.Changes(on: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val a = endless(0.4f, 1f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(1100), androidx.compose.animation.core.RepeatMode.Reverse),
        still = 0.9f, label = "changes")
    val line = d(1.1f); val corner = d(5)
    Box(modifier.then(if (on) Modifier.androidxDrawOutline(a, line, corner) else Modifier).padding(d(3))) { content() }
}

private fun Modifier.androidxDrawOutline(a: androidx.compose.runtime.State<Float>, line: Dp, corner: Dp) = this.drawBehind {
    drawRoundRect(champagne.copy(alpha = a.value), cornerRadius = androidx.compose.ui.geometry.CornerRadius(corner.toPx()), style = Stroke(line.toPx()))
}

/** What the outline means, under every film page picture. */
@Composable
private fun Grid.ChangesNote() = Row(Modifier.fillMaxSize().padding(end = d(10), bottom = d(5)), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.Bottom) {
    Box(Modifier.size(d(7)).border(d(1), champagne, RoundedCornerShape(d(2))))
    Label("The outlined part changes", 6, Modifier.padding(start = d(4)), weight = FontWeight.Medium, color = champagne)
}

/**
 * A whole film page, small: the film's picture fading into the page, its name, play and list buttons and a few
 * lines about it. What a setting changes is drawn on top of this, outlined.
 */
@Composable
private fun Grid.FilmPageBase(scene: Scene, shift: Float = 0f) = Box(Modifier.fillMaxSize()) {
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Transparent, 0.32f to Color(0x66070910), 0.62f to Color(0xF2070910), 1f to Color(0xFF070910))))
    Box(Modifier.offset(d(10), d(9)).size(d(16)).clip(CircleShape).background(Color(0x66000000)), contentAlignment = Alignment.Center) { Icon(JbIcons.back, 9) }
    At(14, 58) {
        Column {
            Label(scene.film, 15, weight = FontWeight.Bold)
            Label(if (scene.picture == null) "2008 · 10 min · Animation" else scene.meta.ifEmpty { "2h 18m · 12" }, 6.5f, Modifier.padding(top = d(2)), color = Jb.textDim)
        }
    }
    // Play, Watch party, Watched and Favorite; [shift] opens a gap after Watch party for the About button
    At(14, 106) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.padding(end = d(6)).clip(CircleShape).background(Jb.text).padding(horizontal = d(11), vertical = d(4.5f)), verticalAlignment = Alignment.CenterVertically) {
                Icon(JbIcons.play, 8, tint = Jb.bg); Label("Play", 8, Modifier.padding(start = d(3)), color = Jb.bg, weight = FontWeight.Bold)
            }
            listOf(JbIcons.people, null, JbIcons.check, JbIcons.heart).forEach { ic ->
                if (ic == null) Box(Modifier.width(d(23 * shift)))
                else Box(Modifier.padding(end = d(6)).size(d(17)).clip(CircleShape).background(Color.White.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) { Icon(ic, 8) }
            }
        }
    }
    // the story, as lines of text
    At(14, 128) {
        Column(verticalArrangement = Arrangement.spacedBy(d(4))) {
            listOf(0.92f, 0.86f, 0.55f).forEach { Box(Modifier.width(d(272 * it)).height(d(3f)).clip(CircleShape).background(Color.White.copy(alpha = 0.16f))) }
        }
    }
}

/** How the page shows 4K, Dolby and the languages: option 0 Labels, 1 List, 2 Glass, 3 Badges. */
@Composable
private fun Grid.QualityVariant(option: Int, scene: Scene, on: Boolean) = Box(Modifier.fillMaxSize()) {
    when (option) {
        0 -> At(11, 85) { Changes(on) { Row(horizontalArrangement = Arrangement.spacedBy(d(3))) { listOf("4K", "Dolby Vision", "Atmos", "English").forEach { Tag(it) } } } }
        1, 2 -> At(168, 56) {
            Changes(on) {
                Column(
                    Modifier.width(d(112)).then(if (option == 2) Modifier.clip(RoundedCornerShape(d(6))).background(Color(0x9905070C)).padding(horizontal = d(8), vertical = d(3)) else Modifier),
                ) {
                    listOf("Picture" to "4K · Dolby Vision", "Sound" to "English · Atmos", "Subtitles" to "English").forEachIndexed { i, (k, v) ->
                        if (i > 0 && option == 1) Box(Modifier.fillMaxWidth().height(d(0.6f)).background(Color.White.copy(alpha = 0.22f)))
                        Row(Modifier.padding(vertical = d(3))) {
                            Label(k, 6.5f, Modifier.width(d(36)), weight = FontWeight.Normal, color = Jb.textFaint)
                            Label(v, 6.5f, weight = FontWeight.Normal)
                        }
                    }
                }
            }
        }
        else -> At(196, 8) {
            Changes(on) {
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(d(3))) {
                    listOf("4K ULTRA HD", "DOLBY VISION", "DOLBY ATMOS").forEach {
                        Label(it, 6.5f, Modifier.clip(RoundedCornerShape(d(4))).background(Color(0xB8080809)).padding(horizontal = d(5), vertical = d(2.5f)), weight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

/**
 * Where the director and writers are: a More info link under the story ([slide] 0), or an About button, just the
 * info icon, between Watch party and Watched ([slide] 1). The two trade places as [slide] moves.
 */
@Composable
private fun Grid.FactsVariants(slide: Float, on: Boolean) = Box(Modifier.fillMaxSize()) {
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - slide }) { At(11, 149) { Changes(on) { Label("More info  ▾", 8, weight = FontWeight.Bold, color = champagne) } } }
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = slide }) {
        At(88, 103) { Changes(on) { Box(Modifier.size(d(17)).clip(CircleShape).background(Color.White.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) { Icon(JbIcons.info, 8) } } }
    }
}

/**
 * Home with two rows of films, drawn for Settings → Home posters: option 0 wide pictures, 1 upright posters.
 * Switching glides the tiles from one shape to the other.
 */
@Composable
private fun Grid.HomePage(option: Int, scene: Scene, names: Boolean = false) = Box(Modifier.fillMaxSize()) {
    val shown by androidx.compose.animation.core.animateFloatAsState(if (names) 1f else 0f, motion(androidx.compose.animation.core.tween(300)), label = "names")
    val titles = when { scene.names.size >= 7 -> scene.names; scene.picture == null -> listOf(scene.film, "Frank", "The meadow", "Rinky", "Gimera", "The bird", "Night"); else -> listOf(scene.film, "Heat", "Up", "Alien", "Dune", "Arrival", "Jaws") }
    val up by androidx.compose.animation.core.animateFloatAsState(option.toFloat(), motion(androidx.compose.animation.core.tween(460,
        easing = androidx.compose.animation.core.CubicBezierEasing(0.2f, 0.8f, 0.3f, 1f))), label = "posters")
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color(0x33070910), 0.34f to Color(0xCC070910), 0.58f to Color(0xF2070910), 1f to Color(0xFF070910))))
    TopTabs()
    // the banner
    At(12, 22) {
        Column {
            Label(scene.film, 12, weight = FontWeight.Bold)
            Label(if (scene.picture == null) "2008 · 10 min · Animation" else scene.meta.ifEmpty { "2h 18m · 12" }, 6.5f, Modifier.padding(top = d(1)), color = Jb.textDim)
            Row(Modifier.padding(top = d(4)).clip(CircleShape).background(Jb.text).padding(horizontal = d(9), vertical = d(3)), verticalAlignment = Alignment.CenterVertically) {
                Icon(JbIcons.play, 7, tint = Jb.bg); Label("Play", 7, Modifier.padding(start = d(3)), color = Jb.bg, weight = FontWeight.Bold)
            }
        }
    }
    // the rows run off the bottom, like Home does
    At(12, 72) {
        Column(verticalArrangement = Arrangement.spacedBy(d(7))) {
            listOf("Continue watching", "Top new releases").forEachIndexed { r, title ->
                Column {
                    Label(title, 7.5f, color = Jb.text)
                    Row(Modifier.padding(top = d(3)), horizontalArrangement = Arrangement.spacedBy(d(6))) {
                        repeat(7) { n ->
                          Column(Modifier.width(d(androidx.compose.ui.util.lerp(62f, 40f, up)))) {
                            Box(Modifier.size(d(androidx.compose.ui.util.lerp(62f, 40f, up)), d(androidx.compose.ui.util.lerp(35f, 60f, up))).clip(RoundedCornerShape(d(4))).background(Jb.surfaceHi)) {
                                FilmBit(scene, n + r * 3, Modifier.fillMaxSize().graphicsLayer { alpha = 1f - up }, wide = true)
                                FilmBit(scene, n + r * 3, Modifier.fillMaxSize().graphicsLayer { alpha = up })
                                // what you were in the middle of shows how far you got
                                if (r == 0 && n < 3) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(0.35f + 0.2f * n).height(d(2)).background(champagne))
                            }
                            if (shown > 0.01f) Box(Modifier.fillMaxWidth().height(d(9 * shown)).graphicsLayer { alpha = shown; clip = true }) {
                                Label(titles[(n + r * 3) % titles.size], 6, Modifier.padding(top = d(2.5f)), weight = FontWeight.Medium)
                            }
                          }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Ready alerts: the story in one picture. A film is asked for, it downloads, and (On) a message pops up
 * when it's ready, with a notification on phones too; Off: nothing comes, you'd look in Requests yourself.
 */
/** A show's row of episodes: the first one watched; with [on] the two after it blurred, their stories gone. */
@Composable
private fun Grid.SpoilersPicture(on: Boolean, scene: Scene) = Box(Modifier.fillMaxSize()) {
    Box(Modifier.fillMaxSize().background(Color(0xB8070910)))
    Row(Modifier.align(Alignment.BottomStart).padding(start = d(14), bottom = d(14)), horizontalArrangement = Arrangement.spacedBy(d(8))) {
        listOf("Pilot", "The Storm", "Endgame").forEachIndexed { i, name ->
            val veiled = on && i > 0
            Column(Modifier.width(d(96))) {
                Box(Modifier.fillMaxWidth().height(d(54)).clip(RoundedCornerShape(d(5))).background(Jb.surface)) {
                    FilmBit(scene, i + 2, Modifier.fillMaxSize().then(if (veiled) Modifier.blur(d(6)) else Modifier), wide = true)
                    if (veiled) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)), contentAlignment = Alignment.Center) {
                        Icon(JbIcons.eyeOff, 14, tint = Color.White.copy(alpha = 0.8f))
                    }
                    if (i == 0) Label("✓", 6, Modifier.align(Alignment.TopEnd).padding(d(3)).clip(CircleShape).background(Jb.accent)
                        .padding(horizontal = d(3)), color = Jb.onAccent, weight = FontWeight.Bold)
                }
                Label("${i + 1}. $name", 7, Modifier.padding(top = d(4)))
                // the story, two lines of it, or nothing
                if (!veiled) repeat(2) { l ->
                    Box(Modifier.padding(top = d(3)).fillMaxWidth(if (l == 0) 0.95f else 0.6f).height(d(2.5f)).clip(CircleShape).background(Jb.textFaint.copy(alpha = 0.6f)))
                }
            }
        }
    }
}

@Composable
private fun Grid.ReadyPicture(on: Boolean, scene: Scene) = Box(Modifier.fillMaxSize()) {
    Box(Modifier.fillMaxSize().background(Color(0xB8070910)))
    val green = Color(0xFF3DDC84)
    // the three steps, the last one lit when you're told
    Row(Modifier.align(Alignment.TopCenter).padding(top = d(12)), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(d(5))) {
        listOf("You ask for a film", "It downloads", "Ready to watch").forEachIndexed { i, t ->
            if (i > 0) Icon(JbIcons.chevron, 7, tint = Jb.textFaint)
            val last = i == 2
            Row(
                Modifier.clip(CircleShape).background(if (last && on) green.copy(alpha = 0.2f) else Color.White.copy(alpha = 0.08f))
                    .then(if (last && on) Modifier.border(d(0.8f), green.copy(alpha = 0.7f), CircleShape) else Modifier)
                    .padding(horizontal = d(7), vertical = d(3.5f)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Label("${i + 1}", 6.5f, Modifier.padding(end = d(4)), color = if (last && on) green else Jb.textFaint, weight = FontWeight.Bold)
                Label(t, 6.5f, color = if (last && !on) Jb.textFaint else Jb.text)
            }
        }
    }
    // the message: it drops in from the top, the bell rings
    val clock = endless(0f, 1f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(4200, easing = androidx.compose.animation.core.LinearEasing)),
        still = 0.6f, label = "alert")
    Box(Modifier.align(Alignment.Center).padding(top = d(4)).graphicsLayer {
        val t = clock.value
        val k = if (!on) 0.22f else androidx.compose.animation.core.CubicBezierEasing(0.2f, 0.9f, 0.3f, 1f).transform((t / 0.16f).coerceIn(0f, 1f)) *
            (1f - ((t - 0.9f) / 0.1f).coerceIn(0f, 1f))
        alpha = if (on) k else 0.22f
        translationY = if (on) (1f - k) * -16f * u * density else 0f
    }) {
        Row(
            Modifier.width(d(230)).clip(RoundedCornerShape(d(10))).background(Color(0xF0161820)).border(d(0.8f), champagne.copy(alpha = 0.5f), RoundedCornerShape(d(10))).padding(d(8)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilmBit(scene, 0, Modifier.size(d(30), d(45)).clip(RoundedCornerShape(d(4))).background(Jb.surfaceHi))
            Column(Modifier.weight(1f).padding(start = d(8))) {
                Label("READY TO WATCH", 5.5f, Modifier.clip(CircleShape).background(green.copy(alpha = 0.18f)).padding(horizontal = d(4), vertical = d(1.5f)), color = green, weight = FontWeight.Bold)
                Label(scene.film, 10, Modifier.padding(top = d(3)), weight = FontWeight.Bold)
                Label("is ready for you", 6.5f, color = Jb.textDim)
                Row(Modifier.padding(top = d(4)).clip(CircleShape).background(champagne).padding(horizontal = d(8), vertical = d(2.5f)), verticalAlignment = Alignment.CenterVertically) {
                    Icon(JbIcons.play, 6.5f, tint = Jb.onAccent); Label("Watch now", 6.5f, Modifier.padding(start = d(3)), color = Jb.onAccent, weight = FontWeight.Bold)
                }
            }
            Box(Modifier.size(d(26)), contentAlignment = Alignment.Center) {
                Box(Modifier.size(d(24)).clip(CircleShape).background(champagne.copy(alpha = 0.16f)))
                Icon(JbIcons.bell, 12, Modifier.graphicsLayer { rotationZ = if (on) kotlin.math.sin(clock.value * 60f) * 12f * (1f - clock.value) else 0f }, tint = champagne)
            }
        }
    }
    if (!on) Label("Nothing pops up. You'd look in Requests yourself.", 8, Modifier.align(Alignment.Center).padding(top = d(78)), color = Jb.textDim)
    // where it reaches you
    Row(Modifier.align(Alignment.BottomCenter).padding(bottom = d(10)), horizontalArrangement = Arrangement.spacedBy(d(7))) {
        listOf(JbIcons.message to "In Sykino: a message pops up", JbIcons.bell to "On phones: also a notification").forEach { (ic, t) ->
            Row(
                Modifier.graphicsLayer { alpha = if (on) 1f else 0.3f }.clip(CircleShape).background(Color.White.copy(alpha = 0.1f)).padding(horizontal = d(7), vertical = d(3.5f)),
                verticalAlignment = Alignment.CenterVertically,
            ) { Icon(ic, 7.5f, tint = champagne); Label(t, 6.2f, Modifier.padding(start = d(4))) }
        }
    }
}

/**
 * Party chat over a film: a few lines in [corner], at [size], as clear as [show] (Settings.ChatShow's order); with [on]
 * false, or shown Off, only the chat button up top (chat stays in its panel), or nothing at all.
 */
@Composable
internal fun ChatPicture(on: Boolean, show: Int, corner: Int, size: Int, scene: Scene, modifier: Modifier = Modifier, frame: Dp = 0.dp) =
    PictureFrame(scene, modifier, frame) {
        Box(Modifier.fillMaxSize()) {
            Subtitle(1f, false, Modifier.align(Alignment.BottomCenter).padding(bottom = d(14)))
            if (on) Box(Modifier.align(Alignment.TopEnd).padding(d(8)).size(d(18)).clip(CircleShape).background(Color.White.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center) { Icon(JbIcons.message, 10) }
            val alpha = listOf(0f, 0.45f, 0.7f, 0.95f)[show.coerceIn(0, 3)]
            if (on && alpha > 0f) {
                val top = corner < 2
                val left = corner % 2 == 0
                val k = listOf(0.8f, 1f, 1.3f)[size.coerceIn(0, 2)]
                Column(
                    Modifier.align(if (top) { if (left) Alignment.TopStart else Alignment.TopEnd } else { if (left) Alignment.BottomStart else Alignment.BottomEnd })
                        .padding(start = d(12), end = d(12), top = d(if (top) 32 else 0), bottom = d(if (top) 0 else 12)).graphicsLayer { this.alpha = alpha },
                    verticalArrangement = Arrangement.spacedBy(d(3)), horizontalAlignment = if (left) Alignment.Start else Alignment.End,
                ) {
                    listOf("Mia" to "this part!!", "Alex" to "told you", "Sam" to "brb, popcorn").forEach { (who, t) ->
                        Row(Modifier.clip(RoundedCornerShape(d(4))).background(Color.Black.copy(alpha = 0.5f)).padding(horizontal = d(5), vertical = d(2.5f))) {
                            Label(who, 6.5f * k, color = Jb.accent, weight = FontWeight.Bold)
                            Label("  $t", 6.5f * k, weight = FontWeight.Medium)
                        }
                    }
                }
            }
        }
    }
