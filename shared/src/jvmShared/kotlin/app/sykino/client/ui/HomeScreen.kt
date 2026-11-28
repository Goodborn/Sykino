// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import app.sykino.client.data.Settings

import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import app.sykino.client.ui.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import dev.chrisbanes.haze.hazeSource
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.data.HomeRow
import app.sykino.client.data.Item
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.hideFromNextUp
import app.sykino.client.data.hideUpNext
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.compose.LocalPlatformContext
import app.sykino.client.LocalPlatform
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

/** Builds the next screenful of rows and posters while idle, so a remote press never waits on them. */
@OptIn(ExperimentalFoundationApi::class)
fun aheadState() = LazyListState(androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow(1f, 0.5f))

/** Home state survives trips to the player, so the page comes back where it was. */
/** When each server and profile's tabs were last fetched ahead (see HomeScreen). */
private val warmed = java.util.concurrent.ConcurrentHashMap<String, Long>()

class HomeState {
    var rows by mutableStateOf<List<HomeRow>?>(null)
    /** A film card is open over Home: the banner holds still meanwhile. */
    var held = false
    /** The banner's real height in px once drawn (how far the page has scrolled is counted from it). */
    var heroPx by androidx.compose.runtime.mutableIntStateOf(0)
    // the first row's real height once drawn (a phone's Home leaves room for all of it under the banner)
    var firstRowPx by androidx.compose.runtime.mutableIntStateOf(0)
    var featured by mutableStateOf<Item?>(null)
    /** the films the banner turns through, and where it is in them (the dots under it) */
    var bannerPool by mutableStateOf<List<Item>>(emptyList())
    var bannerAt by androidx.compose.runtime.mutableIntStateOf(0)
    var bannerJumped = 0L
    /** the backdrop's width in px and whether it's an upright poster, for fetching the next film's picture ahead */
    var backdropPx = 1280
    var backdropTall = false
    /** the [app.sykino.client.data.LibraryChanged] version the rows were loaded after */
    var libraryVersion = app.sykino.client.data.LibraryChanged.version
    /** when Top new releases was last asked of Seerr */
    var topNewAt = 0L
    // the remote is on the banner's buttons: it stays on this film
    var heroFocused by mutableStateOf(false)
    // when the remote was last pressed on Home
    var lastPress = 0L
    val listState = aheadState()
    val rowStates = mutableStateMapOf<String, LazyListState>()
    var lastFocus: Pair<String, Int>? = null
    var genres: List<HomeRow>? = null
    /** the rows as the server gave them, before [arrange] put them in the picked order */
    var loaded: List<HomeRow>? = null
    /** bumped by pull-to-refresh: pictures that failed (offline, say) are asked for again */
    var refreshes by androidx.compose.runtime.mutableIntStateOf(0)
    /** the server couldn't be asked for the rows last time (it's tried again by itself) */
    var unreachable by mutableStateOf(false)
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
fun HomeScreen(
    api: Jellyfin,
    state: HomeState,
    updates: UpdateState,
    onPlay: (Item) -> Unit,
    onOpen: (Item) -> Unit,
    /** the banner's ⓘ: the film's page as a popup */
    onInfo: (Item) -> Unit,
    onGenre: (String) -> Unit,
    onSection: (Section) -> Unit,
    onSettings: () -> Unit,
    onSignOut: () -> Unit,
) {
    val isTv = LocalIsTv.current
    val scope = rememberCoroutineScope()
    // what is being taken off Home: the row (Continue watching or Next up) and the tile
    var removing by remember { mutableStateOf<Pair<String, Item>?>(null) }
    // "Because you watched …": a film held for Like / Not interested
    var rating by remember { mutableStateOf<Item?>(null) }
    val settings = LocalSettings.current
    fun order() = settings?.homeOrder ?: Settings.HomeRowKind.entries
    /**
     * Like (pressed again: neither) or Not interested from a "Because you…" poster, for this profile, each showing at
     * once: a like brings a "Because you liked [it]" row of films like it, first of those rows (taking the place of the
     * last one); Not interested takes the film out and one more like the row's film slides in, so the row stays full.
     * Put back if the server didn't take it.
     */
    fun rate(item: Item, like: Boolean) {
        val now: Boolean? = if (like && item.liked == true) null else like
        val beforeLoaded = state.loaded
        fun show(rows: List<HomeRow>) { state.loaded = rows; state.rows = arrange(rows, state.genres, order()) }
        fun becauseIds(rows: List<HomeRow>) = rows.filter { it.key.startsWith("because-") }.flatMap { it.items }.map { it.id }.toSet()
        val start = beforeLoaded ?: return
        // at once: the thumb lit, or the film gone
        show(start.map { r ->
            if (!r.key.startsWith("because-")) r
            else if (now == false) r.copy(items = r.items.filter { it.id != item.id })
            else r.copy(items = r.items.map { if (it.id == item.id) it.copy(liked = now) else it })
        })
        scope.launch {
            if (!api.setLiked(item, now)) { beforeLoaded.let(::show); return@launch }
            val rows = state.loaded ?: return@launch
            when (now) {
                true -> {
                    api.session.rememberLiked(item.id)
                    val taken = becauseIds(rows).toMutableSet()
                    val row = api.becauseLiked(item.copy(liked = true), taken) ?: return@launch
                    // first of the "Because you…" rows, in place of the last "Because you liked"
                    val others = rows.filterNot { it.key.startsWith("because-liked-") || (it.key.startsWith("because-") && it.title.startsWith("Because you liked")) }
                    val at = others.indexOfFirst { it.key.startsWith("because-") }.let { if (it < 0) others.indexOfFirst { r -> r.key == "top-new" } + 1 else it }
                    show(others.toMutableList().apply { add(at.coerceIn(0, size), row) })
                }
                false -> {
                    // the row it was in: one more like that row's film (Jellyfin's rows are named by the film they start from)
                    val from = start.firstOrNull { r -> r.key.startsWith("because-") && r.items.any { it.id == item.id } } ?: return@launch
                    val baseline = from.key.removePrefix("because-").removePrefix("liked-")
                    val more = api.oneMoreLike(baseline, becauseIds(start) + item.id) ?: return@launch
                    show((state.loaded ?: return@launch).map { r -> if (r.key == from.key) r.copy(items = r.items + more) else r })
                }
                null -> if (api.session.lastLiked() == item.id) api.session.rememberLiked(null)
            }
        }
    }

    // Home under a film's page, the player or a film card: the banner holds still until it's back on top
    val onTop = androidx.compose.runtime.rememberUpdatedState(LocalPageOnTop.current)
    // the order changed in Settings: Home follows straight away, without asking the server again
    LaunchedEffect(settings?.homeOrder) { state.loaded?.let { state.rows = arrange(it, state.genres, order()) } }

    val requests = LocalRequests.current
    val canAsk = app.sykino.client.LocalFeatures.current.requests
    var asking by remember { mutableStateOf<app.sykino.client.data.Findable?>(null) }
    val openWanted = LocalOpenWanted.current
    // Top new releases: Seerr's Movies tab; the ones on the server open, the rest can be asked for
    // what they are now, not when Home first drew: at start-up Seerr's sign-in arrives a moment after Home
    val requestsNow by androidx.compose.runtime.rememberUpdatedState(requests)
    val canAskNow by androidx.compose.runtime.rememberUpdatedState(canAsk)
    // the last list Seerr gave, kept on the device: when Seerr can't be reached the row shows that one instead
    val topKept = LocalPlatform.current.let { p -> remember { p.prefs("home-top-kept") } }
    val topKey = "${api.session.serverId}|${api.session.userId}"
    suspend fun rowOf(list: List<app.sykino.client.data.Findable>): HomeRow {
        // only films that aren't on the server yet: one that's here is in the library's own rows, where it plays. The
        // server itself is asked (one short list), as Seerr's list is kept for a day and a film may have come since
        val here = api.newFilmTmdbIds()
        val missing = list.filter { it.wanted != app.sykino.client.data.Wanted.Here && here?.contains(it.tmdbId) != true }
        return HomeRow("top-new", "Top new releases", emptyList(), missing.map { app.sykino.client.data.TopEntry(it, null) })
    }
    /** The list Seerr gave last time, as a row; null when none was kept. */
    suspend fun keptRow(): HomeRow? = if (!canAskNow) null else keptTop(topKept.getString(topKey, null)).takeIf { it.isNotEmpty() }?.let { rowOf(it) }
    /** Seerr's list now, else (with [orKept]) the last one it gave; null when there's neither. */
    suspend fun topNewRow(orKept: Boolean = false): HomeRow? {
        // screenshots: JB_TEST_TOP (or the debug "top" extra) fills the row from the server's own films, shown as not here
        // yet, so the website's pictures need no Seerr (and show open films, not real new releases' posters)
        if ((System.getProperty("jb.test.top") ?: System.getenv("JB_TEST_TOP")) != null)
            return HomeRow("top-new", "Top new releases", emptyList(), api.library("Movie", 0, limit = 10).first.mapIndexed { i, it ->
                app.sykino.client.data.TopEntry(app.sykino.client.data.Findable(i + 1, false, it.name, it.year?.toString(), it.overview.orEmpty(),
                    api.poster(it, 400), null, app.sykino.client.data.Wanted.None, null), null)
            })
        val requests = requestsNow
        if (!canAskNow) return null
        if (requests == null) return if (orKept) keptRow() else null
        // asked of Seerr once a day: what came out in the last four months barely moves in a day, so a list from
        // today is shown as it is (and the films already on the server are still looked up afresh in rowOf)
        val keptAt = topKept.getString("$topKey|at", null)?.toLongOrNull() ?: 0L
        if (System.currentTimeMillis() - keptAt < TOP_NEW_EVERY_MS) keptRow()?.let { state.topNewAt = keptAt; return it }
        val fresh = runCatching { requests.seerr()?.topNew(java.util.Locale.getDefault().language).orEmpty() }.getOrDefault(emptyList())
        if (fresh.isEmpty()) return if (orKept) keptRow() else null
        state.topNewAt = System.currentTimeMillis()
        runCatching { topKept.putString(topKey, keepTop(fresh)); topKept.putString("$topKey|at", state.topNewAt.toString()) }
        return rowOf(fresh)
    }
    // while Home is open the row is asked for again once it's a day old (looked at every few minutes)
    LaunchedEffect(requests, canAsk) {
        while (true) {
            kotlinx.coroutines.delay(300_000)
            // (not while a film plays over Home either: it keeps the network and the device to itself)
            app.sykino.client.AppVisibility.awaitQuiet()
            if (state.loaded == null || System.currentTimeMillis() - state.topNewAt < TOP_NEW_EVERY_MS) continue
            val top = topNewRow() ?: continue
            // Home as it is now, not as it was before Seerr was asked (a film stopped meanwhile stays gone)
            val loaded = state.loaded ?: continue
            state.loaded = loaded.filterNot { it.key == "top-new" } + top
            state.rows = arrange(state.loaded!!, state.genres, order())
        }
    }
    // what Home showed last time, for each server and profile (see load)
    val kept = LocalPlatform.current.let { p -> remember { p.prefs("home-kept") } }
    val keptKey = "${api.session.serverId}|${api.session.userId}"
    /** False when the server couldn't be asked: what Home shows stays as it is (see the loop that calls it). */
    suspend fun load(): Boolean {
        // Top new releases is fetched while the start animation plays. Seerr's sign-in may still be on its
        // way when the app starts, so it is tried again for a few seconds instead of giving up at once
        val topJob = scope.async {
            kotlinx.coroutines.withTimeoutOrNull(12_000) {
                var top = topNewRow()
                while (top == null) { kotlinx.coroutines.delay(700); top = topNewRow() }
                top
            } ?: topNewRow(orKept = true)
        }
        val fresh = app.sykino.client.data.Answers(java.util.concurrent.ConcurrentHashMap(), reuse = false)
        val freshJob = scope.async { runCatching { kotlinx.coroutines.withContext(fresh) { api.homeRowsOrNull() } }.getOrNull() }
        // the app just started: Home as it was last time, at once, while the server is asked (its rows replace these)
        var lastTime: List<HomeRow>? = null
        if (state.loaded == null) app.sykino.client.data.Answers.of(kept.getString(keptKey, null))?.let { saved ->
            val old = runCatching { kotlinx.coroutines.withContext(saved) { api.homeRows() } }.getOrNull()
                ?.takeIf { r -> r.any { it.items.isNotEmpty() } } ?: return@let
            lastTime = old
            if (state.featured == null) state.featured = arrange(old, state.genres, order()).filter { it.key != "resume" }.flatMap { it.items }.randomOrNull()
            kotlinx.coroutines.withTimeoutOrNull(8000) { androidx.compose.runtime.snapshotFlow { Intro.playing }.first { !it } }
            if (!freshJob.isCompleted && state.loaded == null) { state.loaded = old; state.rows = arrange(old, state.genres, order()) }
        }
        var rows = freshJob.await() ?: run {
            // the server couldn't be asked (asleep, the Wi-Fi not up yet, away from home): Home as it was last time stays
            // (and stays kept for the next start), rather than an empty Home saying there are no films
            topJob.cancel()
            lastTime?.let { old -> if (state.loaded == null) { state.loaded = old; state.rows = arrange(old, state.genres, order()) } }
            state.unreachable = true
            return false
        }
        state.unreachable = false
        scope.launch(kotlinx.coroutines.Dispatchers.IO) { runCatching { kept.putString(keptKey, fresh.toJson()) } }
        // screenshots: JB_TEST_RESUME=<title> (or the debug "resume" extra) fills Continue watching with just that film
        (System.getProperty("jb.test.resume") ?: System.getenv("JB_TEST_RESUME"))?.let { t ->
            api.library("Movie", 0, term = t, limit = 1).first.firstOrNull()?.let { film ->
                val shown = film.copy(positionTicks = film.runTimeTicks / 3, played = false)
                rows = rows.map { if (it.key == "resume") it.copy(items = listOf(shown)) else it }
            }
        }
        val arranged = arrange(rows, state.genres, order())
        // the banner's film straight away, so its picture loads behind the start animation…
        if (state.featured == null) state.featured = arranged.filter { it.key != "resume" }.flatMap { it.items }.randomOrNull()
        // …but the rows, heavier to build, once the animation is over (it finishes before it fades out)
        kotlinx.coroutines.withTimeoutOrNull(8000) { androidx.compose.runtime.snapshotFlow { Intro.playing }.first { !it } }
        // Top new releases is waited for only a moment past the animation…
        kotlinx.coroutines.withTimeoutOrNull(1500) { topJob.await() }?.let { top -> rows = rows.filterNot { it.key == "top-new" } + top }
        // still on its way: the list Seerr gave last time meanwhile (looked up on the server, so it can be opened)
        if (!topJob.isCompleted)
            keptRow().let { kept -> if (kept != null && !topJob.isCompleted) rows = rows.filterNot { it.key == "top-new" } + kept }
        // still on its way and nothing from the library in its place: its space is kept, so the rows below stay put when it comes
        if (!topJob.isCompleted && rows.none { it.key == "top-new" } && canAskNow && requestsNow != null)
            rows = rows + HomeRow("top-new", "Top new releases", emptyList(), waiting = true)
        state.loaded = rows
        state.rows = arrange(rows, state.genres, order())
        // …later than that, it slots in when it comes (or its kept space goes, if Seerr never answered)
        if (!topJob.isCompleted) scope.launch {
            val top = topJob.await()
            val loaded = state.loaded ?: return@launch
            state.loaded = if (top != null) loaded.filterNot { it.key == "top-new" } + top else loaded.filterNot { it.waiting }
            state.rows = arrange(state.loaded!!, state.genres, order())
        }
        if (state.genres == null) {
            state.genres = api.genreRows()
            kotlinx.coroutines.withTimeoutOrNull(8000) { androidx.compose.runtime.snapshotFlow { Intro.playing }.first { !it } }
            state.rows = arrange(state.loaded ?: rows, state.genres, order())
        }
        return true
    }
    LaunchedEffect(api.session.serverUrl) {
        // until the server answers: again after a few seconds, then less often, looking for it on its other
        // addresses in between (found on another one, this starts afresh with that address)
        var wait = 3000L
        while (!load()) {
            delay(wait); wait = (wait * 2).coerceAtMost(30_000L)
            app.sykino.client.AppVisibility.awaitQuiet()
            runCatching { api.pickAddress() }
        }
    }
    // the owner's Sykino, once when it starts: profiles get their own sign-in for asking for films
    LaunchedEffect(requests) { if (api.session.isAdmin) requests?.let { r -> app.sykino.client.data.Requests.background.launch { r.giveSignIns(once = true) } } }
    // a film deleted on this device: the rows load again without it
    val libraryVersion = app.sykino.client.data.LibraryChanged.version
    LaunchedEffect(libraryVersion) {
        if (libraryVersion == state.libraryVersion) return@LaunchedEffect
        state.libraryVersion = libraryVersion
        runCatching { load() }
    }
    // a film was just stopped in the player (or watched on another device): Home stays built under the player, so
    // Continue watching and the rows' progress are asked for again here; Top new releases (Seerr's) stays as it is
    val watchVersion = app.sykino.client.data.WatchChanged.version
    val watchShown = remember { intArrayOf(watchVersion) }
    LaunchedEffect(watchVersion) {
        if (watchVersion == watchShown[0]) return@LaunchedEffect
        // not while another film plays (the next episode started): once the player has closed
        app.sykino.client.AppVisibility.awaitQuiet()
        state.loaded ?: return@LaunchedEffect
        val fresh = runCatching { api.homeRows() }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return@LaunchedEffect
        watchShown[0] = watchVersion
        // what's on Home now, which may have changed while the server was asked (Top new releases, a library change):
        // its rows stay, with how far in everything is from this answer, and Continue watching as the server has it now
        // (dropping the answer instead left a finished episode there)
        val now = state.loaded ?: return@LaunchedEffect
        val byKey = fresh.associateBy { it.key }
        val rows = now.mapNotNull { r ->
            when {
                r.key == "top-new" && (r.top.isNotEmpty() || r.waiting) -> r
                r.key in byKey -> byKey.getValue(r.key)
                r.key == "resume" -> null
                else -> r
            }
        } + fresh.filter { f -> now.none { it.key == f.key } }
        state.loaded = rows
        state.rows = arrange(rows, state.genres, order())
    }
    // films added or deleted anywhere (another device, Radarr, the disk): a quick look now and then, the rows load
    // again only when something changed (the live connection usually says so first; this is for when it didn't)
    // only while Sykino is in front (in the background it asks nothing), and once at once when it comes back
    val inFront = androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
    var lastStamp by remember { mutableStateOf<String?>(null) }
    val matchPrefs = app.sykino.client.LocalPlatform.current.let { p -> remember { p.prefs("autoMatch") } }
    LaunchedEffect(api.session.serverUrl, api.session.userId, inFront) {
        if (!inFront) return@LaunchedEffect
        while (true) {
            app.sykino.client.AppVisibility.awaitQuiet()
            val now = api.libraryStamp()
            if (now != null) {
                if (lastStamp != null && now != lastStamp) app.sykino.client.data.LibraryChanged.bump()
                // an admin's device matches films Jellyfin couldn't (messy file names, a scan stopped half-way): at the
                // start and after films came, in the background, once Jellyfin's own scan is over
                if (now != lastStamp && api.session.isAdmin) app.sykino.client.data.Requests.background.launch {
                    runCatching { app.sykino.client.data.AutoMatch.sweep(api, matchPrefs) }
                }
                lastStamp = now
            }
            kotlinx.coroutines.delay(45_000)
        }
    }
    // pull down at the top: find the server again (it may have moved while offline), then every
    // row fresh (Continue watching, films just added) and every picture asked for again
    val syncPlay = app.sykino.client.LocalSyncPlay.current
    val refresh: suspend () -> Unit = {
        runCatching { api.pickAddress() }
        runCatching { syncPlay?.refreshRooms() }
        // the server only notices films deleted or added on its disk when it looks (its "scan"): an admin's pull
        // asks it to look now, which is quick when nothing changed, and gives it a moment before the rows load
        if (api.session.isAdmin) {
            runCatching { api.lookAtFolders() }
            kotlinx.coroutines.delay(6000)
            // and Seerr is put straight (films gone or no longer coming), in the background: Radarr's look at the
            // disk can take a minute, and the rows shouldn't wait for it
            requests?.let { r -> app.sykino.client.data.Requests.background.launch { runCatching { r.clearDeleted() } } }
        }
        runCatching { state.genres = api.genreRows() }
        runCatching { load() }
        runCatching { api.refreshWallPosters() }
        state.refreshes++
    }

    LaunchedEffect(Unit) { api.refreshWallPosters() }
    // once Home is up: the tabs' first screenful (so each opens whole), then the film series (a film's first page
    // otherwise waits for that whole film list); again every few minutes while Home is open, as they go stale
    val pictureContext = LocalPlatformContext.current
    val posterPx = with(LocalDensity.current) { gridCell(androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width.toDp() < 600.dp).roundToPx() }
    LaunchedEffect(api.session.userId) {
        // the tabs' first posters go into the picture cache ([warmBrowse]), at the size their grid asks for
        val loader = coil3.SingletonImageLoader.get(pictureContext)
        val posters: (List<Item>) -> Unit = { list -> list.forEach { i -> gridPoster(api, i, posterPx)?.let { loader.enqueue(ImageRequest.Builder(pictureContext).data(it).build()) } } }
        kotlinx.coroutines.delay(4000)
        while (true) {
            // coming back to Home doesn't fetch them again sooner
            val owner = "${api.session.serverUrl}|${api.session.userId}"
            val since = System.currentTimeMillis() - (warmed[owner] ?: 0L)
            if (since < 4 * 60_000L) kotlinx.coroutines.delay(4 * 60_000L - since)
            // (not while a film plays over Home either: it keeps the network and the device to itself)
            app.sykino.client.AppVisibility.awaitQuiet()
            warmed[owner] = System.currentTimeMillis()
            for (s in listOf(Section.Movies, Section.Shows)) runCatching { warmBrowse(api, s, posters) }
            runCatching { api.warmFranchises() }
        }
    }

    // The banner cycles on its own, crossfading every 15 s (30 s with Beautify off), through a shuffled mix of the rows and
    // random picks from the whole library, so it isn't the same few films every time.
    // With Beautify off it changes too, just less often (every 30 s) and at once, without the crossfade.
    val perf = LocalPerformance.current
    val context = LocalPlatformContext.current
    // into the picture cache, at the size the banner asks for, so it shows at once when its turn comes
    suspend fun preloadBanner(item: Item) {
        val loader = coil3.SingletonImageLoader.get(context)
        val urls = listOfNotNull(api.background(item, state.backdropPx, state.backdropTall),
            // the banner shows a logo instead of the name, except over an upright poster
            if (state.backdropTall && api.poster(item, 1) != null) null else api.logo(item, 800))
        kotlinx.coroutines.coroutineScope { urls.forEach { u -> launch { loader.execute(ImageRequest.Builder(context).data(u).build()) } } }
    }
    LaunchedEffect(state.rows, perf) {
        if (state.rows == null) return@LaunchedEffect
        // screenshots: JB_TEST_BANNER=<title> (or the debug "banner" extra) pins that film in the banner
        (System.getProperty("jb.test.banner") ?: System.getenv("JB_TEST_BANNER"))?.let { t ->
            api.library("Movie,Series", 0, term = t, limit = 3).first.firstOrNull()?.let { state.featured = it }
            return@LaunchedEffect
        }
        val resume = resumeIds(state.rows)
        // films only
        val pool = (api.randomBackdrops(types = "Movie") + state.rows.orEmpty().filter { it.key != "resume" }.flatMap { it.items })
            .filter { it.type == "Movie" }
            .filterNot { it.inside(resume) }
            .distinctBy { it.seriesId ?: it.id }
            .filter { it.backdropTags.isNotEmpty() || it.parentBackdropTags.isNotEmpty() }
            .shuffled()
        if (pool.size < 2) return@LaunchedEffect
        val every = if (perf) 30_000L else 15_000L
        state.bannerPool = pool
        state.bannerAt = pool.indexOfFirst { it.id == state.featured?.id }.coerceAtLeast(0)
        while (true) {
            // nothing while Sykino is out of sight (a phone in a pocket, a PC minimised for hours), a film plays or a
            // page is over Home: it kept fetching the next film's picture every 15 s for no one
            app.sykino.client.AppVisibility.awaitShown(onTop)
            // the next film's picture and logo are fetched while this one is on show, so it fades straight
            // into the next instead of dipping dark while the new picture is still on its way
            val at = (state.bannerAt + 1) % pool.size
            val ready = launch { runCatching { preloadBanner(pool[at]) } }
            delay(every)
            kotlinx.coroutines.withTimeoutOrNull(8000) { ready.join() }
            // a dot was just pressed: let that film stay a while
            if (System.currentTimeMillis() - state.bannerJumped < 20_000) continue
            // not while the remote is on the banner or moving: the crossfade repaints the whole
            // backdrop every frame, which a TV can't do while also scrolling the rows
            if (state.heroFocused || System.currentTimeMillis() - state.lastPress < 8000 || !onTop.value || state.held) continue
            state.bannerAt = at
            state.featured = pool[at]
        }
    }

    val restore = remember { FocusRequester() }
    val heroPlay = remember { FocusRequester() }
    val page = remember { FocusRequester() }
    // the first watch party on the banner, where Down from the profile face goes
    val roomFocus = remember { FocusRequester() }
    // opened from the top bar with the remote: it stays up there, on Home
    var restored by remember { mutableStateOf(BarRemote.wants(Section.Home)) }

    BoxWithConstraints(Modifier.fillMaxSize().onPreviewKeyEvent { state.lastPress = System.currentTimeMillis(); false }) {
        val w = maxWidth
        val compact = w < 600.dp
        val gutter = pageGutter(w, compact)
        val tall = settings?.tallPosters == true
        val tileWidth = ((w - gutter * 2) / (if (compact) 2.25f else 5.2f)).coerceIn(140.dp, 340.dp)
        // Top new releases' posters: about six and a half across a wide screen, two and a half on a phone (the other rows keep theirs)
        val posterW = ((w - gutter * 2) / (if (compact) 2.45f else 6.5f)).coerceIn(110.dp, 260.dp)
        // TVs are 540dp tall: keep hero + first row on one screen there.
        val short = maxHeight < 600.dp
        // the first screen shows the banner, Continue watching and Next up
        val heroHeight = when { compact -> maxHeight * 0.56f; short -> maxHeight * 0.5f; else -> maxHeight * 0.54f }
        val density = LocalDensity.current
        // Home opens on the banner, nearly the whole screen: only the top of the first row (its name and the top of its
        // posters) peeks up at the foot; the rest shows once you scroll (or the remote goes down). The banner's words and
        // buttons stay where they are whatever the peek.
        val rowGap = if (compact) 12.dp else 20.dp
        // a phone shows the whole first row (its name, posters and words) under the banner, whatever the row or the
        // screen: its measured height (a guess from the tile size before it's drawn), never more than 45 % of the screen
        // (plus the phone's own bar at the foot, so the gesture line doesn't sit over the posters)
        val firstRowDp = with(density) { state.firstRowPx.toDp() }
        val navBar = androidx.compose.foundation.layout.WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        val peek = if (compact) ((if (state.firstRowPx > 0) firstRowDp else tileWidth * 0.75f + 70.dp) + navBar).coerceAtMost(maxHeight * 0.45f)
            else (maxHeight - rowGap) * 0.1f
        val lift = (maxHeight - heroHeight - rowGap * 2 - peek).coerceAtLeast(0.dp)
        // the old spacer's height plus the list gap it came with, now part of the banner so the title and buttons ride down with the row
        val liftSpace = if (lift > 0.dp) lift + rowGap else 0.dp
        // How far the page has scrolled, in px (items above the first visible one are estimated
        // from the hero's and the first visible row's heights).
        val scrolled by remember {
            derivedStateOf {
                val ls = state.listState
                val info = ls.layoutInfo
                val first = info.visibleItemsInfo.firstOrNull()
                if (ls.firstVisibleItemIndex == 0 || first == null) ls.firstVisibleItemScrollOffset.toFloat()
                else {
                    // the banner's real height once drawn (a guess before), so the picture doesn't jump as it leaves
                    val hero = state.heroPx.takeIf { it > 0 }?.toFloat() ?: with(density) { (heroHeight + liftSpace).toPx() }
                    val rowPx = (first.size + info.mainAxisItemSpacing).toFloat()
                    hero + info.mainAxisItemSpacing + (ls.firstVisibleItemIndex - 1) * rowPx + ls.firstVisibleItemScrollOffset
                }
            }
        }
        // The backdrop stays put and fades into its own blurred colours as the rows slide over it.

        // Backdrop of the featured film, the whole screen tall (the rows sit on it), dimming as they scroll over it.
        val featured = state.featured
        // its colours are what Search shows behind it too
        // the colours of the picture the banner really shows: an upright screen shows the poster (see below), whose
        // colours can differ from the wide backdrop's, and fading it into the backdrop's colours left a seam
        val ambientHash = if (w < heroHeight + 80.dp) featured?.posterHash ?: featured?.backdropHash else featured?.backdropHash
        LaunchedEffect(ambientHash) { ambientHash?.let { Ambient.last = it } }
        // what lies under the top bar, shared with it for its see-through blur (not on a TV, or a slow device: too costly)
        val haze = if (isTv || DrawSpeed.slow) null else dev.chrisbanes.haze.rememberHazeState()
        val hazed = if (haze != null) Modifier.hazeSource(haze) else Modifier
        // a slow device (DrawSpeed) crossfades the banner at once and, once the rows fully cover the picture, no longer
        // draws it under them (only its last tenth still showed through)
        val light = DrawSpeed.slow
        val screenH = maxHeight
        val coverPx = with(density) { maxHeight.toPx() }
        val covered by remember { derivedStateOf { scrolled >= coverPx } }
        Box(Modifier.fillMaxWidth().height(maxHeight).clipToBounds().then(hazed)) {
            val px = with(density) { w.roundToPx() }.coerceAtMost(1920)
            val tall = w < heroHeight + 80.dp
            state.backdropPx = px; state.backdropTall = tall
            // upright phones: the poster reaches the screen's top edge and fades in from it as softly as it fades out at
            // its foot, see-through under the top bar (the status icons plus the bar's own row, on any phone and text
            // size) and whole a little below it
            val barBottom = androidx.compose.foundation.layout.WindowInsets.safeDrawing
                .asPaddingValues().calculateTopPadding() + 50.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.3f)
            val below = 0.dp
            // where the bar starts: on a phone the picture fades in only above it (behind the status icons)
            val statusTop = androidx.compose.foundation.layout.WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding()
            val topFade = barBottom + 60.dp
            // the picture stays sharp past the Play button (the banner's measured foot) and only then fades, over a long
            // eased curve; across the full width at the poster's own shape, a touch taller (at most 10 %, a sliver off
            // each side) when that is what it takes to reach below Play
            val fadeLen = if (tall) 75.dp else 230.dp
            val heroFoot = if (state.heroPx > 0) with(density) { state.heroPx.toDp() } else heroHeight + liftSpace
            // a wide screen: clear all the way down to just under the first row's title (Top new releases); an upright
            // phone: to Play's middle, fully faded just above the first row's posters, so the strip under its title is soft
            // too (the fade used to start below the poster's own shape, well into the first row's posters)
            val sharpTo = if (tall) heroFoot - 30.dp else heroFoot + rowGap + (if (compact) 26.dp else 30.dp) - below
            // the fade begins at sharpTo and runs fadeLen; on a phone never shorter than the poster at its own shape
            val posterBox = if (tall) (sharpTo + fadeLen).coerceAtLeast(w * 1.5f) else (sharpTo + fadeLen).coerceAtLeast(w * 1.05f)
            // the colours of the banner's film behind the whole page, nothing of the picture itself: its few colours (the
            // server's BlurHash) stretched over the screen, at half strength on near-black, crossfading as the film changes
            Box(Modifier.fillMaxSize().paintOnce().background(Color(0xFF050505))) {
                Crossfade(ambientHash, animationSpec = if (light) snap() else motion(tween(1000)), label = "ambient") { hash ->
                    val img = remember(hash) { Ambient.image(hash) }
                    if (img != null) androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                        drawImage(img, dstSize = androidx.compose.ui.unit.IntSize(size.width.toInt(), size.height.toInt()),
                            alpha = 0.5f, filterQuality = androidx.compose.ui.graphics.FilterQuality.High)
                    }
                }
            }
            // the film's picture itself, a little taller than the screen, scrolling up with the page as one piece (as a
            // site's banner does): from 40 % of its height it fades out, gone by its foot, into the colours below it,
            // with a light darkening from the bottom and from the left for the words. Drawn once and only moved.
            Box(Modifier.fillMaxWidth().height(screenH * 1.05f).drawWithContent { if (!(light && covered)) drawContent() }
                .graphicsLayer { translationY = -scrolled }
                .paintOnce()) {
                Box(Modifier.fillMaxSize().padding(top = below)
                    .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
                    .drawWithContent {
                        drawContent()
                        drawRect(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.4f), 0.5f to Color.Transparent, startY = size.height, endY = 0f))
                        // the left side's shade behind the words: wide screens only, a phone shows its poster as it is
                        if (!tall) drawRect(Brush.horizontalGradient(0f to Color.Black.copy(alpha = 0.4f), 0.5f to Color.Transparent))
                        if (tall) {
                            // long, eased fades at both ends (no visible line where the picture meets the colours): in from
                            // the screen's top edge to the bar's foot, and out over the poster's lower half
                            // (the picture keeps its full shape; only the fade's place follows the page)
                            val end = ((sharpTo + fadeLen).coerceAtMost(posterBox).toPx() / size.height).coerceIn(0.2f, 1f)
                            val outFrom = (sharpTo.toPx() / size.height).coerceIn(0.1f, end - 0.01f)
                            // the fade in ends at the bar's foot: the picture is whole from just under the bar, the soft blend
                            // into the colours only above it
                            val inTo = (statusTop.coerceAtLeast(20.dp).toPx() / size.height).coerceIn(0.01f, outFrom * 0.8f)
                            val n = 12
                            fun ease(x: Float) = x * x * x * (x * (x * 6f - 15f) + 10f)
                            val stops = buildList {
                                for (i in 0..n) { val x = i / n.toFloat(); add(inTo * x to Color.Black.copy(alpha = ease(x))) }
                                for (i in 0..n) { val x = i / n.toFloat(); add(outFrom + (end - outFrom) * x to Color.Black.copy(alpha = ease(1f - x))) }
                            }.toTypedArray()
                            drawRect(Brush.verticalGradient(*stops), blendMode = androidx.compose.ui.graphics.BlendMode.DstIn)
                        } else {
                            // a wide screen: whole down to 40 %, then out over an eased curve in many small steps (a straight
                            // fade showed a line where it began, by the first row)
                            fun ease(x: Float) = x * x * x * (x * (x * 6f - 15f) + 10f)
                            val stops = (0..16).map { i -> val x = i / 16f; 0.4f + 0.58f * x to Color.Black.copy(alpha = ease(1f - x)) }
                            drawRect(Brush.verticalGradient(0f to Color.Black, *stops.toTypedArray()), blendMode = androidx.compose.ui.graphics.BlendMode.DstIn)
                        }
                    }) {
                    Crossfade(featured?.let { api.background(it, px, tall) }, animationSpec = if (light) snap() else motion(tween(1200)), label = "backdrop") { url ->
                        if (url != null) BackdropImage(url, poster = tall && featured?.let { api.poster(it, 1) } != null,
                            crossfadeMs = if (perf || light) 0 else 400, height = if (tall) posterBox else null)
                    }
                }
            }
        }

        val rows = state.rows
        val topKeep = with(density) { 110.dp.toPx() }
        // a TV keeps no more below a row than the first row has at the top, so landing on it doesn't push the page up
        val bottomKeep = with(density) { (if (isTv) TV_POSTER_FOOT else 36.dp).toPx() }
        val rooms = openRooms()
        // a TV keeps the focused row whole; with a mouse or finger the page never moves by itself (rows still slide sideways to a poster)
        CompositionLocalProvider(LocalBringIntoViewSpec provides remember(topKeep, bottomKeep, isTv) { if (isTv) KeepVisible(topKeep, bottomKeep) else StayPut }) {
        PullToRefresh(refresh, Modifier.fillMaxSize(), indicatorTop = barSpace(compact)) {
        // a refresh swaps the new rows in where they are; only pictures that failed are asked for again
        CompositionLocalProvider(LocalImageRound provides state.refreshes) {
        LazyColumn(
            flingBehavior = rememberGlide(),
            state = state.listState,
            modifier = Modifier.fillMaxSize().tvPage(page).then(hazed),
            contentPadding = PaddingValues(bottom = 60.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 20.dp),
        ) {
            item(key = "hero", contentType = "hero") {
                // watch parties sit on the banner itself, in its free corner, so the rows below never move for them
                Box(Modifier.onSizeChanged { state.heroPx = it.height }) {
                    Hero(api, featured, heroHeight, liftSpace, gutter, compact, short, onPoster = w < heroHeight + 80.dp, onPlay, onInfo, playFocus = heroPlay,
                        onButtonsFocused = {
                            state.heroFocused = it
                            // back on the banner: the whole backdrop shows again, as when Home opens
                            // (just after the focus scroll, which only nudges it into view)
                            if (it && state.listState.canScrollBackward) scope.launch { delay(60); state.listState.animateScrollToItem(0) }
                        })
                    // wider screens: dropped below the banner, level with the first row's title (row gap + half its line, past the dots' 44dp press area);
                    // phones have no room beside a long title like "Continue watching", so they stay in the banner's foot
                    BannerDots(state, gutter, Modifier.align(Alignment.BottomEnd).padding(end = gutter - 8.dp).offset(y = if (compact) 6.dp else 54.dp))
                    // wider screens: the party cards stand in the banner's free corner, clear of the profile face above
                    if (!compact) RoomCards(rooms, gutter, w, compact, room = heroHeight - PARTY_TOP_CLEAR - 8.dp,
                        modifier = Modifier.align(Alignment.BottomEnd).padding(bottom = 8.dp), focus = roomFocus)
                }
            }
            // a phone: under the banner, sliding in and out with the party, so the rows below move smoothly instead of jumping
            if (compact && rooms.isNotEmpty()) item(key = "parties", contentType = "parties") {
                RoomCards(rooms, gutter, w, compact, modifier = Modifier.animateItem(), focus = roomFocus)
            }
            if (rows != null) rows.forEach { row ->
                // every row is built alike, so one scrolled away is reused for the next instead of built anew
                item(key = row.key, contentType = "row") {
                    val rowState = state.rowStates.getOrPut(row.key) { aheadState() }
                    val isFirst = row.key == rows.first().key
                    Column(if (isFirst && compact) Modifier.onSizeChanged { state.firstRowPx = it.height } else Modifier) {
                        // on a TV the remote goes straight from row to row, so the genre name isn't a stop
                        val isGenre = row.key.startsWith("genre-") && !isTv
                        Text(if (isGenre) row.title + "  ›" else row.title, fontSize = if (compact) 17.sp else 20.sp, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(start = gutter, bottom = 2.dp)
                                .then(if (isGenre) Modifier.clickableQuiet { onGenre(row.title) } else Modifier))
                        EagerSideways {
                        // the extra top/bottom padding is part of the row, so there's more to grab when swiping
                        // always comes to rest on a poster's edge, lined up with the other rows
                        val snap = rowSnap(rowState)
                        CompositionLocalProvider(LocalBringIntoViewSpec provides (if (isTv) LocalBringIntoViewSpec.current else Reveal)) {
                        LazyRow(
                            flingBehavior = snap,
                            state = rowState,
                            // back to the same poster when the remote returns to this row
                            // the row is drawn once into a layer of its own, which then only moves as the page scrolls; only the row the remote is in
                            // is drawn again (its poster growing): every poster redrawn on every frame was most of a weak TV chip's frame
                            modifier = Modifier.paintOnce().mouseDrag(rowState, snap).tvRow(),
                            contentPadding = PaddingValues(start = gutter, end = gutter, top = 10.dp, bottom = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy((tileWidth * 0.045f).coerceAtLeast(10.dp)),
                        ) {
                            // (one that arrived while Home was open leaves the row too)
                            val tops = row.top.filter { AskedFor.latest(it.find).wanted != app.sykino.client.data.Wanted.Here }.take(TOP_SHOWN)
                            if (tops.isNotEmpty()) itemsIndexed(tops, key = { _, e -> "top-" + e.find.tmdbId }, contentType = { _, _ -> "top" }) { i, top ->
                                // what the film's own page learned since (asked for, on its way)
                                val e = top.copy(find = AskedFor.latest(top.find))
                                // its place in the list as a big outlined numeral, the upright poster standing over it
                                TopRankCard(api, e, i + 1, posterW * 1.5f,
                                    modifier = Modifier.rowEdges(i, tops.size),
                                    onClick = { e.item?.let(onOpen) ?: openWanted?.invoke(e.find) ?: run { asking = e.find } })
                            }
                            // the row on its way: plain tiles of the same size hold its place
                            if (row.waiting) items(6, contentType = { "waiting" }) {
                                if (row.key == "top-new") {
                                    val h = posterW * 1.5f
                                    Box(Modifier.padding(start = h * 0.45f, top = 8.dp, bottom = 8.dp).size(h * (2f / 3f), h).clip(RoundedCornerShape(10.dp)).background(Jb.surface))
                                } else WaitingTile(if (tall) tileWidth * 0.58f else tileWidth, tall)
                            }
                            itemsIndexed(row.items, key = { _, it -> it.id }, contentType = { _, _ -> "tile" }) { i, item ->
                                val target = state.lastFocus
                                    ?.takeIf { (key, idx) -> rows.any { r -> r.key == key && idx < r.items.size } }
                                    ?: ((rows.firstOrNull { it.items.isNotEmpty() } ?: rows.first()).key to 0)
                                val isRestore = target.first == row.key && target.second == i
                                Tile(
                                    api, item, if (tall) tileWidth * 0.58f else tileWidth,
                                    tall = tall,
                                    modifier = (if (isRestore) Modifier.focusRequester(restore) else Modifier).rowEdges(i, row.items.size),
                                    onFocus = { state.lastFocus = row.key to i },
                                    onClick = {
                                        state.lastFocus = row.key to i
                                        // every tile opens its page (Resume is one tap from there); an episode opens its show
                                        onOpen(if (item.isEpisode && item.seriesId != null) item.copy(id = item.seriesId, type = "Series") else item)
                                    },
                                    onRemove = if (row.key == "resume" || row.key == "nextup") ({ removing = row.key to item }) else null,
                                    onRate = if (row.key.startsWith("because-")) ({ like -> rate(item, like) }) else null,
                                    onHold = if (row.key.startsWith("because-")) ({ rating = item }) else null,
                                )
                            }
                        }
                        }
                        }
                    }
                }
            }
            // the end of Home: the logo and name, and a way back up
            if (!rows.isNullOrEmpty()) item(key = "end", contentType = "end") { PageEnd(state.listState.canScrollBackward) { scope.launch { state.listState.animateScrollToItem(0) } } }
        }
        }
        }

        }

        // With a remote, start on the first tile (or where we left off).
        // and again on coming back to Home from a film (Home stays built underneath): back to the poster it left from
        val topNow = LocalPageOnTop.current
        LaunchedEffect(rows, topNow) {
            if (!topNow) { restored = false; return@LaunchedEffect }
            if (rows != null && isTv && !restored) {
                val fresh = state.lastFocus == null
                delay(50)
                // first time in: the remote starts on the banner's Play (the rows are below the screen); back on Home, where it was
                restored = runCatching { (if (fresh) heroPlay else restore).requestFocus() }.isSuccess
                if (restored && fresh) { delay(50); runCatching { state.listState.scrollToItem(0) } }
            }
        }

        // Home pressed while on Home: back to the top (as the page's end does); the logo gives a fresh look (as pulling down does on a phone)
        // the bar stays clear over the page (no dark band behind it once it scrolls)
        NavBar(Section.Home, { 0f }, compact, gutter, { s -> if (s != Section.Home) onSection(s) }, onSettings, onSignOut, page,
            // only while the banner (and so the party) is there to land on
            faceDown = if (isTv && rooms.isNotEmpty() && state.listState.firstVisibleItemIndex == 0) roomFocus else null,
            // the remote goes up into the bar only from the banner, the page at its very top
            reachable = { state.heroFocused || (state.listState.firstVisibleItemIndex == 0 && state.listState.firstVisibleItemScrollOffset == 0) },
            haze = haze, onLogo = refresh, onTop = { scope.launch { runCatching { state.listState.animateScrollToItem(0) } } })

        // films still going in (after setup or a folder added): a small bar just under the top bar, right
        ScanPill(api, Modifier.align(Alignment.TopEnd).windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(top = barSpace(compact) - 18.dp, end = gutter)) { scope.launch { refresh() } }


        // a small card in the bottom-right corner, clear of the gesture bar
        Leaving(asking) { f ->
            if (requests != null) AskSheet(f, requests,
                onDone = { u -> state.rows = state.rows?.map { r -> if (r.top.isEmpty()) r else r.copy(top = r.top.map { if (it.find.tmdbId == u.tmdbId) it.copy(find = u) else it }) } },
                onDismiss = { asking = null })
        }
        UpdateBanner(api, updates, Modifier.align(Alignment.BottomEnd)
            .windowInsetsPadding(WindowInsets.safeDrawing).padding(end = 14.dp, bottom = 14.dp), compact = true)

        // "Because you watched …", held on a TV (or a long press): Like or Not interested
        Leaving(rating) { item ->
            ConfirmDialog("Not interested in “${item.title}”?", "Not interested", onConfirm = { rating = null; rate(item, false) }, onDismiss = { rating = null },
                detail = "It leaves these suggestions for good, and another takes its place. Or like it: Home then shows films like this one.",
                image = api.wideImage(item, 800),
                extra = { JbButton(if (item.liked == true) "Liked" else "I like it", { rating = null; if (item.liked != true) rate(item, true) },
                    icon = if (item.liked == true) JbIcons.thumbUpFilled else JbIcons.thumbUp) })
        }

        Leaving(removing) { (key, item) ->
            val nextUp = key == "nextup"
            ConfirmDialog(
                if (nextUp) "Remove from Next up?" else "Remove from Continue watching?", "Remove",
                detail = if (nextUp) "“${item.title}” leaves Next up. It comes back once you watch more of it."
                    else if (item.upNext) "“${item.seriesName ?: item.title}” comes back here when a new episode is in."
                    else if (item.isEpisode && item.seriesId != null) "“${item.title}” will start from the beginning next time. The show comes back here when you watch it again or a new episode is in."
                    else "“${item.title}” will start from the beginning next time.",
                image = api.wideImage(item, 800),
                onConfirm = {
                    removing = null
                    scope.launch {
                        // a half-watched episode: its show is taken off too, or its next episode would take its place
                        val done = if (nextUp) api.hideFromNextUp(item) else if (item.upNext) api.hideUpNext(item)
                            else api.removeFromResume(item) && (!item.isEpisode || item.seriesId == null || api.hideUpNext(item))
                        if (done) {
                            // Top new releases holds Seerr's films, not library items: it stays though its item list is empty
                            fun without(rows: List<HomeRow>?) = rows?.map { r ->
                                if (r.key == key) r.copy(items = r.items.filter { it.id != item.id }) else r
                            }?.filter { it.items.isNotEmpty() || it.top.isNotEmpty() || it.waiting }
                            state.loaded = without(state.loaded)
                            state.rows = without(state.rows)
                        }
                    }
                },
                onDismiss = { removing = null },
            )
        }

        if (rows == null) Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Spinner()
            // nothing to show from last time either: say why it's taking long (it keeps trying)
            if (state.unreachable) Text("Can't reach the server right now.", color = Jb.textDim, modifier = Modifier.padding(horizontal = 24.dp))
        }
        else if (rows.isEmpty()) Text(
            "Nothing here yet. Add films or shows to your Jellyfin libraries.",
            color = Jb.textDim, modifier = Modifier.align(Alignment.Center).padding(24.dp),
        )
    }
}

