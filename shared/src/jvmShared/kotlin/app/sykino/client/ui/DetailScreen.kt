// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.hoverable
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import app.sykino.client.ui.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.animation.animateContentSize
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.ContentScale
import coil3.compose.LocalPlatformContext
import app.sykino.client.LocalPlatform
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.sykino.client.data.Franchise
import app.sykino.client.data.Item
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Person
import app.sykino.client.data.formatRuntime
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import app.sykino.client.data.automationKeys
import app.sykino.client.data.reachFrom
import androidx.compose.runtime.rememberCoroutineScope

/** What a film or show's page last showed, so opening it again draws it whole at once. */
private class Shown(val item: Item, val nextUp: Item?, val seasons: List<Item>, val season: Item?, val episodes: List<Item>?,
                    val includedIn: List<Franchise> = emptyList())
private val shown = object : LinkedHashMap<String, Shown>(32, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Shown>?) = size > 40
}

/** A film or show: big backdrop, info, Play / Resume / From start; shows get seasons + episodes. */
@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
fun DetailScreen(api: Jellyfin, start: Item, onPlay: (Item, Boolean, String?) -> Unit, onPerson: (Person) -> Unit, onGenre: (String) -> Unit, onBack: () -> Unit,
                 onWatchTogether: ((Item, Boolean) -> Unit)? = null, onFranchise: ((Franchise) -> Unit)? = null,
) {
    var roomFor by remember { mutableStateOf<Item?>(null) }
    val scope = rememberCoroutineScope()
    // several episodes picked at once (a hold starts it), to mark watched or not together
    val picking = rememberPicking(start.id)
    val key = "${api.session.serverUrl}|${api.session.userId}|${start.id}"
    // the page as it last showed, or as fetched ahead (the mouse on its tile, a finger on it): it then opens whole
    val before = remember(key) {
        synchronized(shown) { shown[key] } ?: api.fetchedAhead(start)?.let { a -> Shown(a.item, a.nextUp, a.seasons, a.season, a.episodes, a.includedIn) }
    }
    // the page as it last showed, but with how far in, watched and favourite from the item it was opened with: that
    // comes from a list loaded just now (Continue watching), so it's newer than what the page showed before
    var item by remember(start.id) { mutableStateOf(before?.item?.copy(positionTicks = start.positionTicks, played = start.played,
        favorite = start.favorite) ?: start) }
    fun toggleFavorite() {
        val now = !item.favorite
        item = item.copy(favorite = now)
        scope.launch { if (!api.setFavorite(item, now) && item.favorite == now) item = item.copy(favorite = !now) }
    }
    // test runs: JB_TEST_TOGETHER=1 opens "Watch … together?" on a film (for screenshots)
    if (System.getenv("JB_TEST_TOGETHER") != null) LaunchedEffect(start.id) {
        kotlinx.coroutines.delay(2500)
        if (onWatchTogether != null && item.type == "Movie") roomFor = item
    }
    var seasons by remember(start.id) { mutableStateOf(before?.seasons ?: emptyList()) }
    var season by remember(start.id) { mutableStateOf(before?.season) }
    var episodes by remember(start.id) { mutableStateOf(before?.episodes) }
    var episodesOf by remember(start.id) { mutableStateOf(before?.episodes?.let { before.season?.id }) }
    var nextUp by remember(start.id) { mutableStateOf(before?.nextUp) }
    // a series' quality tags come from the episode it would play next (its file), asked for once that's known
    var nextSource by remember(start.id) { mutableStateOf<app.sykino.client.data.Source?>(null) }
    if (start.type == "Series") LaunchedEffect(nextUp?.id) { nextSource = nextUp?.let { n -> n.sources.firstOrNull() ?: runCatching { api.item(n.id) }.getOrNull()?.sources?.firstOrNull() } }
    // the lower part (title, buttons, cast, seasons and episodes) shows once the details are in, all at
    // once, so nothing pops in later and pushes the page up; never waits more than a moment
    var ready by remember(start.id) { mutableStateOf(before != null) }
    val shownAlpha by animateFloatAsState(if (ready) 1f else 0f, tween(if (before != null || LocalPerformance.current) 0 else 260), label = "ready")
    val isSeries = start.type == "Series"
    val playFocus = rememberStartFocus()
    var version by remember(start.id) { mutableStateOf<String?>(null) }   // chosen file when a film has several
    var versionMenu by remember { mutableStateOf(false) }
    // sound and subtitles picked here (Jellyfin stream index; subtitle -1 = off), null = Jellyfin's own pick
    var audioPick by remember(start.id, version) { mutableStateOf<Int?>(null) }
    var subPick by remember(start.id, version) { mutableStateOf<Int?>(null) }
    var trackMenu by remember { mutableStateOf<String?>(null) }
    var about by remember { mutableStateOf(false) }
    var identify by remember { mutableStateOf(false) }
    var toPlaylist by remember { mutableStateOf(false) }
    // the Download button's choices and questions, drawn over the whole page
    val downloadPopups = remember { mutableStateOf<(@Composable () -> Unit)?>(null) }
    var deleting by remember { mutableStateOf(false) }
    var deleteProblem by remember { mutableStateOf<String?>(null) }
    // the film series this is part of, by the cast; looked for with the details, so the page is laid out once
    var includedIn by remember(start.id) { mutableStateOf(before?.includedIn ?: emptyList()) }

    BackHandler(onBack = onBack)

    // asked again when something was just watched (the film played from this page and stopped: the page stays built
    // under the player), so Resume, the next episode and the episodes' progress are as the film was left
    val watchVersion = app.sykino.client.data.WatchChanged.version
    val openedAt = remember(start.id) { watchVersion }
    LaunchedEffect(start.id, watchVersion) {
        // (an episode ending as the next one starts says so too: the page waits until the player has closed)
        if (watchVersion != openedAt) app.sykino.client.AppVisibility.awaitQuiet()
        val giveUp = launch { delay(1200); ready = true }
        try {
            val sets = if (onFranchise != null) async { runCatching { api.franchisesWith(start) }.getOrDefault(emptyList()) } else null
            // a series' details, next episode and seasons are asked for all at once, not one after another
            val nextJob = if (isSeries) async { runCatching { api.playable(start) }.getOrNull() } else null
            val allJob = if (isSeries) async { runCatching { api.seasons(start.id) }.getOrDefault(emptyList()) } else null
            val full = runCatching { api.item(start.id) }.getOrNull()
            if (isSeries) {
                val next = nextJob!!.await()
                val all = allJob!!.await()
                // keep the season the person was looking at when the page comes back
                val pick = all.firstOrNull { it.id == season?.id } ?: all.firstOrNull { it.id == next?.seasonId } ?: all.firstOrNull()
                val eps = pick?.let { runCatching { api.episodes(start.id, it.id) }.getOrNull() }
                nextUp = next; seasons = all
                if (eps != null) { episodes = eps; episodesOf = pick.id }
                season = pick
            }
            full?.let { item = it }
            sets?.await()?.let { includedIn = it }
        } finally {
            giveUp.cancel(); ready = true
        }
        synchronized(shown) { shown[key] = Shown(item, nextUp, seasons, season, episodes?.takeIf { episodesOf == season?.id }, includedIn) }
    }
    LaunchedEffect(season?.id) {
        val s = season ?: return@LaunchedEffect
        if (episodesOf == s.id) return@LaunchedEffect
        episodes = null
        episodes = runCatching { api.episodes(start.id, s.id) }.getOrNull() ?: emptyList()
        episodesOf = s.id
        synchronized(shown) { shown[key] = Shown(item, nextUp, seasons, s, episodes, includedIn) }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(Jb.bg)) {
        val compact = maxWidth < 600.dp
        val pageWidth = maxWidth
        // TVs are ~540dp tall: tighter, so the cast (with names) still fits on the first screen
        val short = maxHeight < 600.dp
        // the same side margin as Home, so the title doesn't move sideways when a film opens from there
        val isTv = LocalIsTv.current
        // the heart in the top corner, mirroring Back ([PageBack]: 6 dp in on a narrow window, else 14)
        val backIn = if (with(androidx.compose.ui.platform.LocalDensity.current) {
            androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width.toDp() } < 720.dp) 6.dp else 14.dp
        val gutter = pageGutter(maxWidth, compact)
        // a TV draws the words, buttons and cast smaller, so the whole film fits on the screen with the
        // title near the middle; [g] is the gutter in those smaller units, so the edges still line up
        // a film's page that still runs past the screen's foot with its banner as short as it goes (a small
        // phone, a phone on its side, a low window) draws its words and pictures smaller until it fits
        // Worked out afresh each time the page opens (under the page's fade-in, so the shrink isn't seen): a size kept
        // from earlier could only ever get smaller, so a page measured once while the phone was half back from the
        // background (bars not settled yet) stayed small, and shrank a little more on every return
        // and anew whenever the room changes (the bars at the foot too), so a squeeze that passes is undone
        val footBar = WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding()
        var fit by remember(start.id, maxWidth, maxHeight, footBar) { mutableStateOf(1f) }
        val tvScale = (if (isTv && short) TV_DETAIL_SCALE else 1f) * fit
        val g = gutter / tvScale
        val aboutOrNull: (() -> Unit)? = if (factRows(item).isNotEmpty() || item.genres.isNotEmpty()) ({ about = true }) else null
        val density = LocalDensity.current
        val px = with(density) { maxWidth.roundToPx() }.coerceAtMost(1920)

        val tall = maxWidth < maxHeight * 0.8f
        // a film on a wide screen: its picture fills the page, clear behind the title and buttons, then fading to a steady
        // middle dark where the cast stands, so their photos stand out at a glance (never the solid band it used to be). Painted once, so it costs no more than before. A
        // series' page scrolls its episodes over the picture, and a phone shows the poster: those end in the page's colour
        val whole = !isSeries && !tall
        // where Cast & Crew starts on the page: the picture's shade begins there (measured, as the page's layout moves it)
        val castAt = remember { mutableStateOf<Float?>(null) }
        // a phone: where the title starts, so the poster above it stays clear and only fades from there down
        val titleAt = remember { mutableStateOf<Float?>(null) }
        // a phone: where the story starts; the poster (its whole width, never cropped) is clear above it and fades softly there
        val storyAt = remember { mutableStateOf<Float?>(null) }
        var pageTop by remember { mutableStateOf(0f) }
        val picture = api.background(item, px, tall)
        val pictureH = if (whole || tall) maxHeight else maxHeight * 0.8f
        // a soft shade behind the title, story, tags and buttons on every picture, so the white words and glass buttons
        // read on a light one (snow, sky, a bright room); on a dark one it hardly shows
        Box(Modifier.fillMaxWidth().height(pictureH)
            .onGloballyPositioned { pageTop = it.positionInRoot().y }
            .then(if (whole) Modifier.castShade { castAt.value?.let { it - pageTop } } else Modifier)
            .then(if (!tall) Modifier.readingShade { titleAt.value?.let { it - pageTop } } else Modifier)
            .then(if (tall) Modifier.titleShade({ titleAt.value?.let { it - pageTop } }, { storyAt.value?.let { it - pageTop } }) else Modifier)
            .paintOnce()) {
            picture?.let { BackdropImage(it, poster = tall && api.poster(item, 1) != null, if (LocalPerformance.current) 0 else 500,
                fadeFrom = { storyAt.value?.let { it - pageTop - with(density) { 70.dp.toPx() } } ?: titleAt.value?.let { it - pageTop } }) }
            // the picture as Home shows it, so opening a film doesn't darken it: only a soft shade at the top (the icons)
            // and, at the very foot, a short eased fade into the page (no shade over the picture's lower part)
            Box(Modifier.fillMaxSize().background(if (whole || tall) Brush.verticalGradient(
                0f to Jb.bg.copy(alpha = 0.42f), 0.2f to Color.Transparent)
              else Brush.verticalGradient(
                0f to Jb.bg.copy(alpha = 0.42f), 0.2f to Color.Transparent, 0.84f to Color.Transparent,
                0.91f to Jb.bg.copy(alpha = 0.3f), 0.97f to Jb.bg.copy(alpha = 0.75f), 1f to Jb.bg)))
        }

        val list = rememberLazyListState()
        // a TV: opens at the top and scrolls only as far as what's focused needs (its default centres Play and
        // pushes the banner and title up); the first screen ends with the cast's names
        val keepTop = remember(density, isTv) { if (isTv) with(density) { KeepVisible(24.dp.toPx(), 24.dp.toPx()) } else null }
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides
            (keepTop ?: androidx.compose.foundation.gestures.LocalBringIntoViewSpec.current)) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = list,
            // a film's page fits on one screen: no pulling or bouncing unless there is really more below
            userScrollEnabled = isSeries || list.canScrollForward || list.canScrollBackward,
            flingBehavior = rememberGlide(),
            contentPadding = PaddingValues(bottom = if (isSeries) 50.dp else 0.dp),
            verticalArrangement = Arrangement.spacedBy(if (short) 8.dp else 16.dp),
        ) {
            item {
              val cast = castOf(item)
              val bars = WindowInsets.safeDrawing.asPaddingValues()
              // the banner is as tall as Home's and the title, its line, the story and the buttons sit at its foot in
              // the same places and sizes as on Home, so opening a film from Home only fades; the rest follows below
              val heroHeight = when { compact -> maxHeight * 0.615f; short -> maxHeight * 0.56f; else -> maxHeight * 0.64f }
              val arrive = Modifier.graphicsLayer { alpha = shownAlpha; translationY = (1f - shownAlpha) * 14.dp.toPx() }
              // a film's page fits on one screen: the banner gives up height so its cast and series end at the foot
              // a series' too, a little, so its episodes show whole, their stories to the last line
              HeroOver(heroHeight, page = maxHeight - bars.calculateBottomPadding(), least = if (isSeries) 0.75f else 0f, onOver = { over -> fit = (fit * over * 0.99f).coerceAtLeast(0.45f) }, hero = {
                Box(Modifier.fillMaxWidth()) {
                  PageBack(onBack, inset = bars.calculateStartPadding(androidx.compose.ui.unit.LayoutDirection.Ltr), Modifier.safeDrawingPadding(),
                      big = app.sykino.client.LocalPlatform.current.isPc)
                  // a phone and a PC: an admin's Edit up in the top right, Back's button level with it, the same distance in
                  // from the other side (a TV keeps it in the row, where the remote goes)
                  // a show still on air: its next episode's air day and the alert bell sit there too, left of Edit, so
                  // they take no room under the title (a TV keeps them under it, where the remote goes)
                  val editHere = !isTv && api.session.isAdmin && !item.isEpisode
                  val airHere = !isTv && isSeries
                  if (editHere || airHere) Box(Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(top = 14.dp)
                      .offset(x = bars.calculateEndPadding(androidx.compose.ui.unit.LayoutDirection.Ltr) - backIn)) {
                      Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                          if (airHere) AirCorner(api, item)
                          if (editHere) app.sykino.client.PlayerButton(JbIcons.edit, "Edit", { identify = true }, glass = true,
                              size = if (app.sykino.client.LocalPlatform.current.isPc) PAGE_BIG else 44.dp, iconSize = if (app.sykino.client.LocalPlatform.current.isPc) PAGE_BIG_ICON else 22.dp)
                      }
                  }
                  Box(Modifier.align(Alignment.BottomStart).padding(top = 72.dp)) { Scaled(tvScale) {
                  // a phone: the title, its line and the buttons sit close above the story below them
                  Column(arrive.onGloballyPositioned { titleAt.value = it.positionInRoot().y }.padding(start = g, end = g, bottom = if (compact) 4.dp else 18.dp).widthIn(max = 620.dp).fillMaxWidth(if (compact) 1f else 0.55f),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    // the poster behind already shows the title artwork: plain text here then
                    val logo = if (tall && api.poster(item, 1) != null) null else api.logo(item, 800)
                    var logoOk by remember(logo) { mutableStateOf(false) }
                    Box(contentAlignment = Alignment.BottomStart) {
                        // a phone: always one line, a long name in smaller letters rather than a second line
                        if (!logoOk && compact) androidx.compose.foundation.text.BasicText(item.name,
                            style = androidx.compose.material3.LocalTextStyle.current.merge(color = androidx.compose.material3.LocalContentColor.current,
                                fontSize = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.02).em, lineHeight = 1.15.em, shadow = androidx.compose.ui.graphics.Shadow(Color.Black.copy(alpha = 0.8f), androidx.compose.ui.geometry.Offset(0f, 2f), 24f)),
                            maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
                            autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(minFontSize = 14.sp, maxFontSize = 30.sp, stepSize = 0.5.sp))
                        else if (!logoOk) Text(item.name, fontSize = 40.sp, fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.6).sp, lineHeight = 44.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            // the same soft shadow as Home's banner: lost on a dark picture, readable on a light one
                            style = androidx.compose.ui.text.TextStyle(shadow = androidx.compose.ui.graphics.Shadow(Color.Black.copy(alpha = 0.8f), androidx.compose.ui.geometry.Offset(0f, 2f), 24f)))
                        if (logo != null) AsyncImage(logo, item.name,
                            Modifier.heightIn(max = if (compact || short) 70.dp else 110.dp).widthIn(max = if (compact) 260.dp else 420.dp),
                            contentScale = ContentScale.Fit, alignment = Alignment.BottomStart, onSuccess = { logoOk = true })
                    }
                    // quality tags: the chosen file's, or for a series the episode it would play next
                    MetaLine(item, isSeries, if (isSeries) nextSource else item.sources.firstOrNull { it.id == version } ?: item.sources.firstOrNull())
                    // a TV: when the next episode comes and the alert switch, under the title (elsewhere: up in the corner)
                    if (isSeries && isTv) NextEpisodeNote(api, item)
                    // the story where Home has it (a phone keeps it lower down, as Home leaves it out there)
                    if (!compact) item.overview?.let { Unspoiled(item) { ExpandableText(it, lines = if (short) 2 else 3, fontSize = 15.sp, lineHeight = 21.sp, color = Jb.textDim) } }
                    val buttons: @Composable () -> Unit = {
                        val target = if (isSeries) nextUp else item
                        val resume = target != null && target.progress > 0.01f
                        val label = when {
                            isSeries && target != null && target.isEpisode ->
                                if (resume) "Resume S${target.parentIndexNumber ?: 1}:E${target.indexNumber ?: 1}" else "Play S${target.parentIndexNumber ?: 1}:E${target.indexNumber ?: 1}"
                            resume -> "Resume"
                            else -> "Play"
                        }
                        // the picks travel with the film to the player
                        fun play(t: Item, fromStart: Boolean) {
                            if (!isSeries && (audioPick != null || subPick != null)) app.sykino.client.startTracks =
                                app.sykino.client.StartTracks(t.id, audioPick, subPick)
                            onPlay(t, fromStart, version)
                        }
                        JbButton(label, { target?.let { play(it, false) } }, icon = JbIcons.play, primary = true,
                            enabled = target != null, modifier = Modifier.startFocus(playFocus))
                        if (resume) JbButton(if (compact) null else "From start", { target?.let { play(it, true) } },
                            icon = JbIcons.replay, round = compact, description = "From start")
                        // a SyncPlay room: everyone who joins watches in step
                        if (onWatchTogether != null && target != null)
                            JbButton(if (compact) null else "Watch party", { roomFor = target }, icon = JbIcons.people, round = compact,
                                description = "Watch party")
                        // a film's sound and subtitles, each opening its list (sound only when there's a choice)
                        if (!isSeries) (item.sources.firstOrNull { it.id == version } ?: item.sources.firstOrNull())?.let { s ->
                            if (s.audio.size > 1) JbButton(null, { trackMenu = "audio" }, icon = JbIcons.audio, round = true, iconSize = 22.dp, description = "Sound")
                            if (s.subtitles.isNotEmpty()) JbButton(null, { trackMenu = "subs" }, icon = JbIcons.subtitles, round = true, iconSize = 22.dp, description = "Subtitles")
                        }
                        // on a TV instead: the phone (or PC) becomes its remote
                        if (target != null && !LocalPlatform.current.isTv) JbButton(if (compact) null else "Cast", {
                            // where it was left as the server has it now: this page may be from before the last cast
                            // or a watch elsewhere, and its own spot would start the film over (or from an old point)
                            scope.launch {
                                val now = withTimeoutOrNull(2500) { runCatching { api.item(target.id) }.getOrNull() } ?: target
                                CastUi.request = CastRequest(now, if (now.resumable) now.positionTicks / 10_000 else 0L,
                                    version, audioPick, subPick ?: -1)
                            }
                        }, icon = JbIcons.cast, round = compact, description = "Play on a TV")
                        // download for offline viewing (phones, when the admin allows it)
                        if (target != null && !target.isFolderLike) DownloadButton(api, target, compact,
                            show = item.takeIf { isSeries }, season = season.takeIf { isSeries },
                            franchise = includedIn.firstOrNull { it.films.size > 1 }.takeIf { !isSeries && !item.isEpisode },
                            popups = downloadPopups)
                        // director, writers and the rest, in a panel: its button sits by "Cast & Crew", here only with no cast
                        if ((factRows(item).isNotEmpty() || item.genres.isNotEmpty()) && cast.isEmpty())
                            JbButton(null, { about = true }, icon = JbIcons.info, round = true, iconSize = 22.dp, tint = Jb.accent, description = aboutTitle(item))
                        JbButton(null, {
                            val was = item
                            val now = !item.played
                            item = item.copy(played = now, positionTicks = 0)
                            // the server didn't take it (offline): back to how it was, so the page doesn't say otherwise
                            scope.launch { if (!api.setPlayed(item, now) && item.played == now) item = item.copy(played = was.played, positionTicks = was.positionTicks) }
                        }, icon = JbIcons.check, round = true, iconSize = 22.dp, tint = if (item.played) Jb.accent else null,
                            description = if (item.played) "Mark as unwatched" else "Mark as watched")
                        JbButton(null, ::toggleFavorite, icon = if (item.favorite) JbIcons.heartFilled else JbIcons.heart, round = true, iconSize = 22.dp,
                            tint = if (item.favorite) Jb.gold else null,
                            description = if (item.favorite) "Remove from favorites" else "Add to favorites")
                        // a film: Like / Not interested, for "Because you…" on Home (this profile only); pressed again, neither
                        if (item.type == "Movie") {
                            fun rate(want: Boolean) {
                                val was = item.liked
                                val now = if (was == want) null else want
                                item = item.copy(liked = now)
                                scope.launch {
                                    if (!api.setLiked(item, now) && item.liked == now) item = item.copy(liked = was)
                                    else app.sykino.client.data.LibraryChanged.bump()
                                }
                            }
                            JbButton(null, { rate(true) }, icon = if (item.liked == true) JbIcons.thumbUpFilled else JbIcons.thumbUp, round = true, iconSize = 21.dp,
                                tint = if (item.liked == true) Jb.accent else null, description = if (item.liked == true) "Liked" else "Like")
                            JbButton(null, { rate(false) }, icon = if (item.liked == false) JbIcons.thumbDownFilled else JbIcons.thumbDown, round = true, iconSize = 21.dp,
                                tint = if (item.liked == false) Jb.accent else null, description = if (item.liked == false) "Not interested (press to undo)" else "Not interested")
                        }
                        // a film or an episode into a running order of one's own (or one shared with them)
                        if (!item.isFolderLike) JbButton(null, { toPlaylist = true }, icon = JbIcons.list, round = true, iconSize = 22.dp,
                            description = "Add to playlist")
                        // the admin can say which film this really is (wrong film picked for a dub or an odd file name, own poster, title and story)
                        if (isTv && api.session.isAdmin && !item.isEpisode) JbButton(null, { identify = true }, icon = JbIcons.edit, round = true,
                            iconSize = 22.dp, description = "Edit")
                    }
                    // a phone: Play always runs the whole width, the round buttons spread evenly on a line under it
                    if (compact) Layout(buttons, Modifier.padding(top = 6.dp).fillMaxWidth().enterFirst(playFocus.requester)) { ms, c ->
                        val w = c.maxWidth
                        val n = ms.size - 1
                        val first = ms.first().measure(c.copy(minWidth = w, maxWidth = w, minHeight = 0))
                        val each = if (n == 0) 0 else w / n
                        val rest = ms.drop(1).map { it.measure(c.copy(minWidth = 0, maxWidth = each.coerceIn(0, 52.dp.roundToPx()), minHeight = 0)) }
                        if (n == 0) layout(w, first.height) { first.place(0, 0) }
                        else {
                            val lineH = maxOf(46.dp.roundToPx(), rest.maxOf { it.height })
                            val y = first.height + 10.dp.roundToPx()
                            layout(w, y + lineH) {
                                first.place(0, 0)
                                rest.forEachIndexed { i, b -> b.place(i * each + (each - b.width) / 2, y + (lineH - b.height) / 2) }
                            }
                        }
                    }
                    else Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
                        // as tall as Home's Play and More info: the round buttons stick out a little instead of pushing the title up
                        // and as wide as its buttons: with Resume, From start and Watch party spelled out (a TV) the row
                        // runs on past the column over the backdrop, rather than squeezing the last buttons (the heart) away
                        modifier = Modifier.padding(top = 6.dp).layout { m, c ->
                            val row = m.measure(c.copy(minWidth = 0, maxWidth = androidx.compose.ui.unit.Constraints.Infinity,
                                minHeight = 0, maxHeight = androidx.compose.ui.unit.Constraints.Infinity))
                            val h = 46.dp.roundToPx()
                            layout(row.width.coerceAtMost(c.maxWidth), h) { row.place(0, (h - row.height) / 2) }
                        }.enterFirst(playFocus.requester)) { buttons() }
                  }
                  } }
                }
              }, lower = {
                Scaled(tvScale) {
                Column(arrive.padding(top = if (compact) 0.dp else 6.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(if (short) 7.dp else 11.dp)) {
                  Column(
                    Modifier.padding(horizontal = g).widthIn(max = 680.dp),
                    verticalArrangement = Arrangement.spacedBy(if (short) 7.dp else 11.dp),
                  ) {
                    val source = item.sources.firstOrNull { it.id == version } ?: item.sources.firstOrNull()
                    val style = LocalSettings.current?.filmDetails ?: app.sykino.client.data.Settings.FilmDetails.Tags
                    if (!isSeries && source != null && style != app.sykino.client.data.Settings.FilmDetails.Badges)
                        PictureSoundCard(source, style, item.sources.size > 1, audioPick, subPick,
                            onVersion = { versionMenu = true }, onAudio = { trackMenu = "audio" }, onSubs = { trackMenu = "subs" },
                            modifier = if (style == app.sykino.client.data.Settings.FilmDetails.Tags) Modifier.underButtons() else Modifier)
                    else androidx.compose.foundation.layout.FlowRow(Modifier.underButtons(), horizontalArrangement = Arrangement.spacedBy(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
                        itemVerticalAlignment = Alignment.CenterVertically) {
                        if (item.sources.size > 1) Chip("Version  ·  ${(source ?: item.sources.first()).label}") { versionMenu = true }
                    }
                    if (item.progress > 0.01f && !isSeries) ProgressLine(item.progress, item.runTimeTicks, item.positionTicks)
                    if (compact) item.overview?.let { Box(Modifier.onGloballyPositioned { storyAt.value = it.positionInRoot().y }) {
                        Unspoiled(item) { ExpandableText(it, lines = 2, fontSize = 15.sp, lineHeight = 23.sp) }
                    } }
                  }
                  if (!isSeries && cast.isNotEmpty()) Box(Modifier.onGloballyPositioned { castAt.value = it.positionInRoot().y }) {
                      CastAndSeries(api, cast, emptyList(), g, compact, short, isTv, aboutOrNull, onPerson, { onFranchise?.invoke(it) }) }
                  // a series' seasons and episodes sit at the bottom of the first screen, as a film's cast does,
                  // so the title and buttons stand at the same height on both
                  if (isSeries && seasons.isNotEmpty()) Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(if (short) 10.dp else 16.dp)) {
                    val firstSeason = remember { FocusRequester() }
                    LazyRow(
                        flingBehavior = rememberGlide(),
                        contentPadding = PaddingValues(horizontal = g),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.enterFirst(firstSeason),
                    ) {
                        itemsIndexed(seasons, key = { _, it -> it.id }, contentType = { _, _ -> "item" }) { i, s ->
                            Box(Modifier.rowEdges(i, seasons.size).firstOf(i, firstSeason)) { SeasonPill(s.name, s.id == season?.id) { season = s } }
                        }
                    }
                    val tileW = ((pageWidth / tvScale - g * 2) / (if (compact) 1.25f else 3.6f)).coerceIn(260.dp, 440.dp)
                    val eps = episodes
                    // how many episodes the season has, over its cards (its name is on the season's button above)
                    if (season != null) eps?.let {
                        Text(if (it.size == 1) "1 episode" else "${it.size} episodes", fontSize = 13.sp, color = Jb.textDim,
                            modifier = Modifier.padding(horizontal = g))
                    }
                    // another season loading keeps the row's height, so the page doesn't jump
                    var rowHeight by remember { mutableStateOf(0) }
                    val density2 = LocalDensity.current
                    if (eps == null) Box(Modifier.fillMaxWidth().height(maxOf(tileW * 0.66f, with(density2) { rowHeight.toDp() })),
                        contentAlignment = Alignment.Center) { Spinner() }
                    else {
                        val epState = rememberLazyListState()
                        val firstEp = remember { FocusRequester() }
                        val newEpisodes = rememberNewEpisodes(item, eps)
                        LazyRow(
                            state = epState,
                            modifier = Modifier.mouseDrag(epState).enterFirst(firstEp).onSizeChanged { rowHeight = maxOf(rowHeight, it.height) },
                            flingBehavior = rememberGlide(),
                            contentPadding = PaddingValues(horizontal = g),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            itemsIndexed(eps, key = { _, it -> it.id }, contentType = { _, _ -> "item" }) { i, ep -> Box(Modifier.rowEdges(i, eps.size).firstOf(i, firstEp)) { EpisodeTile(api, ep, tileW, isNew = newEpisodes.isNew(ep), picking = picking) {
                                newEpisodes.opened(ep)
                                // something is playing on a TV: the episode goes there too (the picker asks from where)
                                if (!isTv && app.sykino.client.cast.Casting.session?.active == true) scope.launch {
                                    val now = withTimeoutOrNull(2500) { runCatching { api.item(ep.id) }.getOrNull() } ?: ep
                                    CastUi.request = CastRequest(now, if (now.resumable) now.positionTicks / 10_000 else 0L)
                                } else onPlay(ep, false, null)
                            } } }
                        }
                    }
                  }
                }
                }
              })
            }

            val cast = castOf(item)

            if (isSeries && cast.isNotEmpty()) item { Box(Modifier.graphicsLayer { alpha = shownAlpha }) { Scaled(tvScale) { CastRow(api, cast, g, compact, onPerson, onAbout = aboutOrNull, aboutLabel = aboutTitle(item)) } } }
            // the film series a film or show is part of wait under the first screen: scroll down to them
            if (includedIn.isNotEmpty() && onFranchise != null) item(key = "included") {
                Box(Modifier.graphicsLayer { alpha = shownAlpha }) { Scaled(tvScale) {
                    IncludedInRow(api, includedIn, g, compact, (if (compact) 104.dp else 150.dp) * 1.5f, onFranchise)
                } }
            }
        }
        }
        val trackSource = item.sources.firstOrNull { it.id == version } ?: item.sources.firstOrNull()
        Leaving(trackSource.takeIf { trackMenu == "audio" }) { trackSource ->
            val list = trackSource.audio
            ChoiceSheet("Sound", list.map { long(it) }, list.indexOf(audioOf(trackSource, audioPick)),
                onPick = { audioPick = list[it].index; trackMenu = null }, onDismiss = { trackMenu = null })
        }
        Leaving(trackSource.takeIf { trackMenu == "subs" }) { trackSource ->
            val list = trackSource.subtitles
            val now = subOf(trackSource, subPick)
            ChoiceSheet("Subtitles", listOf("Off") + list.map { long(it) }, if (now == null) 0 else list.indexOf(now) + 1,
                onPick = { subPick = if (it == 0) -1 else list[it - 1].index; trackMenu = null }, onDismiss = { trackMenu = null })
        }
        downloadPopups.value?.invoke()
        Leaving(toPlaylist) { AddToPlaylistSheet(api, item, onDismiss = { toPlaylist = false }, onAdded = {}) }
        Leaving(identify) {
            EditSheet(api, item, onDone = { fresh ->
                identify = false; item = fresh
                synchronized(shown) { shown[key] = Shown(fresh, nextUp, seasons, season, episodes?.takeIf { episodesOf == season?.id }, includedIn) }
            }, onDismiss = { identify = false },
                // the admin can delete a film for good: from the disk, Jellyfin, Radarr, the download program and Seerr
                onDelete = if (item.type == "Movie" || item.type == "Series") ({ identify = false; deleting = true }) else null)
        }
        Leaving(about) { AboutSheet(item, compact, onGenre = { about = false; onGenre(it) }, onDismiss = { about = false }) }
        Leaving(versionMenu) {
            val list = item.sources
            ChoiceSheet("Version", list.map { it.label }, list.indexOfFirst { it.id == (version ?: list.first().id) },
                onPick = { version = list[it].id; versionMenu = false }, onDismiss = { versionMenu = false })
        }
        Leaving(deleting) {
            ConfirmDialog(
                "Delete ${item.name} from the server?", "Delete",
                onConfirm = {
                    deleting = false
                    scope.launch {
                        val keys = runCatching { api.automationKeys() }.getOrNull()?.reachFrom(api.session.serverUrl) ?: app.sykino.client.data.AutomationKeys()
                        val board = app.sykino.client.data.Board(keys)
                        val problem = if (isSeries) board.deleteShow(api, item.id, item.tmdbId) else board.deleteFilm(api, item.tmdbId, item.id)
                        if (problem == null) onBack() else deleteProblem = problem
                    }
                },
                onDismiss = { deleting = false },
                detail = if (isSeries) "This can't be undone.\n\nIn short: every episode and its subtitles are removed for everyone, along with any downloads of the show. It won't download again by itself. It shows as Request, so anyone can ask for it again later."
                    else "This can't be undone.\n\nIn short: the film file and its subtitles are removed for everyone, along with any downloads of it. It won't download again by itself. It shows as Request, so anyone can ask for it again later.",
                image = api.backdrop(item, 800),
            )
        }
        PickBar(picking, episodes.orEmpty(), api, maxWidth < 600.dp)
        Leaving(deleteProblem) { ConfirmDialog("Couldn't delete it: $it", "OK", onConfirm = { deleteProblem = null }, onDismiss = { deleteProblem = null }) }
        Leaving(roomFor) { film ->
            val settings = LocalSettings.current
            var share by remember { mutableStateOf(settings?.roomShare ?: true) }
            ConfirmDialog(
                "Start a watch party for ${film.title}?", "Start party",
                onConfirm = { settings?.roomShare = share; roomFor = null; onWatchTogether?.invoke(film, share) },
                onDismiss = { roomFor = null },
                detail = "Anyone on this server can join your watch party and watch in step with you.",
                image = api.backdrop(film, 800),
                extra = { ToggleRow("Show others what's playing", share) { share = it } },
            )
        }
    }
}

