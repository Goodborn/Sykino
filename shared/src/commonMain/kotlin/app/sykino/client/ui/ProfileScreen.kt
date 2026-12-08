// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import app.sykino.sys.format
import app.sykino.sys.time.*
import app.sykino.sys.JavaRandom
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.LocalPlatform
import app.sykino.client.data.Item
import app.sykino.client.data.Jellyfin
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Sykino's champagne and its paler glow (the night sky's lights, used on About and the device pages too). */
private val champagne = Jb.accent
private val champagnePale = Color(0xFFF5DFB2)
/** Hairlines and the panels' faces. */
private val profileLine = Color(0xFF1F1F24)
private val panelFace = Color(0xFF131316)
private val panelEdge = Color(0xFF24242A)
/** Small labels: dim enough to sit back, still easy to read on the dark. */
private val label = Color(0xFF8A8893)
/** The genres' colours: champagne first, then calm tones that sit beside it (told apart by lightness too). */
private val tasteColours = listOf(Color(0xFFE8C27E), Color(0xFF7FB7BE), Color(0xFFC39BD3), Color(0xFFE59A7C), Color(0xFF8FA6D8), Color(0xFF55535C))

/**
 * "View profile": a page of their own, the same on a TV, a phone and a PC. Across the top their recent films' posters
 * as a tilted wall behind their face, name and a few words about them; then their numbers as cards, their year so
 * far, their taste as a ring of genres, when they watch as a clock, films each month, and what they watched lately.
 * Share turns it into a picture sized for stories (Instagram, Facebook, WhatsApp…) on a phone, or copies it on a PC.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun ProfileScreen(api: Jellyfin, onLogout: () -> Unit, onOpen: (Item) -> Unit, onBack: () -> Unit) {
    var info by remember { mutableStateOf<Jellyfin.ProfileInfo?>(null) }
    var failed by remember { mutableStateOf(false) }
    var showYear by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }
    BackHandler(onBack = { when { sharing -> sharing = false; showYear -> showYear = false; else -> onBack() } })
    LaunchedEffect(Unit) { info = api.profileInfo(); failed = info == null }
    val i = info
    val tv = LocalIsTv.current
    val back = rememberStartFocus(tv)
    val platform = LocalPlatform.current
    val canShare = !tv && (platform.canSharePicture || platform.canSavePicture)

    BoxWithConstraints(Modifier.fillMaxSize().background(Jb.bg)) {
        val wide = maxWidth >= 900.dp
        val pad = if (wide) 64.dp else 20.dp
        // the remote's stop always comes fully into view, with room above and below it
        val density = androidx.compose.ui.platform.LocalDensity.current
        val keep = remember(density) { with(density) { KeepVisible(48.dp.toPx(), 64.dp.toPx()) } }
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides keep) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                Hero(api, i, wide, pad, back, onBack, onLogout, onShare = if (canShare && i != null) ({ sharing = true }) else null)
                if (i == null) Box(Modifier.fillMaxWidth().padding(top = 40.dp), contentAlignment = Alignment.Center) {
                    if (failed) Text("Can't reach the server right now.", color = Jb.textDim, fontSize = 15.sp) else LogoLoader(48.dp)
                }
                AnimatedVisibility(i != null, enter = fadeIn(tween(450))) {
                    if (i != null) Body(api, i, wide, pad, onOpen, onYear = { showYear = true })
                }
                if (!wide) {
                    Spacer(Modifier.height(28.dp))
                    JbButton("Log out", onLogout, icon = JbIcons.logout, modifier = Modifier.align(Alignment.CenterHorizontally))
                }
                Spacer(Modifier.navigationBarsPadding().height(40.dp))
            }
        }
        // their year, over the page (Back returns to it)
        val year = i?.year
        AnimatedVisibility(showYear && year != null, enter = fadeIn(tween(350)), exit = fadeOut(tween(250))) {
            if (year != null) YearScreen(api, api.session.userName, year, i.byHour, wide, onClose = { showYear = false },
                onShare = if (canShare) ({ sharing = true }) else null)
        }
        // the picture to share, over everything
        AnimatedVisibility(sharing && i != null, enter = fadeIn(tween(250)), exit = fadeOut(tween(200))) {
            if (i != null) ShareOverlay(api, i, api.session.userName, onClose = { sharing = false })
        }
    }
}

/** Their recent films' posters as a tilted wall, behind their face, name and a few words about them. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Hero(api: Jellyfin, i: Jellyfin.ProfileInfo?, wide: Boolean, pad: Dp, back: StartFocus, onBack: () -> Unit,
                 onLogout: () -> Unit, onShare: (() -> Unit)?) {
    Box(Modifier.fillMaxWidth().height(if (wide) 380.dp else 340.dp).clipToBounds()) {
        PosterWall(api, i?.recent.orEmpty(), if (wide) 150.dp else 104.dp)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Jb.bg.copy(alpha = 0.45f), 0.5f to Jb.bg.copy(alpha = 0.6f), 1f to Jb.bg)))
        if (wide) Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Jb.bg.copy(alpha = 0.8f), 0.55f to Color.Transparent)))
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(start = pad, end = pad, top = if (wide) 26.dp else 12.dp, bottom = 18.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                RoundButton(JbIcons.back, "Back", modifier = Modifier.startFocus(back), onClick = onBack)
                HomeNextToBack()
                Spacer(Modifier.weight(1f))
                if (onShare != null) JbButton(if (wide) "Share" else null, onShare, icon = JbIcons.share, primary = true, round = !wide,
                    description = "Share")
                if (wide) { Spacer(Modifier.width(10.dp)); JbButton("Log out", onLogout, icon = JbIcons.logout, light = true) }
            }
            Spacer(Modifier.weight(1f))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (wide) 24.dp else 16.dp)) {
                Box(Modifier.border(2.dp, champagne, CircleShape).padding(5.dp)) { ProfileFace(if (wide) 92.dp else 68.dp) }
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    androidx.compose.material3.Text(api.session.userName, fontSize = if (wide) 48.sp else 32.sp, fontWeight = FontWeight.Bold,
                        letterSpacing = (-1).sp, color = Jb.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (i != null) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        when { i.admin -> Pill(Words.tr("Administrator")); i.maxRating != null -> Pill(Words.tr("Family films")) }
                        i.genres.firstOrNull()?.let { Pill(Words.tr("Loves ${it.first}"), champagne) }
                        watchTime(i.byHour)?.let { Pill(Words.tr(it.first)) }
                    }
                }
            }
        }
    }
}

/** A small word about them on dark glass; [tint] lights it in that colour. */
@Composable
private fun Pill(text: String, tint: Color? = null) {
    val shape = RoundedCornerShape(50)
    androidx.compose.material3.Text(text, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = tint ?: Jb.text, maxLines = 1,
        modifier = Modifier.clip(shape).background(Color.Black.copy(alpha = 0.45f)).border(1.dp, (tint ?: Color.White).copy(alpha = 0.22f), shape)
            .padding(horizontal = 12.dp, vertical = 6.dp))
}