@Composable
private fun Hero(api: Jellyfin, item: Item?, height: Dp, drop: Dp, gutter: Dp, compact: Boolean, short: Boolean, onPoster: Boolean, onPlay: (Item) -> Unit, onInfo: (Item) -> Unit,
                 playFocus: androidx.compose.ui.focus.FocusRequester, onButtonsFocused: (Boolean) -> Unit = {}) {
    val perf = LocalPerformance.current
    val bottom = 18.dp
    Box(Modifier.fillMaxWidth().heightIn(min = height + drop).padding(top = (if (short) 72.dp else 84.dp) + barExtra(compact))) {
        // a TV draws the title, words and buttons smaller (as on a film's page), so they sit lower and more of the backdrop shows
        val scale = if (LocalIsTv.current && short) TV_DETAIL_SCALE else 1f
        Box(Modifier.align(Alignment.BottomStart)) { Scaled(scale) {
        Column(Modifier.padding(start = gutter / scale, end = gutter / scale, bottom = bottom)
            .widthIn(max = 620.dp).fillMaxWidth(if (compact) 1f else 0.55f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        AnimatedContent(
            item,
            transitionSpec = { val now = perf || DrawSpeed.slow; fadeIn(if (now) snap() else tween(320, delayMillis = 100)) togetherWith fadeOut(if (now) snap() else tween(140)) },
            contentKey = { it?.id },
            label = "hero",
        ) { it ->
            if (it == null) return@AnimatedContent
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val logo = if (onPoster && api.poster(it, 1) != null) null else api.logo(it, 800)
                var logoOk by remember(logo) { mutableStateOf(false) }
                Box(contentAlignment = Alignment.BottomStart) {
                    if (!logoOk) Text(it.title, fontSize = if (compact) 30.sp else 40.sp, fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.6).sp, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = if (compact) 34.sp else 44.sp,
                        // a soft shadow: lost on a dark picture, it keeps the white name readable on a light one
                        style = androidx.compose.ui.text.TextStyle(shadow = androidx.compose.ui.graphics.Shadow(Color.Black.copy(alpha = 0.8f),
                            androidx.compose.ui.geometry.Offset(0f, 2f), 24f)))
                    if (logo != null) AsyncImage(
                        logo, it.title,
                        Modifier.heightIn(max = if (compact || short) 70.dp else 110.dp).widthIn(max = if (compact) 260.dp else 420.dp),
                        contentScale = ContentScale.Fit, alignment = Alignment.BottomStart,
                        onSuccess = { logoOk = true },
                    )
                }
                // an episode's "S1:E2 · its name"; a film's or show's year, age rating and length are left to its page
                if (it.isEpisode && it.subtitle.isNotEmpty()) Text(it.subtitle, color = Jb.textDim, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                if (!compact && !it.overview.isNullOrEmpty()) Text(it.overview, color = Jb.textDim, fontSize = 15.sp,
                    maxLines = if (short) 2 else 3, overflow = TextOverflow.Ellipsis, lineHeight = 21.sp)
            }
        }
        // outside the fade, so the buttons (and the remote on them) stay put when the film changes
        val play = playFocus
        if (item != null) Row(horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(top = 6.dp).enterFirst(play).onFocusChanged { onButtonsFocused(it.hasFocus) }) {
            // Play (or Resume); ⓘ shows the film as a glass card over Home
            val film = if (item.isEpisode && item.seriesId != null) item.copy(id = item.seriesId, type = "Series") else item
            JbButton(if (item.progress > 0.01f) "Resume" else "Play", { onPlay(item) }, icon = JbIcons.play, primary = true,
                modifier = Modifier.focusRequester(play))
            HeroInfoButton(onInfo = { onInfo(film) })
        }
        }
        } }
    }
}

