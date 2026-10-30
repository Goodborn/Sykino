// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.animation.togetherWith
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.data.Admin
import app.sykino.client.data.Features
import app.sykino.client.data.setFeature
import app.sykino.client.data.setPartyChat
import app.sykino.client.data.Jellyfin
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** A question waiting for a yes: what's asked, the line under it, the button, whether it's the red one, and what it does. */
private class Ask(val question: String, val detail: String, val confirm: String, val danger: Boolean = false, val done: String? = null, val action: suspend () -> Unit)

/** Why a send or a change didn't go through, in a few words. */
private fun whyFailed(e: Throwable) = when ((e as? app.sykino.client.data.ApiException)?.status) {
    404 -> "the device isn't connected any more"
    401, 403 -> "the server didn't allow it"
    null -> "can't reach the server"
    else -> "the server said no (${(e as app.sykino.client.data.ApiException).status})"
}

/**
 * Server admin (admins only), laid out as User settings is: Back and its name at the top left, its pages
 * (who's watching, the devices, the people, the app's features, the films' folders) in a rail under them
 * with each one's number, and the open page beside it. A phone has the pages in a strip across the top.
 */
@Composable
fun AdminScreen(api: Jellyfin, onBack: () -> Unit, startTab: Int = System.getenv("JB_TEST_ADMIN_TAB")?.toIntOrNull() ?: 0) {
    BackHandler(onBack = onBack)
    val admin = remember { Admin(api) }
    val scope = rememberCoroutineScope()
    var watching by remember { mutableStateOf<List<Admin.Watching>?>(null) }
    var people by remember { mutableStateOf<List<Admin.Person>?>(null) }
    var devices by remember { mutableStateOf<List<Admin.Device>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    var ask by remember { mutableStateOf<Ask?>(null) }
    var messageTo by remember { mutableStateOf<Admin.Watching?>(null) }
    // how the last send or change went ("Sent to Living room TV", "Couldn't send: …"), for a few seconds
    var result by remember { mutableStateOf<Pair<String, Boolean>?>(null) }   // text, went wrong
    var shownResult by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    fun tell(text: String, bad: Boolean = false) { shownResult = text to bad; result = shownResult }
    LaunchedEffect(result) { if (result != null) { delay(if (result!!.second) 6000 else 3500); result = null } }
    // adding a profile (false) or setting up Kids (true), right here instead of Jellyfin's dashboard
    var adding by remember { mutableStateOf<Boolean?>(null) }
    // Devices: only the ones connected now (default), or every device that ever signed in
    var allDevices by remember { mutableStateOf(System.getenv("JB_TEST_ALL_DEVICES") != null) }
    // People: whose panel is open, "Add person" asking adult or child, and whose password is being changed
    var openPerson by remember { mutableStateOf<String?>(null) }
    var choosing by remember { mutableStateOf(false) }
    var passwordFor by remember { mutableStateOf<Admin.Person?>(null) }
    // whose watching hours are being set, and the server's clock (they follow it)
    var hoursFor by remember { mutableStateOf<Admin.Person?>(null) }
    var serverOffset by remember { mutableStateOf<Int?>(null) }
    var savingHours by remember { mutableStateOf(false) }
    LaunchedEffect(hoursFor != null) { if (hoursFor != null && serverOffset == null) serverOffset = admin.serverUtcOffsetMin() }
    // what the server has for two of the features, and chapter pictures being switched on
    var setup by remember { mutableStateOf<Admin.Setup?>(null) }
    var turning by remember { mutableStateOf(false) }
    LaunchedEffect(refresh) { setup = runCatching { admin.setup() }.getOrNull() }
    // Films & shows: the libraries, and the server taking films in
    val scan = remember { app.sykino.client.data.LibraryScan(api) }
    var libraries by remember { mutableStateOf<List<Admin.Library>?>(null) }
    LaunchedEffect(refresh) { libraries = runCatching { admin.libraries() }.getOrNull() }

    LaunchedEffect(refresh) {
        while (true) {
            app.sykino.client.AppVisibility.awaitVisible()
            runCatching {
                watching = admin.connected(); people = admin.people(); devices = admin.devices(); failed = false
            }.onFailure { failed = true }
            delay(5000)
        }
    }

    var messageAll by remember { mutableStateOf(false) }
    // requests waiting for a yes, for the rail (null: automation isn't set up)
    var automationCount by remember { mutableStateOf<Int?>(null) }
    // automation being set up on this PC (over everything); the page loads afresh once it's done
    var settingUp by remember { mutableStateOf(false) }
    var automationRound by remember { mutableIntStateOf(0) }
    // connecting services that already run somewhere (over everything, like the set-up)
    var connecting by remember { mutableStateOf(false) }
    var addingSource by remember { mutableStateOf(false) }
    // the Films & shows page's popups (folder picker, naming, removing), drawn here so they cover the screen
    val librariesPopups = remember { mutableStateOf<(@Composable () -> Unit)?>(null) }
    val w = watching.orEmpty()
    val films = w.filter { it.film != null }
    val all = people.orEmpty()
    val server = api.session.serverName.ifEmpty { "Your server" }
    val online = w.map { it.userId }.toSet().size
    // each part of the page; Features always as a list that opens in place (it sits in half the width)
    @Composable
    fun part(tab: Int, compact: Boolean) = Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        when (tab) {
            0 -> if (watching == null) Waiting() else {
                NowStats(w, all, compact)
                if (films.isEmpty()) NothingHere(JbIcons.playLine, "Nobody's watching a film right now", "When someone starts one, it shows here as a card.")
                else WatchWall(api, films, compact,
                    onStop = { s -> ask = Ask("Stop ${s.film} for ${s.user}?", "Their player closes on ${s.device}.", "Stop", danger = true,
                        done = "Stopped ${s.film} on ${s.device}") { admin.stop(s.sessionId) } },
                    onMessage = { messageTo = it })
                val browsing = w.filter { it.film == null }
                if (browsing.isNotEmpty()) Column {
                    Eyebrow("Also connected", Modifier.padding(top = 10.dp, bottom = 12.dp))
                    GroupCard {
                        browsing.forEachIndexed { i, s ->
                            if (i > 0) RowLine()
                            BrowsingRow(s) { messageTo = s }
                        }
                    }
                }
            }
            // People: a card each; tapping one opens everything about that person
            1 -> if (people == null) Waiting() else PeopleGrid(api, all, online = w.map { it.userId }.toSet(),
                watching = films.associate { it.userId to it.film!! }, openId = openPerson,
                onOpen = { openPerson = it.id }, onAdd = { choosing = true })
            2 -> if (devices == null) Waiting() else {
                val online = w.map { it.deviceId }.toSet()
                fun Admin.Device.isOnline() = ids.any { it in online }
                // not used for a month: signed in once and forgotten
                val monthAgo = System.currentTimeMillis() - 30L * 24 * 3600 * 1000
                val unused = devices.orEmpty().filter { !it.isOnline() && (it.lastSeen ?: 0L) < monthAgo }
                @Composable
                fun signOutUnused() = GlassButton("Sign out unused (${unused.size})", JbIcons.logout, {
                    ask = Ask("Sign out ${unused.size} unused ${if (unused.size == 1) "device" else "devices"}?",
                        "The ones nobody has used for a month. Anyone using one again just signs in again.",
                        "Sign out", danger = true, done = "Signed out ${unused.size} unused") { unused.forEach { admin.signOut(it) } }
                }, small = true)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    RailPill("Connected now", !allDevices, count = devices.orEmpty().count { it.isOnline() }) { allDevices = false }
                    RailPill("All devices", allDevices, count = devices.orEmpty().size) { allDevices = true }
                    if (allDevices && unused.isNotEmpty() && !compact) { Spacer(Modifier.weight(1f)); signOutUnused() }
                }
                if (allDevices && unused.isNotEmpty() && compact) signOutUnused()
                val shown = devices.orEmpty().filter { allDevices || it.isOnline() }
                if (shown.isEmpty()) NothingHere(JbIcons.devices, "No devices connected right now", "Tap All devices to see every one that has signed in.")
                else GroupCard {
                    shown.forEachIndexed { i, d ->
                        if (i > 0) RowLine()
                        DeviceRow(d, connected = d.isOnline(), compact) {
                            ask = Ask("Sign out ${d.name}?", "${d.user.ifEmpty { "Whoever uses it" }} will have to sign in again on that device.",
                                "Sign out", danger = true) { admin.signOut(d) }
                        }
                    }
                }
            }
            // Features: a card each, with a little picture of what it does
            3 -> {
                val features = app.sykino.client.LocalFeatures.current
                fun everyone(key: String, on: Boolean) = scope.launch {
                    all.forEach { p -> runCatching { api.setFeature(p.id, key, on) } }
                }
                val s0 = setup
                val plugin = s0?.introMarkers == true
                val skipOn = plugin && features.skipIntro
                val picturesOn = s0?.chapterPictures == true && features.chapterPictures
                val watching = "While watching"
                val grownUps = all.filter { !it.admin }
                val chatOn = grownUps.isNotEmpty() && grownUps.all { it.chat }
                FeatureList(listOf(
                    FeatureTile(watching, "Skip intro", "Skip buttons for intros, recaps and credits",
                        "A Skip button shows while an intro, a recap or the credits play. It never skips by itself. " +
                            "The server finds those parts with the Intro Skipper plugin.",
                        JbIcons.forward, Color(0xFFB08A5A), Color(0xFFDDB98A), skipOn,
                        when { s0 == null -> "Checking…"; !plugin -> "Needs a plugin"; else -> null }, skipPicture) {
                        if (s0 != null && !plugin) ask = Ask("Skip intro needs a plugin",
                            "In Jellyfin: Dashboard → Plugins → Repositories → add https://intro-skipper.org/manifest.json, " +
                                "then install Intro Skipper from the Catalog and restart Jellyfin.", "Got it") {}
                        else if (plugin) { features.skipIntro = !skipOn; everyone(Features.SKIP_INTRO, !skipOn) } },
                    FeatureTile(watching, "Chapter pictures", "A picture for each chapter, also while you drag",
                        "Films with named chapters get a picture for each one, in the Chapters row and above the seek bar while you drag. " +
                            "The server takes one picture per chapter, usually within minutes.",
                        JbIcons.chapters, Color(0xFF5E9FB0), Color(0xFF8CC7D2), picturesOn,
                        if (turning) "Switching…" else null, chapterPicture) {
                        if (turning || s0 == null) return@FeatureTile
                        val go: suspend () -> Unit = {
                            turning = true
                            runCatching { admin.setChapterPictures(!picturesOn) }
                            features.chapterPictures = !picturesOn; everyone(Features.CHAPTER_PICTURES, !picturesOn)
                            turning = false
                        }
                        // turning it on sets the server to work for a while, so it asks first
                        if (picturesOn) scope.launch { go(); refresh++ }
                        else ask = Ask("Turn on chapter pictures?", "The server takes one picture for each chapter of every film that has chapters. " +
                            "It does this once, usually in a few minutes; new films get theirs when they're added.", "Turn on", action = go) },
                    FeatureTile(watching, "Find a line", "Type a quote, jump to that moment",
                        "Type a few words someone says and the film jumps to that line. It reads the film's text subtitles, so it works on films that have them.",
                        JbIcons.subtitlesLine, Color(0xFFC9974A), Color(0xFFE8C27E), features.findLine, null, findLinePicture) {
                        features.findLine = !features.findLine; everyone(Features.FIND_LINE, features.findLine) },
                    FeatureTile(watching, "Smoother playback", "Offers the server's help when a film stutters",
                        "When a film keeps stopping to load, the player offers to let the server convert it to something lighter. " +
                            "Nothing changes unless someone says yes.",
                        JbIcons.playLine, Color(0xFF5FAF8E), Color(0xFF8FD2B0), features.smoother, null, smootherPicture) {
                        features.smoother = !features.smoother; everyone(Features.SMOOTHER, features.smoother) },
                    FeatureTile("Watching together", "Watch party chat", "Everyone in a watch party can write to each other",
                        "A chat button by the watch party's, and new lines faded over the film for a few seconds; each person picks where and how big in their Settings. " +
                            "Jellyfin only passes chat on between profiles allowed to control other people's devices, so this switches that on for everyone. " +
                            "With it, a profile could also pause or stop anyone's film from Jellyfin's own web page or apps. Sykino only uses it for chat.",
                        JbIcons.message, Color(0xFFB0708F), Color(0xFFD9A0BC), chatOn, if (turning) "Switching…" else null, chatPicture) {
                        if (turning || people == null) return@FeatureTile
                        val go: suspend () -> Unit = {
                            turning = true
                            grownUps.forEach { p -> runCatching { api.setPartyChat(p.id, !chatOn) } }
                            turning = false
                        }
                        if (chatOn) scope.launch { go(); refresh++ }
                        else ask = Ask("Turn on watch party chat?",
                            "Jellyfin passes chat on only between profiles allowed to control other people's devices, so everyone gets that. " +
                                "It means a profile could also pause or stop anyone's film from Jellyfin's own web page or apps, not just in a watch party. " +
                                "Sykino only uses it for chat. You can switch it off here any time.", "Turn on", action = go) },
                    FeatureTile("Finding films", "Story search", "Find films by their story or an actor",
                        "Search also looks through what films are about and who's in them, so \"heist in Paris\" or an actor's name finds the right film.",
                        JbIcons.search, Color(0xFF6F8FD6), Color(0xFF8FB5E6), features.storySearch, null, storySearchPicture) {
                        features.storySearch = !features.storySearch; everyone(Features.STORY_SEARCH, features.storySearch) },
                ), compact)
            }
            4 -> LibrariesPart(api, admin, scan, compact, librariesPopups)
            5 -> androidx.compose.runtime.key(automationRound) {
                AutomationPart(api, compact, ::tell, onConnect = { connecting = true }, onAddSource = { addingSource = true }, onRemoved = { automationRound++ },
                    onSetUp = app.sykino.client.LocalPlatform.current.automationInstaller?.let { { settingUp = true } }) { automationCount = it }
            }
        }
    }
    // the open page, as the tabs counted (0 watching, 1 people, 2 devices, 3 features, 4 films & shows, 5 automation); Watching now first
    var open by remember { mutableStateOf((AdminStart.tab.also { AdminStart.tab = null } ?: System.getenv("JB_TEST_ADMIN_TAB")?.toIntOrNull() ?: startTab).coerceIn(0, 5)) }
    val features = app.sykino.client.LocalFeatures.current
    val featuresOn = listOf(features.findLine, features.storySearch, features.smoother, setup?.introMarkers == true && features.skipIntro,
        setup?.chapterPictures == true && features.chapterPictures, people.orEmpty().filter { !it.admin }.let { g -> g.isNotEmpty() && g.all { it.chat } }).count { it }
    val connected = devices.orEmpty().count { d -> w.any { it.deviceId in d.ids } }
    val folders = libraries?.sumOf { it.folders.size }
    val parts = listOf(
        AdminPart("Watching now", when (films.size) { 0 -> "Nobody's watching a film right now"; 1 -> "1 film playing right now"; else -> "${films.size} films playing right now" },
            JbIcons.playLine, films.size.takeIf { watching != null }?.toString()),
        AdminPart("People", "Everyone with a profile on $server · $online online", JbIcons.peopleLine, people?.let { all.size.toString() }),
        AdminPart("Devices", "Phones, TVs and computers signed in to $server", JbIcons.devices, devices?.let { connected.toString() }),
        AdminPart("App features", "Switch them on or off for everyone on $server", JbIcons.spark, "$featuresOn on"),
        AdminPart("Films & shows", "The folders your films and shows come from", JbIcons.folder, folders?.toString()),
        AdminPart("Automation", "From a request to a film, one app for each step", JbIcons.download, automationCount?.takeIf { it > 0 }?.toString()),
    )
    // grouped as Settings is: what's going on now, then what the server holds
    val groups = listOf("Right now" to listOf(0, 2), "Your server" to listOf(1, 3, 4), "New films" to listOf(5))
    // the address to tell the family, when their devices don't find the server by themselves
    val reach = api.session.serverUrl.takeIf { app.sykino.client.data.isHomeNetwork(it) }?.let { " · " + shortAddress(it) }.orEmpty()
    val status = if (failed) "$server · can't reach it right now, trying again…"
        else "$server$reach"
    val groupOf = { i: Int -> groups.first { i in it.second }.first }
    val actions: @Composable (Boolean) -> Unit = { small ->
        if (open == 0 && w.isNotEmpty()) GlassButton(if (small) "Message" else "Message everyone", JbIcons.message, { messageAll = true }, small = small)
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(railBg)) {
        val phone = maxWidth < 600.dp
        val narrow = maxWidth < 900.dp
        Box(Modifier.fillMaxSize()) { CalmGlow() }
        // the open page: its title, then its own content, fading across when another is picked
        @Composable
        fun page(m: Modifier, compact: Boolean, pad: Dp) = androidx.compose.animation.AnimatedContent(open, m, label = "admin",
            transitionSpec = { androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220, delayMillis = 60)) togetherWith
                androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(120)) }) { at ->
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(end = pad, bottom = 40.dp)) {
                if (!phone) Row(Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(groupOf(at).uppercase(), fontSize = 11.sp, color = Jb.textFaint, fontWeight = FontWeight.SemiBold, letterSpacing = 1.3.sp, maxLines = 1)
                        Text(parts[at].name, fontSize = if (narrow) 22.sp else 26.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp, maxLines = 1)
                        Text(parts[at].about, fontSize = 13.sp, color = Jb.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    actions(false)
                }
                part(at, compact)
            }
        }
        if (!phone) Row(Modifier.fillMaxSize().safeDrawingPadding().padding(start = if (narrow) 16.dp else 26.dp, top = if (narrow) 16.dp else 20.dp),
            horizontalArrangement = Arrangement.spacedBy(if (narrow) 16.dp else 24.dp)) {
            Column(Modifier.width(if (narrow) 220.dp else 300.dp).fillMaxHeight().padding(bottom = if (narrow) 16.dp else 20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                AdminHead(status, onBack)
                AdminRail(parts, groups, open, Modifier.fillMaxWidth().weight(1f, fill = false)) { open = it }
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
                page(Modifier.fillMaxSize(), compact = maxWidth < 760.dp, pad = if (narrow) 16.dp else 26.dp)
            }
        }
        // a phone: the pages as tiles in a strip under the heading, the open one below them
        else Column(Modifier.fillMaxSize().safeDrawingPadding().padding(start = 16.dp, top = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(Modifier.padding(end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { AdminHead(status, onBack) }
                actions(true)
            }
            AdminStrip(parts, groups, open) { open = it }
            page(Modifier.weight(1f).fillMaxWidth(), compact = true, pad = 16.dp)
        }
    }

    librariesPopups.value?.invoke()
    Leaving(settingUp) {
        AutomationSetUp(api, onDone = { settingUp = false; automationRound++ }, onConnect = { settingUp = false; connecting = true }, onBack = { settingUp = false })
    }
    Leaving(addingSource) {
        AddSource(api, ::tell) { added -> addingSource = false; if (added) automationRound++ }
    }
    Leaving(connecting) {
        AutomationConnect(api, ::tell) { saved -> connecting = false; if (saved) automationRound++ }
    }
    Leaving(all.firstOrNull { it.id == openPerson }) { p ->
        val now = w.firstOrNull { it.userId == p.id && it.film != null } ?: w.firstOrNull { it.userId == p.id }
        PersonPanel(api, p, now, online = now != null || p.id == api.session.userId,
            onDismiss = { openPerson = null },
            onDownloads = { on -> scope.launch { runCatching { admin.setDownloads(p.id, on) }; refresh++ } },
            onRequests = { on -> scope.launch { runCatching { api.setFeature(p.id, Features.REQUESTS, on) }; refresh++ } },
            onPassword = { passwordFor = p },
            onHours = { hoursFor = p },
            onPause = {
                ask = if (p.paused) Ask("Allow ${p.name} again?", "They can sign in and watch again.", "Allow") { admin.setPaused(p.id, false) }
                else Ask("Pause ${p.name}?", "They're blocked right away and can't sign in or watch until you allow them again.", "Pause", danger = true) {
                    admin.setPaused(p.id, true)
                }
            },
            onRemove = {
                ask = Ask("Remove ${p.name}?", "Their profile, watch history and favourites are removed from the server. " +
                    "Films stay. This can't be undone.", "Remove", danger = true) { admin.deleteProfile(p.id); openPerson = null }
            })
    }
    Leaving(hoursFor) { p ->
        HoursDialog(p, serverOffset, savingHours, onDismiss = { hoursFor = null }, onSave = { h ->
            savingHours = true
            scope.launch {
                runCatching { admin.setHours(p.id, h) }
                    .onSuccess { hoursFor = null; tell(if (h.anyTime) "${p.name} can watch at any time" else "Watching hours saved for ${p.name}") }
                    .onFailure { tell("Couldn't save ${p.name}'s hours: ${whyFailed(it)}", bad = true) }
                savingHours = false
                refresh++
            }
        })
    }
    Leaving(ask) { a ->
        RailDialog(a.question, a.confirm, detail = a.detail, danger = a.danger, showCancel = a.confirm != "Got it",
            onConfirm = { ask = null; scope.launch {
                runCatching { a.action() }
                    .onSuccess { a.done?.let { tell(it) } }
                    .onFailure { tell("Couldn't ${a.confirm.lowercase()}: ${whyFailed(it)}", bad = true) }
                refresh++
            } },
            onDismiss = { ask = null })
    }
    Leaving(choosing) { AddChooser(onPick = { kids -> choosing = false; adding = kids }, onDismiss = { choosing = false }) }
    Leaving(passwordFor) { p ->
        val isMe = p.id == api.session.userId
        var current by remember { mutableStateOf("") }
        var new by remember { mutableStateOf("") }
        var again by remember { mutableStateOf("") }
        var problem by remember { mutableStateOf<String?>(null) }
        var busy by remember { mutableStateOf(false) }
        RailDialog(if (isMe) "Change your password" else "New password for ${p.name}", "Save", busy = busy,
            onConfirm = {
                if (busy) return@RailDialog
                if (new != again) { problem = "The two new passwords aren't the same."; return@RailDialog }
                busy = true
                scope.launch {
                    problem = runCatching { admin.setPassword(p.id, new, current) }.exceptionOrNull()?.let {
                        if (isMe) "That isn't your current password." else "The server didn't take it. Nothing was changed."
                    }
                    busy = false
                    if (problem == null) passwordFor = null
                }
            },
            onDismiss = { passwordFor = null },
            detail = "Leave it empty to open ${if (isMe) "your profile" else p.name} with one tap, without a password.",
        ) {
            if (isMe) RailField(current, { current = it; problem = null }, "Current password", password = true)
            RailField(new, { new = it; problem = null }, "New password or PIN", password = true)
            RailField(again, { again = it; problem = null }, "New password again", password = true)
            problem?.let { Text(it, color = bad, fontSize = 14.sp) }
        }
    }
    val currentFeatures = app.sykino.client.LocalFeatures.current
    val requests = LocalRequests.current
    Leaving(adding) { kids ->
        var name by remember { mutableStateOf("") }
        var password by remember { mutableStateOf("") }
        var problem by remember { mutableStateOf<String?>(null) }
        var busy by remember { mutableStateOf(false) }
        RailDialog(if (kids) "Add a child" else "Add an adult", "Add", busy = busy,
            onConfirm = {
                val n = name.trim().ifEmpty { if (kids) "Kids" else "" }
                if (busy) return@RailDialog
                val chatForNew = all.filter { !it.admin }.let { g -> g.isNotEmpty() && g.all { it.chat } }
                if (n.isEmpty()) { problem = "Type a name first."; return@RailDialog }
                busy = true
                scope.launch {
                    problem = api.addProfile(n, if (kids) "" else password, kids)
                    busy = false
                    if (problem == null) {
                        // a new adult gets their own sign-in for asking for films straight away
                        if (!kids) requests?.let { r -> app.sykino.client.data.Requests.background.launch { r.giveSignIns() } }
                        // the new profile gets the current feature switches
                        val features = currentFeatures
                        runCatching { admin.people().firstOrNull { it.name.equals(n, true) } }.getOrNull()?.let { p ->
                            runCatching { api.setFeature(p.id, Features.FIND_LINE, features.findLine) }
                            runCatching { api.setFeature(p.id, Features.STORY_SEARCH, features.storySearch) }
                            runCatching { api.setFeature(p.id, Features.SKIP_INTRO, features.skipIntro) }
                            runCatching { api.setFeature(p.id, Features.CHAPTER_PICTURES, features.chapterPictures) }
                            runCatching { api.setFeature(p.id, Features.SMOOTHER, features.smoother) }
                            // and chat, when everyone else has it
                            if (chatForNew) runCatching { api.setPartyChat(p.id, true) }
                        }
                        adding = null; refresh++
                    }
                }
            },
            onDismiss = { adding = null },
            detail = if (kids) "Family-rated films and shows only (up to PG), no password, opens with one tap. Leave the name empty for \"Kids\"."
                else "It shows on \"Who's watching?\" right away. Leave the password empty to open it with one tap.",
        ) {
            RailField(name, { name = it.take(40); problem = null }, if (kids) "Name (Kids)" else "Name")
            if (!kids) RailField(password, { password = it }, "Password or PIN (optional)", password = true)
            problem?.let { Text(it, color = bad, fontSize = 14.sp) }
        }
    }
    Leaving(messageAll) {
        var text by remember { mutableStateOf("") }
        RailDialog("Message everyone", "Send",
            onConfirm = { messageAll = false; if (text.isNotBlank()) scope.launch {
                val to = watching.orEmpty()
                val failed = to.filter { s -> runCatching { admin.message(s.sessionId, text.trim()) }.isFailure }
                val silent = to.filter { !it.canMessage } - failed.toSet()
                when {
                    to.isEmpty() -> tell("Nobody's connected to send it to", bad = true)
                    failed.isNotEmpty() -> tell("Couldn't send to ${failed.joinToString { it.device }}", bad = true)
                    silent.isNotEmpty() -> tell("Sent, but ${silent.joinToString { it.device }} may not show it (update the app there)", bad = true)
                    else -> tell(if (to.size == 1) "Sent to ${to[0].device}" else "Sent to ${to.size} devices")
                }
            } },
            onDismiss = { messageAll = false }, detail = "It pops up on every connected device for a few seconds.",
        ) { RailField(text, { text = it }, "e.g. Server restarts in 5 minutes") }
    }
    Leaving(messageTo) { s ->
        var text by remember { mutableStateOf("") }
        RailDialog("Message ${s.user}", "Send",
            onConfirm = { messageTo = null; if (text.isNotBlank()) scope.launch {
                runCatching { admin.message(s.sessionId, text.trim()) }
                    .onSuccess { tell(if (s.canMessage) "Sent to ${s.device}" else "Sent, but ${s.device} may not show it (update the app there)", bad = !s.canMessage) }
                    .onFailure { tell("Couldn't send to ${s.device}: ${whyFailed(it)}", bad = true) }
            } },
            onDismiss = { messageTo = null }, detail = "It pops up on ${s.device} for a few seconds.",
        ) { RailField(text, { text = it }, "e.g. Dinner's ready!") }
    }
    androidx.compose.animation.AnimatedVisibility(result != null, enter = fadeIn(), exit = fadeOut(),
        modifier = Modifier.fillMaxSize().safeDrawingPadding()) {
        val (text, wrong) = shownResult ?: return@AnimatedVisibility
        Box(Modifier.fillMaxSize().padding(bottom = 40.dp, start = 24.dp, end = 24.dp), contentAlignment = Alignment.BottomCenter) {
            Text(text, color = if (wrong) bad else Jb.text, fontSize = 15.sp,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.85f)).padding(horizontal = 20.dp, vertical = 12.dp))
        }
    }
}

