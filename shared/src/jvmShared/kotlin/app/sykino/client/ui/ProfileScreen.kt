// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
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
import kotlin.math.sin

/** Sykino's champagne and its paler glow (the night sky's lights, used on About and the device pages too). */
private val champagne = Jb.accent
private val champagnePale = Color(0xFFF5DFB2)
/** Hairlines between the numbers and under sections. */
private val profileLine = Color(0xFF1F1F24)
/** Small labels: dim enough to sit back, still easy to read on the dark. */
private val label = Color(0xFF8A8893)

/**
 * "View profile": calm and plain, the same on a TV, a phone and a PC. Their face and name, four numbers, their
 * year in films when there is one, films each month this year, what they watch, and what they watched lately.
 * Nothing moves but a single fade as it arrives; the remote goes down the page one part at a time.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun ProfileScreen(api: Jellyfin, onLogout: () -> Unit, onOpen: (Item) -> Unit, onBack: () -> Unit) {
    var info by remember { mutableStateOf<Jellyfin.ProfileInfo?>(null) }
    var failed by remember { mutableStateOf(false) }
    var showYear by remember { mutableStateOf(false) }
    BackHandler(onBack = { if (showYear) showYear = false else onBack() })
    LaunchedEffect(Unit) { info = api.profileInfo(); failed = info == null }
    val i = info
    val tv = LocalIsTv.current
    val back = rememberStartFocus(tv)

    BoxWithConstraints(Modifier.fillMaxSize().background(Jb.bg)) {
        val wide = maxWidth >= 900.dp
        // the remote's stop always comes fully into view, with room above and below it
        val density = androidx.compose.ui.platform.LocalDensity.current
        val keep = remember(density) { with(density) { KeepVisible(48.dp.toPx(), 64.dp.toPx()) } }
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides keep) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState())
                .padding(horizontal = if (wide) 64.dp else 20.dp, vertical = if (wide) 28.dp else 14.dp)) {
                Row(Modifier.fillMaxWidth()) { RoundButton(JbIcons.back, "Back", modifier = Modifier.startFocus(back), onClick = onBack); HomeNextToBack() }
                Spacer(Modifier.height(if (wide) 22.dp else 16.dp))
                Header(api, i, wide, onLogout)
                AnimatedVisibility(i != null, enter = fadeIn(tween(450))) {
                    if (i != null) Body(api, i, wide, onOpen, onYear = { showYear = true })
                }
                if (i == null) Box(Modifier.fillMaxWidth().padding(top = 80.dp), contentAlignment = Alignment.Center) {
                    if (failed) Text("Can't reach the server right now.", color = Jb.textDim, fontSize = 15.sp) else LogoLoader(48.dp)
                }
                if (!wide) {
                    Spacer(Modifier.height(28.dp))
                    JbButton("Log out", onLogout, icon = JbIcons.logout, modifier = Modifier.align(Alignment.CenterHorizontally))
                }
                Spacer(Modifier.height(40.dp))
            }
        }
        // their year, over the page (Back returns to it)
        val year = i?.year
        AnimatedVisibility(showYear && year != null, enter = fadeIn(tween(350)), exit = fadeOut(tween(250))) {
            if (year != null) YearScreen(api, api.session.userName, year, i.byHour, wide, onClose = { showYear = false })
        }
    }
}

/** Their face, their name, when they last signed in, and Log out beside it on a wide screen. */
@Composable
private fun Header(api: Jellyfin, i: Jellyfin.ProfileInfo?, wide: Boolean, onLogout: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (wide) 20.dp else 14.dp)) {
        ProfileFace(if (wide) 64.dp else 52.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            androidx.compose.material3.Text(api.session.userName, fontSize = if (wide) 34.sp else 26.sp, fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.6).sp, color = Jb.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (i != null) {
                val role = when { i.admin -> Words.tr("Administrator"); i.maxRating != null -> Words.tr("Family films"); else -> null }
                val seen = i.lastLogin?.let { Words.tr("Last signed in $it") }
                listOfNotNull(role, seen).joinToString(" · ").takeIf { it.isNotEmpty() }?.let {
                    androidx.compose.material3.Text(it, fontSize = if (wide) 15.sp else 13.sp, color = Jb.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (wide) JbButton("Log out", onLogout, icon = JbIcons.logout)
    }
}

@Composable
private fun Body(api: Jellyfin, i: Jellyfin.ProfileInfo, wide: Boolean, onOpen: (Item) -> Unit, onYear: () -> Unit) {
    Column(Modifier.padding(top = if (wide) 30.dp else 22.dp), verticalArrangement = Arrangement.spacedBy(if (wide) 34.dp else 26.dp)) {
        Numbers(i, wide)
        val thisYear = java.time.LocalDate.now().year
        if (wide) Row(horizontalArrangement = Arrangement.spacedBy(56.dp)) {
            Column(Modifier.weight(1f).tvStop("Films each month")) { MonthBars(i.filmDays, thisYear, 120.dp) }
            Column(Modifier.weight(1f).tvStop("What you watch")) { Genres(i.genres.take(4)) }
        } else {
            i.year?.let { YearCard(it, wide = false, onYear) }
            Column(Modifier.tvStop("What you watch")) { Genres(i.genres.take(3)) }
            Column(Modifier.tvStop("Films each month")) { MonthBars(i.filmDays, thisYear, 80.dp) }
        }
        if (wide) Row(horizontalArrangement = Arrangement.spacedBy(40.dp), verticalAlignment = Alignment.Top) {
            if (i.recent.isNotEmpty()) Column(Modifier.weight(1f)) { Recent(api, i.recent, onOpen, 108.dp) }
            else Spacer(Modifier.weight(1f))
            i.year?.let { YearCard(it, wide = true, onYear) }
        } else if (i.recent.isNotEmpty()) Recent(api, i.recent, onOpen, 92.dp)
    }
}

/** Films, hours, episodes and favourites, side by side between thin lines (two by two on a phone). */
@Composable
private fun Numbers(i: Jellyfin.ProfileInfo, wide: Boolean) {
    val all = listOf(i.films.toString() to "films", hoursText(i.hours, i.films + i.episodes > 0) to "watched", i.episodes.toString() to "episodes", i.favorites.toString() to "favourites")
    @Composable
    fun cell(n: Pair<String, String>, first: Boolean, modifier: Modifier) =
        Row(modifier.fillMaxHeight()) {
            if (!first) Box(Modifier.width(1.dp).fillMaxHeight().background(profileLine))
            Column(Modifier.padding(start = if (first) 0.dp else if (wide) 28.dp else 18.dp, top = if (wide) 22.dp else 16.dp, bottom = if (wide) 22.dp else 16.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)) {
                androidx.compose.material3.Text(n.first, fontSize = if (wide) 40.sp else 30.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-1).sp, color = Jb.text, maxLines = 1)
                Text(n.second, fontSize = if (wide) 14.sp else 13.sp, color = Jb.textDim, maxLines = 1)
            }
        }
    Column(Modifier.tvStop("Your numbers")) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(profileLine))
        for (row in if (wide) listOf(all) else all.chunked(2)) {
            Row(Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min)) { row.forEachIndexed { n, it -> cell(it, n == 0, Modifier.weight(1f)) } }
            Box(Modifier.fillMaxWidth().height(1.dp).background(profileLine))
        }
    }
}