/** The banner's round glass ⓘ beside Play: the film as a glass card over Home. */
@Composable
private fun HeroInfoButton(onInfo: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Box(Modifier.height(48.dp).clip(shape).background(Color.Black.copy(alpha = 0.38f)).border(1.dp, Color.White.copy(alpha = 0.16f), shape)) {
        CapsuleHalf(JbIcons.info, "More info", onInfo)
    }
}

@Composable
private fun CapsuleHalf(icon: androidx.compose.ui.graphics.vector.ImageVector, description: String, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val lit = source.collectIsHighlightedAsState().value || source.collectIsHoveredAsState().value
    Box(Modifier.size(48.dp, 48.dp).background(if (lit) Color.White.copy(alpha = 0.16f) else Color.Transparent)
        .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick)
        .semantics { contentDescription = description }, contentAlignment = Alignment.Center) {
        Image(icon, null, Modifier.size(22.dp), colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(if (lit) Color.White else Jb.text))
    }
}

/** Slides just far enough to show what was pressed (what a row does for a poster at its edge). */
@OptIn(ExperimentalFoundationApi::class)
internal val Reveal = object : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val end = offset + size
        return when {
            offset >= 0f && end <= containerSize -> 0f
            offset < 0f && end > containerSize -> 0f
            offset < 0f || size > containerSize -> offset
            else -> end - containerSize
        }
    }
}

