// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import app.sykino.sys.time.*
import app.sykino.sys.fmt
import app.sykino.sys.nowMs
import app.sykino.sys.sysProp
import app.sykino.sys.urlHost
import app.sykino.sys.webAddress
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import app.sykino.client.ui.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.ColorFilter
import coil3.compose.AsyncImage
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.LocalPlatform
import app.sykino.client.keepsFocus
import app.sykino.client.swallowsTaps
import app.sykino.client.data.autofill
import app.sykino.client.data.defaultPlace
import app.sykino.client.data.setMissingIgnored
import app.sykino.client.data.missingIgnored
import app.sykino.client.data.keyHint
import app.sykino.client.data.keyPage
import app.sykino.client.data.openPage
import app.sykino.client.data.AutomationKeys
import app.sykino.client.data.Board
import app.sykino.client.data.Place
import app.sykino.client.data.Features
import app.sykino.client.data.Fetching
import app.sykino.client.data.FilmRequest
import app.sykino.client.data.Indexer
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Missing
import app.sykino.client.data.Quality
import app.sykino.client.data.Service
import app.sykino.client.data.Wiring
import app.sykino.client.data.ServiceHealth
import app.sykino.client.data.ServiceLink
import app.sykino.client.data.TransferState
import app.sykino.client.data.Upcoming
import app.sykino.client.data.automationKeys
import app.sykino.client.data.findServices
import app.sykino.client.data.objects
import app.sykino.client.data.reachableFrom
import app.sykino.client.data.reachFrom
import app.sykino.client.data.Edition
import app.sykino.client.data.saveAutomationKeys
import app.sykino.client.data.setFeature
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone

/** What the short summary says automation does, on the first-run question and on Server admin. */
internal val AUTOMATION_SUMMARY = listOf(
    "Ask for a film or show from your phone or TV. It downloads, gets sorted, gets subtitles and shows up in Sykino.",
    "New episodes of shows you follow come in by themselves.",
    "Sykino installs and connects everything: Seerr, Radarr, Sonarr, Prowlarr, Bazarr, qBittorrent and FlareSolverr.",
    "You add where downloads come from yourself. Only download what you have the right to.",
    "It needs about 1 GB more memory, and room on your films' drive. You can switch it off later.",
)

/** The same for the Google Play version, which has only the requests ([Edition]). */
private val REQUESTS_SUMMARY = listOf(
    "Your family asks for a film or show from their phone or TV, and you say yes or no.",
    "It works with Seerr, if your server already has it.",
)

/** The Automation page's parts, in the order of its pills. */
/** The tabs in the order things happen, each with the apps that do it ([apps]) and what it's for ([about]). */
private enum class Tab(val label: String, val apps: List<Service>, val about: String, val short: String, val icon: androidx.compose.ui.graphics.vector.ImageVector) {
    Requests("Requests", listOf(Service.Seerr), "Your family asks for films and shows. Say yes or no.", "Say yes or no to what your family asks for", JbIcons.heart),
    Sources("Sources", listOf(Service.Prowlarr), "The sites downloads are found on.", "Where downloads are found", JbIcons.search),
    Downloads("Downloads", Service.DOWNLOADERS.toList(), "What's downloading right now.", "What's on its way right now", JbIcons.download),
    Coming("Coming up", listOf(Service.Radarr, Service.Sonarr), "Films and episodes coming out, month by month. Pick a day to see what comes.", "New films and episodes, by date", JbIcons.bell),
    Missing("Missing", listOf(Service.Radarr, Service.Sonarr), "Films missing from your franchises and episodes missing from your shows. Nothing downloads by itself: Get it fetches one.", "Gaps in your film series and shows", JbIcons.grid),
    Health("Health", emptyList(), "Whether each app is working, and what it does.", "Whether every app is working", JbIcons.shield);

    /** The ones of [apps] this server has, by name ("Radarr · Sonarr", "qBittorrent"); null when it has none. */
    /** The Google Play version has only the requests and whether they work ([Edition]). */
    val here get() = Edition.downloadTools || this == Requests || this == Health

    fun hint(keys: AutomationKeys) = apps.filter { keys[it] != null }.map { it.label }.ifEmpty { null }?.joinToString(" \u00b7 ")
}

/**
 * Server admin → Automation. Off: what it is, and "Connect what you have" (the PC can also set it all up,
 * [onSetUp]). On: requests to say yes or no to, the downloads, what's coming, what's missing, the sources and
 * each service's health, read straight from the services, every one of which may be down without the page
 * minding. [count] reports the waiting requests for the rail's number.
 */
@Composable
internal fun AutomationPart(api: Jellyfin, compact: Boolean, tell: (String, Boolean) -> Unit, onSetUp: (() -> Unit)?, onConnect: () -> Unit,
                            onAddSource: (Int?) -> Unit = {}, onRemoved: () -> Unit = {}, onAdvanced: (() -> Unit)? = null,
                            /** Where a question over the whole of Server admin goes. */
                            popups: androidx.compose.runtime.MutableState<(@Composable () -> Unit)?>, count: (Int?) -> Unit) {
    var keys by remember { mutableStateOf<AutomationKeys?>(null) }
    var loaded by remember { mutableStateOf(false) }
    // read again after a VPN, Usenet or direct downloads is switched on or off here: the health list shows it at once
    var changed by remember { mutableIntStateOf(0) }
    val platform = LocalPlatform.current
    LaunchedEffect(changed) {
        val raw = runCatching { api.automationKeys(everything = true) }.getOrNull()
        keys = raw?.reachFrom(api.session.serverUrl)
        loaded = true
        // a service that's running but was left out of the connections (Prowlarr, say) is connected here, without asking
        if (raw != null && !raw.empty) runCatching {
            val missing = listOf(Service.Seerr, Service.Radarr, Service.Sonarr, Service.Prowlarr, Service.Bazarr).filter { Edition.has(it) && raw[it] == null }
            if (missing.isEmpty()) return@runCatching
            var found = findServices(api.session.serverUrl, alsoHere = platform.isPc).filter { it.service in missing }.map { autofill(it) }
            platform.automationInstaller?.let { found = it.findKeys(found) }
            val working = Board(AutomationKeys(found.filter { it.key.isNotBlank() })).health().filter { it.ok }.map { it.link }
            if (working.isEmpty()) return@runCatching
            val saved = working.fold(raw) { k, l -> k.with(l) }
            api.saveAutomationKeys(saved)
            if (Edition.downloadTools) linkServices(saved, api)
            keys = saved.reachFrom(api.session.serverUrl)
            tell("Connected ${working.joinToString(" and ") { it.service.label }}", false)
        }
    }
    // where each app is reached from this device, worked out again every couple of minutes and when Sykino comes back
    // to the front: after a change of network (home Wi-Fi, Tailscale, a VPN back after sleep) the addresses from before
    // kept the apps "not answering" until Sykino was restarted
    val pageTop = LocalPageTop.current
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.withTimeoutOrNull(120_000) {
                androidx.compose.runtime.snapshotFlow { app.sykino.client.AppVisibility.visible }.first { !it }
                androidx.compose.runtime.snapshotFlow { app.sykino.client.AppVisibility.visible }.first { it }
            }
            app.sykino.client.AppVisibility.awaitShown(pageTop)
            val now = keys ?: continue
            val fresh = runCatching { api.automationKeys(everything = true)?.reachFrom(api.session.serverUrl) }.getOrNull() ?: continue
            if (fresh.links != now.links) keys = fresh
        }
    }
    if (!loaded) { Waiting(); return }
    val k = keys
    if (k == null || k.links.none { Edition.has(it.service) }) {
        count(null)
        // (all of it stopped here on purpose: what's connected can't be read, which isn't the same as not set up)
        if (platform.thisPc?.off != true) AutomationOff(compact, onSetUp, onConnect,
            halfway = onSetUp != null && remember { app.sykino.client.data.AutomationUnfinished(platform) }.on(api.session.serverId))
        StopEverythingCard(api, AutomationKeys(), downloading = false, popups) { changed++ }
    } else AutomationOn(api, k, compact, tell, count, onEdit = onConnect, onAddSource = onAddSource, onRemoved = onRemoved, onKeysChanged = { changed++ }, onAdvanced = onAdvanced, popups = popups)
}

/**
 * "Connect your services" over the whole of Server admin (not inside its scrolling page, where a panel that
 * scrolls itself can't be measured). [onClose] says whether something was saved, so the page loads again.
 */
@Composable
internal fun AutomationConnect(api: Jellyfin, tell: (String, Boolean) -> Unit, onClose: (Boolean) -> Unit) {
    val scope = rememberActionScope()
    val platform = LocalPlatform.current
    var keys by remember { mutableStateOf<AutomationKeys?>(null) }
    LaunchedEffect(Unit) {
        keys = runCatching { api.automationKeys(everything = true) }.getOrNull()?.let { k -> k.copy(links = k.links.map { it.reachableFrom(api.session.serverUrl) }) }
            ?: AutomationKeys()
    }
    val start = keys ?: return
    ConnectSheet(api, start, onDismiss = { onClose(false) }) { saved ->
        scope.launch {
            runCatching { api.saveAutomationKeys(saved) }.onFailure { tell("Couldn't save the connections: ${it.message}", true); onClose(false); return@launch }
            // requests start off for children's profiles
            runCatching { kidsProfiles(api).forEach { api.setFeature(it, Features.REQUESTS, false) } }
            // Radarr and Sonarr get the download program, Prowlarr gets Radarr and Sonarr
            val problems = if (!Edition.downloadTools) emptyList()
                else runCatching { linkServices(saved, api) }.getOrElse { listOf(it.message ?: "Couldn't connect them to each other") }
            app.sykino.client.data.AutomationUnfinished(platform).done()
            if (problems.isEmpty()) tell("Connected", false) else tell("Saved, but not everything connected: ${problems.first()}", true)
            onClose(true)
        }
    }
}

/**
 * Connects what [keys] holds to each other (see [Wiring.link]); the problems in words, empty when all went well.
 * [api]'s server address is one of the places tried for how the services see each other.
 */
internal suspend fun linkServices(keys: AutomationKeys, api: Jellyfin): List<String> =
    Wiring(keys, keys.links.associate { it.service to it.url }, "" to "", "", "", "", "")
        .link(urlHost(api.session.serverUrl))

/** Profiles with an age limit: the Kids profile and any other child. */
internal suspend fun kidsProfiles(api: Jellyfin): List<String> = api.getArr("/Users").objects()
    .filter { u -> u.optJSONObject("Policy")?.let { it.has("MaxParentalRating") && !it.isNull("MaxParentalRating") } == true }
    .map { it.optString("Id") }