/**
 * A page's back arrow (a film's, a person's): the player's own back button in the player's look, in the
 * same spot, 14 dp in from the screen's side (6 on a narrow phone) and 14 dp under the top. [inset]: how far
 * in from the screen's side the page puts it otherwise (its side insets and margins).
 */
/** A film's page on a PC: Back, Home and an admin's Edit a size up, easier to see and hit with the mouse. */
private val PAGE_BIG = 54.dp
private val PAGE_BIG_ICON = 27.dp

@Composable
internal fun PageBack(onBack: () -> Unit, inset: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier, big: Boolean = false) {
    val size = if (big) PAGE_BIG else 44.dp; val icon = if (big) PAGE_BIG_ICON else 22.dp
    val density = androidx.compose.ui.platform.LocalDensity.current
    val playerCompact = with(density) { androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width.toDp() } < 720.dp
    Box(modifier.padding(top = 14.dp).offset(x = (if (playerCompact) 6.dp else 14.dp) - inset)) {
        val goHome = LocalGoHome.current
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // on dark glass, so they show on a white picture too
            app.sykino.client.PlayerButton(JbIcons.back, "Back", onBack, glass = true, size = size, iconSize = icon)
            if (goHome != null) app.sykino.client.PlayerButton(JbIcons.home, "Home", goHome, glass = true, size = size, iconSize = icon)
        }
    }
}

