// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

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
import app.sykino.client.data.markOldFeatureSwitches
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
    data object Downloads : Screen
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
            api.logout()
            api.resting = null
            home.rows = null; home.featured = null; home.genres = null; home.loaded = null; home.lastFocus = null
            reset(Screen.Login)
        }
    }
    fun section(s: Section) {
        while (stack.size > 1 && stack.last() !is Screen.Home) stack.removeAt(stack.lastIndex)
        if (s != Section.Home) go(Screen.Browse(s))
    }
    fun home() { while (stack.size > 1 && stack.last() !is Screen.Home) stack.removeAt(stack.lastIndex) }
    TestNav.go = ::go; TestNav.back = ::back; TestNav.section = ::section

    // The server got a new address? Find it again by its id; then look for app updates.
    DisposableEffect(Unit) {
        platform.onForeground = { if (session.serverUrl.isNotEmpty()) scope.launch { runCatching { api.learnHomeAddress() }; api.pickAddress(); api.learnTailscale(); platform.downloads?.sync(api) } }
        onDispose { platform.onForeground = null }
    }
    LaunchedEffect(Unit) {
        if (session.serverUrl.isNotEmpty() && test == null) { runCatching { api.learnHomeAddress() }; api.refindServer(platform::multicastLock) }
        if (session.serverUrl.isNotEmpty()) launch { api.learnTailscale(); runCatching { api.shareKids() } }
        if (session.signedIn) api.refreshAdmin()
        // watch progress from downloaded films, made while offline
        if (session.signedIn) platform.downloads?.sync(api)
    }

    // Watch together (Jellyfin SyncPlay)
    val syncPlay = remember { app.sykino.client.data.SyncPlay(api, scope) }

    // Updates: one check when the app opens; the card on the home screen offers Install or Later.
    // Nothing installs or restarts by itself (Settings → Check for updates shows the same card).
    val updatePrefs = remember { platform.prefs("updates") }
    remember { settings.defaultViewModeOnce(platform.isTv || platform.isPc) }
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
        if (platform.canUpdate && session.serverUrl.isNotEmpty() && (test == null || System.getenv("JB_TEST_UPDATES") != null))
            updates.available = runCatching { Updater.check(api, platform.updateChannel, platform.versionCode, beta = platform.beta) }.getOrNull()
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
                        ?.let { syncPlay.startRoom(System.getenv("JB_TEST_ROOM_NAME") ?: "${test.user}'s room · ${it.title}", it, 0) }
                    else for (i in 1..40) {
                        syncPlay.refreshRooms()
                        val r = syncPlay.rooms.firstOrNull()
                        if (r != null) {
                            syncPlay.join(r)
                            // JB_TEST_ROOM_DO="pause@10,seek:60000@15,play@20": room requests at seconds after joining
                            System.getenv("JB_TEST_ROOM_DO")?.split(",")?.forEach { step ->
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
                            println("jb-tour setting $round $i ${System.currentTimeMillis()}"); TourProbe.move(); TourProbe.showSetting?.invoke(i)
                            kotlinx.coroutines.delay(800); TourProbe.report("setting $round $i", 45); kotlinx.coroutines.delay(400)
                        }
                    }
                    println("jb-tour done")
                }
                else if (TourProbe.on) {
                    println("jb-tour start ${System.currentTimeMillis()}")
                    kotlinx.coroutines.delay(10_000)
                    val film = api.homeRows().flatMap { it.items }.first { it.type == "Movie" }
                    // JB_TOUR_ROUNDS=3: round again, to tell a page's first opening from every opening; JB_TOUR_ONLY=film,movies: just those
                    val only = System.getenv("JB_TOUR_ONLY")?.split(",")
                    // JB_TOUR_ONLY=idle: Home left alone for 25 s (the banner turns), every slow frame counted
                    if (only?.contains("idle") == true) {
                        TourProbe.move(); kotlinx.coroutines.delay(25_000); TourProbe.report("idle home", 100_000)
                    }
                    repeat(System.getenv("JB_TOUR_ROUNDS")?.toIntOrNull() ?: 1) { round ->
                    if (round > 0) println("jb-tour round ${round + 1}")
                    for ((name, open) in listOf<Pair<String, () -> Unit>>("film" to { go(Screen.Details(film)) }, "settings" to { go(Screen.Settings) },
                            "profile" to { go(Screen.Profile) }, "movies" to { section(Section.Movies) }).filter { only == null || it.first in only }) {
                        // JB_TOUR_AHEAD=1: the film's page fetched ahead first, as with the mouse resting on its poster
                        if (name == "film" && System.getenv("JB_TOUR_AHEAD") != null) { api.ahead(film); kotlinx.coroutines.delay(300) }
                        println("jb-tour open $name ${System.currentTimeMillis()}"); TourProbe.move(); open(); kotlinx.coroutines.delay(1200)
                        TourProbe.report("open $name"); kotlinx.coroutines.delay(1300)
                        println("jb-tour back $name ${System.currentTimeMillis()}"); TourProbe.move(); if (name == "movies") section(Section.Home) else back()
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
                    "profiles" -> reset(Screen.Login)
                    "admin" -> go(Screen.Admin)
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
    app.sykino.client.cast.Casting.skipMs = settings.skipSeconds * 1000L
    remember { app.sykino.client.cast.TvRemote.setUp(platform.prefs("tvRemote"), platform.beta) }
    remember { app.sykino.client.cast.TvMemory.prefs = platform.prefs("castTvs") }
    app.sykino.client.cast.Casting.look = {
        org.json.JSONObject().put("size", settings.subPercent).put("lift", settings.subLift).put("box", settings.subBackground).put("hush", settings.hush)
    }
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
    // everyone's smiley, for the faces on Server admin and in watch parties
    LaunchedEffect(signedIn, session.serverId) {
        if (signedIn) api.publicUsers().takeIf { it.isNotEmpty() }?.let { u -> app.sykino.client.ui.GenericAvatars.learn(u.map { it.id to it.name }) }
    }
    // the admin's feature switches for this person
    val features = remember { app.sykino.client.data.Features() }
    LaunchedEffect(signedIn, session.userId) {
        if (!signedIn) return@LaunchedEffect
        api.loadFeatures(features)
        // an admin's app gives switches set before the markers existed their markers, once per server
        if (session.isAdmin && !session.featureMarkersMoved && api.markOldFeatureSwitches()) session.featureMarkersMoved = true
        // and switches every feature on for everyone, once per server
        if (session.isAdmin && !session.everyFeatureOn && api.turnEveryFeatureOn(app.sykino.client.data.Admin(api))) session.everyFeatureOn = true
    }
    // asking for films that aren't on the server yet, as this person
    val requests = remember(session.serverId, session.userId) { app.sykino.client.data.Requests(api) }
    // a short message over everything ("This film isn't available on this profile")
    var notice by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(notice) { if (notice != null) { kotlinx.coroutines.delay(7000); notice = null } }
    // a request of theirs was approved, or is ready to watch: a card here while the app is open, even when the
    // phone already said it (phones notify when it's closed, see ReadyJob, which keeps its own list). Every 20 s while
    // one waits for a yes, once a minute while something of theirs is still on its way, else rarely.
    val ready = remember(session.serverId, session.userId) { app.sykino.client.data.ReadyCheck(platform.prefs("ready"), session.serverId, session.userId) }
    val phone = remember(session.serverId, session.userId) { app.sykino.client.data.ReadyCheck(platform.prefs("ready"), session.serverId, session.userId, "phone") }
    val arrivals = remember { androidx.compose.runtime.mutableStateListOf<app.sykino.client.ui.Arrival>() }
    LaunchedEffect(ready, signedIn, settings.readyAlerts) {
        if (!signedIn || !settings.readyAlerts || test != null) return@LaunchedEffect
        while (true) {
            AppVisibility.awaitVisible()
            val look = runCatching { ready.look(requests.seerr(), requests.known) }.getOrNull()
            if (look != null) {
                // ready supersedes approved; the phone needn't say what the card already did
                val readyIds = look.fresh.map { it.id }.toSet()
                arrivals.removeAll { it.request.id in readyIds }
                // one card per film or show, however many of its seasons came at once
                val shows = look.fresh.map { it.tv to it.tmdbId }.toSet()
                arrivals.removeAll { it.request.tv to it.request.tmdbId in shows }
                arrivals += app.sykino.client.data.ReadyCheck.together(look.approved.filter { it.id !in readyIds }).map { app.sykino.client.ui.Arrival(it, false) } +
                    app.sykino.client.data.ReadyCheck.together(look.fresh).map { app.sykino.client.ui.Arrival(it, true) }
                ready.told(look.fresh); ready.told(look.approved, approved = true)
                phone.told(look.fresh); phone.told(look.approved, approved = true)
                // posters they asked for say approved or on its way without opening the film first
                app.sykino.client.ui.AskedFor.sync(look.mine)
            }
            // soon after a yes while one waits for it; once a minute while one downloads
            kotlinx.coroutines.delay(if (look == null) 600_000L else if (look.asking) 20_000L else if (look.waiting) 60_000L else 300_000L)
        }
    }
    // admins: someone asked for a film. The device's own notification with Yes and No where it has one (phones also
    // look every 15 minutes while Sykino is closed), else a card here; a look every minute while the app is open
    val diskGuard = remember(session.serverId) { app.sykino.client.data.DiskGuard(platform.prefs("ready"), session.serverId) }
    var disk by remember { mutableStateOf<app.sykino.client.data.DiskGuard.State?>(null) }
    // Later: not again until the next start (or until downloads pause)
    var diskLater by remember { mutableStateOf<Boolean?>(null) }
    var freeingUp by remember { mutableStateOf(false) }
    var awakeGone by remember { mutableStateOf(false) }
    var quickConnectChecked by remember { mutableStateOf(false) }
    val asks = remember(session.serverId, session.userId) { app.sykino.client.data.AskCheck(platform.prefs("ready"), session.serverId, session.userId) }
    val asking = remember { androidx.compose.runtime.mutableStateListOf<app.sykino.client.data.FilmRequest>() }
    LaunchedEffect(asks, signedIn, session.isAdmin) {
        app.sykino.client.data.HealthLight.now = null
        if (!signedIn || !session.isAdmin || test != null) return@LaunchedEffect
        while (true) {
            AppVisibility.awaitVisible()
            // nothing while a film plays: the checks wait until it's closed
            while (stack.last() is Screen.Player) kotlinx.coroutines.delay(30_000)
            if (!runCatching { platform.tellAsks(api) }.getOrDefault(false))
                runCatching { asks.fresh(api) }.getOrNull()?.let { fresh ->
                    asking += fresh.filter { f -> asking.none { it.id == f.id } }; asks.told(fresh)
                    // the first request waiting is when a phone that may not notify yet says why it would
                    if (fresh.isNotEmpty() && platform.notificationsBlocked)
                        app.sykino.client.ui.NotifyAsk.ask("When someone asks for a film, this phone tells you, with Yes and No right on the notification.")
                }
            // the films' drive: pauses downloads when it's nearly full, and the card below says so
            disk = runCatching { diskGuard.look(api) }.getOrNull()
            // TVs sign in with a phone through Quick Connect, which a new Jellyfin has off (once per server)
            if (!quickConnectChecked) quickConnectChecked = runCatching { api.switchQuickConnectOn() }.isSuccess
            // Keep server awake is gone: its Jellyfin key goes too
            if (!awakeGone) awakeGone = runCatching { api.dropAwakeKey() }.isSuccess
            // the dot on Home: the automation's health and the drive, in one light
            app.sykino.client.data.HealthLight.disk = disk
            val keys = runCatching { api.automationKeys() }.getOrNull()
            if (keys == null) app.sykino.client.data.HealthLight.now = null
            else app.sykino.client.data.HealthLight.looked(app.sykino.client.data.HealthLight.of(app.sykino.client.data.Board(keys).health(), disk))
            // a TV looks less often: it's the weakest device, and the admin's phone does the telling
            kotlinx.coroutines.delay(if (platform.isTv) 300_000 else 60_000)
        }
    }
    // a film page asked for from outside (a tap on a phone notification), once signed in
    LaunchedEffect(app.sykino.client.ui.Arrivals.open, signedIn) {
        val id = app.sykino.client.ui.Arrivals.open ?: return@LaunchedEffect
        if (!signedIn) return@LaunchedEffect
        app.sykino.client.ui.Arrivals.open = null
        runCatching { api.item(id) }.getOrNull()?.let { go(Screen.Details(it)) }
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
            if (cur is Screen.Player) stack.removeAt(stack.lastIndex)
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
        LocalSettings provides settings, LocalApi provides api,
        app.sykino.client.ui.LocalGoHome provides (if (stack.size > 2 && stack.any { it is Screen.Home }) ::home else null),
        LocalOpenProfile provides { go(Screen.Profile) }, app.sykino.client.ui.LocalOpenAbout provides { go(Screen.About) }, LocalOpenAdmin provides { go(Screen.Admin) }, LocalSyncPlay provides syncPlay,
        app.sykino.client.ui.LocalOpenDownloads provides { go(Screen.Downloads) },
        app.sykino.client.ui.LocalOpenWanted provides { go(Screen.Wanted(it)) },
        LocalFeatures provides features, app.sykino.client.ui.LocalRequests provides requests) {
    // Going deeper slides in from the right, going back from the left; both with a soft fade.
    // Every move starts a moment after it's asked for: building the new page takes a frame or two
    // longer than usual, and with the move already running those frames were a jump at its start.
    // They now pass while the new page is still invisible
    // How long that is, learnt on this device for each kind of page (PageCost): a fast PC starts sooner, a slow TV
    // box later, so neither waits for nothing nor jumps
    fun waitFor(s: Screen) = PageCost.waitMs(s, if (tv) 90 else 50)
    // how long the new page takes to fade in
    fun fadeMs(s: Screen) = when { perf -> 0; tv -> 260; s is Screen.Player -> 320; else -> 300 }
    // A phone or TV fades by dimming each thing a page draws (cheap for their graphics chips). The PC
    // fades the whole page at once: its drawing doesn't pass that dimming on to the parts of a page
    // with their own layers (pictures, moving parts), which then popped in at full strength
    val wholeFade = platform.isPc
    AnimatedContent(
        Page(screen, stack.size),

        transitionSpec = {
            // The new page fades in over the old one, which stays as it is underneath until it's covered:
            // no dip towards black halfway, and the top bar stays perfectly still between tabs.
            // Going deeper also glides in a little from the right, going back from the left.
            fun Screen.isTab() = this is Screen.Home || (this is Screen.Browse && genre == null)
            val keep = androidx.compose.animation.ExitTransition.KeepUntilTransitionsFinished
            // into and out of the player: only the fade, no glide or zoom. The film's picture is drawn on
            // its own layer that can't move with the page, so moving the page showed it half-placed
            val player = initialState.screen is Screen.Player || targetState.screen is Screen.Player
            val ease = CubicBezierEasing(0.2f, 0.8f, 0.3f, 1f)
            // the fade eases in and out (a fade that starts fast reads as a pop); the glide lands softly
            val wait = waitFor(targetState.screen).also { PageCost.lastWait = it }
            val fade = if (wholeFade) fadeIn(tween(fadeMs(targetState.screen), wait, FastOutSlowInEasing)) else androidx.compose.animation.EnterTransition.None
            // a device whose graphics chip can't keep up (DrawSpeed) fades only, without the glide
            val still = player || perf || app.sykino.client.ui.DrawSpeed.slow || (initialState.screen.isTab() && targetState.screen.isTab())
            val dir = if (targetState.depth >= initialState.depth) 1 else -1
            // a phone or TV fades and glides each page itself, from the page's own first frame (see below)
            PageCost.enterDir = if (still) 0 else dir
            if (!wholeFade || still) fade togetherWith keep
            else (fade + slideInHorizontally(tween(420, wait, ease)) { it / 16 * dir } +
                    scaleIn(tween(420, wait, ease), initialScale = 0.985f)) togetherWith keep
        },
        contentKey = { it.screen },
        label = "screen",
        modifier = Modifier.fillMaxSize().background(Jb.bg)
            // not drawn while the start animation hides it all (it was painted underneath on every frame)
            .drawWithContent { if (!(splash && app.sykino.client.ui.Intro.covering)) drawContent() }
            // "Updated to …" goes away at a click anywhere in the app, as well as at Got it; the click
            // still does what it would (it's only watched on its way down, never taken)
            .pointerInput(updates.justUpdated != null) {
                if (updates.justUpdated == null) return@pointerInput
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                        if (e.type == androidx.compose.ui.input.pointer.PointerEventType.Press) updates.justUpdated = null
                    }
                }
            },
    ) { page ->
        val s = page.screen
        // how long this page took to build and draw its first frame, for how long the next one like it waits
        val builtFrom = remember { System.nanoTime() }
        LaunchedEffect(Unit) { androidx.compose.runtime.withFrameNanos { }; PageCost.note(s, (System.nanoTime() - builtFrom) / 1_000_000f) }
        // the new page fades in by dimming each thing it draws, over the old page left as it is. A plain
        // fade paints the whole page off-screen on every frame first, which a TV's or phone's graphics
        // chip can't keep up with, so opening a film or switching tabs stuttered
        val fade = if (wholeFade) Modifier.then(if (s is Screen.Player) Modifier else Modifier.background(Jb.bg)) else run {
            val ms = fadeMs(s)
            // The fade and glide run on the page's own clock, from the frame after its first one is drawn (still
            // invisible). Timed from the tap instead, a page that took longer to build than allowed (a slower phone,
            // a TV, a tab opened the first time) showed up already half faded in, with a jump: the black flash.
            val entering = transition.currentState == androidx.compose.animation.EnterExitState.PreEnter
            val dir = remember { if (entering) PageCost.enterDir else 0 }
            val appear = remember { androidx.compose.animation.core.Animatable(if (entering && ms > 0) 0f else 1f) }
            LaunchedEffect(Unit) {
                if (appear.value < 1f) {
                    androidx.compose.runtime.withFrameNanos { }
                    appear.animateTo(1f, tween(if (dir != 0) maxOf(ms, 420) else ms, easing = if (dir != 0) CubicBezierEasing(0.2f, 0.8f, 0.3f, 1f) else FastOutSlowInEasing))
                }
                PageCost.shown = s
            }
            // the page being left stays, drawn as it is, until the new one fully covers it (then no longer drawn)
            val leaving = transition.targetState == androidx.compose.animation.EnterExitState.PostExit
            transition.animateFloat({ if (targetState == androidx.compose.animation.EnterExitState.PostExit) androidx.compose.animation.core.snap(ms + 2000) else androidx.compose.animation.core.snap() },
                label = "keep") { if (it == androidx.compose.animation.EnterExitState.Visible) 1f else 0f }
            Modifier.graphicsLayer {
                val k = appear.value
                // the fade reaches its end before the glide does, as before (a fade that lags reads as a pop)
                alpha = if (dir != 0) (k * 1.4f).coerceAtMost(1f) else k
                if (dir != 0) { translationX = (1f - k) * size.width / 16f * dir; val sc = 0.985f + 0.015f * k; scaleX = sc; scaleY = sc }
                compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha
            }
                .drawWithContent { if (appear.value > 0f && !(leaving && PageCost.shown == screen)) drawContent() }
                // every page is solid while it fades in, so the one underneath never shows through it (the player's
                // picture is a hole in the window that must stay clear). Once it's in, the page before is no longer
                // drawn and the same colour is already underneath (the frame of all pages), so it isn't painted
                // again: each full-screen fill costs a TV's graphics chip several ms on every frame
                .then(if (s is Screen.Player) Modifier else Modifier.drawBehind { if (appear.value < 1f) drawRect(Jb.bg) })
        }
        Box(fade) {
        CompositionLocalProvider(app.sykino.client.ui.LocalPageLeaving provides
            (transition.targetState == androidx.compose.animation.EnterExitState.PostExit)) {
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
            Screen.Login -> LoginScreen(api, onSignedIn = { reset(Screen.Home) }, onChangeServer = { go(Screen.Servers) })
            Screen.Servers -> ManageServersScreen(api,
                onSwitched = { reset(Screen.Login) },
                onFindMore = { reset(Screen.Server) },
                onBack = { if (session.serverUrl.isEmpty()) reset(Screen.Server) else back() },
                onHelp = { go(Screen.ServerHelp) })
            Screen.Home -> HomeScreen(
                api, home, updates,
                onPlay = { go(Screen.Player(it, fromStart = !it.resumable)) },
                onOpen = { go(Screen.Details(it)) },
                onGenre = { go(Screen.Browse(Section.Movies, it)) },
                onSection = ::section,
                onSettings = { go(Screen.Settings) },
                onSignOut = ::signOut,
            )
            is Screen.Browse -> if (s.section == Section.Franchises) FranchisesScreen(
                api, onSection = ::section, onOpen = { go(Screen.FranchiseOpen(it)) },
                onSettings = { go(Screen.Settings) },
                onSwitchProfile = ::signOut,
                // kept by the page itself too: as it fades out after leaving the stack it still shows what it had
                memory = remember { franchisesMemory ?: app.sykino.client.ui.FranchisesMemory().also { franchisesMemory = it } },
            ) else BrowseScreen(
                api, settings, s.section, s.genre, onSection = ::section, onOpen = { go(Screen.Details(it)) },
                onSettings = { go(Screen.Settings) },
                onSwitchProfile = ::signOut,
                onBack = { if (s.genre != null) back() else section(Section.Home) },
                // kept by the page itself too: as it fades out after leaving the stack it still shows what it
                // had (it was blank for a moment going back to Home)
                memory = remember(s) { browseMemory.getOrPut(s) { app.sykino.client.ui.BrowseMemory(
                    app.sykino.client.data.Filter(genre = s.genre, favorites = s.section == Section.Favorites)) } },
            )
            is Screen.Details -> DetailScreen(api, s.item, onPlay = { item, fromStart, source -> go(Screen.Player(item, fromStart || !item.resumable, source)) },
                onPerson = { go(Screen.People(it)) }, onGenre = { go(Screen.Browse(Section.Movies, it)) }, onBack = ::back,
                onFranchise = { go(Screen.FranchiseOpen(it)) },
                onWatchTogether = { film, share ->
                    scope.launch {
                        val name = session.userName.ifEmpty { "My" }
                        val from = if (film.resumable) film.positionTicks / 10_000 else 0L
                        // sharing puts the film in the room's name, which everyone on the server can see
                        syncPlay.startRoom(if (share) "$name's room · ${film.title}" else "$name's room", film, from)
                    }
                })
            // once it's here, its real page takes this one's place
            is Screen.Wanted -> app.sykino.client.ui.WantedScreen(s.find, onOpen = { stack[stack.lastIndex] = Screen.Details(it) }, onBack = ::back,
                onPerson = { p, photo -> go(Screen.People(p, photo)) })
            is Screen.FranchiseOpen -> FranchisePage(api, s.franchise, onOpen = { go(Screen.Details(it)) }, onBack = ::back)
            Screen.Profile -> ProfileScreen(api, onLogout = ::signOut, onOpen = { go(Screen.Details(it)) }, onBack = ::back)
            is Screen.People -> PersonScreen(api, s.person, settings.showTitles, onOpen = { go(Screen.Details(it)) }, onBack = ::back, photo = s.photo)
            Screen.About -> app.sykino.client.ui.AboutScreen(api, updates, onChangeServer = { go(Screen.Servers) }, onBack = ::back)
            Screen.Admin -> app.sykino.client.ui.AdminScreen(api, onBack = ::back)
            Screen.Downloads -> app.sykino.client.ui.DownloadsScreen(onPlay = { go(Screen.Player(it)) }, onBack = ::back)
            Screen.Settings -> SettingsScreen(api, settings, onBack = ::back)
            Screen.Cast -> shownCast?.let { c ->
                app.sykino.client.ui.CastRemote(api, c, settings.skipSeconds * 1000L, onBack = ::back,
                    onPlayHere = { item, at -> stack[stack.lastIndex] = Screen.Player(item.copy(positionTicks = at * 10_000, played = false)) })
            }
            is Screen.Player -> platform.Player(api, settings, s.item, s.fromStart, s.sourceId, onClose = {
                // leaving the player leaves the room too
                if (syncPlay.room != null) scope.launch { syncPlay.leave() }
                back()
            })
        }
        }
        }
    }
    androidx.compose.animation.AnimatedVisibility(notice != null, enter = fadeIn(), exit = fadeOut(),
        modifier = Modifier.fillMaxSize().safeDrawingPadding()) {
        Box(Modifier.fillMaxSize().padding(bottom = 40.dp), contentAlignment = Alignment.BottomCenter) {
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
    // Cast pressed: the TVs to pick from
    app.sykino.client.ui.CastUi.request?.let { req ->
        app.sykino.client.ui.CastPicker(api, req, onCast = { c ->
            app.sykino.client.ui.CastUi.request = null
            shownCast = c
            // from the player: the remote takes its place (the player closes and reports where it stopped)
            if (req.fromPlayer && stack.last() is Screen.Player) stack[stack.lastIndex] = Screen.Cast else go(Screen.Cast)
        }, onDismiss = { app.sykino.client.ui.CastUi.request = null })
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
    if (freeingUp) app.sykino.client.ui.FreeUpSpace(api) { said ->
        freeingUp = false
        said?.let { notice = it }
        scope.launch { disk = runCatching { diskGuard.look(api) }.getOrNull() }
    }
    if (!splash) Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.BottomEnd) {
        app.sykino.client.ui.UpdatedCard(updates, Modifier.padding(20.dp))
        // one at a time, and not over a film that's playing
        val arrival = arrivals.firstOrNull()?.takeIf { stack.last() !is Screen.Player && updates.justUpdated == null }
        androidx.compose.animation.AnimatedVisibility(arrival != null, enter = fadeIn(), exit = fadeOut()) {
            val shown = remember { mutableStateOf(arrival) }.apply { arrival?.let { value = it } }.value
            if (shown != null) app.sykino.client.ui.ArrivalCard(shown, onWatch = {
                arrivals.remove(shown)
                scope.launch { openRequest(api, shown.request)?.let { go(Screen.Details(it)) } }
            }, onClose = { arrivals.remove(shown) }, modifier = Modifier.padding(20.dp))
        }
        // a request waiting for the admin's yes, when there's no arrival to show
        val ask = asking.firstOrNull()?.takeIf { arrival == null && stack.last() !is Screen.Player && updates.justUpdated == null }
        // the films' drive nearly full (admins), when nothing else is showing
        val diskNow = disk?.takeIf { it.low && diskLater != it.paused && arrival == null && ask == null && stack.last() !is Screen.Player && updates.justUpdated == null }
        androidx.compose.animation.AnimatedVisibility(diskNow != null, enter = fadeIn(), exit = fadeOut()) {
            val shown = remember { mutableStateOf(diskNow) }.apply { diskNow?.let { value = it } }.value
            if (shown != null) app.sykino.client.ui.DiskCard(shown, onFreeUp = { freeingUp = true },
                onKeepGoing = { scope.launch { runCatching { api.setKeepDownloading(true) }
                    disk = runCatching { diskGuard.look(api) }.getOrNull(); notice = "Downloads carry on" } },
                onLater = { diskLater = shown.paused }, modifier = Modifier.padding(20.dp))
        }
        androidx.compose.animation.AnimatedVisibility(ask != null, enter = fadeIn(), exit = fadeOut()) {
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
    TourProbe.Frames()
    // the very first screen: the language (the device's own one picked already)
    if (languageShown && !splash) app.sykino.client.ui.LanguageFirst(settings.language) { l ->
        settings.language = l; settings.languageChosen = true; languageShown = false
    }
    if (splash) Splash(quick = perf, holdMs = if (firstRun) 5000 else 0,
        caption = if (firstRun) "Looking for your Jellyfin server…" else null) { splash = false; if (TourProbe.on) TourProbe.report("intro", 3000) }
    }
}

/** The film or show behind [r] on the server: by the id Seerr knows, else by its name. */
private suspend fun openRequest(api: app.sykino.client.data.Jellyfin, r: app.sykino.client.data.FilmRequest): app.sykino.client.data.Item? =
    r.jellyfinId?.let { runCatching { api.item(it) }.getOrNull() }
        ?: runCatching { api.library(if (r.tv) "Series" else "Movie", 0, term = r.title, limit = 5).first.firstOrNull { it.name.equals(r.title, true) } }.getOrNull()

/**
 * How long each kind of page takes to build and draw its first frame on this device, so a move waits just that
 * long before its fade starts (see SykinoApp): those frames pass while the new page is still invisible.
 */
internal object PageCost {
    private val ms = java.util.concurrent.ConcurrentHashMap<String, Float>()
    /** the wait the move now under way started with (its old page goes once it's covered) */
    @Volatile var lastWait = 50
    /** how the page now coming in glides: 1 from the right (deeper), -1 from the left (back), 0 only fades */
    @Volatile var enterDir = 0
    /** the page last fully faded in: the one it covered is no longer drawn */
    var shown by androidx.compose.runtime.mutableStateOf<Screen?>(null)

    private fun kind(s: Screen) = s::class.simpleName ?: "page"

    fun note(s: Screen, took: Float) {
        // a page opened the first time also loads its code: that one counts for less once others are known
        ms.merge(kind(s), took) { old, new -> old * 0.6f + new * 0.4f }
    }

    /** the time to wait, a few ms past what it took (never under a frame or over [MAX_WAIT]); [default] until known */
    fun waitMs(s: Screen, default: Int): Int = ms[kind(s)]?.let { (it + 6).toInt().coerceIn(16, MAX_WAIT) } ?: default
    const val MAX_WAIT = 160
}
