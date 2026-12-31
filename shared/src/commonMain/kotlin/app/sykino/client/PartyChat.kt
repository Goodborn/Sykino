// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.sys.nanoTime
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import app.sykino.client.ui.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import app.sykino.client.data.Settings
import app.sykino.client.data.SyncPlay
import app.sykino.client.ui.Hit
import app.sykino.client.ui.Jb
import app.sykino.client.ui.JbField
import app.sykino.client.ui.JbIcons
import app.sykino.client.ui.LocalIsTv
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// solid, as the party's own cards are
private val chatGlass = Color(0xFF141A29)
private val chatLine = Color.White.copy(alpha = 0.09f)

/** How long a line stays over the film before it fades away. */
private const val LINGER_MS = 9000L

/** Quick ones, a press away on a remote. */
private val QUICK = listOf("😂", "😱", "❤️", "👏", "Pause?", "brb", "Again!")

/**
 * The chat's button among the player's top buttons, next to the party's: a speech bubble with how many lines
 * came since it was last open. Clicking it (or OK on a remote) opens the chat under it.
 */
@Composable
fun ChatButton(sp: SyncPlay, settings: Settings, onPoke: () -> Unit) {
    if (sp.room == null || !settings.partyChat) return
    val tv = LocalIsTv.current
    val k = if (tv) 1.3f else 1f
    // the controls stay up while the chat is open
    LaunchedEffect(sp.chatOpen) { while (sp.chatOpen) { onPoke(); delay(1500) } }
    DisposableEffect(Unit) { onDispose { sp.chatOpen = false } }
    val gap = with(LocalDensity.current) { 10.dp.roundToPx() }
    Box {
        PlayerButton(JbIcons.message, "Party chat", { sp.chatOpen = !sp.chatOpen; sp.unread = 0; onPoke() }, on = sp.chatOpen)
        if (sp.unread > 0) Box(
            Modifier.align(Alignment.TopEnd).offset((-2).dp * k, 2.dp * k).size(16.dp * k).clip(CircleShape).background(Color(0xFF0B0B0E))
                .padding(1.5.dp * k).clip(CircleShape).background(Jb.accent),
            contentAlignment = Alignment.Center,
        ) {
            Text(if (sp.unread > 9) "9+" else "${sp.unread}", fontSize = (8.5f * k).sp, lineHeight = (8.5f * k).sp,
                fontWeight = FontWeight.Bold, color = Jb.onAccent)
        }
        if (sp.chatOpen) Popup(popupPositionProvider = remember(gap) { BelowRight(gap) }, onDismissRequest = { sp.chatOpen = false },
            properties = PopupProperties(focusable = true)) {
            Appear { ChatPanel(sp, settings) }
        }
    }
}

