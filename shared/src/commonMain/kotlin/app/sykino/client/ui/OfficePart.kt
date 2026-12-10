// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import app.sykino.sys.fmt
import app.sykino.sys.urlHost
import kotlinx.coroutines.IO
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.data.Admin
import app.sykino.client.data.AutomationKeys
import app.sykino.client.data.Board
import app.sykino.client.data.Fetching
import app.sykino.client.data.FilmRequest
import app.sykino.client.data.Findable
import app.sykino.client.data.Indexer
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Service
import app.sykino.client.data.ServiceHealth
import app.sykino.client.data.TransferState
import app.sykino.client.data.automationKeys
import app.sykino.client.data.reachFrom
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.snapshotFlow
import app.sykino.office.DeskInfo
import app.sykino.office.Mood
import app.sykino.office.OfficeApp
import app.sykino.office.OfficeData
import app.sykino.office.OfficeHost
import app.sykino.office.OfficeStyle
import app.sykino.office.OfficeView
import app.sykino.office.Viewer
import app.sykino.office.viaOf
import kotlinx.coroutines.launch
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type

/**
 * Server admin → Office: the apps behind the server as people in one office, live. Each linked app (and Jellyfin
 * itself) has a desk; it works when it has work, takes a break when it hasn't, and sleeps under a red light when
 * it doesn't answer. Below the room, one chip per app with how it's doing; tapping a chip or a person follows them
 * and says more. [watching]: who's watching what, as Server admin already knows it; [failed]: Jellyfin didn't answer.
 */