/** A section's name: small, quiet, above what it names. */
@Composable
private fun SectionName(name: String) = Text(name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Jb.textDim,
    modifier = Modifier.padding(bottom = 14.dp))

/** Films watched each month of [year] (by when each was last watched): this month in champagne, the rest quiet. */
@Composable
private fun MonthBars(days: List<java.time.LocalDate>, year: Int, height: Dp) {
    SectionName("Films each month")
    val counts = remember(days, year) { IntArray(12).also { c -> days.filter { it.year == year }.forEach { c[it.monthValue - 1]++ } } }
    val most = counts.maxOrNull()?.coerceAtLeast(1) ?: 1
    val now = java.time.LocalDate.now().let { if (it.year == year) it.monthValue - 1 else 11 }
    Canvas(Modifier.fillMaxWidth().height(height)) {
        val gap = 8.dp.toPx()
        val w = (size.width - gap * 11) / 12
        for (m in 0 until 12) {
            val h = (size.height * counts[m] / most).coerceAtLeast(3.dp.toPx())
            drawRoundRect(if (m == now) champagne else Color(0xFF2A2A30), Offset(m * (w + gap), size.height - h),
                androidx.compose.ui.geometry.Size(w, h), androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()))
        }
    }
    val locale = java.util.Locale.forLanguageTag(Words.language.code)
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        for (m in listOf(1, 4, 7, 10, 12)) androidx.compose.material3.Text(java.time.Month.of(m).getDisplayName(java.time.format.TextStyle.SHORT, locale),
            fontSize = 12.sp, color = label)
    }
}