/** On a TV, how far above the screen's foot the first row's posters end when Home is at the top. */
private val TV_POSTER_FOOT = 8.dp

/** The page doesn't scroll to what was pressed. */
@OptIn(ExperimentalFoundationApi::class)
internal val StayPut = object : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) = 0f
}

/** Scrolls just enough to show a focused row whole (the TV default centres it and hides the banner). */
@OptIn(ExperimentalFoundationApi::class)
internal class KeepVisible(private val top: Float, private val bottom: Float) : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val start = offset - top
        val end = offset + size + bottom
        return when {
            start >= 0 && end <= containerSize -> 0f
            start < 0 || end - start > containerSize -> start
            else -> end - containerSize
        }
    }
}

/** A wide 3:2 picture tile with title, subtitle and watch progress. */
@Composable
fun Tile(api: Jellyfin, item: Item, width: Dp, modifier: Modifier = Modifier, tall: Boolean = false, onFocus: () -> Unit, onClick: () -> Unit,
         onRemove: (() -> Unit)? = null,
         /** "Because you watched …": Like (true) or Not interested (false), from small buttons on the picture (phone: always; PC: under the mouse). */
         onRate: ((Boolean) -> Unit)? = null,
         /** Held (a long press, or OK held on a remote) when there's nothing to remove: the same two, asked in a dialog. */
         onHold: (() -> Unit)? = null) {
    val isTv = LocalIsTv.current
    val source = remember { MutableInteractionSource() }
    // its name brightens with the remote on it, set by the picture's drawing node (no watcher of its own)
    val lit = remember { androidx.compose.runtime.mutableStateOf(false) }
    val density = LocalDensity.current
    GetReady(api, item, source)
    Column(
        modifier
            .width(width)
            .onFocusChanged { if (it.isFocused) onFocus() }
            // long-press (hold OK on a remote) = remove from Continue watching
            .hoverable(source).combinedClickable(interactionSource = source, indication = null, onClick = onClick,
                onLongClick = (onRemove ?: onHold)?.let { { HeldOk.use(); it() } }),
    ) {
        val reveal = remember { HoverReveal() }
        Box(Modifier.fillMaxWidth().aspectRatio(if (tall) 2f / 3f else 3f / 2f)
            .posterHover(source, RoundedCornerShape(12.dp), lit = lit, reveal = reveal).background(Color.White.copy(alpha = 0.05f))) {
            val px = with(density) { (width * 1.1f).roundToPx() }
            // the name in the picture's place only when there's no picture (built for every tile, it slowed each row)
            val picture = if (tall) api.poster(item, px) ?: api.wideImage(item, px) else api.wideImage(item, px)
            if (picture != null) RowImage(picture, Modifier.fillMaxSize())
            else Text(item.title, color = Jb.textFaint, fontSize = 14.sp, maxLines = 2,
                modifier = Modifier.align(Alignment.Center).padding(12.dp))
            // an episode says which one, over the bottom of its picture
            if (item.isEpisode) Column(
                Modifier.align(Alignment.BottomStart).fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.82f))))
                    .padding(start = 10.dp, end = 10.dp, top = 22.dp, bottom = if (item.progress > 0.01f) 20.dp else 9.dp),
            ) {
                val se = listOfNotNull(item.parentIndexNumber?.let { "S$it" }, item.indexNumber?.let { "E$it" }).joinToString(" · ")
                if (se.isNotEmpty()) Text(se, color = Jb.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp, maxLines = 1)
                Text(item.name, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            // an ongoing show's episode that came since they last watched it
            if (item.newEpisode) Text("NEW EPISODE", color = Color.Black, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp,
                modifier = Modifier.align(Alignment.TopStart).padding(8.dp).clip(RoundedCornerShape(6.dp)).background(Jb.accent)
                    .padding(horizontal = 7.dp, vertical = 3.dp))
            if (item.progress > 0.01f) Box(
                Modifier.align(Alignment.BottomCenter).padding(10.dp).fillMaxWidth().height(4.dp)
                    .clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = 0.28f)),
            ) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(item.progress).background(Jb.accent))
            }
            // under the mouse or the remote: dimmed, with a play circle, its name, year and rating
            HoverInfo(reveal, item.title, if (item.isEpisode) null else item.year, if (item.isEpisode) null else item.communityRating, small = !tall,
                line = if (item.isEpisode) listOfNotNull(item.parentIndexNumber?.let { "S$it" }, item.indexNumber?.let { "E$it" }).joinToString(" · ").ifEmpty { null } else null)
            // Like / Not interested, small in the corner: always on a phone, under the mouse on a PC (a TV: hold OK)
            if (onRate != null && !isTv) {
                val pc = LocalPlatform.current.isPc
                val hovered by source.collectIsHoveredAsState()
                if (!pc || hovered) Row(Modifier.align(Alignment.TopEnd).padding(6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(true, false).forEach { like ->
                        val on = like && item.liked == true
                        Box(Modifier.size(if (pc) 30.dp else 28.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)).clickable { onRate(like) },
                            contentAlignment = Alignment.Center) {
                            androidx.compose.foundation.Image(if (like) (if (on) JbIcons.thumbUpFilled else JbIcons.thumbUp) else JbIcons.thumbDown,
                                if (like) (if (on) "Liked" else "Like") else "Not interested", Modifier.size(16.dp),
                                colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(if (on) Jb.accent else Color.White))
                        }
                    }
                }
            }
            // the web theme's ×; on a TV: hold OK
            if (onRemove != null && !isTv) Box(
                Modifier.align(Alignment.TopEnd).padding(6.dp).size(30.dp).clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.55f)).clickable(onClick = onRemove),
                contentAlignment = Alignment.Center,
            ) { Text("×", fontSize = 20.sp, color = Jb.text, modifier = Modifier.padding(bottom = 2.dp)) }
        }
        if (LocalShowTitles.current) androidx.compose.foundation.text.BasicText(item.title, Modifier.padding(top = 10.dp),
            androidx.compose.material3.LocalTextStyle.current.merge(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
            maxLines = 1, overflow = TextOverflow.Ellipsis, color = { if (lit.value) Jb.text else Jb.textDim })
    }
}