@Composable
internal fun OfficePart(api: Jellyfin, watching: List<Admin.Watching>?, failed: Boolean, compact: Boolean) {
    var keys by remember { mutableStateOf<AutomationKeys?>(null) }
    // where each app is reached from this device, worked out again every couple of minutes, when an app stops answering
    // and when Sykino comes back to the front: the device may have changed network meanwhile (home Wi-Fi, Tailscale, a
    // VPN back after sleep), and the addresses from before then kept every app "not answering" until a restart
    var recheck by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val pageTopKeys = LocalPageTop.current
    LaunchedEffect(recheck) {
        val fresh = runCatching { api.automationKeys()?.reachFrom(api.session.serverUrl) }.getOrNull()
        if (fresh != null) { if (fresh.links != keys?.links) keys = fresh } else if (keys == null) keys = AutomationKeys()
    }
    LaunchedEffect(Unit) {
        while (true) {
            // every 2 minutes, or as soon as Sykino comes back to the front after being away
            withTimeoutOrNull(120_000) {
                snapshotFlow { app.sykino.client.AppVisibility.visible }.first { !it }
                snapshotFlow { app.sykino.client.AppVisibility.visible }.first { it }
            }
            app.sykino.client.AppVisibility.awaitShown(pageTopKeys)
            recheck++
        }
    }
    val board = remember(keys) { keys?.takeIf { !it.empty }?.let { Board(it) } }
    var health by remember { mutableStateOf<List<ServiceHealth>?>(null) }
    var downloads by remember { mutableStateOf<List<Fetching>>(emptyList()) }
    var pending by remember { mutableStateOf<List<FilmRequest>>(emptyList()) }
    var sources by remember { mutableStateOf<List<Indexer>?>(null) }
    var selected by remember { mutableStateOf<String?>(null) }
    val pageTop = LocalPageTop.current
    // looked at again at once after an app is started, stopped or restarted here
    var powered by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    LaunchedEffect(board, powered) {
        val b = board ?: return@LaunchedEffect
        if (powered > 0) delay(4_000)
        while (true) {
            app.sykino.client.AppVisibility.awaitShown(pageTop)
            health = runCatching { b.health() }.getOrDefault(health)
            // an app not answering: maybe its address from here changed, so it's worked out again
            if (health?.any { !it.ok && !it.onlyOnServer } == true) recheck++
            sources = runCatching { b.indexers() }.getOrNull() ?: sources
            delay(30_000)
        }
    }
    LaunchedEffect(board) {
        val b = board ?: return@LaunchedEffect
        while (true) {
            app.sykino.client.AppVisibility.awaitShown(pageTop)
            downloads = runCatching { b.downloads() }.getOrDefault(downloads)
            delay(4_000)
        }
    }
    LaunchedEffect(board) {
        val s = board?.seerr ?: return@LaunchedEffect
        val known = mutableMapOf<String, Findable>()
        while (true) {
            app.sykino.client.AppVisibility.awaitShown(pageTop)
            pending = runCatching { s.named(s.requests("pending"), known, api.onServer) }.getOrDefault(pending)
            delay(30_000)
        }
    }
    val k = keys
    if (k == null) { Waiting(); return }

    val films = watching.orEmpty().filter { it.film != null }
    val desks = remember(k, health, downloads, pending, sources, watching, failed) {
        buildList {
            add(jellyfinDesk(films, failed, watching == null))
            k.links.sortedBy { it.service.step }.forEach { l ->
                add(appDesk(l, health?.firstOrNull { it.link.service == l.service }, health != null, downloads, pending, sources))
            }
        }
    }
    // the doors' addresses: the home network's and Tailscale's (shown only when asked)
    var homeAddress by remember { mutableStateOf<String?>(null) }
    var tailscaleAddress by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        val all = (listOf(api.session.serverUrl) + api.session.addresses(api.session.serverId)).distinct()
        homeAddress = all.firstOrNull { app.sykino.client.data.isHomeNetwork(it) }
        tailscaleAddress = (runCatching { api.savedTailscale() }.getOrDefault(emptyList()) + all.filter { app.sykino.client.data.isTailscale(it) }).firstOrNull()
    }
    val meVia = api.session.serverUrl.let { u -> when {
        app.sykino.client.data.isTailscale(u) -> "tailscale"; app.sykino.client.data.isHomeNetwork(u) -> "home"; else -> "internet" } }
    val moving = downloads.filter { it.state == TransferState.Downloading || it.state == TransferState.Checking }
    // how many films and shows the server has, for the library shelf (asked now and then)
    var library by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            app.sykino.client.AppVisibility.awaitShown(pageTop)
            runCatching { api.library("Movie", 0, limit = 1).second + api.library("Series", 0, limit = 1).second }.getOrNull()?.let { library = it }
            delay(60_000)
        }
    }
    // the downloads still going, each by itself (one finished drops off the list: the room then carries it to the shelf)
    val fetches = downloads.filter { it.state in ACTIVE }.map { app.sykino.office.Fetch(it.key, it.fraction, it.queue?.service == Service.Sonarr, it.title) }
    val data = OfficeData(desks, moving.size, moving.sumOf { it.speed }, pending.size,
        watching.orEmpty().map { Viewer(it.sessionId, it.user, it.userId, it.device, it.film, it.progress, it.paused, it.remote) }, sources?.count { it.enabled },
        api.session.userId, api.session.userName, meVia, fetches, library)

    // every pick brings the one picked to the middle of the room, again too; from the grid, the room scrolls into sight
    var pickTick by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    // the library shelf opened from the room
    var shelf by remember { mutableStateOf(false) }
    val room = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    fun pick(key: String?, show: Boolean = false) {
        if (key == "shelf:library") { shelf = true; return }
        selected = key
        if (key != null) { pickTick++; if (show) scope.launch { room.bringIntoView() } }
    }
    val tv = LocalIsTv.current
    var roomLit by remember { mutableStateOf(false) }
    // the room over the whole screen
    var full by OfficeFull.on
    // the remote's zoom: by how much (0: back to the whole room), counted so the same press twice still zooms
    var zoomStep by remember { mutableStateOf(1f) }
    var zoomTick by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    // Back while in the room: out of it to Server admin's pages, not out of Server admin
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    BackHandler(enabled = tv && roomLit) {
        focus.moveFocus(androidx.compose.ui.focus.FocusDirection.Left)
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (k.empty) Text("Only Jellyfin works here so far. Connect your apps on Automation and each gets a desk.", fontSize = 13.sp, color = Jb.textFaint)
        val settings = LocalSettings.current
        val mode = settings?.office ?: app.sykino.client.data.Settings.OfficeMode.Inside
        // the room or just the boxes, either way: boxes first when the room lives in Sykino Office
        val boxes = settings?.officeBoxes ?: (mode == app.sykino.client.data.Settings.OfficeMode.App)
        val choose: (app.sykino.client.data.Settings.OfficeMode) -> Unit = { settings?.office = it; if (it == app.sykino.client.data.Settings.OfficeMode.Inside) settings?.officeBoxes = false }
        if (mode != app.sykino.client.data.Settings.OfficeMode.Off) ViewSwitch(boxes) { settings?.officeBoxes = it }
        if (mode == app.sykino.client.data.Settings.OfficeMode.Off) OfficeOffer(mode, api.session.serverUrl, choose)
        else if (!boxes) {
            // how to get about the room, over it rather than on it
            val pc = app.sykino.client.LocalPlatform.current.isPc
            Text(when {
                tv -> "In the room: left and right go from app to app · up and down zoom · OK shows the whole room · Back to leave the room"
                pc -> "Drag to move · right-drag to turn · scroll to zoom · double-click to see it all · click someone to follow them"
                else -> "Slide to move · two fingers to turn · pinch to zoom · double-tap to see it all · tap someone to follow them"
            },
                fontSize = 12.5.sp, color = Jb.textFaint, modifier = Modifier.padding(bottom = 2.dp))
            ProcessLegend()
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val h = (maxWidth * if (compact) 0.85f else 0.62f).coerceIn(300.dp, 680.dp)
                val shape = RoundedCornerShape(20.dp)
                Box(Modifier.fillMaxWidth().height(h)
                    .bringIntoViewRequester(room)
                    .then(if (tv) Modifier
                        .onFocusChanged { roomLit = it.isFocused }
                        // the remote stays in the room until Back: left and right go round the apps, up and down zoom in
                        // and out, OK shows the whole room
                        .onPreviewKeyEvent { e ->
                            val arrow = e.key == Key.DirectionLeft || e.key == Key.DirectionRight || e.key == Key.DirectionUp || e.key == Key.DirectionDown
                            if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent arrow
                            val keys = desks.map { it.key }
                            val i = keys.indexOf(selected)
                            when (e.key) {
                                Key.DirectionRight -> { pick(keys[(i + 1).mod(keys.size)]); true }
                                Key.DirectionLeft -> { pick(keys[(if (i < 0) keys.lastIndex else i - 1).mod(keys.size)]); true }
                                Key.DirectionUp -> { zoomStep = 1.25f; zoomTick++; true }
                                Key.DirectionDown -> { zoomStep = 0.8f; zoomTick++; true }
                                Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> { pick(null); zoomStep = 0f; zoomTick++; true }
                                else -> false
                            }
                        }
                        .focusable() else Modifier)
                    .clip(shape)
                    .background(Brush.verticalGradient(listOf(Color(0xFF0E0D13), Color(0xFF07070A))))
                    .border(if (roomLit) 2.dp else 1.dp, if (roomLit) Jb.focus else hairline, shape)) {
                    // the office's words in the person's language, profiles in their own colours, Sykino's font
                    OfficeHost.tr = { Words.tr(it) }
                    OfficeHost.logo = { side -> sykinoMark(side) }
                    OfficeHost.avatarColour = { id, name -> GenericAvatars.colourOf(GenericAvatars.slotFor(id, name)).first }
                    OfficeStyle.font = Jb.font
                    val pageTop = LocalPageTop.current
                    val slowDraw = DrawSpeed.slow || app.sykino.client.data.DeviceClass.tier == app.sykino.client.data.DeviceClass.Tier.Low
                    val canSee = pageTop.value && app.sykino.client.AppVisibility.visible && !app.sykino.client.AppVisibility.playing
                    OfficeView(data, selected, pickTick, { pick(it) }, Modifier.fillMaxSize(), zoomTick to zoomStep,
                        slow = slowDraw, active = canSee && !full)
                    if (!compact) desks.firstOrNull { it.key == selected }?.let { d ->
                        Box(Modifier.align(Alignment.BottomStart).padding(14.dp)) { DeskCard(d, health, sources, { powered++ }, downloadsOf(d, downloads)) { selected = null } }
                    }
                    if (!compact) selected?.let { key -> Box(Modifier.align(Alignment.BottomStart).padding(14.dp)) {
                        PlaceCard(key, desks, homeAddress, tailscaleAddress, watching.orEmpty(), meVia) { selected = null } } }
                    // the whole screen for it: a tablet on a stand, a spare screen
                    if (!tv) Box(Modifier.align(Alignment.TopEnd).padding(10.dp)) { RoundButton(JbIcons.fullscreen, "Full screen", size = 38.dp) { full = true } }
                    if (shelf) LibraryShelfView(api) { shelf = false; selected = null }
                    if (full) FullOffice(slowDraw, canSee, onClose = { full = false }) {
                        OfficeView(data, selected, pickTick, { pick(it) }, Modifier.fillMaxSize(), slow = slowDraw, active = canSee)
                        desks.firstOrNull { it.key == selected }?.let { d ->
                            Box(Modifier.align(Alignment.BottomStart).padding(16.dp)) { DeskCard(d, health, sources, { powered++ }, downloadsOf(d, downloads)) { selected = null } }
                        }
                        selected?.let { key -> Box(Modifier.align(Alignment.BottomStart).padding(16.dp)) {
                            PlaceCard(key, desks, homeAddress, tailscaleAddress, watching.orEmpty(), meVia) { selected = null } } }
                    }
                }
            }
            if (compact) selected?.let { key -> PlaceCard(key, desks, homeAddress, tailscaleAddress, watching.orEmpty(), meVia) { selected = null } }
            TextLink("Hide the 3D office") { settings?.office = app.sykino.client.data.Settings.OfficeMode.Off }
        }
        StaffGrid(desks, selected, health, sources, shortAddress(api.session.serverUrl), onPowered = { powered++ }) { key, focused -> pick(key, show = !focused) }
        if (mode == app.sykino.client.data.Settings.OfficeMode.App) OfficeOffer(mode, api.session.serverUrl, choose)
    }
}