/** Their top genres: the name, a thin bar in champagne (fading down the list) and how many films. */
@Composable
private fun Genres(genres: List<Pair<String, Int>>) {
    SectionName("What you watch")
    if (genres.isEmpty()) { Text("Nothing watched yet.", fontSize = 14.sp, color = Jb.textDim); return }
    val most = genres.maxOf { it.second }.coerceAtLeast(1)
    val tints = listOf(champagne, Color(0xFFCDB48A), Color(0xFFA9977A), Color(0xFF857B6A))
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        genres.forEachIndexed { n, (g, count) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.Text(g, fontSize = 15.sp, color = Jb.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(120.dp))
                Box(Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(3.dp)).background(profileLine)) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(count.toFloat() / most).clip(RoundedCornerShape(3.dp)).background(tints[n.coerceAtMost(3)]))
                }
                androidx.compose.material3.Text("$count", fontSize = 14.sp, color = label, modifier = Modifier.width(40.dp).padding(start = 12.dp))
            }
        }
    }
}

/** What they watched lately: posters in a row, each opens its page. */
@Composable
private fun Recent(api: Jellyfin, recent: List<Item>, onOpen: (Item) -> Unit, width: Dp) {
    SectionName("Recently watched")
    LazyRow(Modifier.tvRow(), horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(vertical = 6.dp, horizontal = 2.dp)) {
        items(recent, key = { it.id }, contentType = { "item" }) { item ->
            val source = remember { MutableInteractionSource() }
            val open = if (item.isEpisode && item.seriesId != null) item.copy(id = item.seriesId, type = "Series") else item
            Box(Modifier.width(width).aspectRatio(2f / 3f).posterHover(source, RoundedCornerShape(8.dp)).background(Jb.surface)
                .clickable(interactionSource = source, indication = null) { onOpen(open) }) {
                api.poster(item, 300)?.let { AsyncImage(it, item.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            }
        }
    }
}

/** "Your 2026 in films" (or "so far"): a quiet card that opens their year. */
@Composable
private fun YearCard(y: Jellyfin.YearInFilms, wide: Boolean, onOpen: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Column(Modifier.then(if (wide) Modifier.width(340.dp) else Modifier.fillMaxWidth()).clip(shape).border(1.dp, Color(0xFF2A2A30), shape)
        .padding(if (wide) 22.dp else 18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(Words.tr(if (y.complete) "Ready" else "So far").uppercase(), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.4.sp, color = champagne)
        Text(yearTitle(y), fontSize = if (wide) 22.sp else 18.sp, fontWeight = FontWeight.SemiBold, color = Jb.text)
        Text(if (y.films == 1) "1 film, and your top five" else "${y.films} films, your month, your genre and your top five",
            fontSize = 14.sp, color = Jb.textDim)
        // (the remote's Right stops here: past it lay Log out, a step too easy to take by mistake)
        JbButton("See your year", onOpen, primary = true, modifier = Modifier.padding(top = 6.dp)
            .focusProperties { right = androidx.compose.ui.focus.FocusRequester.Cancel })
    }
}

/** "96 h", or "< 1 h" when something was watched but not yet an hour's worth. */
private fun hoursText(hours: Int, any: Boolean) = Words.tr(if (hours == 0 && any) "< 1 h" else "$hours h")

private fun yearTitle(y: Jellyfin.YearInFilms) = if (y.complete) "Your ${y.year} in films" else "Your ${y.year} so far"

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
private fun YearScreen(api: Jellyfin, name: String, y: Jellyfin.YearInFilms, byHour: List<Int>, wide: Boolean, onClose: () -> Unit) {
    val platform = LocalPlatform.current
    val scope = rememberCoroutineScope()
    val layer = rememberGraphicsLayer()
    var saved by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    // while the picture is taken the buttons step out of it
    var capturing by remember { mutableStateOf(false) }
    val start = rememberStartFocus(LocalIsTv.current)
    val locale = java.util.Locale.forLanguageTag(Words.language.code)
    val month = y.month?.getDisplayName(java.time.format.TextStyle.FULL, locale)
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
                if (platform.canSavePicture) JbButton(if (saved != null) "Saved" else "Save as picture", {
                    if (saving) return@JbButton
                    saving = true
                    scope.launch {
                        capturing = true
                        androidx.compose.runtime.withFrameNanos { }; androidx.compose.runtime.withFrameNanos { }
                        val picture = runCatching { layer.toImageBitmap() }.getOrNull()
                        capturing = false
                        saved = picture?.let { runCatching { platform.savePicture(it, "sykino-${y.year}-${name.lowercase().filter { c -> c.isLetterOrDigit() }}") }.getOrNull() }
                        saving = false
                    }
                }, primary = true, busy = saving, modifier = Modifier.startFocus(start))
                JbButton("Back to profile", onClose, modifier = if (platform.canSavePicture) Modifier else Modifier.startFocus(start))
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
        val r = java.util.Random(4242L)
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
            val r = java.util.Random(k * 31L + 7)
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
