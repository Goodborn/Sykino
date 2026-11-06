// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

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
data class Arrival(val request: FilmRequest, val ready: Boolean)

/** Where the app is told to open a film from outside (a phone notification): its Jellyfin id, until it's opened. */
object Arrivals {
    var open by mutableStateOf<String?>(null)
    /** [open] set to this: the admin's Requests page (a notification for several requests). */
    const val REQUESTS = "@requests"
}

/**
 * The card in the corner when a request was approved or is ready: its poster, its name and one short line.
 * Ready ones offer Watch (its page) and Later; approved ones just OK. Looks like [UpdatedCard].
 */
@Composable
fun ArrivalCard(a: Arrival, onWatch: () -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val main = remember { FocusRequester() }
    val r = a.request
    Row(
        modifier.holdsRemote(main).widthIn(max = 380.dp).clip(RoundedCornerShape(16.dp))
            .background(Jb.surface.copy(alpha = 0.97f)).border(1.dp, Jb.cardBorder, RoundedCornerShape(16.dp))
            .clickable(indication = null, interactionSource = remember { MutableInteractionSource() }) {}
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(56.dp).height(84.dp).clip(RoundedCornerShape(8.dp)).background(Color.White.copy(alpha = 0.06f))) {
            r.poster?.let { coil3.compose.AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(if (a.ready) "READY TO WATCH" else "APPROVED", fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                letterSpacing = 1.2.sp, color = if (a.ready) Jb.accent else Color(0xFF8FB5E6))
            Text(r.title.ifBlank { "Your request" }, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(if (a.ready) "In your library now." else "Downloading. You'll hear when it's ready.", fontSize = 13.sp, color = Jb.textDim)
            val first = rememberStartFocus(LocalIsTv.current, r.id to a.ready)
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (a.ready) {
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
            lowSpace: Long? = null) {
    val main = remember { FocusRequester() }
    Row(
        modifier.holdsRemote(main).widthIn(max = 380.dp).clip(RoundedCornerShape(16.dp))
            .background(Jb.surface.copy(alpha = 0.97f)).border(1.dp, Jb.cardBorder, RoundedCornerShape(16.dp))
            .clickable(indication = null, interactionSource = remember { MutableInteractionSource() }) {}
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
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
             buttons: @Composable (main: Modifier) -> Unit, modifier: Modifier = Modifier, onPoster: ((Int) -> Unit)? = null, key: Any = title) {
    val main = remember { FocusRequester() }
    Row(
        modifier.holdsRemote(main).widthIn(max = 420.dp).clip(RoundedCornerShape(16.dp))
            .background(Jb.surface.copy(alpha = 0.97f)).border(1.dp, Jb.cardBorder, RoundedCornerShape(16.dp))
            .clickable(indication = null, interactionSource = remember { MutableInteractionSource() }) {}
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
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

    fun ask(reason: String) { if (System.currentTimeMillis() >= notBefore && why == null) why = reason }

    fun later(prefs: app.sykino.client.Prefs) {
        why = null
        notBefore = System.currentTimeMillis() + 14 * 24 * 60 * 60_000L
        prefs.putString("notify-later", notBefore.toString())
    }

    fun load(prefs: app.sykino.client.Prefs) { notBefore = prefs.getString("notify-later", null)?.toLongOrNull() ?: 0L }
}