/** Boxes or the 3D room: two pills, the one shown lit. */
@Composable
private fun ViewSwitch(boxes: Boolean, onPick: (Boolean) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ViewPill("Status boxes", boxes) { onPick(true) }
        ViewPill("3D office", !boxes) { onPick(false) }
    }
}

@Composable
private fun ViewPill(label: String, on: Boolean, onClick: () -> Unit) {
    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val hovered by source.collectIsHoveredAsState()
    val shape = RoundedCornerShape(50)
    Box(Modifier.clip(shape)
        .background(when { on -> Jb.accent.copy(alpha = 0.22f); focused || hovered -> Color.White.copy(alpha = 0.12f); else -> Color.White.copy(alpha = 0.06f) })
        .border(if (focused) 2.dp else 1.dp, when { focused -> Jb.focus; on -> Jb.accent; else -> Color.Transparent }, shape)
        .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick)
        .padding(horizontal = 16.dp, vertical = 9.dp)) {
        Text(label, fontSize = 13.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, color = if (on) Jb.text else Jb.textDim, maxLines = 1)
    }
}

/** Every app at a glance, in a grid: how it's doing, where it answers, its version; [onPick] follows it in the room. */
@Composable
internal fun StaffGrid(desks: List<DeskInfo>, selected: String?, health: List<ServiceHealth>?, sources: List<Indexer>?, jellyfinAddress: String,
                       onPowered: () -> Unit = {}, onPick: (key: String, focused: Boolean) -> Unit) {
    val tv = LocalIsTv.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val cols = when { maxWidth < 560.dp -> 1; maxWidth < 900.dp -> 2; else -> 3 }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            desks.chunked(cols).forEach { row ->
                Row(Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { d ->
                        StaffTile(d, d.key == selected, health, sources, if (d.service == null) jellyfinAddress else null,
                            Modifier.weight(1f).fillMaxHeight(), onFocus = if (tv) ({ onPick(d.key, true) }) else null, onPowered = onPowered) { onPick(d.key, false) }
                    }
                    repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

private val ACTIVE = setOf(TransferState.Downloading, TransferState.Checking, TransferState.Waiting, TransferState.Stuck)

private fun moodColour(m: Mood) = when (m) { Mood.Working, Mood.Idle -> good; Mood.Warning, Mood.Updating -> warn; Mood.Down -> bad; else -> Jb.textFaint }

private fun speedWords(b: Long) = when {
    b <= 0 -> null
    b > 1_000_000 -> "%.1f MB/s".fmt(b / 1e6)
    else -> "${b / 1000} kB/s"
}

private fun jellyfinDesk(films: List<Admin.Watching>, failed: Boolean, loading: Boolean): DeskInfo {
    val mood = when { failed -> Mood.Down; loading -> Mood.Unknown; films.isNotEmpty() -> Mood.Working; else -> Mood.Idle }
    val status = when {
        failed -> Words.tr("Not answering")
        films.isEmpty() -> Words.tr("Nobody's watching")
        films.size == 1 -> "${films[0].user} · ${films[0].film}"
        else -> "${films.size} " + Words.tr("films playing")
    }
    return DeskInfo("jellyfin", null, "Sykino", mood, status,
        rows = films.take(3).map { (it.film ?: "") to it.progress },
        say = films.map { "${it.user} " + Words.tr("is watching") + " ${it.film}" } + if (films.isNotEmpty()) listOf(Words.tr("Enjoy the film!")) else emptyList(),
        busy = films.size)
}

private fun appDesk(l: app.sykino.client.data.ServiceLink, h: ServiceHealth?, checked: Boolean, downloads: List<Fetching>, pending: List<FilmRequest>, sources: List<Indexer>?): DeskInfo {
    val s = l.service
    val mine = when {
        s == Service.Radarr || s == Service.Sonarr -> downloads.filter { it.queue?.service == s }
        s.downloads -> downloads.filter { it.transfer?.service == s }
        else -> emptyList()
    }
    val active = mine.filter { it.state in ACTIVE }
    val anythingMoving = downloads.any { it.state in ACTIVE }
    // Radarr and Sonarr are busy while they move what came in to the library; the download program while it downloads;
    // Prowlarr's searching only the room knows (from a yes until the download starts)
    val moved = mine.filter { it.state == TransferState.Done }
    val busy = when (s) {
        Service.Seerr -> pending.size
        Service.Radarr, Service.Sonarr -> moved.size
        Service.Prowlarr -> 0
        Service.Bazarr -> downloads.count { it.state == TransferState.Done }
        Service.Vpn, Service.FlareSolverr -> 1
        else -> if (s.downloads) active.count { it.state == TransferState.Downloading || it.state == TransferState.Checking } else 0
    }
    val warn = h?.notes?.filter { it.level.equals("warning", true) || it.level.equals("error", true) }
        ?.firstNotNullOfOrNull { plainNote(it.message, sources) }
    val mood = when {
        h == null -> if (checked) Mood.Down else Mood.Unknown
        h.onlyOnServer -> Mood.Away
        !h.ok -> Mood.Down
        h.updating -> Mood.Updating
        busy > 0 -> Mood.Working
        warn != null -> Mood.Warning
        else -> Mood.Idle
    }
    val speed = speedWords(active.sumOf { it.speed })
    val status = when (mood) {
        Mood.Unknown -> Words.tr("Checking…")
        Mood.Away -> Words.tr("Checked on the server")
        Mood.Down -> Words.tr("Not answering")
        Mood.Updating -> Words.tr("Updating")
        Mood.Warning -> warn ?: Words.tr("Needs a look")
        Mood.Idle -> Words.tr("All quiet")
        Mood.Working -> when (s) {
            Service.Seerr -> if (busy == 1) Words.tr("1 waiting for a yes") else "$busy " + Words.tr("waiting for a yes")
            Service.Radarr, Service.Sonarr -> if (busy == 1) Words.tr("Moving") + " ${moved[0].title} " + Words.tr("to the library") else Words.tr("Moving") + " $busy " + Words.tr("to the library")
            Service.Prowlarr -> sources?.count { it.enabled }?.let { "$it " + Words.tr("sources ready") } ?: Words.tr("Ready")
            Service.Bazarr -> Words.tr("Adding subtitles")
            Service.Vpn -> Words.tr("Keeping downloads private")
            Service.FlareSolverr -> Words.tr("On the door")
            else -> listOfNotNull("$busy " + Words.tr("downloading"), speed).joinToString(" · ")
        }
    }
    val rows = when (s) {
        Service.Seerr -> pending.take(3).map { it.title.ifBlank { "…" } to null }
        Service.Radarr, Service.Sonarr -> moved.take(3).map { it.title to null }
        else -> active.take(3).map { it.title to it.fraction }
    }
    val say = buildList {
        when (mood) {
            Mood.Updating -> add(Words.tr("Updating, back in a few minutes."))
            Mood.Warning -> warn?.let { add(it) }
            Mood.Working -> when (s) {
                Service.Seerr -> { add(status); pending.take(3).forEach { add("${it.who}: ${it.title}") } }
                Service.Radarr, Service.Sonarr -> moved.take(3).forEach { add(Words.tr("Putting") + " ${it.title} " + Words.tr("on the shelf")) }
                Service.Prowlarr -> {}
                Service.Bazarr -> add(Words.tr("Adding subtitles"))
                Service.Vpn -> add(Words.tr("Downloads go through the VPN."))
                Service.FlareSolverr -> add(Words.tr("Getting past the site checks."))
                else -> {
                    add(status)
                    active.take(3).forEach { add("${it.title}: ${(it.fraction * 100).toInt()}%" + (it.etaSeconds?.let { e -> ", ${duration(e)} " + Words.tr("to go") } ?: "")) }
                }
            }
            else -> {}
        }
    }
    return DeskInfo(s.name, OfficeApp.named(s.name), s.label, mood, status, rows, say, busy, warn, l)
}

private fun moodWords(m: Mood) = when (m) {
    Mood.Working -> "Working"; Mood.Idle -> "On a break"; Mood.Warning -> "Needs a look"; Mood.Updating -> "Updating"
    Mood.Down -> "Not answering"; Mood.Away -> "On the server"; Mood.Unknown -> "Checking"
}

/**
 * One app in the grid under the room: its light and name with how it's doing, what it's for, what it's busy with,
 * its warnings, where it answers (hidden until asked, with Copy, as on Automation's Health) and its version.
 */
@Composable
private fun StaffTile(d: DeskInfo, on: Boolean, health: List<ServiceHealth>?, sources: List<Indexer>?, address: String?, modifier: Modifier,
                      onFocus: (() -> Unit)? = null, onPowered: () -> Unit = {}, onClick: () -> Unit) {
    val h = d.svc?.let { s -> health?.firstOrNull { it.link.service == s } }
    val shape = RoundedCornerShape(16.dp)
    val colour = moodColour(d.mood)
    Hit(onClick, shape, modifier.clip(shape).background(if (on) glass2 else panelFill)
        .border(1.dp, if (on) Jb.accent.copy(alpha = 0.6f) else hairline, shape), onFocus = onFocus) { lit ->
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(9.dp).clip(CircleShape).background(colour))
                Spacer(Modifier.width(9.dp))
                Text(d.label, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = if (on || lit) Jb.text else Jb.text.copy(alpha = 0.92f),
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                StatusChip(moodWords(d.mood), colour)
            }
            Text(d.svc?.does ?: "Plays your films and shows to every device", fontSize = 12.5.sp, color = Jb.textFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (d.mood != Mood.Idle && d.status != moodWords(d.mood)) Text(d.status, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                color = if (d.mood == Mood.Working) Jb.textDim else colour, maxLines = 2, overflow = TextOverflow.Ellipsis)
            h?.problem?.takeIf { d.mood == Mood.Down }?.let { Text(it, fontSize = 12.sp, color = Jb.textFaint, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            (h?.notes?.mapNotNull { plainNote(it.message, sources) }?.distinct()?.takeIf { it.isNotEmpty() } ?: listOfNotNull(d.warn))
                .take(if (on) 4 else 1).forEach { Text("· $it", fontSize = 12.sp, color = warn, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            if (on) d.rows.forEach { (title, f) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, fontSize = 12.5.sp, color = Jb.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    f?.let { Text("${(it * 100).toInt()}%", fontSize = 12.5.sp, color = Jb.textFaint, modifier = Modifier.padding(start = 8.dp)) }
                }
            }
            Spacer(Modifier.weight(1f))
            (d.tag as? app.sykino.client.data.ServiceLink)?.let { ServiceAddress(it); Power(it, d.mood, onPowered) }
            address?.let { Text(it, fontSize = 12.5.sp, color = Jb.textFaint, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, maxLines = 1) }
            h?.version?.let { Text("Version $it", fontSize = 11.5.sp, color = Jb.textFaint) }
        }
    }
}

/** More about the app picked: what it's for, how it's doing, its version and anything it warns about. */
@Composable
private fun DeskCard(d: DeskInfo, health: List<ServiceHealth>?, sources: List<Indexer>?, onPowered: () -> Unit = {},
                     dls: List<Fetching> = emptyList(), onClose: () -> Unit) {
    val h = d.svc?.let { s -> health?.firstOrNull { it.link.service == s } }
    val shape = RoundedCornerShape(18.dp)
    Column(Modifier.widthIn(max = 380.dp).clip(shape).background(Color(0xEE111116)).border(1.dp, hairline2, shape).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(moodColour(d.mood)))
            Spacer(Modifier.width(10.dp))
            Text(d.label, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            RoundButton(JbIcons.close, "Close", size = 32.dp, onClick = onClose)
        }
        Text(d.svc?.does ?: "Plays your films and shows to every device", fontSize = 13.sp, color = Jb.textDim)
        Text(d.status, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = moodColour(d.mood).takeIf { d.mood != Mood.Idle } ?: Jb.text,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        h?.problem?.takeIf { d.mood == Mood.Down }?.let { Text(it, fontSize = 12.5.sp, color = Jb.textFaint, maxLines = 3, overflow = TextOverflow.Ellipsis) }
        h?.notes?.mapNotNull { plainNote(it.message, sources) }?.distinct()?.take(3)?.forEach {
            Text("· $it", fontSize = 12.5.sp, color = warn, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (dls.isNotEmpty()) DownloadList(dls)
        else d.rows.forEach { (title, f) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, fontSize = 12.5.sp, color = Jb.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                f?.let { Text("${(it * 100).toInt()}%", fontSize = 12.5.sp, color = Jb.textFaint, modifier = Modifier.padding(start = 8.dp)) }
            }
        }
        (d.tag as? app.sykino.client.data.ServiceLink)?.let { Power(it, d.mood, onPowered) }
        h?.version?.let { Text("Version $it", fontSize = 12.sp, color = Jb.textFaint) }
    }
}

/** What a download program picked in the room has going: everything still on its list (none for the other apps). */
private fun downloadsOf(d: DeskInfo, downloads: List<Fetching>): List<Fetching> {
    val s = d.svc?.takeIf { it.downloads } ?: return emptyList()
    return downloads.filter { it.transfer?.service == s && it.state in ACTIVE }
}

/**
 * A download program's list, short enough for many at once: one line each with its name, how far along and its
 * speed (or why it's not moving), a thin bar under it; the fastest first. Past [MAX_SHOWN] the rest are summed up.
 */
@Composable
private fun DownloadList(dls: List<Fetching>) {
    val moving = dls.filter { it.state == TransferState.Downloading || it.state == TransferState.Checking }
    val sorted = dls.sortedWith(compareByDescending<Fetching> { it in moving }.thenByDescending { it.speed }.thenByDescending { it.fraction })
    val shown = sorted.take(MAX_SHOWN)
    Column(Modifier.fillMaxWidth().padding(top = 4.dp).clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.04f))
        .padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        shown.forEach { f ->
            val going = f in moving
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(listOfNotNull(f.title, f.detail?.takeIf { it.isNotBlank() }).joinToString(" · "), fontSize = 12.5.sp,
                        color = if (going) Jb.text else Jb.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    val side = if (going) speedWords(f.speed) ?: Words.tr("Starting") else when (f.state) {
                        TransferState.Stuck -> Words.tr("Stuck"); TransferState.Waiting -> Words.tr("Waiting"); else -> Words.tr("Queued") }
                    Text("${(f.fraction * 100).toInt()}% · $side", fontSize = 11.5.sp, maxLines = 1, modifier = Modifier.padding(start = 10.dp),
                        color = when { f.state == TransferState.Stuck -> warn; going -> Jb.textDim; else -> Jb.textFaint })
                }
                Box(Modifier.fillMaxWidth().height(3.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.08f))) {
                    Box(Modifier.fillMaxWidth(f.fraction.coerceIn(0f, 1f)).height(3.dp).clip(CircleShape)
                        .background(when { f.state == TransferState.Stuck -> warn; going -> Jb.accent; else -> Jb.textFaint }))
                }
            }
        }
        if (sorted.size > shown.size) Text("+ ${sorted.size - shown.size} " + Words.tr("more, waiting or slower"), fontSize = 11.5.sp, color = Jb.textFaint)
    }
}

private const val MAX_SHOWN = 6

/**
 * Start, stop and restart an app, where Sykino can (the apps in Docker on this very computer, as on Automation's
 * Health tab); nothing shows where it can't. [onDone] looks at the apps again.
 */
@Composable
private fun Power(link: app.sykino.client.data.ServiceLink, mood: Mood, onDone: () -> Unit) {
    val installer = app.sykino.client.LocalPlatform.current.automationInstaller ?: return
    val can by androidx.compose.runtime.produceState(false, link.url) { value = runCatching { installer.canPower(link.service, link.url) }.getOrDefault(false) }
    if (!can) return
    var busy by remember { mutableStateOf<String?>(null) }
    var said by remember { mutableStateOf<String?>(null) }
    val scope = rememberActionScope()
    fun go(on: Boolean, again: Boolean, doing: String) {
        if (busy != null) return
        busy = doing; said = null
        scope.launch {
            val err = runCatching { installer.power(link.service, link.url, on, again) }.getOrElse { it.message ?: "It didn't work" }
            said = err ?: when { again -> "Restarted. It's back within a minute."; on -> "Started. It shows as working within a minute."; else -> "Stopped." }
            busy = null
            onDone()
        }
    }
    val running = mood != Mood.Down && mood != Mood.Unknown
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
        if (running) {
            GlassButton(if (busy == "restart") "Restarting…" else "Restart", JbIcons.refresh, { go(true, true, "restart") }, small = true)
            GlassButton(if (busy == "stop") "Stopping…" else "Stop", JbIcons.stop, { go(false, false, "stop") }, small = true)
        } else GlassButton(if (busy == "start") "Starting…" else "Start", JbIcons.playLine, { go(true, false, "start") }, small = true)
    }
    said?.let { Text(it, fontSize = 12.sp, color = Jb.textFaint) }
}

/** The four steps a film goes through, matching the numbered spots on the office floor, round the room in that order. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ProcessLegend() {
    val steps = listOf("Search" to "Seerr", "Find" to "Prowlarr", "Download" to "qBittorrent…", "Watch" to "Sykino")
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        steps.forEachIndexed { i, (what, who) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(20.dp).clip(CircleShape).background(Jb.accent), contentAlignment = Alignment.Center) {
                    Text("${i + 1}", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Jb.onAccent)
                }
                Spacer(Modifier.width(7.dp))
                Text(what, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Jb.text)
                Text(" · $who", fontSize = 12.sp, color = Jb.textFaint)
            }
        }
    }
}

/**
 * A door picked in the room: what it's for in plain words, how many came in by it, and its address (hidden until
 * asked, with Copy). The internet door has no address of its own to show.
 */
/** What a tap on the room's doors, the internet's hatch or the Docker rack shows (people show their own [DeskCard]). */
@Composable
private fun PlaceCard(key: String, desks: List<DeskInfo>, home: String?, tailscale: String?, watching: List<Admin.Watching>, meVia: String, onClose: () -> Unit) {
    when {
        key.startsWith("door:") -> DoorCard(key, home, tailscale, watching, meVia, onClose)
        key == "rack:docker" -> DockerCard(desks, onClose)
    }
}

/** The library shelf over the whole window: every film and show as a DVD case, posters from the server. */
@Composable
private fun LibraryShelfView(api: Jellyfin, onClose: () -> Unit) {
    val items by androidx.compose.runtime.produceState<List<app.sykino.office.ShelfItem>>(emptyList()) {
        val films = runCatching { api.library("Movie", 0, limit = 400).first }.getOrDefault(emptyList())
        val shows = runCatching { api.library("Series", 0, limit = 400).first }.getOrDefault(emptyList())
        value = (films + shows).map { app.sykino.office.ShelfItem(it.name, it.year, it.type == "Series", api.poster(it, 300), it.id) }
    }
    androidx.compose.ui.window.Popup(popupPositionProvider = WholeWindow, onDismissRequest = onClose,
        properties = androidx.compose.ui.window.PopupProperties(focusable = true, clippingEnabled = false)) {
        BackHandler(onBack = onClose)
        app.sykino.office.LibraryShelf(items, poster = { it.poster?.let { url -> coil3.compose.rememberAsyncImagePainter(url) } }, onClose = onClose,
            modifier = Modifier.fillMaxSize().onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown && e.key == Key.Escape) { onClose(); true } else false })
    }
}