@Composable
private fun AutomationOff(compact: Boolean, onSetUp: (() -> Unit)?, onConnect: () -> Unit, /** Its set-up stopped halfway on this PC. */ halfway: Boolean = false) {
    if (halfway && onSetUp != null) { AutomationHalfway(compact, onSetUp); return }
    GroupCard {
        Column(Modifier.padding(if (compact) 18.dp else 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (Edition.downloadTools) "New films by themselves" else "Requests from your family", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            (if (Edition.downloadTools) AUTOMATION_SUMMARY else REQUESTS_SUMMARY).forEach { line ->
                Row(verticalAlignment = Alignment.Top) {
                    Box(Modifier.padding(top = 8.dp).size(6.dp).clip(RoundedCornerShape(50)).background(Jb.accent))
                    Spacer(Modifier.width(12.dp))
                    Text(line, fontSize = 14.sp, color = Jb.textDim, lineHeight = 20.sp)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 8.dp)) {
                if (onSetUp != null) GradientButton("Set it up", onSetUp)
                GlassButton(if (Edition.downloadTools) "Connect what you have" else "Connect Seerr", JbIcons.server, onConnect)
            }
            if (onSetUp == null && Edition.downloadTools) Text("Setting it all up happens in Sykino on the PC that runs your server. Already run Seerr, Radarr or Sonarr? Connect them here.",
                fontSize = 12.5.sp, color = Jb.textFaint)
        }
    }
}

/** Its set-up stopped halfway: one button carries on. */
@Composable
private fun AutomationHalfway(compact: Boolean, onSetUp: () -> Unit) {
    GroupCard {
        Column(Modifier.padding(if (compact) 18.dp else 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Automation isn't finished yet", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text("It stopped halfway. Carry on, and it picks up where it was.", fontSize = 14.sp, color = Jb.textDim, lineHeight = 20.sp)
            Row(Modifier.padding(top = 8.dp)) { GradientButton("Finish setting it up", onSetUp) }
        }
    }
}

@Composable
private fun AutomationOn(api: Jellyfin, keys: AutomationKeys, compact: Boolean, tell: (String, Boolean) -> Unit, count: (Int?) -> Unit, onEdit: () -> Unit,
                         onAddSource: (Int?) -> Unit, onRemoved: () -> Unit, onKeysChanged: () -> Unit = {}, onAdvanced: (() -> Unit)? = null,
                         popups: androidx.compose.runtime.MutableState<(@Composable () -> Unit)?>) {
    val scope = rememberActionScope()
    val board = remember(keys) { Board(keys) }
    // (render tests pick the tab with -Dsykino.automationTab=Health)
    val askedTab = remember { (AdminStart.automationTab.also { AdminStart.automationTab = null } ?: sysProp("sykino.automationTab"))
        ?.let { n -> Tab.entries.firstOrNull { it.name == n && it.here } } }
    var tab by remember { mutableStateOf(askedTab ?: Tab.Requests) }
    // a phone shows the parts as one calm list first; a row opens its part (straight in when one was asked for by name)
    var phoneOpen by remember { mutableStateOf(askedTab != null) }
    var waiting by remember { mutableStateOf<List<FilmRequest>?>(null) }
    var recent by remember { mutableStateOf<List<FilmRequest>>(emptyList()) }
    var downloads by remember { mutableStateOf<List<Fetching>?>(null) }
    var missing by remember { mutableStateOf<List<Missing>?>(null) }
    var sources by remember { mutableStateOf<List<Indexer>?>(null) }
    var health by remember { mutableStateOf<List<ServiceHealth>?>(null) }
    var ask by remember { mutableStateOf<Pair<String, suspend () -> Unit>?>(null) }
    // "Download without the VPN" asked, and the VPN being turned off for it
    var withoutVpn by remember { mutableStateOf(false) }
    var vpnOffBusy by remember { mutableStateOf(false) }
    val platform = LocalPlatform.current
    // "Find another" open for a download, and the downloads Sykino is finding another copy of right now
    var swap by remember { mutableStateOf<Swap?>(null) }
    var finding by remember { mutableStateOf(emptySet<String>()) }
    // Jellyfin's film (false) and show (true) folders a yes can send a request to, and the owner's own pick per request
    var places by remember { mutableStateOf<Map<Boolean, List<Place>>>(emptyMap()) }
    val picked = remember { androidx.compose.runtime.mutableStateMapOf<Int, Place>() }
    var seerrProblem by remember { mutableStateOf<String?>(null) }
    // how new requests download (Seerr's default profile)
    var quality by remember { mutableStateOf<Pair<Quality?, String>?>(null) }
    // bytes left on the films' drive, for the warning over the requests
    var free by remember { mutableStateOf<Long?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    // films said yes to with nothing on its way yet: "Requested" on Requests, with why, not "On its way"
    var copies by remember { mutableStateOf(app.sykino.client.data.CopyReport()) }
    val known = remember { mutableMapOf<String, app.sykino.client.data.Findable>() }

    val stopPopups = remember { mutableStateOf<(@Composable () -> Unit)?>(null) }
    val upkeepPopups = remember { mutableStateOf<(@Composable () -> Unit)?>(null) }

    // all of it stopped on this PC on purpose (Stop everything)
    val thisPc = LocalPlatform.current.thisPc
    val resting = thisPc?.off == true

    // requests and health in the background (the rail's number, the warnings); the open tab more often
    val pageTop = LocalPageTop.current
    LaunchedEffect(board, refresh, PcSwitch.starts) {
        while (true) {
            app.sykino.client.AppVisibility.awaitShown(pageTop)
            board.seerr?.let { s ->
                runCatching { s.named(s.requests("pending"), known, api.onServer) }
                    .onSuccess { waiting = it; seerrProblem = null }
                    .onFailure { seerrProblem = it.message ?: "Seerr didn't answer" }
                recent = runCatching { s.named(s.requests("all", 20).filter { !it.waiting }, known, api.onServer) }.getOrDefault(recent)
                if (Edition.downloadTools && recent.any { !it.tv }) copies = board.copyReport() ?: app.sykino.client.data.CopyReport()
            }
            count(waiting?.size)
            waiting?.takeIf { it.isNotEmpty() }?.let { w -> places = w.map { it.tv }.distinct().associateWith { board.places(api, it) } }
            board.quality()?.let { quality = it }
            free = board.freeBytes()
            health = PcSwitch.settling(board.health().filter { Edition.has(it.link.service) })
            // some were started moments ago: looked at again soon, and nothing wrong meanwhile
            val waking = health.orEmpty().any { it.starting }
            // the dot on Home says what this page just found
            if (thisPc?.off != true && !waking) health?.let { h -> app.sykino.client.data.HealthLight.checked(app.sykino.client.data.HealthLight.of(h, app.sykino.client.data.HealthLight.disk, if (Edition.downloadTools) board.hasSources() else null)) }
            if (!Edition.downloadTools) { delay(if (waking) 5_000 else 60_000); continue }
            if (tab != Tab.Sources) board.indexers()?.let { sources = it }
            // for the list's "2 now" (the open Downloads part follows them every few seconds itself)
            if (tab != Tab.Downloads) runCatching { board.downloads() }.getOrNull()?.let { downloads = it }
            delay(if (waking) 5_000 else 60_000)
        }
    }
    LaunchedEffect(board, tab, refresh) {
        while (true) {
            app.sykino.client.AppVisibility.awaitShown(pageTop)
            when (tab) {
                Tab.Downloads -> downloads = board.downloads()
                Tab.Missing -> missing = board.missing(api)
                Tab.Sources -> sources = board.indexers() ?: emptyList()
                else -> {}
            }
            delay(if (tab == Tab.Downloads) 3000 else 60_000)
        }
    }

    // (what was last seen while they were off counts as starting too)
    val seen = remember(health, PcSwitch.starts) { health?.let(PcSwitch::settling) }
    val problems = if (resting) 0 else seen.orEmpty().count { it.broken }
    // a phone: the parts as one calm list, each with how it's doing; nothing to scroll sideways
    if (compact && !phoneOpen) {
        Column(verticalArrangement = Arrangement.spacedBy(22.dp)) {
            val active = downloads?.count { it.state == TransferState.Downloading }
            fun value(t: Tab): Pair<String?, Boolean> = when (t) {
                Tab.Requests -> waiting?.let { if (it.isEmpty()) "None waiting" else "${it.size} waiting" } to false
                Tab.Downloads -> downloads?.let { l -> if (active!! > 0) "$active now" else if (l.isEmpty()) "Nothing now" else "${l.size} waiting" } to false
                Tab.Sources -> sources?.let { if (it.isEmpty()) "None yet" else it.size.toString() } to (sources?.isEmpty() == true)
                Tab.Health -> seen?.let { if (problems == 0) "All working" else if (problems == 1) "1 needs a look" else "$problems need a look" } to (problems > 0)
                else -> null to false
            }
            listOf("Every day" to listOf(Tab.Requests, Tab.Downloads, Tab.Coming), "Your library" to listOf(Tab.Missing),
                "Behind the scenes" to listOf(Tab.Sources, Tab.Health)).map { (name, tabs) -> name to tabs.filter { it.here } }.filter { it.second.isNotEmpty() }.forEach { (name, tabs) ->
                CalmSection(name) {
                    tabs.forEachIndexed { i, t ->
                        if (i > 0) CalmLine()
                        val (v, warn) = value(t)
                        CalmRow(t.icon, t.label, v, opens = true, warn = warn, line = t.short) { tab = t; phoneOpen = true }
                    }
                }
            }
        }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (compact) {
            // inside a part on a phone: where it is, and the way back to the list (Back does the same)
            BackHandler { phoneOpen = false }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Hit({ phoneOpen = false }, RoundedCornerShape(50)) { _ ->
                    Row(Modifier.padding(vertical = 4.dp, horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Image(JbIcons.chevron, null, Modifier.size(14.dp).rotate(180f), colorFilter = ColorFilter.tint(cream))
                        Spacer(Modifier.width(6.dp))
                        Text(if (Edition.downloadTools) "All of Automation" else "Back", fontSize = 14.sp, color = cream, fontWeight = FontWeight.SemiBold)
                    }
                }
                Text(tab.label, fontSize = 22.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp)
                Text(tab.about, fontSize = 13.sp, color = Jb.textFaint, lineHeight = 18.sp)
            }
        } else {
            // a wider screen: the parts as pills that wrap onto a second line rather than scroll off the side
            androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Tab.entries.filter { it.here }.forEach { t ->
                    RailPill(t.label, t == tab, count = when (t) {
                        Tab.Requests -> waiting?.size; Tab.Downloads -> downloads?.count { it.state == TransferState.Downloading }
                        Tab.Health -> problems; else -> null
                    }, hint = t.hint(keys)) { tab = t }
                }
            }
            Text(tab.about, fontSize = 13.sp, color = Jb.textFaint)
        }
        // the VPN's kill switch at work: said first where downloads and the apps' health are looked at
        if (!resting && (tab == Tab.Health || tab == Tab.Downloads)) KillSwitchNotice(health, busy = vpnOffBusy) { withoutVpn = true }
        if (!resting && tab == Tab.Health) ShutOutNotice()
        when (tab) {
            Tab.Requests -> RequestsTab(board, waiting, recent, copies, compact, tell, seerrProblem, onEdit, quality, free, onDelete = { r ->
                ask = (if (r.tv) "Delete ${r.title} from the server? The show, all its episodes and their downloads are deleted for everyone; it can be requested again."
                    else "Delete ${r.title} from the server? The film, its subtitles and its downloads are deleted for everyone; it can be requested again.") to {
                    val problem = if (r.tv) r.jellyfinId?.let { board.deleteShow(api, it, r.tmdbId) } else board.deleteFilm(api, r.tmdbId, r.jellyfinId)
                    problem?.let { throw IllegalStateException(it) }
                    // and off the list
                    runCatching { board.seerr?.forgetRequest(r.id) }
                    tell("${r.title} is deleted", false)
                }
            }, onQuality = { q ->
                scope.launch {
                    runCatching { board.setQuality(q) }
                        .onSuccess { quality = q to q.profile; tell("New requests download in ${q.label}", false) }
                        .onFailure { tell("Couldn't change it: ${it.message}", true) }
                }
            }, places = places, picked = picked, onYes = { r, place ->
                scope.launch { approve(board, r, place, tell) { refresh++ } }
            }) { refresh++ }
            Tab.Downloads -> {
                DownloadsTab(board, downloads, recent, compact, tell, ask = { q, a -> ask = q to a }, finding = finding,
                onFindAnother = { d -> if (d.key !in finding) scope.launch {
                    // the quality it downloads in now is ticked first
                    val now = board.qualityOf(d)
                    swap = Swap(d, now, now)
                } }) { scope.launch { downloads = board.downloads() } }
                AdvancedFold(Modifier.padding(top = 6.dp)) {
                    UnfinishedSwitch(keys)
                    if (onAdvanced != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("More settings like this are in Advanced, at the bottom of Server admin.", fontSize = 12.5.sp, color = Jb.textFaint,
                            lineHeight = 18.sp, modifier = Modifier.weight(1f))
                        GlassButton("Open Advanced", null, onAdvanced, small = true)
                    }
                }
            }
            Tab.Coming -> ComingCalendar(board, compact)
            Tab.Missing -> MissingTab(board, missing, tell)
            Tab.Sources -> SourcesTab(keys, sources, { onAddSource(null) }, { onAddSource(it) })
            Tab.Health -> {
                StopEverythingCard(api, keys, downloads.orEmpty().any { it.state == TransferState.Downloading }, stopPopups) { refresh++ }
                // switched off on purpose: nothing else to say about apps that rest
                if (!resting) HealthTab(keys, seen, sources, onEdit, onSources = { tab = Tab.Sources }, onChanged = { refresh++ })
                if (!resting && keys.installed && Edition.downloadTools) Upkeep(api, tell, upkeepPopups, onChanged = { refresh++; onKeysChanged() }, onRemoved = onRemoved)
            }
        }
    }
    // its questions, and those of the cards on it, over the whole page rather than at the bottom of it
    OverPage(popups) {
        Leaving(swap) { sw ->
            val tv = sw.d.queue?.service == Service.Sonarr
            ConfirmDialog("Find another copy of ${sw.d.title}?", "Find another", detail = "Sykino looks for the copy most people are sharing in the quality " +
                "ticked, starts it, and only then stops this one. If there's no other copy, this one keeps going.", extra = {
                Column {
                    Quality.entries.forEach { q ->
                        QualityOption(q, q == sw.picked, start = 0.dp) { swap = sw.copy(picked = q) }
                    }
                    if (sw.picked != null && sw.picked != sw.now) Text(if (tv) "The whole show downloads in ${sw.picked.label} from now on." else
                        "${sw.d.title} downloads in ${sw.picked.label} from now on.", fontSize = 12.5.sp, color = Color(0xFFE6B36B), modifier = Modifier.padding(top = 6.dp))
                }
            }, onConfirm = {
                swap = null
                val d = sw.d
                finding = finding + d.key
                tell("Looking for another copy of ${d.title}\u2026", false)
                scope.launch {
                    runCatching { board.findAnother(d, sw.picked?.takeIf { it != sw.now }) }
                        .onSuccess { r ->
                            if (r == null) tell("No other copy of ${d.title}${sw.picked?.let { " in ${it.label}" } ?: ""} right now. This one keeps going.", true)
                            else {
                                val about = listOfNotNull(resolutionWords(r.resolution), r.seeders.takeIf { r.torrent && it > 0 }?.let { "$it sharing it" })
                                tell("Now downloading another copy of ${d.title}" + if (about.isEmpty()) "" else about.joinToString(", ", " (", ")"), false)
                            }
                        }
                        .onFailure { tell("Couldn't find another: ${it.message}", true) }
                    finding = finding - d.key
                    downloads = board.downloads()
                }
            }, onDismiss = { swap = null })
        }
        Leaving(ask) { (question, action) ->
            ConfirmDialog(question, "Yes", onConfirm = { ask = null; scope.launch { runCatching { action() }.onFailure { tell("That didn't work: ${it.message}", true) }; refresh++ } },
                onDismiss = { ask = null })
        }
        // the kill switch's way round: the VPN off, so downloads go out on the home connection (asked first, over everything)
        Leaving(withoutVpn) {
            ConfirmDialog("Download without the VPN?", "Download without it",
                detail = "Downloads go out on your own internet connection, so others sharing the files can see your address. You can turn the VPN on again any time.",
                onDismiss = { withoutVpn = false }, onConfirm = {
                    withoutVpn = false
                    val installer = platform.automationInstaller ?: return@ConfirmDialog
                    vpnOffBusy = true
                    val quiet = object : app.sykino.client.data.SetupProgress {
                        override fun step(s: app.sykino.client.data.SetupStep) {}
                        override fun fraction(f: Float?) {}
                        override fun log(line: String) {}
                    }
                    scope.launch {
                        val problem = runCatching { app.sykino.client.data.AutomationSetup(api, installer, platform.serverInstaller).setVpn(null, quiet) }.getOrElse { it.message }
                        vpnOffBusy = false
                        if (problem == null) { tell("Downloading without the VPN", false); refresh++; onKeysChanged() } else tell(problem, true)
                    }
                })
        }
        stopPopups.value?.invoke()
        upkeepPopups.value?.invoke()
    }
}

// --- Requests --------------------------------------------------------------------------------------

@Composable
private fun RequestsTab(board: Board, waiting: List<FilmRequest>?, recent: List<FilmRequest>, copies: app.sykino.client.data.CopyReport, compact: Boolean, tell: (String, Boolean) -> Unit, problem: String?, onEdit: () -> Unit,
                        quality: Pair<Quality?, String>?, free: Long?, onDelete: (FilmRequest) -> Unit, onQuality: (Quality) -> Unit,
                        places: Map<Boolean, List<Place>>, picked: MutableMap<Int, Place>, onYes: (FilmRequest, Place?) -> Unit, changed: () -> Unit) {
    val scope = rememberActionScope()
    val api = LocalApi.current
    if (problem != null && waiting == null) {
        NothingHere(JbIcons.close, "Can't reach Seerr", "$problem. Check Seerr's address and API key (Seerr \u2192 Settings \u2192 General) with Change connections.")
        GlassButton("Change connections", JbIcons.gear, onEdit)
        return
    }
    if (board.seerr == null) { NothingHere(JbIcons.plus, "Seerr isn't connected", "Connect Seerr on the Health tab to see what your family asks for."); return }
    if (waiting == null) { Waiting(); return }
    // what a yes downloads: Sykino's pick, or the owner's own Radarr profile; Change opens the choices right under it
    if (quality != null && Edition.downloadTools) GroupCard {
        // (render tests open it with -Dsykino.qualityOpen=true)
        var open by remember { mutableStateOf(sysProp("sykino.qualityOpen") == "true") }
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconTile(JbIcons.download, Jb.accent)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Download quality: ${quality.first?.label ?: quality.second}", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(quality.first?.size?.replaceFirstChar { it.uppercase() } ?: "Your own profile in Radarr", fontSize = 12.5.sp, color = Jb.textFaint)
            }
            Spacer(Modifier.width(10.dp))
            GlassButton(if (open) "Close" else "Change", if (open) JbIcons.close else JbIcons.gear, { open = !open }, small = true)
        }
        androidx.compose.animation.AnimatedVisibility(open, enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.expandVertically(),
            exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.shrinkVertically()) {
            Column {
                Quality.entries.forEach { q ->
                    RowLine()
                    QualityOption(q, q == quality.first) { open = false; if (q != quality.first) onQuality(q) }
                }
            }
        }
    }
    // which languages Bazarr fetches subtitles in, changed here instead of on Bazarr's own page
    if (Edition.has(Service.Bazarr)) board.keys[Service.Bazarr]?.let { SubtitlesCard(it, tell) }
    // the films' drive nearly full: said before any yes, with the way to make room
    if (free != null && free < app.sykino.client.data.DiskGuard.WARN && waiting.isNotEmpty()) LowSpace(free)
    // each waiting request's likely size against the room where its yes would send it (Check space again looks anew)
    var spaceLooks by remember { mutableIntStateOf(0) }
    var room by remember { mutableStateOf(emptyMap<Int, app.sykino.client.data.SpaceNeed.Verdict>()) }
    var lookingAgain by remember { mutableStateOf(false) }
    // each one's length and seasons, from Seerr, once
    val lengths = remember { mutableMapOf<String, app.sykino.client.data.More>() }
    val wherePicked = waiting.associate { r -> r.id to (picked[r.id]?.takeIf { it in places[r.tv].orEmpty() } ?: defaultPlace(r, places[r.tv].orEmpty())) }
    LaunchedEffect(waiting, wherePicked, quality, spaceLooks) {
        val before = room
        val q = quality?.first
        // fresh free space for Check space again (Jellyfin's folders said how much was free when they were looked at)
        val fresh = if (spaceLooks > 0 && api != null) mapOf(false to board.places(api, false), true to board.places(api, true)) else null
        room = waiting.mapNotNull { r ->
            val k = "${if (r.tv) "tv" else "movie"}/${r.tmdbId}"
            val f = lengths[k] ?: runCatching { board.seerr?.more(r.tmdbId, r.tv) }.getOrNull()?.also { lengths[k] = it }
            val place = wherePicked[r.id]?.let { p -> fresh?.get(r.tv)?.firstOrNull { it.arrPath == p.arrPath } ?: p }
            runCatching { app.sykino.client.data.SpaceNeed.check(board, f, r.tv, r.seasons, q, place, r.rootFolder) }.getOrNull()?.let { r.id to it }
        }.toMap()
        if (lookingAgain) {
            lookingAgain = false
            val wasShort = before.filterValues { !it.fits }.keys
            val nowFits = wasShort.filter { room[it]?.fits == true }
            tell(when {
                wasShort.isEmpty() -> "There's room for everything waiting"
                nowFits.size == wasShort.size -> "There's room now: Yes is back"
                nowFits.isNotEmpty() -> "Room for ${nowFits.size} of them now; the rest still need more space"
                else -> "Still not enough room. Free up a little more, then check again"
            }, false)
        }
    }
    if (waiting.isEmpty()) NothingHere(JbIcons.check, "Nothing waiting", "When someone asks for a film or show, it waits here for your yes.")
    else RequestGrid(waiting, compact) { r ->
        val options = places[r.tv].orEmpty()
        // where a yes sends it: the owner's pick, else the folder Seerr gave it, else the first one
        val place = picked[r.id]?.takeIf { it in options } ?: defaultPlace(r, options)
        val short = room[r.id]?.takeIf { !it.fits }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            GlassButton("No", null, { scope.launch {
                runCatching { board.seerr.decline(r.id) }.onSuccess { AskedFor.declined(r.tv, r.tmdbId); tell("Said no to ${r.title}", false) }.onFailure { tell("Couldn't: ${it.message}", true) }
                changed()
            } }, Modifier.weight(1f), small = true)
            // greyed while it wouldn't fit with room to spare; pressed anyway, it says why
            GradientButton("Yes", { if (short == null) onYes(r, place) else tell("Not enough room for ${r.title}. ${short.words()}", true) },
                Modifier.weight(1f).alpha(if (short == null) 1f else 0.35f))
        }
        if (short != null) {
            Text("Not enough room. ${short.words()}", fontSize = 11.5.sp, color = Color(0xFFE6B36B), lineHeight = 15.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                JbButton(null, { app.sykino.client.data.HealthLight.freeUp = true }, icon = JbIcons.trash, round = true, description = "Free up space")
                JbButton(null, { if (!lookingAgain) { lookingAgain = true; spaceLooks++ } }, icon = JbIcons.refresh, round = true, description = "Check space again")
                if (lookingAgain) Spinner(18.dp)
            }
        }
        if (place != null && options.size > 1) PlacePicker(place, options, inCard = true) { picked[r.id] = it }
    }
    // Look again on a film no source had a copy of: how each search went (Radarr's own answer, waited for)
    val searches = remember { androidx.compose.runtime.mutableStateMapOf<Int, Search>() }
    if (recent.isNotEmpty()) {
        // ones finished with (here, done, said no, failed, gone from the server) can be cleared off the list (the films stay)
        val done = recent.filter { it.state == 3 || it.state == 4 || it.state == 5 || it.wanted == app.sykino.client.data.Wanted.Here }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Eyebrow("Lately", Modifier.weight(1f))
            if (done.isNotEmpty()) GlassButton("Clear finished", JbIcons.close, { scope.launch {
                var failed = 0
                done.forEach { r -> runCatching { board.seerr?.forgetRequest(r.id) }.onFailure { failed++ } }
                if (failed == 0) tell("Cleared ${done.size} from the list", false) else tell("Couldn't clear $failed of them", true)
                changed()
            } }, small = true)
        }
        RequestGrid(recent, compact, scanning = { searches[it.id] == Search.Looking }, waits = { r ->
            // said yes to, but it can't come yet (no good copy, not out to watch at home): "Requested", and why
            val st = searches[r.id]
            val nothing = if (r.tv) copies.nowhere else copies.waits[r.tmdbId] == true
            if (st != null) st == Search.None else r.state == 2 && (nothing && r.wanted == app.sykino.client.data.Wanted.Asked ||
                r.wanted == app.sykino.client.data.Wanted.Coming && (r.quiet || nothing))
        }, status = { r ->
            searches[r.id]?.let { return@RequestGrid it.label }
            when {
                r.state == 3 -> "Said no" to Jb.textFaint
                r.state == 4 -> "Failed" to bad
                // got and then removed from the server (watched and cleared, say): Seerr has nothing on it any more
                r.wanted == app.sykino.client.data.Wanted.None && r.state == 5 -> "Done" to Jb.textFaint
                r.wanted == app.sykino.client.data.Wanted.None -> "Not on the server" to Jb.textFaint
                else -> wantedLabel(r.tmdbId, r.tv, r.wanted) ?: ("On its way" to Color(0xFF8FB5E6))
            }
        }) { r ->
            // none of the sources had a copy: a way to look again, and to pick one by hand
            val none = !r.tv && r.state == 2 && r.tmdbId in copies.looked &&
                (r.wanted == app.sykino.client.data.Wanted.Asked || r.wanted == app.sykino.client.data.Wanted.Coming)
            // centred under the poster, however many there are
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
                if (none || r.id in searches) {
                    // in the button's own room, so the buttons beside it stay where they are
                    if (searches[r.id] == Search.Looking) Box(Modifier.size(CARD_ICON), contentAlignment = Alignment.Center) { Spinner(22.dp) }
                    // its page, with the copies every source has to pick from (a cinema one only when there's nothing better)
                    else if (none) CardIcon(JbIcons.download, "Choose a copy", Jb.accent) {
                        CopyPickerStart.tmdbId = r.tmdbId
                        Arrivals.open = Arrivals.wanted(r.tv, r.tmdbId, r.title)
                    }
                    if (searches[r.id] != Search.Looking) CardIcon(JbIcons.refresh, "Look again", Jb.accent) { scope.launch {
                        searches[r.id] = Search.Looking
                        val found = runCatching { board.lookAgain(r.tmdbId) }.onFailure { tell("Couldn't look: ${it.message}", true) }.getOrNull()
                        searches[r.id] = when (found) { true -> Search.Found; false -> Search.None; null -> Search.Still }
                        when (found) {
                            true -> tell("Found ${r.title} · downloading", false)
                            false -> tell("No copy of ${r.title} yet", false)
                            null -> {}
                        }
                        if (found == true) changed()
                    } }
                }
                // on the server (or on its way to it): deleted for good, films and shows alike
                val onServer = r.state != 3 && (r.wanted == app.sykino.client.data.Wanted.Here || r.wanted == app.sykino.client.data.Wanted.Some ||
                    r.wanted == app.sykino.client.data.Wanted.Coming || r.wanted == app.sykino.client.data.Wanted.Asked)
                if (onServer && (!r.tv || r.jellyfinId != null))
                    CardIcon(JbIcons.trash, "Delete from the server", Jb.danger) { onDelete(r) }
                // off the list only (whatever's on the server stays)
                CardIcon(JbIcons.close, "Remove from the list", Jb.text) { scope.launch {
                    runCatching { board.seerr?.forgetRequest(r.id) }.onSuccess { tell("${r.title} is off the list", false) }.onFailure { tell("Couldn't: ${it.message}", true) }
                    changed()
                } }
            }
        }
    }
}