/** An empty tile as tall as a [Tile] (its name line included), holding a row's place while it loads. */
@Composable
private fun WaitingTile(width: Dp, tall: Boolean) {
    Column(Modifier.width(width)) {
        Box(Modifier.fillMaxWidth().aspectRatio(if (tall) 2f / 3f else 3f / 2f).clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.05f)))
        // an invisible name line, so the row is exactly as tall as it will be
        if (LocalShowTitles.current) Text(" ", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.padding(top = 10.dp))
    }
}

/** One dot per film the banner turns through (eight at a time): the lit one is on show, a click goes back to that film. */
@Composable
private fun BannerDots(state: HomeState, gutter: Dp, modifier: Modifier) {
    val pool = state.bannerPool
    if (pool.size < 2) return
    val from = state.bannerAt / 8 * 8
    val isTv = LocalIsTv.current
    // small dots with the open one drawn out long, like a thin pill; each has a wide, tall place to press
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        for (i in from until minOf(pool.size, from + 8)) {
            val on = i == state.bannerAt
            val width by androidx.compose.animation.core.animateDpAsState(if (on) 24.dp else 5.dp, if (DrawSpeed.slow) snap() else tween(350, easing = androidx.compose.animation.core.CubicBezierEasing(0.2f, 0.8f, 0.3f, 1f)), label = "dot")
            Box(
                Modifier.height(44.dp).then(if (isTv) Modifier else Modifier.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                    state.bannerJumped = System.currentTimeMillis(); state.bannerAt = i; state.featured = pool[i]
                }).padding(horizontal = 5.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.width(width).height(5.dp).clip(CircleShape).background(if (on) Color.White else Color.White.copy(alpha = 0.38f)))
            }
        }
    }
}