/** Docker: what runs the apps, each in a box of its own, with a light for each one as on the rack. */
@Composable
private fun DockerCard(desks: List<DeskInfo>, onClose: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Column(Modifier.widthIn(max = 380.dp).clip(shape).background(Color(0xEE111116)).border(1.dp, hairline2, shape).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Docker", fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            RoundButton(JbIcons.close, "Close", size = 32.dp, onClick = onClose)
        }
        Text("Runs your apps on the server, each in a box of its own. A light for each: green answering, amber needs a look, red not answering.",
            fontSize = 13.sp, color = Jb.textDim)
        val apps = desks.filter { it.service != null }
        val up = apps.count { it.mood == Mood.Working || it.mood == Mood.Idle }
        Text("$up of ${apps.size} answering", fontSize = 13.sp, color = Jb.textFaint)
        // the Docker app on this PC (Docker Desktop in the tray, say): opened from here
        val platform = app.sykino.client.LocalPlatform.current
        val dockerApp by androidx.compose.runtime.produceState<String?>(null) { value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { platform.dockerApp } }
        var said by remember { mutableStateOf<String?>(null) }
        if (platform.isPc) {
            val name = dockerApp
            if (name != null) GlassButton("Open $name", JbIcons.server, {
                said = if (platform.openDocker()) null else "Couldn't open $name"
            }, small = true)
            else Text("No Docker app found on this PC (Docker Desktop shows them in a window).", fontSize = 12.5.sp, color = Jb.textFaint)
            said?.let { Text(it, fontSize = 12.5.sp, color = bad) }
        }
        apps.forEach { d ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                val col = when (d.mood) { Mood.Working, Mood.Idle -> Color(0xFF4ADE80); Mood.Warning, Mood.Updating -> Color(0xFFFFB547); Mood.Down -> bad; else -> Jb.textFaint }
                Box(Modifier.size(8.dp).clip(CircleShape).background(col))
                Spacer(Modifier.width(9.dp))
                Text(d.label, fontSize = 13.sp, color = Jb.text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(when (d.mood) { Mood.Working -> "Working"; Mood.Idle -> "On a break"; Mood.Warning -> "Needs a look"; Mood.Updating -> "Updating"
                    Mood.Down -> "Not answering"; Mood.Away -> "On the server"; else -> "Checking" }, fontSize = 12.sp, color = Jb.textFaint)
            }
        }
    }
}

