// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.sys.nowMs
import app.sykino.sys.sysEnv
import app.sykino.sys.sysProp
import kotlin.concurrent.Volatile
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import app.sykino.client.ui.LocalIsTv
import app.sykino.client.ui.focusRing
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.zIndex
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import app.sykino.client.ui.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.data.SyncPlay
import app.sykino.client.ui.Jb
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** The app's SyncPlay client; null until signed in. */
val LocalSyncPlay = compositionLocalOf<SyncPlay?> { null }

/**
 * Keeps one player in step with its SyncPlay room: carries out the server's commands at the
 * time it gives, tells the room when this device is ready or buffering, and corrects drift.
 */
class RoomSync(private val sp: SyncPlay, private val player: Control) {
    interface Control {
        val positionMs: Long
        val isPlaying: Boolean
        val isBuffering: Boolean
        fun play()
        fun pause()
        fun seekTo(ms: Long)
    }

    // while the room plays: we should be at anchorPos at anchorAt (local clock), and on from there
    @Volatile private var anchorPos = -1L
    @Volatile private var anchorAt = 0L
    @Volatile private var owesReady = true      // after loading or a seek, the room waits for us
    private var lastCorrection = 0L
    private val debug = sysEnv("JB_DEBUG") != null || sysProp("jb.debug") != null

    fun start(scope: CoroutineScope): Job = scope.launch {
        launch { sp.commands.collect { run(it) } }
        var wasBuffering = false
        while (isActive) {
            delay(250)
            val buffering = player.isBuffering
            val now = nowMs()
            when {
                owesReady && !buffering && now > lastCorrection + 400 -> { owesReady = false; sp.ready(player.positionMs, anchorPos >= 0) }
                buffering && !wasBuffering && !owesReady -> sp.buffering(player.positionMs, anchorPos >= 0)
                !buffering && wasBuffering && !owesReady -> sp.ready(player.positionMs, anchorPos >= 0)
            }
            wasBuffering = buffering
            if (debug && now / 1000 % 3 == 0L && now % 1000 < 250) sp.log("room sample: position ${player.positionMs} ms at server ${sp.serverNow()}, playing ${player.isPlaying}")
            // drift: more than 0.7 s off where the room is, jump back in step (at most every 3 s)
            if (anchorPos >= 0 && player.isPlaying && !buffering && now - lastCorrection > 3000) {
                val expected = anchorPos + (now - anchorAt)
                if (abs(player.positionMs - expected) > 700) { lastCorrection = now; player.seekTo(expected) }
            }
        }
    }

    private suspend fun run(c: SyncPlay.Command) {
        val wait = c.atLocalMs - nowMs()
        when (c.kind) {
            "Unpause" -> {
                anchorPos = c.positionMs; anchorAt = c.atLocalMs
                if (wait > 0) {
                    if (abs(player.positionMs - c.positionMs) > 300) player.seekTo(c.positionMs)
                    delay(wait)
                } else player.seekTo(c.positionMs - wait)   // arrived late: catch up
                lastCorrection = nowMs()
                player.play()
            }
            "Pause" -> {
                if (wait > 0) delay(wait)
                anchorPos = -1
                player.pause()
                if (abs(player.positionMs - c.positionMs) > 300) player.seekTo(c.positionMs)
            }
            "Seek" -> {
                anchorPos = -1
                player.pause(); player.seekTo(c.positionMs)
                lastCorrection = nowMs(); owesReady = true
            }
            "Stop" -> { anchorPos = -1; player.pause() }
        }
    }
}