/** A film in Top new releases: opens when the server has it, otherwise a "Request" mark and the ask sheet. */
/** Which of Settings → Home rows a row is. */
internal fun HomeRow.kind(): Settings.HomeRowKind = when {
    key == "resume" -> Settings.HomeRowKind.Resume
    key == "top-new" -> Settings.HomeRowKind.TopNew
    // "Because you watched …" sits right under Top new releases, wherever that row is put
    key.startsWith("because-") -> Settings.HomeRowKind.TopNew
    key.startsWith("recent-") -> Settings.HomeRowKind.Recent
    key.startsWith("genre-") -> Settings.HomeRowKind.Genres
    else -> Settings.HomeRowKind.Shows
}

/**
 * The rows in the order picked under Settings → Home rows (usually Continue watching, Next up, Recently added,
 * the genre rows, then the shows' "New in" rows).
 */
internal fun arrange(rows: List<HomeRow>, genres: List<HomeRow>?, order: List<Settings.HomeRowKind>): List<HomeRow> {
    // screenshots: JB_TEST_NO_RESUME (or the debug "noresume" extra) hides Continue watching
    val hideResume = (System.getProperty("jb.test.noresume") ?: System.getenv("JB_TEST_NO_RESUME")) != null
    // screenshots: JB_TEST_HIDE="Name,Name" leaves those films out (a test server's colour-bar clips)
    val hideNames = (System.getProperty("jb.test.hide") ?: System.getenv("JB_TEST_HIDE"))?.split(',')?.map { it.trim() }?.toSet().orEmpty()
    val all = (rows.filterNot { hideResume && it.key == "resume" } + genres.orEmpty())
        .map { r -> if (hideNames.isEmpty()) r else r.copy(items = r.items.filterNot { it.name in hideNames }) }
    // what's in Continue watching shows only there on home (search and the library still list it)
    val hide = resumeIds(rows)
    return order.flatMap { k -> all.filter { it.kind() == k }.sortedBy { if (it.key.startsWith("because-")) 1 else 0 } }
        .map { r -> if (r.key == "resume" || r.key == "nextup") r else r.copy(items = r.items.filterNot { it.inside(hide) }) }
        .filter { it.items.isNotEmpty() || it.top.isNotEmpty() || it.waiting }
}

