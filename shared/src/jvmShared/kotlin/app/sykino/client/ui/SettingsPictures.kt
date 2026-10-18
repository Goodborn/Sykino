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
import androidx.compose.ui.draw.clip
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
internal enum class Look { FilmInfo, FilmFacts, Names, Motion, Controls, Buttons, Skip, Volume, SubSize, SubBox, Surround, RoomStyle, RoomShare }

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

/** A room card as the home screen shows it, in the given look. */
@Composable
private fun Grid.RoomCard(style: Int, line: String, modifier: Modifier) = Box(modifier) {
    val veil = Color(0xFF08080A)
    @Composable fun Host(m: Modifier) = Row(m, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(d(5)).clip(CircleShape).background(Color(0xFF3DDC84)))
        Label("Sam's party", 8, Modifier.padding(start = d(4)), weight = FontWeight.Medium, color = Color(0xFFD3D9E6))
    }
    when (style) {
        // the poster card draws itself in PartyHome; this is only its chip
        0 -> Row(Modifier.align(Alignment.TopStart).padding(d(7)).clip(CircleShape).background(Color(0xB30A0B10))
            .padding(horizontal = d(6), vertical = d(3)), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(d(5)).clip(CircleShape).background(Color(0xFF3DDC84)))
            Label("Live", 8, Modifier.padding(start = d(4)), color = Color(0xFFE9EDF5))
        }
        3 -> {
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(d(28)).background(veil.copy(alpha = 0.8f)))
            Label(line, 11, Modifier.align(Alignment.BottomStart).padding(start = d(10), end = d(110), bottom = d(8)))
            Host(Modifier.align(Alignment.BottomEnd).padding(end = d(10), bottom = d(9)))
        }
        else -> {
            Box(Modifier.fillMaxSize().background(veil.copy(alpha = if (style == 2) 0.55f else 0.3f)))
            Label(line, if (style == 2) 13 else 15, Modifier.align(Alignment.Center).padding(horizontal = d(14)))
            if (style == 2) Host(Modifier.align(Alignment.BottomEnd).padding(end = d(10), bottom = d(9)))
            else Host(Modifier.align(Alignment.BottomEnd).padding(end = d(9), bottom = d(9))
                .clip(CircleShape).background(veil.copy(alpha = 0.78f)).padding(horizontal = d(7), vertical = d(3)))
        }
    }
}

