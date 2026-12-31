// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import app.sykino.client.ui.Text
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
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import app.sykino.client.data.isTailscale
import app.sykino.client.data.isHomeNetwork
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import coil3.compose.LocalPlatformContext
import app.sykino.client.LocalPlatform
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.ServerInfo
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** First start: pick a server found on the network, or type its address. */
@Composable
fun ServerScreen(api: Jellyfin, finder: ServerFinder, onConnected: () -> Unit, onHelp: () -> Unit = {},
                 onSetUp: (ServerInfo) -> Unit = {}, onGetJellyfin: () -> Unit = {},
                 /** the very first start: the search plays as a short scene before the list ([FirstFind]) */
                 firstTime: Boolean = false, onFirstShown: () -> Unit = {}) {
    val platform = LocalPlatform.current
    val scope = rememberCoroutineScope()
    val servers = finder.servers
    val searching = finder.searching
    var searchRound by remember { mutableIntStateOf(0) }
    var address by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var pins by remember { mutableStateOf(api.session.pinned) }
    var problem by remember { mutableStateOf<String?>(null) }
    var connectingTo by remember { mutableStateOf<String?>(null) }
    var manual by remember { mutableStateOf(false) }
    // the button goes once pressed: the box takes the remote (else it's lost, and the next press lands on a server)
    val addressBox = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(manual) { if (manual) { kotlinx.coroutines.delay(50); runCatching { addressBox.requestFocus() } } }
    var notSetUp by remember { mutableStateOf<ServerInfo?>(null) }
    var intro by remember { mutableStateOf(firstTime && pins.isEmpty() && api.session.serverUrl.isEmpty()) }
    LaunchedEffect(Unit) { if (intro) onFirstShown() }

    // the first search may already be running (it starts behind the splash); until something
    // turns up, keep quietly looking for a minute (a phone just joining the Wi-Fi, a slow start)
    LaunchedEffect(searchRound) {
        if (searchRound > 0) finder.search(platform::multicastLock)
        repeat(15) {
            if (finder.servers.isNotEmpty()) return@LaunchedEffect
            if (!finder.searching) finder.search(platform::multicastLock)
            delay(4000)
        }
    }
    // a pinned server is up there already: not a second time among the found ones, unless its pinned address (Tailscale's,
    // say) doesn't answer from here
    var downPins by remember { mutableStateOf<Set<String>>(emptySet()) }
    LaunchedEffect(pins, servers) {
        downPins = kotlinx.coroutines.coroutineScope {
            pins.map { p -> async { p.address to (api.status(p.address) != null) } }.awaitAll().filterNot { it.second }.map { it.first }.toSet()
        }
    }
    val shown = servers.filter { s -> pins.none { it.address == s.address || (s.id.isNotEmpty() && it.id == s.id && it.address !in downPins) } }
    // the remote starts on the first server, once one turns up (a pinned one when that's all there is)
    val firstServer = rememberStartFocus(servers.isNotEmpty())

    fun connect(addr: String) {
        error = null
        busy = true
        scope.launch {
            val info = api.probeTyped(addr)
            busy = false
            if (info == null) {
                error = "No Jellyfin server answered at ${addr.trim()}. Is it on, and is this device on the same network?"
            } else if (!info.setUp) {
                // a brand-new Jellyfin: its owner and film folders, once, right here
                notSetUp = info
            } else {
                api.session.setServer(info.address, info.name, info.id)
                onConnected()
            }
        }
    }

    Box(Modifier.fillMaxSize().jbPage().safeDrawingPadding().imePadding(), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 520.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Entrance(0) {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Logo(44.dp)
                    Text(
                        "Pick your Jellyfin server",
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 6.dp),
                    )
                    Text(
                        if (noTouch()) "That's the computer where your films and shows are kept. Pick the one to watch from."
                            else "That's the computer where your films and shows are kept. Tap the one to watch from.",
                        color = Jb.textDim, fontSize = 14.sp, lineHeight = 20.sp, textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 6.dp),
                    )
                }
            }
            if (pins.isNotEmpty()) PinnedServers(api, pins, onPinsChanged = { pins = api.session.pinned },
                onConnected = { onConnected() }, onError = { problem = it },
                first = if (shown.isEmpty()) Modifier.startFocus(firstServer) else Modifier)
            Entrance(1) { SearchStatus(searching, shown.size.takeIf { it > 0 } ?: servers.size, onAgain = { searchRound++ }) }
            // found = answering right now, so they get the green light like online pins
            shown.forEachIndexed { i, s ->
                val pinned = pins.any { it.address == s.address }
                androidx.compose.runtime.key(s.address) {
                    Entrance(i + 2) {
                        PinCard(s, servers, up = true, current = false, busy = busy && connectingTo == s.address,
                            onClick = { connectingTo = s.address; connect(s.address) },
                            onPin = if (!pinned && pins.size < 4) ({ api.session.pin(s); pins = api.session.pinned }) else null,
                            modifier = if (i == 0) Modifier.startFocus(firstServer) else Modifier)
                    }
                }
            }
            if (shown.isNotEmpty()) Entrance(shown.size + 2) { KindLegend(shown.map { it.address }, Modifier.padding(horizontal = 4.dp)) }
            // typing an address is for the few who need it; hidden until asked for
            Entrance(servers.size + 3) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (!manual) JbButton("Enter an address yourself", { manual = true },
                        primary = !searching && servers.isEmpty() && pins.isEmpty() && platform.serverInstaller == null,
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                    else {
                        JbField(
                            address, { address = it },
                            placeholder = "e.g. 192.168.1.20 or 100.101.102.103",
                            keyboardType = KeyboardType.Uri,
                            onDone = { if (address.isNotBlank()) connect(address) },
                            modifier = Modifier.fillMaxWidth().focusRequester(addressBox),
                        )
                        // for people who've never looked up an address
                        Text(
                            "It's the address of the computer or NAS that runs Jellyfin, usually something like " +
                                "192.168.1.20 or 192.168.0.20. Jellyfin shows it under Dashboard → Networking. " +
                                "Port 8096 is added for you.",
                            color = Jb.textFaint, fontSize = 13.sp, lineHeight = 18.sp,
                        )
                        // phones can't find Tailscale servers by searching, so say so where the address is typed
                        TailscaleNote()
                        error?.let { Text(it, color = Jb.danger, fontSize = 14.sp) }
                        JbButton(
                            "Connect", { connect(address) },
                            primary = true, busy = busy, enabled = address.isNotBlank(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    notSetUp?.let { info ->
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Jb.accent.copy(alpha = 0.1f)).padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text("This server isn't set up yet", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            Text("A brand-new Jellyfin needs its first admin and its film folders, once. Do it right here.",
                                color = Jb.textDim, fontSize = 13.sp, lineHeight = 18.sp)
                            JbButton("Set it up", { onSetUp(info) }, primary = true)
                        }
                    }
                    JbButton("Can't find your server?", onHelp, icon = JbIcons.info, modifier = Modifier.fillMaxWidth())
                    // the PC app can put Jellyfin on this PC any time; phones and TVs explain, when nothing's found
                    val nothing = !searching && servers.isEmpty() && pins.isEmpty()
                    if (platform.serverInstaller != null)
                        JbButton("Set up Jellyfin on this PC", onGetJellyfin, icon = JbIcons.download, primary = nothing && !manual, modifier = Modifier.fillMaxWidth())
                    else if (nothing) JbButton("Don't have Jellyfin yet?", onGetJellyfin, icon = JbIcons.download, modifier = Modifier.fillMaxWidth())
                }
            }
        }
        SleekError(problem, { problem = null }, Modifier.align(Alignment.BottomCenter))
    }
}