/** The films and series in Continue watching. */
private fun resumeIds(rows: List<HomeRow>?): Set<String> =
    rows?.firstOrNull { it.key == "resume" }?.items.orEmpty().flatMap { listOfNotNull(it.id, it.seriesId) }.toSet()

private fun Item.inside(ids: Set<String>) = id in ids || seriesId in ids


/** Below the top bar's profile face: where the party cards may start on a wider screen. */
private val PARTY_TOP_CLEAR = 76.dp
/** A party card's inner spacing, its corner, and its poster's corner (the card's less the spacing, so the two curves run alike). */
private val PARTY_PAD = 10.dp
private val PARTY_RADIUS = 18.dp
private val PARTY_POSTER_RADIUS = PARTY_RADIUS - PARTY_PAD
/** Room around the cards for a focused one's rise. */
private val PARTY_GROW = 6.dp

/** Open Watch together rooms (Jellyfin SyncPlay) you can join, checked every few seconds (the server doesn't
 *  tell anyone outside a room that one opened) and on a refresh. */
@Composable
private fun openRooms(): List<app.sykino.client.data.SyncPlay.Room> {
    val sp = app.sykino.client.LocalSyncPlay.current ?: return emptyList()
    val api = LocalApi.current ?: return emptyList()
    val onTop = androidx.compose.runtime.rememberUpdatedState(LocalPageOnTop.current)
    // not while a film's page or the player is over Home
    // every 3 s at first and whenever the list just changed, easing off to every 10 s while nothing does (a TV left on
    // Home all evening asked 1200 times an hour, and a phone's Wi-Fi never got to rest between two questions)
    LaunchedEffect(Unit) {
        var wait = 3000L
        while (true) {
            if (!app.sykino.client.AppVisibility.visible || app.sykino.client.AppVisibility.playing || !onTop.value) wait = 3000L
            app.sykino.client.AppVisibility.awaitQuiet()
            if (onTop.value) {
                val before = sp.rooms
                sp.refreshRooms()
                wait = if (sp.rooms != before) 3000L else (wait + 1500L).coerceAtMost(10_000L)
            }
            kotlinx.coroutines.delay(wait)
        }
    }
    val open = sp.rooms.filter { it.id != sp.room?.id }
    // only rooms on a film this profile can watch (Kids don't see rooms on older films)
    val allowed = remember { androidx.compose.runtime.mutableStateMapOf<String, Boolean>() }
    LaunchedEffect(open.mapNotNull { it.film }.toSet()) {
        for (t in open.mapNotNull { it.film }.distinct()) if (t !in allowed)
            allowed[t] = api.library("Movie,Series", 0, term = t, limit = 3).first.any { it.name == t }
    }
    return open.filter { r -> r.film == null || allowed[r.film] == true }
}

