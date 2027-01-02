// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import app.sykino.sys.nowMs
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import app.sykino.client.ui.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.data.FilmRequest

/** Something they asked for: approved and on its way, or [ready] to watch. */
data class Arrival(val request: FilmRequest, val ready: Boolean,
                   /** Said yes to, but nothing could be fetched yet ([notOut]: it isn't out to watch at home yet). */
                   val stuck: Boolean = false, val notOut: Boolean = false) {
    /** Cards of one kind pile into one: approved (0), ready (1), or can't come yet (2). */
    val kind get() = if (stuck) 2 else if (ready) 1 else 0
    /** What the bell knows it by, on all their devices. */
    val stamps get() = request.ids.map { (if (stuck) "stuck:" else if (ready) "ready:" else "yes:") + it }
}

/** Where the app is told to open a film from outside (a phone notification): its Jellyfin id, until it's opened. */
object Arrivals {
    var open by mutableStateOf<String?>(null)
    /** [open] set to this: the admin's Requests page (a notification for several requests). */
    const val REQUESTS = "@requests"
    /** [open] set to this: a request's own page, for one approved that isn't on the server yet. */
    fun wanted(tv: Boolean, tmdbId: Int, title: String) = "@wanted:${if (tv) "tv" else "film"}:$tmdbId:$title"
    /** [open] set to this: the film's or show's main page, whether it's on the server already or not. */
    fun title(tv: Boolean, tmdbId: Int, title: String) = "@title:${if (tv) "tv" else "film"}:$tmdbId:$title"
    /** [open] set to this: a film's page with the copies to choose from over it (admins, [app.sykino.client.data.QualityChoice]). */
    fun choose(tmdbId: Int, title: String) = "@choose:$tmdbId:$title"
    /** [open] set to this: that film or episode plays on from where it stopped, its page under the player (the TV's home screen). */
    fun play(itemId: String) = "@play:$itemId"
}

/**
 * The card in the corner when a request was approved or is ready: its poster, its name and one short line.
 * Ready ones offer Watch (its page) and Later; approved ones just OK. Looks like [UpdatedCard].
 */