@Composable
private fun ProgressLine(progress: Float, runTicks: Long, posTicks: Long) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.width(180.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = 0.25f))) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(progress).background(Jb.accent))
        }
        Text(formatRuntime((runTicks - posTicks) / 10_000_000) + " left", color = Jb.textFaint, fontSize = 13.sp)
    }
}

@Composable
private fun SeasonPill(label: String, selected: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsHighlightedAsState()
    val bg by animateColorAsState(when {
        focused -> Jb.focus
        selected -> Color.White.copy(alpha = 0.18f)
        else -> Color.White.copy(alpha = 0.06f)
    }, tween(160), label = "pill")
    Text(
        label,
        color = if (focused) Jb.onAccent else if (selected) Jb.text else Jb.textDim,
        fontSize = 15.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(bg)
            .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 9.dp),
    )
}

/** An episode's story with Hide spoilers on and the episode not started: "Show the story" until it's asked for. */
@Composable
private fun Unspoiled(item: Item, story: @Composable () -> Unit) {
    var shown by remember(item.id) { mutableStateOf(false) }
    val hidden = item.isEpisode && LocalSettings.current?.hideSpoilers == true && !item.played && item.progress <= 0.01f
    if (!hidden || shown) { story(); return }
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsHighlightedAsState()
    val tint = if (focused) Jb.onAccent else Jb.textDim
    Row(Modifier.clip(RoundedCornerShape(50)).background(if (focused) Jb.accent else Color.White.copy(alpha = 0.08f))
        .hoverable(source).clickable(interactionSource = source, indication = null) { shown = true }
        .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        androidx.compose.foundation.Image(JbIcons.eyeOff, null, Modifier.size(18.dp), colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(tint))
        Text("Story hidden. Show it", color = tint, fontSize = 15.sp)
    }
}