@Composable
internal fun RoomCards(open: List<app.sykino.client.data.SyncPlay.Room>, gutter: Dp, screen: Dp, compact: Boolean, room: Dp = Dp.Infinity, modifier: Modifier,
                      focus: FocusRequester? = null) {
    val sp = app.sykino.client.LocalSyncPlay.current
    val api = LocalApi.current ?: return
    val scope = rememberCoroutineScope()
    if (open.isEmpty()) return
    // A phone: full-width cards under the banner (over it they hid the film's title art). Wider screens: in the banner's
    // free corner on the right, kept short so the banner shows. Many parties scroll sideways.
    val card = if (compact) (screen - gutter * 2).let { if (open.size > 1) it * 0.88f else it } else minOf(400.dp, screen * 0.34f)
    // the poster sets the card's height, so on a short banner (a TV) it shrinks to keep the card inside [room]
    val poster = minOf(if (compact) 54.dp else 62.dp, ((room - PARTY_PAD * 2 - PARTY_GROW * 2) / 1.5f).coerceAtLeast(40.dp))
    // a wider screen's corner holds two side by side; more slide along (dragged with the mouse like the rows below)
    val rowState = androidx.compose.foundation.lazy.rememberLazyListState()
    androidx.compose.foundation.lazy.LazyRow(
        modifier.mouseDrag(rowState).tvRow().then(if (compact) Modifier.fillMaxWidth() else Modifier.widthIn(max = card * minOf(open.size, 2) + 12.dp + gutter * 2)),
        state = rowState,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(horizontal = gutter, vertical = PARTY_GROW),
    ) {
        itemsIndexed(open, key = { _, it -> it.id }, contentType = { _, _ -> "party" }) { i, r ->
            // Down from the profile face lands on the first party
            RoomCard(api, r, poster, Modifier.width(card).then(if (i == 0 && focus != null) Modifier.focusRequester(focus) else Modifier)) { scope.launch { sp?.join(r) } }
        }
    }
}

/** A room to join: the shared film's card, the film looked up by its title. */
@Composable
private fun RoomCard(api: Jellyfin, r: app.sykino.client.data.SyncPlay.Room, poster: Dp, modifier: Modifier, onJoin: () -> Unit) {
    var film by remember(r.film) { mutableStateOf<Item?>(null) }
    LaunchedEffect(r.film) { r.film?.let { t -> film = api.library("Movie,Series", 0, term = t, limit = 3).first.firstOrNull { it.name == t } } }
    PartyTicket(api, r, film, poster, modifier, onJoin)
}

/**
 * A party's card, alike on every screen: the film's poster, then WATCH PARTY with whether it's playing (Live) or paused,
 * the film's name and who opened the room (their face as on Who's watching), and a gold Join. Dark glass with one fine
 * edge keeps it readable over any banner; the mouse or remote on it lifts it and lights its edge.
 */
@Composable
private fun PartyTicket(api: Jellyfin, r: app.sykino.client.data.SyncPlay.Room, film: Item?, poster: Dp, modifier: Modifier, onJoin: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val lit by source.collectIsHighlightedAsState()
    val hint = rememberHint()
    val shape = RoundedCornerShape(PARTY_RADIUS)
    val inner = RoundedCornerShape(PARTY_POSTER_RADIUS)
    val playing = r.state == "Playing"
    val live = Color(0xFF3DDC84)
    val rise by androidx.compose.animation.core.animateFloatAsState(if (lit) 1.03f else 1f, tween(200), label = "rise")
    val edge by androidx.compose.animation.animateColorAsState(if (lit) Jb.focus.copy(alpha = 0.9f) else Color.White.copy(alpha = 0.09f), tween(200), label = "edge")
    Row(
        modifier.hint(hint).graphicsLayer { scaleX = rise; scaleY = rise }
            .clip(shape).background(Color(0xE60E0F16)).border(if (lit) 1.5.dp else 1.dp, edge, shape)
            .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onJoin)
            .padding(PARTY_PAD),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(poster).aspectRatio(2f / 3f).clip(inner).background(Jb.surface)) {
            val pic = film?.let { api.poster(it, 160) ?: api.backdrop(it, 240) }
            if (pic != null) AsyncImage(pic, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
            else Image(JbIcons.people, null, Modifier.size(20.dp).align(Alignment.Center),
                colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Jb.accent.copy(alpha = 0.5f)))
            // how far in, a thin line along the poster's foot
            r.progress?.let { p ->
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp).background(Color.Black.copy(alpha = 0.5f))) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(p).background(Jb.accent))
                }
            }
            Box(Modifier.matchParentSize().border(1.dp, Color.White.copy(alpha = 0.08f), inner))
        }
        Column(Modifier.weight(1f).padding(start = 12.dp, end = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("WATCH PARTY", fontSize = 10.sp, lineHeight = 12.sp, fontWeight = FontWeight.SemiBold, color = Jb.accent, letterSpacing = 1.1.sp, maxLines = 1)
                Box(Modifier.padding(start = 8.dp).size(6.dp).clip(CircleShape).background(if (playing) live else Jb.textFaint))
                Text(if (playing) "Live" else "Paused", fontSize = 11.sp, lineHeight = 12.sp, fontWeight = FontWeight.Medium,
                    color = if (playing) live else Jb.textFaint, maxLines = 1, modifier = Modifier.padding(start = 4.dp))
            }
            Text(film?.name ?: r.film ?: "Watch party", fontSize = 15.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, color = Jb.text,
                maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                FaceCircle(r.who, 18.dp)
                Text(r.who, fontSize = 12.sp, lineHeight = 14.sp, color = Jb.textDim, maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.padding(start = 6.dp))
            }
        }
        Box(Modifier.clip(RoundedCornerShape(50)).background(if (lit) Jb.focus else Jb.accent).padding(horizontal = 16.dp, vertical = 9.dp)) {
            Text("Join", fontSize = 13.sp, lineHeight = 15.sp, fontWeight = FontWeight.Bold, color = Jb.onAccent, maxLines = 1)
        }
        HintBubble(hint, "Join ${r.who}'s watch party in ${r.film ?: "a film"}")
    }
}

/** How often Top new releases is asked of Seerr: once a day. */
private const val TOP_NEW_EVERY_MS = 24 * 60 * 60_000L

/** Seerr's Top new releases list as kept on the device (see [keptTop]). */
private fun keepTop(list: List<app.sykino.client.data.Findable>): String = org.json.JSONArray(list.map { f ->
    org.json.JSONObject().put("id", f.tmdbId).put("title", f.title).put("year", f.year).put("overview", f.overview)
        .put("poster", f.poster).put("backdrop", f.backdrop).put("wanted", f.wanted.name).put("mediaId", f.mediaId)
        .put("date", f.date).put("original", f.original).put("genres", org.json.JSONArray(f.genreIds))
}).toString()

/** The list [keepTop] kept; empty when there's none (or it can't be read). */
private fun keptTop(json: String?): List<app.sykino.client.data.Findable> = runCatching {
    val a = org.json.JSONArray(json ?: return emptyList())
    (0 until a.length()).map { a.getJSONObject(it) }.map { o ->
        fun str(k: String) = if (o.isNull(k)) null else o.optString(k).ifBlank { null }
        app.sykino.client.data.Findable(o.getInt("id"), false, o.optString("title"), str("year"), o.optString("overview"),
            str("poster"), str("backdrop"), runCatching { app.sykino.client.data.Wanted.valueOf(o.optString("wanted")) }.getOrDefault(app.sykino.client.data.Wanted.None),
            if (o.isNull("mediaId")) null else o.optInt("mediaId"), str("date"), str("original"),
            o.optJSONArray("genres")?.let { g -> (0 until g.length()).map { g.optInt(it) } }.orEmpty())
    }
}.getOrDefault(emptyList())