/**
 * Requests as a grid of small posters: each with its name, what it is and who asked, its state on the poster, and its
 * buttons under it ([actions]). As many across as fit (two on a narrow phone).
 */
@Composable
private fun RequestGrid(list: List<FilmRequest>, compact: Boolean, scanning: (FilmRequest) -> Boolean = { false },
                        /** "Requested", with why it isn't coming yet, in place of its [status]. */ waits: (FilmRequest) -> Boolean = { false },
                        status: (@Composable (FilmRequest) -> Pair<String, Color>?)? = null, actions: @Composable ColumnScope.(FilmRequest) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val gap = 10.dp
        val cols = ((maxWidth + gap) / ((if (compact) 150.dp else 168.dp) + gap)).toInt().coerceAtLeast(2)
        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            list.chunked(cols).forEach { line ->
                Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                    line.forEach { r ->
                        Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(panelFill).border(1.dp, hairline, RoundedCornerShape(14.dp))
                            .padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(9.dp)).background(Color.White.copy(alpha = 0.06f))
                                .searchSweep(scanning(r))) {
                                r.poster?.let { coil3.compose.AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                                val waiting = waits(r)
                                (if (waiting) requestedLabel else status?.invoke(r))?.let { (text, color) ->
                                    val chip = @Composable {
                                        Row(Modifier.clip(RoundedCornerShape(50)).background(Color(0xE6101014)).padding(horizontal = 8.dp, vertical = 3.dp),
                                            verticalAlignment = Alignment.CenterVertically) {
                                            Text(text, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = color, maxLines = 1, softWrap = false)
                                            if (waiting) ChipInfo(color, 12.dp)
                                        }
                                    }
                                    val at = Modifier.align(Alignment.BottomStart).padding(6.dp)
                                    if (waiting) WhyRequested(r.tmdbId, r.tv, at, tap = true) { chip() } else Box(at) { chip() }
                                }
                            }
                            Column {
                                Text(r.title, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val what = if (r.tv) (if (r.seasons.isEmpty()) "Show" else "Show · S${r.seasons.joinToString(", S")}") else "Film"
                                Text(listOfNotNull(what, r.who.ifBlank { null }, r.at?.let(::ago)).joinToString(" · "),
                                    fontSize = 11.5.sp, color = Jb.textFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            actions(r)
                        }
                    }
                    repeat(cols - line.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/**
 * The one name and password Sykino gave the apps' own pages when it set them up (qBittorrent's, Radarr's, Sonarr's,
 * Prowlarr's, Bazarr's), for opening them from outside the home; the password shows only when asked.
 */
@Composable
private fun SignInCard(user: String, password: String) {
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    var shown by remember { mutableStateOf(false) }
    GroupCard {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Signing in to the apps", fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
            Text("Opening qBittorrent, Radarr, Sonarr, Prowlarr, Bazarr or SABnzbd in a browser? They all ask for this. Seerr uses your Jellyfin name and password.",
                fontSize = 12.5.sp, color = Jb.textDim, lineHeight = 17.sp)
            @Composable fun line(label: String, value: String, extra: (@Composable () -> Unit)? = null) =
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(label, fontSize = 12.5.sp, color = Jb.textFaint, modifier = Modifier.width(74.dp))
                    Text(value, fontSize = 14.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, modifier = Modifier.weight(1f), maxLines = 1)
                    extra?.invoke()
                    GlassButton("Copy", null, { clipboard.setText(androidx.compose.ui.text.AnnotatedString(value)) }, small = true)
                }
            line("Name", user)
            line("Password", if (shown) password else "\u2022".repeat(12)) {
                GlassButton(if (shown) "Hide" else "Show", if (shown) JbIcons.eyeOff else JbIcons.eye, { shown = !shown }, small = true)
            }
            Text("For safety, change it in each app's settings. If you change qBittorrent's, put the new one in Change connections too.",
                fontSize = 12.sp, color = Color(0xFFE6B36B), lineHeight = 16.sp)
        }
    }
}

/** One choice in the open Download quality list: its name, the disk space it takes, a tick when it's the one in use. */
@Composable
private fun QualityOption(q: Quality, on: Boolean, start: Dp = 62.dp, onPick: () -> Unit) {
    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val focused by source.collectIsHighlightedAsState()
    Row(
        Modifier.fillMaxWidth().background(if (focused) Jb.focus.copy(alpha = 0.14f) else Color.Transparent)
            .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onPick)
            .padding(start = start, end = 16.dp, top = 11.dp, bottom = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(q.label + if (q == Quality.DEFAULT) " (recommended)" else "", fontSize = 14.sp,
                fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, color = if (on || focused) Jb.text else Jb.textDim)
            Text(q.size.replaceFirstChar { it.uppercase() }, fontSize = 12.5.sp, color = if (q == Quality.Uhd4k) Color(0xFFE6B36B) else Jb.textFaint)
        }
        if (on) androidx.compose.foundation.Image(JbIcons.check, null, Modifier.padding(start = 10.dp).size(16.dp),
            colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Jb.accent))
    }
}

/** Says yes to [r], first sending it to [place] (one of Jellyfin's folders) when there is one. */
private suspend fun approve(board: Board, r: FilmRequest, place: Place?, tell: (String, Boolean) -> Unit, changed: () -> Unit) {
    val seerr = board.seerr ?: return
    runCatching {
        place?.let { board.keep(it, r.tv); seerr.placeIn(r.id, it.arrPath) }
        seerr.approve(r.id)
    }
        .onSuccess { tell("${r.title} is on its way", false) }.onFailure { tell("Couldn't: ${it.message}", true) }
    changed()
}

/** Over the waiting requests when the films' drive is nearly full: how much is left, and Free up space. */
@Composable
private fun LowSpace(free: Long) = GroupCard {
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        IconTile(JbIcons.drive, Color(0xFFE6B36B))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("Only ${app.sykino.client.data.sizeWords(free)} left on the films' drive", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(if (free < app.sykino.client.data.DiskGuard.PAUSE) "New downloads are paused until there's room." else "A film takes about 2 to 5 GB. Free up space first, or say yes anyway.",
                fontSize = 12.5.sp, color = Jb.textFaint)
        }
        Spacer(Modifier.width(10.dp))
        GlassButton("Free up space", JbIcons.trash, { app.sykino.client.data.HealthLight.freeUp = true }, small = true)
    }
}