@Composable
internal fun Waiting() = Box(Modifier.fillMaxWidth().padding(top = 60.dp), contentAlignment = Alignment.Center) { Spinner(32.dp) }

/** Nothing to show: an icon, a line and what to do about it, in a quiet dashed card. */
@Composable
internal fun NothingHere(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, line: String) {
    Column(Modifier.fillMaxWidth().dashed(hairline2, 18.dp).padding(vertical = 44.dp, horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        IconTile(icon, Jb.textDim, 44.dp)
        Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 14.dp))
        Text(line, fontSize = 13.5.sp, color = Jb.textFaint, modifier = Modifier.padding(top = 4.dp))
    }
}

/** Four quiet numbers in one strip, split by hairlines (two by two on a phone). */
@Composable
private fun NowStats(w: List<Admin.Watching>, people: List<Admin.Person>, compact: Boolean) {
    val films = w.filter { it.film != null }
    val online = w.map { it.userId }.toSet().size
    val stats = listOf(
        "${films.size}" to "Watching now",
        "${films.count { !it.converted }}" to "Playing the original",
        "${films.count { it.converted }}" to "Being converted",
        "$online" to "People online",
    )
    val shape = RoundedCornerShape(18.dp)
    @Composable fun Stat(i: Int, modifier: Modifier) = Column(modifier.padding(horizontal = 20.dp, vertical = 18.dp)) {
        val (n, label) = stats[i]
        Row(verticalAlignment = Alignment.Bottom) {
            Text(n, fontSize = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.6).sp, lineHeight = 30.sp)
            if (i == 3 && people.isNotEmpty()) Text(" of ${people.size}", fontSize = 15.sp, color = Jb.textFaint, modifier = Modifier.padding(bottom = 3.dp))
        }
        Text(label, fontSize = 13.sp, color = Jb.textFaint, maxLines = 1, modifier = Modifier.padding(top = 4.dp))
    }
    Column(Modifier.fillMaxWidth().clip(shape).background(panelFill).border(1.dp, hairline, shape)) {
        (if (compact) listOf(0..1, 2..3) else listOf(0..3)).forEachIndexed { r, range ->
            if (r > 0) RowLine()
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                range.forEach { i ->
                    if (i != range.first) Box(Modifier.width(1.dp).fillMaxHeight().background(hairline))
                    Stat(i, Modifier.weight(1f))
                }
            }
        }
    }
}