@Composable
private fun Grid.draw(look: Look, option: Int, scene: Scene) = Box(Modifier.fillMaxSize()) {
    when (look) {
        Look.FilmInfo -> {
            val bottom = when (option) { 0 -> 34; 3 -> 14; else -> 58 }
            Box(Modifier.align(Alignment.BottomStart)) { FilmTitle(scene, bottom) }
            when (option) {
                0 -> Row(Modifier.align(Alignment.BottomStart).padding(start = d(14), bottom = d(16)), horizontalArrangement = Arrangement.spacedBy(d(3))) {
                    listOf("4K", "Dolby Vision", "Atmos", "English").forEach { Tag(it) }
                }
                1, 2 -> Column(
                    Modifier.align(Alignment.BottomStart).padding(start = d(14), bottom = d(8)).width(d(170))
                        .then(if (option == 2) Modifier.clip(RoundedCornerShape(d(6))).background(Color(0x9905070C)).padding(horizontal = d(8), vertical = d(3)) else Modifier),
                ) {
                    listOf("Picture" to "4K · Dolby Vision", "Sound" to "English · Atmos", "Subtitles" to "English").forEachIndexed { i, (k, v) ->
                        if (i > 0 && option == 1) Box(Modifier.fillMaxWidth().height(d(0.6f)).background(Color.White.copy(alpha = 0.22f)))
                        Row(Modifier.padding(vertical = d(3))) {
                            Label(k, 7, Modifier.width(d(40)), weight = FontWeight.Normal, color = Jb.textFaint)
                            Label(v, 7, weight = FontWeight.Normal)
                        }
                    }
                }
                else -> Column(Modifier.align(Alignment.TopEnd).padding(d(10)), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(d(3))) {
                    listOf("4K ULTRA HD", "DOLBY VISION", "DOLBY ATMOS").forEach {
                        Label(it, 6.5f, Modifier.clip(RoundedCornerShape(d(4))).background(Color(0xB8080809)).padding(horizontal = d(5), vertical = d(2.5f)), weight = FontWeight.Bold)
                    }
                }
            }
        }
        Look.FilmFacts -> {
            Box(Modifier.align(Alignment.BottomStart)) { FilmTitle(scene, 34) }
            if (option == 0) Label("More info  ▾", 9, Modifier.align(Alignment.BottomStart).padding(start = d(14), bottom = d(14)), weight = FontWeight.Bold, color = Jb.accent)
            else Row(
                Modifier.align(Alignment.BottomStart).padding(start = d(14), bottom = d(11)).clip(CircleShape).background(Color.White.copy(alpha = 0.16f))
                    .padding(horizontal = d(8), vertical = d(4)), verticalAlignment = Alignment.CenterVertically,
            ) { Icon(JbIcons.info, 9); Label("About this film", 8, Modifier.padding(start = d(4))) }
        }
        Look.Names -> {
            Box(Modifier.fillMaxSize().background(Color(0x99070910)))
            Row(Modifier.align(Alignment.Center), horizontalArrangement = Arrangement.spacedBy(d(9))) {
                repeat(4) { i ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        FilmBit(scene, i, Modifier.size(d(52), d(78)).clip(RoundedCornerShape(d(5))).background(
                            Brush.linearGradient(listOf(listOf(Jb.lens, Jb.gold, Color(0xFF3D8BFF), Color(0xFF18B981))[i].copy(alpha = 0.7f), Color(0xFF1A2238)))))
                        val names = when { scene.names.size >= 4 -> scene.names; scene.picture == null -> listOf(scene.film, "Frank", "The meadow", "Rinky"); else -> listOf(scene.film, "Heat", "Up", "Alien") }
                        if (option == 1) Label(names[i], 7, Modifier.padding(top = d(4)).width(d(52)), weight = FontWeight.Medium)
                    }
                }
            }
        }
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
        Look.RoomStyle -> RoomCard(option, scene.film, Modifier.fillMaxSize())
        Look.RoomShare -> RoomCard(1, if (option == 1) scene.film else "Watch party", Modifier.fillMaxSize())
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
 * Home as it will look with watch parties: the banner and the rows, two party cards just above
 * Continue watching at the right (where Home puts them), in the
 * card look [style], named after the film when [share] is on. Drawn on a 300-wide grid like the rest.
 */
@Composable
internal fun PartyHomePicture(style: Int, share: Boolean, scene: Scene, modifier: Modifier = Modifier, corner: Dp = 14.dp) =
    PictureFrame(scene, modifier, corner) { PartyHome(style, share, scene) }

@Composable
private fun Grid.PartyHome(style: Int, share: Boolean, scene: Scene) = Box(Modifier.fillMaxSize()) {
    val line = if (share) scene.film else "Watch party"
    val lit = Color(0xFFE8C27E)
    @Composable fun Card(w: Number, h: Number, round: Number, edge: Color, stroke: Float) = Box(Modifier.size(d(w), d(h)).clip(RoundedCornerShape(d(round))).background(Jb.surfaceHi)
        .border(d(stroke), edge, RoundedCornerShape(d(round)))) {
        ScenePicture(scene, Modifier.fillMaxSize())
        // the card drawn at its own scale, as a whole room card shrunk to this size
        with(Grid(u * w.toFloat() / 150f, fontScale)) { RoomCard(style, line, Modifier.fillMaxSize()) }
    }
    @Composable fun Party(w: Number, h: Number) =
        if (style != 0) Card(w, h, 4, lit, 1.2f)
        // the poster card: a small dark glass card, the film's poster (its name on it) and whose party it is under it
        else Column(Modifier.width(d(32)).clip(RoundedCornerShape(d(4))).background(Color(0xE00B0C12))
            .border(d(0.5f), Color.White.copy(alpha = 0.14f), RoundedCornerShape(d(4))).padding(d(1.5f))) {
            Box(Modifier.fillMaxWidth().height(d(44)).clip(RoundedCornerShape(d(3)))) {
                FilmBit(scene, 1, Modifier.fillMaxSize())
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.4f), 0.3f to Color.Transparent,
                    0.6f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.85f))))
                Row(Modifier.align(Alignment.TopStart).padding(d(2)).clip(CircleShape).background(Color(0xB30A0B10))
                    .padding(horizontal = d(2), vertical = d(1)), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(d(2)).clip(CircleShape).background(Color(0xFF3DDC84)))
                    Label("Live", 3f, Modifier.padding(start = d(1.2f)), color = Color(0xFFE9EDF5))
                }
                Label(line, 4f, Modifier.align(Alignment.BottomStart).padding(horizontal = d(2.5f), vertical = d(2.5f)), weight = FontWeight.Bold)
            }
            Row(Modifier.padding(d(1.5f)), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(d(6)).clip(CircleShape).background(Color(0xFF2FBF8F)))
                Column(Modifier.padding(start = d(2))) {
                    Label("Sam", 3.4f)
                    Label("Watch party", 2.8f, color = Jb.textDim, weight = FontWeight.Medium)
                }
            }
        }
    // Home's banner is the picture itself: the film's name and buttons on it, the rows darkening its foot
    Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(Jb.bg.copy(alpha = 0.55f), Color.Transparent))))
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Transparent, 0.55f to Color.Transparent, 1f to Color(0xE6070910))))
    TopTabs()
    Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(bottom = d(8))) {
        Column(Modifier.padding(start = d(12))) {
            Label(scene.film, 12, weight = FontWeight.Bold, modifier = Modifier.width(d(130)))
            Row(Modifier.padding(top = d(5)), horizontalArrangement = Arrangement.spacedBy(d(4))) {
                Box(Modifier.size(d(34), d(11)).clip(CircleShape).background(Jb.text), contentAlignment = Alignment.Center) { Label("Play", 5.5f, color = Jb.bg) }
                Box(Modifier.size(d(36), d(11)).clip(CircleShape).background(Color.White.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) { Label("More info", 5.5f) }
            }
        }
        // at the right, just over Continue watching; two of them, so smaller, as Home does
        Row(Modifier.align(Alignment.End).padding(end = d(12), top = d(4)), horizontalArrangement = Arrangement.spacedBy(d(5))) { repeat(2) { Party(88, 34) } }
        Column(Modifier.padding(start = d(12), top = d(4))) {
            Label("Continue watching", 6.5f, color = Jb.textDim)
            Row(Modifier.padding(top = d(3)), horizontalArrangement = Arrangement.spacedBy(d(5))) {
                repeat(6) { i -> FilmBit(scene, i, Modifier.size(d(52), d(30)).clip(RoundedCornerShape(d(3))).background(Color(0xFF2B3552)), wide = true) }
            }
        }
    }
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