/**
 * An episode as a card: its picture filling it, darkened at the foot, and on it its title, "Episode 1 · 31m", its
 * rating and a short story (two lines). A tap plays it; episodes have no page of their own.
 */
@Composable
private fun EpisodeTile(api: Jellyfin, ep: Item, width: Dp, isNew: Boolean = false, picking: Picking? = null, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsHighlightedAsState()
    val scale by animateFloatAsState(if (focused) 1.04f else 1f, tween(400), label = "s")
    val density = LocalDensity.current
    val scope = rememberActionScope()
    val isTv = LocalIsTv.current
    // watched or not, as the corner button (or holding OK on a TV) last set it: for an episode seen elsewhere that the
    // server doesn't know about, so its picture and story show
    // (shared with every page through PlayedMarks, so a film's own page and an actor's page say the same at once)
    val seen = app.sykino.client.data.PlayedMarks.of(ep.id, ep.played)
    fun toggleSeen() { scope.launch { api.setPlayed(ep, !seen) } }
    val picked = picking != null && ep.id in picking
    // hide spoilers: an episode not started yet shows only a blur of its picture (a tiny one, stretched,
    // so it's soft on every device, even where blur isn't drawn) and none of its story
    val veiled = LocalSettings.current?.hideSpoilers == true && !seen && ep.progress <= 0.01f
    // just came onto the server and not opened yet: a NEW tag and a gold edge, gone once it's watched
    val fresh = isNew && !seen
    val shape = RoundedCornerShape(12.dp)
    Box(
        Modifier.width(width).aspectRatio(16f / 9.2f)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape).background(Jb.surface)
            .focusRing(focused, shape, 3.dp)
            .then(if (fresh && !focused && !picked) Modifier.border(2.dp, Jb.accent, shape) else Modifier)
            .pickedEdge(picked, shape)
            .hoverable(source).combinedClickable(interactionSource = source, indication = null,
                onClick = { if (picking?.on == true) picking.toggle(ep.id) else onClick() },
                // holding OK on a TV (a long press, a long click) starts picking episodes, to mark several watched at once
                onLongClick = { HeldOk.use(); if (picking != null) picking.hold(ep.id) else toggleSeen() }),
    ) {
        api.wideImage(ep, if (veiled) 40 else with(density) { width.roundToPx() })?.let {
            // hidden: a tiny picture, softened once into a smooth smudge; no blur to draw on every frame
            if (veiled) VeiledImage(it, Modifier.fillMaxSize()) else RowImage(it, Modifier.fillMaxSize())
        }
        if (fresh && picking?.on != true) Text("NEW", color = Jb.onAccent, fontSize = 11.sp, lineHeight = 12.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.8.sp, maxLines = 1,
            modifier = Modifier.align(Alignment.TopStart).padding(10.dp).clip(RoundedCornerShape(6.dp)).background(Jb.accent)
                .padding(horizontal = 8.dp, vertical = 4.dp))
        // the words sit on a dark fade at the foot
        Box(Modifier.fillMaxSize().drawBehind { drawBaked(episodeFoot) })
        // the corner: hidden (an eye, crossed out) or watched (a gold tick); a tap says "I've seen it" or takes it back.
        // The remote holds OK instead, so a TV's row moves from card to card as before
        if (veiled || seen) Box(
            Modifier.align(Alignment.TopEnd).padding(6.dp).clip(RoundedCornerShape(50))
                .then(if (isTv) Modifier else Modifier.clickable(onClick = ::toggleSeen)).padding(4.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (seen) Text("✓", color = Jb.onAccent, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(Jb.accent).padding(horizontal = 7.dp, vertical = 1.dp))
            // a clear pill to tap: the eye and "Seen it?" (on a TV, once the remote is on the card: how to say so)
            else if (!isTv || focused) Row(
                Modifier.clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.62f))
                    .border(1.dp, Color.White.copy(alpha = 0.45f), RoundedCornerShape(50))
                    .padding(start = 9.dp, end = 11.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                androidx.compose.foundation.Image(JbIcons.eyeOff, null, Modifier.size(16.dp),
                    colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Color.White))
                Text(if (isTv) "Hold OK to pick" else "Seen it?", color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
            else Box(Modifier.size(30.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) {
                androidx.compose.foundation.Image(JbIcons.eyeOff, "Hidden till you watch it",
                    Modifier.size(18.dp), colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Color.White.copy(alpha = 0.85f)))
            }
        }
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(ep.name, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(listOfNotNull(ep.indexNumber?.let { "Episode $it" }, ep.runTimeTicks.takeIf { it > 0 }?.let { formatRuntime(it / 10_000_000) })
                    .joinToString(" · "), color = Color.White.copy(alpha = 0.72f), fontSize = 13.sp, maxLines = 1, modifier = Modifier.weight(1f))
                ep.communityRating?.let { Text("★ %.1f".format(java.util.Locale.ROOT, it), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
            }
            ep.overview?.takeIf { !veiled && it.isNotBlank() }?.let {
                Text(it, color = Color.White.copy(alpha = 0.72f), fontSize = 12.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    lineHeight = 17.sp, modifier = Modifier.padding(top = 4.dp))
            }
            if (ep.progress > 0.01f) Box(
                Modifier.padding(top = 6.dp).fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = 0.28f)),
            ) { Box(Modifier.fillMaxHeight().fillMaxWidth(ep.progress).background(Jb.accent)) }
        }
        if (picking?.on == true) PickMark(picked)
    }
}