/**
 * Who's watching as a wall of films: the first big on the left, the next two stacked beside it, any
 * more in rows of three under them (a phone: one under another). Each card is the film's picture with
 * who, where, how far and whether the server converts; Message and Stop sit on the card.
 */
@Composable
private fun WatchWall(api: Jellyfin, films: List<Admin.Watching>, compact: Boolean, onStop: (Admin.Watching) -> Unit, onMessage: (Admin.Watching) -> Unit) {
    val card: @Composable (Admin.Watching, Boolean, Modifier) -> Unit = { s, big, m -> WatchCard(api, s, big, { onStop(s) }, { onMessage(s) }, m) }
    if (compact) {
        films.forEachIndexed { i, s -> card(s, i == 0, Modifier.fillMaxWidth().height(if (i == 0) 280.dp else 210.dp)) }
        return
    }
    val first = films.take(3)
    Row(Modifier.fillMaxWidth().height(if (first.size == 1) 400.dp else 460.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        when (first.size) {
            1 -> card(first[0], true, Modifier.weight(1f).fillMaxHeight())
            2 -> { card(first[0], true, Modifier.weight(1.35f).fillMaxHeight()); card(first[1], true, Modifier.weight(1f).fillMaxHeight()) }
            else -> {
                card(first[0], true, Modifier.weight(1.35f).fillMaxHeight())
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    card(first[1], false, Modifier.weight(1f).fillMaxWidth())
                    card(first[2], false, Modifier.weight(1f).fillMaxWidth())
                }
            }
        }
    }
    films.drop(3).chunked(3).forEach { row ->
        Row(Modifier.fillMaxWidth().height(222.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            row.forEach { card(it, false, Modifier.weight(1f).fillMaxHeight()) }
            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun WatchCard(api: Jellyfin, s: Admin.Watching, big: Boolean, onStop: () -> Unit, onMessage: () -> Unit, modifier: Modifier) {
    val shape = RoundedCornerShape(20.dp)
    Box(modifier.clip(shape).background(Color(0xFF111217)).border(1.dp, hairline, shape)) {
        val pic = s.item?.let { api.backdrop(it, 1280) } ?: s.filmId?.let { api.image(it, "Backdrop", 1280, null) }
        if (pic != null) AsyncImage(pic, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter)
        // dark from the bottom up, so the words always read
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
            0f to Color.Black.copy(alpha = 0.25f), 0.22f to Color.Transparent, 0.5f to railBg.copy(alpha = 0.45f), 1f to railBg.copy(alpha = 0.96f))))
        Row(Modifier.align(Alignment.TopEnd).padding(14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RoundButton(JbIcons.message, "Message ${s.user}", solid = true, onClick = onMessage)
            RoundButton(JbIcons.stop, "Stop", solid = true, tint = bad, onClick = onStop)
        }
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = if (big) 26.dp else 20.dp, vertical = if (big) 24.dp else 18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FaceCircle(s.user, if (big) 32.dp else 28.dp)
                Spacer(Modifier.width(10.dp))
                Text(s.user, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text(" · ${s.device}", fontSize = 14.sp, color = Jb.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(s.film.orEmpty(), fontSize = if (big) 32.sp else 22.sp, fontWeight = FontWeight.Bold, letterSpacing = if (big) (-0.8).sp else (-0.4).sp,
                lineHeight = if (big) 36.sp else 26.sp, maxLines = if (big) 2 else 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = if (big) 12.dp else 8.dp, bottom = 8.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val label = listOfNotNull(if (s.converted) "Converting" else "Original", s.quality).joinToString(" · ")
                StatusChip(label, if (s.converted) warn else good)
                when {
                    s.paused -> Text("Paused", fontSize = 13.5.sp, color = Jb.textDim, maxLines = 1)
                    s.converted -> s.why?.let { Text(it, fontSize = 13.5.sp, color = Jb.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
            }
            Progress(s.progress, Modifier.padding(top = if (big) 18.dp else 14.dp))
            if (big && s.runtimeMs > 0) Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                Text(app.sykino.client.data.formatClock(s.positionMs), fontSize = 12.5.sp, color = Jb.textFaint, modifier = Modifier.weight(1f))
                val ends = java.time.LocalTime.now().plusSeconds((s.runtimeMs - s.positionMs).coerceAtLeast(0) / 1000)
                Text("ends %02d:%02d".format(ends.hour, ends.minute), fontSize = 12.5.sp, color = Jb.textFaint)
            }
        }
    }
}

/** Someone connected but not watching a film: one quiet row. */
@Composable
private fun BrowsingRow(s: Admin.Watching, onMessage: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        FaceCircle(s.user, 36.dp, dot = good)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(s.user, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text("${s.device} · ${s.app} · browsing · ${agoText(s.lastSeen)}", fontSize = 13.sp, color = Jb.textFaint, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
        }
        RoundButton(JbIcons.message, "Message ${s.user}", onClick = onMessage)
    }
}

@Composable
private fun DeviceRow(d: Admin.Device, connected: Boolean, compact: Boolean, onSignOut: () -> Unit) {
    val tv = listOf("tv", "fire", "shield", "chromecast", "roku").any { d.name.contains(it, true) }
    GroupRow(d.name, listOf(d.app, d.user, d.lastSeen?.let { if (connected) "now" else agoText(it) }).filterNot { it.isNullOrEmpty() }.joinToString(" · "),
        if (tv) JbIcons.tv else JbIcons.devices) {
        if (connected && !compact) StatusChip("Connected", good, Modifier.padding(end = 12.dp))
        if (compact) RoundButton(JbIcons.logout, "Sign out", size = 36.dp, tint = bad, onClick = onSignOut)
        else GlassButton("Sign out", JbIcons.logout, onSignOut, small = true)
    }
}
