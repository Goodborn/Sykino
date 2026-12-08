// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.LeavingRules
import app.sykino.client.data.LeavingSoon
import app.sykino.client.data.LeavingTitle
import kotlinx.coroutines.launch

private fun LeavingTitle.whenText() = when (val d = daysLeft()) { 0L -> "Its time is up"; 1L -> "Leaves tomorrow"; else -> "Leaves in $d days" }

/**
 * Server admin → Leaving soon: off until switched on; then which titles go on the list (not watched for how long,
 * shows too or not), how long they stay on it, and whether they're then deleted by themselves or the admin is asked.
 * Under it the list itself, each with Keep.
 */
@Composable
internal fun LeavingSoonPart(api: Jellyfin, compact: Boolean, tell: (String, Boolean) -> Unit) {
    val scope = rememberActionScope()
    var rules by remember { mutableStateOf<LeavingRules?>(null) }
    var titles by remember { mutableStateOf<List<LeavingTitle>?>(null) }
    var round by remember { mutableIntStateOf(0) }
    var working by remember { mutableStateOf(false) }
    LaunchedEffect(round) {
        rules = runCatching { LeavingSoon.rules(api) }.getOrDefault(LeavingRules())
        titles = runCatching { LeavingSoon.list(api) }.getOrDefault(emptyList())
    }
    fun change(r: LeavingRules) {
        rules = r; working = true
        scope.launch { runCatching { LeavingSoon.setRules(api, r) }.onFailure { tell("Couldn't save that", true) }; working = false; round++ }
    }
    val r = rules ?: return Waiting()

    @Composable
    fun pills(options: List<Int>, now: Int, label: (Int) -> String, pick: (Int) -> Unit) =
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 18.dp).padding(bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { o -> RailPill(label(o), o == now) { if (o != now) pick(o) } }
        }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        GroupCard {
            GroupRow("Leaving soon", if (r.on) "Titles nobody watches go on a list everyone sees on Home, then leave the server"
                else "Off. Films nobody watches stay on the server", JbIcons.trash, onClick = { change(r.copy(on = !r.on)) }) { RailSwitch(r.on) }
            if (r.on) {
                RowLine()
                GroupRow("Not watched for", "By anyone at home. Anyone's favourites always stay")
                pills(LeavingRules.MONTHS, r.months, { if (it < 12) "$it months" else if (it == 12) "1 year" else "${it / 12} years" }) { change(r.copy(months = it)) }
                RowLine()
                GroupRow("Shows too", if (r.shows) "A whole show nobody has watched an episode of" else "Only films", JbIcons.tv,
                    onClick = { change(r.copy(shows = !r.shows)) }) { RailSwitch(r.shows) }
                RowLine()
                GroupRow("Time on the list", "Watching one takes it off the list")
                pills(LeavingRules.GRACE, r.graceDays, { "$it days" }) { change(r.copy(graceDays = it)) }
                RowLine()
                GroupRow("When the time is up", if (r.auto) "Deleted for good by themselves, files too" else "You're asked first, and pick which ones go")
                Row(Modifier.padding(horizontal = 18.dp).padding(bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RailPill("Ask me", !r.auto) { if (r.auto) change(r.copy(auto = false)) }
                    RailPill("Delete by itself", r.auto) { if (!r.auto) change(r.copy(auto = true)) }
                }
            }
        }
        if (r.on) {
            val list = titles
            Eyebrow(if (list.isNullOrEmpty()) "On the list" else "On the list · ${list.size}")
            when {
                list == null || working -> Waiting()
                list.isEmpty() -> NothingHere(JbIcons.check, "Nothing is leaving", "Everything on the server has been watched lately, or is someone's favourite.")
                else -> GroupCard {
                    list.forEachIndexed { i, t ->
                        if (i > 0) RowLine()
                        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.width(34.dp).height(50.dp).clip(RoundedCornerShape(6.dp)).background(Color.White.copy(alpha = 0.06f))) {
                                t.poster?.let { coil3.compose.AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(t.name, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(listOfNotNull(if (t.show) "TV show" else t.year?.toString(), t.whenText()).joinToString(" · "),
                                    fontSize = 12.sp, color = if (t.due) Jb.accent else Jb.textFaint)
                            }
                            GlassButton("Keep", JbIcons.heart, {
                                titles = list.filter { it.id != t.id }
                                scope.launch { runCatching { LeavingSoon.keep(api, listOf(t.id)) }; tell("${t.name} stays", false) }
                            }, small = true)
                        }
                    }
                }
            }
        }
    }
}

/**
 * The titles whose time on Leaving soon is up, when the admin asked to be asked: each with a tick (all ticked to start),
 * Delete these (asked once more), or Later. Unticked ones can be kept for good. [onDone] gets what to say.
 */
@Composable
fun LeavingDue(api: Jellyfin, titles: List<LeavingTitle>, onDone: (String?) -> Unit) {
    val scope = rememberActionScope()
    val ticked = remember { mutableStateListOf<String>().apply { addAll(titles.map { it.id }) } }
    var sure by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val chosen = titles.filter { it.id in ticked }
    val unticked = titles.filter { it.id !in ticked }
    if (sure) RailDialog(if (chosen.size == 1) "Delete 1 for good?" else "Delete ${chosen.size} for good?", "Delete", busy = busy, danger = true,
        detail = if (unticked.isEmpty()) "Their files are deleted from the drive for everyone. They can be asked for again later."
            else "Their files are deleted from the drive for everyone. They can be asked for again later. The ${unticked.size} not ticked stay for good.",
        onConfirm = {
            if (busy) return@RailDialog
            busy = true
            scope.launch {
                if (unticked.isNotEmpty()) runCatching { LeavingSoon.keep(api, unticked.map { it.id }) }
                val gone = runCatching { LeavingSoon.remove(api, chosen) }.getOrDefault(0)
                busy = false
                onDone(if (gone == chosen.size) "Deleted $gone" else "Couldn't delete ${chosen.size - gone} of them")
            }
        }, onDismiss = { if (!busy) sure = false })
    else RailDialog("Leaving soon: time's up", if (chosen.isEmpty()) "Keep them all" else "Delete these",
        onConfirm = {
            if (chosen.isEmpty()) scope.launch { runCatching { LeavingSoon.keep(api, titles.map { it.id }) }; onDone("They all stay") }
            else sure = true
        }, onDismiss = { onDone(null) },
        detail = "Nobody watched these while they were on the list. Tick the ones to delete; the others stay for good.") {
        titles.forEach { t ->
            val on = t.id in ticked
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                .clickable { if (on) ticked.remove(t.id) else ticked.add(t.id) }.padding(6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(22.dp).clip(RoundedCornerShape(6.dp)).background(if (on) Jb.accent else Color.White.copy(alpha = 0.08f)),
                    contentAlignment = Alignment.Center) {
                    if (on) Image(JbIcons.check, null, Modifier.size(14.dp), colorFilter = ColorFilter.tint(Jb.onAccent))
                }
                Spacer(Modifier.width(12.dp))
                Box(Modifier.width(34.dp).height(50.dp).clip(RoundedCornerShape(6.dp)).background(Color.White.copy(alpha = 0.06f))) {
                    t.poster?.let { coil3.compose.AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(t.name, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (t.show) "TV show" else t.year?.toString().orEmpty(), fontSize = 12.sp, color = Jb.textFaint)
                }
            }
        }
    }
}