/** Two rows of posters, tilted, filling the hero; a faint champagne glow when there's nothing watched yet. */
@Composable
private fun PosterWall(api: Jellyfin, recent: List<Item>, w: Dp) {
    val posters = remember(recent) { recent.mapNotNull { api.poster(it, 300) }.distinct() }
    if (posters.isEmpty()) {
        Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(champagne.copy(alpha = 0.14f), Color.Transparent))))
        return
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(Modifier.wrapContentSize(unbounded = true).graphicsLayer { rotationZ = -8f }, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            for (row in 0 until 2) Row(Modifier.requiredWidth(w * 16).offset(x = if (row == 1) -(w / 2) else 0.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                repeat(14) { n ->
                    AsyncImage(posters[(n + row * 5) % posters.size], null, Modifier.width(w).aspectRatio(2f / 3f).clip(RoundedCornerShape(10.dp)),
                        contentScale = ContentScale.Crop, alpha = 0.55f)
                }
            }
        }
    }
}

@Composable
private fun Body(api: Jellyfin, i: Jellyfin.ProfileInfo, wide: Boolean, pad: Dp, onOpen: (Item) -> Unit, onYear: () -> Unit) {
    Column(Modifier.padding(horizontal = pad).padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(if (wide) 24.dp else 16.dp)) {
        StatCards(i, wide)
        i.year?.let { YearBanner(api, it, wide, onYear) }
        val thisYear = kotlinx.datetime.LocalDate.now().year
        // (a set height: the taste ring picks its layout from the room it gets, which can't be asked of it in advance)
        if (wide) Row(Modifier.height(350.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Panel(Modifier.weight(1f).fillMaxHeight(), "Your taste") { Taste(i.genres, wide) }
            Panel(Modifier.weight(1f).fillMaxHeight(), "When you watch") { WatchClock(i.byHour, 190.dp) }
            Panel(Modifier.weight(1f).fillMaxHeight(), "Films each month") { MonthBars(i.filmDays, thisYear, 150.dp) }
        } else {
            Panel(Modifier.fillMaxWidth(), "Your taste") { Taste(i.genres, wide) }
            Panel(Modifier.fillMaxWidth(), "When you watch") { WatchClock(i.byHour, 180.dp) }
            Panel(Modifier.fillMaxWidth(), "Films each month") { MonthBars(i.filmDays, thisYear, 110.dp) }
        }
        if (i.recent.isNotEmpty()) RecentCards(api, i.recent, onOpen, if (wide) 260.dp else 210.dp)
    }
}

/** A dark panel with a quiet name at the top; on a TV the remote can land on it to bring it into view. */
@Composable
private fun Panel(modifier: Modifier, name: String, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Column(modifier.tvStop(name).clip(shape).background(panelFace).border(1.dp, panelEdge, shape).padding(20.dp)) {
        Text(name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Jb.text, modifier = Modifier.padding(bottom = 16.dp))
        content()
    }
}

/** Films, hours, episodes and favourites as cards, each with its icon and a line more. */
@Composable
private fun StatCards(i: Jellyfin.ProfileInfo, wide: Boolean) {
    class Stat(val icon: androidx.compose.ui.graphics.vector.ImageVector, val value: String, val name: String, val more: String?)
    val days = i.hours / 24
    val all = listOf(
        Stat(JbIcons.film, i.films.toString(), "films", i.decade?.let { Words.tr("mostly from $it") }),
        Stat(JbIcons.moon, hoursText(i.hours, i.films + i.episodes > 0), "watched", if (days >= 1) Words.tr(if (days == 1) "about a day" else "about $days days") else null),
        Stat(JbIcons.tv, i.episodes.toString(), "episodes", i.shows.takeIf { it > 0 }?.let { Words.tr(if (it == 1) "of 1 show" else "across $it shows") }),
        Stat(JbIcons.heart, i.favorites.toString(), "favourites", if (i.favorites == 0) Words.tr("none yet") else null),
    )
    @Composable
    fun card(s: Stat, modifier: Modifier) {
        val shape = RoundedCornerShape(18.dp)
        Column(modifier.clip(shape).background(panelFace).border(1.dp, panelEdge, shape).padding(if (wide) 20.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Box(Modifier.size(34.dp).clip(CircleShape).background(champagne.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                Image(s.icon, null, Modifier.size(17.dp), colorFilter = ColorFilter.tint(champagne))
            }
            Spacer(Modifier.height(6.dp))
            androidx.compose.material3.Text(s.value, fontSize = if (wide) 40.sp else 30.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-1).sp,
                color = Jb.text, maxLines = 1)
            Text(s.name, fontSize = 14.sp, color = Jb.textDim, maxLines = 1)
            androidx.compose.material3.Text(s.more ?: " ", fontSize = 12.sp, color = label, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    Column(Modifier.tvStop("Your numbers"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        for (row in if (wide) listOf(all) else all.chunked(2))
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { card(it, Modifier.weight(1f).fillMaxHeight()) }
            }
    }
}

/** Their year so far: the top film behind, the year in big outlined numerals, and the top five fanned out on the right. */
@Composable
private fun YearBanner(api: Jellyfin, y: Jellyfin.YearInFilms, wide: Boolean, onOpen: () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Box(Modifier.fillMaxWidth().height(if (wide) 230.dp else 210.dp).clip(shape).background(panelFace).border(1.dp, panelEdge, shape)) {
        y.top.firstOrNull()?.first?.let { api.backdrop(it, 1280) }?.let {
            AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alpha = 0.4f)
        }
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to panelFace, 0.55f to panelFace.copy(alpha = 0.7f), 1f to panelFace.copy(alpha = 0.2f))))
        // the top five fanned out, like a hand of cards
        if (y.top.isNotEmpty()) Box(Modifier.align(Alignment.CenterEnd).padding(end = if (wide) 48.dp else 4.dp).size(if (wide) 360.dp else 150.dp, if (wide) 190.dp else 150.dp)) {
            val shown = if (wide) y.top else y.top.take(3)
            val w = if (wide) 96.dp else 64.dp
            shown.forEachIndexed { n, (item, _) ->
                val mid = (shown.size - 1) / 2f
                Box(Modifier.align(Alignment.Center).offset(x = (n - mid).let { it * (if (wide) 58f else 34f) }.dp, y = (kotlin.math.abs(n - mid) * 6).dp)
                    .graphicsLayer { rotationZ = (n - mid) * 7f }
                    .width(w).aspectRatio(2f / 3f).clip(RoundedCornerShape(8.dp)).background(Jb.surface).border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(8.dp))) {
                    api.poster(item, 240)?.let { AsyncImage(it, item.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                }
            }
        }
        Column(Modifier.align(Alignment.CenterStart).padding(horizontal = if (wide) 28.dp else 18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(Words.tr(if (y.complete) "Ready" else "So far").uppercase(), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.4.sp, color = champagne)
            Outlined(y.year.toString(), if (wide) 64.sp else 46.sp, 1.5.dp)
            androidx.compose.material3.Text(listOfNotNull(Words.tr(if (y.films == 1) "1 film" else "${y.films} films"), hoursText(y.hours, true), y.genre).joinToString(" · "),
                fontSize = if (wide) 16.sp else 14.sp, color = Jb.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = if (wide) 420.dp else 180.dp))
            // (the remote's Right stops here: past it lay the page's top buttons, a step too easy to take by mistake)
            JbButton("See your year", onOpen, primary = true, modifier = Modifier.padding(top = 6.dp)
                .focusProperties { right = androidx.compose.ui.focus.FocusRequester.Cancel })
        }
    }
}

/** Their genres as a ring, the first one's share in the middle, the names beside it. */
@Composable
private fun Taste(genres: List<Pair<String, Int>>, wide: Boolean) {
    if (genres.isEmpty()) { Text("Nothing watched yet.", fontSize = 14.sp, color = Jb.textDim); return }
    val top = genres.take(5)
    val total = genres.sumOf { it.second }.coerceAtLeast(1)
    val rest = total - top.sumOf { it.second }
    val parts = top.map { it.second } + listOfNotNull(rest.takeIf { it > 0 })
    @Composable
    fun ring(size: Dp) = Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 16.dp.toPx()
            val gap = 3f
            var at = -90f
            parts.forEachIndexed { n, v ->
                val sweep = 360f * v / parts.sum()
                drawArc(if (n < top.size) tasteColours[n] else tasteColours.last(), at + gap / 2, (sweep - gap).coerceAtLeast(0.5f), false,
                    topLeft = Offset(stroke / 2, stroke / 2), size = androidx.compose.ui.geometry.Size(size.toPx() - stroke, size.toPx() - stroke),
                    style = Stroke(stroke, cap = StrokeCap.Butt))
                at += sweep
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            androidx.compose.material3.Text("${top[0].second * 100 / total}%", fontSize = 24.sp, fontWeight = FontWeight.SemiBold, color = Jb.text)
            androidx.compose.material3.Text(top[0].first, fontSize = 12.sp, color = Jb.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = size * 0.6f))
        }
    }
    @Composable
    fun name(n: Int, modifier: Modifier = Modifier) = Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(tasteColours[n]))
        androidx.compose.material3.Text(top[n].first, fontSize = 14.sp, color = Jb.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 10.dp).weight(1f, fill = false))
        androidx.compose.material3.Text("  ${top[n].second}", fontSize = 13.sp, color = label, maxLines = 1)
    }
    // the ring beside the names when there's room, else above them (the names two by two)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth >= 330.dp) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            ring(if (wide) 150.dp else 130.dp)
            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) { top.indices.forEach { name(it) } }
        } else Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            ring(140.dp)
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (pair in top.indices.chunked(2)) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    pair.forEach { name(it, Modifier.weight(1f)) }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

