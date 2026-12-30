// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import app.sykino.client.ui.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.focus.focusProperties
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.height
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import dev.chrisbanes.haze.hazeSource
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import coil3.compose.LocalPlatformContext
import app.sykino.client.LocalPlatform
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.data.Item
import app.sykino.client.data.storyMatches
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Filter
import app.sykino.client.data.Settings
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first

const val GITHUB_URL = "https://github.com/Goodborn/Sykino"
/** Sykino's website. Not online yet: a stand-in address until it is. */
const val WEBSITE_URL = "https://sykino.app"

/**
 * What a Browse page had loaded and where it was scrolled: kept while the page is in the back
 * stack, so opening a film and coming back lands where you were, not at the top.
 */
/** What a search looks in: the film's name (the usual), the people in it, or its story. */
enum class SearchBy(val label: String, val hint: String) {
    Name("Name", "Film or show name"), Actor("Actor", "An actor's name"), Story("Story", "A bit of the story")
}

class BrowseMemory(base: Filter) {
    var filter by mutableStateOf(base)
    var query by mutableStateOf("")
    var searchBy by mutableStateOf(SearchBy.Name)
    /** Movies and Shows: "Downloads" is picked beside Favorites, so the page lists what's kept on this device. */
    var downloads by mutableStateOf(false)
    val items = mutableStateListOf<Item>()
    var total by mutableIntStateOf(-1)
    /** the genre chips, kept so coming back doesn't build them again while the page fades in */
    var genreNames by mutableStateOf<List<String>>(emptyList())
    /** the filter, layout and search the items are for; a change loads them again */
    internal var loadedFor: Any? = null
    /** bumped on every fresh load: a page still on its way for an older one is dropped, not added */
    internal var generation = 0
    /** the [app.sykino.client.data.LibraryChanged] version the items were loaded after */
    internal var libraryVersion = app.sykino.client.data.LibraryChanged.version
    /** how far into the server's list the loaded pages reach (with several genres picked some are left out here, so items.size is not it) */
    internal var fetched = 0
    val grid = androidx.compose.foundation.lazy.grid.LazyGridState()
    val list = androidx.compose.foundation.lazy.LazyListState()
    val rows = androidx.compose.foundation.lazy.LazyListState()
}

/**
 * A tab's first screenful and its genres, fetched while Home is open ([app.sykino.client.data.Jellyfin.ahead]), so the
 * tab opens whole the first time too. Asked exactly as [BrowseScreen] asks with nothing picked.
 */
suspend fun warmBrowse(api: app.sykino.client.data.Jellyfin, section: Section, posters: ((List<Item>) -> Unit)? = null) {
    val filter = Filter()
    val types = when (section) { Section.Movies -> "Movie"; Section.Shows -> "Series"; else -> return }
    val ask = filter
    val first = api.ahead(5 * 60_000L) { api.library(types, 0, ask, "", limit = 120).also { api.genres(types) } }
    // and the first screenful of their posters, so they're there in the tab's first frame instead of fading in after it
    // (Series and Anime share one list on the server: each keeps its own half, as the tab does)
    first?.first?.let { list -> posters?.invoke(list.take(18)) }
}

/** A poster in the tabs' grid, as [PosterTile] asks for it ([cell] wide). */
internal fun gridPoster(api: app.sykino.client.data.Jellyfin, item: Item, cellPx: Int): String? =
    item.imageTags["Primary"]?.let { api.image(item.id, "Primary", (cellPx * 1.2f).toInt(), it) }

/** How wide the tabs' grid draws a poster. */
internal fun gridCell(compact: Boolean) = if (compact) 104.dp else 150.dp

enum class Section(val label: String) {
    Home("Home"), Movies("Movies"), Shows("Shows"), Favorites("Favorites"), Franchises("Franchises"), Search("Search");
    val icon get() = when (this) {
        Home -> JbIcons.home; Movies -> JbIcons.film; Shows -> JbIcons.tv
        Favorites -> JbIcons.heart; Franchises -> JbIcons.stack; Search -> JbIcons.search
    }
}

@Composable
internal fun ProfileButton(isOpen: Boolean, onToggle: () -> Unit, onSettings: () -> Unit, onLogout: () -> Unit, size: Dp, frame: Frame, onClose: () -> Unit) {
    val hint = rememberHint()
    val name = LocalApi.current?.session?.userName.orEmpty()
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val hovered by source.collectIsHoveredAsState()
    val reachable = LocalBarReachable.current
    // lights up (a brand ring, a touch bigger) while pointed at, picked by the remote or open
    val lit by animateFloatAsState(if (focused || hovered || isOpen) 1f else 0f,
        tween(260, easing = androidx.compose.animation.core.CubicBezierEasing(0.2f, 0.8f, 0.3f, 1f)), label = "face")
    Box {
        // the bar's gear (in place of the face): the same menu, a gear in a soft circle that lights up when pointed at
        if (frame == Frame.Gear) {
            Box(Modifier.hint(hint).size(40.dp)
                .then(if (LocalIsTv.current) Modifier.focusProperties { canFocus = reachable() || focused } else Modifier)
                .clip(CircleShape).background(when { isOpen -> Jb.accent; lit > 0.01f -> Color.White.copy(alpha = 0.10f + 0.1f * lit); else -> Color.Transparent })
                .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onToggle)
                .semantics { contentDescription = "Profile and settings" },
                contentAlignment = Alignment.Center) {
                Image(JbIcons.gear, null, Modifier.size(20.dp).graphicsLayer { rotationZ = 60f * lit },
                    colorFilter = ColorFilter.tint(if (isOpen) Jb.onAccent else Color.White.copy(alpha = 0.9f + 0.1f * lit)))
            }
            if (!isOpen) HintBubble(hint, if (name.isEmpty()) "Profile and settings" else "$name · Profile and settings")
            DropDown(isOpen, onClose, 48.dp) {
                ProfileMenu(onClose = onClose, onAdvanced = { onClose(); onSettings() }, onLogout = { onClose(); onLogout() })
            }
            return@Box
        }
        // every edge is drawn as a smooth circle rather than cut out, so nothing looks jagged: a soft shadow and a
        // dark rim lift it off the picture, and the brand look's champagne ring comes in only while it's lit
        val inset = if (frame == Frame.Ring) 4.5.dp else 0.dp
        Box(Modifier.hint(hint).size(size)
            .then(if (LocalIsTv.current) Modifier.focusProperties { canFocus = reachable() || focused } else Modifier.focusProperties { canFocus = false })
            .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onToggle)
            .semantics { contentDescription = "Profile and settings" }
            .graphicsLayer { val k = 1f + 0.06f * lit; scaleX = k; scaleY = k }
            .drawBehind {
                val c = center
                val face = this.size.minDimension / 2 - inset.toPx()
                val stroke = 2.dp.toPx()
                val ring = face + 2.5.dp.toPx() + stroke / 2
                val a = lit
                // a soft shadow just outside the face (or its ring) lifts it off bright pictures
                val edge = if (frame == Frame.Ring) ring + stroke / 2 else face
                val glow = edge * 1.3f
                val at = c + Offset(0f, edge * 0.06f)
                drawCircle(Brush.radialGradient(0f to Color.Black.copy(alpha = 0.45f), edge / glow to Color.Black.copy(alpha = 0.45f),
                    1f to Color.Transparent, center = at, radius = glow), glow, at)
                drawCircle(Color.Black.copy(alpha = 0.35f * (1f - a)), face + 1.dp.toPx(), c, style = Stroke(2.dp.toPx()))
                if (a > 0.01f) drawCircle(Jb.logoGradient, ring, c, alpha = a, style = Stroke(stroke))
            },
            contentAlignment = Alignment.Center,
        ) {
            ProfileFace(size - inset * 2, Modifier.drawWithContent {
                drawContent()
                // a little light from above and a fine glassy edge
                val r = this.size.minDimension / 2
                drawCircle(Brush.verticalGradient(0f to Color.White.copy(alpha = 0.16f), 0.5f to Color.Transparent), r)
                drawCircle(Color.White.copy(alpha = 0.18f), r - 0.5.dp.toPx(), style = Stroke(1.dp.toPx()))
            })
        }
        if (!isOpen) HintBubble(hint, if (name.isEmpty()) "Profile and settings" else "$name · Profile and settings")
        DropDown(isOpen, onClose, size + 8.dp) {
            ProfileMenu(onClose = onClose, onAdvanced = { onClose(); onSettings() }, onLogout = { onClose(); onLogout() })
        }
    }
}