/** The whole chat: what's been said, quick ones, a line to type in, and (behind the gear) how chat shows over the film. */
@Composable
private fun ChatPanel(sp: SyncPlay, settings: Settings) {
    val k = if (LocalIsTv.current) 1.2f else 1f
    var looks by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    val list = rememberLazyListState()
    LaunchedEffect(sp.chat.size) { sp.unread = 0; if (sp.chat.isNotEmpty()) list.animateScrollToItem(sp.chat.lastIndex) }
    fun send() { sp.say(draft); draft = "" }
    val tv = LocalIsTv.current
    // the line whose Report and Block show, and what came of the last press
    var picked by remember { mutableStateOf<Long?>(null) }
    var told by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(told) { if (told != null) { delay(5000); told = null } }
    val scope = rememberCoroutineScope()
    fun report(who: String, text: String?) {
        picked = null
        scope.launch { told = if (sp.report(who, text)) "Reported. The server's owner will see it." else "Couldn't report it. Try again in a moment." }
    }
    fun block(who: String, on: Boolean) { picked = null; sp.block(who, on); told = if (on) "You won't see what $who writes any more." else null }
    Column(
        Modifier.width(340.dp * k).shadow(18.dp, RoundedCornerShape(16.dp)).clip(RoundedCornerShape(16.dp))
            .background(chatGlass).border(1.dp, chatLine, RoundedCornerShape(16.dp)).padding(vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.padding(start = 14.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("PARTY CHAT", fontSize = 10.sp * k, letterSpacing = 1.2.sp, fontWeight = FontWeight.SemiBold, color = Jb.textFaint)
            Spacer(Modifier.weight(1f))
            Hit({ looks = !looks }, CircleShape, Modifier.background(if (looks) Jb.accent.copy(alpha = 0.18f) else Color.Transparent)) { lit ->
                androidx.compose.foundation.Image(JbIcons.gear, "How chat shows", Modifier.padding(6.dp).size(16.dp * k),
                    colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(if (looks || lit) Jb.accent else Jb.textDim))
            }
        }
        AnimatedVisibility(looks, enter = expandVertically(spring(0.9f, 400f)) + fadeIn(), exit = shrinkVertically(tween(200)) + fadeOut()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ChatLooks(settings, k)
                ChatPeople(sp, k, ::report, ::block)
            }
        }
        if (sp.chat.isEmpty()) Text("Nothing said yet. Say hi!", fontSize = 13.sp * k, color = Jb.textFaint,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
        else LazyColumn(Modifier.fillMaxWidth().heightIn(max = 260.dp * k), state = list) {
            items(sp.chat, key = { it.at }) { line ->
                // a tap on someone's line: Report and Block under it (a remote has them behind the gear, so it needn't
                // step through every line)
                val theirs = !line.mine && !sp.isMe(line.who)
                Column(if (theirs && !tv) Modifier.clickable(remember { MutableInteractionSource() }, null) {
                    picked = if (picked == line.at) null else line.at
                } else Modifier) {
                    ChatRow(line, k, more = theirs && !tv)
                    if (theirs && picked == line.at) Row(Modifier.padding(start = 44.dp * k, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ChatPill("Report", k) { report(line.who, line.text) }
                        ChatPill("Block", k) { block(line.who, true) }
                    }
                }
            }
        }
        told?.let { Text(it, fontSize = 12.sp * k, lineHeight = 16.sp * k, color = Jb.accent, modifier = Modifier.padding(horizontal = 14.dp)) }
        if (sp.canChat == false) Text(
            "You can read along. Writing needs the server's owner to open Sykino once, which switches chat on for everyone.",
            fontSize = 12.sp * k, lineHeight = 16.sp * k, color = Jb.textDim, modifier = Modifier.padding(horizontal = 14.dp),
        ) else if (!sp.agreed) Column(Modifier.padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // once, before the first line
            Text("Be kind: nothing hateful, sexual or threatening. Anyone here can block you or report you to the server's owner.",
                fontSize = 12.sp * k, lineHeight = 16.sp * k, color = Jb.textDim)
            Hit({ sp.agree() }, CircleShape, Modifier.background(Jb.accent)) { _ ->
                Text("I agree", fontSize = 13.sp * k, fontWeight = FontWeight.SemiBold, color = Jb.onAccent, maxLines = 1,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            }
        } else {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (q in QUICK) Hit({ sp.say(q) }, CircleShape, Modifier.background(Color.White.copy(alpha = 0.07f))) { lit ->
                    Text(q, fontSize = 13.sp * k, color = if (lit) Jb.text else Jb.textDim, maxLines = 1,
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp))
                }
            }
            Row(Modifier.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                JbField(draft, { draft = it.take(SyncPlay.CHAT_MAX) }, "Say something…", Modifier.weight(1f), imeAction = ImeAction.Send, onDone = ::send)
                Spacer(Modifier.width(6.dp))
                Hit(::send, CircleShape, Modifier.size(44.dp * k).background(if (draft.isBlank()) Color.White.copy(alpha = 0.07f) else Jb.accent)) { _ ->
                    androidx.compose.foundation.Image(JbIcons.chevron, "Send", Modifier.align(Alignment.Center).size(18.dp * k),
                        colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(if (draft.isBlank()) Jb.textDim else Jb.onAccent))
                }
            }
        }
    }
}

/** One line in the panel: their face, their name, what they said (yours on the right, in champagne). */
@Composable
private fun ChatRow(line: SyncPlay.ChatLine, k: Float, more: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = if (line.mine) Arrangement.End else Arrangement.Start, verticalAlignment = Alignment.Top) {
        if (!line.mine) { Initial(line.who, 24.dp * k); Spacer(Modifier.width(8.dp)) }
        Column(Modifier.widthIn(max = 250.dp * k), horizontalAlignment = if (line.mine) Alignment.End else Alignment.Start) {
            if (!line.mine) Row(verticalAlignment = Alignment.CenterVertically) {
                Text(line.who, fontSize = 11.sp * k, fontWeight = FontWeight.SemiBold, color = Jb.textFaint, maxLines = 1)
                // there's more to a tap on it: Report and Block
                if (more) Text("•••", fontSize = 8.sp * k, color = Jb.textFaint, maxLines = 1, modifier = Modifier.padding(start = 6.dp))
            }
            Text(line.text, fontSize = 14.sp * k, lineHeight = 19.sp * k, color = if (line.mine) Jb.onAccent else Jb.text,
                modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(if (line.mine) Jb.accent else Color.White.copy(alpha = 0.08f))
                    .padding(horizontal = 10.dp, vertical = 6.dp))
        }
    }
}