/** "2001 · 1h 30m · PG · ★ 7.9 · 🍅 88%" */
// the dark fade at the foot of an episode card, painted once (see [Baked])
private val episodeFoot = Baked {
    drawRect(Brush.verticalGradient(0f to Color.Transparent, 0.38f to Color.Black.copy(alpha = 0.15f), 1f to Color.Black.copy(alpha = 0.86f)))
}

@Composable
private fun MetaLine(item: Item, isSeries: Boolean, source: app.sykino.client.data.Source?) {
    val bits = buildList {
        item.year?.let { add(it.toString()) }
        if (!isSeries && item.runTimeTicks > 0) add(formatRuntime(item.runTimeTicks / 10_000_000))
        if (isSeries && (item.childCount ?: 0) > 0) add(if (item.childCount == 1) "1 season" else "${item.childCount} seasons")
    }
    // the picture behind is no longer darkened at the side: a soft shadow under the letters keeps them readable on it
    val shadow = androidx.compose.ui.graphics.Shadow(Color.Black.copy(alpha = 0.75f), androidx.compose.ui.geometry.Offset(0f, 1f), 6f)
    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalTextStyle provides androidx.compose.material3.LocalTextStyle.current.copy(shadow = shadow)) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(bits.joinToString("  ·  "), color = Jb.textDim, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        // the age rating: a shield and its words, unframed, so it can't be taken for one of the quality tags
        item.officialRating?.let {
            Row(verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.foundation.Image(JbIcons.shield, null, Modifier.size(14.dp), colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Jb.textDim))
                Text(it, color = Jb.textDim, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 4.dp))
            }
        }
        item.communityRating?.let { Text("★ %.1f".format(java.util.Locale.ROOT, it), color = Color(0xFFF5C518), fontSize = 14.sp, fontWeight = FontWeight.Medium) }
        // the picture and sound, short, in the same little frames as the age rating
        source?.let { qualityTags(it) }?.forEach {
            Text(it, color = Jb.textDim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                modifier = Modifier.background(Color.Black.copy(alpha = 0.25f), RoundedCornerShape(4.dp)).border(1.dp, Jb.textFaint, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 1.dp))
        }
    }
    }
}

/** What a file is, short: its picture (4K, HD), its range (DV, HDR10+, HDR10, HLG, HDR) and its best sound (Atmos … 5.1). */
internal fun qualityTags(s: app.sykino.client.data.Source): List<String> {
    val picture = when { s.width >= 3200 || s.height >= 1800 -> "4K"; s.height >= 1000 || s.width >= 1800 -> "HD"; else -> null }
    val range = s.range?.let { r -> when {
        r.startsWith("DOVI") -> "DV"; r.contains("HDR10Plus", true) -> "HDR10+"; r.contains("HDR10", true) -> "HDR10"
        r.contains("HLG", true) -> "HLG"; r != "SDR" && r != "Unknown" -> "HDR"; else -> null } }
    val formats = s.audio.map { it.format }
    val sound = listOf("Dolby Atmos" to "Atmos", "DTS:X" to "DTS:X", "DTS-HD MA" to "DTS-HD", "Dolby TrueHD" to "TrueHD", "DTS-HD" to "DTS-HD", "Dolby Digital+" to "DD+")
        .firstOrNull { it.first in formats }?.second
        ?: s.audio.maxOfOrNull { it.channels }?.takeIf { it >= 6 }?.let { if (it >= 8) "7.1" else "5.1" }
    return listOfNotNull(picture, range, sound)
}

@Composable
internal fun FactRow(label: String, value: String) {
    Row {
        Text(label, color = Jb.textFaint, fontSize = 14.sp, modifier = Modifier.width(88.dp))
        Text(value, color = Jb.textDim, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

private fun factRows(item: Item) = buildList {
    item.releaseDate?.let { add("Released" to it) }
    item.people.filter { it.type == "Director" }.takeIf { it.isNotEmpty() }?.let { add("Director" to it.joinToString { p -> p.name }) }
    item.people.filter { it.type == "Writer" }.takeIf { it.isNotEmpty() }?.let { add("Writers" to it.take(4).joinToString { p -> p.name }) }
    item.studios.takeIf { it.isNotEmpty() }?.let { add("Studios" to it.take(3).joinToString()) }
}

@Composable
private fun FactRows(item: Item, onGenre: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        factRows(item).forEach { (k, v) -> FactRow(k, v) }
        // genres open a page with just that genre
        if (item.genres.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Genres", color = Jb.textFaint, fontSize = 14.sp, modifier = Modifier.width(88.dp))
            val firstGenre = remember { FocusRequester() }
            androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.enterFirst(firstGenre)) {
                itemsIndexed(item.genres, contentType = { _, _ -> "item" }) { i, g -> Box(Modifier.rowEdges(i, item.genres.size).firstOf(i, firstGenre)) { GenreLink(g) { onGenre(g) } } }
            }
        }
    }
}

/** "About this film": the details in a panel, from the bottom on a phone, in the middle on bigger screens. */
@Composable
private fun AboutSheet(item: Item, compact: Boolean, onGenre: (String) -> Unit, onDismiss: () -> Unit) =
    AboutPanel(compact, onDismiss, aboutTitle(item)) { FactRows(item, onGenre) }

/** "About this anime", "About this show" or "About this film". */
private fun aboutTitle(item: Item) = when {
    item.isAnime -> "About this anime"
    item.type == "Series" -> "About this show"
    else -> "About this film"
}

/** The "About this film" panel around [content]: from the bottom on a phone, in the middle on bigger screens. */
@Composable
internal fun AboutPanel(compact: Boolean, onDismiss: () -> Unit, title: String = "About this film", content: @Composable () -> Unit) {
    BackHandler(onBack = onDismiss)
    val close = rememberStartFocus()
    val appear by rememberAppear()
    Box(
        Modifier.fillMaxSize().graphicsLayer { alpha = appear }.background(Color.Black.copy(alpha = 0.55f)).clickableQuiet(onDismiss),
        contentAlignment = if (compact) Alignment.BottomCenter else Alignment.Center,
    ) {
        Column(
            Modifier.then(if (compact) Modifier.fillMaxWidth() else Modifier.padding(24.dp).widthIn(max = 560.dp))
                // rises from the bottom on a phone, settles from a touch smaller elsewhere
                .graphicsLayer {
                    if (compact) translationY = (1f - appear) * 48.dp.toPx()
                    else { scaleX = 0.96f + 0.04f * appear; scaleY = scaleX }
                }
                .clip(if (compact) RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp) else RoundedCornerShape(16.dp))
                .background(Jb.surface).clickable(enabled = false) {}
                .windowInsetsPadding(WindowInsets.navigationBars).padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                JbButton("Close", onDismiss, modifier = Modifier.startFocus(close))
            }
            content()
        }
    }
}

@Composable
private fun GenreLink(name: String, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsHighlightedAsState()
    Text(name, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = if (focused) Jb.onAccent else Jb.text,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(if (focused) Jb.focus else Color.White.copy(alpha = 0.1f))
            .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick).padding(horizontal = 11.dp, vertical = 4.dp))
}

