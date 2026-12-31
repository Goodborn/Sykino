// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.ui.draw.drawBehind

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import app.sykino.client.ui.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.ServerInfo
import app.sykino.client.data.isHomeNetwork
import app.sykino.client.data.isTailscale
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val online = Color(0xFF3DDC84)

private fun kindOf(address: String) = app.sykino.client.data.Discovery.whereIs(address)

/** What to check when a server doesn't answer, in plain words. */
private fun hintFor(address: String) = when (kindOf(address)) {
    "Home" -> "Are you on your home Wi-Fi?"
    "Tailscale" -> "Is Tailscale switched on on this device?"
    "Docker" -> "Is the Docker container running?"
    "Virtual machine" -> "Is the virtual machine running?"
    else -> "Check your internet connection."
}

/** Up to four pinned servers or addresses with a live status; tapping one connects to it. */
@Composable
fun PinnedServers(
    api: Jellyfin,
    pins: List<ServerInfo>,
    onPinsChanged: () -> Unit,
    onConnected: (newServer: Boolean) -> Unit,
    onError: (String) -> Unit,
    /** for the first pin: where a remote starts */
    first: Modifier = Modifier,
) {
    val session = api.session
    val scope = rememberCoroutineScope()
    val status = remember { mutableStateMapOf<String, Boolean>() }   // address -> answering; missing = checking
    var connecting by remember { mutableStateOf<String?>(null) }
    var adding by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }
    var addError by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    // keep the online lines fresh while the screen is open
    val pageTop = LocalPageTop.current
    LaunchedEffect(pins) {
        while (true) {
            app.sykino.client.AppVisibility.awaitShown(pageTop)
            coroutineScope { pins.forEach { p -> launch { status[p.address] = api.status(p.address) != null } } }
            delay(8000)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionLabel("Pinned", trailing = "${pins.size} of 4")
        pins.forEachIndexed { i, p ->
            androidx.compose.runtime.key(p.address) { Entrance(i) { PinCard(
                p, pins, status[p.address], current = p.address == session.serverUrl, busy = connecting == p.address,
                onClick = {
                    if (p.address == session.serverUrl) { onConnected(true); return@PinCard }
                    connecting = p.address
                    scope.launch {
                        val r = api.connectTo(p)
                        connecting = null
                        when (r) {
                            Jellyfin.Connect.Unreachable -> {
                                status[p.address] = false
                                onError("Can't reach ${serverName(p, pins)}\n${hintFor(p.address)}")
                            }
                            Jellyfin.Connect.SameServer -> onConnected(false)
                            Jellyfin.Connect.NewServer -> onConnected(true)
                        }
                    }
                },
                onUnpin = { session.unpin(p.address); onPinsChanged() },
                modifier = if (i == 0) first else Modifier,
            ) } }
        }
        if (pins.size < 4) {
            if (!adding) Row(
                Modifier.clip(RoundedCornerShape(50)).border(1.dp, Jb.accent.copy(alpha = 0.4f), RoundedCornerShape(50))
                    .clickable { adding = true }.padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Image(JbIcons.pin, null, Modifier.size(16.dp), colorFilter = ColorFilter.tint(Jb.accent))
                Text("Pin a server", fontSize = 14.sp, color = Jb.accent, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 8.dp))
            }
            else {
                JbField(typed, { typed = it; addError = null }, placeholder = "Address, e.g. 192.168.1.20 or 100.101.102.103",
                    keyboardType = KeyboardType.Uri, onDone = {}, modifier = Modifier.fillMaxWidth())
                addError?.let { Text(it, color = Jb.danger, fontSize = 13.sp) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    JbButton("Cancel", { adding = false; typed = ""; addError = null })
                    JbButton("Pin", {
                        busy = true
                        scope.launch {
                            val info = api.probeTyped(typed)
                            busy = false
                            if (info == null) addError = "No Jellyfin answered there. ${hintFor(api.normalize(typed))}"
                            else if (!session.pin(ServerInfo(info.id, info.name, info.address))) addError = "Already pinned."
                            else {
                                // also one more address of that server: an admin's Tailscale one is shared with every device
                                if (info.id.isNotEmpty()) session.addAddress(info.id, info.address)
                                if (info.id == session.serverId) runCatching { api.learnTailscale() }
                                typed = ""; adding = false; onPinsChanged()
                            }
                        }
                    }, primary = true, busy = busy, enabled = typed.isNotBlank())
                }
            }
        }
    }
}

