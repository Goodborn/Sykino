// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import kotlinx.coroutines.flow.collectLatest
import app.sykino.sys.nowMs
import app.sykino.sys.sysEnv
import app.sykino.client.data.muted
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.sp
import app.sykino.client.data.loadFeatures
import app.sykino.client.data.turnEveryFeatureOn
import app.sykino.client.data.answerRequest
import app.sykino.client.data.setKeepDownloading
import app.sykino.client.data.automationKeys
import app.sykino.client.data.switchQuickConnectOn
import app.sykino.client.data.dropAwakeKey
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.ui.unit.dp
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.animation.core.animateFloat
import androidx.compose.runtime.mutableStateListOf
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.key
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.focusGroup
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import app.sykino.client.data.Item
import app.sykino.client.data.Person
import app.sykino.client.data.Franchise
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.client.data.Settings
import app.sykino.client.data.Updater
import app.sykino.client.ui.HomeScreen
import app.sykino.client.ui.HomeState
import app.sykino.client.ui.Jb
import app.sykino.client.ui.SykinoTheme
import app.sykino.client.ui.LoginScreen
import app.sykino.client.ui.ServerScreen
import app.sykino.client.ui.ServerFinder
import app.sykino.client.ui.ManageServersScreen
import app.sykino.client.ui.BrowseScreen
import app.sykino.client.ui.DetailScreen
import app.sykino.client.ui.Section
import app.sykino.client.ui.SettingsScreen
import app.sykino.client.ui.UpdateState
import app.sykino.client.ui.Spinner
import app.sykino.client.ui.Splash
import app.sykino.client.ui.LocalPerformance
import app.sykino.client.ui.LocalShowTitles
import app.sykino.client.ui.PersonScreen
import app.sykino.client.ui.FranchisesScreen
import app.sykino.client.ui.FranchisePage
import app.sykino.client.ui.LocalSettings
import app.sykino.client.ui.LocalApi
import app.sykino.client.ui.LocalOpenAdmin
import app.sykino.client.ui.LocalOpenProfile
import app.sykino.client.ui.ProfileScreen
import kotlinx.coroutines.launch
import androidx.compose.animation.core.FastOutSlowInEasing

internal data class Page(val screen: Screen, val depth: Int)

internal sealed interface Screen {
    data object Loading : Screen
    data object Server : Screen
    data object Servers : Screen
    data object Login : Screen
    data object Home : Screen
    data class Browse(val section: Section, val genre: String? = null) : Screen
    data class Details(val item: Item) : Screen
    /** A film or show that isn't on the server yet: its page, to ask for it. */
    data class Wanted(val find: app.sykino.client.data.Findable) : Screen
    /** [photo]: their picture from TMDB, for someone from a film not on the server yet. */
    data class People(val person: Person, val photo: String? = null) : Screen
    data class FranchiseOpen(val franchise: Franchise) : Screen
    data object Profile : Screen
    data object About : Screen
    data object Settings : Screen
    data object Admin : Screen
    data object Playlists : Screen
    data object History : Screen
    data class PlaylistOpen(val playlist: app.sykino.client.data.Playlist) : Screen
    data object ServerHelp : Screen
    data object GetJellyfin : Screen
    /** Jellyfin set up from the app: put on this PC (no [server]), or a fresh one found on the network. */
    data class SetupWizard(val server: app.sykino.client.data.ServerInfo? = null) : Screen
    data class Player(val item: Item, val fromStart: Boolean = false, val sourceId: String? = null) : Screen
    /** The phone as the remote of a film playing on a TV. */
    data object Cast : Screen
}

/** Automated test run (debug builds only): adb shell am start ... --es server URL --es user NAME --es pass PW --ez play true */
/** [open]: "films", "shows", "profile", "profiles", "servers" or "details:<title>" (for screenshots). */
/** [room]: "start:<title>" opens a Watch together room with that film, "join" joins the first open one. */
data class TestRun(val server: String, val user: String, val pass: String, val play: Boolean, val open: String? = null, val replays: Int = 0,
                   val room: String? = null)

/** The app's moves, for timing tests that walk from page to page (set while the app is showing). */
internal object TestNav {
    var go: ((Screen) -> Unit)? = null
    var back: (() -> Unit)? = null
    var section: ((Section) -> Unit)? = null
}