/**
 * Whether the 3D office is over the whole screen. Kept outside the page: a phone turning sideways for it makes Server
 * admin wide enough for its PC layout, which builds the page afresh, and full screen closed again at once.
 * Server admin puts it back to false when it closes.
 */
internal object OfficeFull { val on = mutableStateOf(false) }

/**
 * The 3D office over the whole screen (on a PC the window goes full screen too; on a phone or tablet the bars
 * hide, the screen turns sideways like a video and stays on), with a button and Back to come out of it again.
 */
@Composable
private fun FullOffice(slow: Boolean, active: Boolean, onClose: () -> Unit, room: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit) {
    val platform = app.sykino.client.LocalPlatform.current
    androidx.compose.runtime.DisposableEffect(Unit) { platform.wholeScreen(true); onDispose { platform.wholeScreen(false) } }
    androidx.compose.ui.window.Popup(popupPositionProvider = WholeWindow, onDismissRequest = onClose,
        properties = androidx.compose.ui.window.PopupProperties(focusable = true, clippingEnabled = false)) {
        BackHandler(onBack = onClose)
        Box(Modifier.fillMaxSize().background(Color(0xFF07070A))
            .onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown && e.key == Key.Escape) { onClose(); true } else false }) {
            room()
            Box(Modifier.align(Alignment.TopEnd).padding(14.dp)) { RoundButton(JbIcons.close, "Leave full screen", size = 42.dp, onClick = onClose) }
        }
    }
}