/** One server: its name big, its address under it with how it's run beside it, and a live online line. Pins and found servers. */
@Composable
internal fun PinCard(p: ServerInfo, all: List<ServerInfo>, up: Boolean?, current: Boolean, busy: Boolean, onClick: () -> Unit,
                     onUnpin: (() -> Unit)? = null, onPin: (() -> Unit)? = null, modifier: Modifier = Modifier) {
    val kind = serverKind(p.address, p.id)
    val lineColor = when (up) { true -> online; false -> Jb.danger; null -> Jb.textFaint }
    // read only while drawing (the card isn't built again on every frame of the pulse)
    val glow = endless(0.45f, 1f, infiniteRepeatable(tween(1200), RepeatMode.Reverse), still = 1f, label = "pulse")
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val focused by source.collectIsFocusedAsState()
    val hovered by source.collectIsHoveredAsState()
    val lit = focused || hovered
    val scale by animateFloatAsState(if (pressed) 0.975f else if (lit) 1.015f else 1f, motion(tween(160)), label = "card-scale")
    val nudge by animateFloatAsState(if (lit) 4f else 0f, motion(tween(200)), label = "card-nudge")
    val shape = RoundedCornerShape(20.dp)
    Row(
        modifier.fillMaxWidth().graphicsLayer { scaleX = scale; scaleY = scale }.clip(shape).background(Jb.cardFill)
            .border(
                if (lit) 2.dp else if (current) 1.5.dp else 1.dp, if (lit) SolidColor(Jb.focus) else if (current) Jb.logoGradient else Jb.cardBorder, shape,
            )
            .clickable(interactionSource = source, indication = LocalIndication.current, enabled = !busy, onClick = onClick)
            .padding(start = 14.dp, end = 6.dp, top = 14.dp, bottom = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // the kind's icon, with the online light on its corner: green = answering
        Box(Modifier.size(52.dp)) {
            Box(Modifier.fillMaxSize().clip(RoundedCornerShape(16.dp)).background(kind.color.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                Image(kind.icon, null, Modifier.size(28.dp), colorFilter = ColorFilter.tint(kind.color))
            }
            Box(Modifier.align(Alignment.BottomEnd).size(16.dp).clip(CircleShape).background(Jb.bg).padding(3.dp)
                .graphicsLayer { alpha = if (up == true) glow.value else 1f }.clip(CircleShape).background(lineColor))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(serverName(p, all), fontSize = 19.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 3.dp)) {
                Text(shortAddress(p.address), fontSize = 14.sp, color = Jb.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                KindPill(kind, Modifier.padding(start = 8.dp))
            }
            Text(
                when {
                    busy -> "Connecting…"
                    current -> if (noTouch()) "Connected · pick for profiles" else "Connected · tap for profiles"
                    up == true -> if (noTouch()) "Online · pick to connect" else "Online · tap to connect"
                    up == false -> "Offline"; else -> "Checking…"
                },
                fontSize = 12.sp, color = if (current) Jb.accent else if (up == true) online else Jb.textFaint, modifier = Modifier.padding(top = 4.dp),
            )
        }
        when {
            busy -> Spinner(20.dp, Modifier.padding(end = 14.dp))
            onUnpin != null -> PinButton(true, onUnpin, Modifier.padding(end = 8.dp))
            onPin != null -> PinButton(false, onPin, Modifier.padding(end = 8.dp))
            else -> Image(JbIcons.chevron, null, Modifier.padding(end = 10.dp).size(20.dp).graphicsLayer { translationX = nudge.dp.toPx() },
                colorFilter = ColorFilter.tint(Jb.textFaint))
        }
    }
}

/** An address without its http:// in front, as people type it. */
internal fun shortAddress(url: String) = url.removePrefix("http://").removePrefix("https://")

/** A message that slides up from the bottom and goes away after a few seconds. */
@Composable
fun SleekError(message: String?, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    var shown by remember { mutableStateOf("") }
    if (message != null) shown = message
    LaunchedEffect(message) { if (message != null) { delay(5000); onDismiss() } }
    AnimatedVisibility(message != null, modifier = modifier,
        enter = slideInVertically(tween(320)) { it } + fadeIn(tween(320)),
        exit = slideOutVertically(tween(260)) { it } + fadeOut(tween(260))) {
        val (title, detail) = shown.split('\n', limit = 2).let { it[0] to it.getOrNull(1) }
        Row(
            Modifier.padding(16.dp).widthIn(max = 460.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp))
                .background(Brush.verticalGradient(listOf(Color(0xF2201A2C), Color(0xF2150F1E))))
                .border(1.dp, Brush.linearGradient(listOf(Jb.danger.copy(alpha = 0.7f), Jb.gold.copy(alpha = 0.25f))), RoundedCornerShape(18.dp))
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(36.dp).clip(CircleShape).background(Jb.danger.copy(alpha = 0.15f)), contentAlignment = Alignment.Center) {
                Text("!", color = Jb.danger, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                detail?.let { Text(it, fontSize = 13.sp, color = Jb.textDim) }
            }
            Text("×", fontSize = 20.sp, color = Jb.textFaint,
                modifier = Modifier.clip(CircleShape).clickable(onClick = onDismiss).padding(horizontal = 10.dp))
        }
    }
}

/** Green and gently pulsing when online, red when not, grey while checking. */
@Composable
internal fun StatusDot(up: Boolean?, size: androidx.compose.ui.unit.Dp = 9.dp) {
    val glow by endless(0.45f, 1f, infiniteRepeatable(tween(1200), RepeatMode.Reverse), still = 1f, label = "dot")
    val color = when (up) { true -> online; false -> Jb.danger; null -> Jb.textFaint }
    Box(Modifier.size(size).graphicsLayer { alpha = if (up == true) glow else 1f }.clip(CircleShape).background(color))
}
