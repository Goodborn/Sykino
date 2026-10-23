// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.data.Identify
import app.sykino.client.data.Item
import app.sykino.client.data.Jellyfin
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch

/**
 * Admin: pick which film or show this really is. Searches the server's online databases (name, "name 2001" or a TMDb
 * number); the pick replaces the name, story, cast and pictures. [onDone] gets the item as the server now has it.
 */
@Composable
fun IdentifySheet(api: Jellyfin, item: Item, onDone: (Item) -> Unit, onDismiss: () -> Unit) {
    val identify = remember { Identify(api) }
    val scope = rememberCoroutineScope()
    var typed by remember { mutableStateOf(listOfNotNull(item.name, item.year).joinToString(" ")) }
    var matches by remember { mutableStateOf<List<Identify.Match>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var applying by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }

    fun search() {
        if (busy || applying || typed.isBlank()) return
        busy = true; problem = null
        scope.launch {
            matches = runCatching { identify.find(item, typed) }.onFailure { problem = "The server couldn't search just now." }.getOrNull()
            busy = false
        }
    }
    LaunchedEffect(Unit) { search() }

    PopupSheet(onDismiss) {
        Column(Modifier.padding(horizontal = 22.dp, vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Identify", fontSize = 19.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.3).sp)
            Text("Pick the right ${if (item.type == "Series") "show" else "film"}. Its name, story, cast and pictures replace the ones now.",
                fontSize = 14.sp, color = Jb.textDim, lineHeight = 20.sp)
            RailField(typed, { typed = it }, "Name, name and year, or a TMDb number", onDone = ::search)
            GlassButton("Search", JbIcons.search, ::search, Modifier.fillMaxWidth())
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val list = matches
                when {
                    busy || applying -> Box(Modifier.fillMaxWidth().height(90.dp), contentAlignment = Alignment.Center) { Spinner(28.dp) }
                    problem != null -> Text(problem!!, color = Jb.textDim, fontSize = 14.sp)
                    list != null && list.isEmpty() -> Text("Nothing found. Try the name alone, or its TMDb number.", color = Jb.textDim, fontSize = 14.sp)
                    list != null -> list.forEach { m ->
                        MatchRow(m) {
                            applying = true; problem = null
                            scope.launch {
                                val ok = runCatching { identify.apply(item, m) }.isSuccess
                                val fresh = if (ok) api.item(item.id) else null
                                applying = false
                                if (fresh != null) onDone(fresh) else problem = "The server didn't take that one."
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MatchRow(m: Identify.Match, onPick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.04f))
            .clickableQuiet(onPick).padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.width(52.dp).height(78.dp).clip(RoundedCornerShape(8.dp)).background(Color.White.copy(alpha = 0.06f))) {
            m.picture?.let { AsyncImage(it, null, Modifier.fillMaxWidth().height(78.dp), contentScale = ContentScale.Crop) }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(listOfNotNull(m.name, m.year).joinToString("  ·  "), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (m.source.isNotEmpty()) Text(m.source, fontSize = 12.sp, color = Jb.textFaint)
            m.overview?.let { Text(it, fontSize = 13.sp, color = Jb.textDim, lineHeight = 18.sp, maxLines = 3, overflow = TextOverflow.Ellipsis) }
        }
    }
}