/** The whole app: screens, navigation, updates. The phone/TV and PC apps both start here. */
@Composable
fun SykinoApp(api: Jellyfin, settings: Settings, test: TestRun?) {
    val platform = LocalPlatform.current
    val session = api.session
    val scope = rememberCoroutineScope()
    val home = remember { HomeState() }
    val updates = remember { UpdateState() }
    // Screens stack up (home -> details -> player); Back / closing returns to the one below.
    val stack = remember {
        mutableStateListOf<Screen>(
            when {
                test != null -> Screen.Loading
                session.signedIn -> Screen.Home
                session.serverUrl.isNotEmpty() -> Screen.Login
                else -> Screen.Server
            },
        )
    }
    val screen = stack.last()
    // the pages under the player wait with their lookups while a film plays (see AppVisibility.awaitQuiet)
    androidx.compose.runtime.SideEffect { AppVisibility.playing = screen is Screen.Player }
    DisposableEffect(Unit) { onDispose { AppVisibility.playing = false } }
    // each Browse / Franchises page in the stack keeps what it loaded and its scroll position, so
    // coming back from a film lands where you were; forgotten once the page leaves the stack
    val browseMemory = remember { mutableMapOf<Screen.Browse, app.sykino.client.ui.BrowseMemory>() }
    var franchisesMemory by remember { mutableStateOf<app.sykino.client.ui.FranchisesMemory?>(null) }
    browseMemory.keys.retainAll(stack.filterIsInstance<Screen.Browse>().toSet())
    if (stack.none { it is Screen.Browse && it.section == Section.Franchises }) franchisesMemory = null
    fun go(s: Screen) {
        // episodes have no page of their own: their show's page opens, its episodes as cards
        val ep = (s as? Screen.Details)?.item?.takeIf { it.isEpisode }
        if (ep?.seriesId != null) { scope.launch { runCatching { api.item(ep.seriesId) }.getOrNull()?.let { stack.add(Screen.Details(it)) } }; return }
        stack.add(s)
    }
    fun back() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
    fun reset(s: Screen) { stack.clear(); stack.add(s) }
    /** Signed out (or on to another profile): Home forgets what it showed for this one, then "Who's watching?". */
    fun signOut() {
        scope.launch {
            // their films off the TV's own home screen
            platform.continueWatching(api, emptyList())
            api.logout()
            api.resting = null
            home.rows = null; home.featured = null; home.genres = null; home.loaded = null; home.lastFocus = null
            reset(Screen.Login)
        }
    }
    // a short message over everything ("This film isn't available on this profile")
    var notice by remember { mutableStateOf<String?>(null) }
    /** "Log out" in the menu. Not while the server can't be reached: nobody could sign in again, not even to their downloads. */
    fun leave() {
        if (app.sykino.client.data.Offline.on) notice = "You can log out once your server can be reached again." else signOut()
    }
    fun section(s: Section) {
        while (stack.size > 1 && stack.last() !is Screen.Home) stack.removeAt(stack.lastIndex)
        if (s != Section.Home) go(Screen.Browse(s))
    }
    fun home() { while (stack.size > 1 && stack.last() !is Screen.Home) stack.removeAt(stack.lastIndex) }
    TestNav.go = ::go; TestNav.back = ::back; TestNav.section = ::section

    // downloaded shows keep their next episodes (when switched on in Downloads)
    fun keepDownloads() { platform.downloads?.let { d -> scope.launch { runCatching {
        app.sykino.client.data.DownloadKeeper.run(api, d, settings, platform.unmetered) } } } }
    // The server got a new address? Find it again by its id; then look for app updates.
    DisposableEffect(Unit) {
        platform.onForeground = { if (session.serverUrl.isNotEmpty()) scope.launch { app.sykino.client.data.Offline.lookNow(); runCatching { api.learnHomeAddress() }; api.pickAddress(); api.learnTailscale(); platform.downloads?.sync(api); keepDownloads() } }
        onDispose { platform.onForeground = null }
    }
    LaunchedEffect(Unit) {
        if (session.serverUrl.isNotEmpty() && test == null) { runCatching { api.learnHomeAddress() }; api.refindServer(platform::multicastLock) }
        if (session.serverUrl.isNotEmpty()) launch { api.learnTailscale(); runCatching { api.shareKids() } }
        if (session.signedIn) api.refreshAdmin()
        // watch progress from downloaded films, made while offline
        if (session.signedIn) { platform.downloads?.sync(api); keepDownloads() }
    }

    // Watch together (Jellyfin SyncPlay)
    val syncPlay = remember { app.sykino.client.data.SyncPlay(api, scope) }

    // Updates: one check when the app opens; the card on the home screen offers Install or Later.
    // Nothing installs or restarts by itself (Settings → Check for updates shows the same card).
    val updatePrefs = remember { platform.prefs("updates") }
    remember { settings.defaultViewModeOnce() }
    updates.remember = { u ->
        // the notes, shown once after the restart until "Got it"
        updatePrefs.putString("from", platform.versionCode.toString())
        updatePrefs.putString("notes", u.notes)
    }
    LaunchedEffect(Unit) {
        val from = updatePrefs.getString("from", null)?.toLongOrNull()
        if (from != null && from < platform.versionCode) updates.justUpdated = platform.versionName to updatePrefs.getString("notes", "").orEmpty()
        updatePrefs.putString("from", null)
        // after the start animation (asking for and reading the answer cost a long frame in the middle of it),
        // and after the server's found again
        androidx.compose.runtime.snapshotFlow { app.sykino.client.ui.Intro.covering }.first { !it }
        kotlinx.coroutines.delay(1500)
        // test runs stay quiet unless they're about updates (JB_TEST_UPDATES=1)
        if (!(platform.canUpdate && (test == null || sysEnv("JB_TEST_UPDATES") != null))) return@LaunchedEffect
        // asked again while the app stays open (a TV or PC is often left on for days): every so often, and when it comes
        // back on screen after a while away. Never while a film plays; a newer version than the one offered (or put
        // aside with Later) is offered again, the same one isn't
        var lastAt = 0L
        while (true) {
            if (session.serverUrl.isNotEmpty() && !updates.installed && updates.progress == null) {
                lastAt = nowMs()
                runCatching { Updater.check(api, platform.updateChannel, platform.versionCode, beta = platform.beta) }.getOrNull()?.let { u ->
                    if (u.versionCode != updates.available?.versionCode) { updates.available = u; updates.dismissed = false }
                }
            }
            val every = if (platform.beta) 30 * 60_000L else 3 * 60 * 60_000L
            // wait out the time, but look sooner when the app comes back on screen after being away a few minutes
            kotlinx.coroutines.withTimeoutOrNull(every) {
                androidx.compose.runtime.snapshotFlow { AppVisibility.visible }.first { !it }
                androidx.compose.runtime.snapshotFlow { AppVisibility.visible }.first { it }
                if (nowMs() - lastAt < 5 * 60_000L) kotlinx.coroutines.awaitCancellation()
            }
            AppVisibility.awaitQuiet()
        }
    }

    LaunchedEffect(test) {
        if (test == null) return@LaunchedEffect
        val info = api.probe(test.server)
        if (info != null) {
            session.setServer(info.address, info.name, info.id)
            val err = api.login(test.user, test.pass)
            if (err == null) {
                reset(Screen.Home)
                if (test.play) api.homeRows().firstOrNull()?.items?.firstOrNull()?.let { film ->
                    // replays: open the player again each time it closes
                    repeat(1 + test.replays) {
                        go(Screen.Player(film))
                        androidx.compose.runtime.snapshotFlow { stack.lastOrNull() }.first { it !is Screen.Player }
                        kotlinx.coroutines.delay(1500)
                    }
                }
                test.room?.let { r ->
                    if (r.startsWith("start:")) api.library("Movie", 0, term = r.removePrefix("start:"), limit = 1).first.firstOrNull()
                        ?.let { syncPlay.startRoom(sysEnv("JB_TEST_ROOM_NAME") ?: "${test.user}'s room · ${it.title}", it, 0) }
                    else for (i in 1..40) {
                        syncPlay.refreshRooms()
                        val r = syncPlay.rooms.firstOrNull()
                        if (r != null) {
                            syncPlay.join(r)
                            // JB_TEST_ROOM_DO="pause@10,seek:60000@15,play@20": room requests at seconds after joining
                            sysEnv("JB_TEST_ROOM_DO")?.split(",")?.forEach { step ->
                                val (what, at) = step.split("@")
                                scope.launch {
                                    kotlinx.coroutines.delay(at.toLong() * 1000)
                                    syncPlay.log("test: asking the room to $what")
                                    when {
                                        what == "pause" -> syncPlay.requestPause()
                                        what == "play" -> syncPlay.requestPlay()
                                        what.startsWith("seek:") -> syncPlay.requestSeek(what.removePrefix("seek:").toLong())
                                    }
                                }
                            }
                            break
                        }
                        kotlinx.coroutines.delay(1000)
                    }
                }
                // JB_TEST_TOUR=1 (or the "tour" launch extra): Home, a film, Settings, Profile and Movies, each opened and left again
                // with pauses between (for recording the screen while moving around)
                // JB_TEST_TOUR=settings: Settings opened, then each setting in turn, as the dock would
                if (TourProbe.on && TourProbe.settingsOnly) {
                    kotlinx.coroutines.delay(10_000)
                    go(Screen.Settings); kotlinx.coroutines.delay(2500)
                    repeat(2) { round ->
                        for (i in (1..6) + 0) {
                            println("jb-tour setting $round $i ${nowMs()}"); TourProbe.move(); TourProbe.showSetting?.invoke(i)
                            kotlinx.coroutines.delay(800); TourProbe.report("setting $round $i", 45); kotlinx.coroutines.delay(400)
                        }
                    }
                    println("jb-tour done")
                }
                else if (TourProbe.on) {
                    println("jb-tour start ${nowMs()}")
                    kotlinx.coroutines.delay(10_000)
                    val film = api.homeRows().flatMap { it.items }.first { it.type == "Movie" }
                    // JB_TOUR_ROUNDS=3: round again, to tell a page's first opening from every opening; JB_TOUR_ONLY=film,movies: just those
                    val only = sysEnv("JB_TOUR_ONLY")?.split(",")
                    // JB_TOUR_ONLY=idle: Home left alone for 25 s (the banner turns), every slow frame counted
                    if (only?.contains("idle") == true) {
                        TourProbe.move(); kotlinx.coroutines.delay(25_000); TourProbe.report("idle home", 100_000)
                    }
                    repeat(sysEnv("JB_TOUR_ROUNDS")?.toIntOrNull() ?: 1) { round ->
                    if (round > 0) println("jb-tour round ${round + 1}")
                    for ((name, open) in listOf<Pair<String, () -> Unit>>("film" to { go(Screen.Details(film)) }, "settings" to { go(Screen.Settings) },
                            "profile" to { go(Screen.Profile) }, "movies" to { section(Section.Movies) }).filter { only == null || it.first in only }) {
                        // JB_TOUR_AHEAD=1: the film's page fetched ahead first, as with the mouse resting on its poster
                        if (name == "film" && sysEnv("JB_TOUR_AHEAD") != null) { api.ahead(film); kotlinx.coroutines.delay(300) }
                        println("jb-tour open $name ${nowMs()}"); TourProbe.move(); open(); kotlinx.coroutines.delay(1200)
                        TourProbe.report("open $name"); kotlinx.coroutines.delay(1300)
                        println("jb-tour back $name ${nowMs()}"); TourProbe.move(); if (name == "movies") section(Section.Home) else back()
                        kotlinx.coroutines.delay(1200); TourProbe.report("back $name"); kotlinx.coroutines.delay(1300)
                    }
                    }
                    println("jb-tour done")
                }
                when (val o = test.open) {
                    null -> {}
                    "films" -> go(Screen.Browse(Section.Movies))
                    "shows" -> go(Screen.Browse(Section.Shows))
                    "franchises" -> go(Screen.Browse(Section.Franchises))
                    "profile" -> go(Screen.Profile)
                    "about" -> go(Screen.About)
                    "device" -> { app.sykino.client.ui.AboutStart.device = true; go(Screen.About) }
                    "profiles" -> reset(Screen.Login)
                    "admin" -> go(Screen.Admin)
                    "automation" -> { app.sykino.client.ui.AdminStart.tab = 5; go(Screen.Admin) }
                    "search" -> go(Screen.Browse(Section.Search))
                    "help" -> go(Screen.ServerHelp)
                    "settings" -> go(Screen.Settings)
                    "servers" -> go(Screen.Servers)
                    // "play:<title>": straight into the player on that film (for screenshots)
                    else -> if (o.startsWith("play:")) {
                        api.library("Movie", 0, term = o.removePrefix("play:"), limit = 5).first
                            .firstOrNull { it.name.equals(o.removePrefix("play:"), true) }?.let { go(Screen.Player(it)) }
                    // "film:<title>": that film's page
                    } else if (o.startsWith("film:")) {
                        val q = o.removePrefix("film:")
                        api.library("Movie", 0, term = q, limit = 5).first.firstOrNull { it.name.equals(q, true) }?.let { go(Screen.Details(it)) }
                    // "download:<title>": download it, then play the phone's copy (logs "jb-test download …")
                    } else if (o.startsWith("download:")) {
                        val q = o.removePrefix("download:")
                        val film = api.library("Movie", 0, term = q, limit = 5).first.firstOrNull { it.name.equals(q, true) }
                        val d = platform.downloads
                        if (film == null || d == null) println("jb-test download: no film or no downloads ($q)")
                        else {
                            println("jb-test download start: ${d.start(api, film) ?: "ok"}")
                            for (i in 1..120) {
                                val s = d.get(film.id)
                                println("jb-test download progress ${((s?.progress ?: 0f) * 100).toInt()}% done=${s?.done} failed=${s?.failed}")
                                if (s == null || s.done || s.failed) break
                                kotlinx.coroutines.delay(2000)
                            }
                            println("jb-test download file: ${d.file(film.id)}")
                            if (d.file(film.id) != null) go(Screen.Player(film))
                        }
                    } else o.substringAfter("details:").let { q ->
                        (api.homeRows().flatMap { it.items } + api.library("Movie,Series", 0, term = q, limit = 5).first)
                            .firstOrNull { it.name.contains(q, true) }?.let { go(Screen.Details(it)) }
                    }
                }
                return@LaunchedEffect
            }
        }
        reset(Screen.Login)
    }

    // the film on a TV: the remote shows the last one, so it can say how it ended
    var shownCast by remember { mutableStateOf<app.sykino.client.cast.CastSession?>(null) }
    /** the film Home's ⓘ opened as a popup */
    var infoPopup by remember { mutableStateOf<Item?>(null) }
    app.sykino.client.cast.Casting.skipMs = settings.skipSeconds * 1000L
    remember { app.sykino.client.cast.TvRemote.setUp(platform.prefs("tvRemote"), platform.beta) }
    remember { app.sykino.client.cast.TvMemory.prefs = platform.prefs("castTvs") }
    app.sykino.client.cast.Casting.look = {
        app.sykino.json.JSONObject().put("size", settings.subPercent).put("lift", settings.subLift).put("box", settings.subBackground).put("hush", settings.hush)
    }
    app.sykino.client.cast.Casting.onFilm = settings::filmStarts
    // problem reports: crashes kept for the next one, casting's notes in its log, a report that couldn't go goes now
    remember {
        app.sykino.client.data.ProblemReport.watchCrashes(platform)
        val before = app.sykino.client.cast.Casting.log
        app.sykino.client.cast.Casting.log = { app.sykino.client.data.ProblemReport.log("cast: $it"); before(it) }
    }
    LaunchedEffect(session.signedIn) { app.sykino.client.data.ProblemReport.sendWaiting(platform, api.takeIf { session.signedIn }) }
    app.sykino.client.cast.Casting.session?.let { if (shownCast !== it) shownCast = it }
    // signed out or another profile: the TV's film isn't theirs to control
    LaunchedEffect(session.userId) { app.sykino.client.cast.Casting.session?.takeIf { session.userId.isEmpty() }?.end(stopTv = false) }

    var splash by remember { mutableStateOf(true) }
    // never connected before: look for servers while the splash plays
    val firstRun = remember { session.serverUrl.isEmpty() && test == null }
    val finder = remember { ServerFinder(api) }

    // SyncPlay stays connected while signed in; when the room starts a
    // film, everyone in it gets the player on that film
    val signedIn = session.token.isNotEmpty() && screen !is Screen.Login && screen !is Screen.Server && screen !is Screen.Loading
    LaunchedEffect(signedIn) { if (signedIn) syncPlay.connect() else syncPlay.disconnect() }
    // the server out of reach: said on every page, and only this device's downloads are shown until it answers
    LaunchedEffect(signedIn) {
        if (signedIn && test == null) app.sykino.client.data.Offline.watch(api, platform) else app.sykino.client.data.Offline.clear()
    }
    val offline = app.sykino.client.data.Offline.on
    val wasOffline = remember { booleanArrayOf(false) }
    LaunchedEffect(offline) {
        // a tab with nothing to show without the server gives way to Home, which has the downloads
        (stack.last() as? Screen.Browse)?.let { b ->
            if (offline && platform.downloads != null && (b.genre != null || (b.section != Section.Movies && b.section != Section.Shows))) home() }
        // back again: what was watched meanwhile goes to the server
        if (!offline && wasOffline[0] && session.signedIn) { platform.downloads?.sync(api); keepDownloads() }
        wasOffline[0] = offline
    }
    // a film this device was casting when the app last closed (an update): its remote comes back while the TV plays it
    LaunchedEffect(signedIn) { if (signedIn) app.sykino.client.cast.Casting.resume(api) }
    // automation's set-up stopped halfway (the computer restarted in the middle of it, Sykino was closed, a download
    // failed): straight back to it, once the server answers. Only one that was unfinished when Sykino opened: the
    // first set-up signs in on its own way there
    val unfinished = remember { app.sykino.client.data.AutomationUnfinished(platform) }
    val stoppedAt = remember { unfinished.server }
    LaunchedEffect(signedIn, session.isAdmin, offline) {
        if (!signedIn || !session.isAdmin || offline || stack.lastOrNull() is Screen.SetupWizard) return@LaunchedEffect
        val auto = platform.automationInstaller ?: return@LaunchedEffect
        val restarted = auto.resumeAfterRestart()
        if (restarted || stoppedAt == session.serverId && unfinished.comeBack(session.serverId)) {
            app.sykino.client.ui.AdminStart.tab = 5; app.sykino.client.ui.AdminStart.setUp = true
            go(Screen.Admin)
        }
    }
    // the PC's refresh button or F5: every list fresh, and the server asked to look at its folders
    val refreshAsked = app.sykino.client.data.LibraryChanged.asked
    LaunchedEffect(refreshAsked) { if (refreshAsked > 0 && signedIn) app.sykino.client.data.LibraryChanged.refreshNow(api) }
    // everyone's smiley, for the faces on Server admin and in watch parties
    LaunchedEffect(signedIn, session.serverId) {
        if (signedIn) api.publicUsers().takeIf { it.isNotEmpty() }?.let { u -> app.sykino.client.ui.GenericAvatars.learn(u.map { it.id to it.name }) }
    }
    // the admin's feature switches for this person
    val features = remember { app.sykino.client.data.Features() }
    LaunchedEffect(signedIn, session.userId) {
        if (!signedIn) return@LaunchedEffect
        api.loadFeatures(features)
        // an admin's app switches every feature on for everyone, once per server
        if (session.isAdmin && !session.everyFeatureOn && api.turnEveryFeatureOn(app.sykino.client.data.Admin(api))) session.everyFeatureOn = true
    }
    // asking for films that aren't on the server yet, as this person
    val requests = remember(session.serverId, session.userId) { app.sykino.client.data.Requests(api) }
    LaunchedEffect(notice) { if (notice != null) { kotlinx.coroutines.delay(7000); notice = null } }
    // a request of theirs was approved, or is ready to watch: a card here while the app is open, even when the
    // phone already said it (phones notify when it's closed, see ReadyJob, which keeps its own list). Every 20 s while
    // one waits for a yes, once a minute while something of theirs is still on its way, else rarely.
    val ready = remember(session.serverId, session.userId) { app.sykino.client.data.ReadyCheck(platform.prefs("ready"), session.serverId, session.userId) }
    val phone = remember(session.serverId, session.userId) { app.sykino.client.data.ReadyCheck(platform.prefs("ready"), session.serverId, session.userId, "phone") }
    val arrivals = remember { androidx.compose.runtime.mutableStateListOf<app.sykino.client.ui.Arrival>() }
    // the bell's own list (see Inbox), per server and profile
    val inboxPrefs = remember { platform.prefs("inbox") }
    val inboxOwner = app.sykino.client.data.Inbox.owner(session.serverId, session.userId)
    // one seen, read or cleared here is so on all their devices: told to the server a moment later
    LaunchedEffect(signedIn, inboxOwner) {
        if (!signedIn || test != null) return@LaunchedEffect
        app.sykino.client.data.BellSync.sync(api, inboxPrefs, inboxOwner)
        app.sykino.client.data.Inbox.toShare.collectLatest { n ->
            if (n > 0) { kotlinx.coroutines.delay(800); app.sykino.client.data.BellSync.sync(api, inboxPrefs, inboxOwner) }
        }
    }
    fun saw(stamps: List<String>, how: app.sykino.client.data.BellSync.Seen = app.sykino.client.data.BellSync.Seen.Read) =
        app.sykino.client.data.Inbox.seen(inboxPrefs, inboxOwner, stamps, how)
    // new episodes of shows they follow, once they're on the server (EpisodeCheck): a card here, kept in the bell; a
    // phone with Sykino closed notifies instead (ReadyJob), and neither says one the other did
    val episodeCheck = remember(session.serverId, session.userId) { app.sykino.client.data.EpisodeCheck(platform.prefs("ready"), session.serverId, session.userId) }
    val episodes = remember { androidx.compose.runtime.mutableStateListOf<app.sykino.client.data.EpisodeCheck.News>() }
    LaunchedEffect(episodeCheck, signedIn, settings.episodeAlerts) {
        if (!signedIn || !settings.episodeAlerts || test != null) return@LaunchedEffect
        while (true) {
            AppVisibility.awaitQuiet()
            val news = runCatching { episodeCheck.look(api, runCatching { requests.seerr() }.getOrNull()) }.getOrNull()
            if (!news.isNullOrEmpty()) {
                // what another of their devices already said gets no card here; the bell has it, unless it was cleared there
                app.sykino.client.data.BellSync.sync(api, inboxPrefs, inboxOwner)
                val unsaid = news.mapNotNull { it.unsaid(inboxPrefs, inboxOwner) }
                episodes.removeAll { e -> unsaid.any { it.seriesId == e.seriesId } }
                episodes += unsaid
                news.map { it.unsaid(inboxPrefs, inboxOwner) ?: it }.forEach { n -> app.sykino.client.data.Inbox.keep(inboxPrefs, inboxOwner, app.sykino.client.data.Inbox.Kind.Episodes, n.stamp,
                    app.sykino.client.data.EpisodeCheck.sentence(n), n.link, n.poster, n.stamps) }
                episodeCheck.told(news)
                // the first new episode is when a phone that may not notify yet says why it would
                if (platform.notificationsBlocked)
                    app.sykino.client.ui.NotifyAsk.ask("When a show you watch has a new episode, this phone tells you, even with Sykino closed.")
                // the new episodes show in Home's rows now, not on the next pull
                app.sykino.client.data.LibraryChanged.changedOnServer()
            }
            kotlinx.coroutines.delay(if (news == null) 900_000L else 300_000L)
        }
    }
    // admins: films that can't come in the usual quality, with others to choose from (QualityChoice)
    val choices = remember { androidx.compose.runtime.mutableStateListOf<app.sykino.client.data.QualityChoice.Choice>() }
    LaunchedEffect(signedIn, inboxOwner, session.isAdmin) {
        choices.clear()
        if (!signedIn || !session.isAdmin || test != null) return@LaunchedEffect
        while (true) {
            AppVisibility.awaitQuiet()
            choices += runCatching { app.sykino.client.data.QualityChoice.fresh(api, platform.prefs("ready"), inboxPrefs) }.getOrDefault(emptyList())
            kotlinx.coroutines.delay(300_000)
        }
    }
    // admins: every new request tries the sources that aren't answering again (looked at once a minute, at once for their own)
    LaunchedEffect(signedIn, inboxOwner, session.isAdmin) {
        if (!signedIn || !session.isAdmin || test != null) return@LaunchedEffect
        while (true) {
            AppVisibility.awaitQuiet()
            val seen = app.sykino.client.data.ReadyCheck.asked.value
            runCatching { api.automationKeys() }.getOrNull()?.let { runCatching { app.sykino.client.data.Board(it).sourcesForNewRequests(platform.prefs("ready"), session.serverId) } }
            kotlinx.coroutines.withTimeoutOrNull(60_000) { app.sykino.client.data.ReadyCheck.asked.first { it != seen }; kotlinx.coroutines.delay(5_000) }
        }
    }
    // (ready notices are switched per title now, on its page: the old Ready alerts setting, gone from Settings, no longer counts)
    LaunchedEffect(ready, signedIn) {
        if (!signedIn || test != null) return@LaunchedEffect
        while (true) {
            // (its cards never show over a film that's playing, so it isn't looked for meanwhile)
            AppVisibility.awaitQuiet()
            val look = runCatching { ready.look(requests.seerr(), requests.known, api.muted(app.sykino.client.data.READY_MUTED), api.onServer) }.getOrNull()
            if (look != null) {
                // what another of their devices said, read or cleared is known here first: no card for it again
                val news = look.fresh.isNotEmpty() || look.approved.isNotEmpty() || look.stuck.isNotEmpty()
                app.sykino.client.data.BellSync.sync(api, inboxPrefs, inboxOwner, every = if (news) 0 else 60_000L)
                val say = look.unsaid(inboxPrefs, inboxOwner)
                // ready supersedes approved; the phone needn't say what the card already did
                val readyIds = look.fresh.map { it.id }.toSet()
                arrivals.removeAll { it.request.id in readyIds }
                // one card per film or show, however many of its seasons came at once
                val shows = look.fresh.map { it.tv to it.tmdbId }.toSet()
                arrivals.removeAll { it.request.tv to it.request.tmdbId in shows }
                arrivals += app.sykino.client.data.ReadyCheck.together(say.approved.filter { it.id !in readyIds }).map { app.sykino.client.ui.Arrival(it, false) } +
                    app.sykino.client.data.ReadyCheck.together(say.fresh).map { app.sykino.client.ui.Arrival(it, true) } +
                    // said yes to, but nothing could be fetched: told once, Sykino keeps looking
                    say.stuck.map { app.sykino.client.ui.Arrival(it, false, stuck = true, notOut = it.id in look.notOut) }
                look.stuck.forEach { app.sykino.client.data.Inbox.keepRequest(inboxPrefs, inboxOwner, it, ready = false, stuck = true, notOut = it.id in look.notOut) }
                ready.told(look.stuck, stuck = true); phone.told(look.stuck, stuck = true)
                // the bell keeps them, whether the card is seen, closed or tapped away
                app.sykino.client.data.ReadyCheck.together(look.approved.filter { it.id !in readyIds }).forEach { app.sykino.client.data.Inbox.keepRequest(inboxPrefs, inboxOwner, it, ready = false) }
                app.sykino.client.data.ReadyCheck.together(look.fresh).forEach { app.sykino.client.data.Inbox.keepRequest(inboxPrefs, inboxOwner, it, ready = true) }
                ready.told(look.fresh); ready.told(look.approved, approved = true)
                phone.told(look.fresh); phone.told(look.approved, approved = true)
                // posters they asked for say approved or on its way without opening the film first
                app.sykino.client.ui.AskedFor.sync(look.mine)
            }
            // soon after a yes while one waits for it; once a minute while one downloads; at once when something is asked for
            val seen = app.sykino.client.data.ReadyCheck.asked.value
            kotlinx.coroutines.withTimeoutOrNull(if (look == null) 600_000L else if (look.asking) 20_000L else if (look.waiting) 60_000L else 300_000L) {
                app.sykino.client.data.ReadyCheck.asked.first { it != seen }
                // (Seerr takes a moment to list a new request)
                kotlinx.coroutines.delay(3_000)
            }
        }
    }
    // the PC minimised: the cards above can't be seen and their looks wait, so every 10 minutes the same looks run
    // here and tell with the desktop's own notifications (a click opens it); the bell keeps it, and nothing is said
    // twice when the window comes back
    LaunchedEffect(signedIn, AppVisibility.visible) {
        if (!signedIn || test != null || !platform.notifiesWhenAway || AppVisibility.visible) return@LaunchedEffect
        fun t(en: String) = app.sykino.client.ui.Words.tr(en)
        while (true) {
            kotlinx.coroutines.delay(600_000)
            // (not while a film plays in a minimised window either: it may be on another screen)
            if (AppVisibility.playing) continue
            // the owner's PC, which is often the one left running: what had no good copy yet is looked for again (once a day)
            if (session.isAdmin) runCatching { api.automationKeys() }.getOrNull()?.let { keys ->
                val board = app.sykino.client.data.Board(keys)
                runCatching { board.keepLooking(platform.prefs("ready"), session.serverId, board.hasSources()) }
            }
            if (session.isAdmin) runCatching { api.automationKeys() }.getOrNull()?.let { runCatching { app.sykino.client.data.Board(it).sourcesForNewRequests(platform.prefs("ready"), session.serverId) } }
            runCatching { app.sykino.client.data.QualityChoice.fresh(api, platform.prefs("ready"), inboxPrefs) }.getOrNull()?.forEach { c -> platform.notifyAway(t(c.heading), t(c.line), c.open) }
            if (settings.episodeAlerts) runCatching { episodeCheck.look(api, runCatching { requests.seerr() }.getOrNull()) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { all ->
                app.sykino.client.data.BellSync.sync(api, inboxPrefs, inboxOwner)
                val news = all.mapNotNull { it.unsaid(inboxPrefs, inboxOwner) }
                all.map { it.unsaid(inboxPrefs, inboxOwner) ?: it }.forEach { n ->
                    app.sykino.client.data.Inbox.keep(inboxPrefs, inboxOwner, app.sykino.client.data.Inbox.Kind.Episodes, n.stamp,
                        app.sykino.client.data.EpisodeCheck.sentence(n), n.link, n.poster, n.stamps)
                }
                if (news.isEmpty()) {} else if (news.size == 1) platform.notifyAway(news[0].series, t(news[0].line), news[0].link)
                else platform.notifyAway(t(if (news.any { it.film }) "New for you" else "New episodes"), app.sykino.client.ui.namesInWords(news.map { it.series }), news[0].link)
                episodeCheck.told(all)
            }
            runCatching { ready.look(requests.seerr(), requests.known, api.muted(app.sykino.client.data.READY_MUTED), api.onServer) }.getOrNull()?.let { look ->
                val readyIds = look.fresh.map { it.id }.toSet()
                app.sykino.client.data.BellSync.sync(api, inboxPrefs, inboxOwner)
                // (told only what none of their devices said yet)
                val say = look.unsaid(inboxPrefs, inboxOwner)
                val approved = app.sykino.client.data.ReadyCheck.together(say.approved.filter { it.id !in readyIds })
                val fresh = app.sykino.client.data.ReadyCheck.together(say.fresh)
                app.sykino.client.data.ReadyCheck.together(look.fresh).forEach { app.sykino.client.data.Inbox.keepRequest(inboxPrefs, inboxOwner, it, ready = true) }
                app.sykino.client.data.ReadyCheck.together(look.approved.filter { it.id !in readyIds }).forEach { app.sykino.client.data.Inbox.keepRequest(inboxPrefs, inboxOwner, it, ready = false) }
                fun name(r: app.sykino.client.data.FilmRequest) = r.title.ifBlank { t("Your request") }
                when {
                    fresh.size == 1 -> platform.notifyAway(name(fresh[0]), t(if (fresh[0].tv && fresh[0].wanted == app.sykino.client.data.Wanted.Some)
                        "Its episodes are in. New ones come as they air." else "Ready to watch"), app.sykino.client.data.Inbox.Find.of(fresh[0].tv, name(fresh[0]), fresh[0].jellyfinId))
                    fresh.size > 1 -> platform.notifyAway(t("${fresh.size} of your requests are ready to watch"), app.sykino.client.ui.namesInWords(fresh.map(::name)), null)
                }
                when {
                    approved.size == 1 -> platform.notifyAway(name(approved[0]), t("Approved \u00b7 downloading"), null)
                    approved.size > 1 -> platform.notifyAway(t("${approved.size} of your requests were approved"), app.sykino.client.ui.namesInWords(approved.map(::name)), null)
                }
                look.stuck.forEach { app.sykino.client.data.Inbox.keepRequest(inboxPrefs, inboxOwner, it, ready = false, stuck = true, notOut = it.id in look.notOut) }
                when {
                    say.stuck.size == 1 -> platform.notifyAway(name(say.stuck[0]), t(app.sykino.client.data.ReadyCheck.stuckLine(say.stuck[0].id in look.notOut)), null)
                    say.stuck.size > 1 -> platform.notifyAway(t("${say.stuck.size} of your requests can't come yet"), app.sykino.client.ui.namesInWords(say.stuck.map(::name)), null)
                }
                ready.told(look.stuck, stuck = true); phone.told(look.stuck, stuck = true)
                ready.told(look.fresh); ready.told(look.approved, approved = true)
                phone.told(look.fresh); phone.told(look.approved, approved = true)
            }
        }
    }
    // admins: someone asked for a film. The device's own notification with Yes and No where it has one (phones also
    // look every 15 minutes while Sykino is closed), else a card here; a look every minute while the app is open
    val diskGuard = remember(session.serverId) { app.sykino.client.data.DiskGuard(platform.prefs("ready"), session.serverId) }
    val deadDownloads = remember(session.serverId) { app.sykino.client.data.DeadDownloads(platform.prefs("ready"), session.serverId) }
    var disk by remember { mutableStateOf<app.sykino.client.data.DiskGuard.State?>(null) }
    // Later: not again until the next start (or until downloads pause)
    var diskLater by remember { mutableStateOf<Boolean?>(null) }
    var freeingUp by remember { mutableStateOf(false) }
    // Leaving soon: titles whose time is up, waiting for the admin's say (Later: not again until the next start)
    var leavingDue by remember { mutableStateOf<List<app.sykino.client.data.LeavingTitle>>(emptyList()) }
    var leavingLater by remember { mutableStateOf<Boolean?>(null) }
    var awakeGone by remember { mutableStateOf(false) }
    var quickConnectChecked by remember { mutableStateOf(false) }
    val asks = remember(session.serverId, session.userId) { app.sykino.client.data.AskCheck(platform.prefs("ready"), session.serverId, session.userId) }
    // the phone's own list for when Sykino is closed: a request its card showed isn't told again later
    val phoneAsks = remember(session.serverId, session.userId) { app.sykino.client.data.AskCheck(platform.prefs("ready"), session.serverId, session.userId, "phone") }
    val asking = remember { androidx.compose.runtime.mutableStateListOf<app.sykino.client.data.FilmRequest>() }
    LaunchedEffect(asks, signedIn, session.isAdmin) {
        app.sykino.client.data.HealthLight.now = null
        if (!signedIn || !session.isAdmin || test != null) return@LaunchedEffect
        var reportsLooked = 0L
        while (true) {
            AppVisibility.awaitVisible()
            // nothing while a film plays: the checks wait until it's closed
            while (stack.last() is Screen.Player) kotlinx.coroutines.delay(30_000)
            if (!runCatching { platform.tellAsks(api) }.getOrDefault(false))
                runCatching { asks.fresh(api) }.getOrNull()?.let { fresh ->
                    asking += fresh.filter { f -> asking.none { it.id == f.id } }; asks.told(fresh); phoneAsks.told(fresh)
                    // the first request waiting is when a phone that may not notify yet says why it would
                    if (fresh.isNotEmpty() && platform.notificationsBlocked)
                        app.sykino.client.ui.NotifyAsk.ask("When someone asks for a film, this phone tells you, with Yes and No right on the notification.")
                }
            // the films' drive: pauses downloads when it's nearly full, and the card below says so
            disk = runCatching { diskGuard.look(api) }.getOrNull()
            // Leaving soon (when an admin switched it on): the list worked out again now and then; time up asks here
            runCatching { app.sykino.client.data.LeavingSoon.look(api) }.getOrNull()?.let { if (leavingLater != true) leavingDue = it }
            // TVs sign in with a phone through Quick Connect, which a new Jellyfin has off (once per server)
            if (!quickConnectChecked) quickConnectChecked = runCatching { api.switchQuickConnectOn() }.isSuccess
            // what someone reported in a watch party's chat, for the bell
            if (nowMs() - reportsLooked >= app.sykino.client.data.ChatSafety.LOOK_EVERY_MS) {
                reportsLooked = nowMs()
                runCatching { app.sykino.client.data.ChatSafety.tell(api, inboxPrefs, inboxOwner) }
            }
            // Keep server awake is gone: its Jellyfin key goes too
            if (!awakeGone) awakeGone = runCatching { api.dropAwakeKey() }.isSuccess
            // the dot on Home: the automation's health and the drive, in one light
            app.sykino.client.data.HealthLight.disk = disk
            val keys = runCatching { api.automationKeys() }.getOrNull()
            if (keys == null) app.sykino.client.data.HealthLight.now = null
            else {
                val board = app.sykino.client.data.Board(keys)
                val sources = board.hasSources()
                app.sykino.client.data.HealthLight.looked(app.sykino.client.data.HealthLight.of(app.sykino.client.ui.PcSwitch.settling(board.health()), disk, sources))
                // the first source added: what was asked for is looked for at once; and once a day what wasn't found yet
                runCatching { board.keepLooking(platform.prefs("ready"), session.serverId, sources) }
                // never a copy below 720p or one filmed in a cinema, on any setup (every few hours)
                runCatching { board.keepGuard(platform.prefs("ready"), session.serverId) }
            }
            // dead downloads (nothing for hours, or failed): dropped, and Radarr or Sonarr look for another copy
            if (keys != null) runCatching { deadDownloads.look(app.sykino.client.data.Board(keys)) }
            // once a day: Sonarr looks again for episodes that aired this week but never came in
            if (keys != null) runCatching { app.sykino.client.data.Board(keys).dailyLateSearch(platform.prefs("ready"), session.serverId) }
            // once a day: Sonarr watches for the next seasons of shows someone follows, so they show under Missing
            if (keys != null) runCatching { app.sykino.client.data.Board(keys).dailyNewSeasons(api, platform.prefs("ready"), session.serverId) }
            // a TV looks less often: it's the weakest device, and the admin's phone does the telling
            kotlinx.coroutines.delay(if (platform.isTv) 300_000 else 60_000)
        }
    }
    // a film page asked for from outside (a tap on a phone notification), once signed in
    LaunchedEffect(app.sykino.client.ui.Arrivals.open, signedIn) {
        val id = app.sykino.client.ui.Arrivals.open ?: return@LaunchedEffect
        if (!signedIn) return@LaunchedEffect
        // cleared at once, which restarts this effect: the looking up runs on its own, or the restart cancelled it
        // halfway (the server's answer never came, so every tap on a bell note or a notification said it wasn't found)
        app.sykino.client.ui.Arrivals.open = null
        scope.launch {
            // a notification for several requests: the Requests page, where each gets its own yes
            if (id == app.sykino.client.ui.Arrivals.REQUESTS) {
                app.sykino.client.ui.AdminStart.tab = 5; app.sykino.client.ui.AdminStart.automationTab = "Requests"
                go(Screen.Admin); return@launch
            }
            // something just out with someone they follow, not on the server: its page, as it stands now, to ask for it
            if (id.startsWith("@release:")) {
                val parts = id.removePrefix("@release:").split(":", limit = 3)
                val tmdb = parts.getOrNull(1)?.toIntOrNull()
                if (parts.size == 3 && tmdb != null) {
                    val tv = parts[0] == "tv"
                    val find = runCatching { requests.seerr()?.details(tmdb, tv) }.getOrNull()
                        ?: app.sykino.client.data.Findable(tmdb, tv, parts[2], null, "", null, null, app.sykino.client.data.Wanted.None, null)
                    go(Screen.Wanted(find))
                    return@launch
                }
            }
            // a film or show tapped in Downloads: its own page when the server has (some of) it, else its request's page
            if (id.startsWith("@title:")) {
                val parts = id.removePrefix("@title:").split(":", limit = 3)
                val tmdb = parts.getOrNull(1)?.toIntOrNull()
                if (parts.size == 3 && tmdb != null) {
                    val find = app.sykino.client.data.Findable(tmdb, parts[0] == "tv", parts[2], null, "", null, null,
                        app.sykino.client.data.Wanted.Coming, null)
                    val here = runCatching { app.sykino.client.ui.onServer(api, find)?.let { api.item(it) } }.getOrNull()
                    go(if (here != null) Screen.Details(here) else Screen.Wanted(find))
                    return@launch
                }
            }
            // a film to choose a copy of: its page, the copies over it
            if (id.startsWith("@choose:")) {
                val parts = id.removePrefix("@choose:").split(":", limit = 2)
                val tmdb = parts[0].toIntOrNull()
                if (parts.size == 2 && tmdb != null) {
                    app.sykino.client.ui.CopyPickerStart.tmdbId = tmdb
                    go(Screen.Wanted(app.sykino.client.data.Findable(tmdb, false, parts[1], null, "", null, null, app.sykino.client.data.Wanted.Coming, null)))
                    return@launch
                }
            }
            // a request approved but not on the server yet: its request's page (where it stands, its download)
            if (id.startsWith("@wanted:")) {
                val parts = id.removePrefix("@wanted:").split(":", limit = 3)
                val tmdb = parts.getOrNull(1)?.toIntOrNull()
                if (parts.size == 3 && tmdb != null) {
                    go(Screen.Wanted(app.sykino.client.data.Findable(tmdb, parts[0] == "tv", parts[2], null, "", null, null,
                        app.sykino.client.data.Wanted.Coming, null)))
                    return@launch
                }
            }
            // from the bell or a notification, a request: its server id when the server still knows it, else by its name
            app.sykino.client.data.Inbox.Find.parse(id)?.let { t ->
                val byId = t.id?.let { runCatching { api.item(it) }.getOrNull() }
                val found = byId ?: listOfNotNull(t.tv, t.tv?.not()).ifEmpty { listOf(true, false) }.firstNotNullOfOrNull { tv ->
                    runCatching { api.library(if (tv) "Series" else "Movie", 0, term = t.name, limit = 5).first
                        .firstOrNull { it.name.equals(t.name, true) } }.getOrNull()
                }
                if (found != null) go(Screen.Details(found))
                // gone from the server, renamed, or the server not there: said, instead of a tap that does nothing
                else notice = "Couldn't find “${t.name}” on the server."
                return@launch
            }
            // a film or episode on the TV's own home screen (its Continue watching): it plays on, its page under the player
            if (id.startsWith("@play:")) {
                val item = runCatching { api.item(id.removePrefix("@play:")) }.getOrNull()
                if (item == null) { notice = "Couldn't find that on the server."; return@launch }
                while (stack.last() is Screen.Player) back()
                go(Screen.Details(item)); go(Screen.Player(item))
                return@launch
            }
            val item = runCatching { api.item(id) }.getOrNull()
            if (item != null) go(Screen.Details(item)) else notice = "Couldn't find that on the server."
        }
    }
    // a message from an admin (Admin → Message), over everything, the player too
    var message by remember { mutableStateOf<app.sykino.client.data.SyncPlay.Message?>(null) }
    LaunchedEffect(syncPlay) { syncPlay.messages.collect { message = it } }
    // the server stopped letting this profile watch mid-film (paused, or past its watching hours):
    // the player closes, its place saved
    LaunchedEffect(api) {
        api.refused.collect { paused ->
            if (stack.last() !is Screen.Player) return@collect
            if (syncPlay.room != null) scope.launch { syncPlay.leave() }
            back()
            message = app.sykino.client.data.SyncPlay.Message("Sykino",
                if (paused) "Your Administrator has paused watching for now. Your place is saved." else "Watching time is over for now. Your place is saved.", 8000)
        }
    }
    // today's watching time ran out while a film played (a daily limit): it closes, its place kept, and the rest screen follows
    LaunchedEffect(api) {
        api.dayOver.collect {
            if (stack.last() is Screen.Player) {
                if (syncPlay.room != null) scope.launch { syncPlay.leave() }
                back()
                message = app.sykino.client.data.SyncPlay.Message("Sykino", "That's all the watching for today. Your place is saved.", 8000)
            }
            api.maybeShutOut.tryEmit(Unit)
        }
    }
    LaunchedEffect(api) {
        api.limitNote.collect { min -> message = app.sykino.client.data.SyncPlay.Message("Sykino", "$min min of watching left today", 6000) }
    }
    // shut out (paused, or outside the watching hours): checked now and then and whenever a request is
    // refused; the rest screen lifts by itself when watching opens, and Home loads afresh
    LaunchedEffect(signedIn, session.userId) {
        if (!signedIn) return@LaunchedEffect
        while (true) {
            AppVisibility.awaitVisible()
            val was = api.resting != null
            if (api.checkRest() == true && was) { home.rows = null; home.featured = null; home.genres = null; reset(Screen.Home) }
            kotlinx.coroutines.withTimeoutOrNull(if (api.resting != null) 20_000L else 60_000L) { api.maybeShutOut.first() }
        }
    }
    // the server doesn't know this device's sign-in any more: "Who's watching?", with why
    LaunchedEffect(api.signedOutThere) {
        if (!api.signedOutThere) return@LaunchedEffect
        api.signedOutThere = false
        if (!session.signedIn) return@LaunchedEffect
        notice = "Please sign in again: the server no longer knows this device."
        signOut()
    }
    // shut out for hours: still look for app updates now and then (they don't need the sign-in), so
    // the rest screen can offer one
    LaunchedEffect(api.resting != null) {
        while (api.resting != null && platform.canUpdate && test == null) {
            if (!updates.installed) runCatching { Updater.check(api, platform.updateChannel, platform.versionCode, beta = platform.beta) }.getOrNull()?.let { updates.available = it; updates.dismissed = false }
            kotlinx.coroutines.delay(3 * 60 * 60 * 1000L)
        }
    }
    // a film playing when it starts closes (its place is kept)
    LaunchedEffect(api.resting != null) {
        if (api.resting != null && stack.last() is Screen.Player) { if (syncPlay.room != null) scope.launch { syncPlay.leave() }; back() }
    }
    // an admin stopped this device's film: the player closes (its place is saved, as with Back)
    LaunchedEffect(syncPlay) {
        syncPlay.stops.collect {
            if (stack.last() !is Screen.Player) return@collect
            if (syncPlay.room != null) scope.launch { syncPlay.leave() }
            back()
            message = app.sykino.client.data.SyncPlay.Message("Sykino", "Movie stopped by Administrator, you can resume anytime 🙂", 6000)
        }
    }
    // a phone casting here: play its film, from where it says, with its sound and subtitles
    LaunchedEffect(syncPlay) {
        syncPlay.plays.collect { req ->
            val film = api.item(req.itemId) ?: return@collect
            if (syncPlay.room != null) syncPlay.leave()
            startTracks = StartTracks(film.id, req.audio, req.subtitle)
            val screen = Screen.Player(film.copy(positionTicks = req.startMs * 10_000, played = false), fromStart = req.startMs == 0L, sourceId = req.sourceId)
            if (stack.last() is Screen.Player) stack[stack.lastIndex] = screen else go(screen)
        }
    }
    // the phone casting this film went away (closed, out of battery, offline): it pauses here, the TV's own remote
    // carries on
    LaunchedEffect(syncPlay) {
        syncPlay.castLost.collect { id ->
            val cur = stack.last()
            if (cur !is Screen.Player || cur.item.id != id) return@collect
            syncPlay.remote.tryEmit(app.sykino.client.data.SyncPlay.RemoteCommand("Pause"))
            message = app.sykino.client.data.SyncPlay.Message("Sykino", "Paused: the phone casting this film went away. Press play on the remote to carry on 🙂", 8000)
        }
    }
    // its Stop closes the player (a phone's volume commands are left alone: the TV's sound is its own remote's)
    LaunchedEffect(syncPlay) {
        syncPlay.remote.collect { c ->
            when (c.name) {
                "Stop" -> if (stack.last() is Screen.Player) back()
            }
        }
    }
    LaunchedEffect(syncPlay) {
        syncPlay.queue.collect { q ->
            if (q == null) return@collect
            val cur = stack.last()
            if (cur is Screen.Player && cur.item.id == q.itemId) return@collect
            // a room on a film this profile may not watch (Kids and an older film): say so and leave
            val film = api.item(q.itemId) ?: run {
                notice = "This watch party's film isn't available on this profile."
                syncPlay.leave()
                return@collect
            }
            // (looked at again: the player may have closed while the server was asked)
            if (stack.last() is Screen.Player && stack.size > 1) stack.removeAt(stack.lastIndex)
            go(Screen.Player(film.copy(positionTicks = q.startMs * 10_000, played = false), fromStart = q.startMs == 0L))
        }
    }
    LaunchedEffect(Unit) {
        if (!firstRun) return@LaunchedEffect
        finder.search(platform::multicastLock)
        // a PC with no Jellyfin anywhere: straight to setting one up (behind the splash when it's quick)
        if (platform.serverInstaller != null && finder.servers.isEmpty() && session.pinned.isEmpty() && stack.lastOrNull() == Screen.Server)
            go(Screen.SetupWizard())
    }
    // Sykino's own words in the picked language; those who had Sykino before keep theirs until they pick one
    // the language picker shows once, on a fresh install; later it's Settings → Language
    var languageShown by remember { mutableStateOf(firstRun && !settings.languageChosen) }
    LaunchedEffect(Unit) { if (!firstRun && !settings.languageChosen) { settings.language = settings.language; settings.languageChosen = true } }
    LaunchedEffect(settings.language) { app.sykino.client.ui.Words.load(settings.language) }
    val perf = settings.performance
    val tv = app.sykino.client.ui.LocalIsTv.current

    CompositionLocalProvider(LocalPerformance provides perf, LocalShowTitles provides settings.showTitles,
        // the frosted top bar blurs a smaller copy of the page under it: the same look at 20 dp of blur, and far less
        // drawing for every frame of a scroll (it was most of a phone's scrolling cost)
        dev.chrisbanes.haze.LocalHazePerformanceMode provides dev.chrisbanes.haze.HazePerformanceMode.Performance,
        LocalSettings provides settings, LocalApi provides api,
        app.sykino.client.ui.LocalGoHome provides (if (stack.size > 2 && stack.any { it is Screen.Home }) ::home else null),
        LocalOpenProfile provides { go(Screen.Profile) }, app.sykino.client.ui.LocalOpenAbout provides { go(Screen.About) }, LocalOpenAdmin provides { go(Screen.Admin) }, LocalSyncPlay provides syncPlay,
        app.sykino.client.ui.LocalOpenPlaylists provides { go(Screen.Playlists) },
        app.sykino.client.ui.LocalOpenHistory provides { go(Screen.History) },
        app.sykino.client.ui.LocalOpenWanted provides { go(Screen.Wanted(it)) },
        LocalFeatures provides features, app.sykino.client.ui.LocalRequests provides requests) {
    // the beam in the main pages' logos: low on a very slow connection, out while the server can't be reached
    app.sykino.client.ui.KeepBeamLight(app.sykino.client.ui.Signal.now)
    // The pages stack up (Home, a film, the player) and every page under the top one stays built, only no longer
    // drawn once the one above has fully faded in: Back shows the page below at once, where it was and with the remote
    // on the poster it left from, instead of building it again (on a weak TV that froze for half a second). Only the
    // page being left fades and glides out (the pages hold little memory: their pictures are the picture cache's).
    // Going deeper glides in a little from the right; the player and tab to tab only fade.
    fun fadeMs(s: Screen) = when { perf -> 0; tv -> 260; s is Screen.Player -> 320; else -> 300 }
    fun Screen.isTab() = this is Screen.Home || (this is Screen.Browse && genre == null)
    // A phone or TV fades by dimming each thing a page draws (cheap for their graphics chips). The PC fades the whole
    // page at once: its drawing doesn't pass that dimming on to the parts of a page with their own layers (pictures,
    // moving parts), which then popped in at full strength
    val wholeFade = platform.isPc
    val now = stack.mapIndexed { i, sc -> Page(sc, i + 1) }
    // the pages kept built: the first (Home) and the few just under the top, so Back is instant there. A long chain
    // (a film, an actor, another film, another actor…) used to keep every page built with its pictures, memory that
    // grew with each step, most felt on a TV; a page further down is built again when Back reaches it (its film's
    // details are kept, so it shows straight away)
    val keep = now.filterIndexed { i, _ -> i == 0 || i >= now.size - 1 - app.sykino.client.data.DeviceClass.pagesKeptUnder }
    // a film's page, as a page of its own or in the popup Home's ⓘ opens ([close] leaves it; going on from it closes the popup first)
    @Composable
    fun FilmPage(film: Item, close: () -> Unit, popup: Boolean = false) {
        fun leave(then: () -> Unit) { if (popup) infoPopup = null; then() }
        DetailScreen(api, film, onPlay = { item, fromStart, source -> leave { go(Screen.Player(item, fromStart || !item.resumable, source)) } },
            onPerson = { p -> leave { go(Screen.People(p)) } }, onGenre = { g -> leave { go(Screen.Browse(Section.Movies, g)) } }, onBack = close,
            onFranchise = { f -> leave { go(Screen.FranchiseOpen(f)) } },
            onWatchTogether = { item, share ->
                if (popup) infoPopup = null
                scope.launch {
                    val name = session.userName.ifEmpty { "My" }
                    val from = if (item.resumable) item.positionTicks / 10_000 else 0L
                    // sharing puts the film in the room's name, which everyone on the server can see
                    syncPlay.startRoom(if (share) "$name's room · ${item.title}" else "$name's room", item, from)
                }
            })
    }
    val hosts = remember { mutableMapOf<Page, HostedPage>() }
    val before = remember { arrayOf(emptyList<Page>()) }
    var exitsDone by remember { mutableIntStateOf(0) }
    exitsDone.let { }   // read, so a finished exit draws the pages again without it
    run {
        val was = before[0]
        // pages that just left the stack from the top go out with their exit; any others (a reset) at once
        val gone = was.filter { it !in now }
        val top = was.lastOrNull()
        for (g in gone) {
            val h = hosts[g] ?: continue
            if (g == top && !h.exiting && fadeMs(g.screen) > 0 && now.isNotEmpty()) h.exiting = true
            else if (!h.exiting) hosts.remove(g)
        }
        for ((i, pg) in now.withIndex()) if (pg !in hosts && pg in keep) {
            val from = was.lastOrNull()?.screen
            val first = was.isEmpty()
            val still = from == null || pg.screen is Screen.Player || from is Screen.Player || perf || app.sykino.client.ui.DrawSpeed.slow ||
                (from.isTab() && pg.screen.isTab())
            // (a page built again as Back reaches it is simply there under the one leaving, as if it had stayed)
            hosts[pg] = HostedPage(enter = !first && i == now.lastIndex && fadeMs(pg.screen) > 0 && pg !in was, dir = if (still) 0 else 1)
        }
        // one tab for another (Movies, Shows, Franchises; not back to Home, which is what should show then): the old
        // one stays whole under the new one as it fades in
        val newTop = now.lastOrNull()
        if (top != null && top in gone && newTop != null && newTop !in was && top.screen.isTab() && top.screen !is Screen.Home &&
            newTop.screen.isTab() && newTop.screen !is Screen.Home) hosts[top]?.takeIf { it.exiting }?.under = hosts[newTop]
        before[0] = now
    }
    // what's built, bottom to top: the stack (a tab left for another just under the new one), then the pages going out
    val heldUnder = hosts.filter { it.value.exiting && it.value.under != null }.keys
    val built = keep.dropLast(1) + heldUnder + keep.takeLast(1) + hosts.filter { it.value.exiting && it.value.under == null }.keys
    hosts.keys.retainAll(built.toSet())
    val cardsUp = arrivals.isNotEmpty() || episodes.isNotEmpty() || choices.isNotEmpty() || asking.isNotEmpty() || disk?.let { it.low && diskLater != it.paused } == true
    Box(
        Modifier.fillMaxSize().background(Jb.bg)
            // Home blurs behind the film popup (a slow device keeps it sharp, under the popup's dimming only)
            .then(if (infoPopup != null && !app.sykino.client.ui.DrawSpeed.slow) Modifier.blur(20.dp) else Modifier)
            // not drawn while the start animation hides it all (it was painted underneath on every frame)
            .drawWithContent { if (!(splash && app.sykino.client.ui.Intro.covering)) drawContent() }
            // "Updated to …" goes away at a click anywhere in the app, as well as at Got it; the click
            // still does what it would (it's only watched on its way down, never taken). Only once it has been on screen
            // a few seconds: a PC's first click (to bring the window forward, or during the opening) closed it unseen

            .pointerInput(updates.justUpdated != null) {
                if (updates.justUpdated == null) return@pointerInput
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                        val seen = updates.updatedShownAt > 0 && nowMs() - updates.updatedShownAt > 3000
                        if (e.type == androidx.compose.ui.input.pointer.PointerEventType.Press && seen) updates.justUpdated = null
                    }
                }
            }
            // the corner cards (ready, approved, new episodes, requests, the drive) go at a tap anywhere outside them,
            // as with their ×; the bell keeps what they said, and the tap still does what it would
            .pointerInput(cardsUp) {
                if (!cardsUp) return@pointerInput
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                        if (e.type == androidx.compose.ui.input.pointer.PointerEventType.Press) {
                            saw(arrivals.flatMap { it.stamps } + episodes.flatMap { it.stamps } + choices.map { it.stamp }, app.sykino.client.data.BellSync.Seen.Said)
                            choices.clear(); arrivals.clear(); episodes.clear(); asking.clear()
                            disk?.takeIf { it.low }?.let { diskLater = it.paused }
                        }
                    }
                }
            },
    ) {
    // The tabs (Movies, Shows, Franchises, Search) share one background, the soft colours behind them, which stays
    // put while one tab is left for another: only what's on the tabs crossfades over it. Each tab used to bring its
    // own dark background and fade in whole, which dimmed the tab under it halfway through (a dark blink on every
    // switch). It comes in with the first tab opened from Home and goes only when Home is back.
    fun Screen.sharesBackdrop() = isTab() && this !is Screen.Home
    val firstTab = built.indexOfFirst { it.screen.sharesBackdrop() }
    for ((index, page) in built.withIndex()) {
    if (index == firstTab) key("tab-backdrop") {
        val tabs = built.filter { it.screen.sharesBackdrop() }
        val over = built.getOrNull(built.indexOfLast { it.screen.sharesBackdrop() } + 1)
        Box(Modifier.fillMaxSize()
            // not drawn while a page above the tabs covers them (a film's page), still there for the way back
            .drawWithContent {
                val a = over?.let { hosts[it] }
                if (a == null || a.exiting || a.appear.value < 1f) drawContent()
            }
            .graphicsLayer {
                // as strong as the most present tab: a tab coming in from Home brings it, the last one leaving takes it
                alpha = tabs.maxOfOrNull { t ->
                    val th = hosts[t]
                    when { th == null -> 0f; th.exiting && th.under != null -> 1f; th.exiting -> 1f - th.gone.value; else -> th.appear.value }
                } ?: 0f
            }) { app.sykino.client.ui.SearchAmbient() }
    }
    key(page) {
        val h = hosts.getOrPut(page) { HostedPage(enter = false, dir = 0) }
        val s = page.screen
        val above = built.getOrNull(index + 1)?.let { hosts[it] }
        // (under the language picker of the very first start, no page is: the remote's start on it would be used up unseen)
        val onTop = !h.exiting && page == now.last() && !languageShown
        val ms = fadeMs(s)
        // the fade and glide run on the page's own clock, from the frame after its first one is drawn (still invisible):
        // timed from the tap instead, a page that took longer to build than that (a slower phone, a TV) showed up
        // already half faded in, with a jump
        LaunchedEffect(Unit) {
            if (h.appear.value < 1f) {
                androidx.compose.runtime.withFrameNanos { }
                h.appear.animateTo(1f, tween(if (h.dir != 0) maxOf(ms, 420) else ms, easing = if (h.dir != 0) CubicBezierEasing(0.2f, 0.8f, 0.3f, 1f) else FastOutSlowInEasing))
            }
        }
        if (h.exiting) LaunchedEffect(Unit) {
            // a tab left for another: whole until the new one is fully in, then gone at once (it's covered by then)
            h.under?.let { next ->
                androidx.compose.runtime.snapshotFlow { next.appear.value }.first { it >= 1f }
                hosts.remove(page)
                exitsDone++
                return@LaunchedEffect
            }
            // going back glides out to the right, a step from the player or between tabs only fades
            val glide = s !is Screen.Player && !perf && !app.sykino.client.ui.DrawSpeed.slow && !(s.isTab() && now.last().screen.isTab())
            h.dir = if (glide) -1 else 0
            h.gone.animateTo(1f, tween(if (glide) maxOf(ms, 360) else ms, easing = FastOutSlowInEasing))
            hosts.remove(page)
            exitsDone++
        }
        // whether it's drawn at all and whether it's solid, as yes/no that change only when the answer does: read as the
        // fade's progress itself, inside the page's layer, every step of a fade counted as the page changing, so the
        // page fading out and the one held still underneath were painted afresh on every frame instead of reused
        // (a tab held whole above it, under the new one, covers it: not drawn)
        val seen by remember(above) { androidx.compose.runtime.derivedStateOf { h.appear.value > 0f && (above == null || (above.exiting && above.under == null) || above.appear.value < 1f) } }
        val solid by remember { androidx.compose.runtime.derivedStateOf { h.appear.value < 1f || h.gone.value > 0f } }
        val pageFocus = remember { androidx.compose.ui.focus.FocusRequester() }
        var pageHasFocus by remember { mutableStateOf(false) }
        val pageModifier = Modifier.fillMaxSize()
            // not drawn once the page above covers it, still built (see above)
            .drawWithContent { if (seen) drawContent() }
            .graphicsLayer {
                val k = h.appear.value; val out = h.gone.value
                // the fade reaches its end before the glide does (a fade that lags reads as a pop)
                alpha = (if (h.dir > 0) (k * 1.4f).coerceAtMost(1f) else k) * (1f - (out * 1.4f).coerceAtMost(1f)) *
                    // a tab left for another goes as the new one comes (both lie on the background they share)
                    (h.under?.let { 1f - it.appear.value } ?: 1f)
                val move = if (h.dir > 0) 1f - k else if (h.dir < 0) -out else 0f
                if (move != 0f) { translationX = move * size.width / 16f; val sc = 1f - 0.015f * kotlin.math.abs(move); scaleX = sc; scaleY = sc }
                // a page that holds still while it's seen (under the one fading in, or fading out itself) is drawn once
                // into a layer that each frame then only places: a fade then repaints just the page coming in
                compositingStrategy = if (h.exiting || !onTop) androidx.compose.ui.graphics.CompositingStrategy.Offscreen
                    else if (wholeFade) androidx.compose.ui.graphics.CompositingStrategy.Auto
                    else androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha
            }
            // every page is solid while it fades in or out, so the one underneath doesn't show through it (the player's
            // picture is a hole in the window that must stay clear); once in, the same colour is already underneath
            // (nor a tab: the background the tabs share is what's solid under it)
            .then(if (s is Screen.Player || s.sharesBackdrop()) Modifier else Modifier.drawBehind { if (solid) drawRect(Jb.bg) })
            // the remote can't wander into a page under the top one (back on top, the page puts it where it was itself)
            .focusProperties { onEnter = { if (!onTop) cancelFocusChange() } }
            .focusRequester(pageFocus)
            .onFocusChanged { pageHasFocus = it.hasFocus }
            .focusGroup()
            // nor can a click or tap reach it through the top one, nor a screen reader (TalkBack) read it out
            .then(if (onTop) Modifier else Modifier.pointerInput(Unit) {
                awaitPointerEventScope { while (true) awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial).changes.forEach { it.consume() } }
            }.clearAndSetSemantics { })
        // a TV page that set no start of its own still gets the remote: left on the page underneath, the arrows moved nothing that shows
        if (platform.isTv) LaunchedEffect(onTop) {
            if (!onTop) return@LaunchedEffect
            kotlinx.coroutines.delay(450)
            if (!pageHasFocus) runCatching { pageFocus.requestFocus() }
        }
        val topState = remember { mutableStateOf(onTop) }
        androidx.compose.runtime.SideEffect { topState.value = onTop }
        Box(pageModifier) {
        CompositionLocalProvider(app.sykino.client.ui.LocalPageLeaving provides h.exiting, app.sykino.client.ui.LocalPageOnTop provides onTop,
            app.sykino.client.ui.LocalSharedAmbient provides s.sharesBackdrop(),
            app.sykino.client.ui.LocalPageTop provides topState) {
        when (s) {
            Screen.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Spinner() }
            Screen.Server -> ServerScreen(api, finder, onConnected = { reset(Screen.Login) }, onHelp = { go(Screen.ServerHelp) },
                onSetUp = { go(Screen.SetupWizard(it)) },
                onGetJellyfin = { go(if (platform.serverInstaller != null) Screen.SetupWizard() else Screen.GetJellyfin) },
                firstTime = !settings.firstFindShown, onFirstShown = { settings.firstFindShown = true })
            Screen.GetJellyfin -> app.sykino.client.ui.GetJellyfinScreen(onBack = ::back)
            is Screen.SetupWizard -> app.sykino.client.ui.SetupWizard(api, s.server,
                onDone = { scope.launch { api.refreshAdmin() }; reset(Screen.Home) },
                onHaveOne = { if (stack.size > 1) back() else reset(Screen.Server) },
                onUseServer = { info -> session.setServer(info.address, info.name, info.id); reset(Screen.Login) },
                onBack = { if (stack.size > 1) back() else reset(Screen.Server) })
            Screen.ServerHelp -> app.sykino.client.ui.ServerHelpScreen(onBack = ::back)
            // afresh for another server: it stays open under the server list, and kept the last one's profiles and posters
            Screen.Login -> key(session.serverUrl.isEmpty(), session.serverId.ifEmpty { session.serverUrl }) {
                LoginScreen(api, onSignedIn = { reset(Screen.Home) }, onChangeServer = { go(Screen.Servers) })
            }
            Screen.Servers -> ManageServersScreen(api,
                onSwitched = { reset(Screen.Login) },
                onFindMore = { reset(Screen.Server) },
                onBack = { if (session.serverUrl.isEmpty()) reset(Screen.Server) else back() },
                onHelp = { go(Screen.ServerHelp) })
            Screen.Home -> if (offline && platform.downloads != null) app.sykino.client.ui.OfflineHome(
                api, onPlay = { go(Screen.Player(it)) }, onSection = ::section, onSettings = { go(Screen.Settings) }, onSwitchProfile = ::leave,
            ) else HomeScreen(
                api, home, updates,
                onPlay = { go(Screen.Player(it, fromStart = !it.resumable)) },
                onOpen = { go(Screen.Details(it)) },
                onInfo = { infoPopup = it },
                onGenre = { go(Screen.Browse(Section.Movies, it)) },
                onSection = ::section,
                onSettings = { go(Screen.Settings) },
                onSignOut = ::leave,
            )
            is Screen.Browse -> if (s.section == Section.Franchises) FranchisesScreen(
                api, onSection = ::section, onOpen = { go(Screen.FranchiseOpen(it)) },
                onSettings = { go(Screen.Settings) },
                onSwitchProfile = ::leave,
                // kept by the page itself too: as it fades out after leaving the stack it still shows what it had
                memory = remember { franchisesMemory ?: app.sykino.client.ui.FranchisesMemory().also { franchisesMemory = it } },
            ) else BrowseScreen(
                api, settings, s.section, s.genre, onSection = ::section, onOpen = { go(Screen.Details(it)) },
                onSettings = { go(Screen.Settings) },
                onSwitchProfile = ::leave,
                onBack = { if (s.genre != null) back() else section(Section.Home) },
                onPlay = { go(Screen.Player(it)) },
                // kept by the page itself too: as it fades out after leaving the stack it still shows what it
                // had (it was blank for a moment going back to Home)
                memory = remember(s) { browseMemory.getOrPut(s) { app.sykino.client.ui.BrowseMemory(
                    app.sykino.client.data.Filter(genre = s.genre, favorites = s.section == Section.Favorites)) } },
            )
            is Screen.Details -> FilmPage(s.item, ::back)
            // once it's here, its real page takes this one's place
            is Screen.Wanted -> app.sykino.client.ui.WantedScreen(s.find, onOpen = { stack[stack.lastIndex] = Screen.Details(it) }, onBack = ::back,
                onPerson = { p, photo -> go(Screen.People(p, photo)) })
            is Screen.FranchiseOpen -> FranchisePage(api, s.franchise, onOpen = { go(Screen.Details(it)) }, onBack = ::back)
            Screen.Profile -> ProfileScreen(api, onLogout = ::leave, onOpen = { go(Screen.Details(it)) }, onBack = ::back)
            is Screen.People -> PersonScreen(api, s.person, settings.showTitles, onOpen = { go(Screen.Details(it)) }, onBack = ::back, photo = s.photo,
                onWanted = { go(Screen.Wanted(it)) })
            Screen.About -> app.sykino.client.ui.AboutScreen(api, updates, onChangeServer = { go(Screen.Servers) }, onBack = ::back)
            Screen.Admin -> app.sykino.client.ui.AdminScreen(api, onBack = ::back)
            Screen.Playlists -> app.sykino.client.ui.PlaylistsScreen(api, onOpen = { go(Screen.PlaylistOpen(it)) }, onBack = ::back)
            Screen.History -> app.sykino.client.ui.HistoryScreen(api, onOpen = { go(Screen.Details(it)) }, onBack = ::back)
            is Screen.PlaylistOpen -> app.sykino.client.ui.PlaylistScreen(api, s.playlist, onPlay = { list, from ->
                // the rest of the playlist follows, in its order
                app.sykino.client.data.PlayQueue.start(list.dropWhile { it.id != from.id })
                go(Screen.Player(from, fromStart = from.played))
            }, onBack = ::back)
            Screen.Settings -> SettingsScreen(api, settings, onBack = ::back)
            Screen.Cast -> shownCast?.let { c ->
                app.sykino.client.ui.CastRemote(api, c, settings.skipSeconds * 1000L, onBack = ::back,
                    onPlayHere = { item, at -> stack[stack.lastIndex] = Screen.Player(item.copy(positionTicks = at * 10_000, played = false)) })
            }
            is Screen.Player -> platform.Player(api, settings, s.item, s.fromStart, s.sourceId, onClose = {
                // leaving the player leaves the room too
                if (syncPlay.room != null) scope.launch { syncPlay.leave() }
                app.sykino.client.data.PlayQueue.clear()
                back()
            })
        }
        }
    }
    }
    }
    }
    androidx.compose.animation.AnimatedVisibility(notice != null, enter = fadeIn(), exit = fadeOut(),
        modifier = Modifier.fillMaxSize().safeDrawingPadding()) {
        Box(Modifier.fillMaxSize().padding(bottom = if (offline) 84.dp else 40.dp), contentAlignment = Alignment.BottomCenter) {
            app.sykino.client.ui.Text(notice.orEmpty(), color = app.sykino.client.ui.Jb.text, fontSize = 15.sp,
                modifier = Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(50))
                    .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.8f)).padding(horizontal = 20.dp, vertical = 12.dp))
        }
    }
    androidx.compose.animation.AnimatedVisibility(api.resting != null, enter = fadeIn(tween(if (perf) 0 else 900)), exit = fadeOut(tween(if (perf) 0 else 700))) {
        // the last one stays while it fades out
        val rest = remember { mutableStateOf(api.resting) }.apply { api.resting?.let { value = it } }.value
        if (rest != null) app.sykino.client.ui.RestScreen(rest, api, updates, onSwitchProfile = {
            if (rest.signedIn) signOut() else api.resting = null
        })
    }
    // a film playing on a TV: a small bar to get back to its remote
    val casting = app.sykino.client.cast.Casting.session
    if (!splash && casting != null && stack.last() !is Screen.Cast && stack.last() !is Screen.Player && signedIn)
        Box(Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp), contentAlignment = Alignment.BottomCenter) {
            app.sykino.client.ui.CastBar(api, casting, onOpen = { go(Screen.Cast) })
        }
    // (over the casting bar when there is one, and not over a film)
    // the server was switched off on this very PC (Health's Stop everything): the sign starts it again, before signing in too
    val thisPc = platform.thisPc
    val pcOff by androidx.compose.runtime.produceState(false, thisPc?.off, session.serverUrl) {
        value = thisPc?.off == true && (session.serverUrl.isEmpty() || thisPc.isHere(session.serverUrl))
    }
    androidx.compose.animation.AnimatedVisibility((if (signedIn) offline else pcOff) && !splash && stack.last() !is Screen.Player && stack.last() !is Screen.Cast,
        enter = fadeIn(), exit = fadeOut(), modifier = Modifier.fillMaxSize().safeDrawingPadding()) {
        Box(Modifier.fillMaxSize().padding(bottom = if (casting != null) 92.dp else 16.dp), contentAlignment = Alignment.BottomCenter) { app.sykino.client.ui.OfflineSign(off = thisPc?.takeIf { pcOff }) }
    }
    // Home's ⓘ: the film's page as a popup over Home (only while Home is the page on top)
    if (stack.last() !is Screen.Home) infoPopup = null
    // the banner holds still while a film card is open over it
    home.held = infoPopup != null
    infoPopup?.let { film ->
        app.sykino.client.ui.FilmPopup(api, film,
            onPlay = { infoPopup = null; go(Screen.Player(it, fromStart = !it.resumable)) },
            onFullPage = { infoPopup = null; go(Screen.Details(it)) },
            onClose = { infoPopup = null })
    }
    // Cast pressed: the TVs to pick from
    val onCast: (app.sykino.client.cast.CastSession) -> Unit = { c ->
        val fromPlayer = app.sykino.client.ui.CastUi.request?.fromPlayer == true
        app.sykino.client.ui.CastUi.request = null
        shownCast = c
        // from the player: the remote takes its place (the player closes and reports where it stopped)
        if (fromPlayer && stack.last() is Screen.Player) stack[stack.lastIndex] = Screen.Cast else go(Screen.Cast)
    }
    androidx.compose.runtime.SideEffect { app.sykino.client.ui.CastUi.onCast = onCast }
    app.sykino.client.ui.CastUi.request?.takeIf { !(it.fromPlayer && app.sykino.client.ui.CastUi.shownByPlayer) }?.let { req ->
        app.sykino.client.ui.CastPicker(api, req, onCast = onCast, onDismiss = { app.sykino.client.ui.CastUi.request = null })
    }
    app.sykino.client.ui.MessagePopup(message, onDone = { message = null })
    // a TV asking to be signed in: this profile's phones hear it on the Wi-Fi while Sykino is open
    LaunchedEffect(signedIn, session.userId, AppVisibility.visible) {
        if (!signedIn || platform.isTv || !AppVisibility.visible || test != null) return@LaunchedEffect
        platform.listenForTvs { a -> if (a.userId == session.userId && a.serverId == session.serverId) app.sykino.client.data.TvAsks.heard(a) }
    }
    if (signedIn) app.sykino.client.ui.TvAskPopup(api) { notice = it }
    if (signedIn && app.sykino.client.data.TvAsks.signingIn) app.sykino.client.ui.SignInTv(
        onScanned = { a -> app.sykino.client.data.TvAsks.signingIn = false; app.sykino.client.data.TvAsks.heard(a) },
        onDismiss = { app.sykino.client.data.TvAsks.signingIn = false })
    // Fix on Home's health light, for the drive
    LaunchedEffect(app.sykino.client.data.HealthLight.freeUp) {
        if (app.sykino.client.data.HealthLight.freeUp) { app.sykino.client.data.HealthLight.freeUp = false; freeingUp = true }
    }
    app.sykino.client.ui.HealthAsk()
    LaunchedEffect(Unit) { app.sykino.client.ui.NotifyAsk.load(platform.prefs("settings")) }
    app.sykino.client.ui.NotifyAsk.why?.let { why ->
        app.sykino.client.ui.RailDialog("Get notifications on this phone?", "Yes, tell me",
            detail = "${app.sykino.client.ui.Words.tr(why)} Your phone asks next: tap Allow.",
            onConfirm = { app.sykino.client.ui.NotifyAsk.why = null; platform.askNotifications() },
            onDismiss = { app.sykino.client.ui.NotifyAsk.later(platform.prefs("settings")) })
    }
    if (leavingDue.isNotEmpty() && !freeingUp && stack.last() is Screen.Home) app.sykino.client.ui.LeavingDue(api, leavingDue) { said ->
        if (said == null) leavingLater = true
        leavingDue = emptyList()
        said?.let { notice = it }
    }
    if (freeingUp) app.sykino.client.ui.FreeUpSpace(api) { said ->
        freeingUp = false
        said?.let { notice = it }
        scope.launch { disk = runCatching { diskGuard.look(api) }.getOrNull() }
    }
    if (!splash) Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.BottomEnd) {
        app.sykino.client.ui.UpdatedCard(updates, Modifier.padding(20.dp))
        // one at a time, and not over a film that's playing
        val arrival = arrivals.firstOrNull()?.takeIf { stack.last() !is Screen.Player && updates.justUpdated == null }
        // two or more of a kind (ready, or approved) come as one card, not one after another
        val pile = arrival?.let { a -> arrivals.filter { it.kind == a.kind } }?.takeIf { it.size >= 2 }
        androidx.compose.animation.AnimatedVisibility(arrival != null && pile == null, enter = fadeIn(), exit = fadeOut()) {
            val shown = remember { mutableStateOf(arrival) }.apply { arrival?.let { value = it } }.value
            if (shown != null) app.sykino.client.ui.ArrivalCard(shown, onWatch = {
                arrivals.remove(shown)
                app.sykino.client.data.Inbox.readKept(inboxPrefs, inboxOwner, "ready:" + shown.request.id)
                scope.launch { openRequest(api, shown.request)?.let { go(Screen.Details(it)) } }
            }, onClose = { saw(shown.stamps); arrivals.remove(shown) }, modifier = Modifier.padding(20.dp))
        }
        androidx.compose.animation.AnimatedVisibility(pile != null, enter = fadeIn(), exit = fadeOut()) {
            val shown = remember { mutableStateOf(pile) }.apply { pile?.let { value = it } }.value
            if (shown != null) {
                val ready = shown.first().ready
                val kind = shown.first().kind
                fun watch(i: Int) {
                    val r = shown.getOrNull(i)?.request ?: return
                    arrivals.removeAll { it.request.id == r.id }
                    app.sykino.client.data.Inbox.readKept(inboxPrefs, inboxOwner, "ready:" + r.id)
                    scope.launch { openRequest(api, r)?.let { go(Screen.Details(it)) } }
                }
                fun done() { saw(arrivals.filter { it.kind == kind }.flatMap { it.stamps }); arrivals.removeAll { it.kind == kind } }
                app.sykino.client.ui.PileCard(
                    eyebrow = when (kind) { 2 -> "${shown.size} CAN'T COME YET"; 1 -> "${shown.size} READY TO WATCH"; else -> "${shown.size} APPROVED" },
                    eyebrowColor = when (kind) { 2 -> androidx.compose.ui.graphics.Color(0xFFE6B36B); 1 -> app.sykino.client.ui.Jb.accent; else -> androidx.compose.ui.graphics.Color(0xFF8FB5E6) },
                    posters = shown.map { it.request.poster },
                    title = app.sykino.client.ui.namesInWords(shown.map { it.request.title.ifBlank { "Your request" } }),
                    line = when (kind) {
                        2 -> "Not found or not out yet. Sykino keeps looking and tells you when they're here."
                        1 -> "In your library now. Tap a poster to watch it."
                        else -> "Downloading. You'll hear when they're ready."
                    },
                    onPoster = if (kind == 1) ::watch else null, key = shown.size to kind,
                    onDismiss = ::done,
                    buttons = { main ->
                        if (kind == 1) {
                            app.sykino.client.ui.JbButton("Later", ::done)
                            app.sykino.client.ui.JbButton("Watch the first", { watch(0) }, primary = true, modifier = main)
                        } else app.sykino.client.ui.JbButton("OK", ::done, primary = true, modifier = main)
                    }, modifier = Modifier.padding(20.dp))
            }
        }
        // a new episode of a show they follow, when there's no arrival to show; two or more shows at once in one card
        val episode = episodes.firstOrNull()?.takeIf { arrival == null && stack.last() !is Screen.Player && updates.justUpdated == null }
        val episodePile = episodes.toList().takeIf { episode != null && it.size >= 2 }
        fun watchEpisode(n: app.sykino.client.data.EpisodeCheck.News) {
            episodes.remove(n)
            app.sykino.client.data.Inbox.readKept(inboxPrefs, inboxOwner, n.stamp)
            // just out and not on the server: its page to ask for it
            if (n.release != null) app.sykino.client.ui.Arrivals.open = n.release else go(Screen.Details(n.first))
        }
        androidx.compose.animation.AnimatedVisibility(episode != null && episodePile == null, enter = fadeIn(), exit = fadeOut()) {
            val shown = remember { mutableStateOf(episode) }.apply { episode?.let { value = it } }.value
            if (shown != null) app.sykino.client.ui.EpisodeCard(shown, onWatch = { watchEpisode(shown) },
                onClose = { saw(shown.stamps); episodes.remove(shown) }, modifier = Modifier.padding(20.dp))
        }
        androidx.compose.animation.AnimatedVisibility(episodePile != null, enter = fadeIn(), exit = fadeOut()) {
            val shown = remember { mutableStateOf(episodePile) }.apply { episodePile?.let { value = it } }.value
            if (shown != null) app.sykino.client.ui.PileCard(
                eyebrow = if (shown.any { it.film }) "NEW FOR YOU" else "NEW EPISODES", eyebrowColor = app.sykino.client.ui.Jb.accent,
                posters = shown.map { it.poster },
                title = app.sykino.client.ui.namesInWords(shown.map { it.series }),
                line = if (shown.any { it.film }) "New films and episodes are in. Tap a poster to watch." else "New episodes are in. Tap a poster to watch.",
                onPoster = { i -> shown.getOrNull(i)?.let(::watchEpisode) }, key = "ep" + shown.size,
                onDismiss = { saw(episodes.flatMap { it.stamps }); episodes.clear() },
                buttons = { main ->
                    app.sykino.client.ui.JbButton("Later", { saw(episodes.flatMap { it.stamps }); episodes.clear() })
                    app.sykino.client.ui.JbButton("Watch the first", { watchEpisode(shown.first()) }, primary = true, modifier = main)
                }, modifier = Modifier.padding(20.dp))
        }
        // a request waiting for the admin's yes, when there's no arrival or episode to show
        val ask = asking.firstOrNull()?.takeIf { arrival == null && episode == null && stack.last() !is Screen.Player && updates.justUpdated == null }
        // a film to choose a copy of, when nothing above is showing
        val choice = choices.firstOrNull()?.takeIf { arrival == null && episode == null && ask == null && stack.last() !is Screen.Player && updates.justUpdated == null }
        androidx.compose.animation.AnimatedVisibility(choice != null, enter = fadeIn(), exit = fadeOut()) {
            val shown = remember { mutableStateOf(choice) }.apply { choice?.let { value = it } }.value
            if (shown != null) app.sykino.client.ui.ChoiceCard(shown, onChoose = { saw(listOf(shown.stamp)); choices.remove(shown); app.sykino.client.ui.Arrivals.open = shown.open },
                onClose = { saw(listOf(shown.stamp)); choices.remove(shown) }, modifier = Modifier.padding(20.dp))
        }
        // the films' drive nearly full (admins), when nothing else is showing
        val diskNow = disk?.takeIf { it.low && diskLater != it.paused && arrival == null && episode == null && ask == null && choices.isEmpty() && stack.last() !is Screen.Player && updates.justUpdated == null }
        androidx.compose.animation.AnimatedVisibility(diskNow != null, enter = fadeIn(), exit = fadeOut()) {
            val shown = remember { mutableStateOf(diskNow) }.apply { diskNow?.let { value = it } }.value
            if (shown != null) app.sykino.client.ui.DiskCard(shown, onFreeUp = { freeingUp = true },
                onKeepGoing = { scope.launch { runCatching { api.setKeepDownloading(true) }
                    disk = runCatching { diskGuard.look(api) }.getOrNull(); notice = "Downloads carry on" } },
                onLater = { diskLater = shown.paused }, modifier = Modifier.padding(20.dp))
        }
        // two or more waiting: one card for them all, opening the Requests page where each gets its own yes
        val askPile = asking.toList().takeIf { ask != null && it.size >= 2 }
        androidx.compose.animation.AnimatedVisibility(askPile != null, enter = fadeIn(), exit = fadeOut()) {
            val shown = remember { mutableStateOf(askPile) }.apply { askPile?.let { value = it } }.value
            if (shown != null) app.sykino.client.ui.PileCard(
                eyebrow = "${shown.size} REQUESTS",
                eyebrowColor = app.sykino.client.ui.Jb.accent,
                posters = shown.map { it.poster },
                title = app.sykino.client.ui.namesInWords(shown.map { it.title.ifBlank { if (it.tv) "A show" else "A film" } }),
                line = app.sykino.client.ui.namesInWords(shown.map { it.who.ifBlank { "Someone" } }) + " would like " +
                    (if (shown.all { it.tv }) "these shows." else if (shown.none { it.tv }) "these films." else "these.") +
                    (disk?.takeIf { it.low }?.let { " Only ${app.sykino.client.data.sizeWords(it.free)} left on the films' drive." } ?: ""),
                key = shown.size, onDismiss = { asking.clear() },
                buttons = { main ->
                    app.sykino.client.ui.JbButton("Later", { asking.clear() })
                    app.sykino.client.ui.JbButton("See them", {
                        asking.clear()
                        app.sykino.client.ui.AdminStart.tab = 5; app.sykino.client.ui.AdminStart.automationTab = "Requests"
                        go(Screen.Admin)
                    }, primary = true, modifier = main)
                }, modifier = Modifier.padding(20.dp))
        }
        androidx.compose.animation.AnimatedVisibility(ask != null && askPile == null, enter = fadeIn(), exit = fadeOut()) {
            val shown = remember { mutableStateOf(ask) }.apply { ask?.let { value = it } }.value
            if (shown != null) app.sykino.client.ui.AskCard(shown, onAnswer = { yes ->
                asking.remove(shown)
                scope.launch {
                    val problem = api.answerRequest(shown.id, yes)
                    notice = problem?.let { "Couldn't: $it" } ?: if (yes) "${shown.title.ifBlank { "It" }} is on its way" else "Said no to ${shown.title}"
                }
            }, onLater = { asking.remove(shown) }, modifier = Modifier.padding(20.dp), lowSpace = disk?.takeIf { it.low }?.free)
        }
    }
    // a TV left alone: its own films over everything, until a button is pressed
    if (platform.isTv) app.sykino.client.ui.ScreensaverHost(api, settings.screensaver,
        allowed = signedIn && !splash && api.resting == null && stack.last() !is Screen.Player && test == null)
    TourProbe.Frames()
    // the very first screen: the language (the device's own one picked already)
    if (languageShown && !splash) app.sykino.client.ui.LanguageFirst(settings.language) { l ->
        settings.language = l; settings.languageChosen = true; languageShown = false
    }
    // the opening can never hold the app: if it hasn't ended by itself (a step stuck, a device too busy to draw it), it
    // goes after a set time on the plain clock (not the drawing's), with the app shown as it is
    if (splash) LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(if (firstRun) 12_000L else 8_000L)
        if (splash) { app.sykino.client.ui.Intro.playing = false; app.sykino.client.ui.Intro.covering = false; splash = false }
    }
    // the same opening on every device, Beautify on or off; a device that drew slowly last time only gets fewer stars
    // in it. Fixed at the start, so it never switches midway
    val lightIntro = remember { app.sykino.client.ui.DrawSpeed.slow }
    if (splash) Splash(light = lightIntro, holdMs = if (firstRun) 5000 else 0,
        caption = if (firstRun) "Looking for your Jellyfin server…" else null) { splash = false; if (TourProbe.on) TourProbe.report("intro", 3000) }
    }
}