/** Notices at the top right, under the player's buttons, that glide in from the side and fold away ("Mia joined"). */
@Composable
fun RoomNotices(sp: SyncPlay, modifier: Modifier = Modifier) {
    if (sp.room == null) return
    // several notices can show at once, newest at the bottom, each on its own clock
    val toasts = remember { mutableStateListOf<Toast>() }
    val notice = sp.notice
    LaunchedEffect(notice) {
        if (notice == null) return@LaunchedEffect
        sp.clearNotice()
        if (notice.kind == SyncPlay.Notice.Kind.Info && toasts.any { it.notice.text == notice.text && it.shown.targetState }) return@LaunchedEffect
        toasts += Toast(notice)
        while (toasts.count { it.shown.targetState } > 3) toasts.first { it.shown.targetState }.shown.targetState = false
    }
    Column(modifier.animateContentSize(spring(0.9f, 400f)), horizontalAlignment = Alignment.End) {
        for (t in toasts) key(t.notice.at) {
            LaunchedEffect(Unit) {
                t.shown.targetState = true
                delay(if (t.notice.kind == SyncPlay.Notice.Kind.Info) 3200 else 3800)
                t.shown.targetState = false
            }
            // gone for good once its fold-away has finished
            LaunchedEffect(t.shown.isIdle, t.shown.currentState) { if (t.shown.isIdle && !t.shown.currentState) toasts.remove(t) }
            AnimatedVisibility(t.shown,
                enter = expandVertically(spring(0.9f, 380f), Alignment.Top, clip = false) + fadeIn(tween(240, 60))
                    + slideInHorizontally(spring(0.78f, 300f)) { it / 2 }
                    + scaleIn(spring(0.65f, 360f), 0.9f, androidx.compose.ui.graphics.TransformOrigin(1f, 0.5f)),
                exit = fadeOut(tween(240)) + slideOutHorizontally(tween(320)) { it / 3 }
                    + shrinkVertically(tween(320, 140), Alignment.Top, clip = false),
            ) {
                // room around each card for its shadow, which the fading layer would otherwise cut square
                NoticePill(t.notice, Modifier.padding(start = 24.dp, end = 20.dp, top = 2.dp, bottom = 8.dp))
            }
        }
    }
}

private class Toast(val notice: SyncPlay.Notice) { val shown = MutableTransitionState(false) }

// solid, so the soft shadow underneath doesn't show through as a dark patch
private val glass = Color(0xFF141A29)
private val hairline = Color.White.copy(alpha = 0.09f)
private val green = Color(0xFF3DDC84)

/**
 * The watch party's button among the player's top buttons: a people icon with how many are watching. Resting the
 * mouse on it shows the room in short; clicking it (or OK on a remote) lists everyone watching.
 */
@Composable
fun PartyButton(sp: SyncPlay, onPoke: () -> Unit) {
    val room = sp.room ?: return
    val me = app.sykino.client.ui.LocalApi.current?.session?.userName
    val tv = LocalIsTv.current
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val focused = source.collectIsFocusedAsState().value && tv
    val pressed by source.collectIsPressedAsState()
    var open by remember { mutableStateOf(false) }
    // the controls stay up while the list is open
    LaunchedEffect(open) { while (open) { onPoke(); delay(1500) } }
    val lit = hovered || focused || open
    val k = if (tv) 1.3f else 1f
    val bg by androidx.compose.animation.animateColorAsState(if (lit) Jb.focus.copy(alpha = 0.18f) else Color.Transparent, tween(160), label = "bg")
    val scale by animateFloatAsState(if (pressed) 0.92f else if (lit) 1.06f else 1f, tween(180), label = "scale")
    Box(
        Modifier.size(44.dp * k).graphicsLayer { scaleX = scale; scaleY = scale }.clip(CircleShape).background(bg)
            .focusRing(focused, CircleShape, 2.dp * k)
            .hoverable(source).clickable(interactionSource = source, indication = null) { open = !open; onPoke() }
            .semantics { contentDescription = "Who's watching" },
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.foundation.Image(app.sykino.client.ui.JbIcons.people, null, Modifier.size(22.dp * k),
            colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Color.White))
        // how many are watching, in a little green dot that bounces when it changes
        val bump = remember { Animatable(1f) }
        LaunchedEffect(room.people.size) { bump.snapTo(1.35f); bump.animateTo(1f, spring(0.4f, 500f)) }
        Box(Modifier.align(Alignment.TopEnd).padding(top = 6.dp * k, end = 4.dp * k)
            .graphicsLayer { scaleX = bump.value; scaleY = bump.value }
            .size(16.dp * k).clip(CircleShape).background(Color(0xFF0B0B0E)).padding(1.5.dp * k).clip(CircleShape)
            .background(if (room.state == "Playing") green else Color(0xFF8A93A6)), contentAlignment = Alignment.Center) {
            Text("${room.people.size}", fontSize = (9 * k).sp, lineHeight = (9 * k).sp, fontWeight = FontWeight.Bold, color = Color(0xFF0B0B0E))
        }
        val gap = with(LocalDensity.current) { 10.dp.roundToPx() }
        // resting on it: the room in short
        if (hovered && !open) Popup(popupPositionProvider = remember(gap) { BelowRight(gap) }, properties = PopupProperties(focusable = false)) {
            Appear { RoomCard(room, me) }
        }
        // clicked: everyone watching; a click elsewhere (or Back) closes it
        if (open) Popup(popupPositionProvider = remember(gap) { BelowRight(gap) }, onDismissRequest = { open = false },
            properties = PopupProperties(focusable = true)) {
            Appear { WhoList(room, me) }
        }
    }
}

