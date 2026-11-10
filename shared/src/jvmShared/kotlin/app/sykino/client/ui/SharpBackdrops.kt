// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.data.Backdrops
import app.sykino.client.data.Jellyfin
import kotlinx.coroutines.launch

/**
 * Server admin → Libraries: "Sharp backdrops". Find blurry backdrops looks at every film and show and says how many
 * have only a blurry one (or none); Fix them swaps in the sharpest one TMDB or Fanart.tv has, deleting the old ones,
 * and says how it went. Nothing changes until Fix is pressed.
 */
@Composable
internal fun SharpBackdrops(api: Jellyfin) {
    val scope = rememberActionScope()
    val backdrops = remember(api) { Backdrops(api) }
    var looked by remember { mutableStateOf(0) }
    var of by remember { mutableStateOf(0) }
    var finding by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf<List<Backdrops.Blurry>?>(null) }
    var fixing by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf<String?>(null) }

    GroupCard {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Sharp backdrops", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text("Some films come with a small, blurry background picture. This finds them and swaps in the sharpest one there is (Full HD or more where it exists), deleting the old one, for every app on the server.",
                fontSize = 13.sp, color = Jb.textFaint, lineHeight = 18.sp)
            when {
                finding -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Spinner(18.dp)
                    Text(if (of == 0) "Looking at your films and shows…" else "Looked at $looked of $of", fontSize = 13.sp, color = Jb.textDim)
                }
                fixing -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Spinner(18.dp)
                    Text("Fixed $looked of $of…", fontSize = 13.sp, color = Jb.textDim)
                }
                found != null -> {
                    val list = found!!
                    if (list.isEmpty()) Text("Every film and show has a sharp backdrop.", fontSize = 13.sp, color = Jb.textDim)
                    else {
                        Text(if (list.size == 1) "1 film or show has a blurry backdrop or none:" else "${list.size} films and shows have a blurry backdrop or none:",
                            fontSize = 13.sp, color = Jb.text)
                        Text(namesInWords(list.map { it.name }, show = 4), fontSize = 13.sp, color = Jb.textDim, lineHeight = 18.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            GlassButton(if (list.size == 1) "Fix it" else "Fix all ${list.size}", JbIcons.refresh, {
                                fixing = true; looked = 0; of = list.size; said = null
                                scope.launch {
                                    val outcomes = mutableListOf<Backdrops.Outcome>()
                                    for (b in list) { outcomes += runCatching { backdrops.fix(b) }.getOrDefault(Backdrops.Outcome.Failed); looked++ }
                                    val fixed = outcomes.count { it == Backdrops.Outcome.Fixed || it == Backdrops.Outcome.Tidied }
                                    val none = outcomes.count { it == Backdrops.Outcome.NoBetter }
                                    val failed = outcomes.count { it == Backdrops.Outcome.Failed }
                                    said = listOfNotNull(
                                        "$fixed made sharp.",
                                        none.takeIf { it > 0 }?.let { "$it have no sharper one anywhere, so they stay as they are." },
                                        failed.takeIf { it > 0 }?.let { "$it couldn't be changed: the server didn't take it." },
                                    ).joinToString(" ") { Words.tr(it) }
                                    found = null; fixing = false
                                    // the new pictures show on Home and every page now, not on the next pull
                                    app.sykino.client.data.LibraryChanged.changedOnServer()
                                }
                            })
                        }
                    }
                }
                else -> GlassButton("Find blurry backdrops", JbIcons.search, {
                    finding = true; looked = 0; of = 0; said = null
                    scope.launch {
                        found = runCatching { backdrops.find { n, total -> looked = n; of = total } }.getOrNull()
                        if (found == null) said = "The server didn't answer. Try again in a moment."
                        finding = false
                    }
                })
            }
            said?.let { Text(it, fontSize = 13.sp, color = Jb.textDim, lineHeight = 18.sp) }
        }
    }
}