private object WholeWindow : androidx.compose.ui.window.PopupPositionProvider {
    override fun calculatePosition(anchorBounds: androidx.compose.ui.unit.IntRect, windowSize: androidx.compose.ui.unit.IntSize,
                                   layoutDirection: androidx.compose.ui.unit.LayoutDirection, popupContentSize: androidx.compose.ui.unit.IntSize) =
        androidx.compose.ui.unit.IntOffset.Zero
}

@Composable
private fun DoorCard(key: String, home: String?, tailscale: String?, watching: List<Admin.Watching>, meVia: String, onClose: () -> Unit) {
    val via = key.removePrefix("door:")
    val (title, line) = when (via) {
        "home" -> "Home network" to "How phones, TVs and computers at home reach your server."
        "tailscale" -> "Away from home" to "How your devices reach your server when you're out: privately through Tailscale (or the internet, without it)."
        else -> "Internet" to "Not a way in for people: where downloads come in from, through your VPN when you have one. Anyone away from home comes in by the Away door."
    }
    // the Away door is also how someone gets in from the internet without Tailscale
    fun door(v: String) = if (v == "internet") "tailscale" else v
    val here = if (via == "internet") 0 else watching.map { it.userId to door(viaOf(it.remote)) }.distinctBy { it.first }.count { it.second == via } + if (door(meVia) == via) 1 else 0
    val address = when (via) { "home" -> home; "tailscale" -> tailscale; else -> null }
    val shape = RoundedCornerShape(18.dp)
    Column(Modifier.widthIn(max = 380.dp).clip(shape).background(Color(0xEE111116)).border(1.dp, hairline2, shape).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            RoundButton(JbIcons.close, "Close", size = 32.dp, onClick = onClose)
        }
        Text(line, fontSize = 13.sp, color = Jb.textDim)
        if (via != "internet") Text(when (here) { 0 -> "Nobody came in this way right now"; 1 -> "1 person came in this way"; else -> "$here people came in this way" },
            fontSize = 13.sp, color = Jb.textFaint)
        if (via != "internet") {
            if (address == null) Text(if (via == "tailscale") "No Tailscale address known for this server yet." else "No home-network address known yet.",
                fontSize = 12.5.sp, color = Jb.textFaint)
            else HiddenAddress(address)
        }
    }
}