@Composable
private fun ChatPill(label: String, k: Float, onClick: () -> Unit) =
    Hit(onClick, CircleShape, Modifier.background(Color.White.copy(alpha = 0.07f))) { lit ->
        Text(label, fontSize = 12.sp * k, fontWeight = FontWeight.SemiBold, maxLines = 1, color = if (lit) Jb.text else Jb.textDim,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
    }

/** Everyone else in the party, each with Report (once they've written something) and Block or Unblock. */
@Composable
private fun ChatPeople(sp: SyncPlay, k: Float, report: (String, String?) -> Unit, block: (String, Boolean) -> Unit) {
    val people = sp.others
    if (people.isEmpty()) return
    Column(Modifier.fillMaxWidth().heightIn(max = 120.dp * k).verticalScroll(rememberScrollState()).padding(horizontal = 14.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)) {
        for (who in people) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(who, fontSize = 13.sp * k, color = Jb.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (!sp.wrote[who].isNullOrEmpty()) ChatPill("Report", k) { report(who, null) }
            if (who in sp.blocked) ChatPill("Unblock", k) { block(who, false) } else ChatPill("Block", k) { block(who, true) }
        }
    }
    Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(1.dp).background(chatLine))
}

/** How chat shows over the film: how clearly, which corner, how big (the same as in Settings → Watch party). */
@Composable
private fun ChatLooks(settings: Settings, k: Float) = Column(Modifier.padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    @Composable fun <T> Choice(name: String, all: List<T>, now: T, label: (T) -> String, pick: (T) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(name, fontSize = 11.sp * k, color = Jb.textFaint)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            for (v in all) Hit({ pick(v) }, CircleShape, Modifier.background(if (v == now) Color(0xFFF6E4BD) else Color.White.copy(alpha = 0.07f))) { lit ->
                Text(label(v), fontSize = 12.sp * k, fontWeight = FontWeight.SemiBold, maxLines = 1,
                    color = if (v == now) Jb.onAccent else if (lit) Jb.text else Jb.textDim, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
            }
        }
    }
    Choice("Over the film", Settings.ChatShow.entries, settings.chatShow, { it.label }) { settings.chatShow = it }
    Choice("Corner", Settings.ChatCorner.entries, settings.chatCorner, { it.label }) { settings.chatCorner = it }
    Choice("Size", Settings.ChatSize.entries, settings.chatSize, { it.label }) { settings.chatSize = it }
    Box(Modifier.fillMaxWidth().padding(top = 2.dp).height(1.dp).background(chatLine))
}

/**
 * Party chat over the film: others' newest lines in the corner the person picked, as see-through as they picked,
 * each fading away after a few seconds. It never takes the remote or the mouse; while the panel is open it steps aside.
 * [controls]: the player's buttons show, so it keeps clear of them.
 */
@Composable
fun ChatOverlay(sp: SyncPlay, settings: Settings, controls: Boolean, modifier: Modifier = Modifier) {
    if (sp.room == null || !settings.partyChat || settings.chatShow == Settings.ChatShow.Off || sp.chatOpen) return
    val corner = settings.chatCorner
    val size = settings.chatSize
    val k = if (LocalIsTv.current) 1.25f else 1f
    val top by animateDpAsState(if (controls) 84.dp else 20.dp, tween(300), label = "top")
    val bottom by animateDpAsState(if (controls) 150.dp else 40.dp, tween(300), label = "bottom")
    val now = nanoTime()
    val shown = sp.chat.takeLast(5).filter { !it.mine && (now - it.at) / 1_000_000 < LINGER_MS }
    Box(modifier.fillMaxSize().padding(start = 24.dp, end = 24.dp, top = top, bottom = bottom)) {
        Column(
            Modifier.align(when {
                corner.top && corner.left -> Alignment.TopStart; corner.top -> Alignment.TopEnd
                corner.left -> Alignment.BottomStart; else -> Alignment.BottomEnd
            }).widthIn(max = size.width.dp * k).graphicsLayer { alpha = settings.chatShow.alpha },
            verticalArrangement = Arrangement.spacedBy(5.dp),
            horizontalAlignment = if (corner.left) Alignment.Start else Alignment.End,
        ) {
            for (line in shown) key(line.at) {
                val state = remember { MutableTransitionState(false) }
                LaunchedEffect(Unit) {
                    state.targetState = true
                    delay((LINGER_MS - (nanoTime() - line.at) / 1_000_000).coerceAtLeast(1500))
                    state.targetState = false
                }
                AnimatedVisibility(state, enter = fadeIn(tween(260)) + expandVertically(spring(0.9f, 380f), clip = false),
                    exit = fadeOut(tween(700)) + shrinkVertically(tween(400, 500), clip = false)) {
                    Text(
                        buildAnnotatedString {
                            withStyle(SpanStyle(color = Jb.accent, fontWeight = FontWeight.Bold)) { append(line.who) }
                            append("  ")
                            append(line.text)
                        },
                        fontSize = size.text.sp * k, lineHeight = size.text.sp * k * 1.3f, color = Color.White,
                        modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(Color.Black.copy(alpha = 0.5f))
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }
        }
    }
}