/** When they watch: the day as a clock, a bar for each hour (midnight at the top), the busiest in champagne. */
@Composable
private fun WatchClock(byHour: List<Int>, size: Dp) {
    val time = watchTime(byHour)
    if (time == null) { Text("Watch a few more films to see when you watch.", fontSize = 14.sp, color = Jb.textDim); return }
    val most = byHour.maxOrNull()?.coerceAtLeast(1) ?: 1
    val start = (0 until 24).maxByOrNull { byHour[it] + byHour[(it + 1) % 24] } ?: 0
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(Modifier.size(size), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize().padding(18.dp)) {
                val c = center
                val inner = this.size.minDimension * 0.34f
                val outer = this.size.minDimension / 2f
                val w = 5.dp.toPx()
                for (h in 0 until 24) {
                    val ang = (h / 24f) * 2f * PI.toFloat() - PI.toFloat() / 2f
                    val len = (outer - inner) * (0.12f + 0.88f * byHour[h] / most)
                    val peak = h == start || h == (start + 1) % 24
                    drawLine(if (peak) champagne else if (byHour[h] > 0) Color(0xFF4A4852) else Color(0xFF2A2A30),
                        Offset(c.x + cos(ang) * inner, c.y + sin(ang) * inner), Offset(c.x + cos(ang) * (inner + len), c.y + sin(ang) * (inner + len)),
                        strokeWidth = w, cap = StrokeCap.Round)
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(time.first, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Jb.text, maxLines = 1)
                androidx.compose.material3.Text("${clockText(start * 60)}–${clockText(((start + 2) % 24) * 60)}", fontSize = 11.sp, color = Jb.textDim, maxLines = 1)
            }
            androidx.compose.material3.Text("12am", fontSize = 10.sp, color = label, modifier = Modifier.align(Alignment.TopCenter))
            androidx.compose.material3.Text("6am", fontSize = 10.sp, color = label, modifier = Modifier.align(Alignment.CenterEnd))
            androidx.compose.material3.Text("12pm", fontSize = 10.sp, color = label, modifier = Modifier.align(Alignment.BottomCenter))
            androidx.compose.material3.Text("6pm", fontSize = 10.sp, color = label, modifier = Modifier.align(Alignment.CenterStart))
        }
    }
}