/** Under a waiting request: the folder its yes sends it to, and, when there are more, Change opens them right below. */
@Composable
private fun PlacePicker(place: Place, options: List<Place>, inCard: Boolean = false, onPick: (Place) -> Unit) {
    var open by remember { mutableStateOf(false) }
    // (in a small card: the line itself opens the choices, no room for a button beside it)
    Row(Modifier.fillMaxWidth().then(if (inCard) Modifier.clip(RoundedCornerShape(8.dp)).clickable { open = !open }.padding(vertical = 4.dp)
            else Modifier.padding(start = 72.dp, end = 14.dp, bottom = 10.dp)), verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.foundation.Image(JbIcons.folder, null, Modifier.size(15.dp), colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Jb.textFaint))
        Spacer(Modifier.width(if (inCard) 6.dp else 8.dp))
        Text(if (inCard) placeLabel(place, options) else "Goes to ${placeLabel(place, options)}", fontSize = if (inCard) 11.5.sp else 12.5.sp,
            color = Jb.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (options.size > 1 && !inCard) {
            Spacer(Modifier.width(10.dp))
            GlassButton(if (open) "Close" else "Change", if (open) JbIcons.close else JbIcons.folder, { open = !open }, small = true)
        }
    }
    androidx.compose.animation.AnimatedVisibility(open, enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.expandVertically(),
        exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.shrinkVertically()) {
        Column(Modifier.padding(bottom = 6.dp)) {
            options.forEach { p -> PlaceOption(placeLabel(p, options), p == place) { open = false; onPick(p) } }
        }
    }
}

/** One folder in an open [PlacePicker]: its name and room, a tick on the one in use. */
@Composable
private fun PlaceOption(label: String, on: Boolean, onPick: () -> Unit) {
    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val focused by source.collectIsHighlightedAsState()
    Row(
        Modifier.fillMaxWidth().background(if (focused) Jb.focus.copy(alpha = 0.14f) else Color.Transparent)
            .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onPick)
            .padding(start = 95.dp, end = 16.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 13.5.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, color = if (on || focused) Jb.text else Jb.textDim,
            modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (on) androidx.compose.foundation.Image(JbIcons.check, null, Modifier.padding(start = 10.dp).size(16.dp),
            colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Jb.accent))
    }
}

/** A folder as the owner added it in Jellyfin, its library when films are in more than one, and the room left. */
internal fun placeLabel(p: Place, all: List<Place>): String {
    val library = if (all.map { it.library }.distinct().size > 1) " (${p.library})" else ""
    return p.folder + library + (p.free?.takeIf { it > 0 }?.let { " \u00b7 ${bytes(it)} free" } ?: "")
}

private fun ago(t: kotlin.time.Instant): String {
    val min = (nowMs() - t.toEpochMilli()) / 60_000
    return when { min < 1 -> "just now"; min < 60 -> "$min min ago"; min < 1440 -> "${min / 60} h ago"; else -> "${min / 1440} days ago" }
}

// --- Downloads -------------------------------------------------------------------------------------

@Composable
private fun DownloadsTab(board: Board, list: List<Fetching>?, asked: List<FilmRequest>, compact: Boolean, tell: (String, Boolean) -> Unit,
                         ask: (String, suspend () -> Unit) -> Unit, finding: Set<String>, onFindAnother: (Fetching) -> Unit, changed: () -> Unit) {
    val scope = rememberActionScope()
    // which shows, and which of their seasons, are folded out
    val open = remember { mutableStateMapOf<String, Boolean>() }
    if (list == null) { Waiting(); return }
    if (list.isEmpty()) NothingHere(JbIcons.download, "Nothing downloading", "Films and episodes on their way show here, with how long they'll take.")
    val active = list.filter { it.state == TransferState.Downloading }.distinctBy { it.download }
    // the whole picture first: how many are coming in and how fast
    if (active.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        StatusChip("${active.size} downloading", Jb.accent)
        speed(active.sumOf { it.speed })?.let { StatusChip("\u2193 $it in all", coming) }
    }

    @Composable fun OneDownload(d: Fetching, others: List<Fetching> = emptyList(), inShow: Boolean = false) =
        DownloadRow(d, others.size + 1, inShow, compact, d.key in finding,
            onPause = { scope.launch { runCatching { if (d.state == TransferState.Paused) board.resume(d) else board.pause(d) }
                .onFailure { tell("Couldn't: ${it.message}", true) }; changed() } },
            onFindAnother = { onFindAnother(d) },
            onRemove = {
                val q = d.queue
                val name = if (!inShow || q?.season == null) d.title else "${d.title} S${q.season}" + if (others.isEmpty() && q.episode != null) " E${q.episode}" else ""
                ask(if (q != null) "Stop downloading $name? It can be requested again later." else "Remove $name?") { board.remove(d, others) }
            })

    if (list.isNotEmpty()) GroupCard {
        // a show's episodes together in one row, folded up until asked for; everything else by itself
        list.groupBy { d -> d.queue?.seriesId?.let { "show$it" } ?: d.key }.entries.forEachIndexed { i, (id, items) ->
            if (i > 0) RowLine()
            if (items.size == 1) { OneDownload(items[0]); return@forEachIndexed }
            val seasons = items.groupBy { it.queue?.season ?: 0 }.toList().sortedBy { it.first }
            val shown = open[id] == true
            ShowDownloads(items, seasons.map { it.first }, shown, compact) { open[id] = !shown }
            if (shown) seasons.forEach { (season, episodes) ->
                // one season only: its episodes at once, without a second fold
                val seasonId = "$id/$season"
                val unfolded = seasons.size == 1 || open[seasonId] == true
                if (seasons.size > 1) { RowLine(); SeasonLine(season, episodes, unfolded) { open[seasonId] = !unfolded } }
                // (a whole season in one download is one line, not the same line for every episode)
                if (unfolded) episodes.sortedBy { it.queue?.episode ?: 0 }.groupBy { it.download }.values.forEach { same ->
                    RowLine(); OneDownload(same[0], same.drop(1), inShow = true)
                }
            }
        }
    }

    // said yes to, but nothing to download yet: listed too, with why, or it looks as if the request got lost
    val moving = list.mapNotNull { d -> d.queue?.tmdbId?.let { (d.queue.service == Service.Sonarr) to it } }.toSet()
    val later = asked.filter { it.state == 2 && (it.wanted == app.sykino.client.data.Wanted.Asked || it.wanted == app.sykino.client.data.Wanted.Coming) &&
        (it.tv to it.tmdbId) !in moving }.distinctBy { it.tv to it.tmdbId }
    if (later.isNotEmpty()) {
        Eyebrow("Not downloading yet", Modifier.padding(top = 6.dp))
        GroupCard { later.forEachIndexed { i, r -> if (i > 0) RowLine(); LaterRow(r) } }
    }
}

private val coming = Color(0xFF8FD2B0)

/** Opens the film's or show's own page from Downloads; Back comes back to Downloads, not to Server admin's first page. */
private fun openTitle(tv: Boolean, tmdbId: Int, title: String) {
    AdminStart.tab = 5; AdminStart.automationTab = Tab.Downloads.name
    Arrivals.open = Arrivals.title(tv, tmdbId, title)
}

/** A download's poster and words, opening the film's or show's page (not an episode's) when it's known which one it is. */
@Composable
private fun TitleSpot(d: Fetching, modifier: Modifier, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    val tmdbId = d.queue?.tmdbId
    if (tmdbId == null) Row(modifier, verticalAlignment = Alignment.CenterVertically, content = content)
    else Hit({ openTitle(d.queue.service == Service.Sonarr, tmdbId, d.title) }, RoundedCornerShape(10.dp), modifier) { lit ->
        Row(Modifier.fillMaxWidth().background(if (lit) Color.White.copy(alpha = 0.05f) else Color.Transparent), verticalAlignment = Alignment.CenterVertically, content = content)
    }
}

@Composable
private fun DownloadPoster(d: Fetching, tint: Color) {
    if (d.poster != null) AsyncImage(d.poster, null, Modifier.width(46.dp).height(69.dp).clip(RoundedCornerShape(8.dp)).background(Color.White.copy(alpha = 0.06f)),
        contentScale = ContentScale.Crop)
    else IconTile(when { d.state == TransferState.Paused -> JbIcons.pause; d.queue?.service == Service.Sonarr || d.transfer?.name?.contains(Regex("S\\d\\d", RegexOption.IGNORE_CASE)) == true -> JbIcons.tv; else -> JbIcons.film }, tint, 38.dp)
}

/** One download: a film or an episode, or ([episodes] over 1) a season that comes as one. [inShow]: under its show's row, so smaller and without the poster. */
@Composable
private fun DownloadRow(d: Fetching, episodes: Int, inShow: Boolean, compact: Boolean, finding: Boolean, onPause: () -> Unit, onFindAnother: () -> Unit, onRemove: () -> Unit) {
    val paused = d.state == TransferState.Paused
    val tint = when { d.problem != null || d.state == TransferState.Failed -> bad; d.state == TransferState.Downloading -> Jb.accent; else -> Jb.textDim }
    val buttons = @Composable {
        if (d.transfer != null) JbButton(null, onPause, icon = if (paused) JbIcons.play else JbIcons.pause, round = true, description = if (paused) "Go on" else "Pause")
        if (d.queue != null) JbButton(null, onFindAnother, icon = JbIcons.refresh, round = true,
            description = if (finding) "Looking for another copy" else "Find another copy")
        JbButton(null, onRemove, icon = JbIcons.trash, round = true, description = "Remove")
    }
    Column(Modifier.fillMaxWidth().padding(start = if (inShow && !compact) 32.dp else 14.dp, end = 14.dp, top = if (inShow) 8.dp else 14.dp, bottom = if (inShow) 10.dp else 14.dp),
        verticalArrangement = Arrangement.spacedBy(if (inShow) 6.dp else 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (inShow) Column(Modifier.weight(1f)) {
                Text(if (episodes > 1) "$episodes episodes in one download" else d.detail ?: d.title, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = if (compact) 2 else 1, overflow = TextOverflow.Ellipsis)
                d.problem?.let { Text(it, fontSize = 12.sp, color = bad, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            } else TitleSpot(d, Modifier.weight(1f)) {
                DownloadPoster(d, tint)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(d.title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val line = listOfNotNull(d.detail, d.problem).joinToString(" \u00b7 ")
                    if (line.isNotEmpty()) Text(line, fontSize = 12.5.sp, color = if (d.problem != null) bad else Jb.textFaint, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.width(10.dp))
            Text("${(d.fraction * 100).toInt()}%", fontSize = if (inShow) 15.sp else 20.sp, fontWeight = FontWeight.Bold, color = tint, maxLines = 1)
            if (!compact) { Spacer(Modifier.width(10.dp)); buttons() }
        }
        DownloadBar(d.fraction, d.problem != null, d.state == TransferState.Downloading, if (inShow) 5.dp else 8.dp)
        // speed, time left and size as little tags, the state when it isn't simply downloading
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (d.state == TransferState.Downloading) {
                speed(d.speed)?.let { StatusChip("\u2193 $it", coming) }
                d.etaSeconds?.let { StatusChip("${duration(it)} left", Jb.text) }
            } else StatusChip(stateWords(d), tint)
            if (finding) StatusChip("Looking for another copy\u2026", Color(0xFF8FB5E6))
            if (d.size > 0) StatusChip("${bytes((d.size * d.fraction).toLong())} of ${bytes(d.size)}", Jb.textDim)
            if (!inShow) (d.transfer?.service ?: d.queue?.service)?.let { StatusChip(it.label, Jb.textFaint) }
        }
        // a phone: under it all, so the name has the whole width
        if (compact) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) { buttons() }
    }
}

/** How far several downloads are together, by their sizes (a season in one download counts once). */
private fun together(items: List<Fetching>): Float {
    val each = items.distinctBy { it.download }
    val size = each.sumOf { it.size }
    return if (size > 0) (each.sumOf { it.size * it.fraction.toDouble() } / size).toFloat() else each.map { it.fraction }.average().toFloat()
}

/** A show with several episodes on their way, as one row: how far they are together, and Expand for each of them. */
@Composable
private fun ShowDownloads(items: List<Fetching>, seasons: List<Int>, open: Boolean, compact: Boolean, onToggle: () -> Unit) {
    val first = items[0]
    val each = items.distinctBy { it.download }
    val active = each.filter { it.state == TransferState.Downloading }
    val fraction = together(items)
    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TitleSpot(first, Modifier.weight(1f)) {
                DownloadPoster(first, Jb.textDim)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(first.title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    // "2–6" when they follow on from each other, else "2, 4, 5"
                    val which = if (seasons.size > 2 && seasons.last() - seasons.first() == seasons.size - 1) "${seasons.first()}\u2013${seasons.last()}" else seasons.joinToString(", ")
                    Text(if (seasons.size == 1) "Season $which \u00b7 ${items.size} episodes" else "Seasons $which \u00b7 ${items.size} episodes",
                        fontSize = 12.5.sp, color = Jb.textFaint, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.width(10.dp))
            Text("${(fraction * 100).toInt()}%", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = if (active.isNotEmpty()) Jb.accent else Jb.textDim, maxLines = 1)
            if (!compact) { Spacer(Modifier.width(10.dp)); GlassButton(if (open) "Collapse" else "Expand", null, onToggle, small = true) }
        }
        DownloadBar(fraction, false, active.isNotEmpty())
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val bytesPerSecond = active.sumOf { it.speed }
            val size = each.sumOf { it.size }
            if (active.isNotEmpty()) StatusChip("${active.size} downloading", Jb.accent)
            speed(bytesPerSecond)?.let { StatusChip("\u2193 $it", coming) }
            each.count { it.state == TransferState.Waiting }.let { if (it > 0) StatusChip("$it waiting", Jb.textDim) }
            each.count { it.state == TransferState.Paused }.let { if (it > 0) StatusChip("$it paused", Jb.textDim) }
            each.count { it.state == TransferState.Stuck }.let { if (it > 0) StatusChip("Nobody's sharing $it of them", Color(0xFFE6B36B)) }
            each.count { it.state == TransferState.Failed || it.problem != null }.let { if (it > 0) StatusChip("$it with a problem", bad) }
            if (size > 0) StatusChip("${bytes((size * fraction.toDouble()).toLong())} of ${bytes(size)}", Jb.textDim)
        }
        if (compact) GlassButton(if (open) "Collapse" else "Expand", null, onToggle, Modifier.fillMaxWidth(), small = true)
    }
}

/** One season of an expanded show, opening onto its episodes. */
@Composable
private fun SeasonLine(season: Int, episodes: List<Fetching>, open: Boolean, onToggle: () -> Unit) =
    Hit(onToggle, RoundedCornerShape(0.dp), Modifier.fillMaxWidth()) { lit ->
        Row(Modifier.fillMaxWidth().background(Color.White.copy(alpha = if (lit) 0.06f else 0.02f)).padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Image(JbIcons.chevron, null, Modifier.size(13.dp).rotate(if (open) 90f else 0f), colorFilter = ColorFilter.tint(Jb.textDim))
            Spacer(Modifier.width(10.dp))
            Text(if (season == 0) "Specials" else "Season $season", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(10.dp))
            Text(if (episodes.size == 1) "1 episode" else "${episodes.size} episodes", fontSize = 12.5.sp, color = Jb.textFaint, modifier = Modifier.weight(1f), maxLines = 1)
            Text("${(together(episodes) * 100).toInt()}%", fontSize = 14.sp, fontWeight = FontWeight.Bold,
                color = if (episodes.any { it.state == TransferState.Downloading }) Jb.accent else Jb.textDim)
        }
    }

/** Something said yes to that nothing downloads for yet, with why; opens its page. */
@Composable
private fun LaterRow(r: FilmRequest) {
    val requests = LocalRequests.current
    val why by androidx.compose.runtime.produceState<Pair<String, String>?>(null, r.tv, r.tmdbId, requests) {
        value = runCatching { requests?.whyNotYet(r.tmdbId, r.tv) }.getOrNull()?.words(r.tv)
    }
    Hit({ openTitle(r.tv, r.tmdbId, r.title) }, RoundedCornerShape(0.dp), Modifier.fillMaxWidth()) { lit ->
        Row(Modifier.fillMaxWidth().background(Color.White.copy(alpha = if (lit) 0.05f else 0f)).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(34.dp, 51.dp).clip(RoundedCornerShape(6.dp)).background(Jb.surface), contentAlignment = Alignment.Center) {
                Image(if (r.tv) JbIcons.tv else JbIcons.film, null, Modifier.size(14.dp), colorFilter = ColorFilter.tint(Jb.textFaint))
                r.poster?.let { RowImage(it, Modifier.fillMaxSize()) }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(r.title, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                why?.let { Text(it.first, fontSize = 12.5.sp, color = Color(0xFFE6B36B), maxLines = 1) }
                Text(why?.second ?: "Looking now. It comes by itself if a copy turns up.", fontSize = 12.5.sp, color = Jb.textFaint, lineHeight = 17.sp)
            }
        }
    }
}

/** "Find another" open for download [d]: the quality it downloads in [now] and the one [picked] (null: the owner's own). */
private data class Swap(val d: Fetching, val now: Quality?, val picked: Quality?)

private fun resolutionWords(r: Int) = when { r >= 2160 -> "4K"; r > 0 -> "${r}p"; else -> null }

private fun stateWords(d: Fetching): String = when (d.state) {
    TransferState.Downloading -> "Downloading"
    TransferState.Paused -> "Paused"
    TransferState.Waiting -> "Waiting its turn"
    TransferState.Checking -> "Checking"
    TransferState.Stuck -> "Nobody's sharing it right now"
    TransferState.Seeding, TransferState.Done -> "Done, moving it in"
    TransferState.Failed -> "Failed"
}

private fun speed(bytes: Long) = if (bytes <= 0) null else if (bytes > 1_000_000) "%.1f MB/s".fmt(bytes / 1e6) else "${bytes / 1000} kB/s"
private fun bytes(b: Long) = if (b >= 1_000_000_000) "%.1f GB".fmt(b / 1e9) else if (b >= 1_000_000) "%.0f MB".fmt(b / 1e6) else "${b / 1000} kB"
internal fun duration(s: Long) = when { s < 90 -> "${s}s"; s < 5400 -> "${s / 60} min"; s < 172_800 -> "${s / 3600} h ${s % 3600 / 60} min"; else -> "${s / 86400} days" }

/** The progress, easing from one reading to the next; a soft light runs along it while it's downloading. */
@Composable
internal fun DownloadBar(fraction: Float, bad: Boolean, moving: Boolean, height: Dp = 8.dp) {
    val shown by androidx.compose.animation.core.animateFloatAsState(fraction.coerceIn(0f, 1f), androidx.compose.animation.core.tween(900), label = "fetch")
    // the light only runs while it's downloading (a still bar draws no frames)
    val sweep by endlessWhile(moving, 0f, 1f,
        androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(1800, easing = androidx.compose.animation.core.LinearEasing)), label = "sweepAt")
    val color = if (bad) app.sykino.client.ui.bad else Jb.accent
    Box(Modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.08f))) {
        Box(Modifier.fillMaxWidth(shown).height(height).clip(RoundedCornerShape(50))
            .background(Brush.horizontalGradient(listOf(color.copy(alpha = 0.7f), color)))
            .drawWithContent {
                drawContent()
                if (moving && size.width > 0f) {
                    val w = size.width * 0.3f; val x = (size.width + w) * sweep - w
                    drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.28f), Color.Transparent), startX = x, endX = x + w))
                }
            })
    }
}

