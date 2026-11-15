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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.ui.unit.Dp
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
 * card (sharp, only darkened towards the foot where its words sit). Play, My list, download and watched are
 * right there; "All details" leads on to the film's full page. Back, × or a click outside close it.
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
    val isTv = LocalIsTv.current
    BoxWithConstraints(Modifier.fillMaxSize().graphicsLayer { alpha = appear }.background(Color.Black.copy(alpha = 0.45f)).tapToClose(onClose),
        contentAlignment = Alignment.Center) {
        val compact = maxWidth < 600.dp
        // a TV's screen is few dp wide and low, so the card at its usual sizes filled it: there the card and all in it are
        // drawn smaller, leaving it in the middle of the screen with Home around it, as on a PC
        val tvScale = if (isTv && maxHeight < 600.dp) 0.7f else 1f
        val roomW = maxWidth / tvScale
        val roomH = maxHeight / tvScale
        val w = if (compact) roomW else min(roomW - 64.dp, if (tvScale < 1f) 820.dp else 900.dp)
        val h = if (compact) roomH else min(roomH * (if (tvScale < 1f) 0.88f else 0.92f), 860.dp)
        val shape = RoundedCornerShape(if (compact) 0.dp else 26.dp)
        val px = with(LocalDensity.current) { (w * tvScale).roundToPx() }.coerceAtMost(1920)
        // an upright card (a phone) shows the film's poster, a wide one its backdrop, as Home's banner does
        val tall = w < h * 0.8f
        val picture = api.background(film, px, tall)
        val ambientHash = if (tall) film.posterHash ?: film.backdropHash else film.backdropHash
        Scaled(tvScale) {
        Box(
            Modifier.size(w, h)
                .graphicsLayer { val k = 0.95f + 0.05f * appear; scaleX = k; scaleY = k; translationY = (1f - appear) * 20.dp.toPx() }
                // its deep shadow only where shadows are cheap (a TV's or a slow device's chip draws it on every frame of the opening)
                .then(if (isTv || DrawSpeed.slow) Modifier else Modifier.shadow(48.dp, shape)).clip(shape).background(Color(0xFF101014))
                .swallowsTaps()
                .focusProperties { onExit = { cancelFocusChange() } }
                .focusGroup(),
        ) {
            // as on Home: the film's own soft colours (its BlurHash stretched, at half strength on near-black) behind it all,
            // and its picture at the top fading out into them, mostly gone by the Play row, so the words under it read clearly
            val ambient = remember(ambientHash) { ambientHash?.let { Ambient.image(it) } }
            Box(Modifier.fillMaxSize().background(Color(0xFF050505)))
            if (ambient != null) androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                drawImage(ambient, dstSize = androidx.compose.ui.unit.IntSize(size.width.toInt(), size.height.toInt()),
                    alpha = 0.5f, filterQuality = androidx.compose.ui.graphics.FilterQuality.High)
            }
            if (picture != null) {
                // a phone's poster sits a little higher and fades out sooner than Home's, so the story under Play is on its
                // colours, not on the picture; its top fades softly under the status icons
                if (tall) Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).graphicsLayer {
                        translationY = -0.1f * size.height
                        compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen
                    }.drawWithContent {
                        drawContent()
                        drawRect(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.3f), 0.16f to Color.Black, 0.4f to Color.Black,
                            0.62f to Color.Black.copy(alpha = 0.55f), 0.8f to Color.Black.copy(alpha = 0.12f), 0.92f to Color.Transparent),
                            blendMode = androidx.compose.ui.graphics.BlendMode.DstIn)
                    }) {
                    BackdropImage(picture, poster = false)
                } else Box(Modifier.fillMaxWidth().height(h * 0.62f)
                    .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
                    .drawWithContent {
                        drawContent()
                        drawRect(Brush.verticalGradient(0f to Color.Black, 0.4f to Color.Black, 0.98f to Color.Transparent),
                            blendMode = androidx.compose.ui.graphics.BlendMode.DstIn)
                    }) {
                    BackdropImage(picture, poster = false)
                }
            }
            // a light darkening from the foot, so the words read on any picture
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.4f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.35f))))
            Box(Modifier.fillMaxSize().border(1.dp, Color.White.copy(alpha = 0.10f), shape))

            Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = if (compact) 20.dp else 40.dp)) {
                // a phone: the words sit low, so "You might also like" and its posters (their names too) end just above
                // the screen's foot; never higher than before. Elsewhere as before, under the picture
                val foot = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 8.dp
                PushDown(minTop = h * (if (compact) 0.34f else 0.36f), endAt = if (compact) h - foot else 0.dp) {
                Column {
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
                    if (!film.isFolderLike) DownloadButton(api, film, compact = true)
                    // everything else (cast photos, versions, sound and subtitles, film series) is on the film's own page
                    AllDetailsButton { onFullPage(film) }
                }
                Spacer(Modifier.height(18.dp))
                // the year, length, ratings and story (genres and the cast is on the film's own page)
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
                    }
                }
                Column(Modifier.widthIn(max = 720.dp)) { facts() }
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
                }
                }
                Spacer(Modifier.height(32.dp))
            }
            // close, top right
            Box(Modifier.align(Alignment.TopEnd).then(if (compact) Modifier.safeDrawingPadding() else Modifier).padding(16.dp)) {
                GlassRound(JbIcons.close, "Close", plain = true, onClick = onClose)
            }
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

/** "All details": the card's way on to the film's full page, a clear glass pill beside Play. */
@Composable
private fun AllDetailsButton(onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val lit = source.collectIsHighlightedAsState().value || source.collectIsHoveredAsState().value
    Row(Modifier.height(46.dp).graphicsLayer { val k = if (lit) 1.05f else 1f; scaleX = k; scaleY = k }
        .clip(RoundedCornerShape(50))
        .background(Color.White.copy(alpha = if (lit) 0.24f else 0.12f))
        .border(1.dp, Color.White.copy(alpha = if (lit) 0.5f else 0.25f), RoundedCornerShape(50))
        .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick)
        .padding(start = 18.dp, end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Image(JbIcons.info, null, Modifier.size(19.dp), colorFilter = ColorFilter.tint(Color.White))
        Spacer(Modifier.width(8.dp))
        Text("All details", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
        Spacer(Modifier.width(6.dp))
        Image(JbIcons.chevron, null, Modifier.size(15.dp), colorFilter = ColorFilter.tint(Color.White.copy(alpha = 0.8f)))
    }
}

private fun Modifier.semanticsDescription(text: String) = this.semantics { contentDescription = text }

/**
 * [content] at least [minTop] down, and lower still when that leaves room: its foot at [endAt] (0: just [minTop]).
 * It only ever moves down, so a long story or a big text size still starts where it always did.
 */
@Composable
private fun PushDown(minTop: Dp, endAt: Dp, content: @Composable () -> Unit) {
    androidx.compose.ui.layout.Layout(content) { ms, c ->
        val placed = ms.map { it.measure(c.copy(minHeight = 0, maxHeight = androidx.compose.ui.unit.Constraints.Infinity)) }
        val ch = placed.maxOfOrNull { it.height } ?: 0
        val height = maxOf(minTop.roundToPx() + ch, endAt.roundToPx())
        layout(c.maxWidth, height) { placed.forEach { it.place(0, height - ch) } }
    }
}