/** Films watched each month of [year] (by when each was last watched): this month in champagne, the rest quiet. */
@Composable
private fun MonthBars(days: List<kotlinx.datetime.LocalDate>, year: Int, height: Dp) {
    val counts = remember(days, year) { IntArray(12).also { c -> days.filter { it.year == year }.forEach { c[it.monthValue - 1]++ } } }
    val most = counts.maxOrNull()?.coerceAtLeast(1) ?: 1
    val now = kotlinx.datetime.LocalDate.now().let { if (it.year == year) it.monthValue - 1 else 11 }
    Text(if (counts.sum() == 1) "1 film this year" else "${counts.sum()} films this year", fontSize = 13.sp, color = Jb.textDim,
        modifier = Modifier.padding(bottom = 12.dp))
    Canvas(Modifier.fillMaxWidth().height(height)) {
        val gap = 6.dp.toPx()
        val w = (size.width - gap * 11) / 12
        for (m in 0 until 12) {
            val h = (size.height * counts[m] / most).coerceAtLeast(3.dp.toPx())
            drawRoundRect(if (m == now) champagne else if (counts[m] > 0) Color(0xFF4A4852) else Color(0xFF2A2A30), Offset(m * (w + gap), size.height - h),
                androidx.compose.ui.geometry.Size(w, h), androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()))
        }
    }
    val locale = Words.language.code
    // a letter under each bar (J F M A …), this month's in champagne
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (m in 1..12) androidx.compose.material3.Text(kotlinx.datetime.Month(m).getDisplayName(app.sykino.sys.NameStyle.Narrow, locale),
            fontSize = 11.sp, color = if (m - 1 == now) champagne else label, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.weight(1f))
    }
}