// --- Coming up, Missing ----------------------------------------------------------------------------

/**
 * The gaps: films missing from franchises the server has, and episodes missing from its shows. Only listed; nothing
 * downloads by itself. Get it fetches one (a film is asked for in Seerr), Ignore hides it on this device.
 */
@Composable
private fun MissingTab(board: Board, list: List<Missing>?, tell: (String, Boolean) -> Unit) {
    val scope = rememberActionScope()
    val api = LocalApi.current
    // what any admin said Ignore to, kept on the server (this device's old ones join them once)
    val prefs = app.sykino.client.LocalPlatform.current.prefs("ready")
    var ignored by remember { mutableStateOf(prefs.getStringSet("missing-ignored")) }
    LaunchedEffect(api) {
        val server = api?.let { runCatching { it.missingIgnored() }.getOrNull() } ?: return@LaunchedEffect
        val mine = prefs.getStringSet("missing-ignored")
        ignored = server + mine
        if (mine.isNotEmpty() && !server.containsAll(mine) && runCatching { api.setMissingIgnored(server + mine) }.isSuccess)
            prefs.putStringSet("missing-ignored", emptySet())
    }
    // asked for here: gone from the list until the next look shows it downloading (kept while the tab reloads)
    var fetched by remember { mutableStateOf(emptySet<String>()) }
    // being looked for now, and episodes looked for that weren't found yet
    var looking by remember { mutableStateOf(emptySet<String>()) }
    var notFound by remember { mutableStateOf(emptySet<String>()) }
    if (list == null) { Waiting(); return }
    fun key(m: Missing) = "${m.service}:${m.tmdbId ?: m.id}"
    val list = list.filter { key(it) !in ignored && key(it) !in fetched }
    if (list.isEmpty()) { NothingHere(JbIcons.check, "Nothing missing", "Every film of your franchises and every episode of your shows is on your server."); return }
    // three groups, each opened and closed by its heading: films, episodes, and what was asked for but has no copy yet
    val waitingForCopy = list.filter { (key(it) in notFound || it.tmdbId == null && it.wanted) && key(it) !in looking }
    val films = list.filter { it.tmdbId != null && it !in waitingForCopy }
    val episodes = list.filter { it.tmdbId == null && it !in waitingForCopy }
    var filmsOpen by remember { mutableStateOf(true) }
    var episodesOpen by remember { mutableStateOf(true) }
    var waitingOpen by remember { mutableStateOf(false) }

    @Composable fun MissingRow(m: Missing) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            // the film's poster (the show's for an episode); the plain sign while there's none
            Box(Modifier.size(40.dp, 60.dp).clip(RoundedCornerShape(6.dp)).background(Jb.surface).searchSweep(key(m) in looking), contentAlignment = Alignment.Center) {
                Image(if (m.service == Service.Radarr) JbIcons.film else JbIcons.tv, null, Modifier.size(16.dp), colorFilter = ColorFilter.tint(Jb.textFaint))
                m.poster?.let { RowImage(it, Modifier.fillMaxSize()) }
            }
            Spacer(Modifier.width(12.dp))
            val k = key(m)
            Column(Modifier.weight(1f)) {
                Text(m.title, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                m.detail?.let { Text(it, fontSize = 12.5.sp, color = Jb.textFaint, maxLines = 1) }
                if (k in looking) Text("Looking everywhere\u2026", fontSize = 12.5.sp, color = Jb.accent, maxLines = 1)
            }
            GlassButton("Ignore", null, { scope.launch {
                ignored = ignored + key(m)
                // on the server for every admin; kept here too when it can't be reached right now
                val saved = api?.let { a -> runCatching { a.setMissingIgnored(runCatching { a.missingIgnored() }.getOrDefault(emptySet()) + ignored) }.isSuccess } == true
                if (!saved) prefs.putStringSet("missing-ignored", prefs.getStringSet("missing-ignored") + key(m))
                tell("Ignoring ${m.title}", false)
            } }, small = true)
            Spacer(Modifier.width(8.dp))
            if (k in looking) Spinner(20.dp)
            else GlassButton(if (m in waitingForCopy) "Look again" else "Get it", JbIcons.download, { scope.launch {
                looking = looking + k
                runCatching { board.getIt(m) }
                    .onSuccess { onItsWay ->
                        if (onItsWay) { fetched = fetched + k; notFound = notFound - k; tell("Found ${m.title} · on its way", false) }
                        else {
                            notFound = notFound + k
                            if (m.tmdbId != null) waitingOpen = true
                            tell("No copy of ${m.title} yet", false)
                        }
                    }
                    .onFailure { tell("Couldn't: ${it.message}", true) }
                looking = looking - k
            } }, small = true)
        }
    }

    @Composable fun Group(title: String, items: List<Missing>, open: Boolean, onToggle: () -> Unit, note: String? = null) {
        if (items.isEmpty()) return
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onToggle).padding(vertical = 6.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text("  ${items.size}", fontSize = 14.sp, color = Jb.textFaint, modifier = Modifier.weight(1f))
            Text(if (open) "Hide" else "Show", fontSize = 13.sp, color = Jb.textDim)
        }
        if (open) {
            note?.let { Text(it, fontSize = 12.5.sp, color = Jb.textFaint, lineHeight = 17.sp, modifier = Modifier.padding(start = 4.dp, bottom = 4.dp)) }
            GroupCard { items.take(150).forEachIndexed { i, m -> if (i > 0) RowLine(); MissingRow(m) } }
        }
    }

    Group("Films", films, filmsOpen, { filmsOpen = !filmsOpen })
    Group("Episodes", episodes, episodesOpen, { episodesOpen = !episodesOpen })
    Group("Waiting for a copy", waitingForCopy, waitingOpen, { waitingOpen = !waitingOpen },
        note = "Asked for, but none of your sources had a copy. Radarr and Sonarr only notice new uploads (it checks every 15 minutes, " +
            "for as long as they're wanted), so an older episode may never turn up by itself: Look again searches every source now.")
}

// --- Sources, Health -------------------------------------------------------------------------------

@Composable
private fun SourcesTab(keys: AutomationKeys, list: List<Indexer>?, onAdd: () -> Unit, onOpen: (Int) -> Unit) {
    val prowlarr = keys[Service.Prowlarr]
    if (prowlarr == null) { NothingHere(JbIcons.search, "Prowlarr isn't connected", "Prowlarr keeps the places films are found. Connect it on the Health tab."); return }
    if (list == null) { Waiting(); return }
    if (list.isEmpty()) NothingHere(JbIcons.search, "No sources yet", "Nothing can be found until you add where downloads come from. Sykino comes with none.")
    else GroupCard {
        list.forEachIndexed { i, x ->
            if (i > 0) RowLine()
            // a tap opens it: change what it asks for, switch it off, or remove it
            Hit({ onOpen(x.id) }, RoundedCornerShape(0.dp), Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                    // how its last try here went (added or saved just now), else what Prowlarr remembers
                    val tried = app.sykino.client.data.SourceChecks.state[x.id]
                    Column(Modifier.weight(1f)) {
                        Text(x.name, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Text(x.protocol.replaceFirstChar { it.uppercase() }, fontSize = 12.5.sp, color = Jb.textFaint)
                        when (tried) {
                            is app.sykino.client.data.SourceChecks.Problem -> Text(tried.words, fontSize = 12.5.sp, color = Jb.textDim, lineHeight = 17.sp)
                            app.sykino.client.data.SourceChecks.Checking -> Text("Prowlarr is trying it. Some sites take a minute or two.", fontSize = 12.5.sp, color = Jb.textFaint, lineHeight = 17.sp)
                            app.sykino.client.data.SourceChecks.Works -> Text("Prowlarr tried it just now: it found films there.", fontSize = 12.5.sp, color = Jb.textFaint, lineHeight = 17.sp)
                            else -> {}
                        }
                    }
                    when {
                        !x.enabled -> StatusChip("Off", Jb.textFaint)
                        tried == app.sykino.client.data.SourceChecks.Checking -> StatusChip("Checking…", Color(0xFF8FB5E6))
                        tried is app.sykino.client.data.SourceChecks.Problem -> StatusChip("Not answering", Color(0xFFE8C27E))
                        tried == app.sykino.client.data.SourceChecks.Works -> StatusChip("Working", Color(0xFF8FD2B0))
                        !x.ok -> StatusChip("Failing", bad)
                        else -> StatusChip("Working", Color(0xFF8FD2B0))
                    }
                    androidx.compose.material3.Icon(JbIcons.chevron, null, Modifier.padding(start = 8.dp).size(16.dp), tint = Jb.textFaint)
                }
            }
        }
    }
    GlassButton("Add a source", JbIcons.plus, onAdd)
    FlareSolverrCard(keys)
}

/** The FlareSolverr command for doing it by hand (Linux and Windows alike, in a terminal). */
private const val FLARE_RUN = "docker run -d --name sykino-flaresolverr --restart unless-stopped -p 8191:8191 ghcr.io/flaresolverr/flaresolverr:v3.5.2"

/**
 * What FlareSolverr is for, in plain words, under the sources. On the server's own PC a setup from before Sykino brought
 * it gets it here, once, by itself; when that can't happen, the steps to do it by hand.
 */