@Composable
internal fun CastRow(api: Jellyfin?, cast: List<Person>, gutter: Dp, compact: Boolean, onPerson: (Person) -> Unit, small: Boolean = false,
                     photo: (Person) -> String? = { null }, onAbout: (() -> Unit)? = null, aboutLabel: String = "About this film") {
    Column(Modifier.padding(top = 2.dp)) {
        Row(Modifier.padding(start = gutter, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            // "About this film" (director, writers, genres) opens from just before the heading
            if (onAbout != null) androidx.compose.foundation.Image(JbIcons.info, aboutLabel,
                Modifier.padding(end = 4.dp).offset(x = (-6).dp).clip(RoundedCornerShape(50)).clickableQuiet(onAbout).padding(6.dp).size(if (compact) 18.dp else 21.dp),
                colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Jb.accent))
            Text("Cast & Crew", fontSize = if (compact) 17.sp else 20.sp, fontWeight = FontWeight.SemiBold,
                modifier = if (onAbout != null) Modifier.offset(x = (-6).dp) else Modifier)
        }
        val castState = rememberLazyListState()
        val firstPerson = remember { FocusRequester() }
        LazyRow(
            state = castState,
            modifier = Modifier.mouseDrag(castState).enterFirst(firstPerson),
            flingBehavior = rememberGlide(),
            contentPadding = PaddingValues(horizontal = gutter),
            horizontalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 14.dp),
        ) {
            itemsIndexed(cast, key = { _, it -> it.id + it.type + (it.role ?: "") }, contentType = { _, _ -> "item" }) { i, p -> Box(Modifier.rowEdges(i, cast.size).firstOf(i, firstPerson)) { PersonCard(api, p, if (small) 72.dp else if (compact) 86.dp else 128.dp, photo(p)) { onPerson(p) } } }
        }
    }
}

/** A film's cast with the film series it's part of under it, their pictures the same height. */
@Composable
private fun CastAndSeries(api: Jellyfin, cast: List<Person>, series: List<Franchise>, gutter: Dp, compact: Boolean, short: Boolean, isTv: Boolean,
                          onAbout: (() -> Unit)?, onPerson: (Person) -> Unit, onSeries: (Franchise) -> Unit) {
    val small = isTv && short
    val personW = if (small) 72.dp else if (compact || short) 86.dp else 128.dp
    if (cast.isNotEmpty()) CastRow(api, cast, gutter, compact || short, onPerson, small, onAbout = onAbout)
    if (series.isNotEmpty()) IncludedInRow(api, series, gutter, compact || short, (if (compact || short) 104.dp else 150.dp) * 1.5f, onSeries)
}

/** "Included in": the film series this film or show is part of, each opening its page; tiles [tileHeight] tall. */
@Composable
private fun IncludedInRow(api: Jellyfin, list: List<Franchise>, gutter: Dp, compact: Boolean, tileHeight: Dp, onOpen: (Franchise) -> Unit,
                          start: Dp = gutter) {
    Column(Modifier.padding(top = 2.dp).widthIn(max = 640.dp)) {
        Text("Included in", fontSize = if (compact) 17.sp else 20.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = start, bottom = 12.dp))
        val state = rememberLazyListState()
        val first = remember { FocusRequester() }
        // the same upright size as the posters on Home, Movies and an actor's page (150 dp, 104 on a phone)
        val tall = true
        val tile = tileHeight / 1.5f
        LazyRow(
            state = state,
            modifier = Modifier.mouseDrag(state).enterFirst(first),
            flingBehavior = rememberGlide(),
            contentPadding = PaddingValues(start = start, end = gutter),
            horizontalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 14.dp),
        ) {
            itemsIndexed(list, key = { _, it -> it.key }, contentType = { _, _ -> "item" }) { i, f ->
                Box(Modifier.width(tile).rowEdges(i, list.size).firstOf(i, first)) { FranchiseTile(api, f, tile, tall) { onOpen(f) } }
            }
        }
    }
}

/**
 * [hero] over [lower]. With [page] (a film): the hero gives up height so the lower part ends at the page's foot,
 * never taller than [heroHeight] and never shorter than its own words and buttons. Still taller than the page:
 * [onOver] gets how much of it fits (page / height), to draw it smaller.
 */
@Composable
private fun HeroOver(heroHeight: Dp, page: Dp?, onOver: (Float) -> Unit, hero: @Composable () -> Unit, lower: @Composable () -> Unit,
                     /** The least of [heroHeight] the banner keeps; still over then, it just runs on (no [onOver]). */
                     least: Float = 0f) {
    androidx.compose.ui.layout.Layout(contents = listOf(hero, lower)) { (h, l), c ->
        val loose = c.copy(minHeight = 0, maxHeight = androidx.compose.ui.unit.Constraints.Infinity)
        val below = l.map { it.measure(loose) }
        val belowH = below.sumOf { it.height }
        val full = heroHeight.roundToPx()
        // a film: the banner takes whatever the rest leaves, so the cast's names sit just above the page's foot; a
        // series' banner stays at most its usual height (its episodes and seasons run on below)
        val want = page?.let { (if (least == 0f) it.roundToPx() - belowH else minOf(full, it.roundToPx() - belowH)).coerceAtLeast((full * least).toInt()) } ?: full
        val top = h.map { it.measure(loose.copy(minHeight = want.coerceAtLeast(0))) }
        val topH = top.maxOfOrNull { it.height } ?: 0
        if (page != null && least == 0f && topH + belowH > page.roundToPx() + 1) onOver(page.roundToPx().toFloat() / (topH + belowH))
        layout(c.maxWidth, topH + belowH) {
            top.forEach { it.place(0, 0) }
            var y = topH
            below.forEach { it.place(0, y); y += it.height }
        }
    }
}