/** The film or show behind [r] on the server: by the id Seerr knows, else by its name. */
private suspend fun openRequest(api: app.sykino.client.data.Jellyfin, r: app.sykino.client.data.FilmRequest): app.sykino.client.data.Item? =
    r.jellyfinId?.let { runCatching { api.item(it) }.getOrNull() }
        ?: r.title.substringBefore(" \u00b7 ").let { name ->
            // a show asked for by season is named "Lupin · Seasons 1, 2" here: the show's own name is what's searched
            runCatching { api.library(if (r.tv) "Series" else "Movie", 0, term = name, limit = 5).first.firstOrNull { it.name.equals(name, true) } }.getOrNull()
        }

/** One page in the stack, built (see SykinoApp): how far it has faded in, and out once it's leaving. */
internal class HostedPage(enter: Boolean, dir: Int) {
    val appear = androidx.compose.animation.core.Animatable(if (enter) 0f else 1f)
    val gone = androidx.compose.animation.core.Animatable(0f)
    /** 1 glides in from the right, -1 glides out to the right (going back), 0 only fades */
    var dir by androidx.compose.runtime.mutableIntStateOf(dir)
    /** left the stack, fading out on top of the page below (watched: the page below starts drawing again then) */
    var exiting by androidx.compose.runtime.mutableStateOf(false)
    /**
     * Left for another tab (Movies to Shows): stays whole under the new page, not fading, until that one has fully
     * appeared ([under] is its host), so what's beneath both (Home's picture) never shows through for a moment.
     */
    var under by androidx.compose.runtime.mutableStateOf<HostedPage?>(null)
}