@Composable
private fun FlareSolverrCard(keys: AutomationKeys) {
    val api = LocalApi.current
    val installer = LocalPlatform.current.automationInstaller?.takeIf { keys.installed && it.installed() && it.addsFlareSolverr }
    var on by remember { mutableStateOf(keys[Service.FlareSolverr] != null) }
    // what Prowlarr says at once, before its slower test: null still asking, "" it has none, else the address it uses
    var host by remember { mutableStateOf<String?>(null) }
    var finding by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var tries by remember { mutableStateOf(0) }
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    // switched off by the owner; and what Prowlarr says about it now (null: still looking)
    var off by remember { mutableStateOf(keys.flareOff) }
    var flare by remember { mutableStateOf<app.sykino.client.data.ArrClient.Flare?>(null) }
    var looked by remember { mutableStateOf(0) }
    var switching by remember { mutableStateOf(false) }
    val prowlarr = keys[Service.Prowlarr]?.let { app.sykino.client.data.ArrClient(it) }
    val scope = rememberActionScope()
    LaunchedEffect(on, off, looked) {
        flare = null
        if (prowlarr == null) { host = ""; return@LaunchedEffect }
        // quickly first: whether Prowlarr has one at all, so it never says "Not set up" while its test is still going
        runCatching { prowlarr.flareHost() }.onSuccess { h -> host = h ?: ""; if (h != null) on = true }
        if (off) return@LaunchedEffect
        // the slow test (a page sent through it) only on Check again: run each time the card opened, the tests queued
        // up behind each other on a modest computer and the card kept saying it wasn't set up
        val f = runCatching { prowlarr.flare(test = looked > 0) }.getOrElse { app.sykino.client.data.ArrClient.Flare(false, 0, 0, it.message ?: "Prowlarr didn't answer.") }
        // one the owner set up themselves (often only reachable inside Docker, so never in Sykino's own list) counts
        // as set up once Prowlarr has it: it said "Not set up" beside a FlareSolverr that was working
        if (!on && f.problem != app.sykino.client.data.ArrClient.FLARE_MISSING) on = true
        if (on) flare = f
    }
    fun switch(to: Boolean) {
        if (api == null || prowlarr == null || switching) return
        switching = true
        scope.launch {
            val error = runCatching {
                prowlarr.setFlare(to)
                val now = api.automationKeys() ?: keys
                api.saveAutomationKeys(now.copy(flareOff = !to))
            }.exceptionOrNull()
            if (error == null) off = !to else problem = error.message
            switching = false
            looked++
        }
    }
    LaunchedEffect(tries) {
        if (on || installer == null || api == null) return@LaunchedEffect
        // never a second one beside one Prowlarr already has
        if (prowlarr != null && runCatching { prowlarr.flare(test = false).problem != app.sykino.client.data.ArrClient.FLARE_MISSING }.getOrDefault(true)) return@LaunchedEffect
        adding = true
        val quiet = object : app.sykino.client.data.SetupProgress { override fun step(s: app.sykino.client.data.SetupStep) {}; override fun fraction(f: Float?) {}; override fun log(line: String) {} }
        problem = runCatching { app.sykino.client.data.AutomationSetup(api, installer, null).addFlareSolverr(quiet) }.getOrElse { it.message ?: "it stopped" }
        // installed and kept is On, even when linking it to a source had a hiccup (the next setup look finishes that)
        on = problem == null || runCatching { api.automationKeys()?.get(Service.FlareSolverr) }.getOrNull() != null
        if (on) problem = null
        adding = false
    }
    GroupCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("FlareSolverr", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                when {
                    adding || switching || finding -> Spinner(18.dp)
                    on && off -> StatusChip("Off", Jb.textDim)
                    on && flare == null -> StatusChip("Checking\u2026", Color(0xFF8FB5E6))
                    on && flare?.problem == null && flare?.linked == true -> StatusChip(if (looked > 0) "Working" else "Connected", Color(0xFF8FD2B0))
                    on && flare?.problem == app.sykino.client.data.ArrClient.FLARE_SLOW -> StatusChip("Slow", Color(0xFFE6B36B))
                    on -> StatusChip("Not working", bad)
                    host == null -> StatusChip("Checking\u2026", Color(0xFF8FB5E6))
                    else -> StatusChip("Not set up", Color(0xFFE8C27E))
                }
            }
            Text("Some sites first check that a person, not a program, is visiting (the \"Checking your browser\" page). " +
                "Without help, Prowlarr stops there and those sources find nothing. FlareSolverr gets past that check, only when a site " +
                "shows it, so your sources keep working.", fontSize = 13.sp, color = Jb.textDim, lineHeight = 19.sp)
            if (on && prowlarr != null) {
                ToggleRow("Use it for my sources", !off, ::switch)
                val f = flare
                when {
                    off -> Text("Off: sources that show a site check find nothing until it's on again.", fontSize = 12.5.sp, color = Jb.textFaint, lineHeight = 18.sp)
                    f == null -> Text(if (looked > 0) "Prowlarr is sending a page through it" + (host?.ifBlank { null }?.let { " at $it" } ?: "") +
                        ". This can take up to a minute\u2026" else "Asking Prowlarr\u2026", fontSize = 12.5.sp, color = Jb.textFaint, lineHeight = 18.sp)
                    f.problem == app.sykino.client.data.ArrClient.FLARE_SLOW -> {
                        Text("It's running and Prowlarr reaches it, but it took over a minute to get a page through. It still helps; " +
                            "if sites keep failing, give its Docker container more memory or CPU.", fontSize = 12.5.sp, color = Color(0xFFE6B36B), lineHeight = 18.sp)
                        GlassButton("Check again", JbIcons.refresh, { looked++ }, small = true)
                    }
                    f.problem != null -> {
                        Text(f.problem, fontSize = 13.sp, color = bad, lineHeight = 18.sp)
                        GlassButton("Check again", JbIcons.refresh, { looked++ }, small = true)
                    }
                    !f.linked -> {
                        Text("Prowlarr has it but doesn't use it for any source.", fontSize = 13.sp, color = bad, lineHeight = 18.sp)
                        GlassButton("Fix it", JbIcons.refresh, { switch(true) }, small = true)
                    }
                    else -> {
                        Text((if (looked > 0) "Prowlarr got a page through it just now" else "Prowlarr has it") +
                            (host?.ifBlank { null }?.let { " at $it" } ?: "") +
                            ". ${f.tagged} of ${f.total} sources go through it when a site checks for a person.",
                            fontSize = 12.5.sp, color = Jb.textFaint, lineHeight = 18.sp)
                        GlassButton(if (looked > 0) "Check again" else "Test it", JbIcons.refresh, { looked++ }, small = true)
                    }
                }
                problem?.let { Text(it, fontSize = 13.sp, color = bad, lineHeight = 18.sp) }
            }
            if (!on && !adding && keys.installed) {
                // Sykino set these apps up: it adds FlareSolverr itself, never by hand (that could make a second one)
                problem?.let { Text("It couldn't be set up by itself: $it", fontSize = 13.sp, color = bad, lineHeight = 18.sp) }
                if (installer != null) GlassButton("Try again", JbIcons.refresh, { tries++ }, small = true)
                else Text("Open Sykino on the server's computer: it adds it there by itself.", fontSize = 12.5.sp, color = Jb.textFaint, lineHeight = 18.sp)
            } else if (!on && !adding && host != null) {
                problem?.let { Text(it, fontSize = 13.sp, color = bad, lineHeight = 18.sp) }
                // already running in Docker (Portainer, Docker Desktop, a compose file…): Prowlarr finds it and Sykino connects it
                Text("Already running FlareSolverr in Docker? Sykino has Prowlarr look for it and connects it to your sources.",
                    fontSize = 12.5.sp, color = Jb.textDim, lineHeight = 18.sp)
                if (prowlarr != null) GradientButton(if (finding) "Looking\u2026" else "Find and connect it", {
                    if (finding) return@GradientButton
                    finding = true; problem = null
                    scope.launch {
                        val found = runCatching { prowlarr.connectFlare(listOfNotNull(keys[Service.FlareSolverr]?.url)) }
                        found.onSuccess { h -> if (h != null) { on = true; host = h; looked++ }
                            else problem = "Prowlarr couldn't find a FlareSolverr. Check it's running (in Docker: the container's status is Running, port 8191), then try again." }
                            .onFailure { problem = "Couldn't: ${it.message}" }
                        finding = false
                    }
                }, busy = finding)
                Text("Not running yet? Start it from Docker with the image ghcr.io/flaresolverr/flaresolverr (port 8191), or with this command, " +
                    "then press Find and connect it.", fontSize = 12.5.sp, color = Jb.textFaint, lineHeight = 18.sp)
                Text(FLARE_RUN, fontSize = 12.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, color = Jb.text, lineHeight = 17.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GlassButton("Copy", null, { clipboard.setText(androidx.compose.ui.text.AnnotatedString(FLARE_RUN)) }, small = true)
                    if (installer != null) GlassButton("Try again", JbIcons.refresh, { tries++ }, small = true)
                }
            }
        }
    }
}

@Composable
private fun HealthTab(keys: AutomationKeys, list: List<ServiceHealth>?, sources: List<Indexer>?, onEdit: () -> Unit, onSources: () -> Unit,
                      onChanged: () -> Unit) {
    if (list == null) { Waiting(); return }
    // what Radarr and Sonarr can't do without, in plain steps
    val needs = if (!Edition.downloadTools) emptyList() else buildList {
        if (keys[Service.Prowlarr] == null) add("Prowlarr isn't connected. It keeps the sources Radarr and Sonarr search. Start it, then tap \"Change connections\" to add it. Sykino links it to Radarr and Sonarr for you.")
        else if (sources != null && sources.isEmpty()) add("Prowlarr has no sources yet. Open the Sources tab and add where downloads come from.")
        if (keys.downloader == null && keys.usenet == null) add("No download program is connected, so nothing can be downloaded. Connect qBittorrent (or another) with \"Change connections\".")
    }
    if (needs.isNotEmpty()) GroupCard {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("To finish setting up", fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
            needs.forEach { Text("• $it", fontSize = 12.5.sp, color = Jb.textDim, lineHeight = 17.sp) }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (keys[Service.Prowlarr] == null || (keys.downloader == null && keys.usenet == null)) GlassButton("Change connections", JbIcons.gear, onEdit, small = true)
                if (keys[Service.Prowlarr] != null && sources?.isEmpty() == true) GlassButton("Add a source", JbIcons.plus, onSources, small = true)
            }
        }
    }
    keys.downloader?.takeIf { Edition.downloadTools && keys.installed && it.service == Service.QBittorrent && it.password.isNotBlank() }?.let { q -> SignInCard(q.user, q.password) }
    // start, stop and restart: Sykino's own apps on this PC, and ones the person runs in Docker here themself
    val installer = LocalPlatform.current.automationInstaller
    val scope = rememberActionScope()
    var busy by remember { mutableStateOf<Service?>(null) }
    var said by remember { mutableStateOf<Pair<Service, String?>?>(null) }
    // stopped here on purpose: shown as Stopped, not as broken
    val stopped = remember { mutableStateMapOf<Service, Boolean>() }
    // what's broken first, so it's the first thing seen; then the usual order
    val sorted = list.sortedWith(compareBy({ !it.broken }, { it.link.service.step }))
    val power: (ServiceHealth, Boolean, Boolean) -> Unit = { h, on, again ->
        val service = h.link.service
        if (busy == null && installer != null) {
            busy = service
            scope.launch {
                val err = installer.power(service, h.link.url, on, again)
                said = service to (err ?: if (!on) "Stopped. Start it again here whenever you like." else "Started. It shows as working here within a minute.")
                if (err == null) { if (on) { stopped.remove(service); PcSwitch.woke(service) } else stopped[service] = true }
                busy = null
                onChanged()
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // one card a row on a phone: two side by side left each one too narrow for its address and buttons
        val columns = (maxWidth / 250.dp).toInt().coerceIn(1, 4)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            sorted.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { h ->
                        val can by produceState(false, h.link.url, installer) { value = installer?.let { runCatching { it.canPower(h.link.service, h.link.url) }.getOrDefault(false) } ?: false }
                        GroupCard(Modifier.weight(1f)) {
                            HealthEntry(h, sources, can, busy == h.link.service, stopped[h.link.service] == true && !h.ok,
                                said?.takeIf { it.first == h.link.service }?.second) { on, again -> power(h, on, again) }
                        }
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
    // Change connections and Link them together are in Server admin → Advanced
}

/** Each app's sign on its Health tile: what it's for. */
private fun serviceIcon(s: Service) = when (s) {
    Service.Seerr -> JbIcons.heart
    Service.Radarr -> JbIcons.film
    Service.Sonarr -> JbIcons.tv
    Service.Prowlarr -> JbIcons.search
    Service.Bazarr -> JbIcons.subtitles
    Service.Vpn -> JbIcons.shield
    Service.FlareSolverr -> JbIcons.lock
    else -> JbIcons.download
}

/** One app's health: name, what it does, where it is, its version or problem, its own warnings, and Restart when broken. */
@Composable
private fun HealthEntry(h: ServiceHealth, sources: List<Indexer>?, canPower: Boolean, busy: Boolean, stopped: Boolean, said: String?,
                        tile: Boolean = true, onPower: (on: Boolean, again: Boolean) -> Unit) {
    val notes = h.notes.filter { it.level != "ok" }.mapNotNull { n -> plainNote(n.message, sources)?.let { it to (n.level == "error") } }.distinctBy { it.first }
    // answering, but with something of its own to look at: not plain "Working"
    val chip: @Composable () -> Unit = {
        StatusChip(when { stopped -> "Stopped"; !h.ok && h.onlyOnServer -> "On the server"; h.starting -> "Starting"; !h.ok -> "Not working"; h.updating -> "Updating"; notes.any { it.second } -> "Needs a look"; else -> "Working" },
            when { stopped -> Jb.textFaint; !h.ok && h.onlyOnServer -> Jb.textFaint; h.starting -> Color(0xFFFFB547); !h.ok -> bad; h.updating || notes.any { it.second } -> Color(0xFFFFB547); else -> Color(0xFF8FD2B0) })
    }
    val state = if (h.starting) "Waking up, give it a minute" else h.problem ?: if (h.link.service == Service.Vpn) "Connected: downloads go through it" else "Version ${h.version}"
    val stateColor = if (!h.broken) Jb.textFaint else bad
    Column(Modifier.fillMaxWidth().padding(horizontal = if (tile) 12.dp else 14.dp, vertical = 11.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (tile) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(30.dp).clip(RoundedCornerShape(9.dp)).background(Jb.accent.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                    Image(serviceIcon(h.link.service), null, Modifier.size(16.dp), colorFilter = ColorFilter.tint(Jb.accent))
                }
                Spacer(Modifier.width(9.dp))
                Text(h.link.service.label, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                chip()
            }
            Text(h.link.service.does, fontSize = 12.5.sp, color = Jb.textDim, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 16.sp)
            Text(state, fontSize = 12.sp, color = stateColor, maxLines = 2, overflow = TextOverflow.Ellipsis)
            ServiceAddress(h.link)
        } else Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(h.link.service.label, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text(h.link.service.does, fontSize = 12.5.sp, color = Jb.textDim, maxLines = 1)
                ServiceAddress(h.link)
                Text(state, fontSize = 12.sp, color = stateColor, maxLines = 2)
            }
            chip()
        }
        notes.forEach { (text, error) -> Text("• $text", fontSize = 12.5.sp, color = if (error) bad else Jb.textDim, lineHeight = 17.sp) }
        // working: restart or stop; not answering (stopped or stuck): start
        if (canPower) Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (h.ok) {
                JbButton(null, { onPower(true, true) }, icon = JbIcons.refresh, round = true, iconSize = 16.dp, enabled = !busy, description = "Restart ${h.link.service.label}")
                JbButton(null, { onPower(false, false) }, icon = JbIcons.stop, round = true, iconSize = 15.dp, enabled = !busy, description = "Stop ${h.link.service.label}")
            } else JbButton(null, { onPower(true, true) }, icon = JbIcons.play, round = true, iconSize = 15.dp, enabled = !busy, description = "Start ${h.link.service.label}")
            if (busy) Spinner(18.dp)
        } else if (h.broken) Text("To restart it, restart the computer the server runs on.", fontSize = 12.5.sp, color = Jb.textDim, lineHeight = 17.sp)
        said?.let { Text(it, fontSize = 12.5.sp, color = Jb.textDim, lineHeight = 17.sp) }
    }
}

/** Services with a page of their own to open in a browser (FlareSolverr, the VPN's control and JDownloader have none). */
private val HAS_PAGE = setOf(Service.Seerr, Service.Radarr, Service.Sonarr, Service.Prowlarr, Service.Bazarr, Service.QBittorrent,
    Service.Sabnzbd, Service.Downarr, Service.Transmission, Service.Deluge, Service.UTorrent)

/**
 * Where a service is on the home network ("192.168.1.20:7878"), hidden until the eye is pressed, and Open for the ones
 * with a page. On the server's own computer an address kept as 127.0.0.1 shows as its home-network address instead,
 * so the one shown works from any device at home.
 */
@Composable
internal fun ServiceAddress(link: ServiceLink) {
    val platform = LocalPlatform.current
    val url = remember(link.url) {
        val u = runCatching { webAddress(link.url) }.getOrNull()
        val home = if (u?.host in app.sykino.client.data.LOOPBACK) app.sykino.client.data.Discovery.homeAddresses().firstOrNull()?.ip else null
        if (u == null || home == null) link.base
        else runCatching { u.rebuild(host = home).trimEnd('/') }.getOrDefault(link.base)
    }
    val address = remember(url) { url.removePrefix("http://").removePrefix("https://").trimEnd('/') }
    if (address.isBlank() || link.service == Service.JDownloader) return
    var shown by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { delay(1800); copied = false } }
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    // the address and its buttons on one line where they fit; on a narrow card (a phone) the buttons go under it
    // instead of on top of it
    androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        Text(if (shown) address else "\u2022".repeat(14), fontSize = 12.5.sp, color = Jb.textFaint,
            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
        JbButton(null, { shown = !shown }, icon = if (shown) JbIcons.eyeOff else JbIcons.eye, round = true, iconSize = 16.dp,
            description = if (shown) "Hide the address" else "Show the address")
        GlassButton(if (copied) "Copied" else "Copy", if (copied) JbIcons.check else null, {
            clipboard.setText(androidx.compose.ui.text.AnnotatedString(url)); copied = true
        }, small = true)
        if (link.service in HAS_PAGE) GlassButton("Open", null, { platform.openUrl(url) }, small = true)
    }
}