// Light to build, as a film's page shows a screenful of these at once (on a TV about 18, which made its page wait):
// the picture's grow and outline are the posters' own drawing node, the name brightens while drawing, and the
// initials are only there for someone without a photo
@Composable
fun PersonCard(api: Jellyfin?, p: Person, width: Dp, photo: String? = null, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val lit = remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val url = photo ?: api?.personImage(p, with(density) { (width * 1.3f).roundToPx() })
    val style = androidx.compose.material3.LocalTextStyle.current
    // a round photo in a thin champagne ring, the name and part centred under it
    Column(Modifier.width(width).hoverable(source)
        .clickable(interactionSource = source, indication = null, onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            // the hover's grow takes the ring with the photo (it grows what comes after it)
            Modifier.fillMaxWidth().aspectRatio(1f).posterHover(source, androidx.compose.foundation.shape.CircleShape, lit = lit)
                .border(2.dp, Jb.accent.copy(alpha = 0.55f), androidx.compose.foundation.shape.CircleShape)
                .padding(4.dp).clip(androidx.compose.foundation.shape.CircleShape).background(Jb.surface),
            contentAlignment = Alignment.Center,
        ) {
            // a portrait photo cut to a circle from near its top, not its middle: the whole head shows, the face centred
            if (url != null) RowImage(url, Modifier.fillMaxSize(), alignment = androidx.compose.ui.BiasAlignment(0f, -0.8f))
            else androidx.compose.foundation.text.BasicText(p.name.split(" ").mapNotNull { it.firstOrNull()?.toString() }.take(2).joinToString(""),
                style = style.merge(color = Jb.textFaint, fontSize = 22.sp))
        }
        val centre = androidx.compose.ui.text.style.TextAlign.Center
        androidx.compose.foundation.text.BasicText(p.name, Modifier.padding(top = 9.dp), style.merge(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, textAlign = centre),
            maxLines = 1, overflow = TextOverflow.Ellipsis, color = { if (lit.value) Jb.text else Jb.textDim })
        val role = p.role?.takeIf { it.isNotBlank() } ?: p.type.takeIf { it != "Actor" }
        role?.let { androidx.compose.foundation.text.BasicText(it, style = style.merge(color = Jb.accent.copy(alpha = 0.8f), fontSize = 12.sp, textAlign = centre), maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}

/**
 * The cast and crew shown, actors first. Each person and part once: the server sometimes lists the same
 * one twice, and two of one key in the row crashed the page.
 */
private fun castOf(item: Item) = item.people.filter { it.type in setOf("Actor", "GuestStar", "Director", "Writer", "Producer") }
    .distinctBy { it.id + it.type + (it.role ?: "") }
    .sortedBy { if (it.type == "Actor" || it.type == "GuestStar") 0 else 1 }

/** Marks a sideways list's first item for [enterFirst]. */
private fun Modifier.firstOf(index: Int, first: FocusRequester) = if (index == 0) focusRequester(first) else this

/**
 * A film's picture darkened under its Cast & Crew ([castTop]: where the heading starts, in px from the picture's top;
 * nothing until it's known): clear down to just under the heading, then eased slowly darker all the way to the foot,
 * so the names sit on dark and no line shows where it starts, even on a white picture. The heading itself reads on
 * [readingShade]'s corner.
 */
internal fun Modifier.castShade(castTop: () -> Float?): Modifier = drawWithCache {
    val at = castTop()
    val brush = at?.let { y ->
        val start = y + 8.dp.toPx()
        val end = size.height.coerceAtLeast(start + 80.dp.toPx())
        // smootherstep (flat at both ends) in many small steps, so neither end shows an edge
        val stops = (0..32).map { i -> val t = i / 32f; val e = t * t * t * (t * (t * 6f - 15f) + 10f); t to Jb.bg.copy(alpha = 0.8f * e) }.toTypedArray()
        Brush.verticalGradient(*stops, startY = start, endY = end)
    }
    onDrawWithContent { drawContent(); brush?.let { drawRect(it) } }
}

/**
 * A phone's film page: a soft shade over the poster from its title ([titleTop], px from the picture's top) down to
 * its story ([storyTop]), where the poster itself fades into the page, so the title and buttons read a little better
 * while the picture stays bright; nothing above the title. Nothing until the title's place is known.
 */
internal fun Modifier.titleShade(titleTop: () -> Float?, storyTop: () -> Float?): Modifier = drawWithCache {
    val t = titleTop()
    val brush = t?.let { top ->
        val start = top - 16.dp.toPx()
        val end = (storyTop() ?: (top + 220.dp.toPx())).coerceAtLeast(start + 60.dp.toPx())
        val stops = (0..10).map { i -> val x = i / 10f; val e = x * x * (3f - 2f * x); x to Jb.bg.copy(alpha = 0.62f * e) }.toTypedArray()
        Brush.verticalGradient(*stops, startY = start, endY = end)
    }
    onDrawWithContent { drawContent(); brush?.let { drawRect(it, topLeft = androidx.compose.ui.geometry.Offset(0f, t!! - 16.dp.toPx())) } }
}

/**
 * A wide film or series page: a soft dark oval rising from the picture's bottom-left corner behind the title, story,
 * tags and buttons, on every picture (on a dark one it hardly shows). Strongest by the corner, eased away to nothing towards the picture's middle and top, so there is no edge anywhere.
 */
internal fun Modifier.readingShade(titleTop: () -> Float?): Modifier = drawWithCache {
    val w = size.width; val h = size.height
    val top = titleTop() ?: (h * 0.42f)
    // reaches a good way above the title (faint there), and well past the words' column to the right
    val ry = ((h - top) * 1.6f).coerceIn(h * 0.35f, h)
    val rx = w * 0.9f
    val stops = (0..16).map { i ->
        val t = i / 16f
        // full by the corner, then eased out (smoothstep) over the outer three quarters
        val u = ((t - 0.25f) / 0.75f).coerceIn(0f, 1f)
        t to Jb.bg.copy(alpha = 0.86f * (1f - u * u * (3f - 2f * u)))
    }.toTypedArray()
    val corner = androidx.compose.ui.geometry.Offset(0f, h)
    val brush = Brush.radialGradient(*stops, center = corner, radius = rx)
    onDrawWithContent {
        drawContent()
        // the circle squashed into an oval about the corner: rx wide, ry tall
        scale(1f, ry / rx, corner) {
            drawRect(brush, topLeft = androidx.compose.ui.geometry.Offset(0f, h - rx), size = androidx.compose.ui.geometry.Size(rx, rx))
        }
    }
}
/** How much smaller a TV draws a film's page under the back arrow, and Home's banner words and buttons. */
internal const val TV_DETAIL_SCALE = 0.75f

/** [content] drawn [scale] times its size: words, icons and gaps alike. */
@Composable
internal fun Scaled(scale: Float, content: @Composable () -> Unit) {
    if (scale == 1f) return content()
    val d = LocalDensity.current
    androidx.compose.runtime.CompositionLocalProvider(LocalDensity provides androidx.compose.ui.unit.Density(d.density * scale, d.fontScale), content = content)
}

/** A few lines, then "… more"; tapping shows the whole text (and folds it again). */
@Composable
internal fun ExpandableText(text: String, lines: Int, fontSize: androidx.compose.ui.unit.TextUnit, lineHeight: androidx.compose.ui.unit.TextUnit,
                           color: Color = Color(0xFFE6E9F0)) {
    var expanded by remember(text) { mutableStateOf(false) }
    var cut by remember(text) { mutableStateOf<Int?>(null) }   // where the short version ends, once it's known to overflow
    val shown = if (!expanded && cut != null) androidx.compose.ui.text.buildAnnotatedString {
        append(text.take(cut!!).trimEnd())
        append("… ")
        pushStyle(androidx.compose.ui.text.SpanStyle(color = Jb.accent, fontWeight = FontWeight.SemiBold))
        append("more")
        pop()
    } else androidx.compose.ui.text.AnnotatedString(text)
    Text(
        shown, color = color, fontSize = fontSize, lineHeight = lineHeight,
        maxLines = if (expanded) Int.MAX_VALUE else lines, overflow = TextOverflow.Clip,
        onTextLayout = { r ->
            if (!expanded && cut == null && r.hasVisualOverflow)
                cut = (r.getLineEnd(lines - 1, visibleEnd = true) - 10).coerceAtLeast(0)
        },
        // only a story with more to show can be picked (the remote skips one that fits)
        modifier = Modifier.animateContentSize().then(if (cut != null) Modifier.clickableQuiet { expanded = !expanded } else Modifier),
    )
}

/** "Download · 2.1 GB", its progress, or "Downloaded" (tap to delete). Only where downloads exist and are allowed. */
@Composable
internal fun DownloadButton(api: Jellyfin, item: Item, compact: Boolean,
                            // a show's page: also this season or the whole show; a film in a franchise: also all its films
                            show: Item? = null, season: Item? = null, franchise: app.sykino.client.data.Franchise? = null,
                            // where its choices and questions are drawn: over the whole page, not inside the row of buttons
                            // (a phone's row gives each thing in it a button's width, which squashed them)
                            popups: androidx.compose.runtime.MutableState<(@Composable () -> Unit)?>? = null) {
    val downloads = app.sykino.client.LocalPlatform.current.downloads ?: return
    // null while asking the server
    var allowed by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(Unit) { allowed = api.canDownload() }
    var state by remember(item.id) { mutableStateOf(downloads.get(item.id)) }
    // follow the download while it runs
    LaunchedEffect(item.id, state?.done) {
        while (state != null && state?.done == false && state?.failed == false) {
            kotlinx.coroutines.delay(1000)
            state = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { downloads.get(item.id) }
        }
    }
    var problem by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    var askAllow by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val many = show != null || franchise != null
    val size = item.sources.firstOrNull()?.size?.takeIf { it > 0 }
    val s = state
    val label = when {
        s == null -> "Download" + (size?.takeIf { !many }?.let { " · ${formatBytes(it)}" } ?: "")
        s.failed -> "Download failed · retry"
        !s.done -> "Downloading ${(s.progress * 100).toInt()}%"
        else -> "Downloaded"
    }
    fun one() = scope.launch {
        if (state?.failed == true) downloads.remove(item.id)
        problem = downloads.start(api, item)
        state = downloads.get(item.id)
    }
    // several at once, in order; stops at the first that can't (no room, no longer allowed)
    fun all(list: List<Item>) = scope.launch {
        var started = 0
        for (it in list) {
            if (downloads.get(it.id)?.failed == false) continue
            downloads.get(it.id)?.let { _ -> downloads.remove(it.id) }
            val p = downloads.start(api, it)
            if (p != null) { problem = if (started == 0) p else "$started started. $p"; break }
            started++
        }
        if (problem == null) problem = when (started) { 0 -> "They're all downloaded already."; 1 -> "1 download started. See them all under Downloads."
            else -> "$started downloads started. See them all under Downloads." }
        state = downloads.get(item.id)
    }
    JbButton(if (compact) null else label, {
        when {
            allowed == false -> askAllow = true
            many -> choosing = true
            s == null || s.failed -> one()
            else -> confirm = true
        }
    }, icon = if (s?.done == true) JbIcons.check else JbIcons.download, round = compact, description = label,
        tint = if (s?.done == true) Jb.accent else null)

    val shown: @Composable () -> Unit = {
        Leaving(choosing) {
            val options = buildList<Pair<String, () -> Unit>> {
                if (s == null || s.failed) add((if (show != null) "Next episode · ${item.subtitle}" else "Just this film") to { one() })
                else add((if (s.done) "Delete this download" else "Stop this download") to { confirm = true })
                if (show != null && season != null) add("This season · ${season.name}" to {
                    scope.launch { all(api.episodes(show.id, season.id)) }
                })
                if (show != null) add("Whole show" to {
                    scope.launch { all(api.seasons(show.id).flatMap { api.episodes(show.id, it.id) }) }
                })
                if (franchise != null) add("All ${franchise.films.size} films of ${franchise.name}" to { all(franchise.films) })
            }
            ChoiceSheet("Download", options.map { it.first }, -1, onPick = { i -> choosing = false; options[i].second() }, onDismiss = { choosing = false })
        }
        // downloads are off for this profile: an admin can turn them on for themselves here; anyone else is told who can
        Leaving(askAllow) {
            if (api.session.isAdmin) ConfirmDialog("Downloads are off for your profile", "Turn on", onConfirm = {
                askAllow = false
                scope.launch {
                    val ok = runCatching { app.sykino.client.data.Admin(api).setDownloads(api.session.userId, true) }.isSuccess
                    allowed = ok && api.canDownload()
                    if (allowed == true) { if (many) choosing = true else one() } else problem = "Couldn't turn them on. Try again in Server admin → People."
                }
            }, onDismiss = { askAllow = false }, detail = "You're an admin, so you can turn them on for yourself. For others: Server admin → People.")
            else ConfirmDialog("Downloads are off for your profile", "OK", onConfirm = { askAllow = false }, onDismiss = { askAllow = false },
                detail = "An admin can turn them on for you in Server admin → People.")
        }
        Leaving(problem) { RailDialog(it, "OK", onConfirm = { problem = null }, onDismiss = { problem = null }, showCancel = false) }
        Leaving(confirm) {
            ConfirmDialog(if (s?.done == true) "Delete the download?" else "Stop downloading?", "Delete",
                onConfirm = { confirm = false; downloads.remove(item.id); state = null }, onDismiss = { confirm = false },
                detail = "${item.title} stays on the server; only this device's copy goes.")
        }
    }
    if (popups == null) shown()
    else {
        // the page draws one unchanging piece that calls the latest of these (handing over a new one each time would
        // draw the page again, and this button with it, over and over)
        val latest = remember { arrayOf<@Composable () -> Unit>({}) }
        latest[0] = shown
        val stable = remember { @Composable { latest[0]() } }
        androidx.compose.runtime.SideEffect { if (popups.value !== stable) popups.value = stable }
        androidx.compose.runtime.DisposableEffect(Unit) { onDispose { if (popups.value === stable) popups.value = null } }
    }
}

internal fun formatBytes(b: Long): String = when {
    b >= 1L shl 30 -> "%.1f GB".format(java.util.Locale.ROOT, b / (1L shl 30).toDouble())
    else -> "${b / (1L shl 20)} MB"
}

// unless picked: the file's own default sound, and no subtitles
private fun audioOf(s: app.sykino.client.data.Source, pick: Int?) =
    s.audio.firstOrNull { it.index == (pick ?: app.sykino.client.originalAudio(s)) } ?: s.audio.firstOrNull()

private fun subOf(s: app.sykino.client.data.Source, pick: Int?) =
    pick?.let { i -> s.subtitles.firstOrNull { it.index == i } }

/** "English · Dolby Atmos 7.1" (just the format when the track doesn't say its language) */
private fun short(t: app.sykino.client.data.Stream) = listOfNotNull(t.languageName, listOfNotNull(t.format, t.channelLabel).joinToString(" ")).joinToString(" · ")

/** For the pick lists: adds forced / separate file / the track's own name when it says more. */
private fun long(t: app.sykino.client.data.Stream): String = buildList {
    add(t.languageName ?: "Track ${t.index}")
    add(if (t.type == "Audio") listOfNotNull(t.format, t.channelLabel).joinToString(" ") else t.format)
    if (t.isForced) add("forced")
    if (t.isExternal) add("separate file")
    if (t.isDefault) add("default")
}.joinToString(" · ")

@Composable
private fun Chip(text: String, onClick: () -> Unit) {
    Text("$text  ▾", fontSize = 13.sp, color = Jb.text, maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.1f))
            .clickableQuiet(onClick).padding(horizontal = 14.dp, vertical = 7.dp))
}

/**
 * Picture, sound and subtitles with their pickers, on the backdrop itself: format tags above the
 * pickers, rows between hairlines, or rows on a soft dark tint.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun PictureSoundCard(s: app.sykino.client.data.Source, style: app.sykino.client.data.Settings.FilmDetails,
                             versions: Boolean, audioPick: Int?, subPick: Int?,
                             onVersion: () -> Unit, onAudio: () -> Unit, onSubs: () -> Unit, modifier: Modifier = Modifier) {
    val lines = style == app.sykino.client.data.Settings.FilmDetails.Lines
    Column(
        modifier.widthIn(max = 520.dp).fillMaxWidth().then(
            if (style == app.sykino.client.data.Settings.FilmDetails.Glass) Modifier.clip(RoundedCornerShape(16.dp)).background(Color(0x6105070C)).padding(horizontal = 14.dp, vertical = 6.dp)
            else Modifier),
    ) {
        val mbps = s.bitrate.takeIf { it > 0 }?.let { "${(it / 1_000_000.0).let { v -> if (v >= 10) v.toInt().toString() else "%.1f".format(java.util.Locale.ROOT, v) }} Mb/s" }
        val sound = audioOf(s, audioPick)
        if (style == app.sykino.client.data.Settings.FilmDetails.Tags) {
            // the languages as letters, the one playing bright: a tap on another switches straight away, the icon opens the full list.
            // What the file is (4K, Atmos…) already sits in the tags by the title
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
                itemVerticalAlignment = Alignment.CenterVertically) {
                if (versions) PickPill(JbIcons.stack, s.name, onVersion)
            }
        } else {
            val rows = buildList<@Composable () -> Unit> {
                // only what the file is: its picture and its sound's format (no languages, no subtitles: the sound and
                // subtitle buttons by Play pick those)
                add { CardRow("Picture", listOfNotNull(s.label, mbps).joinToString(" · "), if (versions) "Version" else null, onVersion) }
                if (sound != null) listOfNotNull(sound.format, sound.channelLabel).joinToString(" ").ifBlank { null }?.let { add { CardRow("Sound", it, null, onAudio) } }
            }
            rows.forEachIndexed { i, row ->
                if (lines && i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.13f)))
                row()
            }
        }
    }
}

/** A picker as a small see-through pill: its icon, what's chosen now, and a faint arrow when there's something to choose. */
@Composable
private fun PickPill(icon: androidx.compose.ui.graphics.vector.ImageVector, value: String, onClick: () -> Unit, pickable: Boolean = true) {
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.08f)).then(if (pickable) Modifier.clickableQuiet(onClick) else Modifier)
            .padding(start = 11.dp, end = if (pickable) 10.dp else 13.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        androidx.compose.foundation.Image(icon, null, Modifier.size(15.dp), colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Jb.textDim))
        Text(value, fontSize = 13.sp, color = Jb.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 220.dp))
        if (pickable) Text("▾", fontSize = 10.sp, color = Jb.textFaint)
    }
}