/** Fades and drops in a touch from its button, with a springy settle. */
@Composable
internal fun Appear(content: @Composable () -> Unit) {
    val t = remember { Animatable(0f) }
    LaunchedEffect(Unit) { t.animateTo(1f, spring(0.75f, 420f)) }
    Box(Modifier.padding(start = 24.dp, bottom = 24.dp, end = 4.dp).graphicsLayer {
        alpha = t.value.coerceIn(0f, 1f)
        translationY = (1 - t.value) * -10.dp.toPx()
        val sc = 0.94f + 0.06f * t.value; scaleX = sc; scaleY = sc
        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(1f, 0f)
    }) { content() }
}

/** Under the button, its right edge lined up with the button's; never off the window. */
internal class BelowRight(private val gap: Int) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        // the content carries a little room for its shadow on the right (4dp) and bottom
        val x = (anchorBounds.right - popupContentSize.width + gap / 2).coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0))
        return IntOffset(x, anchorBounds.bottom + gap / 2)
    }
}

/** "Mia's room", whether it plays, and the faces of who's in it. */
@Composable
private fun RoomCard(room: SyncPlay.Room, me: String?) {
    Column(
        Modifier.shadow(16.dp, RoundedCornerShape(14.dp)).clip(RoundedCornerShape(14.dp)).background(glass)
            .border(1.dp, hairline, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(room.host, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Jb.text, maxLines = 1)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Faces(room.people, me)
            Spacer(Modifier.width(10.dp))
            Box(Modifier.size(7.dp).clip(CircleShape).background(if (room.state == "Playing") green else Jb.textFaint))
            Spacer(Modifier.width(6.dp))
            val n = room.people.size
            Text("${if (room.state == "Playing") "Playing" else "Paused"} · $n watching", fontSize = 12.sp, color = Jb.textDim, maxLines = 1)
        }
        Text("Click to see who", fontSize = 11.sp, color = Jb.textFaint)
    }
}

/** Up to four overlapping faces; each pops in as people come. */
@Composable
private fun Faces(people: List<String>, me: String?) {
    val shown = people.sortedBy { it != me }.take(4)
    Row(horizontalArrangement = Arrangement.spacedBy((-7).dp)) {
        for ((i, name) in shown.withIndex()) key(name) {
            val appear = remember { Animatable(0f) }
            LaunchedEffect(Unit) { appear.animateTo(1f, spring(0.55f, 380f)) }
            Initial(name, 22.dp, Modifier.zIndex((shown.size - i).toFloat())
                .graphicsLayer { scaleX = appear.value; scaleY = appear.value; alpha = appear.value.coerceIn(0f, 1f) }
                .border(1.5.dp, glass, CircleShape))
        }
        if (people.size > shown.size) Box(Modifier.size(22.dp).clip(CircleShape).background(Color(0xFF2A3247)), contentAlignment = Alignment.Center) {
            Text("+${people.size - shown.size}", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Jb.text)
        }
    }
}