@Composable
fun ArrivalCard(a: Arrival, onWatch: () -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier, onDismiss: () -> Unit = onClose) {
    val main = remember { FocusRequester() }
    val r = a.request
    CornerCard(modifier.holdsRemote(main), 380.dp, onDismiss) {
        Box(Modifier.width(56.dp).height(84.dp).clip(RoundedCornerShape(8.dp)).background(Color.White.copy(alpha = 0.06f))) {
            r.poster?.let { coil3.compose.AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(when { a.stuck && a.notOut -> "NOT OUT YET"; a.stuck -> "NOT FOUND YET"; a.ready -> "READY TO WATCH"; else -> "APPROVED" },
                fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp,
                color = if (a.stuck) Color(0xFFE6B36B) else if (a.ready) Jb.accent else Color(0xFF8FB5E6))
            Text(r.title.ifBlank { "Your request" }, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(when {
                a.stuck -> app.sykino.client.data.ReadyCheck.stuckLine(a.notOut)
                !a.ready -> "Downloading. You'll hear when it's ready."
                r.tv && r.wanted == app.sykino.client.data.Wanted.Some -> "Its episodes are in. New ones come as they air."
                else -> "In your library now."
            }, fontSize = 13.sp, color = Jb.textDim)
            val first = rememberStartFocus(LocalIsTv.current, r.id to a.ready)
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (a.ready && !a.stuck) {
                    JbButton("Later", onClose)
                    JbButton("Watch", onWatch, primary = true, modifier = Modifier.startFocus(first).focusRequester(main))
                } else JbButton("OK", onClose, primary = true, modifier = Modifier.startFocus(first).focusRequester(main))
            }
        }
    }
}

/** Someone asked for a film or show (admins): its poster, who asked, and Yes (its usual folder), No or Later. */
@Composable
fun AskCard(r: FilmRequest, onAnswer: (yes: Boolean) -> Unit, onLater: () -> Unit, modifier: Modifier = Modifier,
            /** Bytes left on the films' drive when it's nearly full, said under the question. */
            lowSpace: Long? = null, onDismiss: () -> Unit = onLater) {
    val main = remember { FocusRequester() }
    CornerCard(modifier.holdsRemote(main), 380.dp, onDismiss) {
        Box(Modifier.width(56.dp).height(84.dp).clip(RoundedCornerShape(8.dp)).background(Color.White.copy(alpha = 0.06f))) {
            r.poster?.let { coil3.compose.AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("ASKED FOR", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp, color = Jb.accent)
            Text(r.title.ifBlank { if (r.tv) "A show" else "A film" }, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("${r.who.ifBlank { "Someone" }} would like ${if (r.tv) "this show" else "this film"}.", fontSize = 13.sp, color = Jb.textDim)
            lowSpace?.let { Text("Only ${app.sykino.client.data.sizeWords(it)} left on the films' drive", fontSize = 13.sp, color = Color(0xFFE6B36B)) }
            val first = rememberStartFocus(LocalIsTv.current, r.id)
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                JbButton("Later", onLater)
                JbButton("No", { onAnswer(false) })
                JbButton("Yes", { onAnswer(true) }, primary = true, modifier = Modifier.startFocus(first).focusRequester(main))
            }
        }
    }
}

/**
 * The look every corner card shares: a dark rounded card at most [maxWidth] wide, its content in a row, and a small ×
 * in its top right corner ([onDismiss]): the card goes, what it said stays in the bell. A tap anywhere outside it
 * does the same (see SykinoApp).
 */
@Composable
internal fun CornerCard(modifier: Modifier, maxWidth: androidx.compose.ui.unit.Dp, onDismiss: () -> Unit,
                        content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Box(modifier.widthIn(max = maxWidth).clip(RoundedCornerShape(16.dp))
        .background(Jb.surface.copy(alpha = 0.97f)).border(1.dp, Jb.cardBorder, RoundedCornerShape(16.dp))
        // a tap on the card itself is the card's, never what's under it
        .clickable(indication = null, interactionSource = remember { MutableInteractionSource() }) {}) {
        Row(Modifier.padding(start = 14.dp, top = 14.dp, bottom = 14.dp, end = 30.dp), verticalAlignment = Alignment.CenterVertically, content = content)
        CardX(onDismiss, Modifier.align(Alignment.TopEnd))
    }
}

/** The small × in a corner card's top right. */
@Composable
private fun CardX(onClick: () -> Unit, modifier: Modifier) {
    val source = remember { MutableInteractionSource() }
    val lit by source.collectIsHighlightedAsState()
    Box(modifier.padding(6.dp).size(26.dp).clip(androidx.compose.foundation.shape.CircleShape)
        .background(if (lit) Color.White.copy(alpha = 0.14f) else Color.Transparent)
        .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick), contentAlignment = Alignment.Center) {
        androidx.compose.foundation.Image(JbIcons.close, "Close", Modifier.size(12.dp),
            colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(if (lit) Jb.text else Jb.textDim))
    }
}

/** Admins: a film can't come in the usual quality, and there are others to choose from: Choose or Later. */
@Composable
fun ChoiceCard(c: app.sykino.client.data.QualityChoice.Choice, onChoose: () -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val main = remember { FocusRequester() }
    CornerCard(modifier.holdsRemote(main), 380.dp, onClose) {
        Box(Modifier.width(56.dp).height(84.dp).clip(RoundedCornerShape(8.dp)).background(Color.White.copy(alpha = 0.06f))) {
            c.poster?.let { coil3.compose.AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("QUALITY CHOICE", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp, color = Jb.accent)
            Text(c.title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(c.line, fontSize = 13.sp, color = Jb.textDim)
            val first = rememberStartFocus(LocalIsTv.current, c.stamp)
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                JbButton("Later", onClose)
                JbButton("Choose", onChoose, primary = true, modifier = Modifier.startFocus(first).focusRequester(main))
            }
        }
    }
}

/** A show they follow has a new episode on the server: its poster, its name, which episode, and Watch or Later. */
@Composable
fun EpisodeCard(n: app.sykino.client.data.EpisodeCheck.News, onWatch: () -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier,
                onDismiss: () -> Unit = onClose) {
    val main = remember { FocusRequester() }
    CornerCard(modifier.holdsRemote(main), 380.dp, onDismiss) {
        Box(Modifier.width(56.dp).height(84.dp).clip(RoundedCornerShape(8.dp)).background(Color.White.copy(alpha = 0.06f))) {
            n.poster?.let { coil3.compose.AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(if (n.release != null) "JUST OUT" else if (n.starring != null && n.first.type == "Series") "NEW SHOW" else if (n.newSeason != null) "NEW SEASON" else if (n.film) "NEW FILM" else if (n.count == 1) "NEW EPISODE" else "NEW EPISODES", fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                letterSpacing = 1.2.sp, color = Jb.accent)
            Text(n.series, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(n.line, fontSize = 13.sp, color = Jb.textDim, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val first = rememberStartFocus(LocalIsTv.current, n.stamp)
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                JbButton("Later", onClose)
                // a new season isn't here yet: its show's page, where they can ask for it
                JbButton(if (n.newSeason != null || n.release != null) "See it" else "Watch", onWatch, primary = true, modifier = Modifier.startFocus(first).focusRequester(main))
            }
        }
    }
}

/** "Dune", "Dune and Up", "Dune, Up and Alien", "Dune, Up and 4 more": names said the way a person would. */
fun namesInWords(names: List<String>, show: Int = 2): String {
    val n = names.filter { it.isNotBlank() }.distinct()
    return when {
        n.isEmpty() -> ""
        n.size == 1 -> n[0]
        n.size <= show + 1 -> n.dropLast(1).joinToString(", ") + " and " + n.last()
        else -> n.take(show).joinToString(", ") + " and ${n.size - show} more"
    }
}

/**
 * Up to four posters fanned out like cards in a hand, the first on top: what several films or shows at once look like
 * in one card. [onTap]: a tap on one (its index), for the ones that open.
 */
@Composable
fun PosterFan(posters: List<String?>, onTap: ((Int) -> Unit)? = null) {
    val shown = posters.take(4)
    val step = 16.dp
    Box(Modifier.width(56.dp + step * (shown.size - 1).coerceAtLeast(0)).height(88.dp)) {
        // drawn back to front, so the first is on top
        shown.indices.reversed().forEach { i ->
            val tilt = (i - (shown.size - 1) / 2f) * 5f
            Box(Modifier.padding(start = step * i, top = 2.dp).width(56.dp).height(84.dp)
                .graphicsLayer { rotationZ = tilt; shadowElevation = 6f; shape = RoundedCornerShape(8.dp); clip = true }
                .background(Color(0xFF1C1A20)).border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(8.dp))
                .then(if (onTap != null) Modifier.clickable { onTap(i) } else Modifier)) {
                shown[i]?.let { coil3.compose.AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            }
        }
    }
}

/**
 * Several at once, of one kind, in one card instead of one card each: their posters fanned out, how many in gold,
 * their names in a line, and what to do. [eyebrow] "3 REQUESTS", [title] their names, [line] the short why.
 */
@Composable
fun PileCard(eyebrow: String, eyebrowColor: Color, posters: List<String?>, title: String, line: String,
             buttons: @Composable (main: Modifier) -> Unit, modifier: Modifier = Modifier, onPoster: ((Int) -> Unit)? = null, key: Any = title,
             /** The × in its corner (and a tap anywhere else): it goes, and the bell keeps it. */
             onDismiss: () -> Unit) {
    val main = remember { FocusRequester() }
    CornerCard(modifier.holdsRemote(main), 420.dp, onDismiss) {
        PosterFan(posters, onPoster)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(eyebrow, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp, color = eyebrowColor)
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(line, fontSize = 13.sp, color = Jb.textDim, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val first = rememberStartFocus(LocalIsTv.current, key)
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                buttons(Modifier.startFocus(first).focusRequester(main))
            }
        }
    }
}

/**
 * Sykino's own word before the device asks whether it may show notifications: why ([why]), at the moment it matters
 * (a film just asked for, a request waiting for an admin), never straight after signing in. "Not now" holds it back
 * for two weeks.
 */
object NotifyAsk {
    var why by androidx.compose.runtime.mutableStateOf<String?>(null)
    private var notBefore = 0L

    fun ask(reason: String) { if (nowMs() >= notBefore && why == null) why = reason }

    fun later(prefs: app.sykino.client.Prefs) {
        why = null
        notBefore = nowMs() + 14 * 24 * 60 * 60_000L
        prefs.putString("notify-later", notBefore.toString())
    }

    fun load(prefs: app.sykino.client.Prefs) { notBefore = prefs.getString("notify-later", null)?.toLongOrNull() ?: 0L }
}