/**
 * A service's own warning in a few plain words, or null when it isn't worth showing: update notices (Sykino updates
 * what it set up itself), the Allowed Hosts one (it's on the home network only), and "no sources" when the To finish
 * setting up card says so already.
 */
internal fun plainNote(message: String, sources: List<Indexer>?): String? {
    val m = message.lowercase()
    return when {
        "update" in m && "available" in m -> null
        "allowed hosts" in m -> null
        "indexer" in m -> if (sources != null && sources.isEmpty()) null else "Some download sources aren't working, so searches find less"
        "unable to communicate with" in m || ("download client" in m && "unavailable" in m) ->
            Regex("(?i)unable to communicate with ([\\w ]+?)[.,]").find(message)?.groupValues?.get(1)?.let { "Can't reach $it, so it can't start downloads" }
                ?: "Can't reach the download program, so it can't start downloads"
        "root folder" in m && ("missing" in m || "does not exist" in m) -> "A films or shows folder it uses is missing (a drive unplugged?)"
        "disk space" in m || "free space" in m -> "The drive is nearly full"
        else -> message
    }
}

/**
 * On the PC that runs Sykino's own automation apps: "Update now" when this Sykino comes with newer tested versions
 * (each one checked, the old one put back if the new one doesn't start), and "Remove automation".
 */
@Composable
private fun Upkeep(api: Jellyfin, tell: (String, Boolean) -> Unit, popups: androidx.compose.runtime.MutableState<(@Composable () -> Unit)?>, onChanged: () -> Unit, onRemoved: () -> Unit) {
    val installer = LocalPlatform.current.automationInstaller ?: return
    if (!installer.installed()) return
    val scope = rememberActionScope()
    var outdated by remember { mutableStateOf<List<Service>>(emptyList()) }
    var busy by remember { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf(false) }
    var withSettings by remember { mutableStateOf(false) }
    val platform = LocalPlatform.current
    LaunchedEffect(Unit) {
        outdated = runCatching { installer.outdated() }.getOrDefault(emptyList())
        // a set-up from before 0.189 never let Jellyfin read the downloads folder (Windows): done here, once per PC
        // (sharing can restart a Flatpak Jellyfin, so never again after that)
        val prefs = platform.prefs("automation")
        if (!prefs.getBoolean("downloads-shared", false)) installer.folders()?.downloads?.let { d ->
            if (runCatching { platform.serverInstaller?.share(listOf(d)) }.getOrNull() == null) prefs.putBoolean("downloads-shared", true)
        }
    }
    val quiet = object : app.sykino.client.data.SetupProgress {
        override fun step(s: app.sykino.client.data.SetupStep) {}
        override fun fraction(f: Float?) {}
        override fun log(line: String) {}
    }
    Eyebrow("On this PC", Modifier.padding(top = 6.dp))
    GroupCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(if (outdated.isEmpty()) "Up to date" else "New versions: ${outdated.joinToString(", ") { it.label }}",
                fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(busy ?: if (outdated.isEmpty()) "Each one runs the version this Sykino was tested with."
                else "Tested with this Sykino. Each one is checked after it starts; if one doesn't, its old version comes back.",
                fontSize = 13.sp, color = Jb.textDim)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (outdated.isNotEmpty()) GradientButton("Update now", {
                    if (busy != null) return@GradientButton
                    busy = "Updating…"
                    scope.launch {
                        val said = runCatching { installer.update(quiet) }.getOrElse { it.message }
                        busy = null
                        tell(said ?: "Updated", said != null)
                        outdated = runCatching { installer.outdated() }.getOrDefault(emptyList())
                        onChanged()
                    }
                }, busy = busy != null)
                GlassButton("Remove automation", JbIcons.trash, { removing = true }, tint = bad)
            }
        }
    }
    UsenetCard(api, tell, onChanged)
    VpnCard(api, tell, onChanged)
    // direct downloads (experimental) are in Server admin → Advanced
    OverPage(popups) {
        Leaving(removing) {
            ConfirmDialog("Remove automation?", "Remove", detail = "Seerr, Radarr, Sonarr, Prowlarr, Bazarr and qBittorrent leave this PC. " +
                "Your films, and everything already downloaded, stay.", extra = { ToggleRow("Their settings too", withSettings) { withSettings = it } },
                onDismiss = { removing = false }, onConfirm = {
                    removing = false
                    busy = "Removing…"
                    scope.launch {
                        val said = runCatching { installer.remove(withSettings) }.getOrElse { it.message }
                        if (said == null) runCatching { api.saveAutomationKeys(AutomationKeys()) }
                        busy = null
                        tell(said ?: "Automation removed", said != null)
                        if (said == null) { app.sykino.client.data.AutomationUnfinished(platform).done(); onRemoved() }
                    }
                })
        }
    }
}

/**
 * Usenet downloads, an extra: off until the person adds the provider they pay for (Sykino comes with none); then
 * SABnzbd is installed next to the others and Radarr and Sonarr use it too.
 */
@Composable
private fun UsenetCard(api: Jellyfin, tell: (String, Boolean) -> Unit, onChanged: () -> Unit) {
    val platform = LocalPlatform.current
    val installer = platform.automationInstaller ?: return
    val scope = rememberActionScope()
    var on by remember { mutableStateOf<Boolean?>(null) }
    var open by remember { mutableStateOf(false) }
    var host by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("563") }
    var ssl by remember { mutableStateOf(true) }
    var user by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var connections by remember { mutableStateOf("8") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { on = runCatching { api.automationKeys()?.usenet != null }.getOrDefault(false) }
    GroupCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Usenet downloads", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text(if (on == true) "On: SABnzbd downloads from your provider too" else "Off. Needs a Usenet provider you pay for.",
                        fontSize = 13.sp, color = Jb.textDim)
                }
                if (on == false && !open) GlassButton("Add a provider", JbIcons.plus, { open = true }, small = true)
                if (on == true) StatusChip("On", Color(0xFF8FD2B0))
            }
            if (open) {
                JbField(host, { host = it.trim() }, "Its news server, like news.example.com", Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    JbField(port, { port = it.filter(Char::isDigit) }, "Port", Modifier.weight(1f))
                    JbField(connections, { connections = it.filter(Char::isDigit) }, "Connections", Modifier.weight(1f))
                }
                ToggleRow("Encrypted (SSL)", ssl) { ssl = it }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    JbField(user, { user = it }, "Your name there", Modifier.weight(1f))
                    JbField(password, { password = it }, "Password", Modifier.weight(1f), password = true)
                }
                problem?.let { Text(it, fontSize = 13.sp, color = bad) }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GlassButton("Cancel", null, { open = false })
                    GradientButton(if (busy) "Installing…" else "Add", {
                        if (busy || host.isBlank() || user.isBlank()) return@GradientButton
                        busy = true; problem = null
                        scope.launch {
                            val p = app.sykino.client.data.UsenetProvider(host, port.toIntOrNull() ?: 563, ssl, user, password, connections.toIntOrNull() ?: 8)
                            val quiet = object : app.sykino.client.data.SetupProgress {
                                override fun step(s: app.sykino.client.data.SetupStep) {}
                                override fun fraction(f: Float?) {}
                                override fun log(line: String) {}
                            }
                            problem = runCatching { app.sykino.client.data.AutomationSetup(api, installer, platform.serverInstaller).addUsenet(p, quiet) }
                                .getOrElse { it.message }
                            busy = false
                            if (problem == null) { open = false; on = true; tell("Usenet downloads are on", false); onChanged() }
                        }
                    }, busy = busy)
                }
            }
        }
    }
}

/**
 * Downloads through a VPN, an extra: the person's own provider (Sykino comes with none). On, qBittorrent's traffic
 * all goes through it, and none goes anywhere while it's down.
 */
@Composable
private fun VpnCard(api: Jellyfin, tell: (String, Boolean) -> Unit, onChanged: () -> Unit) {
    val platform = LocalPlatform.current
    val installer = platform.automationInstaller ?: return
    val scope = rememberActionScope()
    var on by remember { mutableStateOf<Boolean?>(null) }
    var open by remember { mutableStateOf(false) }
    var provider by remember { mutableStateOf(app.sykino.client.data.VpnSettings.PROVIDERS.first().first) }
    var wireguard by remember { mutableStateOf(true) }
    var key by remember { mutableStateOf("") }
    var addresses by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var countries by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { on = runCatching { api.automationKeys()?.get(Service.Vpn) != null }.getOrDefault(false) }
    val quiet = object : app.sykino.client.data.SetupProgress {
        override fun step(s: app.sykino.client.data.SetupStep) {}
        override fun fraction(f: Float?) {}
        override fun log(line: String) {}
    }
    fun apply(vpn: app.sykino.client.data.VpnSettings?) {
        busy = true; problem = null
        scope.launch {
            problem = runCatching { app.sykino.client.data.AutomationSetup(api, installer, platform.serverInstaller).setVpn(vpn, quiet) }.getOrElse { it.message }
            busy = false
            // on, but not connected: the kill switch holds downloads (the notice above says what to do)
            if (problem == app.sykino.client.data.KILL_SWITCH_HELD) { open = false; on = true; tell(problem!!, true); problem = null; onChanged(); return@launch }
            if (problem == null) { open = false; on = vpn != null; tell(if (vpn != null) "Downloads go through your VPN" else "VPN off", false); onChanged() }
        }
    }
    GroupCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Downloads through a VPN", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text(if (on == true) "On, with a kill switch: downloads only go out through your VPN, and stop when it isn't working"
                        else "Off. Uses a VPN you have; only qBittorrent goes through it.", fontSize = 13.sp, color = Jb.textDim)
                }
                if (on == false && !open) GlassButton("Set up", JbIcons.shield, { open = true }, small = true)
                if (on == true) GlassButton(if (busy) "Turning off…" else "Turn off", null, { if (!busy) apply(null) }, small = true)
            }
            if (open) {
                Eyebrow("Your provider")
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    app.sykino.client.data.VpnSettings.PROVIDERS.forEach { (id, name) -> RailPill(name, id == provider) { provider = id } }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    RailPill("WireGuard", wireguard) { wireguard = true }
                    RailPill("OpenVPN", !wireguard) { wireguard = false }
                }
                Text(if (wireguard) "From a WireGuard file your provider gives you: its PrivateKey, and its Address."
                    else "Your provider's OpenVPN (or \"service\") name and password, not your account's.", fontSize = 12.5.sp, color = Jb.textFaint)
                if (wireguard) {
                    JbField(key, { key = it.trim() }, "PrivateKey", Modifier.fillMaxWidth(), password = true)
                    JbField(addresses, { addresses = it.trim() }, "Address, like 10.64.12.34/32", Modifier.fillMaxWidth())
                } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    JbField(user, { user = it }, "Name", Modifier.weight(1f))
                    JbField(password, { password = it }, "Password", Modifier.weight(1f), password = true)
                }
                JbField(countries, { countries = it }, "Countries (optional), like Netherlands", Modifier.fillMaxWidth())
                problem?.let { Text(it, fontSize = 13.sp, color = bad) }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GlassButton("Cancel", null, { open = false })
                    GradientButton(if (busy) "Setting up…" else "Turn on", {
                        if (busy || (wireguard && key.isBlank()) || (!wireguard && user.isBlank())) return@GradientButton
                        apply(app.sykino.client.data.VpnSettings(provider, wireguard, key, addresses, user, password, countries.trim()))
                    }, busy = busy)
                }
            }
        }
    }
}

/**
 * Direct downloads through Downarr, an experimental extra: the person's debrid and MyJDownloader accounts; Sykino
 * installs Downarr and JDownloader and connects them to Radarr and Sonarr. Where it looks is the person's own
 * choice, set in Downarr's page (Sykino comes with no sources).
 */