/** A small card that opens just below its button and closes when tapping elsewhere; it slides back up as it closes. */
@Composable
internal fun DropDown(open: Boolean, onDismiss: () -> Unit, below: Dp, content: @Composable () -> Unit) {
    val gap = with(LocalDensity.current) { below.roundToPx() }
    val appear = remember { androidx.compose.animation.core.Animatable(0f) }
    var shown by remember { mutableStateOf(open) }
    LaunchedEffect(open) {
        if (open) { shown = true; appear.animateTo(1f, tween(300, easing = androidx.compose.animation.core.CubicBezierEasing(0.2f, 0.8f, 0.3f, 1f))) }
        else { appear.animateTo(0f, tween(160, easing = androidx.compose.animation.core.FastOutLinearInEasing)); shown = false }
    }
    if (!open && !shown) return
    androidx.compose.ui.window.Popup(
        alignment = Alignment.TopEnd,
        offset = androidx.compose.ui.unit.IntOffset(0, gap),
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.PopupProperties(focusable = true),
    ) {
        // slides and fades down out of the button
        Column(
            Modifier.graphicsLayer {
                alpha = appear.value
                translationY = (1 - appear.value) * -14.dp.toPx()
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(1f, 0f)
                scaleY = 0.92f + 0.08f * appear.value
            }
                .width(IntrinsicSize.Max)   // as wide as its longest line, no empty space
                .glassMenu(RoundedCornerShape(18.dp))
                .padding(vertical = 8.dp),
        ) { content() }
    }
}

@Composable
private fun ProfileMenu(onClose: () -> Unit, onAdvanced: () -> Unit, onLogout: () -> Unit) {
    val openProfile = LocalOpenProfile.current
    // opened, the remote (or keyboard) is already on its first line
    val first = rememberStartFocus()
    MenuLine("User settings", JbIcons.gear, Modifier.startFocus(first), onAdvanced)
    // admins only: Server admin (Jellyfin's own dashboard is in About)
    val api = LocalApi.current
    val platform = LocalPlatform.current
    if (api != null && api.session.isAdmin) {
        val openAdmin = LocalOpenAdmin.current
        MenuLine("Server admin", JbIcons.people, Modifier) { onClose(); openAdmin() }
    }
    MenuLine("View profile", JbIcons.user, Modifier) { onClose(); openProfile() }
    // phones and PCs: let a TV in as this profile
    if (!platform.isTv) MenuLine("Sign in a TV", JbIcons.tv, Modifier) { onClose(); app.sykino.client.data.TvAsks.signingIn = true }
    val openPlaylists = LocalOpenPlaylists.current
    MenuLine("Playlists", JbIcons.list, Modifier) { onClose(); openPlaylists() }
    val openHistory = LocalOpenHistory.current
    MenuLine("Watch history", JbIcons.history, Modifier) { onClose(); openHistory() }
    // About always last, just above Log out
    val openAbout = LocalOpenAbout.current
    MenuLine("About", JbIcons.info, Modifier) { onClose(); openAbout() }
    // no Quit: the window's ×, a TV's Home or Back, and a phone's own app switcher close Sykino
    MenuLine("Log out", JbIcons.logout, Modifier, onLogout)
}

@Composable
private fun Divider() {
    Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).height(1.dp).background(Color.White.copy(alpha = 0.06f)))
}