/** The sound and subtitle letters belong to the buttons: drawn up close under them, with room below before the story. */
private fun Modifier.underButtons() = layout { m, c ->
    val p = m.measure(c)
    val up = 16.dp.roundToPx(); val below = 8.dp.roundToPx()
    layout(p.width, (p.height - up + below).coerceAtLeast(0)) { p.place(0, -up) }
}

/** One outlined format tag ("4K", "Dolby Vision"), see-through so the picture shows. */
@Composable
private fun FormatTag(text: String) {
    Text(text, fontSize = 12.sp, color = Jb.text, maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(7.dp)).background(Color(0x2E000000))
            .border(1.dp, Jb.text.copy(alpha = 0.35f), RoundedCornerShape(7.dp)).padding(horizontal = 9.dp, vertical = 4.dp))
}

@Composable
private fun CardRow(label: String, value: String, action: String?, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).then(if (action != null) Modifier.clickableQuiet(onClick) else Modifier)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 13.sp, color = Jb.textFaint, modifier = Modifier.width(78.dp))
        Text(value, fontSize = 13.sp, color = Jb.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (action != null) Text("$action ▾", fontSize = 12.sp, color = Jb.accent, modifier = Modifier.padding(start = 8.dp))
    }
}


/** Spoiler smudges already made, so scrolling back past an episode doesn't make its smudge again. */
private val veils = object : LinkedHashMap<String, androidx.compose.ui.graphics.ImageBitmap>(64, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, androidx.compose.ui.graphics.ImageBitmap>?) = size > 96
}

/**
 * An episode's picture as a soft smudge. Stretching a tiny picture alone looks blocky, so the tiny picture is
 * blurred once (a few shifted, averaged copies, which any device can draw) into a small picture of its own,
 * kept and shown from then on: as cheap to draw as any other picture.
 */
@Composable
private fun VeiledImage(url: String, modifier: Modifier) {
    var veil by remember(url) { mutableStateOf(synchronized(veils) { veils[url] }) }
    var failed by remember(url) { mutableStateOf(false) }
    if (veil == null) {
        val context = LocalPlatformContext.current
        val platform = LocalPlatform.current
        val request = remember(url) { platform.paintable(ImageRequest.Builder(context).data(url).size(48, 28)).build() }
        val painter = coil3.compose.rememberAsyncImagePainter(request)
        val state by painter.state.collectAsState()
        (state as? coil3.compose.AsyncImagePainter.State.Success)?.painter?.let { tiny ->
            // never a crash over a smudge: if a device can't make one, the tiny picture shows stretched as before
            LaunchedEffect(tiny) { veil = runCatching { smudge(tiny) }.getOrNull()?.also { synchronized(veils) { veils[url] = it } } ?: run { failed = true; null } }
        }
        if (failed) { RowImage(url, modifier); return }
    }
    veil?.let { androidx.compose.foundation.Image(it, null, modifier, contentScale = ContentScale.Crop) }
}

/** [tiny] stretched over a small picture and blurred: three box passes each way, which together look like a soft blur. */
private fun smudge(tiny: androidx.compose.ui.graphics.painter.Painter): androidx.compose.ui.graphics.ImageBitmap {
    val w = 96; val h = 56; val r = 5
    // worked on with a border round it, so the shifted copies' empty edges stay in the border, cut off at the end
    val pad = r * 6; val pw = w + 2 * pad; val ph = h + 2 * pad
    val density = androidx.compose.ui.unit.Density(1f)
    fun paint(into: androidx.compose.ui.graphics.ImageBitmap, block: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit) =
        androidx.compose.ui.graphics.drawscope.CanvasDrawScope().draw(density, androidx.compose.ui.unit.LayoutDirection.Ltr,
            androidx.compose.ui.graphics.Canvas(into), androidx.compose.ui.geometry.Size(into.width.toFloat(), into.height.toFloat()), block)
    var from = androidx.compose.ui.graphics.ImageBitmap(pw, ph)
    paint(from) { with(tiny) { draw(size) } }
    repeat(3) {
        for (across in listOf(true, false)) {
            val to = androidx.compose.ui.graphics.ImageBitmap(pw, ph)
            paint(to) {
                // copy n drawn at 1/n see-through: each pixel ends as the plain average of all the copies
                for (i in -r..r) drawImage(from, dstOffset = androidx.compose.ui.unit.IntOffset(if (across) i else 0, if (across) 0 else i),
                    alpha = 1f / (i + r + 1))
            }
            from = to
        }
    }
    val out = androidx.compose.ui.graphics.ImageBitmap(w, h)
    paint(out) { drawImage(from, srcOffset = androidx.compose.ui.unit.IntOffset(pad, pad), srcSize = androidx.compose.ui.unit.IntSize(w, h)) }
    return out
}

/**
 * Which of a season's episodes show as NEW: one that came onto the server well after the rest of the show (a weekly
 * episode, a new season's first), in the last two weeks, not started and not opened here yet. A whole season that
 * arrived at once isn't new episode by episode. Opened ones are kept on this device (the newest 400).
 */
internal class NewEpisodes(private val since: Long, private val opened: Set<String>, private val open: (String) -> Unit) {
    fun isNew(ep: Item): Boolean {
        if (since <= 0 || ep.added <= 0 || ep.played || ep.progress > 0.01f || ep.id in opened) return false
        val now = System.currentTimeMillis()
        return ep.added - since > 36 * 3_600_000L && now - ep.added in 0..14 * 86_400_000L
    }
    fun opened(ep: Item) { if (isNew(ep)) open(ep.id) }
}

@Composable
internal fun rememberNewEpisodes(show: Item, eps: List<Item>): NewEpisodes {
    val platform = LocalPlatform.current
    val prefs = remember { runCatching { platform.prefs("episodes-opened") }.getOrNull() }
    var opened by remember { mutableStateOf(runCatching { prefs?.getStringSet("ids") }.getOrNull().orEmpty()) }
    // when the show itself came, or else the season's first episode: what counts as "after the rest"
    val since = remember(show.added, eps) { listOfNotNull(show.added.takeIf { it > 0 }, eps.filter { it.added > 0 }.minOfOrNull { it.added }).minOrNull() ?: 0L }
    return remember(since, opened) {
        NewEpisodes(since, opened) { id ->
            val now = (opened - id) + id
            opened = now
            runCatching { prefs?.putStringSet("ids", now.toList().takeLast(400).toSet()) }
        }
    }
}
