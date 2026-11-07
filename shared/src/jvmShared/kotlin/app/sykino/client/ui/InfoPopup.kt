// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import app.sykino.client.data.Item
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.formatRuntime
import app.sykino.client.swallowsTaps
import app.sykino.client.tapToClose
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch

/**
 * A film from Home's banner (its ⓘ) as a glass card over Home: Home blurs behind it, the film's picture fills the
 * card and turns to frosted glass towards the foot, where its words sit. Play, My list, download and watched are
 * right there; the cast's names and "All details" lead on to the film's full page. Back, × or a click outside close it.
 */
@Composable
fun FilmPopup(api: Jellyfin, start: Item, onPlay: (Item) -> Unit, onFullPage: (Item) -> Unit, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val appear by rememberAppear()
    // the film shown: the one opened, or one picked from "You might also like" below it
    var film by remember(start.id) { mutableStateOf(start) }
    val showing = film.id
    LaunchedEffect(showing) { runCatching { api.item(showing) }.getOrNull()?.let { if (it.id == film.id) film = it } }
    var alike by remember { mutableStateOf<List<Item>>(emptyList()) }
    LaunchedEffect(showing) { alike = emptyList(); alike = runCatching { api.similar(showing, 12) }.getOrDefault(emptyList()).filter { it.id != showing }.take(6) }
    val scroll = rememberScrollState()
    LaunchedEffect(showing) { scroll.scrollTo(0) }
    val scope = rememberCoroutineScope()
    val first = rememberStartFocus()
    BoxWithConstraints(Modifier.fillMaxSize().graphicsLayer { alpha = appear }.background(Color.Black.copy(alpha = 0.45f)).tapToClose(onClose),
        contentAlignment = Alignment.Center) {
        val compact = maxWidth < 600.dp
        val w = if (compact) maxWidth else min(maxWidth - 64.dp, 900.dp)
        val h = if (compact) maxHeight else min(maxHeight * 0.92f, 860.dp)
        val shape = RoundedCornerShape(if (compact) 0.dp else 26.dp)
        val px = with(LocalDensity.current) { w.roundToPx() }.coerceAtMost(1920)
        val picture = api.backdrop(film, px)
        Box(
            Modifier.size(w, h)
                .graphicsLayer { val k = 0.95f + 0.05f * appear; scaleX = k; scaleY = k; translationY = (1f - appear) * 20.dp.toPx() }
                .shadow(48.dp, shape).clip(shape).background(Color(0xFF101014))
                .swallowsTaps()
                .focusProperties { onExit = { cancelFocusChange() } }
                .focusGroup(),
        ) {
            // the picture, sharp at the top…
            if (picture != null) AsyncImage(picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter)
            // …and the same picture frosted, faded in from the middle down: the glass the words sit on
            if (picture != null && !DrawSpeed.slow) AsyncImage(picture, null,
                Modifier.fillMaxSize().blur(36.dp)
                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                    .drawWithContent {
                        drawContent()
                        drawRect(Brush.verticalGradient(0f to Color.Transparent, 0.38f to Color.Transparent, 0.62f to Color.Black, 1f to Color.Black),
                            blendMode = BlendMode.DstIn)
                    },
                contentScale = ContentScale.Crop, alignment = Alignment.TopCenter)
            // a soft darkening so the words read on any picture
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.05f), 0.4f to Color.Black.copy(alpha = 0.15f),
                0.75f to Color.Black.copy(alpha = 0.5f), 1f to Color.Black.copy(alpha = 0.72f))))
            Box(Modifier.fillMaxSize().border(1.dp, Color.White.copy(alpha = 0.10f), shape))

            Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = if (compact) 20.dp else 40.dp)) {
                Spacer(Modifier.height(h * (if (compact) 0.34f else 0.36f)))
                // the name, as the film's logo when it has one
                val logo = api.logo(film, 800)
                var logoOk by remember(logo) { mutableStateOf(false) }
                Box(contentAlignment = Alignment.BottomStart) {
                    if (!logoOk) Text(film.title, fontSize = if (compact) 30.sp else 40.sp, fontWeight = FontWeight.Bold, color = Color.White,
                        lineHeight = if (compact) 34.sp else 44.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (logo != null) AsyncImage(logo, film.title, Modifier.heightIn(max = if (compact) 70.dp else 100.dp).widthIn(max = if (compact) 260.dp else 440.dp),
                        contentScale = ContentScale.Fit, alignment = Alignment.BottomStart, onSuccess = { logoOk = true })
                }
                Spacer(Modifier.height(16.dp))
                // Play, then round glass buttons
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    WhitePill(if (film.progress > 0.01f) "Resume" else "Play", Modifier.startFocus(first)) {
                        if (film.isFolderLike) onFullPage(film) else onPlay(film)
                    }
                    var fav by remember(film.id, film.favorite) { mutableStateOf(film.favorite) }
                    GlassRound(if (fav) JbIcons.check else JbIcons.plus, if (fav) "On My list" else "Add to My list", on = fav) {
                        val to = !fav; fav = to
                        scope.launch { if (!api.setFavorite(film, to)) fav = !to }
                    }
                    if (!film.isFolderLike) DownloadButton(api, film, compact = true)
                    var seen by remember(film.id, film.played) { mutableStateOf(film.played) }
                    GlassRound(if (seen) JbIcons.eye else JbIcons.eyeOff, if (seen) "Watched" else "Mark as watched", on = seen) {
                        val to = !seen; seen = to
                        scope.launch { if (!api.setPlayed(film, to)) seen = !to }
                    }
                }
                Spacer(Modifier.height(18.dp))
                // the facts and story on the left, the cast on the right (under each other on a phone)
                val facts: @Composable () -> Unit = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            film.year?.let { Text(it.toString(), fontSize = 15.sp, color = Color.White.copy(alpha = 0.9f)) }
                            film.runTimeTicks.takeIf { it > 0 }?.let { Text(formatRuntime(it / 10_000_000), fontSize = 15.sp, color = Color.White.copy(alpha = 0.9f)) }
                            film.officialRating?.let {
                                Text(it, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Color.White.copy(alpha = 0.85f),
                                    modifier = Modifier.border(1.dp, Color.White.copy(alpha = 0.5f), RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp))
                            }
                            film.communityRating?.takeIf { it > 0 }?.let {
                                Text("★ " + "%.1f".format(java.util.Locale.ROOT, it), fontSize = 15.sp, color = Color(0xFFFACC15))
                            }
                        }
                        film.overview?.takeIf { it.isNotBlank() }?.let {
                            ExpandableText(it, lines = 4, fontSize = 15.sp, lineHeight = 23.sp, color = Color.White.copy(alpha = 0.88f))
                        }
                        film.genres.takeIf { it.isNotEmpty() }?.let {
                            Text(it.take(4).joinToString(" · "), fontSize = 13.sp, color = Color.White.copy(alpha = 0.6f))
                        }
                    }
                }
                val actors = film.people.filter { it.type == "Actor" || it.type == "GuestStar" }.map { it.name }.distinct()
                val cast: @Composable () -> Unit = {
                    if (actors.isNotEmpty()) Text(buildAnnotatedString {
                        withStyle(SpanStyle(color = Color.White.copy(alpha = 0.55f))) { append("Cast: ") }
                        withStyle(SpanStyle(color = Color.White.copy(alpha = 0.92f))) { append(actors.take(8).joinToString(", ")) }
                        if (actors.size > 8) withStyle(SpanStyle(color = Color.White.copy(alpha = 0.55f), fontStyle = FontStyle.Italic)) { append(", more…") }
                    }, fontSize = 15.sp, lineHeight = 23.sp)
                }
                if (compact) Column(verticalArrangement = Arrangement.spacedBy(14.dp)) { facts(); cast() }
                else Row(horizontalArrangement = Arrangement.spacedBy(36.dp)) {
                    Box(Modifier.weight(1.55f)) { facts() }
                    Box(Modifier.weight(1f)) { cast() }
                }
                // films the server finds like it: a row of posters, one click shows that one here instead
                if (alike.isNotEmpty()) {
                    Spacer(Modifier.height(30.dp))
                    Text("You might also like", fontSize = if (compact) 17.sp else 19.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                    Spacer(Modifier.height(12.dp))
                    val per = if (compact) 3 else 6
                    val gap = if (compact) 10.dp else 14.dp
                    val cardW = (w - (if (compact) 40.dp else 80.dp) - gap * (per - 1)) / per
                    Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                        alike.take(per).forEach { a -> Box(Modifier.width(cardW)) { PosterTile(api, a, cardW) { film = a } } }
                    }
                }
                // room for the All details button, which stays in the corner
                Spacer(Modifier.height(96.dp))
            }
            // everything else (cast photos, versions, sound and subtitles, film series) is on the film's own page:
            // a champagne button that stays in the bottom right corner
            Box(Modifier.align(Alignment.BottomEnd).then(if (compact) Modifier.navigationBarsPadding() else Modifier)
                .padding(end = if (compact) 16.dp else 28.dp, bottom = if (compact) 16.dp else 26.dp)) {
                AllDetailsButton { onFullPage(film) }
            }
            // close, top right
            Box(Modifier.align(Alignment.TopEnd).then(if (compact) Modifier.safeDrawingPadding() else Modifier).padding(16.dp)) {
                GlassRound(JbIcons.close, "Close", plain = true, onClick = onClose)
            }
        }
    }
}