/** The signed-in profile's face: its own picture, or the smiley it had in the picker. */
@Composable
fun ProfileFace(size: Dp, modifier: Modifier = Modifier) {
    val api = LocalApi.current ?: return
    val s = api.session
    Box(modifier.size(size).clip(CircleShape).background(Jb.surfaceHi)) {
        GenericAvatars.Face(s.avatarSlot, GenericAvatars.isKids(s.userName, s.userId), Modifier.fillMaxSize())
        s.avatarTag?.let { tag ->
            AsyncImage("${s.serverUrl}/Users/${s.userId}/Images/Primary?maxWidth=200&tag=$tag", null,
                Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
    }
}

@Composable
private fun MenuLine(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsHighlightedAsState()
    Row(
        modifier.fillMaxWidth().background(if (focused) Jb.focus.copy(alpha = 0.14f) else Color.Transparent)
            .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(icon, null, Modifier.size(20.dp), colorFilter = ColorFilter.tint(if (focused) Jb.text else Jb.textDim))
        Spacer(Modifier.width(12.dp))
        Text(label, fontSize = 15.sp, color = if (focused) Jb.text else Jb.textDim)
    }
}

/**
 * Search on a TV while its keyboard is up: what was found so far as one row of posters, as tall as the room between
 * the field and the keyboard allows. Back (or the keyboard's Search) puts the keyboard away and the full grid shows.
 */
@Composable
private fun TypingStrip(api: Jellyfin, found: List<Item>, height: Dp, nothing: Boolean, onOpen: (Item) -> Unit) {
    if (nothing) { Text("Nothing in your Library matches.", color = Jb.textDim, fontSize = 14.sp); return }
    if (found.isEmpty()) return
    val width = height / 1.5f
    androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(found.take(30), key = { it.id }) { PosterTile(api, it, width, showTitles = false) { onOpen(it) } }
    }
}

/** Movies, shows, a genre or search, with filters and grid / rows / list layouts. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun BrowseScreen(
    api: Jellyfin,
    settings: Settings,
    section: Section,
    genre: String?,
    onSection: (Section) -> Unit,
    onOpen: (Item) -> Unit,
    onSettings: () -> Unit,
    onSwitchProfile: () -> Unit,
    onBack: () -> Unit,
    memory: BrowseMemory = remember(section, genre) { BrowseMemory(Filter(genre = genre, favorites = section == Section.Favorites)) },
    onPlay: (Item) -> Unit = onOpen,
) {
    BackHandler(onBack = onBack)
    // what's kept on this device, films on Movies and episodes on Shows (not on a TV, which keeps none, nor a genre's page)
    val saved = if (genre == null && (section == Section.Movies || section == Section.Shows)) rememberDownloads(shows = section == Section.Shows, on = memory.downloads || app.sykino.client.data.Offline.on) else null
    // without the server, what's on this device is all there is to list
    val inDownloads = saved != null && (memory.downloads || app.sykino.client.data.Offline.on)
    // opening a film (from Search above all) puts the on-screen keyboard away at once, so the film's page shows whole;
    // a phone or tablet's typing field also lets go, so the keyboard doesn't come back behind it (a TV keeps its focus,
    // to land back on the same spot)
    val keyboardNow = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val focusNow = androidx.compose.ui.platform.LocalFocusManager.current
    val tvNow = LocalIsTv.current
    val openItem = onOpen
    val onOpen: (Item) -> Unit = { keyboardNow?.hide(); if (!tvNow) focusNow.clearFocus(force = true); openItem(it) }
    val base = Filter(genre = genre, favorites = section == Section.Favorites)
    var filter by memory::filter
    // read when asked, so a page loading after a change always uses the type picked now
    fun typesNow() = when (section) { Section.Movies -> "Movie"; Section.Shows -> "Series"; else -> "Movie,Series" }
    val types = typesNow()
    var query by memory::query
    var searchBy by memory::searchBy
    val items = memory.items
    var total by memory::total
    var loading by remember(section, genre) { mutableStateOf(false) }
    var menu by remember { mutableStateOf<String?>(null) }
    var genreNames by memory::genreNames
    // the posters always sit in a grid
    val layout = Settings.Layout.Grid
    val isSearch = section == Section.Search
    val storySearch = app.sykino.client.LocalFeatures.current.storySearch
    val scope = rememberCoroutineScope()

    // a page the server couldn't be asked for (the Wi-Fi dipped, a slow link timed out): asked for again shortly,
    // instead of the list ending there (or saying "Nothing found") until it's refreshed by hand
    var lost by remember(section, genre) { mutableIntStateOf(0) }
    // [want]: at least this many loaded (a jump down the A–Z strip), in pages of up to 1000
    suspend fun more(want: Int = 0) {
        if (loading || (total >= 0 && items.size >= total)) return
        loading = true
        val gen = memory.generation
        // by actor or story: every match at once, looked for in the whole library's details
        if (isSearch && searchBy != SearchBy.Name) {
            val found = if (query.isBlank()) emptyList() else api.storyMatches(query, types, peopleOnly = searchBy == SearchBy.Actor)
            if (gen != memory.generation) return
            items += found.distinctBy { it.id }
            total = items.size
            loading = false
            return
        }
        // rows need everything at once to group it by genre
        // several picked genres are checked here (the server takes any of them), so go on until a page has some
        val split = filter.also.isNotEmpty()
        var count: Int
        val seen = items.map { it.id }.toHashSet()
        var added = 0
        while (true) {
            val ask = filter
            val got = try {
                api.libraryPage(typesNow(), if (split) memory.fetched else items.size, ask, query,
                    limit = if (layout == Settings.Layout.Rows) 3000 else (want - items.size).coerceIn(120, 1000))
            // (the page left while it was asked for: nothing is left saying it's still loading)
            } catch (e: kotlinx.coroutines.CancellationException) { if (gen == memory.generation) loading = false; throw e }
            // typed on or changed a filter meanwhile: this page was for what came before (adding it mixed old
            // results in, and a film there twice crashed the grid)
            if (gen != memory.generation) return
            if (got == null) { loading = false; lost++; return }
            var found = got.first; count = got.second
            // counted from what the server sent, not what was kept: the next page starts after it
            memory.fetched += got.first.size
            // the server's genre filter means "any of"; a film must have every picked genre, so the rest is checked here
            if (filter.also.isNotEmpty()) found = found.filter { p -> filter.also.all { a -> p.genres.any { it.equals(a, ignoreCase = true) } } }
            // shown as each page comes, so the first posters don't wait for the pages after them
            val fresh = found.filter { seen.add(it.id) }
            items += fresh
            // a search by name: the film with exactly that name first, then ones starting with it
            if (isSearch && query.isNotBlank() && fresh.isNotEmpty()) {
                val ranked = items.sortedBy { app.sykino.client.data.nameRank(it.name, query) }
                if (ranked != items.toList()) { items.clear(); items += ranked }
            }
            added += fresh.size
            // a page with only a few that fit the picked genres isn't enough to fill the screen, which
            // would also never ask for more: go on until there are a screenful or the list runs out
            if (!split || added >= 30 || memory.fetched >= count || got.first.isEmpty()) break
        }
        // the other half isn't counted, so more is asked for until the list runs out
        total = if (split && memory.fetched < count) items.size + 1 else if (split) items.size else count
        loading = false
    }
    // the list asked for last: a newer one (another letter typed, a filter changed) stops it, rather than it carrying
    // on to the end only to be thrown away, while the one wanted now waits behind it
    val reloading = remember { arrayOfNulls<kotlinx.coroutines.Job>(1) }
    fun reload() {
        reloading[0]?.cancel()
        memory.generation++; memory.fetched = 0; items.clear(); total = -1; loading = false
        reloading[0] = scope.launch { more() }
    }
    // back from a film's page: what was loaded is still here, so only a real change loads again
    fun reloadIfChanged() {
        val key = listOf(filter, layout, query, searchBy)
        if (memory.loadedFor == key && total >= 0) return
        memory.loadedFor = key
        reload()
    }

    // pull down at the top: find the server again, then the list fresh; pictures that failed are asked for again
    var refreshes by remember { mutableIntStateOf(0) }
    // the list as it was, shown while the fresh one loads, so the page doesn't go blank and every poster stays where it is
    var holding by remember { androidx.compose.runtime.mutableStateOf<List<Item>?>(null) }
    val refresh: suspend () -> Unit = {
        runCatching { api.pickAddress() }
        memory.generation++
        memory.fetched = 0
        holding = items.toList()
        items.clear(); total = -1; loading = false
        memory.loadedFor = listOf(filter, layout, query, searchBy)
        runCatching { more() }
        // the next page may have started it instead: the old list stays until the fresh one is in
        kotlinx.coroutines.withTimeoutOrNull(15_000) { androidx.compose.runtime.snapshotFlow { loading }.first { !it } }
        holding = null
        loading = false
        runCatching { genreNames = api.genres(types) }
        refreshes++
    }

    // a film deleted on this device: the list loads again without it
    val libraryVersion = app.sykino.client.data.LibraryChanged.version
    LaunchedEffect(libraryVersion) {
        if (libraryVersion == memory.libraryVersion) return@LaunchedEffect
        memory.libraryVersion = libraryVersion
        refresh()
    }

    LaunchedEffect(lost) {
        if (lost == 0) return@LaunchedEffect
        // a little longer each time in a row, while the page is the one on screen
        delay((2000L * lost).coerceAtMost(15_000L))
        app.sykino.client.AppVisibility.awaitQuiet()
        val before = items.size
        more()
        // through again: the next miss starts from a short wait
        if (items.size > before || total >= 0 && items.size >= total) lost = 0
    }
    LaunchedEffect(section) { genreNames = api.genres(types) }
    LaunchedEffect(filter, layout) { reloadIfChanged() }
    if (isSearch) LaunchedEffect(query) { delay(350); reloadIfChanged() }
    if (isSearch) LaunchedEffect(searchBy) { reloadIfChanged() }
    // the admin switched story search off: back to names
    if (!storySearch && searchBy == SearchBy.Story) searchBy = SearchBy.Name

    // (a tab has no fill of its own: it lies on the colours the tabs share, see App)
    BoxWithConstraints(Modifier.fillMaxSize().then(if (LocalSharedAmbient.current) Modifier else Modifier.background(Jb.bg))) {
        // every list page lies on the soft colours of the film last on Home's banner
        PageAmbient()
        // what lies under the top bar, shared with it for its see-through blur (not on a TV, or a slow device)
        val haze = if (LocalIsTv.current || DrawSpeed.slow) null else dev.chrisbanes.haze.rememberHazeState()
        val hazed = if (haze != null) Modifier.hazeSource(haze) else Modifier
        // Search's filters, shown only once the button beside its field is pressed
        var searchFilters by remember { mutableStateOf(false) }
        val compact = maxWidth < 600.dp
        val gutter = pageGutter(maxWidth, compact)
        val cell = gridCell(compact)
        val top = barSpace(compact)
        // a TV's keyboard covers the lower half of the screen: while it's up, Search drops its heading, its Search by and
        // filter rows, and shows what it finds as one strip of posters between the field and the keyboard
        val onTv = LocalIsTv.current
        val imeBottom = WindowInsets.ime.asPaddingValues().calculateBottomPadding()
        val tvTyping = isSearch && onTv && (imeBottom > 60.dp || LocalPlatform.current.keyboardShown())
        // a floating keyboard doesn't say how much it covers: count on the lower half
        val covered = maxOf(imeBottom, maxHeight * 0.48f)
        val stripHeight = (maxHeight - covered - top - 54.dp - 34.dp).coerceIn(90.dp, 300.dp)
        val shown = if (tvTyping || inDownloads) emptyList() else holding ?: items
        val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
        val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
        // Search's field (the typing one while a TV's keyboard is up, the big one after)
        val searchFocus = remember { androidx.compose.ui.focus.FocusRequester() }
        // the keyboard's Search was pressed while typing on a TV: once the results show, the remote goes down to them
        var downToResults by remember { mutableStateOf(false) }
        // A TV's keyboard going away swaps the typing field and its strip of posters for the full page, and whatever the
        // remote was on goes with them: nothing had the focus any more, the arrows did nothing and only Back worked.
        // So once the page has settled, the remote is put back on the field, and down onto the results after Search.
        var wasTyping by remember { mutableStateOf(false) }
        LaunchedEffect(tvTyping) {
            if (wasTyping && !tvTyping && isSearch) {
                delay(150)
                runCatching { searchFocus.requestFocus() }
                if (downToResults) { delay(100); focusManager.moveFocus(androidx.compose.ui.focus.FocusDirection.Down) }
                downToResults = false
            }
            wasTyping = tvTyping
        }
        val title = when {
            genre != null -> genre
            isSearch -> "Search"
            section == Section.Favorites -> "Favorites"
            else -> null
        }
        val header: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (genre != null) {
                        JbButton(null, onBack, icon = JbIcons.back, round = true, description = "Back")
                        HomeNextToBack()
                        Spacer(Modifier.width(8.dp))
                    }
                    if (title != null && !tvTyping && !isSearch) Text(title, fontSize = if (compact) 24.sp else 30.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    else Spacer(Modifier.weight(1f))
                }
                if (isSearch) {
                    // opening Search puts the cursor in the field, ready to type
                    LaunchedEffect(Unit) { delay(150); runCatching { searchFocus.requestFocus() } }
                    // the keyboard's Search (or Done) puts it away and the remote goes down to what was found (on a TV
                    // still typing, only once the page has swapped back, see above)
                    val done = {
                        keyboard?.hide()
                        if (onTv) { if (tvTyping) downToResults = true else focusManager.moveFocus(androidx.compose.ui.focus.FocusDirection.Down) }
                    }
                    if (tvTyping) JbField(query, { query = it }, searchBy.hint,
                        modifier = Modifier.fillMaxWidth().focusRequester(searchFocus),
                        imeAction = androidx.compose.ui.text.input.ImeAction.Search, onDone = { done() })
                    else SearchHero(query, { query = it }, searchBy.hint, compact, Modifier.focusRequester(searchFocus),
                        filtersOpen = searchFilters, onFilters = { searchFilters = !searchFilters }) { done() }
                    if (tvTyping) TypingStrip(api, holding ?: items, stripHeight, query.isNotBlank() && !loading && total == 0, onOpen)
                    // what the words are looked for in: the name unless picked otherwise (once something is typed)
                    if (!tvTyping && searchFilters) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Search by", fontSize = 14.sp, color = Jb.textDim)
                        SearchBy.entries.filter { it != SearchBy.Story || storySearch }.forEach { by ->
                            Chip(by.label, searchBy == by, arrow = false) { searchBy = by }
                        }
                    }
                }
                if (!tvTyping && !(inDownloads && app.sykino.client.data.Offline.on) && (!isSearch || (searchBy == SearchBy.Name && searchFilters))) FilterChips(filter, genre == null, genreNames.mainGenresOnly(), compact, kindChip = false, random = !isSearch && section != Section.Favorites, search = isSearch, open = menu, downloads = if (saved == null) null else inDownloads, onDownloads = { memory.downloads = true }, onFilter = { memory.downloads = false; filter = it }, onOpen = { menu = if (it == menu) null else it }, onClear = { filter = base }, drop = { key ->
                    val decades = listOf(null, 2020, 2010, 2000, 1990, 1980, 1970, 0)
                    when (key) {
                        "genre" -> {
                            val names = genreNames.mainGenresOnly()
                            val picked = listOfNotNull(filter.genre) + filter.also
                            DropMenu(names, -1, { i ->
                                val g = names[i]
                                val on = picked.any { it.equals(g, ignoreCase = true) }
                                val next = if (on) picked.filterNot { it.equals(g, ignoreCase = true) } else picked + g
                                filter = filter.copy(genre = next.firstOrNull(), also = next.drop(1))
                            }, { menu = null }, marked = names.indices.filter { i -> picked.any { it.equals(names[i], ignoreCase = true) } }.toSet())
                        }
                        "kind" -> DropMenu(Filter.Kind.entries.map { it.label }, filter.kind.ordinal,
                            { i -> filter = filter.copy(kind = Filter.Kind.entries[i].takeIf { it != filter.kind } ?: Filter.Kind.Any); menu = null }, { menu = null })
                        "watched" -> DropMenu(Filter.Watched.entries.map { it.label }, filter.watched.ordinal,
                            { i -> filter = filter.copy(watched = Filter.Watched.entries[i].takeIf { it != filter.watched } ?: Filter.Watched.Any); menu = null }, { menu = null })
                        "decade" -> DropMenu(decades.map { decadeLabel(it) }, decades.indexOf(filter.decade),
                            { i -> filter = filter.copy(decade = decades[i].takeIf { it != filter.decade }); menu = null }, { menu = null })
                        "quality" -> DropMenu(Filter.Quality.entries.map { it.label }, filter.quality.ordinal,
                            { i -> filter = filter.copy(quality = Filter.Quality.entries[i].takeIf { it != filter.quality } ?: Filter.Quality.Any); menu = null }, { menu = null })
                        "rating" -> DropMenu(Filter.Rating.entries.map { it.label }, filter.rating.ordinal,
                            { i -> filter = filter.copy(rating = Filter.Rating.entries[i].takeIf { it != filter.rating } ?: Filter.Rating.Any); menu = null }, { menu = null })
                    }
                })
                // what's already here comes first, under its own heading; what isn't follows below
                if (isSearch && !tvTyping && query.isNotBlank() && (items.isNotEmpty() || total == 0))
                    Text("Library", fontSize = if (compact) 16.sp else 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 10.dp))
                if (!tvTyping && !inDownloads && total == 0 && !loading && (!isSearch || query.isNotBlank())) Text(when {
                    section == Section.Favorites && !filter.active -> "No favorites yet. Tap ♥ on a film or show to add it."
                    isSearch -> "Nothing in your Library matches."
                    else -> "Nothing found."
                }, color = Jb.textDim)
            }
        }

        val onTop by remember { mutableStateOf(0f) }
        val page = remember { androidx.compose.ui.focus.FocusRequester() }
        // the A–Z strip down the right of a long list (not Search, nor several genres picked at once, whose list the
        // server can't count; nor a TV, whose remote moves through the posters)
        val letters = !isSearch && !onTv && !inDownloads && layout == Settings.Layout.Grid && filter.also.isEmpty() && total > 40
        val letterWidth = if (compact) 20.dp else 24.dp
        val jumping = remember { arrayOfNulls<kotlinx.coroutines.Job>(1) }
        fun jumpTo(letter: Char) {
            jumping[0]?.cancel()
            jumping[0] = scope.launch {
                // a slide along the strip passes many letters: only the one it rests on is gone to
                delay(90)
                val gen = memory.generation
                val at = if (letter == '#') 0 else api.countBefore(typesNow(), filter, letter) ?: return@launch
                // the posters up to there, then a screenful more
                while (gen == memory.generation && items.size <= at && (total < 0 || items.size < total)) {
                    snapshotFlow { loading }.first { !it }
                    val before = items.size
                    more(want = at + 60)
                    if (items.size == before) break
                }
                if (gen != memory.generation || items.isEmpty()) return@launch
                // (item 0 is the header with the filters)
                memory.grid.scrollToItem(1 + at.coerceIn(0, items.size - 1))
            }
        }
        PullToRefresh(refresh, Modifier.fillMaxSize().then(hazed), indicatorTop = top - 20.dp) { androidx.compose.runtime.CompositionLocalProvider(LocalImageRound provides refreshes) {
        when (layout) {
            Settings.Layout.Grid -> {
                val grid = memory.grid
                LaunchedEffect(grid) {
                    snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
                        .distinctUntilChanged().filter { it >= items.size - 24 }.collect { if (!memory.downloads) more() }
                }
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(cell),
                    state = grid,
                    flingBehavior = rememberGlide(),
                    contentPadding = PaddingValues(start = gutter, end = if (letters) maxOf(gutter, letterWidth + 8.dp) else gutter, top = top, bottom = 40.dp),
                    horizontalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 18.dp),
                    verticalArrangement = Arrangement.spacedBy(if (compact) 14.dp else 22.dp),
                    modifier = Modifier.fillMaxSize().tvPage(page),
                ) {
                    item(span = { GridItemSpan(maxLineSpan) }) { header() }
                    items(shown, key = { it.id }, contentType = { "item" }) { Box(Modifier.animateItem(fadeInSpec = tween(380), fadeOutSpec = tween(200), placementSpec = tween(380))) { PosterTile(api, it, cell) { onOpen(it) } } }
                    if (saved != null && inDownloads) downloadItems(saved, onPlay)
                    // (also between tries for a page the server couldn't be asked for)
                    if (!inDownloads && (loading || lost > 0)) item(span = { GridItemSpan(maxLineSpan) }) { Loading() }
                    // under the library: what matches by name but isn't here, to ask for (a full grid when nothing is here)
                    if (isSearch && !tvTyping && searchBy == SearchBy.Name) item(span = { GridItemSpan(maxLineSpan) }) {
                        // a film that isn't here can't be a favourite or watched yet
                        if (!filter.favorites && filter.watched != Filter.Watched.Watched)
                            AskRow(query, compact, cell, wide = total == 0 && !loading, filter = filter)
                    }
                    // the end of the list: the logo and name, and a way back up
                    if (!isSearch && !loading && lost == 0 && shown.isNotEmpty() && items.size >= total)
                        item(key = "end", span = { GridItemSpan(maxLineSpan) }) {
                            PageEndFill({ grid.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "end" }?.offset?.y }, { grid.layoutInfo.viewportEndOffset - grid.layoutInfo.afterContentPadding }, scrolled = grid.canScrollBackward) {
                                scope.launch { grid.animateScrollToItem(0) } } }
                }
            }
            Settings.Layout.List -> {
                val list = memory.list
                LaunchedEffect(list) {
                    snapshotFlow { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
                        .distinctUntilChanged().filter { it >= items.size - 12 }.collect { more() }
                }
                LazyColumn(
                    state = list,
                    flingBehavior = rememberGlide(),
                    contentPadding = PaddingValues(start = gutter, end = gutter, top = top, bottom = 40.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize().tvPage(page),
                ) {
                    item { header() }
                    items(shown, key = { it.id }, contentType = { "item" }) { Box(Modifier.animateItem(fadeInSpec = tween(380), fadeOutSpec = tween(200), placementSpec = tween(380))) { ListRow(api, it) { onOpen(it) } } }
                    if (loading) item { Loading() }
                    if (!isSearch && !loading && shown.isNotEmpty() && items.size >= total) item(key = "end") { PageEndFill({ list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "end" }?.offset }, { list.layoutInfo.viewportEndOffset - list.layoutInfo.afterContentPadding }, scrolled = list.canScrollBackward) { scope.launch { list.animateScrollToItem(0) } } }
                }
            }
            Settings.Layout.Rows -> {
                val groups = remember(items.size, holding, tvTyping) {
                    val by = LinkedHashMap<String, MutableList<Item>>()
                    // a genre named twice in a film's details would put it in that row twice (two of one key crash the row)
                    for (it in shown) for (g in it.genres.ifEmpty { listOf("Other") }.distinct()) by.getOrPut(g) { mutableListOf() }.add(it)
                    by.entries.sortedByDescending { it.value.size }.map { it.key to it.value.toList() }
                }
                LazyColumn(
                    state = memory.rows,
                    flingBehavior = rememberGlide(),
                    contentPadding = PaddingValues(top = top, bottom = 40.dp),
                    verticalArrangement = Arrangement.spacedBy(22.dp),
                    modifier = Modifier.fillMaxSize().tvPage(page),
                ) {
                    item { Box(Modifier.padding(horizontal = gutter)) { header() } }
                    items(groups, key = { it.first }, contentType = { "row" }) { (name, list) ->
                        Column {
                            Text(name, fontSize = if (compact) 17.sp else 20.sp, fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(start = gutter, bottom = 10.dp))
                            EagerSideways {
                                val rowState = androidx.compose.foundation.lazy.rememberLazyListState()
                                LazyRow(
                                    state = rowState,
                                    modifier = Modifier.mouseDrag(rowState).tvRow(),
                                    flingBehavior = rememberGlide(),
                                    contentPadding = PaddingValues(horizontal = gutter),
                                    horizontalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 16.dp),
                                ) { itemsIndexed(list, key = { _, it -> it.id }, contentType = { _, _ -> "item" }) { i, it -> Box(Modifier.width(cell).rowEdges(i, list.size)) { PosterTile(api, it, cell) { onOpen(it) } } } }
                            }
                        }
                    }
                    if (loading) item { Loading() }
                    if (!isSearch && !loading && shown.isNotEmpty() && items.size >= total) item(key = "end") { PageEndFill({ memory.rows.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "end" }?.offset }, { memory.rows.layoutInfo.viewportEndOffset - memory.rows.layoutInfo.afterContentPadding }, scrolled = memory.rows.canScrollBackward) { scope.launch { memory.rows.animateScrollToItem(0) } } }
                }
            }
        }
        } }
        if (letters) {
            val firstShown = remember(shown) { derivedStateOf { shown.getOrNull((memory.grid.firstVisibleItemIndex - 1).coerceAtLeast(0))?.let { fileLetter(it.name) } } }
            LetterBar(firstShown.value, ::jumpTo, Modifier.align(Alignment.CenterEnd).padding(top = top, bottom = 24.dp, end = 4.dp), letterWidth)
        }
        // the remote reaches the bar only from the page's top (its header with the filters in view)
        AmbientEdges()
        NavBar(section, { 0f }, compact, gutter, onSection, onSettings, onSwitchProfile, page, reachable = {
            when (layout) { Settings.Layout.Grid -> memory.grid.firstVisibleItemIndex; Settings.Layout.List -> memory.list.firstVisibleItemIndex
                else -> memory.rows.firstVisibleItemIndex } == 0 }, haze = haze, onLogo = refresh,
            // the tab pressed again: back to the top, as the page's end does (a genre's page opens the whole tab instead)
            onTop = if (genre != null) null else ({ scope.launch { runCatching { when (layout) {
                Settings.Layout.Grid -> memory.grid.animateScrollToItem(0)
                Settings.Layout.List -> memory.list.animateScrollToItem(0)
                else -> memory.rows.animateScrollToItem(0) } } } }))


        saved?.let { RemoveDownload(it) }
        Leaving(menu.takeIf { it == "random" }) { _ ->
            RandomPick(api, types, filter, false,
                section, onPick = { menu = null; onOpen(it) }, onDismiss = { menu = null })
        }
    }
}

private fun decadeLabel(d: Int?) = when (d) { null -> "Any year"; 0 -> "Before 1970"; else -> "${d}s" }

@Composable
private fun Loading() {
    Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) { LogoLoader(40.dp) }
}

@Composable
private fun FilterChips(filter: Filter, genreChip: Boolean, genres: List<String>, compact: Boolean, kindChip: Boolean = false, random: Boolean, open: String?, drop: @Composable (String) -> Unit,
                        search: Boolean = false, downloads: Boolean? = null, onDownloads: () -> Unit = {},
                        onOpen: (String) -> Unit, onFilter: (Filter) -> Unit, onClear: () -> Unit) {
    val picked = listOfNotNull(filter.genre) + filter.also
    // the chips sit on a dark see-through glass with white words, readable over any picture or colour behind them
    val segmented: @Composable (Boolean) -> Unit = { stretch ->
        // [downloads]: whether it's the one picked; null where there are none to show (a TV)
        val labels = listOfNotNull("All", "Unwatched", "Watched", "Favorites", "Downloads".takeIf { downloads != null })
        // five across a phone: a little smaller, so no word is cut short in any language
        val five = stretch && labels.size > 4
        val size = if (!five) 14.sp else if (labels.sumOf { Words.tr(it).length } > 44) 11.sp else 12.sp
        val at = when { downloads == true -> 4; filter.favorites -> 3; filter.watched == Filter.Watched.Unwatched -> 1; filter.watched == Filter.Watched.Watched -> 2; else -> 0 }
        Row((if (stretch) Modifier.fillMaxWidth() else Modifier).clip(RoundedCornerShape(50)).background(chipGlass)
            .border(1.dp, chipEdge, RoundedCornerShape(50)).padding(3.dp)) {
            labels.forEachIndexed { i, l ->
                val source = remember { MutableInteractionSource() }
                val focused by source.collectIsHighlightedAsState()
                val bg by androidx.compose.animation.animateColorAsState(if (focused) Jb.focus else if (i == at) Jb.accent else Color.Transparent, tween(260), label = "seg")
                val ink by androidx.compose.animation.animateColorAsState(if (focused || i == at) Jb.onAccent else chipInk, tween(260), label = "segInk")
                Text(l, fontSize = size, color = ink, fontWeight = if (i == at) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = (if (stretch) Modifier.weight(Words.tr(l).length + if (five) 4f else 6f) else Modifier).clip(RoundedCornerShape(50)).background(bg).hoverable(source)
                        .clickable(interactionSource = source, indication = null) {
                            if (i == 4) onDownloads() else onFilter(filter.copy(favorites = i == 3, watched = when (i) { 1 -> Filter.Watched.Unwatched; 2 -> Filter.Watched.Watched; else -> Filter.Watched.Any }))
                        }.padding(horizontal = if (stretch) 2.dp else 14.dp, vertical = 7.dp))
            }
        }
    }
    val genresChip: @Composable () -> Unit = {
        if (genreChip && genres.isNotEmpty()) Box { Chip("Genres", picked.isNotEmpty()) { onOpen("genre") }; if (open == "genre") drop("genre") }
    }
    val kind: @Composable () -> Unit = {
        if (kindChip) Box { Chip(if (filter.kind == Filter.Kind.Any) "Type" else filter.kind.label, filter.kind != Filter.Kind.Any) { onOpen("kind") }; if (open == "kind") drop("kind") }
    }
    val years: @Composable () -> Unit = { Box { Chip("Years", filter.decade != null) { onOpen("decade") }; if (open == "decade") drop("decade") } }
    // a search keeps only Years and Genres: those also sort out the films that aren't here yet
    val quality: @Composable () -> Unit = { if (!search) Box { Chip("Quality", filter.quality != Filter.Quality.Any) { onOpen("quality") }; if (open == "quality") drop("quality") } }
    val age: @Composable () -> Unit = { if (!search) Box { Chip("Age", filter.rating != Filter.Rating.Any) { onOpen("rating") }; if (open == "rating") drop("rating") } }
    val randomChip: @Composable () -> Unit = { if (random) Chip("🎲", true, arrow = false) { onOpen("random") } }
    // always there, so the chips don't shift when a filter is picked; faded and inert while nothing is filtered
    val rest: @Composable () -> Unit = {
        val any = filter.copy(genre = if (genreChip) filter.genre else null, also = emptyList(), favorites = false).active || (genreChip && filter.also.isNotEmpty())
        // (on a phone, where it would sit on a line of its own, only once something is filtered)
        if (!compact || any) Chip("Clear", false, quiet = true, enabled = any, onClick = onClear)
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // wide: the pill on the left, the other filters grouped on the right; narrow (a phone): the pill across the
        // width, and under it the other filters on as many lines as they need, all in view without sliding
        if (compact) {
            segmented(true)
            // (the other filters sort the server's list, not this device's)
            if (downloads != true)
            @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
            if (random) DiceCentred({ Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { kind(); genresChip(); years() } },
                { randomChip() }, { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { quality(); age(); rest() } })
            else androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                kind(); genresChip(); years(); quality(); age(); rest()
            }
        } else Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                segmented(false)
                Spacer(Modifier.weight(1f))
                if (downloads != true) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { kind(); genresChip(); years(); quality(); age(); rest() }
            }
            if (downloads != true) randomChip()
        }
    }
}

/** The kinds of film and show, not the server's every tag ("Based on a Novel", "USA", "Murder"…). */
private val mainGenres = listOf("Action", "Adventure", "Animation", "Anime", "Biography", "Comedy", "Crime", "Documentary", "Drama", "Family", "Fantasy",
    "History", "Horror", "Kids", "Music", "Musical", "Mystery", "Reality", "Romance", "Science Fiction", "Sci-Fi", "Sport", "Superhero", "Thriller", "War", "Western",
    "Action & Adventure", "Sci-Fi & Fantasy", "War & Politics", "Film-Noir", "Short", "Disaster", "Talk Show", "News")
internal fun List<String>.mainGenresOnly() = filter { g -> mainGenres.any { it.equals(g, ignoreCase = true) } }

/** A list that drops down right under the chip that was pressed. */
@Composable
internal fun DropMenu(options: List<String>, selected: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit, marked: Set<Int> = emptySet()) {
    val gap = with(LocalDensity.current) { 6.dp.roundToPx() }
    val position = remember(gap) { object : androidx.compose.ui.window.PopupPositionProvider {
        override fun calculatePosition(anchorBounds: androidx.compose.ui.unit.IntRect, windowSize: androidx.compose.ui.unit.IntSize,
            layoutDirection: androidx.compose.ui.unit.LayoutDirection, popupContentSize: androidx.compose.ui.unit.IntSize): androidx.compose.ui.unit.IntOffset {
            val x = anchorBounds.left.coerceIn(0, maxOf(0, windowSize.width - popupContentSize.width))
            val below = anchorBounds.bottom + gap
            val y = if (below + popupContentSize.height <= windowSize.height) below else maxOf(0, anchorBounds.top - gap - popupContentSize.height)
            return androidx.compose.ui.unit.IntOffset(x, y)
        }
    } }
    androidx.compose.ui.window.Popup(position, onDismissRequest = onDismiss, properties = androidx.compose.ui.window.PopupProperties(focusable = true)) {
        val first = rememberStartFocus()
        val appear by rememberAppear()
        Column(
            Modifier.graphicsLayer { alpha = appear; scaleY = 0.94f + 0.06f * appear; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.1f, 0f) }
                .width(IntrinsicSize.Max).widthIn(min = 170.dp, max = 280.dp).heightIn(max = 340.dp)
                .glassMenu(RoundedCornerShape(14.dp))
                .verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(vertical = 6.dp),
        ) {
            options.forEachIndexed { i, o ->
                val source = remember { MutableInteractionSource() }
                val focused by source.collectIsHighlightedAsState()
                Row(
                    (if (i == (marked.minOrNull() ?: maxOf(selected, 0))) Modifier.startFocus(first) else Modifier).fillMaxWidth()
                        .background(if (focused) Jb.focus.copy(alpha = 0.14f) else Color.Transparent)
                        .hoverable(source).clickable(interactionSource = source, indication = null) { onPick(i) }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val on = i == selected || i in marked
                    val ink by androidx.compose.animation.animateColorAsState(if (on || focused) Jb.text else Jb.textDim, tween(220), label = "dropInk")
                    val tick by androidx.compose.animation.core.animateFloatAsState(if (on) 1f else 0f, tween(220), label = "dropTick")
                    Text(o, fontSize = 14.sp, color = ink, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1, modifier = Modifier.weight(1f))
                    Image(JbIcons.check, null, Modifier.padding(start = 10.dp).size(16.dp).graphicsLayer { alpha = tick; scaleX = 0.6f + 0.4f * tick; scaleY = 0.6f + 0.4f * tick },
                        colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Jb.accent))
                }
            }
        }
    }
}