/** Away from home: Tailscale addresses have to be typed once, then they're kept. */
@Composable
private fun TailscaleNote() {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Jb.accent.copy(alpha = 0.1f)).padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Image(JbIcons.info, null, Modifier.size(18.dp).padding(top = 1.dp), colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Jb.accent))
        Text(
            "Away from home with Tailscale? Searching can't find a server through Tailscale, so type its Tailscale " +
                "address once (it starts with 100., shown in the Tailscale app). Sykino saves it and switches " +
                "between home and Tailscale by itself from then on. Pin it on this screen to keep it one tap away.",
            color = Jb.textDim, fontSize = 13.sp, lineHeight = 18.sp,
        )
    }
}

private fun unnamed(name: String) = name.isBlank() || Regex("^[0-9a-f]{12,64}$").matches(name)

/** Named by how it's reached ("Docker Home Server", "Home Server", "Tailscale Server"…), numbered when several share it. */
internal fun serverTitle(s: ServerInfo, all: List<ServerInfo>): String {
    fun label(x: ServerInfo) = when {
        x.where == "Docker" -> "Docker Home Server"
        x.where == "Home" -> "Home Server"
        else -> "${x.where} Server"
    }
    val mine = label(s)
    fun key(x: ServerInfo) = x.id.ifEmpty { x.address }
    val others = (all + s).filter { label(it) == mine }.sortedBy { app.sykino.client.data.ipOrder(it.address) }.map(::key).distinct()
    return if (others.size < 2) mine else "$mine ${others.indexOf(key(s)) + 1}"
}