/** An address shown as dots until the eye is pressed, with Copy (as on Automation's Health). */
@Composable
private fun HiddenAddress(url: String) {
    var shown by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { delay(1800); copied = false } }
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val address = url.removePrefix("http://").removePrefix("https://").trimEnd('/')
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(if (shown) address else "\u2022".repeat(14), fontSize = 12.5.sp, color = Jb.textFaint,
            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        JbButton(null, { shown = !shown }, icon = if (shown) JbIcons.eyeOff else JbIcons.eye, round = true, iconSize = 16.dp,
            description = if (shown) "Hide the address" else "Show the address")
        GlassButton(if (copied) "Copied" else "Copy", if (copied) JbIcons.check else null, {
            clipboard.setText(androidx.compose.ui.text.AnnotatedString(url)); copied = true
        }, small = true)
    }
}

/** A quiet link-like button under the room. */
@Composable
private fun TextLink(label: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Hit(onClick, shape, Modifier.clip(shape)) { lit ->
        Text(label, fontSize = 13.sp, color = if (lit) Jb.text else Jb.textFaint, fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
    }
}

/**
 * The 3D Office isn't shown here: not wanted yet ([mode] Off) — what it is, with "Show it here" and "Use Sykino Office" — or
 * shown by the separate Sykino Office app (App) — how to open and connect it, with "Show it here instead". The grid of
 * apps under it stays either way.
 */
@Composable
private fun OfficeOffer(mode: app.sykino.client.data.Settings.OfficeMode, server: String, onPick: (app.sykino.client.data.Settings.OfficeMode) -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(panelFill).border(1.dp, hairline, shape).padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (mode == app.sykino.client.data.Settings.OfficeMode.Off) {
            Text("See your apps at work", fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text("A little 3D office where each app is a person: busy when it has work, on a break when it hasn't, asleep when it stops answering. " +
                "Follow a film from the request to the big screen.", fontSize = 13.5.sp, color = Jb.textDim, lineHeight = 20.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 6.dp)) {
                GlassButton("Show it here", JbIcons.server, { onPick(app.sykino.client.data.Settings.OfficeMode.Inside) }, small = true)
                GlassButton("Use Sykino Office", JbIcons.devices, { onPick(app.sykino.client.data.Settings.OfficeMode.App) }, small = true)
            }
        } else {
            Text("Shown in Sykino Office", fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text("Open Sykino Office on a phone or a PC, or in any browser, and pick this server. It asks to be let in: say yes here " +
                "when Sykino asks, so nothing needs typing.", fontSize = 13.5.sp, color = Jb.textDim, lineHeight = 20.sp)
            // where to get it: the update service on the server's computer keeps it in its office/ folder
            val host = remember(server) { urlHost(server) }
            val platform = app.sykino.client.LocalPlatform.current
            if (host != null) {
                val base = "http://$host:${app.sykino.client.data.Updater.PORT}/office/"
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 4.dp)) {
                    GlassButton("Phone app", JbIcons.download, { platform.openUrl(base + "sykino-office.apk") }, small = true)
                    GlassButton("Linux PC", JbIcons.download, { platform.openUrl(base + "sykino-office-linux-x86_64.tar.gz") }, small = true)
                }
                Text("No app? On the server's computer run sykino-office --serve, then open its address on port 8095 in any browser.",
                    fontSize = 12.5.sp, color = Jb.textFaint, lineHeight = 18.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 6.dp)) {
                GlassButton("Show it here instead", JbIcons.server, { onPick(app.sykino.client.data.Settings.OfficeMode.Inside) }, small = true)
                GlassButton("Turn it off", JbIcons.close, { onPick(app.sykino.client.data.Settings.OfficeMode.Off) }, small = true)
            }
        }
    }
}

/** The app behind a desk, as Sykino knows it (null: Jellyfin itself). */
private val DeskInfo.svc: Service? get() = (tag as? app.sykino.client.data.ServiceLink)?.service