/**
 * A phone's second line of filters with the dice in the middle of the screen: the filters before it end at its left,
 * the ones after it start at its right. Where that doesn't fit, the filters are centred on their own line and the
 * dice centred under them.
 */
@Composable
private fun DiceCentred(left: @Composable () -> Unit, dice: @Composable () -> Unit, right: @Composable () -> Unit) {
    androidx.compose.ui.layout.Layout({ Box { left() }; Box { dice() }; Box { right() } }, Modifier.fillMaxWidth()) { ms, c ->
        val loose = c.copy(minWidth = 0, minHeight = 0)
        val (l, d, r) = ms.map { it.measure(loose) }
        val gap = 8.dp.roundToPx(); val w = c.maxWidth
        val lw = if (l.width > 0) l.width + gap else 0; val rw = if (r.width > 0) r.width + gap else 0
        val line = maxOf(l.height, d.height, r.height)
        when {
            maxOf(lw, rw) * 2 + d.width <= w -> layout(w, line) {
                val dx = (w - d.width) / 2
                l.place(dx - lw, (line - l.height) / 2); d.place(dx, (line - d.height) / 2); r.place(dx + d.width + gap, (line - r.height) / 2)
            }
            // too narrow: the filters on one line (or two), centred, and the dice centred under them
            lw + r.width <= w -> layout(w, maxOf(l.height, r.height) + gap + d.height) {
                val first = maxOf(l.height, r.height); val x = (w - lw - r.width) / 2
                l.place(x, (first - l.height) / 2); r.place(x + lw, (first - r.height) / 2); d.place((w - d.width) / 2, first + gap)
            }
            else -> layout(w, l.height + r.height + d.height + gap * 2) {
                l.place((w - l.width) / 2, 0); r.place((w - r.width) / 2, l.height + gap); d.place((w - d.width) / 2, l.height + r.height + gap * 2)
            }
        }
    }
}

