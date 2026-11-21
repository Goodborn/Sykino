// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.data.Item
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.PlayedMarks
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * Picking several films or episodes at once. A hold (a long press, a long click with the mouse, holding OK on a TV)
 * starts it with the one held; from then on a tap or click adds one or takes it away, and [PickBar] says what to do
 * with them. Back, or the bar's ×, ends it.
 */
class Picking {
    val ids = mutableStateListOf<String>()
    val on get() = ids.isNotEmpty()
    /** Where the bar is, for the remote: holding OK again on a picked one goes there. */
    val bar = FocusRequester()
    fun hold(id: String) { if (id !in ids) ids += id else runCatching { bar.requestFocus() } }
    fun toggle(id: String) { if (id in ids) ids -= id else ids += id }
    operator fun contains(id: String) = id in ids
    fun clear() = ids.clear()
}

@Composable
fun rememberPicking(vararg keys: Any?): Picking = remember(*keys) { Picking() }

/** The round mark on a card while picking: a gold tick when picked, an empty ring when not. */
@Composable
fun BoxScope.PickMark(picked: Boolean) {
    Box(Modifier.align(Alignment.TopStart).padding(8.dp).size(24.dp).clip(CircleShape)
        .background(if (picked) Jb.accent else Color.Black.copy(alpha = 0.45f))
        .border(1.5.dp, if (picked) Jb.accent else Color.White.copy(alpha = 0.85f), CircleShape), contentAlignment = Alignment.Center) {
        if (picked) Image(JbIcons.check, null, Modifier.size(15.dp), colorFilter = ColorFilter.tint(Jb.onAccent))
    }
}

/** A card's look while picked: a gold edge. */
fun Modifier.pickedEdge(picked: Boolean, shape: androidx.compose.ui.graphics.Shape): Modifier =
    if (picked) this.border(2.5.dp, Jb.accent, shape) else this

/**
 * The bar at the foot of the page while picking: how many, Watched, Not watched, All (or None) and ×. [items] are the
 * ones that can be picked, by id; the bar does the marking itself and ends the picking.
 */
@Composable
fun BoxScope.PickBar(picking: Picking, items: List<Item>, api: Jellyfin, phone: Boolean = false) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    if (picking.on) BackHandler { picking.clear() }
    fun mark(played: Boolean) {
        val chosen = items.filter { it.id in picking }
        if (chosen.isEmpty() || busy) return
        busy = true
        scope.launch {
            coroutineScope { chosen.map { async { api.setPlayed(it, played) } }.awaitAll() }
            busy = false
            picking.clear()
        }
    }
    AnimatedVisibility(picking.on, Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing).padding(bottom = 20.dp),
        enter = fadeIn() + slideInVertically { it / 2 }, exit = fadeOut() + slideOutVertically { it / 2 }) {
        Row(Modifier.clip(RoundedCornerShape(50)).background(Color(0xF2161619)).border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(50))
            .padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (phone) "${picking.ids.size}" else "${picking.ids.size} picked", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                modifier = Modifier.padding(end = 6.dp))
            JbButton("Watched", { mark(true) }, icon = JbIcons.check, primary = true, busy = busy, modifier = Modifier.focusRequester(picking.bar))
            if (phone) JbButton(null, { mark(false) }, icon = JbIcons.eyeOff, round = true, light = true, enabled = !busy, description = "Not watched")
            else JbButton("Not watched", { mark(false) }, icon = JbIcons.eyeOff, light = true, enabled = !busy)
            val all = items.isNotEmpty() && items.all { it.id in picking }
            JbButton(if (all) "None" else "All", {
                if (all) picking.clear() else items.forEach { if (it.id !in picking) picking.ids += it.id }
            }, light = true, enabled = !busy)
            JbButton(null, { picking.clear() }, icon = JbIcons.close, round = true, light = true, description = "Stop picking")
        }
    }
}

/** Whether it's watched, as this device last set it or the server last said. */
val Item.seenNow: Boolean @Composable get() = PlayedMarks.of(id, played)