/** What they watched lately as wide picture cards with the name under each; each opens its page. */
@Composable
private fun RecentCards(api: Jellyfin, recent: List<Item>, onOpen: (Item) -> Unit, width: Dp) {
    // the heading, with the way to everything they ever watched at its end
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Recently watched", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Jb.text, modifier = Modifier.weight(1f))
        JbButton("See all", LocalOpenHistory.current, icon = JbIcons.history, light = true)
    }
    LazyRow(Modifier.tvRow(), horizontalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(vertical = 6.dp, horizontal = 2.dp)) {
        items(recent, key = { it.id }, contentType = { "item" }) { item ->
            val source = remember { MutableInteractionSource() }
            val open = if (item.isEpisode && item.seriesId != null) item.copy(id = item.seriesId, type = "Series") else item
            Column(Modifier.width(width).clickable(interactionSource = source, indication = null) { onOpen(open) }) {
                Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).posterHover(source, RoundedCornerShape(12.dp)).background(Jb.surface)) {
                    api.wideImage(item, 480)?.let { AsyncImage(it, item.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                }
                androidx.compose.material3.Text(item.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Jb.text, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
                androidx.compose.material3.Text(if (item.isEpisode) listOfNotNull(item.parentIndexNumber?.let { s -> item.indexNumber?.let { "S$s:E$it" } }, item.name).joinToString(" · ")
                    else item.year?.toString().orEmpty(), fontSize = 12.sp, color = label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/**
 * The picture to share: a story-sized card (1080 by 1920, as Instagram, Facebook and WhatsApp stories take it) drawn
 * the same on every device and shown here scaled to fit, with Share (a phone's share menu) or Copy (a PC), and Save.
 */
@Composable
private fun ShareOverlay(api: Jellyfin, i: Jellyfin.ProfileInfo, name: String, onClose: () -> Unit) {
    val platform = LocalPlatform.current
    val scope = rememberCoroutineScope()
    val layer = rememberGraphicsLayer()
    var said by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val start = rememberStartFocus()
    val y = i.year
    val file = "sykino-${y?.year ?: kotlinx.datetime.LocalDate.now().year}-${name.lowercase().filter { it.isLetterOrDigit() }}"
    val text = Words.tr(if (y != null) "My ${y.year} in films, on Sykino" else "My films, on Sykino")
    fun act(what: suspend (androidx.compose.ui.graphics.ImageBitmap) -> String?) {
        if (busy) return
        busy = true
        scope.launch {
            val picture = runCatching { layer.toImageBitmap() }.getOrNull()
            said = picture?.let { runCatching { what(it) }.getOrNull() } ?: Words.tr("Couldn't make the picture")
            busy = false
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.94f)).clickable(remember { MutableInteractionSource() }, null) {}) {
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().padding(20.dp), contentAlignment = Alignment.Center) {
            val wide = maxWidth > maxHeight
            val fitH = (if (wide) maxHeight else maxHeight - 140.dp).coerceAtMost(760.dp).let { if (!wide) minOf(it, (maxWidth - 24.dp) * 16f / 9f) else it }
            val fitW = fitH * 9f / 16f
            val card: @Composable () -> Unit = {
                Box(Modifier.size(fitW, fitH).clip(RoundedCornerShape(16.dp))) {
                    val dens = androidx.compose.ui.platform.LocalDensity.current
                    val scale = with(dens) { fitW.toPx() } / 1080f
                    Box(Modifier.wrapContentSize(Alignment.TopStart, unbounded = true)
                        .graphicsLayer { scaleX = scale; scaleY = scale; transformOrigin = TransformOrigin(0f, 0f) }) {
                        // laid out at 360 by 640 with three pixels to each: 1080 by 1920 whatever the screen
                        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides Density(3f, 1f)) {
                            Box(Modifier.requiredSize(360.dp, 640.dp).drawWithContent { layer.record { this@drawWithContent.drawContent() }; drawLayer(layer) }) {
                                ShareCard(api, i, name)
                            }
                        }
                    }
                }
            }
            val buttons: @Composable () -> Unit = {
                Column(horizontalAlignment = if (wide) Alignment.Start else Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (wide) {
                        Text("Share your profile", fontSize = 26.sp, fontWeight = FontWeight.SemiBold, color = Jb.text)
                        Text("A picture made for stories on Instagram, Facebook and WhatsApp.", fontSize = 15.sp, color = Jb.textDim,
                            modifier = Modifier.widthIn(max = 360.dp).padding(bottom = 8.dp))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (platform.canSharePicture) JbButton(if (platform.isPc) "Copy picture" else "Share", {
                            act { platform.sharePicture(it, file, text)?.let { r -> Words.tr(if (r == "copied") "Copied. Paste it into Instagram, Facebook or a chat" else "") }.orEmpty() }
                        }, icon = if (platform.isPc) JbIcons.copy else JbIcons.share, primary = true, busy = busy, modifier = Modifier.startFocus(start))
                        if (platform.canSavePicture) JbButton("Save picture", {
                            act { platform.savePicture(it, file)?.let { where -> Words.tr("Saved to $where") } }
                        }, icon = JbIcons.download)
                        if (wide) JbButton("Close", onClose)
                    }
                    said?.takeIf { it.isNotBlank() }?.let { Text(it, fontSize = 13.sp, color = Jb.textDim) }
                }
            }
            if (!wide) RoundButton(JbIcons.close, "Close", solid = true, modifier = Modifier.align(Alignment.TopEnd), onClick = onClose)
            if (wide) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(48.dp)) { card(); buttons() }
            else Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp)) { card(); buttons() }
        }
    }
}