/** The filter chips' dark glass, its fine edge and their white words: readable on bright and dark pictures alike. */
private val chipGlass = Color.Black.copy(alpha = 0.34f)
private val chipEdge = Color.White.copy(alpha = 0.14f)
private val chipInk = Color.White.copy(alpha = 0.94f)

@Composable
private fun Chip(label: String, on: Boolean, quiet: Boolean = false, arrow: Boolean = true, enabled: Boolean = true, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsHighlightedAsState()
    // the colour eases between lit and not instead of snapping
    val bg by androidx.compose.animation.animateColorAsState(
        when { focused -> Jb.focus; on -> Jb.accent; quiet -> Color.Transparent; else -> chipGlass }, tween(260), label = "chip")
    val ink by androidx.compose.animation.animateColorAsState(if (focused || on) Jb.onAccent else chipInk, tween(260), label = "chipInk")
    val fade by androidx.compose.animation.core.animateFloatAsState(if (enabled) 1f else 0.35f, tween(260), label = "chipFade")
    Text(
        if (quiet || on || !arrow) label else "$label ▾", fontSize = 14.sp,
        color = ink,
        fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
        modifier = Modifier.alpha(fade).clip(RoundedCornerShape(50))
            .background(bg).then(if (!on && !focused && !quiet) Modifier.border(1.dp, chipEdge, RoundedCornerShape(50)) else Modifier)
            .hoverable(source).clickable(interactionSource = source, indication = null, enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

@Composable
private fun LayoutSwitch(current: Settings.Layout, onPick: (Settings.Layout) -> Unit) {
    Row(Modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.06f)).padding(3.dp)) {
        Settings.Layout.entries.forEach { l ->
            val icon = when (l) { Settings.Layout.Grid -> JbIcons.grid; Settings.Layout.Rows -> JbIcons.rows; Settings.Layout.List -> JbIcons.list }
            JbButton(null, { onPick(l) }, icon = icon, round = true, iconSize = 18.dp, description = l.name,
                tint = if (l == current) Jb.accent else Jb.textFaint, modifier = Modifier.size(40.dp))
        }
    }
}

/** Compact list row: small poster, title, year · runtime · rating, a line of the story. */
@Composable
private fun ListRow(api: Jellyfin, item: Item, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsHighlightedAsState()
    val density = LocalDensity.current
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
            .background(if (focused) Jb.focus.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.03f))
            .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(56.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(6.dp)).background(Jb.surface)) {
            item.imageTags["Primary"]?.let { tag ->
                AsyncImage(api.image(item.id, "Primary", with(density) { 80.dp.roundToPx() }, tag), null,
                    Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(item.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(item.subtitle, color = Jb.textFaint, fontSize = 13.sp, maxLines = 1)
            item.overview?.let { Text(it, color = Jb.textDim, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 18.sp) }
        }
    }
}

/** 2:3 poster with title below. */
@Composable
fun PosterTile(api: Jellyfin, item: Item, width: Dp, showTitles: Boolean = LocalShowTitles.current, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    // the title brightens with the remote on it or the mouse over it, set by the poster's drawing node
    val lit = remember { androidx.compose.runtime.mutableStateOf(false) }
    val density = LocalDensity.current
    GetReady(api, item, source)
    Column(Modifier.hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick)) {
        val reveal = remember { HoverReveal() }
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f)
            .posterHover(source, RoundedCornerShape(12.dp), lit = lit, reveal = reveal).background(Color.White.copy(alpha = 0.05f))) {
            // the name in the poster's place only when there's no poster (built for every one, it slowed each screenful)
            val picture = gridPoster(api, item, with(density) { width.roundToPx() })
            if (picture != null) RowImage(picture, Modifier.fillMaxSize())
            else Text(item.name, color = Jb.textFaint, fontSize = 13.sp, maxLines = 3, modifier = Modifier.align(Alignment.Center).padding(8.dp))
            HoverInfo(reveal, item.name, item.year, item.communityRating, small = width < 120.dp)
        }
        if (showTitles) androidx.compose.foundation.text.BasicText(item.name, Modifier.padding(top = 7.dp),
            androidx.compose.material3.LocalTextStyle.current.merge(fontSize = 13.sp), maxLines = 1,
            overflow = TextOverflow.Ellipsis, color = { if (lit.value) Jb.text else Jb.textDim })
    }
}
