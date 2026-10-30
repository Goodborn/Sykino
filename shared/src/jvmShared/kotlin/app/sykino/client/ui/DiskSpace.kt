// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.data.Board
import app.sykino.client.data.DiskGuard
import app.sykino.client.data.DoneFilm
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.automationKeys
import app.sykino.client.data.finishedByEveryone
import app.sykino.client.data.sizeWords
import kotlinx.coroutines.launch

/**
 * The films' drive is nearly full (admins): how much is left, whether new downloads are paused, and the ways out:
 * Free up space (the films everyone finished, to tick and delete), Keep downloading anyway, or Later.
 */
@Composable
fun DiskCard(state: DiskGuard.State, onFreeUp: () -> Unit, onKeepGoing: () -> Unit, onLater: () -> Unit, modifier: Modifier = Modifier) {
    val main = remember { FocusRequester() }
    Column(
        modifier.holdsRemote(main).widthIn(max = 380.dp).clip(RoundedCornerShape(16.dp))
            .background(Jb.surface.copy(alpha = 0.97f)).border(1.dp, Jb.cardBorder, RoundedCornerShape(16.dp))
            .clickable(indication = null, interactionSource = remember { MutableInteractionSource() }) {}
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text("DRIVE NEARLY FULL", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp, color = Color(0xFFE6B36B))
        Text("${sizeWords(state.free)} left for films", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Text(when {
            state.paused -> "New downloads are paused until there's room."
            state.keepGoing -> "Downloads carry on, as you asked. Nothing is deleted by itself."
            else -> "New downloads pause below ${sizeWords(DiskGuard.PAUSE)}. Nothing is deleted by itself."
        }, fontSize = 13.sp, color = Jb.textDim)
        val first = rememberStartFocus(LocalIsTv.current, state.paused)
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            JbButton("Later", onLater)
            if (state.paused) JbButton("Keep downloading anyway", onKeepGoing)
            JbButton("Free up space", onFreeUp, primary = true, modifier = Modifier.startFocus(first).focusRequester(main))
        }
    }
}

/**
 * The films everyone has finished, biggest first, each with a tick (all ticked to start); "Delete these" asks once
 * more, then deletes the ticked ones for good (their files too). [onDone] gets what it said.
 */
@Composable
fun FreeUpSpace(api: Jellyfin, onDone: (String?) -> Unit) {
    val scope = rememberCoroutineScope()
    var films by remember { mutableStateOf<List<DoneFilm>?>(null) }
    val ticked = remember { mutableStateListOf<String>() }
    var sure by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        films = runCatching { api.finishedByEveryone() }.getOrDefault(emptyList()).also { l -> ticked.addAll(l.map { it.id }) }
    }
    val list = films
    val chosen = list.orEmpty().filter { it.id in ticked }
    val room = chosen.sumOf { it.size }
    if (sure) RailDialog("Delete ${chosen.size} film${if (chosen.size == 1) "" else "s"} for good?", "Delete", busy = busy, danger = true,
        detail = "Their files are deleted from the drive for everyone, which frees ${sizeWords(room)}. They can be asked for again later.",
        onConfirm = {
            if (busy) return@RailDialog
            busy = true
            scope.launch {
                val board = api.automationKeys()?.let { Board(it) }
                var failed = 0
                for (f in chosen) {
                    val problem = if (board != null) board.deleteFilm(api, null, f.id)
                        else runCatching { api.delete("/Items/${f.id}") }.exceptionOrNull()?.message
                    if (problem != null) failed++
                }
                busy = false
                onDone(if (failed == 0) "Deleted ${chosen.size}, ${sizeWords(room)} freed" else "Couldn't delete $failed of them")
            }
        }, onDismiss = { if (!busy) sure = false })
    else RailDialog("Free up space", if (chosen.isEmpty()) null else "Delete these", onConfirm = { sure = true }, onDismiss = { onDone(null) },
        detail = when {
            list == null -> "Looking for films everyone has finished…"
            list.isEmpty() -> "No film has been watched to the end by everyone yet. Nothing is deleted by itself."
            else -> "Films everyone has watched to the end. Tick the ones to delete: ${sizeWords(room)} would be freed."
        }) {
        list.orEmpty().forEach { f ->
            val on = f.id in ticked
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                .clickable { if (on) ticked.remove(f.id) else ticked.add(f.id) }.padding(6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(22.dp).clip(RoundedCornerShape(6.dp)).background(if (on) Jb.accent else Color.White.copy(alpha = 0.08f)),
                    contentAlignment = Alignment.Center) {
                    if (on) Image(JbIcons.check, null, Modifier.size(14.dp), colorFilter = ColorFilter.tint(Jb.onAccent))
                }
                Spacer(Modifier.width(12.dp))
                Box(Modifier.width(34.dp).height(50.dp).clip(RoundedCornerShape(6.dp)).background(Color.White.copy(alpha = 0.06f))) {
                    f.poster?.let { coil3.compose.AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(f.name, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(listOfNotNull(f.year?.toString(), f.size.takeIf { it > 0 }?.let(::sizeWords)).joinToString(" · "), fontSize = 12.sp, color = Jb.textFaint)
                }
            }
        }
    }
}