@Composable
internal fun DownarrCard(api: Jellyfin, tell: (String, Boolean) -> Unit, onChanged: () -> Unit) {
    val platform = LocalPlatform.current
    val installer = platform.automationInstaller ?: return
    val scope = rememberActionScope()
    var link by remember { mutableStateOf<app.sykino.client.data.ServiceLink?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf(false) }
    var debrid by remember { mutableStateOf("alldebrid") }
    var debridKey by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { link = runCatching { api.automationKeys()?.get(Service.Downarr) }.getOrNull(); loaded = true }
    if (!loaded) return
    val quiet = object : app.sykino.client.data.SetupProgress {
        override fun step(s: app.sykino.client.data.SetupStep) {}
        override fun fraction(f: Float?) {}
        override fun log(line: String) {}
    }
    fun apply(d: app.sykino.client.data.DownarrSettings?) {
        busy = true; problem = null
        scope.launch {
            val setup = app.sykino.client.data.AutomationSetup(api, installer, platform.serverInstaller)
            problem = runCatching { setup.setDownarr(d, quiet) }.getOrElse { it.message }
            busy = false
            if (problem == null) {
                open = false
                link = runCatching { api.automationKeys()?.get(Service.Downarr) }.getOrNull()
                tell(if (d != null) "Direct downloads are on. Add your sources in Downarr." else "Direct downloads off", false)
                onChanged()
            }
        }
    }
    GroupCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Direct downloads", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        StatusChip("Experimental", Color(0xFFE8C27E))
                    }
                    Text(if (link != null) "On: Downarr fetches missing films through your debrid account and JDownloader"
                        else "Off. Downarr, with a debrid account and MyJDownloader you have. Sources break when sites change.",
                        fontSize = 13.sp, color = Jb.textDim)
                }
                if (link == null && !open) GlassButton("Set up", JbIcons.download, { open = true }, small = true)
            }
            link?.let { l ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GlassButton("Open Downarr", null, { platform.openUrl(l.base) }, small = true)
                    GlassButton(if (busy) "Turning off…" else "Turn off", null, { if (!busy) apply(null) }, small = true)
                }
                Text("Add where it looks in Downarr's own page (Sources). Only download what you have the right to.", fontSize = 12.5.sp, color = Jb.textFaint)
            }
            if (open) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    RailPill("AllDebrid", debrid == "alldebrid") { debrid = "alldebrid" }
                    RailPill("Real-Debrid", debrid == "realdebrid") { debrid = "realdebrid" }
                }
                JbField(debridKey, { debridKey = it.trim() }, "Its API key", Modifier.fillMaxWidth(), password = true)
                Eyebrow("MyJDownloader")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    JbField(email, { email = it.trim() }, "Email", Modifier.weight(1f))
                    JbField(password, { password = it }, "Password", Modifier.weight(1f), password = true)
                }
                problem?.let { Text(it, fontSize = 13.sp, color = bad) }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GlassButton("Cancel", null, { open = false })
                    GradientButton(if (busy) "Installing…" else "Turn on", {
                        if (busy || debridKey.isBlank() || email.isBlank()) return@GradientButton
                        apply(app.sykino.client.data.DownarrSettings(debrid, debridKey, email, password))
                    }, busy = busy)
                }
            }
        }
    }
}

// --- Connecting ------------------------------------------------------------------------------------

/**
 * Where each service is and its key (or name and password), found by itself where it can: the services on the
 * same computer as Jellyfin are filled in, only their keys are left to paste. Each one is tried before it's saved.
 */
@Composable
private fun ConnectSheet(api: Jellyfin, start: AutomationKeys, onDismiss: () -> Unit, onSave: (AutomationKeys) -> Unit) {
    val scope = rememberActionScope()
    val platform = LocalPlatform.current
    val shown = listOf(Service.Seerr, Service.Radarr, Service.Sonarr, Service.Prowlarr, Service.Bazarr).filter { Edition.has(it) }
    val links = remember { mutableStateListOf<ServiceLink>().apply { addAll(start.links) } }
    var program by remember { mutableStateOf(start.downloader?.service ?: Service.QBittorrent) }
    var looking by remember { mutableStateOf(start.empty) }
    var trying by remember { mutableStateOf(false) }
    var finding by remember { mutableStateOf<Service?>(null) }
    var notFound by remember { mutableStateOf(setOf<Service>()) }
    var problems by remember { mutableStateOf<List<String>>(emptyList()) }
    // what anyone on the network can read (Bazarr's key, a download program's factory sign-in) is filled in as soon as an address is there
    var filled by remember { mutableStateOf(setOf<Service>()) }
    val tried = remember { mutableSetOf<Pair<Service, String>>() }
    LaunchedEffect(links.map { it.service to it.url }, looking) {
        if (looking) return@LaunchedEffect
        for (l in links.toList()) {
            if (l.url.isBlank() || !tried.add(l.service to l.url)) continue
            val got = autofill(l)
            if (got != l) { val i = links.indexOfFirst { it.service == l.service && it.url == l.url }; if (i >= 0) { links[i] = got; filled += l.service } }
        }
    }
    LaunchedEffect(Unit) {
        if (!looking) return@LaunchedEffect
        for (f in findServices(api.session.serverUrl, alsoHere = platform.isPc)) if (links.none { it.service == f.service }) {
            links += f
            if (f.service.downloads) program = f.service
        }
        // on the PC that runs them, their keys are read from their own settings, so nothing needs pasting
        platform.automationInstaller?.let { inst ->
            val before = links.toList()
            val found = runCatching { inst.findKeys(before) }.getOrDefault(before)
            filled += found.filter { it !in before }.map { it.service }
            links.clear(); links.addAll(found)
        }
        looking = false
    }
    fun get(s: Service) = links.firstOrNull { it.service == s } ?: ServiceLink(s, "")
    fun set(l: ServiceLink) { val i = links.indexOfFirst { it.service == l.service }; if (i >= 0) links[i] = l else links += l }
    Overlay(onDismiss, maxWidth = 900.dp) {
        Text(if (Edition.downloadTools) "Connect your services" else "Connect Seerr", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text(if (looking) "Looking next to your server…" else "Sykino fills in what it can. For the rest: Find it, open its key page, paste the key. Leave out what you don't have.",
            fontSize = 13.sp, color = Jb.textDim, lineHeight = 18.sp)
        // one tile per app, two side by side where there's room
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = if (maxWidth >= 620.dp) 2 else 1
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                (if (Edition.downloadTools) shown + program else shown).chunked(columns).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        row.forEach { s ->
                            val l = get(s)
                            val ready = l.url.isNotBlank() && (if (s.sign == Service.Sign.Key) l.key.isNotBlank() else l.password.isNotBlank())
                            GroupCard(Modifier.weight(1f)) {
                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Box(Modifier.size(30.dp).clip(RoundedCornerShape(9.dp)).background(Jb.accent.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                                            Image(serviceIcon(s), null, Modifier.size(16.dp), colorFilter = ColorFilter.tint(Jb.accent))
                                        }
                                        Spacer(Modifier.width(10.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(s.label, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                            Text(s.what, fontSize = 12.sp, color = Jb.textFaint, maxLines = 1)
                                        }
                                        if (ready) StatusChip("Ready", Color(0xFF8FD2B0))
                                    }
                                    if (s == program) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Service.DOWNLOADERS.filter { it != Service.Sabnzbd }.forEach { d -> RailPill(d.label, d == program) {
                                            links.removeAll { it.service == program }; program = d
                                        } }
                                    }
                                    JbField(l.url, { set(l.copy(url = it.trim(), savedAs = null)) }, "Address, like http://192.168.1.10:${s.port}", Modifier.fillMaxWidth())
                                    if (!looking) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        if (l.url.isBlank()) GlassButton(if (finding == s) "Looking…" else "Find it", null, {
                                            if (finding != null) return@GlassButton
                                            finding = s
                                            scope.launch {
                                                val f = findServices(api.session.serverUrl, alsoHere = platform.isPc).firstOrNull { it.service == s }
                                                if (f != null) set(get(s).copy(url = f.url, savedAs = null)) else notFound += s
                                                finding = null
                                            }
                                        }, small = true)
                                        if (l.url.isNotBlank() && !platform.isTv) openPage(s, l.url)?.let { page ->
                                            GlassButton(if (keyPage(s, l.url) != null) "Open its key page" else "Open it", null, { platform.openUrl(page) }, small = true)
                                        }
                                        if (l.url.isBlank() && s in notFound) Text("Not found on this network. Is it running?", fontSize = 12.5.sp, color = Jb.textFaint)
                                    }
                                    if (s in filled) Text("Filled in for you", fontSize = 12.5.sp, color = Color(0xFF8FD2B0))
                                    else if (l.url.isNotBlank() && (if (s.sign == Service.Sign.Key) l.key.isBlank() else l.password.isBlank())) keyHint(s)?.let {
                                        Text("Find it in: $it", fontSize = 12.5.sp, color = Jb.textFaint)
                                    }
                                    if (s.sign == Service.Sign.Key) JbField(l.key, { set(l.copy(key = it.trim())) }, "API key", Modifier.fillMaxWidth())
                                    else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        if (s != Service.Deluge) JbField(l.user, { set(l.copy(user = it)) }, "Name", Modifier.weight(1f))
                                        JbField(l.password, { set(l.copy(password = it)) }, "Password", Modifier.weight(1f), password = true)
                                    }
                                }
                            }
                        }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        problems.forEach { Text(it, fontSize = 13.sp, color = bad) }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 6.dp)) {
            GlassButton("Cancel", null, onDismiss)
            GradientButton(if (trying) "Trying…" else "Try and save", {
                if (trying) return@GradientButton
                trying = true
                scope.launch {
                    val keep = links.filter { it.url.isNotBlank() && (it.service in shown || (Edition.downloadTools && it.service == program)) }
                    val board = Board(AutomationKeys(keep))
                    val bad = board.health().filter { !it.ok && !it.onlyOnServer }
                    problems = bad.map { "${it.link.service.label}: ${it.problem}" }
                    trying = false
                    if (bad.isEmpty() && keep.isNotEmpty()) onSave(AutomationKeys(keep, installed = start.installed))
                }
            }, busy = trying)
        }
    }
}

/** A scrolling panel over the page, closed by Back or a tap outside it. */
@Composable
private fun Overlay(onDismiss: () -> Unit, maxWidth: androidx.compose.ui.unit.Dp = 560.dp, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    BackHandler(onBack = onDismiss)
    val appear by rememberAppear()
    Box(Modifier.fillMaxWidth().fillMaxHeight().background(Color.Black.copy(alpha = 0.6f * appear)).clickableQuiet(onDismiss), contentAlignment = Alignment.Center) {
        Column(Modifier.padding(20.dp).widthIn(max = maxWidth).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Jb.surface)
            .swallowsTaps().keepsFocus().verticalScroll(rememberScrollState()).padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp), content = content)
    }
}

/**
 * Where a tap's work for the server runs (Yes, No, Get it, Restart it…): it carries on when the tab it was tapped in
 * redraws or goes away (the list reloads, another tab), so it never stops halfway; a stop is never said as an error.
 */
@Composable
internal fun rememberActionScope(): kotlinx.coroutines.CoroutineScope = remember { ActionScope }

private val ActionScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main +
    kotlinx.coroutines.CoroutineExceptionHandler { _, _ -> })

/**
 * The VPN's kill switch at work: the VPN runs but isn't connected, so downloads are stopped and nothing goes out on the
 * home connection. Said where downloads are looked at, with the one way round it ([onIgnore], asked first by the page),
 * which only the server's computer can do (it runs the apps).
 */
@Composable
private fun KillSwitchNotice(health: List<ServiceHealth>?, busy: Boolean, onIgnore: () -> Unit) {
    // only a VPN that runs but isn't connected: one not answering at all (Docker not started) is Health's to explain
    health?.firstOrNull { it.link.service == Service.Vpn && it.problem?.startsWith("Not connected") == true } ?: return
    val here = LocalPlatform.current.automationInstaller?.installed() == true
    GroupCard(Modifier.padding(top = 4.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Image(JbIcons.shield, null, Modifier.size(18.dp), colorFilter = ColorFilter.tint(bad))
                Text("Kill switch: downloads paused", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
            Text("Your VPN isn't connected, so nothing downloads. That keeps your address hidden from others sharing the files.",
                fontSize = 13.sp, color = Jb.textDim, lineHeight = 19.sp)
            if (here) GlassButton(if (busy) "Turning the VPN off…" else "Download without the VPN", null, { if (!busy) onIgnore() }, small = true)
            else Text("To download without it, turn the VPN off in Sykino on the server's computer.", fontSize = 12.5.sp, color = Jb.textFaint)
        }
    }
}

/** The home's other devices can't reach the apps because this PC's firewall keeps them out again: said, with the way to put it right. */
@Composable
private fun ShutOutNotice() {
    val installer = LocalPlatform.current.automationInstaller ?: return
    val scope = rememberActionScope()
    var shut by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { shut = runCatching { installer.shutOut() }.getOrDefault(false) }
    if (!shut) return
    GroupCard(Modifier.padding(top = 4.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Image(JbIcons.shield, null, Modifier.size(18.dp), colorFilter = ColorFilter.tint(bad))
                Text("Phones and TVs at home can't ask for films", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
            Text("Windows' firewall blocks Docker, which runs these apps. Fix it lets your home's devices in again, nobody else.",
                fontSize = 13.sp, color = Jb.textDim, lineHeight = 19.sp)
            GradientButton("Fix it", {
                if (!busy) {
                    busy = true; problem = null
                    scope.launch {
                        problem = runCatching { installer.letBackIn() }.getOrElse { it.message ?: "That didn't work. Try again in a moment." }
                        if (problem == null) shut = runCatching { installer.shutOut() }.getOrDefault(false)
                        busy = false
                    }
                }
            }, busy = busy)
            Text("Windows asks about PowerShell: that's Sykino, press Yes", fontSize = 13.sp, color = Jb.textFaint)
            problem?.let { Text(it, fontSize = 13.sp, color = bad, lineHeight = 18.sp) }
        }
    }
}

/** How a Look again went, as the request's card shows it on its poster. */
private enum class Search(val label: Pair<String, Color>) {
    Looking("Looking\u2026" to Color(0xFFE8C27E)),
    Found("Found \u00b7 downloading" to Color(0xFF8FD2B0)),
    None(requestedLabel),
    Still("Still looking" to Color(0xFF8FB5E6)),
}

/**
 * While [active]: a soft band of light sweeps down over a poster, again and again, and the poster dims a little under
 * it, so it's plain at a glance that this one is being looked for.
 */
@Composable
private fun Modifier.searchSweep(active: Boolean): Modifier {
    if (!active) return this
    val at by endlessWhile(true, -0.3f, 1.3f, androidx.compose.animation.core.infiniteRepeatable(
        androidx.compose.animation.core.tween(1400, easing = androidx.compose.animation.core.LinearEasing)), label = "sweep")
    return drawWithContent {
        drawContent()
        drawRect(Color.Black.copy(alpha = 0.35f))
        val h = size.height
        val y = at * h
        drawRect(androidx.compose.ui.graphics.Brush.verticalGradient(
            0f to Color.Transparent, 0.5f to Jb.gold.copy(alpha = 0.45f), 1f to Color.Transparent,
            startY = y - h * 0.18f, endY = y + h * 0.18f))
    }
}


private val CARD_ICON = 40.dp

/**
 * A request card's button: its icon in its own colour ([tint]) on a solid dark circle (no see-through tint or thin
 * ring, which looked rough at this size), a shade lighter under the mouse or the remote.
 */
@Composable
private fun CardIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, description: String, tint: Color, onClick: () -> Unit) {
    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val lit by source.collectIsHighlightedAsState()
    Box(Modifier.size(CARD_ICON).clip(CircleShape).background(if (lit) Color(0xFF2E2E35) else Jb.surfaceHi)
        .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick)
        .semantics { contentDescription = description }, contentAlignment = Alignment.Center) {
        androidx.compose.foundation.Image(icon, null, Modifier.size(18.dp), colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(tint))
    }
}