/** The server's own name from Jellyfin, when it has a real one: shown beside the title. */
internal fun jellyfinName(s: ServerInfo): String? = s.name.takeIf { !unnamed(it) }

/** The server search, started early (behind the splash) so the list is ready when the screen shows. */
class ServerFinder(private val api: Jellyfin) {
    var servers by mutableStateOf<List<ServerInfo>>(emptyList())
        private set
    var searching by mutableStateOf(false)
        private set

    suspend fun search(multicastLock: () -> AutoCloseable?) {
        if (searching) return
        searching = true
        try { servers = api.findServers(multicastLock) } finally { searching = false }
    }
}

/** Servers used on this device: switch to one, forget one, or look for another. */
@Composable
fun ManageServersScreen(api: Jellyfin, onSwitched: () -> Unit, onFindMore: () -> Unit, onBack: () -> Unit, onHelp: () -> Unit = {}) {
    BackHandler(onBack = onBack)
    val session = api.session
    var list by remember { mutableStateOf(session.recentServers) }
    var forgetting by remember { mutableStateOf<ServerInfo?>(null) }
    var pins by remember { mutableStateOf(session.pinned) }
    var problem by remember { mutableStateOf<String?>(null) }
    // live online state of each saved server, like the pins
    val up = remember { androidx.compose.runtime.mutableStateMapOf<String, Boolean>() }
    val pageTop = LocalPageTop.current
    // addresses that no longer lead to a server go from its list
    var tidied by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.coroutineScope { list.filter { it.id.isNotEmpty() }.forEach { s -> launch { runCatching { api.tidyAddresses(s.id) } } } }
        list = session.recentServers; tidied++
    }
    LaunchedEffect(list) {
        while (true) {
            app.sykino.client.AppVisibility.awaitShown(pageTop)
            kotlinx.coroutines.coroutineScope { list.forEach { s -> launch { up[s.address] = api.status(s.address) != null } } }
            delay(8000)
        }
    }
    Box(Modifier.fillMaxSize().jbPage().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 520.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Entrance(0) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    JbButton(null, onBack, icon = JbIcons.back, round = true, description = "Back")
                    Spacer(Modifier.size(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Servers", fontSize = 26.sp, fontWeight = FontWeight.Bold)
                        Text("Where your films and shows come from", fontSize = 13.sp, color = Jb.textDim)
                    }
                    JbButton("Help", onHelp, icon = JbIcons.info, description = "Connection help and firewall commands")
                }
            }
            Entrance(1) {
                PinnedServers(api, pins, onPinsChanged = { pins = session.pinned },
                    onConnected = { new -> if (new) onSwitched() else list = session.recentServers }, onError = { problem = it })
            }
            Entrance(2) { SectionLabel("Saved on this device", Modifier.padding(top = 8.dp), trailing = list.size.toString()) }
            if (list.isEmpty()) Text("No servers saved on this device.", color = Jb.textDim, fontSize = 14.sp)
            list.forEachIndexed { i, s ->
                val current = s.address == session.serverUrl
                val kind = serverKind(s.address, s.id)
                val source = remember { MutableInteractionSource() }
                val pressed by source.collectIsPressedAsState()
                val focused by source.collectIsFocusedAsState()
                val hovered by source.collectIsHoveredAsState()
                val lit = focused || hovered
                val scale by animateFloatAsState(if (pressed) 0.985f else if (lit) 1.01f else 1f, motion(tween(160)), label = "saved-scale")
                val shape = RoundedCornerShape(20.dp)
                androidx.compose.runtime.key(s.address) { Entrance(i + 3) {
                    Column(
                        Modifier.fillMaxWidth().graphicsLayer { scaleX = scale; scaleY = scale }.clip(shape).background(Jb.cardFill)
                            .border(if (lit) 2.dp else if (current) 1.5.dp else 1.dp,
                                if (lit) SolidColor(Jb.focus) else if (current) Jb.logoGradient else Jb.cardBorder, shape),
                    ) {
                        Row(
                            Modifier.fillMaxWidth()
                                // the connected one opens its profiles; another one switches to it first
                                .clickable(interactionSource = source, indication = LocalIndication.current) {
                                    if (!current) session.setServer(s.address, s.name, s.id); onSwitched()
                                }
                                .padding(start = 14.dp, end = 12.dp, top = 14.dp, bottom = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(52.dp)) {
                                Box(Modifier.fillMaxSize().clip(RoundedCornerShape(16.dp)).background(kind.color.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                                    Image(kind.icon, null, Modifier.size(28.dp), colorFilter = ColorFilter.tint(kind.color))
                                }
                                Box(Modifier.align(Alignment.BottomEnd).size(16.dp).clip(CircleShape).background(Jb.bg).padding(3.dp)) {
                                    StatusDot(if (current) up[s.address] ?: true else up[s.address], 10.dp)
                                }
                            }
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(serverName(s, list), fontSize = 19.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 3.dp)) {
                                    // servers with an id list their addresses below
                                    if (s.id.isEmpty()) Text(shortAddress(s.address), color = Jb.textDim, fontSize = 14.sp, maxLines = 1,
                                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                    KindPill(kind, Modifier.padding(start = if (s.id.isEmpty()) 8.dp else 0.dp))
                                }
                                Text(
                                    when { current -> "Connected · tap for profiles"; up[s.address] == true -> "Online · tap to switch"; up[s.address] == false -> "Offline"; else -> "Checking…" },
                                    color = if (current) Jb.accent else if (up[s.address] == true) Color(0xFF3DDC84) else Jb.textFaint, fontSize = 12.sp,
                                    modifier = Modifier.padding(top = 4.dp),
                                )
                            }
                            Row(
                                Modifier.clip(RoundedCornerShape(50)).border(1.dp, Jb.line, RoundedCornerShape(50)).clickable { forgetting = s }
                                    .padding(horizontal = 12.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Image(JbIcons.trash, null, Modifier.size(14.dp), colorFilter = ColorFilter.tint(Jb.textDim))
                                Text("Forget", fontSize = 13.sp, color = Jb.textDim, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 6.dp))
                            }
                        }
                        if (s.id.isNotEmpty()) Addresses(api, s, current, pins.map { it.address }.toSet(), canPin = pins.size < 4, tidied = tidied,
                            onPin = { a -> session.pin(ServerInfo(s.id, s.name, a)); pins = session.pinned }) { list = session.recentServers }
                    }
                } }
            }
            Entrance(list.size + 3) { JbButton("Find another server", onFindMore, primary = true, icon = JbIcons.search, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) }
        }
        Leaving(forgetting) { s ->
            ConfirmDialog(
                "Forget “${serverName(s, list)}”?", "Forget",
                detail = "It's removed from this device. You can find it again any time.",
                onConfirm = {
                    val wasCurrent = s.address == session.serverUrl
                    session.forgetServer(s.address)
                    list = session.recentServers
                    forgetting = null
                    // the others saved here stay in view; the search only when there's none
                    if (wasCurrent && list.isEmpty()) onFindMore()
                },
                onDismiss = { forgetting = null },
            )
        }
        SleekError(problem, { problem = null }, Modifier.align(Alignment.BottomCenter))
    }
}