/**
 * The shared picture itself, at 360 by 640: their films' posters as a dim wall, Sykino's name, their face and name,
 * the year in outlined numerals, four big numbers, their top five and a line at the foot.
 */
@Composable
private fun ShareCard(api: Jellyfin, i: Jellyfin.ProfileInfo, name: String) {
    val y = i.year
    val posters = remember(i) { (y?.top.orEmpty().map { it.first } + i.recent).mapNotNull { api.poster(it, 300) }.distinct() }
    Box(Modifier.fillMaxSize().background(Jb.bg)) {
        if (posters.isNotEmpty()) Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (r in 0 until 5) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (c in 0 until 4) AsyncImage(posters[(r * 4 + c) % posters.size], null, Modifier.width(87.dp).aspectRatio(2f / 3f),
                    contentScale = ContentScale.Crop, alpha = 0.32f)
            }
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Jb.bg.copy(alpha = 0.55f), 0.38f to Jb.bg.copy(alpha = 0.82f), 1f to Jb.bg)))
        Column(Modifier.fillMaxSize().padding(horizontal = 26.dp, vertical = 30.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            androidx.compose.material3.Text("sykino", fontSize = 15.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, color = champagne)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.border(1.5.dp, champagne, CircleShape).padding(3.dp)) { ProfileFace(44.dp) }
                Column {
                    androidx.compose.material3.Text(name, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Jb.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (y != null) (if (y.complete) "My year in films" else "My year so far") else "My films", fontSize = 13.sp, color = Jb.textDim)
                }
            }
            if (y != null) Outlined(y.year.toString(), 96.sp, 1.5.dp)
            // four big numbers, two by two
            val facts = if (y != null) listOfNotNull(
                y.films.toString() to Words.tr(if (y.films == 1) "film" else "films"), hoursText(y.hours, true) to Words.tr("watched"),
                y.genre?.let { it to Words.tr("top genre") }, y.episodes.toString() to Words.tr(if (y.episodes == 1) "episode" else "episodes"),
            ) else listOfNotNull(
                i.films.toString() to Words.tr("films"), hoursText(i.hours, i.films + i.episodes > 0) to Words.tr("watched"),
                i.genres.firstOrNull()?.let { it.first to Words.tr("top genre") }, i.episodes.toString() to Words.tr(if (i.episodes == 1) "episode" else "episodes"),
            )
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                for (pair in facts.chunked(2)) Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    pair.forEach { (big, small) ->
                        Column(Modifier.weight(1f)) {
                            androidx.compose.material3.Text(big, fontSize = if (big.length > 9) 22.sp else 30.sp, fontWeight = FontWeight.SemiBold,
                                letterSpacing = (-0.5).sp, color = Jb.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            androidx.compose.material3.Text(small, fontSize = 12.sp, color = Jb.textDim, maxLines = 1)
                        }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
            Spacer(Modifier.weight(1f))
            val top = y?.top?.map { it.first } ?: i.recent.take(5)
            if (top.isNotEmpty()) {
                Text(if (y != null) "My top five" else "Lately", fontSize = 13.sp, color = Jb.textDim)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    top.take(5).forEach { item ->
                        Box(Modifier.weight(1f).aspectRatio(2f / 3f).clip(RoundedCornerShape(6.dp)).background(Jb.surface)) {
                            api.poster(item, 240)?.let { AsyncImage(it, item.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                        }
                    }
                    repeat(5 - top.take(5).size) { Spacer(Modifier.weight(1f)) }
                }
            }
            Text("Watched on Sykino, my own cinema", fontSize = 11.sp, color = label, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

/** "96 h", or "< 1 h" when something was watched but not yet an hour's worth. */
private fun hoursText(hours: Int, any: Boolean) = Words.tr(if (hours == 0 && any) "< 1 h" else "$hours h")

/** When they mostly watch, in words, from the hours of their plays ("Evenings, mostly between 8 and 10 pm"). */
private fun watchTime(byHour: List<Int>): Pair<String, String>? {
    if (byHour.sum() < 3) return null
    // the busiest two hours together
    val start = (0 until 24).maxByOrNull { byHour[it] + byHour[(it + 1) % 24] } ?: return null
    val part = when (start) { in 5..11 -> "Mornings"; in 12..16 -> "Afternoons"; in 17..21 -> "Evenings"; else -> "Late nights" }
    return part to "mostly between ${clockText(start * 60)} and ${clockText(((start + 2) % 24) * 60)}"
}

/**
 * Their year in films over the page: the year in big outlined numerals, how many films and hours, their busiest
 * month, their genre, when they watch and how many episodes, and their top five. A phone or PC can save it as a
 * picture to share; Back (or the button) returns to the profile.
 */
@Composable
private fun YearScreen(api: Jellyfin, name: String, y: Jellyfin.YearInFilms, byHour: List<Int>, wide: Boolean, onClose: () -> Unit, onShare: (() -> Unit)?) {
    val platform = LocalPlatform.current
    val scope = rememberCoroutineScope()
    val layer = rememberGraphicsLayer()
    var saved by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    // while the picture is taken the buttons step out of it
    var capturing by remember { mutableStateOf(false) }
    val start = rememberStartFocus(LocalIsTv.current)
    val locale = Words.language.code
    val month = y.month?.getDisplayName(app.sykino.sys.NameStyle.Full, locale)
    val time = watchTime(byHour)
    Box(Modifier.fillMaxSize().background(Jb.bg)
        // what's drawn here is kept, so Save as picture saves exactly what's on the screen (without the buttons)
        .drawWithContent { layer.record { this@drawWithContent.drawContent() }; drawLayer(layer) }) {
        y.top.firstOrNull()?.first?.let { api.backdrop(it, 1280) }?.let {
            AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alpha = 0.18f)
        }
        Box(Modifier.fillMaxSize().background(if (wide) Brush.horizontalGradient(0.3f to Jb.bg, 0.7f to Jb.bg.copy(alpha = 0.75f), 1f to Jb.bg.copy(alpha = 0.5f))
            else Brush.verticalGradient(0f to Jb.bg.copy(alpha = 0.6f), 0.55f to Jb.bg)))
        val facts = listOfNotNull(
            Triple(y.films.toString(), if (y.films == 1) "film watched" else "films watched", true),
            Triple(hoursText(y.hours, true), "in front of the screen", true),
            month?.let { Triple(it, if (y.monthFilms == 1) "your busiest month, 1 film" else "your busiest month, ${y.monthFilms} films", false) },
            y.genre?.let { Triple(it, if (y.genreFilms == 1) "your genre, 1 film" else "your genre, ${y.genreFilms} films", false) },
            time?.let { Triple(Words.tr(it.first), it.second, false) },
            y.episodes.takeIf { it > 0 }?.let { Triple(Words.tr(if (it == 1) "1 episode" else "$it episodes"), if (y.shows == 1) "of 1 show" else "across ${y.shows} shows", false) },
        )
        @Composable
        fun fact(f: Triple<String, String, Boolean>, short: Boolean = false) = Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            androidx.compose.material3.Text(f.first, fontSize = if (f.third) (if (short) 34.sp else if (wide) 44.sp else 32.sp) else (if (short) 21.sp else if (wide) 26.sp else 18.sp),
                fontWeight = FontWeight.SemiBold, letterSpacing = if (f.third) (-1).sp else 0.sp, color = Jb.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(f.second, fontSize = if (wide) 15.sp else 13.sp, color = Jb.textDim, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        val buttons: @Composable () -> Unit = {
            Row(Modifier.graphicsLayer { alpha = if (capturing) 0f else 1f }, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (onShare != null) JbButton("Share", onShare, icon = JbIcons.share, primary = true, modifier = Modifier.startFocus(start))
                JbButton("Back to profile", onClose, modifier = if (onShare != null) Modifier else Modifier.startFocus(start))
            }
        }
        // wide: everything fits on one screen, a TV's short one too (smaller numerals, the top five sharing the height)
        if (wide) BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
            val short = maxHeight < 700.dp
            Row(Modifier.fillMaxSize().padding(horizontal = 64.dp, vertical = if (short) 32.dp else 48.dp), horizontalArrangement = Arrangement.spacedBy(48.dp)) {
            Column(Modifier.weight(1.15f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(if (short) 16.dp else 24.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("$name's year in films", fontSize = 15.sp, color = Jb.textDim)
                    Outlined(y.year.toString(), if (short) 92.sp else 140.sp, if (short) 1.5.dp else 2.dp)
                }
                Column(verticalArrangement = Arrangement.spacedBy(if (short) 12.dp else 20.dp)) {
                    for (pair in facts.chunked(2)) Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                        pair.forEach { Box(Modifier.weight(1f)) { fact(it, short) } }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
                Spacer(Modifier.weight(1f))
                buttons()
                saved?.takeIf { !capturing }?.let { Text("Saved to $it", fontSize = 13.sp, color = Jb.textDim) }
            }
            if (y.top.isNotEmpty()) Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Your top five", fontSize = 15.sp, color = Jb.textDim, modifier = Modifier.padding(bottom = 4.dp))
                y.top.forEachIndexed { n, (item, line) ->
                    // each place gets a fifth of the height, at most a poster of 140 high
                    Row(Modifier.weight(1f, fill = false).height(140.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Box(Modifier.width(36.dp)) { Outlined("${n + 1}", if (short) 30.sp else 40.sp, 1.5.dp) }
                        Box(Modifier.fillMaxHeight().aspectRatio(2f / 3f, matchHeightConstraintsFirst = true).clip(RoundedCornerShape(6.dp)).background(Jb.surface)) {
                            api.poster(item, 200)?.let { AsyncImage(it, item.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            androidx.compose.material3.Text(item.title, fontSize = if (short) 16.sp else 19.sp, fontWeight = FontWeight.SemiBold, color = Jb.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(line, fontSize = if (short) 13.sp else 14.sp, color = Jb.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            }
        } else Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 28.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Text("$name's year in films", fontSize = 14.sp, color = Jb.textDim)
            Outlined(y.year.toString(), 88.sp, 1.5.dp)
            for (pair in facts.take(4).chunked(2)) Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                pair.forEach { Box(Modifier.weight(1f)) { fact(it) } }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
            if (y.top.isNotEmpty()) {
                Text("Your top five", fontSize = 14.sp, color = Jb.textDim, modifier = Modifier.padding(top = 4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    y.top.forEach { (item, _) ->
                        Box(Modifier.weight(1f).aspectRatio(2f / 3f).clip(RoundedCornerShape(6.dp)).background(Jb.surface)) {
                            api.poster(item, 200)?.let { AsyncImage(it, item.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                        }
                    }
                    repeat(5 - y.top.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            Spacer(Modifier.height(8.dp))
            buttons()
            saved?.takeIf { !capturing }?.let { Text("Saved to $it", fontSize = 13.sp, color = Jb.textDim) }
        }
    }
}

/** Big champagne numerals drawn as an outline (the year, the top five's places), as on Home's Top new releases. */
@Composable
private fun Outlined(text: String, size: TextUnit, stroke: Dp) {
    val px = with(androidx.compose.ui.platform.LocalDensity.current) { stroke.toPx() }
    androidx.compose.material3.Text(text, style = TextStyle(fontSize = size, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.04f * size.value).sp,
        color = champagne, drawStyle = Stroke(px), lineHeight = size * 0.95f))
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
    val shape = RoundedCornerShape(16.dp)
    return this.focusRing(focused, shape, 1.5.dp, champagne.copy(alpha = 0.75f))
        .padding(10.dp)
        .semantics { contentDescription = name }
        .focusable(interactionSource = source)
}

// ---- the night sky (About and the device pages) -------------------------------------------------------------------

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

/** A star in the sky: where (0..1), how big, how bright, its twinkle beat and phase, and whether it's a champagne sparkle. */
private class ProfileStar(val x: Float, val y: Float, val r: Float, val alpha: Float, val speed: Float, val phase: Float, val glint: Boolean, val warm: Boolean)

/**
 * The champagne night sky, kept calm: faint stars twinkling slowly and a soft shooting star about every half
 * minute. [still]: older devices get the stars without any movement.
 */
@Composable
internal fun NightSky(a: Color = champagne, b: Color = champagnePale, still: Boolean) {
    val stars = remember {
        val r = JavaRandom(4242L)
        // fewer, fainter stars and only a handful of sparkles, so the page stays calm
        List(90) { n ->
            val sparkle = n % 30 == 0
            ProfileStar(r.nextFloat(), r.nextFloat(), if (sparkle) 2.2f + r.nextFloat() * 1.6f else 0.5f + r.nextFloat() * 1.0f,
                0.25f + r.nextFloat() * 0.45f, 0.04f + r.nextFloat() * 0.12f, r.nextFloat(), sparkle, sparkle || n % 4 == 0)
        }
    }
    // holds still (where it is) while the page leaves, and under another page (a film opened from here, the player):
    // its clock then asks for no frames at all, so a sky nobody sees doesn't keep the app drawing; it carries on
    // from where it stopped
    val hold = still || LocalPageLeaving.current || !LocalPageOnTop.current
    val clock = remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    LaunchedEffect(hold) {
        if (hold) return@LaunchedEffect
        var last = androidx.compose.runtime.withFrameMillis { it }
        while (true) androidx.compose.runtime.withFrameMillis { clock.floatValue += (it - last) / 1000f; last = it }
    }
    val time by clock
    Canvas(Modifier.fillMaxSize()) {
        val unit = 1.dp.toPx()
        val tau = 2f * PI.toFloat()
        for (st in stars) {
            // a slow, gentle twinkle
            val tw = if (still) 0.85f else 0.8f + 0.2f * sin((time * st.speed + st.phase) * tau)
            val p = Offset(st.x * size.width, st.y * size.height)
            val c = if (st.warm) b else Color.White
            if (st.glint) {
                drawCircle(Brush.radialGradient(listOf(a.copy(alpha = 0.22f * tw), Color.Transparent), p, st.r * 4f * unit), st.r * 4f * unit, p)
                star(p, st.r * 1.8f * unit, c, st.alpha * tw)
            } else drawCircle(c, st.r * unit, p, alpha = st.alpha * tw)
        }
        if (still) return@Canvas
        // now and then a faint shooting star, each from its own spot, falling down and to the left
        val every = 28f
        val k = (time / every).toInt()
        val m = (time % every - every + 1.6f) / 1.6f
        if (m in 0f..1f) {
            val r = JavaRandom(k * 31L + 7)
            val from = Offset(size.width * (0.35f + r.nextFloat() * 0.65f), size.height * r.nextFloat() * 0.35f)
            val length = size.minDimension * (0.3f + r.nextFloat() * 0.25f)
            val to = from + Offset(-length, length * (0.45f + r.nextFloat() * 0.25f))
            val head = from + (to - from) * m
            val tail = from + (to - from) * (m - 0.35f).coerceAtLeast(0f)
            val fade = sin(m * PI.toFloat())
            drawLine(Brush.linearGradient(listOf(Color.Transparent, b.copy(alpha = 0.45f * fade)), start = tail, end = head),
                tail, head, strokeWidth = 1.2f * unit, cap = StrokeCap.Round)
            drawCircle(Color.White, 1.1f * unit, head, alpha = 0.6f * fade)
        }
    }
}