/** Everyone in the room, you first, the host marked. */
@Composable
private fun WhoList(room: SyncPlay.Room, me: String?) {
    Column(
        Modifier.widthIn(min = 230.dp, max = 320.dp).shadow(18.dp, RoundedCornerShape(16.dp)).clip(RoundedCornerShape(16.dp))
            .background(glass).border(1.dp, hairline, RoundedCornerShape(16.dp))
            .animateContentSize(spring(0.85f, 400f)).padding(vertical = 8.dp),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("WATCHING NOW", fontSize = 10.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.SemiBold, color = Jb.textFaint)
            Spacer(Modifier.weight(1f))
            Text(room.host, fontSize = 11.sp, color = Jb.textFaint, maxLines = 1)
        }
        for (name in room.people.sortedBy { it != me }) key(name) {
            val appear = remember { Animatable(0f) }
            LaunchedEffect(Unit) { appear.animateTo(1f, spring(0.8f, 380f)) }
            Row(Modifier.graphicsLayer { alpha = appear.value.coerceIn(0f, 1f); translationX = (1 - appear.value) * 12.dp.toPx() }
                .padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Initial(name, 28.dp)
                Spacer(Modifier.width(10.dp))
                Text(name, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = Jb.text, maxLines = 1)
                if (name == me) Text("  you", fontSize = 12.sp, color = Jb.textFaint)
                if (name == room.who) {
                    Spacer(Modifier.width(8.dp))
                    Text("host", fontSize = 11.sp, color = Jb.accent, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clip(RoundedCornerShape(50)).background(Jb.accent.copy(alpha = 0.14f)).padding(horizontal = 7.dp, vertical = 2.dp))
                }
            }
        }
    }
}

/** "Mia joined the party": her initial pops in with a small green plus (or fades to grey as she leaves). */
@Composable
private fun NoticePill(n: SyncPlay.Notice, modifier: Modifier) {
    val pop = remember { Animatable(0.4f) }
    LaunchedEffect(Unit) { delay(90); pop.animateTo(1f, spring(0.45f, 420f)) }
    Row(
        modifier.shadow(16.dp, RoundedCornerShape(50)).clip(RoundedCornerShape(50)).background(glass)
            .border(1.dp, hairline, RoundedCornerShape(50))
            .padding(start = if (n.who != null) 6.dp else 16.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (n.who != null) {
            val left = n.kind == SyncPlay.Notice.Kind.Left
            Box(Modifier.graphicsLayer { scaleX = pop.value; scaleY = pop.value }) {
                Initial(n.who, 26.dp, Modifier.graphicsLayer { alpha = if (left) 0.55f else 1f })
                Box(Modifier.align(Alignment.BottomEnd).offset(3.dp, 3.dp).size(13.dp).clip(CircleShape).background(glass).padding(1.5.dp)
                    .clip(CircleShape).background(if (left) Color(0xFF5B6478) else green), contentAlignment = Alignment.Center) {
                    Text(if (left) "–" else "+", fontSize = 9.sp, lineHeight = 9.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
            }
            Spacer(Modifier.width(10.dp))
            Text(n.who, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Jb.text, maxLines = 1)
            Text(if (left) " left the party" else " joined the party", fontSize = 13.sp, color = Jb.textDim, maxLines = 1)
        } else Text(n.text, fontSize = 13.sp, color = Jb.text)
    }
}

/** Their smiley from Who's watching (the same person, the same face). */
@Composable
internal fun Initial(name: String, size: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier) {
    app.sykino.client.ui.GenericAvatars.Face(app.sykino.client.ui.GenericAvatars.slotFor(null, name),
        app.sykino.client.ui.GenericAvatars.isKids(name), modifier.size(size).clip(CircleShape))
}