/** Copies the address to give to something else at home: the home network's when there is one, else Tailscale's or the internet's. */
@Composable
private fun CopyAddress(addrs: List<String>) {
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { kotlinx.coroutines.delay(1600); copied = false } }
    val best = addrs.minByOrNull { a ->
        when { app.sykino.client.data.isTailscale(a) -> 2; "127.0.0.1" in a || "localhost" in a -> 1; app.sykino.client.data.isHomeNetwork(a) -> 0; else -> 3 }
    } ?: return
    Text(if (copied) "Copied" else "Copy address", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Jb.accent, maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(50)).clickable {
            clipboard.setText(androidx.compose.ui.text.AnnotatedString(best.removePrefix("http://").trimEnd('/'))); copied = true
        }.padding(horizontal = 10.dp, vertical = 6.dp))
}

/** A server's addresses (home, Tailscale…); the app switches between them itself. */
@Composable
private fun Addresses(api: Jellyfin, server: ServerInfo, current: Boolean, pinned: Set<String>, canPin: Boolean, tidied: Int,
                      onPin: (String) -> Unit, onChanged: () -> Unit) {
    val session = api.session
    val scope = rememberCoroutineScope()
    // folded until asked for: most people never need them
    var open by remember(server.id) { mutableStateOf(false) }
    var addrs by remember(server.id, open, tidied) { mutableStateOf(session.addresses(server.id).ifEmpty { listOf(server.address) }) }
    var adding by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.clip(RoundedCornerShape(50)).clickable { open = !open }.padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(if (addrs.size == 1) "1 address" else "${addrs.size} addresses", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Jb.textDim)
                Image(JbIcons.chevron, if (open) "Hide" else "Show", Modifier.padding(start = 6.dp).size(14.dp).graphicsLayer { rotationZ = if (open) 270f else 90f },
                    colorFilter = ColorFilter.tint(Jb.textDim))
            }
            // to paste where something asks for the server's address (the 3D office, another device); a TV has nowhere to paste
            if (!LocalIsTv.current) {
                Spacer(Modifier.weight(1f))
                CopyAddress(addrs)
            }
        }
        if (open) addrs.forEach { a ->
            val inUse = current && a == session.serverUrl
            // say which way each address goes and which one is used right now; home wins when both work
            val route = when (app.sykino.client.data.Discovery.whereIs(a)) {
                "Tailscale" -> "Tailscale"; "Internet" -> "Internet"; else -> "Home network"
            }
            val rowShape = RoundedCornerShape(14.dp)
            Row(
                Modifier.fillMaxWidth().clip(rowShape).background(if (inUse) Jb.accent.copy(alpha = 0.08f) else Color(0x0AFFFFFF))
                    .padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(if (inUse) Jb.accent else Jb.textFaint.copy(alpha = 0.5f)))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(shortAddress(a), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (inUse) Jb.text else Jb.textDim, maxLines = 1)
                    Text(if (inUse) "$route · in use" else if (route == "Tailscale") "Tailscale · used when you're away" else route,
                        fontSize = 12.sp, color = if (inUse) Jb.accent else Jb.textFaint, maxLines = 1)
                }
                val isPinned = a in pinned
                if (isPinned) PinButton(true, null) else if (canPin) PinButton(false, { onPin(a) })
                if (addrs.size > 1) Image(JbIcons.close, "Remove address", Modifier.padding(start = 4.dp).size(34.dp).clip(CircleShape)
                    .clickable {
                        session.removeAddress(server.id, a)
                        addrs = session.addresses(server.id)
                        onChanged()
                    }.padding(10.dp), colorFilter = ColorFilter.tint(Jb.textFaint))
            }
        }
        if (open && !adding) Row(
            Modifier.clip(RoundedCornerShape(50)).clickable { adding = true }.padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(JbIcons.plus, null, Modifier.size(16.dp), colorFilter = ColorFilter.tint(Jb.accent))
            Text("Add address (e.g. Tailscale for when you're away)", fontSize = 13.sp, color = Jb.accent, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 8.dp))
        }
        if (open && adding) {
            JbField(typed, { typed = it; error = null }, placeholder = "e.g. 100.101.102.103", keyboardType = KeyboardType.Uri,
                onDone = {}, modifier = Modifier.fillMaxWidth())
            Text("Only needed once: it's saved, and the app uses it by itself whenever you're away from home.",
                color = Jb.textFaint, fontSize = 12.sp, lineHeight = 16.sp)
            error?.let { Text(it, color = Jb.danger, fontSize = 13.sp) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                JbButton("Cancel", { adding = false; typed = ""; error = null })
                JbButton("Add", {
                    busy = true
                    // saved as typed, not tested: away from Tailscale (on Wi-Fi at home, say) it wouldn't answer anyway
                    val url = api.normalize(typed)
                    if (url.isNotEmpty()) {
                        session.addAddress(server.id, url)
                        addrs = session.addresses(server.id); typed = ""; adding = false
                    }
                    busy = false
                }, primary = true, busy = busy, enabled = typed.isNotBlank())
            }
        }
    }
}