@Composable
private fun WhitePill(label: String, modifier: Modifier, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val lit = source.collectIsHighlightedAsState().value || source.collectIsHoveredAsState().value
    Row(modifier.height(46.dp).graphicsLayer { val k = if (lit) 1.04f else 1f; scaleX = k; scaleY = k }
        .clip(RoundedCornerShape(50)).background(if (lit) Jb.accent else Color.White)
        .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick).padding(horizontal = 26.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Image(JbIcons.play, null, Modifier.size(18.dp), colorFilter = ColorFilter.tint(Color.Black))
        Spacer(Modifier.width(8.dp))
        Text(label, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Color.Black)
    }
}

/** A round glass button; [on] tints it champagne (on My list, watched); [plain] is just the icon (close). */
@Composable
private fun GlassRound(icon: androidx.compose.ui.graphics.vector.ImageVector, description: String, on: Boolean = false, plain: Boolean = false,
                       onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val lit = source.collectIsHighlightedAsState().value || source.collectIsHoveredAsState().value
    Box(Modifier.size(44.dp).clip(CircleShape)
        .background(when { lit -> Color.White.copy(alpha = 0.24f); plain -> Color.Black.copy(alpha = 0.25f); else -> Color.White.copy(alpha = 0.10f) })
        .border(1.dp, if (plain) Color.Transparent else Color.White.copy(alpha = if (lit) 0.5f else 0.22f), CircleShape)
        .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick)
        .then(Modifier.semanticsDescription(description)), contentAlignment = Alignment.Center) {
        Image(icon, null, Modifier.size(20.dp), colorFilter = ColorFilter.tint(if (on) Jb.accent else Color.White))
    }
}

/** "All details": the popup's way on to the film's full page, champagne so it can't be missed. */
@Composable
private fun AllDetailsButton(onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val lit = source.collectIsHighlightedAsState().value || source.collectIsHoveredAsState().value
    Row(Modifier.height(48.dp).graphicsLayer { val k = if (lit) 1.05f else 1f; scaleX = k; scaleY = k }
        .shadow(16.dp, RoundedCornerShape(50)).clip(RoundedCornerShape(50))
        .background(if (lit) Color(0xFFF6E2B8) else Jb.accent)
        .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick)
        .padding(start = 18.dp, end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Image(JbIcons.info, null, Modifier.size(20.dp), colorFilter = ColorFilter.tint(Color.Black))
        Spacer(Modifier.width(8.dp))
        Text("All details", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color.Black)
        Spacer(Modifier.width(6.dp))
        Image(JbIcons.chevron, null, Modifier.size(16.dp), colorFilter = ColorFilter.tint(Color.Black))
    }
}

private fun Modifier.semanticsDescription(text: String) = this.semantics { contentDescription = text }
